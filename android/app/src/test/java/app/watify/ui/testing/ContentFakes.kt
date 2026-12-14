package app.watify.ui.testing

import app.watify.core.ApiResult
import app.watify.data.recordings.RecordingPage
import app.watify.data.users.UserProfile
import app.watify.data.users.UsersRepository

/** Fałszywe repozytorium profili (etap 5) — wzorzec jak [FakeRecordingsRepository]. */
class FakeUsersRepository : UsersRepository {
    val profileCalls = mutableListOf<String>()
    val recordingsCalls = mutableListOf<Triple<String, Int, Int>>()

    val profileResponses = Responses<ApiResult<UserProfile>>()
    val recordingsResponses = Responses<ApiResult<RecordingPage>>()

    override suspend fun profile(userId: String): ApiResult<UserProfile> {
        profileCalls += userId
        return profileResponses.next()
    }

    override suspend fun recordings(userId: String, limit: Int, offset: Int): ApiResult<RecordingPage> {
        recordingsCalls += Triple(userId, limit, offset)
        return recordingsResponses.next()
    }
}

fun userProfile(id: String = "u1", displayName: String = "Jan K", recordingCount: Int = 3) =
    UserProfile(id = id, displayName = displayName, createdAtMillis = 0, recordingCount = recordingCount)
