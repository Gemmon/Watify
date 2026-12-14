package app.watify.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.watify.AppContainer
import app.watify.data.account.SessionState
import app.watify.ui.account.AccountViewModel
import app.watify.ui.account.LoginScreen
import app.watify.ui.account.LoginViewModel
import app.watify.ui.account.RegisterScreen
import app.watify.ui.account.RegisterViewModel
import app.watify.ui.common.deletedPlaylistMessage
import app.watify.ui.common.deletedRecordingMessage
import app.watify.ui.menu.AppMenu
import app.watify.ui.menu.LocalOpenMenu
import app.watify.ui.menu.MenuDestination
import app.watify.ui.playlists.AddRecordingsEffect
import app.watify.ui.playlists.AddRecordingsViewModel
import app.watify.ui.playlists.MyPlaylistsScreen
import app.watify.ui.playlists.MyPlaylistsViewModel
import app.watify.ui.playlists.NewPlaylistScreen
import app.watify.ui.playlists.NewPlaylistViewModel
import app.watify.ui.playlists.PlaylistEffect
import app.watify.ui.playlists.PlaylistScreen
import app.watify.ui.playlists.PlaylistViewModel
import app.watify.ui.profile.ProfilePlaylistsViewModel
import app.watify.ui.recording.AddToPlaylistSheet
import app.watify.ui.recording.FollowState
import app.watify.ui.recording.addToPlaylistMenuAction
import app.watify.ui.recording.followStart
import app.watify.ui.recording.followUpdate
import app.watify.ui.recording.manageMenuActions
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.saveable.Saver
import app.watify.ui.recording.AddToPlaylistViewModel
import app.watify.ui.theme.ThemeViewModel
import app.watify.ui.profile.ProfileScreen
import app.watify.ui.profile.ProfileViewModel
import app.watify.ui.rating.RatingSection
import app.watify.ui.rating.RatingViewModel
import app.watify.ui.recording.RecordingManageEffect
import app.watify.ui.recording.RecordingManageSection
import app.watify.ui.recording.RecordingManageViewModel
import app.watify.ui.recording.RecordingScreen
import app.watify.ui.recording.RecordingViewModel
import app.watify.ui.recordings.RecordingsScreen
import app.watify.ui.recordings.RecordingsViewModel
import app.watify.ui.search.SearchScreen
import app.watify.ui.search.SearchViewModel
import app.watify.ui.social.CommentsSection
import app.watify.ui.social.CommentsViewModel
import app.watify.ui.social.LikeButton
import app.watify.ui.social.LikeViewModel
import app.watify.ui.top.TopRecordingsScreen
import app.watify.ui.top.TopRecordingsViewModel
import app.watify.ui.upload.UploadScreen
import app.watify.ui.upload.UploadViewModel
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.watify.ui.common.WatIcons
import app.watify.ui.menu.MenuEntry
import app.watify.ui.player.LocalPlayerMessages
import app.watify.ui.player.MiniPlayer
import app.watify.ui.player.NotificationPermissionEffect
import app.watify.ui.player.PlayerViewModel
import app.watify.ui.player.QueueSheet
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

