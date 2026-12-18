package app.watify.fakes

import mockwebserver3.MockResponse

/** JSON answers as in backend/openapi.json. */
object Fixtures {
    const val USER_ID = "11111111-1111-1111-1111-111111111111"
    const val OWNER_ID = "22222222-2222-2222-2222-222222222222"
    const val TRACK_ID = "33333333-3333-3333-3333-333333333333"
    const val TRACK_ID_2 = "44444444-4444-4444-4444-444444444444"
    const val COMMENT_ID = "55555555-5555-5555-5555-555555555555"
    const val PLAYLIST_ID = "66666666-6666-6666-6666-666666666666"
    const val AT = "2026-11-20T10:15:30Z"

    fun tokens(access: String, refresh: String) =
        """{"access_token":"$access","expires_in":900,"refresh_token":"$refresh","token_type":"bearer"}"""

    fun track(
        id: String = TRACK_ID,
        title: String = "Demo",
        ownerId: String = OWNER_ID,
        status: String = "published",
        visibility: String = "public",
        durationMs: Int? = 125_500,
        effective: String = """{"bpm":120.0,"genre":"Electronic","style":"House"}""",
        stats: String = """{"likes":0,"plays":0,"updated_at":null}""",
        /** More members, for example `"media":{…}`. */
        extra: String? = null,
    ) = """{"analysis_status":"done","created_at":"$AT","description":null,"duration_ms":$durationMs,""" +
        """"effective":$effective,"id":"$id","owner_id":"$ownerId","published_at":"$AT","status":"$status",""" +
        """"stats":$stats,"status_reason":null,"tags":[],"title":"$title",""" +
        """"updated_at":"$AT","visibility":"$visibility"""" +
        (if (extra != null) ",$extra" else "") + "}"

    fun page(items: List<String>, nextCursor: String? = null) =
        """{"items":[${items.joinToString(",")}],"next_cursor":${nextCursor?.let { "\"$it\"" }}}"""

    fun problem(status: Int, slug: String, detail: String = slug) = json(
        status,
        """{"type":"https://watify.app/problems/$slug","title":"$slug","status":$status,"detail":"$detail"}""",
        "application/problem+json",
    )

    fun json(code: Int, body: String, type: String = "application/json"): MockResponse =
        MockResponse.Builder().code(code).addHeader("Content-Type", type).body(body).build()

    fun empty(code: Int): MockResponse = MockResponse.Builder().code(code).build()
}
