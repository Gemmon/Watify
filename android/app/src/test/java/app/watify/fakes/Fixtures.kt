package app.watify.fakes

import mockwebserver3.MockResponse

/** Literały JSON odpowiedzi zgodne z backend/openapi.json. */
object Fixtures {
    const val USER_ID = "11111111-1111-1111-1111-111111111111"
    const val OWNER_ID = "22222222-2222-2222-2222-222222222222"
    const val REC_ID = "33333333-3333-3333-3333-333333333333"
    const val REC_ID_2 = "44444444-4444-4444-4444-444444444444"

    fun userMe(
        id: String = USER_ID,
        email: String = "jan@example.com",
        displayName: String = "Jan K",
    ) = """{"id":"$id","email":"$email","display_name":"$displayName","is_admin":false,"created_at":"2026-11-01T08:00:00Z"}"""

    fun authOut(token: String, user: String = userMe()) =
        """{"token":"$token","expires_at":"2026-12-24T12:00:00Z","user":$user}"""

    fun recordingOut(
        id: String = REC_ID,
        title: String = "Demo",
        sizeBytes: Long = 3,
        duration: String = "125.5",
        ownerName: String = "Ala",
        createdAt: String = "2026-11-20T10:15:30Z",
        contentType: String = "audio/mpeg",
        // Pola społeczności — surowe literały JSON (np. "4.25", "null", "true").
        ratingAverage: String = "null",
        ratingCount: Int = 0,
        likeCount: Int = 0,
        commentCount: Int = 0,
        myRating: String = "null",
        likedByMe: String = "null",
        /** Dodatkowe pola na końcu obiektu, np. `"score":4.2` (RankedRecordingOut). */
        extra: String? = null,
    ) = """{"id":"$id","title":"$title","content_type":"$contentType","size_bytes":$sizeBytes,""" +
        """"duration_seconds":$duration,"owner":{"id":"$OWNER_ID","display_name":"$ownerName"},""" +
        """"rating_average":$ratingAverage,"rating_count":$ratingCount,"like_count":$likeCount,""" +
        """"comment_count":$commentCount,"my_rating":$myRating,"liked_by_me":$likedByMe,"visibility":"public","created_at":"$createdAt"""" +
        (if (extra != null) ",$extra" else "") + "}"

    const val COMMENT_ID = "55555555-5555-5555-5555-555555555555"
    const val COMMENT_ID_2 = "66666666-6666-6666-6666-666666666666"

    fun commentOut(
        id: String = COMMENT_ID,
        recordingId: String = REC_ID,
        authorId: String = USER_ID,
        authorName: String = "Jan K",
        content: String = "Hej",
        createdAt: String = "2026-11-21T09:00:00Z",
    ) = """{"id":"$id","recording_id":"$recordingId","author":{"id":"$authorId","display_name":"$authorName"},""" +
        """"content":"$content","created_at":"$createdAt"}"""

    fun recordingPage(items: List<String>, total: Int, limit: Int = 20, offset: Int = 0) =
        """{"items":[${items.joinToString(",")}],"total":$total,"limit":$limit,"offset":$offset}"""

    fun json(code: Int, body: String): MockResponse =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    fun empty(code: Int): MockResponse = MockResponse.Builder().code(code).build()
}
