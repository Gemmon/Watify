package app.watify.ui.navigation

import app.watify.data.legal.LegalDoc
import app.watify.data.users.FollowList
import kotlinx.serialization.Serializable

/** Where to go after logging in. */
@Serializable
enum class ReturnTarget { Back, Upload }

@Serializable
data object HomeRoute

@Serializable
data object SearchRoute

@Serializable
data object BrowseRoute

/** The user's own playlists. */
@Serializable
data object LibraryRoute

@Serializable
data object LikesRoute

/** Everything the signed-in user has uploaded, from any device (U10). */
@Serializable
data object MyUploadsRoute

/** The signed-in user's listening history (#112). */
@Serializable
data object HistoryRoute

@Serializable
data class ProfileRoute(val userId: String)

@Serializable
data class FollowsRoute(val userId: String, val list: FollowList)

@Serializable
data object BlockedRoute

/** The reports the signed-in user filed (C7). */
@Serializable
data object MyReportsRoute

@Serializable
data class TrackRoute(val id: String)

/** [addTracks] opens the "Add tracks" panel, right after creating the playlist. */
@Serializable
data class PlaylistRoute(val id: String, val addTracks: Boolean = false)

@Serializable
data object NewPlaylistRoute

@Serializable
data object UploadRoute

@Serializable
data object SettingsRoute

@Serializable
data class LegalRoute(val doc: LegalDoc)

@Serializable
data class LoginRoute(val returnTo: ReturnTarget = ReturnTarget.Back)

@Serializable
data object RegisterRoute

@Serializable
data object ForgotPasswordRoute

/** Key in the `SavedStateHandle` of a screen for a message it shows once. */
const val FLASH_KEY = "flash"
