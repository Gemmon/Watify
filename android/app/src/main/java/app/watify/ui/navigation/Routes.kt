package app.watify.ui.navigation

import kotlinx.serialization.Serializable

/** Dokąd wrócić po zalogowaniu/rejestracji. */
@Serializable
enum class ReturnTarget { Back, Upload }

@Serializable
data object RecordingsRoute

@Serializable
data class RecordingRoute(val id: String)

@Serializable
data object UploadRoute

/** „Najwyżej oceniane”. */
@Serializable
data object TopRecordingsRoute

@Serializable
data class LoginRoute(val returnTo: ReturnTarget = ReturnTarget.Back)

@Serializable
data class RegisterRoute(val returnTo: ReturnTarget = ReturnTarget.Back)

/** Wyszukiwarka (etap 5). */
@Serializable
data object SearchRoute

/** Profil twórcy (etap 5). */
@Serializable
data class ProfileRoute(val userId: String)

/** „Moje playlisty” (playlisty, menu i motyw). */
@Serializable
data object PlaylistsRoute

/** Formularz „Nowa playlista”. */
@Serializable
data object NewPlaylistRoute

/** Ekran playlisty; [addRecordings] — panel „Dodaj nagrania” od razu otwarty (prosto po utworzeniu). */
@Serializable
data class PlaylistRoute(val id: String, val addRecordings: Boolean = false)

/** Klucz `SavedStateHandle` wpisu docelowego: komunikat jednorazowy (Snackbar) po usunięciu nagrania. */
const val FLASH_KEY = "flash"