@Composable
fun WatifyNavHost(
    container: AppContainer,
    themeViewModel: ThemeViewModel,
    navController: NavHostController = rememberNavController(),
) {
    // Stan sesji wspólny dla całej aplikacji (zakres aktywności).
    val scopeHolder = rememberCoroutineScope()
    val accountViewModel: AccountViewModel = viewModel(
        factory = viewModelFactory { initializer { AccountViewModel(container.accountRepository) } },
    )
    val session by accountViewModel.session.collectAsStateWithLifecycle()
    val isLoggingOut by accountViewModel.isLoggingOut.collectAsStateWithLifecycle()
    val theme by themeViewModel.theme.collectAsStateWithLifecycle()

    // Etap 6: jeden PlayerViewModel na Activity — mini-odtwarzacz, kolejka, Play na listach i playliście.
    val playerVm: PlayerViewModel = viewModel(
        factory = viewModelFactory { initializer { PlayerViewModel(container.musicPlayer) } },
    )
    val playerState by playerVm.state.collectAsStateWithLifecycle()
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    // Etap 7: „⋮ → Dodaj do playlisty” na listach — arkusz dla wskazanego nagrania (tylko zalogowany).
    var addToPlaylistFor by rememberSaveable { mutableStateOf<String?>(null) }
    val onAddToPlaylist: ((String) -> Unit)? =
        if (session is SessionState.LoggedIn) { id -> addToPlaylistFor = id } else null
    val playerSnackbar = remember { SnackbarHostState() }
    val showPlayerMessage: (String) -> Unit = remember(playerSnackbar, scopeHolder) {
        { message ->
            scopeHolder.launch {
                playerSnackbar.currentSnackbarData?.dismiss()
                playerSnackbar.showSnackbar(message)
            }
        }
    }
    // U1: komunikat odtwarzacza (np. pominięte nagranie) → Snackbar, potem dismissNotice.
    LaunchedEffect(playerState.notice) {
        playerState.notice?.let { notice ->
            playerVm.dismissNotice()
            showPlayerMessage(notice)
        }
    }
    NotificationPermissionEffect(playerVm, container.playerStateStore)

    // Szuflada nawigacji z lewej na każdym ekranie: ☰ w górnym pasku (LocalOpenMenu) albo gest.
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = scopeHolder
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentMenu = backStackEntry?.let { menuDestinationOf(it, session) }
    // Menu tylko na głównych oknach; w szczegółach i formularzach — sama strzałka wstecz, bez gestu.
    val menuEnabled = backStackEntry?.destination?.let(::isMainScreen) ?: true
    // Systemowe „wstecz” przy otwartej szufladzie najpierw ją zamyka.
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = menuEnabled || drawerState.isOpen,
        drawerContent = {
            AppMenu(
                session = session,
                isLoggingOut = isLoggingOut,
                theme = theme,
                current = currentMenu,
                onNavigate = { destination ->
                    scope.launch { drawerState.close() }
                    navController.navigateFromMenu(destination, session)
                },
                onLogout = accountViewModel::logout,
                onSelectTheme = themeViewModel::select,
                // U2: „Kolejka” — arkusz, nie ekran (licznik pozycji w kolejce).
                extraMainEntries = listOf(
                    MenuEntry(
                        "Kolejka",
                        WatIcons.Queue,
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            queueOpen = true
                        },
                        badge = playerState.queue.items.size,
                        badgeLabel = "w kolejce",
                    ),
                ),
            )
        },
    ) {
    CompositionLocalProvider(
        LocalOpenMenu provides { scope.launch { drawerState.open() } },
        LocalPlayerMessages provides showPlayerMessage,
    ) {
    // U1: mini-odtwarzacz raz, pod NavHost, na wszystkich ekranach. Gdy jest widoczny, dolne wstawki (pasek
    // nawigacji, klawiatura) do jego wysokości są „zużyte” — Scaffoldy ekranów nie dodają drugiego odstępu.
    // Etap 7: na pełnoekranowym odtwarzaczu mini-odtwarzacz jest ukryty.
    val onPlayerScreen = backStackEntry?.destination?.hasRoute<RecordingRoute>() == true
    val showMiniPlayer = playerState.queue.items.isNotEmpty() && !onPlayerScreen
    val density = LocalDensity.current
    var miniPlayerHeight by remember { mutableStateOf(0.dp) }
    Column(Modifier.fillMaxSize()) {
    Box(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .then(if (showMiniPlayer) Modifier.consumeWindowInsets(PaddingValues(bottom = miniPlayerHeight)) else Modifier),
    ) {
    NavHost(
        navController = navController,
        startDestination = RecordingsRoute,
        // Pod wjeżdżającym / zjeżdżającym odtwarzaczem ekran zostaje widoczny (bez przenikania); inne przejścia
        // jak domyślne w NavHost.
        exitTransition = {
            if (targetState.destination.hasRoute<RecordingRoute>()) ExitTransition.KeepUntilTransitionsFinished
            else fadeOut(tween(DEFAULT_FADE_MS))
        },
        popEnterTransition = {
            if (initialState.destination.hasRoute<RecordingRoute>()) EnterTransition.None
            else fadeIn(tween(DEFAULT_FADE_MS))
        },
    ) {
        composable<RecordingsRoute> { entry ->
            val vm: RecordingsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { RecordingsViewModel(container.recordingsRepository, container.errorTranslator) }
                },
            )
            RecordingsScreen(
                viewModel = vm,
                onOpenRecording = { id -> navController.navigate(RecordingRoute(id)) },
                onUpload = { navController.navigate(UploadRoute) },
                onOpenSearch = { navController.navigate(SearchRoute) },
                onOpenProfile = { userId -> navController.navigate(ProfileRoute(userId)) },
                flash = flashOf(entry, onFlash = vm::refresh),
                onFlashShown = { entry.savedStateHandle[FLASH_KEY] = null },
                player = playerVm,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
        composable<PlaylistsRoute> { entry ->
            val vm: MyPlaylistsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        MyPlaylistsViewModel(container.playlistsRepository, container.accountRepository, container.errorTranslator)
                    }
                },
            )
            MyPlaylistsScreen(
                viewModel = vm,
                onOpenPlaylist = { id -> navController.navigate(PlaylistRoute(id)) },
                onNewPlaylist = { navController.navigate(NewPlaylistRoute) },
                onLogin = { navController.navigate(LoginRoute(ReturnTarget.Back)) },
                onBack = { navController.popBackStack() },
                flash = flashOf(entry, onFlash = vm::refresh),
                onFlashShown = { entry.savedStateHandle[FLASH_KEY] = null },
            )
        }
        composable<NewPlaylistRoute> {
            val vm: NewPlaylistViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        NewPlaylistViewModel(container.playlistsRepository, container.accountRepository, container.errorTranslator)
                    }
                },
            )
            NewPlaylistScreen(
                viewModel = vm,
                onCreated = { id ->
                    navController.navigate(PlaylistRoute(id, addRecordings = true)) {
                        popUpTo<NewPlaylistRoute> { inclusive = true }
                    }
                },
                onRequireLogin = {
                    navController.navigate(LoginRoute(ReturnTarget.Back)) {
                        popUpTo<NewPlaylistRoute> { inclusive = true }
                    }
                },
                onBack = { navController.popBackStack() },
            )
        }
        composable<PlaylistRoute> { entry ->
            val route = entry.toRoute<PlaylistRoute>()
            val vm: PlaylistViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        PlaylistViewModel(
                            playlistId = route.id,
                            playlists = container.playlistsRepository,
                            account = container.accountRepository,
                            translator = container.errorTranslator,
                            startAdding = route.addRecordings,
                        )
                    }
                },
            )
            val addVm: AddRecordingsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        AddRecordingsViewModel(
                            playlistId = route.id,
                            recordings = container.recordingsRepository,
                            playlists = container.playlistsRepository,
                            translator = container.errorTranslator,
                        )
                    }
                },
            )
            // Panel zna bieżącą zawartość (co już jest, czy pełna); dodany wpis trafia do playlisty.
            val playlistState by vm.uiState.collectAsStateWithLifecycle()
            LaunchedEffect(playlistState.playlist) { playlistState.playlist?.let(addVm::onPlaylist) }
            LaunchedEffect(vm, addVm) {
                launch {
                    addVm.effects.collect { effect ->
                        when (effect) {
                            is AddRecordingsEffect.Added -> {
                                vm.onRecordingAdded(effect.entry)
                                // U5: kolejka grana z tej playlisty dostaje wpis na koniec.
                                playerVm.onPlaylistItemAdded(route.id, effect.entry)
                            }
                        }
                    }
                }
                vm.effects.collect { effect ->
                    when (effect) {
                        is PlaylistEffect.Deleted -> navController.afterPlaylistDeleted(effect)
                    }
                }
            }
            PlaylistScreen(
                viewModel = vm,
                addRecordingsViewModel = addVm,
                onOpenRecording = { id -> navController.navigate(RecordingRoute(id)) },
                onOpenProfile = { userId -> navController.navigate(ProfileRoute(userId)) },
                onBack = { navController.popBackStack() },
                player = playerVm,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
        composable<SearchRoute> {
            val vm: SearchViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { SearchViewModel(container.recordingsRepository, container.errorTranslator) }
                },
            )
            SearchScreen(
                viewModel = vm,
                onOpenRecording = { id -> navController.navigate(RecordingRoute(id)) },
                onOpenProfile = { userId -> navController.navigate(ProfileRoute(userId)) },
                onBack = { navController.popBackStack() },
                player = playerVm,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
        composable<ProfileRoute> { entry ->
            val route = entry.toRoute<ProfileRoute>()
            val vm: ProfileViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        ProfileViewModel(route.userId, container.usersRepository, container.accountRepository, container.errorTranslator)
                    }
                },
            )
            val playlistsVm: ProfilePlaylistsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        ProfilePlaylistsViewModel(
                            route.userId, container.playlistsRepository, container.accountRepository, container.errorTranslator,
                        )
                    }
                },
            )
            ProfileScreen(
                viewModel = vm,
                onOpenRecording = { id -> navController.navigate(RecordingRoute(id)) },
                onBack = { navController.popBackStack() },
                flash = flashOf(entry, onFlash = { vm.refresh(); playlistsVm.refresh() }),
                onFlashShown = { entry.savedStateHandle[FLASH_KEY] = null },
                playlistsViewModel = playlistsVm,
                onOpenPlaylist = { id -> navController.navigate(PlaylistRoute(id)) },
                onCreatePlaylist = { navController.navigate(NewPlaylistRoute) },
                player = playerVm,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
        composable<TopRecordingsRoute> {
            val vm: TopRecordingsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { TopRecordingsViewModel(container.ratingsRepository, container.errorTranslator) }
                },
            )
            TopRecordingsScreen(
                viewModel = vm,
                onOpenRecording = { id -> navController.navigate(RecordingRoute(id)) },
                onBack = { navController.popBackStack() },
                onOpenProfile = { userId -> navController.navigate(ProfileRoute(userId)) },
                player = playerVm,
                onAddToPlaylist = onAddToPlaylist,
            )
        }
        composable<RecordingRoute>(
            // Etap 7: pełnoekranowy odtwarzacz wjeżdża od dołu i zjeżdża w dół przy minimalizacji.
            enterTransition = { slideInVertically(tween(PLAYER_SLIDE_MS)) { it } },
            popExitTransition = { slideOutVertically(tween(PLAYER_SLIDE_MS)) { it } },
        ) { entry ->
            val route = entry.toRoute<RecordingRoute>()
            // NF: ekran śledzi bieżący utwór kolejki — shownId zmienia się po Następne / Poprzednie / końcu utworu.
            val currentId = playerState.current?.id
            var follow by rememberSaveable(stateSaver = FollowStateSaver) {
                mutableStateOf(followStart(route.id, currentId))
            }
            LaunchedEffect(currentId) { follow = followUpdate(follow, currentId) }
            val shownId = follow.shownId

            // Wszystkie VM ekranu z kluczem po pokazywanym id — zmiana shownId podmienia całą zawartość.
            val vm: RecordingViewModel = viewModel(
                key = "rec-$shownId",
                factory = viewModelFactory {
                    initializer {
                        RecordingViewModel(
                            recordingId = shownId,
                            recordings = container.recordingsRepository,
                            player = container.musicPlayer,
                            translator = container.errorTranslator,
                        )
                    }
                },
            )
            val ratingVm: RatingViewModel = viewModel(
                key = "rating-$shownId",
                factory = viewModelFactory {
                    initializer {
                        RatingViewModel(shownId, container.ratingsRepository, container.accountRepository, container.errorTranslator)
                    }
                },
            )
            val likeVm: LikeViewModel = viewModel(
                key = "like-$shownId",
                factory = viewModelFactory {
                    initializer {
                        LikeViewModel(shownId, container.likesRepository, container.accountRepository, container.errorTranslator)
                    }
                },
            )
            val commentsVm: CommentsViewModel = viewModel(
                key = "comments-$shownId",
                factory = viewModelFactory {
                    initializer {
                        CommentsViewModel(shownId, container.commentsRepository, container.accountRepository, container.errorTranslator)
                    }
                },
            )
            val manageVm: RecordingManageViewModel = viewModel(
                key = "manage-$shownId",
                factory = viewModelFactory {
                    initializer {
                        RecordingManageViewModel(shownId, container.recordingsRepository, container.accountRepository, container.errorTranslator)
                    }
                },
            )
            val addToPlaylistVm: AddToPlaylistViewModel = viewModel(
                key = "add-to-playlist-$shownId",
                factory = viewModelFactory {
                    initializer {
                        AddToPlaylistViewModel(
                            shownId,
                            container.playlistsRepository,
                            container.accountRepository,
                            container.errorTranslator,
                            onAdded = playerVm::onPlaylistItemAdded,
                        )
                    }
                },
            )
            // Etap 5: po edycji świeże szczegóły; po usunięciu — profil właściciela albo lista (administrator).
            LaunchedEffect(manageVm, vm) {
                manageVm.effects.collect { effect ->
                    when (effect) {
                        is RecordingManageEffect.Updated -> vm.reload()
                        is RecordingManageEffect.Deleted -> navController.afterRecordingDeleted(effect)
                    }
                }
            }

            // RL5–RL7: zmiana sesji (np. powrót z logowania) przeładowuje szczegóły — własna ocena, polubienie.
            LaunchedEffect(vm, session) {
                if (session !is SessionState.Loading) {
                    vm.onSessionChanged((session as? SessionState.LoggedIn)?.user?.id)
                }
            }

            // Akcja gościa → logowanie; Done(Back) wraca na to samo nagranie.
            val requireLogin by rememberUpdatedState { navController.navigate(LoginRoute(ReturnTarget.Back)) }
            LaunchedEffect(ratingVm, likeVm, commentsVm) {
                merge(ratingVm.effects, likeVm.effects, commentsVm.effects).collect { requireLogin() }
            }

            // Wczytane nagranie → VM zależne od jego danych (uprawnienia, średnia, licznik polubień).
            val recordingState by vm.uiState.collectAsStateWithLifecycle()
            val recording = recordingState.recording
            LaunchedEffect(recording, manageVm, ratingVm, likeVm) {
                if (recording != null) {
                    manageVm.onRecording(recording)
                    ratingVm.onRecording(recording)
                    likeVm.onRecording(recording)
                }
            }

            val openProfile = { userId: String -> navController.navigate(ProfileRoute(userId)) }
            RecordingScreen(
                viewModel = vm,
                // Podwójne dotknięcie / gest + chevron nie zdejmują ekranu spod odtwarzacza.
                onMinimize = { if (navController.currentBackStackEntry == entry) navController.popBackStack() },
                onOpenProfile = openProfile,
                onOpenQueue = { queueOpen = true },
                menuActions = listOfNotNull(addToPlaylistMenuAction(addToPlaylistVm)) + manageMenuActions(manageVm),
                like = { LikeButton(likeVm) },
                manage = {
                    RecordingManageSection(manageVm)
                    AddToPlaylistSheet(addToPlaylistVm)
                },
                social = {
                    RatingSection(ratingVm)
                    CommentsSection(commentsVm, onOpenProfile = openProfile)
                },
            )
        }
        composable<UploadRoute> {
            val vm: UploadViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        UploadViewModel(container.uploadRepository, container.accountRepository, container.errorTranslator)
                    }
                },
            )
            UploadScreen(
                viewModel = vm,
                files = container.files,
                onRequireLogin = {
                    navController.navigate(LoginRoute(ReturnTarget.Upload)) {
                        popUpTo<UploadRoute> { inclusive = true }
                    }
                },
                onUploaded = { id ->
                    navController.navigate(RecordingRoute(id)) {
                        popUpTo<UploadRoute> { inclusive = true }
                    }
                },
                onBack = { navController.popBackStack() },
            )
        }
        composable<LoginRoute> { entry ->
            val route = entry.toRoute<LoginRoute>()
            val vm: LoginViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { LoginViewModel(container.accountRepository, container.errorTranslator, route.returnTo) }
                },
            )
            LoginScreen(
                viewModel = vm,
                onDone = { target -> navController.finishAuth(target) },
                onRegister = { navController.navigate(RegisterRoute(route.returnTo)) },
                onBack = { navController.popBackStack() },
            )
        }
        composable<RegisterRoute> { entry ->
            val route = entry.toRoute<RegisterRoute>()
            val vm: RegisterViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        RegisterViewModel(container.accountRepository, container.errorTranslator, route.returnTo)
                    }
                },
            )
            RegisterScreen(
                viewModel = vm,
                onDone = { target -> navController.finishAuth(target) },
                onLogin = {
                    // Wejście z ekranu logowania — wracamy do niego zamiast dokładać kolejny.
                    if (navController.previousBackStackEntry?.destination?.hasRoute<LoginRoute>() == true) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(LoginRoute(route.returnTo)) {
                            popUpTo<RegisterRoute> { inclusive = true }
                        }
                    }
                },
                onBack = { navController.popBackStack() },
            )
        }
    }
    // Bez mini-odtwarzacza (np. na pełnoekranowym) Snackbar nad paskiem nawigacji systemu.
    SnackbarHost(playerSnackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars))
    }
    if (showMiniPlayer) {
        MiniPlayer(
            state = playerState,
            onPlayPause = playerVm::togglePlayPause,
            onNext = playerVm::next,
            onOpenQueue = { queueOpen = true },
            onOpenRecording = { id -> navController.navigate(RecordingRoute(id)) { launchSingleTop = true } },
            modifier = Modifier.onSizeChanged { miniPlayerHeight = with(density) { it.height.toDp() } },
        )
    }
    }
    }
    }
    addToPlaylistFor?.let { id ->
        ListAddToPlaylistSheet(container, id, playerVm, onClosed = { addToPlaylistFor = null })
    }
    if (queueOpen) {
        QueueSheet(
            player = playerVm,
            onDismiss = { queueOpen = false },
        )
    }
}

