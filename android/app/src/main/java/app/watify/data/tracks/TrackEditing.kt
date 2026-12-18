package app.watify.data.tracks

import app.watify.api.models.CoverRequest
import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.NullableFieldsApi
import app.watify.core.network.WatifyApi
import app.watify.core.network.apiCall
import app.watify.core.network.orJsonNull
import app.watify.data.upload.PresignedPut
import app.watify.data.upload.StoragePut
import app.watify.data.upload.UploadContent
import app.watify.data.upload.put
import app.watify.data.users.UserNames
import app.watify.data.withUuid
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the owner may change about a track at any time (D-075); the audio never changes. */
data class TrackDetails(
    val title: String,
    val description: String?,
    val tags: List<String>,
    val visibility: Visibility,
)

/** The owner changes, re-covers or deletes a track whose upload has ended (#122, D-088). */
interface TrackEditingRepository {
    suspend fun updateDetails(id: String, details: TrackDetails): ApiResult<Track>

    /** Sends the image and asks the server to use it; the track answers [Track.isCoverProcessing] meanwhile. */
    suspend fun replaceCover(id: String, image: UploadContent): ApiResult<Track>
    suspend fun removeCover(id: String): ApiResult<Unit>

    /** Deletes the track for good (or hides it for moderators while a report is open). */
    suspend fun delete(id: String): ApiResult<Unit>
}

class DefaultTrackEditingRepository(
    private val api: WatifyApi,
    private val nullable: NullableFieldsApi,
    private val names: UserNames,
    private val storage: StoragePut,
) : TrackEditingRepository {
    override suspend fun updateDetails(id: String, details: TrackDetails): ApiResult<Track> = withUuid(id) { uuid ->
        val body = JsonObject(
            mapOf(
                "title" to JsonPrimitive(details.title),
                "description" to details.description.orJsonNull(),
                "tags" to JsonArray(details.tags.map(::JsonPrimitive)),
                "visibility" to JsonPrimitive(details.visibility.toApi().value),
            ),
        )
        apiCall { nullable.patchTrack(uuid, body) }.mapAsync { names.named(it) }
    }

    override suspend fun replaceCover(id: String, image: UploadContent): ApiResult<Track> = withUuid(id) { uuid ->
        val type = CoverRequest.ContentType.entries.firstOrNull { it.value == image.contentType }
            ?: return@withUuid ApiResult.Failure(ApiFailure.Unexpected("cover type ${image.contentType}"))
        val target = when (val result = apiCall { api.uploads.createTrackCoverUpload(uuid, CoverRequest(type)) }) {
            is ApiResult.Failure -> return@withUuid result
            is ApiResult.Success -> result.value
        }
        val sent = storage.put(PresignedPut(target.url, target.headers), image)
        if (sent is ApiResult.Failure) return@withUuid sent
        apiCall { api.uploads.completeTrackCover(uuid) }.mapAsync { names.named(it) }
    }

    override suspend fun removeCover(id: String): ApiResult<Unit> =
        withUuid(id) { uuid -> apiCall { api.uploads.deleteTrackCover(uuid) } }

    override suspend fun delete(id: String): ApiResult<Unit> =
        withUuid(id) { uuid -> apiCall { api.uploads.discardTrackUpload(uuid) } }
}
