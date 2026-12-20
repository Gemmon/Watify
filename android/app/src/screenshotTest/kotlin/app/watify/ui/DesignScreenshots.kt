package app.watify.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.session.User
import app.watify.core.settings.ThemeChoice
import app.watify.core.settings.TempoTickStore
import app.watify.data.Page
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.home.HomeRepository
import app.watify.data.home.Shelf
import app.watify.data.home.ShelfKind
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistVisibility
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.tracks.BpmRange
import app.watify.data.tracks.GenreInfo
import app.watify.data.tracks.Track
import app.watify.data.tracks.TracksRepository
import app.watify.data.users.UserNames
import app.watify.player.MusicPlayer
import app.watify.player.PlaybackStatus
import app.watify.player.PlayerUiState
import app.watify.player.queue.QueueState
import app.watify.player.queue.trackFrom
import app.watify.ui.browse.BrowseScreen
import app.watify.ui.browse.BrowseViewModel
import app.watify.ui.common.ActionButton
import app.watify.ui.common.ChoiceChip
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.OwnListViewModel
import app.watify.ui.common.PlaylistCoversPreviewContent
import app.watify.ui.common.PlaylistListItem
import app.watify.ui.common.PlaylistVisibilityChooser
import app.watify.ui.common.SecondaryButton
import app.watify.ui.home.HomeScreen
import app.watify.ui.home.HomeViewModel
import app.watify.ui.menu.AppMenu
import app.watify.ui.menu.AppMenuPreviewContent
import app.watify.ui.menu.MenuPlaylists
import app.watify.ui.player.PlayerViewModel
import app.watify.ui.playlists.AddTracksViewModel
import app.watify.ui.playlists.MyPlaylistsScreen
import app.watify.ui.playlists.PlaylistScreen
import app.watify.ui.playlists.PlaylistViewModel
import app.watify.ui.theme.WatifyTheme
import app.watify.ui.tracks.RowActions
import app.watify.ui.tracks.TrackListPreviewContent
import java.lang.reflect.Proxy
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.setMain

// Whole screens and shared controls over canned data, to compare the app with the web (#144).

/** An interface that answers [answers] by method name. Any other suspending call never returns. */
private inline fun <reified T : Any> stub(answers: Map<String, Any?> = emptyMap()): T = Proxy.newProxyInstance(
    T::class.java.classLoader, arrayOf(T::class.java),
) { _, method, _ -> if (method.name in answers) answers[method.name] else COROUTINE_SUSPENDED } as T

/** The renderer has no running main thread, so a view model would stay at its loading state. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun <T> ready(create: () -> T): T {
    Dispatchers.setMain(Dispatchers.Unconfined)
    return create()
}

private const val ME = "u1"

private val tracks = listOf(
    Track(
        id = "00000000-0000-0000-0000-000000000000", title = "Night studio", authorName = "Ala Kowalska",
        durationSeconds = 214.0, createdAtMillis = 1_764_000_000_000, ownerId = ME,
        genre = "Electronic", style = "House", bpm = 124.0,
    ),
    Track(
        id = "3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f", title = "VU lamps, a rehearsal with a very long title",
        authorName = "Jan", durationSeconds = 3725.0, createdAtMillis = 1_763_900_000_000, ownerId = "u2",
        genre = "Jazz", bpm = 92.5,
    ),
    Track(
        id = "d8e1f0a2-5c6b-4f7e-8a9d-0b1c2d3e4f50", title = "Tape noise", authorName = "Zażółć Gęślą",
        durationSeconds = 59.0, createdAtMillis = 1_763_800_000_000, ownerId = "u3",
    ),
)

private fun playlist(id: String, title: String, visibility: PlaylistVisibility, count: Int, removed: Boolean = false) =
    Playlist(id, title, visibility, ownerId = ME, trackCount = count, isRemoved = removed)

private val playlists = listOf(
    playlist("0193a1f0-0000-7000-8000-000000000001", "Evening", PlaylistVisibility.Public, 12),
    playlist("0193a1f0-0000-7000-8000-000000000002", "For the trip to the mountains with everybody", PlaylistVisibility.Unlisted, 1),
    playlist("0193a1f0-0000-7000-8000-000000000003", "Sketches", PlaylistVisibility.Private, 0),
    playlist("0193a1f0-0000-7000-8000-000000000004", "Taken down", PlaylistVisibility.Public, 3, removed = true),
)

private val translator = object : ErrorTranslator {
    override fun translate(failure: app.watify.core.ApiFailure) = "Something went wrong. Try again in a moment."
    override fun string(id: Int, vararg arguments: Any) = translate(app.watify.core.ApiFailure.Network)
}

private val signedIn = SessionState.LoggedIn(User(id = ME, email = "ala@example.com", displayName = "Ala Kowalska"))

private fun account(session: SessionState = signedIn): AccountRepository =
    stub(mapOf("getSession" to MutableStateFlow(session)))

private fun tracksRepository(): TracksRepository = stub(
    mapOf(
        "list" to ApiResult.Success(Page(tracks, null)),
        "genres" to ApiResult.Success(listOf(GenreInfo("Electronic", 24, listOf("House")), GenreInfo("Jazz", 8, emptyList()))),
        "bpmRanges" to ApiResult.Success(listOf(BpmRange("90-110", 90.0, 110.0, 5), BpmRange("110-130", 110.0, 130.0, 12))),
    ),
)

/** Plays the second track. */
private fun player() = PlayerViewModel(
    stub<MusicPlayer>(
        mapOf(
            "getState" to MutableStateFlow(
                PlayerUiState(QueueState(tracks.map { trackFrom(it, uid = it.id) }, 1), status = PlaybackStatus.Playing),
            ),
        ),
    ),
)