/** Arkusz „Dodaj do playlisty” otwierany z menu wiersza listy (etap 7); zamknięcie → [onClosed]. */
@Composable
private fun ListAddToPlaylistSheet(
    container: AppContainer,
    recordingId: String,
    playerVm: PlayerViewModel,
    onClosed: () -> Unit,
) {
    val vm: AddToPlaylistViewModel = viewModel(
        key = "list-add-to-playlist-$recordingId",
        factory = viewModelFactory {
            initializer {
                AddToPlaylistViewModel(
                    recordingId,
                    container.playlistsRepository,
                    container.accountRepository,
                    container.errorTranslator,
                    onAdded = playerVm::onPlaylistItemAdded,
                )
            }
        },
    )
    val state by vm.uiState.collectAsStateWithLifecycle()
    var opened by rememberSaveable(recordingId) { mutableStateOf(false) }
    LaunchedEffect(vm) {
        vm.open()
        opened = true
    }
    // Arkusz zamknięty (przeciągnięcie, „Gotowe”) albo niedostępny (np. wylogowanie) → zwalniamy stan.
    LaunchedEffect(opened, state.isOpen, state.isAvailable) {
        if (opened && (!state.isOpen || !state.isAvailable)) onClosed()
    }
    AddToPlaylistSheet(vm)
}

