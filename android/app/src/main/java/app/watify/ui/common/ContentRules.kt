package app.watify.ui.common

import app.watify.data.account.User
import app.watify.data.recordings.Recording
import app.watify.data.recordings.Visibility
import app.watify.data.social.Comment

// Reguły treści etapu 5 — CR w docs/mobile-spec.md (wzór: frontend/src/lib/{search,permissions,visibility}.ts).

const val SEARCH_MIN_LENGTH = 2
const val SEARCH_MAX_LENGTH = 100

sealed interface SearchQueryCheck {
    /** [query] po obcięciu; null = pusta fraza (brak filtra). */
    data class Ok(val query: String?) : SearchQueryCheck
    data class Invalid(val message: String) : SearchQueryCheck
}

/** CR1–CR8. Długość w punktach kodowych, bez wyrażeń regularnych. */
fun checkSearchQuery(raw: String): SearchQueryCheck {
    val query = raw.trim()
    if (query.isEmpty()) return SearchQueryCheck.Ok(null)
    val length = query.codePointCount(0, query.length)
    return when {
        length < SEARCH_MIN_LENGTH -> SearchQueryCheck.Invalid("Wpisz co najmniej $SEARCH_MIN_LENGTH znaki")
        length > SEARCH_MAX_LENGTH -> SearchQueryCheck.Invalid("Wpisz najwyżej $SEARCH_MAX_LENGTH znaków")
        else -> SearchQueryCheck.Ok(query)
    }
}

/** Tylko właściciel (CR10). */
fun canEditRecording(viewer: User?, recording: Recording): Boolean =
    viewer != null && viewer.id == recording.ownerId

/** Właściciel lub administrator (CR11). */
fun canDeleteRecording(viewer: User?, recording: Recording): Boolean =
    viewer != null && (viewer.isAdmin || viewer.id == recording.ownerId)

/** Autor lub administrator (CR12). */
fun canDeleteComment(viewer: User?, comment: Comment): Boolean =
    viewer != null && (viewer.isAdmin || viewer.id == comment.authorId)

val VISIBILITY_OPTIONS: List<Visibility> = listOf(Visibility.Public, Visibility.Unlisted)

/** CR13. */
fun visibilityLabel(v: Visibility): String = when (v) {
    Visibility.Public -> "Publiczne"
    Visibility.Unlisted -> "Niepubliczne (dostęp przez link)"
}

const val UNLISTED_BADGE = "Niepubliczne"

const val UNLISTED_HINT =
    "Nagranie nie pojawi się na listach ani w wyszukiwarce — zobaczy je tylko ten, kto ma link."

/** CR14: „Usunięto nagranie „{title}”.” */
fun deletedRecordingMessage(title: String): String = "Usunięto nagranie „$title”."

/** CR15: „1 nagranie”, „3 nagrania”, „5 nagrań”. */
fun recordingsLabel(count: Int): String = "$count ${plural(count, "nagranie", "nagrania", "nagrań")}"

// Playlisty — CR20–CR32 w docs/mobile-spec.md (wzór: frontend/src/lib/{playlists,permissions}.ts).

const val PLAYLIST_NAME_MAX = 100
const val PLAYLIST_DESCRIPTION_MAX = 500
const val PLAYLIST_MAX_RECORDINGS = 200

/** Wynik sprawdzenia pola formularza. */
sealed interface FieldCheck<out T> {
    /** [value] po obcięciu białych znaków. */
    data class Ok<out T>(val value: T) : FieldCheck<T>
    data class Invalid(val message: String) : FieldCheck<Nothing>
}

/** CR20–CR23. Pusta → „Podaj nazwę playlisty”; > 100 punktów kodowych → „Nazwa może mieć najwyżej 100 znaków”. */
fun checkPlaylistName(raw: String): FieldCheck<String> {
    val name = raw.trim()
    return when {
        name.isEmpty() -> FieldCheck.Invalid("Podaj nazwę playlisty")
        name.codePointCount(0, name.length) > PLAYLIST_NAME_MAX ->
            FieldCheck.Invalid("Nazwa może mieć najwyżej $PLAYLIST_NAME_MAX znaków")
        else -> FieldCheck.Ok(name)
    }
}

/** CR24–CR26. Pusty → Ok(null); > 500 punktów kodowych → „Opis może mieć najwyżej 500 znaków”. */
fun checkPlaylistDescription(raw: String): FieldCheck<String?> {
    val description = raw.trim()
    return when {
        description.isEmpty() -> FieldCheck.Ok(null)
        description.codePointCount(0, description.length) > PLAYLIST_DESCRIPTION_MAX ->
            FieldCheck.Invalid("Opis może mieć najwyżej $PLAYLIST_DESCRIPTION_MAX znaków")
        else -> FieldCheck.Ok(description)
    }
}

/** CR27–CR28. Nowa lista z elementem przeniesionym z [from] na [to]; indeks spoza zakresu lub from == to → kopia bez zmian. */
fun <T> moveItem(items: List<T>, from: Int, to: Int): List<T> {
    val result = items.toMutableList()
    if (from !in result.indices || to !in result.indices || from == to) return result
    result.add(to, result.removeAt(from))
    return result
}

/** CR29: „0 nagrań”, „1 nagranie”, „2 nagrania”, „5 nagrań”, „22 nagrania”. */
fun playlistCountLabel(count: Int): String = "$count ${plural(count, "nagranie", "nagrania", "nagrań")}"

/** CR30: tylko właściciel ([ownerId] playlisty). */
fun canEditPlaylist(viewer: User?, ownerId: String): Boolean = viewer != null && viewer.id == ownerId

/** CR31: właściciel lub administrator. */
fun canDeletePlaylist(viewer: User?, ownerId: String): Boolean =
    viewer != null && (viewer.isAdmin || viewer.id == ownerId)

/** CR32: Public → „Publiczna”, Unlisted → „Niepubliczna (dostęp przez link)”. */
fun playlistVisibilityLabel(v: Visibility): String = when (v) {
    Visibility.Public -> "Publiczna"
    Visibility.Unlisted -> "Niepubliczna (dostęp przez link)"
}

const val PLAYLIST_UNLISTED_BADGE = "Niepubliczna"

const val PLAYLIST_UNLISTED_HINT =
    "Playlista będzie dostępna tylko przez link — inni nie zobaczą jej na Twoim profilu."

/** Wpis po usuniętym nagraniu (bez tytułu). */
const val DELETED_RECORDING_ENTRY = "Nagranie zostało usunięte"

/** CR32: „Usunięto playlistę „{name}”.” */
fun deletedPlaylistMessage(name: String): String = "Usunięto playlistę „$name”."
