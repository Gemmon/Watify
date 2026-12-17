package app.watify.core.network

import app.watify.api.models.Me
import app.watify.api.models.Track as ApiTrack
import app.watify.core.ApiResult
import app.watify.data.tracks.Corrections
import app.watify.data.tracks.CorrectionsCall
import java.util.UUID
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Streaming

/**
 * The calls where a JSON null has a meaning of its own (it clears the field, C5). The generated
 * request classes cannot tell "clear" from "not sent", so these send a [JsonObject] instead.
 */
interface NullableFieldsApi {
    @PUT("tracks/{track_id}/overrides")
    suspend fun putOverrides(@Path("track_id") trackId: UUID, @Body body: JsonObject): Response<ApiTrack>

    @PATCH("me")
    suspend fun patchMe(@Body body: JsonObject): Response<Me>

    /** Title, description (null clears it), tags and visibility of the caller's track (D-075, #122). */
    @PATCH("tracks/{track_id}")
    suspend fun patchTrack(@Path("track_id") trackId: UUID, @Body body: JsonObject): Response<ApiTrack>

    /** The export as the bytes the API sent: the app saves it and does not read it. */
    @Streaming
    @GET("me/export")
    suspend fun exportMe(): Response<ResponseBody>
}

class JsonCorrectionsCall(private val api: NullableFieldsApi) : CorrectionsCall {
    override suspend fun put(id: UUID, corrections: Corrections): ApiResult<ApiTrack> = apiCall {
        api.putOverrides(
            id,
            JsonObject(
                buildMap {
                    corrections.genre?.let { put("genre", it.value.orJsonNull()) }
                    corrections.style?.let { put("style", it.value.orJsonNull()) }
                    corrections.bpm?.let { put("bpm", it.value?.let(::JsonPrimitive) ?: JsonNull) }
                },
            ),
        )
    }
}

internal fun String?.orJsonNull(): JsonElement = this?.let(::JsonPrimitive) ?: JsonNull
