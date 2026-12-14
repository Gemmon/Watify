package app.watify.api.apis

import app.watify.api.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.watify.api.models.HTTPError
import app.watify.api.models.HTTPValidationError
import app.watify.api.models.RecordingOut
import app.watify.api.models.RecordingPage
import app.watify.api.models.RecordingUpdate
import app.watify.api.models.StreamUrl

import okhttp3.MultipartBody

interface RecordingsApi {
    /**
     * DELETE recordings/{recording_id}
     * Delete Recording
     * Usuwa nagranie z ocenami, polubieniami, komentarzami i plikiem — właściciel lub administrator. docs/content-spec.md (E20–E30, A10).
     * Responses:
     *  - 204: Successful Response
     *  - 401: Not authenticated
     *  - 403: You can only delete your own recordings
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @return [Unit]
     */
    @DELETE("recordings/{recording_id}")
    suspend fun deleteRecordingRecordingsRecordingIdDelete(@Path("recording_id") recordingId: java.util.UUID): Response<Unit>

    /**
     * GET recordings/{recording_id}
     * Get Recording
     * Szczegóły nagrania; z tokenem także &#x60;my_rating&#x60; i &#x60;liked_by_me&#x60; zalogowanego.
     * Responses:
     *  - 200: Successful Response
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @return [RecordingOut]
     */
    @GET("recordings/{recording_id}")
    suspend fun getRecordingRecordingsRecordingIdGet(@Path("recording_id") recordingId: java.util.UUID): Response<RecordingOut>

    /**
     * GET recordings/{recording_id}/stream
     * Get Stream Url
     * Krótko ważny podpisany link do odtwarzania (obsługuje żądania zakresowe).
     * Responses:
     *  - 200: Successful Response
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @return [StreamUrl]
     */
    @GET("recordings/{recording_id}/stream")
    suspend fun getStreamUrlRecordingsRecordingIdStreamGet(@Path("recording_id") recordingId: java.util.UUID): Response<StreamUrl>

    /**
     * GET recordings
     * List Recordings
     * Lista publicznych nagrań, od najnowszych; z &#x60;q&#x60; — wyniki wyszukiwania.  Z tokenem także &#x60;my_rating&#x60; i &#x60;liked_by_me&#x60; zalogowanego. docs/content-spec.md (S*, V4).
     * Responses:
     *  - 200: Successful Response
     *  - 422: Validation Error
     *
     * @param limit  (optional, default to 20)
     * @param offset  (optional, default to 0)
     * @param q Szukana fraza (tytuł lub nazwa twórcy, bez rozróżniania wielkości liter); 2–100 znaków po obcięciu spacji, pusta &#x3D; brak filtra (optional)
     * @return [RecordingPage]
     */
    @GET("recordings")
    suspend fun listRecordingsRecordingsGet(@Query("limit") limit: kotlin.Int? = 20, @Query("offset") offset: kotlin.Int? = 0, @Query("q") q: kotlin.String? = null): Response<RecordingPage>

    /**
     * PATCH recordings/{recording_id}
     * Update Recording
     * Zmiana tytułu i/lub widoczności — wyłącznie właściciel. docs/content-spec.md (E1–E15).
     * Responses:
     *  - 200: Successful Response
     *  - 401: Not authenticated
     *  - 403: You can only edit your own recordings
     *  - 404: Recording not found
     *  - 422: Validation Error
     *
     * @param recordingId 
     * @param recordingUpdate 
     * @return [RecordingOut]
     */
    @PATCH("recordings/{recording_id}")
    suspend fun updateRecordingRecordingsRecordingIdPatch(@Path("recording_id") recordingId: java.util.UUID, @Body recordingUpdate: RecordingUpdate): Response<RecordingOut>


    /**
    * enum for parameter visibility
    */
    @Serializable
    enum class VisibilityUploadRecordingRecordingsPost(val value: kotlin.String) {
        @SerialName(value = "public") PUBLIC("public"),
        @SerialName(value = "unlisted") UNLISTED("unlisted")
    }

    /**
     * POST recordings
     * Upload Recording
     * Wgrywa nagranie zalogowanego użytkownika (jest on właścicielem nagrania).  &#x60;visibility&#x60;: &#x60;public&#x60; (domyślnie) albo &#x60;unlisted&#x60; — docs/content-spec.md (V1–V3).
     * Responses:
     *  - 201: Successful Response
     *  - 401: Not authenticated
     *  - 413: File exceeds the size limit
     *  - 415: Unsupported format or file is not an audio recording
     *  - 422: Validation Error
     *
     * @param title 
     * @param file Plik audio: mp3, wav, ogg, m4a, aac, flac
     * @param visibility  (optional, default to Visibility.PUBLIC)
     * @return [RecordingOut]
     */
    @Multipart
    @POST("recordings")
    suspend fun uploadRecordingRecordingsPost(@Part("title") title: kotlin.String, @Part file: MultipartBody.Part, @Part("visibility") visibility: kotlin.String? = null): Response<RecordingOut>

}
