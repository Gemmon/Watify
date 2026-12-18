package app.watify.data.safety

import androidx.compose.foundation.lazy.items
import app.watify.R
import app.watify.api.apis.ModerationApi
import app.watify.api.models.MyReport
import app.watify.api.models.NewReport
import app.watify.api.models.ReportReason as ApiReason
import app.watify.api.models.TargetType
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import app.watify.core.session.User
import app.watify.data.Page
import app.watify.data.playlists.Playlist
import app.watify.data.social.Comment
import app.watify.data.tracks.Track
import app.watify.data.users.ListedUser
import app.watify.data.withUuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update

enum class ReportTarget(val labelRes: Int) {
    Track(R.string.report_target_track), Comment(R.string.report_target_comment), User(R.string.report_target_profile), Playlist(R.string.report_target_playlist)
}

enum class ReportReason(val labelRes: Int) {
    Abuse(R.string.report_reason_abuse),
    Spam(R.string.report_reason_spam),
    Copyright(R.string.report_reason_copyright),
    Other(R.string.report_reason_other),
}

/** The coarse state of a report the user filed: open, or resolved with or without action (C7). */
enum class ReportStatus { Open, ActionTaken, NoAction }

/** A report the user filed. [targetLabel] is null when the caller may no longer see the target. */
data class SubmittedReport(
    val id: String,
    val target: ReportTarget,
    val targetLabel: String?,
    val status: ReportStatus,
    val submittedAtMillis: Long,
)

/** Copyright only makes sense for tracks and playlists, as on the web. */
fun reasonsFor(target: ReportTarget): List<ReportReason> = ReportReason.entries.filter {
    it != ReportReason.Copyright || target == ReportTarget.Track || target == ReportTarget.Playlist
}

/** Reporting and blocking: C3, C4 and C7 in docs/mobile/android-contract.md. */
interface SafetyRepository {
    /** Users blocked since the app started; lists drop their tracks and comments at once (C4). */
    val justBlocked: StateFlow<Set<String>>

    suspend fun report(target: ReportTarget, id: String, reason: ReportReason, details: String?): ApiResult<Unit>
    suspend fun block(userId: String): ApiResult<Unit>
    suspend fun unblock(userId: String): ApiResult<Unit>
    suspend fun blocked(limit: Int = 20, cursor: String? = null): ApiResult<Page<ListedUser>>
    suspend fun myReports(limit: Int = 20, cursor: String? = null): ApiResult<Page<SubmittedReport>>
}

class DefaultSafetyRepository(private val api: ModerationApi) : SafetyRepository {
    private val _justBlocked = MutableStateFlow<Set<String>>(emptySet())
    override val justBlocked: StateFlow<Set<String>> = _justBlocked.asStateFlow()

    override suspend fun report(
        target: ReportTarget,
        id: String,
        reason: ReportReason,
        details: String?,
    ): ApiResult<Unit> = withUuid(id) { uuid ->
        val report = NewReport(
            reason = when (reason) {
                ReportReason.Abuse -> ApiReason.ABUSE
                ReportReason.Spam -> ApiReason.SPAM
                ReportReason.Copyright -> ApiReason.COPYRIGHT
                ReportReason.Other -> ApiReason.OTHER
            },
            targetId = uuid,
            targetType = when (target) {
                ReportTarget.Track -> TargetType.TRACK
                ReportTarget.Comment -> TargetType.COMMENT
                ReportTarget.User -> TargetType.USER
                ReportTarget.Playlist -> TargetType.PLAYLIST
            },
            details = details,
        )
        apiCall { api.createReport(report) }.map { }
    }

    override suspend fun block(userId: String): ApiResult<Unit> = withUuid(userId) { uuid ->
        apiCall { api.blockUser(uuid) }.also { if (it is ApiResult.Success) _justBlocked.update { ids -> ids + userId } }
    }

    override suspend fun unblock(userId: String): ApiResult<Unit> = withUuid(userId) { uuid ->
        apiCall { api.unblockUser(uuid) }.also { if (it is ApiResult.Success) _justBlocked.update { ids -> ids - userId } }
    }

    override suspend fun blocked(limit: Int, cursor: String?): ApiResult<Page<ListedUser>> =
        apiCall { api.listBlockedUsers(cursor = cursor, limit = limit) }
            .map { page -> Page(page.items.map { ListedUser(it.userId.toString(), it.displayName) }, page.nextCursor) }

    override suspend fun myReports(limit: Int, cursor: String?): ApiResult<Page<SubmittedReport>> =
        apiCall { api.listMyReports(cursor = cursor, limit = limit) }
            .map { page -> Page(page.items.map { it.toDomain() }, page.nextCursor) }
}

private fun MyReport.toDomain() = SubmittedReport(
    id = id.toString(),
    target = when (targetType) {
        TargetType.TRACK -> ReportTarget.Track
        TargetType.COMMENT -> ReportTarget.Comment
        TargetType.USER -> ReportTarget.User
        TargetType.PLAYLIST -> ReportTarget.Playlist
    },
    targetLabel = targetLabel,
    // As on the web: anything resolved without "action taken" reads "no action".
    status = when {
        state == MyReport.State.OPEN -> ReportStatus.Open
        outcome == MyReport.Outcome.ACTION_TAKEN -> ReportStatus.ActionTaken
        else -> ReportStatus.NoAction
    },
    submittedAtMillis = submittedAt.toInstant().toEpochMilli(),
)