@Composable
private fun actions() = remember { RowActions(ready { player() }, {}, {}, {}) }

@Composable
private fun Library(items: List<Playlist> = playlists) {
    val viewModel = remember { ready {
        OwnListViewModel(account(), translator, Playlist::id) { ApiResult.Success(Page(items, null)) }
    } }
    MyPlaylistsScreen(viewModel, {}, {}, {}, flash = null, onFlashShown = {})
}

private object TickOn : TempoTickStore {
    override val on = MutableStateFlow(true)
    override suspend fun load() = true
    override suspend fun set(on: Boolean) = Unit
}

@Composable
private fun PlaylistPage(
    playlist: Playlist = playlists[1],
    entries: List<Track> = tracks,
    session: SessionState = signedIn,
) {
    val viewModels = remember { ready {
        val repository: PlaylistsRepository = stub(
            mapOf(
                "get" to ApiResult.Success(playlist.copy(trackCount = entries.size)),
                "entries" to ApiResult.Success(entries.mapIndexed { i, track -> PlaylistEntry(i, track) }),
            ),
        )
        val names = UserNames { ids -> ids.associateWith { "Ala Kowalska" } }
        PlaylistViewModel(playlist.id, repository, names, account(session), translator) to
            AddTracksViewModel(playlist.id, tracksRepository(), repository, translator, TickOn)
    } }
    val player = remember { ready { player() } }
    PlaylistScreen(
        viewModels.first, viewModels.second, {}, {}, {}, player,
        onAddToPlaylist = {}, onReport = if (session == signedIn) null else ({}),
    )
}

@Composable
private fun Home() {
    val viewModel = remember { ready {
        HomeViewModel(
            stub<HomeRepository>(
                mapOf(
                    "shelf" to ApiResult.Success(Shelf(ShelfKind.ForYou, tracks)),
                    "feed" to ApiResult.Success(Page(emptyList<Track>(), null)),
                    "onboardingGenres" to ApiResult.Success(listOf("Electronic", "Jazz", "Rock")),
                ),
            ),
            tracksRepository(), account(), translator,
        )
    } }
    HomeScreen(viewModel, actions(), {}, {}, {}, {})
}

@Composable
private fun Browse() {
    val viewModel = remember { ready { BrowseViewModel(tracksRepository(), translator) } }
    BrowseScreen(viewModel, actions())
}

@Composable
private fun Controls() = Surface(color = MaterialTheme.colorScheme.background) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton({}) { Text("Save") }
            SecondaryButton({}) { Text("Cancel") }
            LinkButton({}) { Text("Forgot password") }
            ActionButton({}, enabled = false) { Text("Saving…") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceChip("All genres", true, {})
            ChoiceChip("Jazz (8)", false, {})
        }
        OutlinedTextField("Evening", {}, label = { Text("Title") }, supportingText = { Text("7/100") })
        OutlinedTextField("", {}, label = { Text("Title") }, isError = true, supportingText = { Text("Enter a title.") })
        ErrorMessage("Something went wrong. Try again in a moment.")
        PlaylistVisibilityChooser(PlaylistVisibility.Unlisted, {})
    }
}

@Composable
private fun Rows() = Surface(color = MaterialTheme.colorScheme.background) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        playlists.forEach { PlaylistListItem(it, {}) }
    }
}

@Composable
private fun GuestDrawer() = AppMenu(SessionState.Guest, false, ThemeChoice.System, null, {}, {}, {})

@Composable
private fun DrawerWith(playlists: MenuPlaylists) = AppMenuPreviewContent(playlists)

private val drawerPlaylists = MenuPlaylists.Shown(
    List(8) { i -> playlists[i % 3].let { it.copy(id = it.id + i, title = if (i < 3) it.title else "Mix $i") } }, total = 11,
)

@Composable
private fun GuestHome() {
    val viewModel = remember { ready {
        HomeViewModel(
            stub<HomeRepository>(mapOf("shelf" to ApiResult.Success(Shelf(ShelfKind.ForYou, tracks)))),
            tracksRepository(), account(SessionState.Guest), translator,
        )
    } }
    HomeScreen(viewModel, actions(), {}, {}, {}, {})
}

private const val W = 360
private const val H = 760

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = H)
@Composable
fun LibraryLight() = WatifyTheme(ThemeChoice.Light) { Library() }