/** Czas przejścia domyślnego w NavHost (fadeIn / fadeOut). */
private const val DEFAULT_FADE_MS = 700

/** Wjazd / zjazd pełnoekranowego odtwarzacza. */
private const val PLAYER_SLIDE_MS = 300

/** NF: stan śledzenia w `rememberSaveable` (przeżywa obrót i odtworzenie procesu). */
private val FollowStateSaver = Saver<FollowState, List<Any>>(
    save = { listOf(it.shownId, it.following) },
    restore = { FollowState(it[0] as String, it[1] as Boolean) },
)

/** Po zalogowaniu/rejestracji: zdejmuje ekrany kont (logowanie i ewentualnie rejestrację) i przechodzi do celu. */
private fun NavHostController.finishAuth(target: ReturnTarget) {
    if (!popBackStack<LoginRoute>(inclusive = true)) popBackStack<RegisterRoute>(inclusive = true)
    if (target == ReturnTarget.Upload) navigate(UploadRoute)
}

/**
 * Komunikat jednorazowy wpisu ([FLASH_KEY]) — ustawia go [afterRecordingDeleted]. Pojawienie się
 * komunikatu odświeża dane ekranu ([onFlash]); ekran czyści klucz po pokazaniu Snackbara.
 */
@Composable
private fun flashOf(entry: NavBackStackEntry, onFlash: () -> Unit): String? {
    val flash by entry.savedStateHandle.getStateFlow<String?>(FLASH_KEY, null).collectAsState()
    val currentOnFlash by rememberUpdatedState(onFlash)
    LaunchedEffect(flash) { if (flash != null) currentOnFlash() }
    return flash
}

