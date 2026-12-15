package app.watify.ui.track

/** The player screen shows [shownId]; while [following] it moves on with the current track of the queue. */
data class FollowState(val shownId: String, val following: Boolean)

/** When the screen opens for [routeId]. */
fun followStart(routeId: String, currentId: String?): FollowState =
    FollowState(shownId = routeId, following = currentId == routeId)

/** After the current track of the queue changed to [currentId]; null when there is none. */
fun followUpdate(state: FollowState, currentId: String?): FollowState = when {
    // The track on the screen started to play.
    !state.following && currentId == state.shownId -> state.copy(following = true)
    // Something else plays than what the user opened.
    !state.following -> state
    // The queue is empty: the track stays on the screen.
    currentId == null -> state.copy(following = false)
    currentId == state.shownId -> state
    else -> FollowState(shownId = currentId, following = true)
}