@PreviewTest
@Preview(name = "dark", widthDp = W, heightDp = H)
@Composable
fun LibraryDark() = WatifyTheme(ThemeChoice.Dark) { Library() }

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = H)
@Composable
fun LibraryEmptyLight() = WatifyTheme(ThemeChoice.Light) { Library(emptyList()) }

@PreviewTest
@Preview(name = "light", widthDp = W)
@Composable
fun PlaylistRowsLight() = WatifyTheme(ThemeChoice.Light) { Rows() }

@PreviewTest
@Preview(name = "dark", widthDp = W)
@Composable
fun PlaylistRowsDark() = WatifyTheme(ThemeChoice.Dark) { Rows() }

@PreviewTest
@Preview(name = "large-font", widthDp = W, fontScale = 2f)
@Composable
fun PlaylistRowsLargeFont() = WatifyTheme(ThemeChoice.Light) { Rows() }

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = H)
@Composable
fun PlaylistPageLight() = WatifyTheme(ThemeChoice.Light) { PlaylistPage() }

@PreviewTest
@Preview(name = "dark", widthDp = W, heightDp = H)
@Composable
fun PlaylistPageDark() = WatifyTheme(ThemeChoice.Dark) { PlaylistPage() }

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = H)
@Composable
fun PlaylistPageEmptyLight() = WatifyTheme(ThemeChoice.Light) { PlaylistPage(playlists[2], emptyList()) }

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = H)
@Composable
fun PlaylistPageGuestLight() = WatifyTheme(ThemeChoice.Light) { PlaylistPage(playlists[0], session = SessionState.Guest) }

@PreviewTest
@Preview(name = "large-font", widthDp = W, heightDp = H, fontScale = 2f)
@Composable
fun PlaylistPageLargeFont() = WatifyTheme(ThemeChoice.Light) { PlaylistPage() }

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = H)
@Composable
fun HomeLight() = WatifyTheme(ThemeChoice.Light) { Home() }

@PreviewTest
@Preview(name = "dark", widthDp = W, heightDp = H)
@Composable
fun HomeDark() = WatifyTheme(ThemeChoice.Dark) { Home() }

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = H)
@Composable
fun BrowseLight() = WatifyTheme(ThemeChoice.Light) { Browse() }

@PreviewTest
@Preview(name = "dark", widthDp = W, heightDp = H)
@Composable
fun BrowseDark() = WatifyTheme(ThemeChoice.Dark) { Browse() }

@PreviewTest
@Preview(name = "light", widthDp = W)
@Composable
fun ControlsLight() = WatifyTheme(ThemeChoice.Light) { Controls() }

@PreviewTest
@Preview(name = "dark", widthDp = W)
@Composable
fun ControlsDark() = WatifyTheme(ThemeChoice.Dark) { Controls() }

@PreviewTest
@Preview(name = "guest", widthDp = W, heightDp = H)
@Composable
fun DrawerGuestLight() = WatifyTheme(ThemeChoice.Light) { GuestDrawer() }

@PreviewTest
@Preview(name = "light", widthDp = W)
@Composable
fun PlaylistCoversLight() = WatifyTheme(ThemeChoice.Light) { PlaylistCoversPreviewContent() }

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = 1300)
@Composable
fun DrawerPlaylistsLight() = WatifyTheme(ThemeChoice.Light) { DrawerWith(drawerPlaylists) }

@PreviewTest
@Preview(name = "light", widthDp = W)
@Composable
fun ListPausedLight() = WatifyTheme(ThemeChoice.Light) { TrackListPreviewContent(currentIndex = 1, isPlaying = false) }

@PreviewTest
@Preview(name = "light", widthDp = W, heightDp = H)
@Composable
fun HomeGuestLight() = WatifyTheme(ThemeChoice.Light) { GuestHome() }

@PreviewTest
@Preview(name = "dark", widthDp = W)
@Composable
fun PlaylistCoversDark() = WatifyTheme(ThemeChoice.Dark) { PlaylistCoversPreviewContent() }

@PreviewTest
@Preview(name = "dark", widthDp = W, heightDp = 1300)
@Composable
fun DrawerPlaylistsDark() = WatifyTheme(ThemeChoice.Dark) { DrawerWith(drawerPlaylists) }

@PreviewTest
@Preview(name = "dark", widthDp = W)
@Composable
fun ListPausedDark() = WatifyTheme(ThemeChoice.Dark) { TrackListPreviewContent(currentIndex = 1, isPlaying = false) }

@PreviewTest
@Preview(name = "dark", widthDp = W, heightDp = H)
@Composable
fun HomeGuestDark() = WatifyTheme(ThemeChoice.Dark) { GuestHome() }

@PreviewTest
@Preview(name = "error", widthDp = W, heightDp = H)
@Composable
fun DrawerPlaylistsError() = WatifyTheme(ThemeChoice.Light) { DrawerWith(MenuPlaylists.Failed) }

@PreviewTest
@Preview(name = "large-font", widthDp = W, heightDp = 1600, fontScale = 2f)
@Composable
fun DrawerPlaylistsLargeFont() = WatifyTheme(ThemeChoice.Light) { DrawerWith(drawerPlaylists) }
