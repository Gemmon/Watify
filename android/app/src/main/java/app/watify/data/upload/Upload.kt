package app.watify.data.upload

import app.watify.core.ApiResult
import app.watify.data.tracks.Visibility
import java.io.InputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Opens the content anew on every call; nothing is read into memory. */
fun interface UploadSource {
    fun open(): InputStream
}

/** Bytes to send. The length is required: storage refuses an upload without one (U4). */
class UploadContent(val contentType: String, val length: Long, val source: UploadSource)

/** A file the user picked. [sizeBytes] is null when the provider does not know it. */
@Serializable
data class PickedFile(val uri: String, val name: String, val sizeBytes: Long?, val mimeType: String?)

/** What the user filled in. */
@Serializable
data class UploadForm(
    val title: String,
    val audio: PickedFile,
    val cover: PickedFile? = null,
    val description: String? = null,
    val tags: List<String> = emptyList(),
    val visibility: Visibility = Visibility.Public,
    /** The server publishes the track once it is ready (U9). Off for uploads stored before this choice. */
    val publishWhenReady: Boolean = false,
)

@Serializable
data class PresignedPut(val url: String, val headers: Map<String, String>) {
    override fun toString(): String = "PresignedPut(…)"
}

/** The draft an upload is filling; usable until [expiresAtMillis] (U5). */
@Serializable
data class Draft(
    val trackId: String,
    val audio: PresignedPut,
    val cover: PresignedPut? = null,
    val expiresAtMillis: Long,
    val coverSent: Boolean = false,
    val audioSent: Boolean = false,
)

@Serializable
enum class UploadStage { Waiting, Sending, Processing, Ready, Failed, NeedsTerms, Published }

/** One upload made on this device, kept until it is published by hand or dismissed (U10). */
@Serializable
data class UploadJob(
    val id: String,
    val form: UploadForm,
    /** Whose upload it is: another account on the same device does not see or send it. */
    val userId: String,
    val stage: UploadStage = UploadStage.Waiting,
    val draft: Draft? = null,
    /** 0 to 100 while [UploadStage.Sending]. */
    val percent: Int = 0,
    val message: String? = null,
) {
    val trackId: String? get() = draft?.trackId
}

interface UploadJobStore {
    val jobs: Flow<List<UploadJob>>
    suspend fun get(id: String): UploadJob?
    suspend fun put(job: UploadJob)

    /** Changes the job only if it still exists: a dismissed upload must not come back. */
    suspend fun update(id: String, change: (UploadJob) -> UploadJob): UploadJob?
    suspend fun remove(id: String)
}

/** Sends one file to a presigned URL. */
fun interface StoragePut {
    suspend fun put(target: PresignedPut, content: UploadContent, onSent: (bytes: Long) -> Unit): ApiResult<Unit>
}

suspend fun StoragePut.put(target: PresignedPut, content: UploadContent): ApiResult<Unit> = put(target, content) { }

/** Starts, repeats and dismisses uploads; the work itself runs in the background. */
interface UploadsRepository {
    /** The signed-in user's uploads, newest first. */
    val uploads: Flow<List<UploadJob>>
    suspend fun start(form: UploadForm): String
    suspend fun retry(id: String)
    suspend fun dismiss(id: String)

    /** Forgets the upload of a track that is public or done now (U10). */
    suspend fun onPublished(trackId: String)

    /** Goes on with what was interrupted: after a start of the app or a login. */
    suspend fun resume()
}
