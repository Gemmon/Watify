package app.watify.data.tracks

import app.watify.api.models.Track as ApiTrack
import app.watify.core.ApiResult
import java.util.UUID

/** `PUT /tracks/{id}/overrides` with the changed fields only; a JSON null clears one. */
fun interface CorrectionsCall {
    suspend fun put(id: UUID, corrections: Corrections): ApiResult<ApiTrack>
}