/**
 * Po usunięciu nagrania (tabela nawigacji etapu 5): właściciel wraca do swojego profilu (jeśli jest
 * na stosie) albo profil zastępuje ekran nagrania; administrator wraca do listy najnowszych.
 */
private fun NavHostController.afterRecordingDeleted(effect: RecordingManageEffect.Deleted) {
    val message = deletedRecordingMessage(effect.title)
    if (effect.byOwner) {
        val profile = ProfileRoute(effect.ownerId)
        if (!popBackStack(profile, inclusive = false)) {
            navigate(profile) { popUpTo<RecordingRoute> { inclusive = true } }
        }
    } else {
        popBackStack<RecordingsRoute>(inclusive = false)
    }
    currentBackStackEntry?.savedStateHandle?.set(FLASH_KEY, message)
}

/**
 * Pozycja szuflady → nawigacja. Ekran startowy (Najnowsze) zostaje na dole stosu: wybrany ekran
 * kładzie się na nim (bez duplikatów), więc „wstecz” zawsze wraca do listy najnowszych.
 */
private fun NavHostController.navigateFromMenu(destination: MenuDestination, session: SessionState) {
    val route: Any = when (destination) {
        MenuDestination.Recordings -> {
            popBackStack<RecordingsRoute>(inclusive = false)
            return
        }
        MenuDestination.Top -> TopRecordingsRoute
        MenuDestination.Upload -> UploadRoute
        MenuDestination.MyPlaylists -> PlaylistsRoute
        MenuDestination.NewPlaylist -> NewPlaylistRoute
        MenuDestination.MyProfile -> (session as? SessionState.LoggedIn)?.let { ProfileRoute(it.user.id) } ?: return
        MenuDestination.Login -> LoginRoute(ReturnTarget.Back)
        MenuDestination.Register -> RegisterRoute(ReturnTarget.Back)
    }
    navigate(route) {
        popUpTo<RecordingsRoute> { inclusive = false }
        launchSingleTop = true
    }
}

