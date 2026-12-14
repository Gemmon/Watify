package app.watify.ui.recording

// Śledzenie bieżącego utworu przez ekran odtwarzacza — NF w docs/mobile-spec.md (etap 7).

/** [shownId] — nagranie pokazywane na ekranie; [following] — ekran podąża za bieżącym utworem kolejki. */
data class FollowState(val shownId: String, val following: Boolean)

/** NF1: stan przy wejściu na `RecordingRoute(routeId)`. */
fun followStart(routeId: String, currentId: String?): FollowState =
    FollowState(shownId = routeId, following = currentId == routeId)

/** NF2–NF6: zmiana bieżącego utworu kolejki na [currentId] (null = brak bieżącego). */
fun followUpdate(state: FollowState, currentId: String?): FollowState = when {
    // NF2: pokazywane nagranie stało się bieżące (np. po Play).
    !state.following && currentId == state.shownId -> state.copy(following = true)
    // NF5: nie śledzimy, a bieżący to coś innego (albo brak) — bez zmian.
    !state.following -> state
    // NF4: kolejka pusta — zostaje pokazywane nagranie, śledzenie wyłączone.
    currentId == null -> state.copy(following = false)
    // NF6: nadal ten sam utwór — bez zmian.
    currentId == state.shownId -> state
    // NF3: ekran przechodzi na nowy bieżący.
    else -> FollowState(shownId = currentId, following = true)
}
