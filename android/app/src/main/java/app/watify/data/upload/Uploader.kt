package app.watify.data.upload

import app.watify.R
import app.watify.api.models.NewTrack
import app.watify.api.models.UploadRenewal
import app.watify.api.models.UploadTarget
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.Clock
import app.watify.core.error.ErrorTranslator
import app.watify.core.error.problemType
import app.watify.core.network.Network
import app.watify.core.network.WatifyApi
import app.watify.core.network.apiCall
import app.watify.data.parseUuid
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackStatus
import app.watify.data.tracks.TracksRepository
import app.watify.data.tracks.toApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Reads a picked file; null when it is gone or cannot be read any more. */
fun interface UploadFiles {
    fun open(file: PickedFile): UploadContent?
}

/**
 * Carries one upload through its steps: U3 to U9 in docs/mobile/android-contract.md. What is
 * already done is kept in the job, so a run after a crash or a lost connection goes on from there.
 */
class Uploader(
    private val api: WatifyApi,
    private val tracks: TracksRepository,
    private val store: UploadJobStore,
    private val storage: StoragePut,
    private val files: UploadFiles,
    private val translator: ErrorTranslator,
    private val clock: Clock,
) {
    enum class Outcome { Finished, Retry }

    private sealed interface Step<out T> {
        data class Done<T>(val value: T) : Step<T>
        data class Stop(val outcome: Outcome) : Step<Nothing>
    }

    /** What renewing a draft's URLs gave (U5). */
    private sealed interface Renewal {
        data class Renewed(val draft: Draft) : Renewal

        /** The draft is older than 24 hours or gone: only now does a new draft start. */
        data object NewDraft : Renewal

        /** The upload has already ended, e.g. the server finished it after the last byte (D-074). */
        data object Ended : Renewal
    }

    suspend fun run(id: String): Outcome {
        val job = store.get(id) ?: return Outcome.Finished
        if (job.stage == UploadStage.Ready || job.stage == UploadStage.Published) return Outcome.Finished

        var draft = job.draft
        if (draft != null && !draft.audioSent && draft.isExpired()) {
            draft = when (val step = renew(job, draft)) {
                is Step.Stop -> return step.outcome
                is Step.Done -> when (val renewal = step.value) {
                    is Renewal.Renewed -> renewal.draft
                    Renewal.NewDraft -> null
                    Renewal.Ended -> return awaitReady(id, draft.trackId)
                }
            }
        }
        if (draft == null) {
            draft = when (val step = createDraft(job)) {
                is Step.Stop -> return step.outcome
                is Step.Done -> step.value
            }
        }
        if (!draft.audioSent) {
            draft = when (val step = send(job, draft)) {
                is Step.Stop -> return step.outcome
                is Step.Done -> step.value
            }
        }
        return when (val step = complete(id, draft)) {
            is Step.Stop -> step.outcome
            is Step.Done -> awaitReady(id, draft.trackId)
        }
    }

    private fun Draft.isExpired(): Boolean = clock.nowMillis() >= expiresAtMillis - EXPIRY_MARGIN_MS

    private suspend fun createDraft(job: UploadJob): Step<Draft> {
        val form = job.form
        val audio = files.open(form.audio) ?: return unreadable(job.id)
        val cover = form.cover?.let { files.open(it) ?: return unreadable(job.id) }
        val body = NewTrack(
            contentType = audio.contentType,
            title = form.title,
            coverContentType = cover?.let { c -> NewTrack.CoverContentType.entries.firstOrNull { it.value == c.contentType } },
            description = form.description,
            tags = form.tags,
            visibility = form.visibility.toApi(),
            publishWhenReady = form.publishWhenReady,
        )
        return when (val result = apiCall { api.uploads.createTrack(body) }) {
            is ApiResult.Failure -> failed(job.id, result.failure)
            is ApiResult.Success -> {
                val answer = result.value
                val draft = Draft(
                    trackId = answer.track.id.toString(),
                    audio = answer.upload.toPut(),
                    cover = answer.coverUpload?.toPut(),
                    expiresAtMillis = answer.upload.expiresAt.toInstant().toEpochMilli(),
                )
                store.update(job.id) { it.copy(draft = draft, stage = UploadStage.Sending, percent = 0, message = null) }
                    ?: return Step.Stop(Outcome.Finished)
                Step.Done(draft)
            }
        }
    }

    private fun UploadTarget.toPut() = PresignedPut(url, headers)

    /** U5: new URLs for the same draft, which costs no quota (D-075). */
    private suspend fun renew(job: UploadJob, old: Draft): Step<Renewal> {
        val uuid = parseUuid(old.trackId) ?: return dropDraft(job.id)
        val audio = files.open(job.form.audio) ?: return unreadable(job.id)
        // A cover that was already sent stays; ask for a new cover URL only while it still has to go.
        val cover = job.form.cover?.takeUnless { old.coverSent }?.let { files.open(it) ?: return unreadable(job.id) }
        val body = UploadRenewal(
            contentType = audio.contentType,
            coverContentType = cover?.let { c -> UploadRenewal.CoverContentType.entries.firstOrNull { it.value == c.contentType } },
        )
        return when (val result = apiCall { api.uploads.renewTrackUpload(uuid, body) }) {
            is ApiResult.Success -> {
                // Null only for an upload in parts, which this app never makes.
                val upload = result.value.upload ?: return dropDraft(job.id)
                val draft = old.copy(
                    audio = upload.toPut(),
                    cover = if (body.coverContentType != null) result.value.coverUpload?.toPut() else old.cover,
                    expiresAtMillis = upload.expiresAt.toInstant().toEpochMilli(),
                    audioSent = false,
                )
                store.update(job.id) { it.copy(draft = draft, stage = UploadStage.Sending, percent = 0, message = null) }
                    ?: return Step.Stop(Outcome.Finished)
                Step.Done(Renewal.Renewed(draft))
            }
            is ApiResult.Failure -> {
                val failure = result.failure
                val status = (failure as? ApiFailure.Http)?.status
                when {
                    failure.problemType() == "upload-draft-expired" || status == 404 -> dropDraft(job.id)
                    failure.problemType() == "illegal-transition" -> {
                        store.update(job.id) { it.copy(stage = UploadStage.Processing, message = null) }
                            ?: return Step.Stop(Outcome.Finished)
                        Step.Done(Renewal.Ended)
                    }
                    else -> failed(job.id, failure)
                }
            }
        }
    }

    private suspend fun dropDraft(id: String): Step<Renewal> {
        store.update(id) { it.copy(draft = null) } ?: return Step.Stop(Outcome.Finished)
        return Step.Done(Renewal.NewDraft)
    }

    private suspend fun send(job: UploadJob, start: Draft): Step<Draft> {
        var draft = start
        val coverTarget = draft.cover
        if (coverTarget != null && !draft.coverSent && job.form.cover != null) {
            val cover = files.open(job.form.cover) ?: return unreadable(job.id)
            val result = storage.put(coverTarget, cover)
            if (result is ApiResult.Failure) return putFailed(job.id, result.failure)
            draft = draft.copy(coverSent = true)
            store.update(job.id) { it.copy(draft = draft) } ?: return Step.Stop(Outcome.Finished)
        }
        val audio = files.open(job.form.audio) ?: return unreadable(job.id)
        _progress.value = job.id to 0
        val result = storage.put(draft.audio, audio) { sent ->
            _progress.value = job.id to (sent * 100 / audio.length.coerceAtLeast(1)).toInt().coerceIn(0, 100)
        }
        _progress.value = null
        if (result is ApiResult.Failure) return putFailed(job.id, result.failure)
        draft = draft.copy(audioSent = true)
        store.update(job.id) { it.copy(draft = draft, percent = 100) } ?: return Step.Stop(Outcome.Finished)
        return Step.Done(draft)
    }

    private val _progress = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Int>?>(null)

    /** Job id and percent of the file being sent right now; not stored, it changes too often. */
    val progress: kotlinx.coroutines.flow.StateFlow<Pair<String, Int>?> get() = _progress

    private suspend fun complete(id: String, draft: Draft): Step<Unit> {
        val uuid = parseUuid(draft.trackId) ?: return failed(id, ApiFailure.Http(404, null))
        return when (val result = apiCall { api.uploads.completeTrackUpload(uuid) }) {
            is ApiResult.Success -> {
                store.update(id) { it.copy(stage = UploadStage.Processing, message = null) }
                    ?: return Step.Stop(Outcome.Finished)
                Step.Done(Unit)
            }
            is ApiResult.Failure -> when (result.failure.problemType()) {
                // The file never arrived (in time): the next run renews the URLs of the same draft (U5).
                "upload-url-expired", "upload-not-found" -> renewLater(id)
                else -> failed(id, result.failure)
            }
        }
    }

    private suspend fun awaitReady(id: String, trackId: String): Outcome {
        val started = clock.nowMillis()
        var wait = FIRST_POLL_MS
        while (clock.nowMillis() - started < POLL_LIMIT_MS) {
            delay(wait)
            wait = (wait * 3 / 2).coerceAtMost(LONGEST_POLL_MS)
            when (val result = tracks.get(trackId)) {
                is ApiResult.Success -> if (result.value.status.isSettled) return settled(id, result.value)
                is ApiResult.Failure -> if (!result.failure.isTemporary()) {
                    return (failed(id, result.failure) as Step.Stop).outcome
                }
            }
        }
        // Still processing: look again later instead of holding the device awake.
        return Outcome.Retry
    }

    private suspend fun settled(id: String, track: Track): Outcome {
        val message = when (track.status) {
            TrackStatus.Ready, TrackStatus.Published -> null
            TrackStatus.Rejected -> REJECTED[track.statusReason]?.let { translator.string(it) } ?: translator.string(R.string.upload_rejected)
            TrackStatus.HeldForReview -> translator.string(R.string.upload_held)
            TrackStatus.Removed -> translator.string(R.string.upload_removed)
            else -> translator.string(R.string.upload_processing_failed)
        }
        val stage = when (track.status) {
            TrackStatus.Ready -> UploadStage.Ready
            TrackStatus.Published -> UploadStage.Published
            else -> UploadStage.Failed
        }
        store.update(id) { it.copy(stage = stage, message = message) }
        return Outcome.Finished
    }

    private suspend fun unreadable(id: String): Step.Stop {
        store.update(id) { it.copy(stage = UploadStage.Failed, message = translator.string(R.string.upload_file_lost)) }
        return Step.Stop(Outcome.Finished)
    }

    /** Storage answers 403 for an expired or used link: that needs new URLs, not a message. */
    private suspend fun putFailed(id: String, failure: ApiFailure): Step.Stop {
        if (failure is ApiFailure.Http && failure.status == 403) return renewLater(id)
        if (failure is ApiFailure.Unexpected) return unreadable(id)
        return failed(id, failure)
    }

    /** Keeps the draft but treats its URLs as expired, so the next run renews them (U5). */
    private suspend fun renewLater(id: String): Step.Stop {
        store.update(id) { job ->
            job.copy(draft = job.draft?.copy(audioSent = false, expiresAtMillis = 0), stage = UploadStage.Waiting)
        }
        return Step.Stop(Outcome.Retry)
    }

    private suspend fun failed(id: String, failure: ApiFailure): Step.Stop {
        if (failure.isTemporary()) return Step.Stop(Outcome.Retry)
        val stage = if (failure.problemType() == "terms-not-accepted") UploadStage.NeedsTerms else UploadStage.Failed
        store.update(id) { it.copy(stage = stage, message = translator.translate(failure)) }
        return Step.Stop(Outcome.Finished)
    }

    /** U6. */
    private fun ApiFailure.isTemporary(): Boolean = when (this) {
        ApiFailure.Network -> true
        is ApiFailure.Unexpected -> false
        is ApiFailure.Http -> status >= 500 || status == 408 ||
            (status == 429 && problemType() != "upload-quota-exceeded")
    }

    companion object {
        const val EXPIRY_MARGIN_MS = 30_000L
        const val FIRST_POLL_MS = 1_000L
        const val LONGEST_POLL_MS = 5_000L
        const val POLL_LIMIT_MS = 10 * 60 * 1000L

        private val REJECTED = mapOf(
            "too_large" to R.string.upload_too_large,
            "not_audio" to R.string.upload_not_audio,
            "too_long" to R.string.upload_too_long,
        )
    }
}