/**
 * Po usunięciu playlisty: właściciel wraca do „Moich playlist” (jeśli są na stosie, inaczej
 * zastępują ekran playlisty); administrator — do listy najnowszych. Snackbar „Usunięto playlistę „…”.”.
 */
private fun NavHostController.afterPlaylistDeleted(effect: PlaylistEffect.Deleted) {
    val message = deletedPlaylistMessage(effect.name)
    if (effect.byOwner) {
        if (!popBackStack<PlaylistsRoute>(inclusive = false)) {
            navigate(PlaylistsRoute) { popUpTo<PlaylistRoute> { inclusive = true } }
        }
    } else {
        popBackStack<RecordingsRoute>(inclusive = false)
    }
    currentBackStackEntry?.savedStateHandle?.set(FLASH_KEY, message)
}

/** Pozycja szuflady odpowiadająca bieżącemu ekranowi (zaznaczenie w menu); null — ekran spoza menu. */
private fun menuDestinationOf(entry: NavBackStackEntry, session: SessionState): MenuDestination? {
    val d = entry.destination
    return when {
        d.hasRoute<RecordingsRoute>() -> MenuDestination.Recordings
        d.hasRoute<TopRecordingsRoute>() -> MenuDestination.Top
        d.hasRoute<UploadRoute>() -> MenuDestination.Upload
        d.hasRoute<PlaylistsRoute>() -> MenuDestination.MyPlaylists
        d.hasRoute<NewPlaylistRoute>() -> MenuDestination.NewPlaylist
        d.hasRoute<LoginRoute>() -> MenuDestination.Login
        d.hasRoute<RegisterRoute>() -> MenuDestination.Register
        d.hasRoute<ProfileRoute>() ->
            MenuDestination.MyProfile.takeIf { entry.toRoute<ProfileRoute>().userId == (session as? SessionState.LoggedIn)?.user?.id }
        else -> null
    }
}

/** Główne okna z menu (☰ i gest): listy i profil. Szczegóły i formularze menu nie mają. */
private fun isMainScreen(destination: NavDestination): Boolean =
    destination.hasRoute<RecordingsRoute>() || destination.hasRoute<TopRecordingsRoute>() ||
        destination.hasRoute<PlaylistsRoute>() || destination.hasRoute<SearchRoute>() ||
        destination.hasRoute<ProfileRoute>()
