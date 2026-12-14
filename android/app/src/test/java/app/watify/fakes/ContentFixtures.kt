package app.watify.fakes

/** Literały JSON etapu 5 (docs/content-spec.md): właściciel, widoczność, profil, is_admin. */
object ContentFixtures {
    const val OWNER_ID_2 = "77777777-7777-7777-7777-777777777777"

    /** `RecordingOut` z wybranym `owner.id` i `visibility`. [extra] — dodatkowe pola, np. `"score":4.2`. */
    fun recordingOut(
        id: String = Fixtures.REC_ID,
        title: String = "Demo",
        ownerId: String = OWNER_ID_2,
        ownerName: String = "Ala",
        visibility: String = "public",
        createdAt: String = "2026-11-20T10:15:30Z",
        extra: String? = null,
    ) = """{"id":"$id","title":"$title","content_type":"audio/mpeg","size_bytes":3,""" +
        """"duration_seconds":125.5,"owner":{"id":"$ownerId","display_name":"$ownerName"},""" +
        """"rating_average":null,"rating_count":0,"like_count":0,""" +
        """"comment_count":0,"my_rating":null,"liked_by_me":null,"visibility":"$visibility","created_at":"$createdAt"""" +
        (if (extra != null) ",$extra" else "") + "}"

    /** `UserProfile` z `GET /users/{id}`. */
    fun userProfile(
        id: String = Fixtures.USER_ID,
        displayName: String = "Jan K",
        createdAt: String = "2026-11-01T08:00:00Z",
        recordingCount: Int = 3,
    ) = """{"id":"$id","display_name":"$displayName","created_at":"$createdAt","recording_count":$recordingCount}"""

    /** `UserMe` z wybranym `is_admin`. */
    fun userMe(
        isAdmin: Boolean,
        id: String = Fixtures.USER_ID,
        email: String = "jan@example.com",
        displayName: String = "Jan K",
    ) = """{"id":"$id","email":"$email","display_name":"$displayName","is_admin":$isAdmin,"created_at":"2026-11-01T08:00:00Z"}"""
}
