package app.watify.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.watify.AppContainer
import app.watify.BuildConfig
import app.watify.R
import app.watify.core.session.User
import app.watify.data.account.SessionState
import app.watify.data.history.HistoryEntry
import app.watify.data.legal.LegalDoc
import app.watify.data.playlists.Playlist
import app.watify.data.safety.ReportTarget
import app.watify.data.social.Comment
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackStatus
import app.watify.data.users.FollowList
import app.watify.player.PlayerUiState
import app.watify.player.queue.ListenSource
import app.watify.ui.account.AccountViewModel
import app.watify.ui.account.ForgotPasswordScreen
import app.watify.ui.account.ForgotPasswordViewModel
import app.watify.ui.account.LoginScreen
import app.watify.ui.account.LoginViewModel
import app.watify.ui.account.RegisterScreen
import app.watify.ui.account.RegisterViewModel
import app.watify.ui.account.TermsDialog
import app.watify.ui.account.TermsViewModel
import app.watify.ui.browse.BrowseScreen
import app.watify.ui.browse.BrowseViewModel
import app.watify.ui.common.ConfirmDialog
import app.watify.ui.common.OwnListViewModel
import app.watify.ui.common.WatIcons
import app.watify.ui.history.HistoryScreen
import app.watify.ui.home.HomeScreen
import app.watify.ui.home.HomeViewModel
import app.watify.ui.legal.LegalScreen
import app.watify.ui.legal.LegalViewModel
import app.watify.ui.menu.AppMenu
import app.watify.ui.menu.LocalOpenMenu
import app.watify.ui.menu.MENU_PLAYLISTS_READ
import app.watify.ui.menu.MenuDestination
import app.watify.ui.menu.menuPlaylists
import app.watify.ui.player.LocalPlayerMessages
import app.watify.ui.player.MiniPlayer
import app.watify.ui.player.NotificationPermissionEffect
import app.watify.ui.player.PlaybackSpeedViewModel
import app.watify.ui.player.QueueSection
import app.watify.ui.player.PlayerViewModel
import app.watify.ui.playlists.AddTracksViewModel
import app.watify.ui.playlists.MyPlaylistsScreen
import app.watify.ui.playlists.NewPlaylistScreen
import app.watify.ui.playlists.NewPlaylistViewModel
import app.watify.ui.playlists.PlaylistEffect
import app.watify.ui.playlists.PlaylistScreen
import app.watify.ui.playlists.PlaylistViewModel
import app.watify.ui.profile.ProfileEffect
import app.watify.ui.profile.ProfileScreen
import app.watify.ui.profile.ProfileViewModel
import app.watify.ui.safety.ReportDialog
import app.watify.ui.safety.ReportSubject
import app.watify.ui.safety.ReportViewModel
import app.watify.ui.search.SearchScreen
import app.watify.ui.search.SearchViewModel
import app.watify.ui.settings.MyReportsScreen
import app.watify.ui.settings.MyReportsViewModel
import app.watify.ui.settings.SettingsScreen
import app.watify.ui.settings.SettingsViewModel
import app.watify.ui.update.UpdateDialog
import app.watify.ui.update.UpdateViewModel
import app.watify.ui.update.apkDownloadUrl
import app.watify.ui.update.SOURCE_CODE_URL
import app.watify.ui.update.licensesUrl
import app.watify.ui.update.openInBrowser
import app.watify.ui.social.CommentsSection
import app.watify.ui.social.CommentsViewModel
import app.watify.ui.social.LikeButton
import app.watify.ui.social.LikeViewModel
import app.watify.ui.theme.ThemeViewModel
import app.watify.ui.track.AddToPlaylistSheet
import app.watify.ui.track.AddToPlaylistViewModel
import app.watify.ui.track.FollowState
import app.watify.ui.track.PlayerMenuAction
import app.watify.ui.track.TrackEditEffect
import app.watify.ui.track.TrackEditDialogs
import app.watify.ui.track.TrackEditViewModel
import app.watify.ui.track.TrackOwnerSection
import app.watify.ui.track.TrackOwnerViewModel
import app.watify.ui.track.TrackScreen
import app.watify.ui.track.TrackViewModel
import app.watify.ui.track.UploaderEffect
import app.watify.ui.track.UploaderUiState
import app.watify.ui.track.UploaderViewModel
import app.watify.ui.track.followStart
import app.watify.ui.track.followUpdate
import app.watify.ui.tracks.LikesScreen
import app.watify.ui.tracks.LocalBlockedUsers
import app.watify.ui.tracks.LocalTrackReport
import app.watify.ui.tracks.LocalUserId
import app.watify.ui.tracks.RowActions
import app.watify.ui.upload.MyUploadsScreen
import app.watify.ui.upload.MyUploadsViewModel
import app.watify.ui.upload.UploadScreen
import app.watify.ui.upload.UploadViewModel
import app.watify.ui.users.UserListScreen
import app.watify.ui.users.UserListViewModel
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The whole app: the drawer, the screens, and the player under them. */
@Composable
fun WatifyNavHost(
    container: AppContainer,
    themeViewModel: ThemeViewModel,
    navController: NavHostController = rememberNavController(),
    /** A playlist to open from a shared link (D-087); set back to null once it is open. */
    playlistLinks: MutableStateFlow<String?> = MutableStateFlow(null),
) {
    val scope = rememberCoroutineScope()
    val accountViewModel = vm { AccountViewModel(container.accountRepository, container::beforeLogout) }
    val session by accountViewModel.session.collectAsStateWithLifecycle()
    val isLoggingOut by accountViewModel.isLoggingOut.collectAsStateWithLifecycle()
    val theme by themeViewModel.theme.collectAsStateWithLifecycle()
    val blocked by container.safetyRepository.justBlocked.collectAsStateWithLifecycle()
    val user = (session as? SessionState.LoggedIn)?.user
    // A shared playlist link, when the app starts or while it runs (D-087).
    val linkedPlaylist by playlistLinks.collectAsStateWithLifecycle()
    LaunchedEffect(linkedPlaylist) {
        val id = linkedPlaylist ?: return@LaunchedEffect
        playlistLinks.value = null
        navController.navigate(PlaylistRoute(id)) { launchSingleTop = true }
    }

    // The update check (V1): when the app starts and each time it comes back to the foreground.
    val updateVm = vm { UpdateViewModel(container.updateChecker) }
    val updateState by updateVm.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, updateVm) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { updateVm.onForeground() }
    }
    val uriHandler = LocalUriHandler.current
    // V4: the browser downloads and installs it; the app has no install permission.
    val downloadUpdate: () -> Unit = {
        if (openInBrowser(uriHandler::openUri, apkDownloadUrl(BuildConfig.WEB_BASE_URL))) updateVm.dismiss()
    }

    val playerVm = vm { PlayerViewModel(container.musicPlayer) }
    // The position in it changes twice a second, so only the player bar reads the whole state; this function
    // reads the parts it needs, and runs again only when one of them changes.
    val playerState = playerVm.state.collectAsStateWithLifecycle()
    val hasQueue by remember { derivedStateOf { playerState.value.queue.items.isNotEmpty() } }
    val playerNotice by remember { derivedStateOf { playerState.value.notice } }
    // The mini player's heart follows the current track (D-086); a guest's tap leads to the login.
    val miniTrackId by remember {
        derivedStateOf { playerState.value.let { it.current?.id ?: it.queue.items.firstOrNull()?.id } }
    }
    val miniLikeVm = vm("like-mini") {
        LikeViewModel(miniTrackId.orEmpty(), container.likesRepository, container.accountRepository, container.errorTranslator)
    }
    LaunchedEffect(miniTrackId) { miniTrackId?.let(miniLikeVm::setTrack) }
    LaunchedEffect(miniLikeVm) { miniLikeVm.effects.collect { navController.navigate(LoginRoute()) } }
    var addToPlaylistFor by rememberSaveable { mutableStateOf<String?>(null) }
    var report by rememberSaveable(stateSaver = ReportSaver) { mutableStateOf<OpenReport?>(null) }
    var reportCount by rememberSaveable { mutableIntStateOf(0) }
    var afterTerms by remember { mutableStateOf<(() -> Unit)?>(null) }

    val onAddToPlaylist: ((String) -> Unit)? = if (user != null) { id -> addToPlaylistFor = id } else null
    val onReport: ((ReportTarget, String) -> Unit)? = if (user == null) null else { target, id ->
        reportCount++
        report = OpenReport(ReportSubject(target, id), reportCount)
    }

    val playerSnackbar = remember { SnackbarHostState() }
    val showPlayerMessage: (String) -> Unit = remember(playerSnackbar, scope) {
        { message ->
            scope.launch {
                playerSnackbar.currentSnackbarData?.dismiss()
                playerSnackbar.showSnackbar(message)
            }
        }
    }
    LaunchedEffect(playerNotice) {
        playerNotice?.let { notice ->
            playerVm.dismissNotice()
            showPlayerMessage(notice)
        }
    }
    NotificationPermissionEffect(playerVm, container.playerStateStore)

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val backStackEntry by navController.currentBackStackEntryAsState()
    val menuEnabled = backStackEntry?.destination?.let(::isMainScreen) ?: true
    // The newest playlists in the drawer (M4). Read again after a change made here, and when the drawer
    // opens, for changes made on the web.
    val menuPlaylistsVm = vm("menu-playlists") {
        OwnListViewModel(
            container.accountRepository, container.errorTranslator, Playlist::id, container.playlistsRepository.changes,
        ) { cursor -> container.playlistsRepository.mine(limit = MENU_PLAYLISTS_READ, cursor = cursor) }
    }
    val ownPlaylists by menuPlaylistsVm.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(drawerState.isOpen) { if (drawerState.isOpen) menuPlaylistsVm.refresh() }
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = menuEnabled || drawerState.isOpen,
        drawerContent = {
            AppMenu(
                session = session,
                isLoggingOut = isLoggingOut,
                theme = theme,
                current = backStackEntry?.let { menuDestinationOf(it, user?.id) },
                onNavigate = { destination ->
                    scope.launch { drawerState.close() }
                    navController.navigateFromMenu(destination, user?.id)
                },
                onLogout = {
                    scope.launch { drawerState.close() }
                    accountViewModel.logout()
                },
                onSelectTheme = themeViewModel::select,
                playlists = menuPlaylists(ownPlaylists.list),
                onOpenPlaylist = { id ->
                    scope.launch { drawerState.close() }
                    navController.navigate(PlaylistRoute(id)) { launchSingleTop = true }
                },
                onRetryPlaylists = menuPlaylistsVm::retry,
            )
        },
    ) {
        CompositionLocalProvider(
            LocalOpenMenu provides { scope.launch { drawerState.open() } },
            LocalPlayerMessages provides showPlayerMessage,
            LocalUserId provides user?.id,
            LocalBlockedUsers provides blocked,
            LocalTrackReport provides onReport?.let { open -> { track: Track -> open(ReportTarget.Track, track.id) } },
        ) {
            // The player bar sits once under all screens. While it shows, the insets below it are consumed,
            // so the Scaffolds above do not add the same space again. The player screen hides it.
            val onPlayerScreen = backStackEntry?.destination?.hasRoute<TrackRoute>() == true
            val showMiniPlayer = hasQueue && !onPlayerScreen
            val density = LocalDensity.current
            var miniPlayerHeight by remember { mutableStateOf(0.dp) }
            Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(
                            if (showMiniPlayer) Modifier.consumeWindowInsets(PaddingValues(bottom = miniPlayerHeight))
                            else Modifier,
                        ),
                ) {
                    Screens(
                        container = container,
                        navController = navController,
                        session = session,
                        playerVm = playerVm,
                        onAddToPlaylist = onAddToPlaylist,
                        onReport = onReport,
                        onRequireTerms = { then -> afterTerms = then },
                        updateVm = updateVm,
                        onDownloadUpdate = downloadUpdate,
                    )
                    SnackbarHost(
                        playerSnackbar,
                        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars),
                    )
                }
                if (showMiniPlayer) {
                    PlayerBar(
                        state = playerState,
                        onPlayPause = playerVm::togglePlayPause,
                        onPrevious = playerVm::previous,
                        onNext = playerVm::next,
                        onOpenTrack = { id -> navController.navigate(TrackRoute(id)) { launchSingleTop = true } },
                        modifier = Modifier.onSizeChanged { miniPlayerHeight = with(density) { it.height.toDp() } },
                        like = { LikeButton(miniLikeVm) },
                    )
                }
            }
        }
    }

    addToPlaylistFor?.let { id ->
        ListAddToPlaylistSheet(container, id, playerVm, onClosed = { addToPlaylistFor = null })
    }
    report?.let { open ->
        val reportVm = vm("report-${open.number}") {
            ReportViewModel(open.subject, container.safetyRepository, container.errorTranslator)
        }
        ReportDialog(open.subject, reportVm, onClose = { report = null })
    }
    // Comments, for example: the user sends it again after accepting.
    LaunchedEffect(Unit) { container.termsRequired.collect { if (afterTerms == null) afterTerms = {} } }
    afterTerms?.let { then ->
        TermsDialog(
            viewModel = vm { TermsViewModel(container.accountRepository, container.errorTranslator) },
            onAccepted = {
                afterTerms = null
                then()
            },
            onOpenLegal = { doc ->
                afterTerms = null
                navController.navigate(LegalRoute(doc))
            },
            onDismiss = { afterTerms = null },
        )
    }
    updateState.offer?.let { release ->
        UpdateDialog(release, onDownload = downloadUpdate, onLater = updateVm::later, onDismiss = updateVm::dismiss)
    }
}

@Composable
private fun Screens(
    container: AppContainer,
    navController: NavHostController,
    session: SessionState,
    playerVm: PlayerViewModel,
    onAddToPlaylist: ((String) -> Unit)?,
    onReport: ((ReportTarget, String) -> Unit)?,
    onRequireTerms: (then: () -> Unit) -> Unit,
    updateVm: UpdateViewModel,
    onDownloadUpdate: () -> Unit,
) {
    val translator = container.errorTranslator
    val updateState by updateVm.uiState.collectAsStateWithLifecycle()
    val openTrack: (String) -> Unit = { id -> navController.navigate(TrackRoute(id)) }
    val openProfile: (String) -> Unit = { id -> navController.navigate(ProfileRoute(id)) }
    val openPlaylist: (String) -> Unit = { id -> navController.navigate(PlaylistRoute(id)) }
    val openLogin: () -> Unit = { navController.navigate(LoginRoute()) }
    val openLegal: (LegalDoc) -> Unit = { doc -> navController.navigate(LegalRoute(doc)) }
    val uriHandler = LocalUriHandler.current
    val back: () -> Unit = { navController.popBackStack() }
    val actions = RowActions(playerVm, openTrack, openProfile, onAddToPlaylist)

    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        // The screen stays visible under the player that slides in or out; the rest fades as by default.
        exitTransition = {
            if (targetState.destination.hasRoute<TrackRoute>()) ExitTransition.KeepUntilTransitionsFinished
            else fadeOut(tween(FADE_MS))
        },
        popEnterTransition = {
            if (initialState.destination.hasRoute<TrackRoute>()) EnterTransition.None else fadeIn(tween(FADE_MS))
        },
    ) {
        composable<HomeRoute> {
            HomeScreen(
                viewModel = vm {
                    HomeViewModel(container.homeRepository, container.tracksRepository, container.accountRepository, translator)
                },
                actions = actions,
                onSearch = { navController.navigate(SearchRoute) },
                onBrowse = { navController.navigate(BrowseRoute) },
                onLogin = openLogin,
                onRegister = { navController.navigate(RegisterRoute) },
            )
        }
        composable<SearchRoute> {
            SearchScreen(vm { SearchViewModel(container.tracksRepository, translator, container.tempoTickStore) }, actions)
        }
        composable<BrowseRoute> {
            BrowseScreen(vm { BrowseViewModel(container.tracksRepository, translator) }, actions)
        }
        composable<LibraryRoute> { entry ->
            val listVm = vm {
                OwnListViewModel(container.accountRepository, translator, Playlist::id) { cursor ->
                    container.playlistsRepository.mine(cursor = cursor)
                }
            }
            MyPlaylistsScreen(
                viewModel = listVm,
                onOpenPlaylist = openPlaylist,
                onNewPlaylist = { navController.navigate(NewPlaylistRoute) },
                onLogin = openLogin,
                flash = flashOf(entry, onFlash = listVm::refresh),
                onFlashShown = { entry.savedStateHandle[FLASH_KEY] = null },
            )
        }
        composable<LikesRoute> {
            val listVm = vm {
                OwnListViewModel(container.accountRepository, translator, Track::id) { cursor ->
                    container.likesRepository.list(cursor = cursor)
                }
            }
            LikesScreen(listVm, actions, onLogin = openLogin)
        }
        composable<MyUploadsRoute> {
            MyUploadsScreen(
                viewModel = vm {
                    MyUploadsViewModel(
                        container.accountRepository, container.tracksRepository, container.trackEditingRepository,
                        container.uploadsRepository, translator,
                    )
                },
                actions = actions,
                onUpload = { navController.navigate(UploadRoute) },
                onLogin = openLogin,
            )
        }
        composable<HistoryRoute> {
            val listVm = vm {
                OwnListViewModel(container.accountRepository, translator, HistoryEntry::key) { cursor ->
                    container.historyRepository.list(cursor = cursor)
                }
            }
            HistoryScreen(listVm, actions, onLogin = openLogin)
        }
        composable<ProfileRoute> { entry ->
            val userId = entry.toRoute<ProfileRoute>().userId
            val profileVm = vm {
                ProfileViewModel(
                    userId, container.usersRepository, container.playlistsRepository, container.safetyRepository,
                    container.accountRepository, translator,
                )
            }
            val requireLogin by rememberUpdatedState(openLogin)
            LaunchedEffect(profileVm) {
                profileVm.effects.collect { effect ->
                    when (effect) {
                        ProfileEffect.RequireLogin -> requireLogin()
                        ProfileEffect.Blocked -> navController.popBackStack()
                    }
                }
            }
            ProfileScreen(
                viewModel = profileVm,
                actions = actions,
                onOpenPlaylist = openPlaylist,
                onOpenFollows = { list -> navController.navigate(FollowsRoute(userId, list)) },
                onReport = onReport?.let { open -> { open(ReportTarget.User, userId) } },
                onBack = back,
            )
        }
        composable<FollowsRoute> { entry ->
            val route = entry.toRoute<FollowsRoute>()
            val isFollowers = route.list == FollowList.Followers
            UserListScreen(
                title = if (isFollowers) stringResource(R.string.navigation_followers) else stringResource(R.string.navigation_following),
                emptyText = if (isFollowers) stringResource(R.string.navigation_nobody_follows_this_profile_yet) else stringResource(R.string.navigation_this_profile_follows_nobody_yet),
                viewModel = vm {
                    UserListViewModel(translator) { cursor ->
                        container.usersRepository.follows(route.userId, route.list, cursor = cursor)
                    }
                },
                onOpenProfile = openProfile,
                onBack = back,
            )
        }
        composable<BlockedRoute> {
            SignedInOnly(session, back)
            UserListScreen(
                title = stringResource(R.string.navigation_blocked_people),
                emptyText = stringResource(R.string.navigation_you_have_not_blocked_anyone),
                viewModel = vm {
                    UserListViewModel(translator, unblock = container.safetyRepository::unblock) { cursor ->
                        container.safetyRepository.blocked(cursor = cursor)
                    }
                },
                onOpenProfile = openProfile,
                onBack = back,
                canUnblock = true,
            )
        }
        composable<MyReportsRoute> {
            SignedInOnly(session, back)
            MyReportsScreen(
                viewModel = vm { MyReportsViewModel(translator) { cursor -> container.safetyRepository.myReports(cursor = cursor) } },
                onBack = back,
            )
        }
        composable<NewPlaylistRoute> {
            val newVm = vm { NewPlaylistViewModel(container.playlistsRepository, container.accountRepository, translator) }
            NewPlaylistScreen(
                viewModel = newVm,
                onCreated = { id ->
                    navController.navigate(PlaylistRoute(id, addTracks = true)) {
                        popUpTo<NewPlaylistRoute> { inclusive = true }
                    }
                },
                onRequireLogin = { navController.navigate(LoginRoute()) { popUpTo<NewPlaylistRoute> { inclusive = true } } },
                onRequireTerms = { onRequireTerms(newVm::submit) },
                onBack = back,
            )
        }
        composable<PlaylistRoute> { entry ->
            PlaylistDestination(
                container, navController, entry.toRoute<PlaylistRoute>(), playerVm,
                actions, onReport?.let { open -> { id: String -> open(ReportTarget.Playlist, id) } },
            )
        }
        composable<TrackRoute>(
            enterTransition = { slideInVertically(tween(PLAYER_SLIDE_MS)) { it } },
            popExitTransition = { slideOutVertically(tween(PLAYER_SLIDE_MS)) { it } },
        ) { entry ->
            TrackDestination(container, navController, entry, session, playerVm, onReport)
        }
        composable<UploadRoute> {
            UploadScreen(
                viewModel = vm {
                    UploadViewModel(
                        container.uploadsRepository,
                        container.tracksRepository,
                        container.accountRepository,
                        translator,
                        container.embeddedCovers,
                    )
                },
                files = container.files,
                onRequireLogin = {
                    navController.navigate(LoginRoute(ReturnTarget.Upload)) { popUpTo<UploadRoute> { inclusive = true } }
                },
                onRequireTerms = onRequireTerms,
                onOpenTrack = openTrack,
                onBack = back,
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                viewModel = if (session is SessionState.LoggedIn) {
                    vm { SettingsViewModel(container.profileRepository, translator) }
                } else {
                    null
                },
                saveLanguage = container::saveLanguage,
                translator = translator,
                files = container.files,
                onOpenBlocked = { navController.navigate(BlockedRoute) },
                onOpenMyReports = { navController.navigate(MyReportsRoute) },
                onOpenLegal = openLegal,
                onOpenSourceCode = { openInBrowser(uriHandler::openUri, SOURCE_CODE_URL) },
                onOpenLicenses = { openInBrowser(uriHandler::openUri, licensesUrl(BuildConfig.WEB_BASE_URL)) },
                onForgotPassword = { navController.navigate(ForgotPasswordRoute) },
                update = updateState,
                onCheckUpdates = updateVm::checkNow,
                onDownloadUpdate = onDownloadUpdate,
                onBack = back,
            )
        }
        composable<LegalRoute> { entry ->
            val doc = entry.toRoute<LegalRoute>().doc
            LegalScreen(stringResource(doc.titleRes), vm { LegalViewModel(doc, container.legalRepository, translator) }, back)
        }
        composable<LoginRoute> { entry ->
            val returnTo = entry.toRoute<LoginRoute>().returnTo
            LoginScreen(
                viewModel = vm { LoginViewModel(container.accountRepository, translator, returnTo) },
                onDone = { done ->
                    navController.popBackStack<LoginRoute>(inclusive = true)
                    val next = { if (done.returnTo == ReturnTarget.Upload) navController.navigate(UploadRoute) }
                    // A new Google account accepts the terms right after its first sign-in (S16, D-100).
                    if (done.needsTerms) onRequireTerms(next) else next()
                },
                onRegister = { navController.navigate(RegisterRoute) },
                onForgotPassword = { navController.navigate(ForgotPasswordRoute) },
                onBack = back,
            )
        }
        composable<RegisterRoute> {
            RegisterScreen(
                viewModel = vm { RegisterViewModel(container.accountRepository, translator) },
                onLogin = {
                    // Back to the login screen it was opened from, which knows where to return to.
                    if (navController.previousBackStackEntry?.destination?.hasRoute<LoginRoute>() == true) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(LoginRoute()) { popUpTo<RegisterRoute> { inclusive = true } }
                    }
                },
                onOpenLegal = openLegal,
                onBack = back,
            )
        }
        composable<ForgotPasswordRoute> {
            ForgotPasswordScreen(vm { ForgotPasswordViewModel(container.accountRepository, translator) }, back)
        }
    }
}

/** A view model of the current screen (or of the activity outside of one), made once by [create]. */
@Composable
private inline fun <reified VM : ViewModel> vm(key: String? = null, crossinline create: () -> VM): VM =
    viewModel(key = key, factory = viewModelFactory { initializer { create() } })

/** Leaves a screen of the signed-in user once the session is over. */
@Composable
private fun SignedInOnly(session: SessionState, onLeave: () -> Unit) {
    val leave by rememberUpdatedState(onLeave)
    LaunchedEffect(session) { if (session is SessionState.Guest) leave() }
}

@Composable
private fun PlaylistDestination(
    container: AppContainer,
    navController: NavHostController,
    route: PlaylistRoute,
    playerVm: PlayerViewModel,
    actions: RowActions,
    onReport: ((playlistId: String) -> Unit)?,
) {
    val translator = container.errorTranslator
    val playlistVm = vm {
        PlaylistViewModel(
            route.id, container.playlistsRepository, container.userNames, container.accountRepository, translator,
            startAdding = route.addTracks,
        )
    }
    val addVm = vm { AddTracksViewModel(route.id, container.tracksRepository, container.playlistsRepository, translator, container.tempoTickStore) }
    val state by playlistVm.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.entries, state.playlist?.trackCount) {
        addVm.onPlaylist(state.entries.mapTo(HashSet()) { it.track.id }, state.playlist?.trackCount ?: 0)
    }
    // LocalResources, not LocalContext: it follows a language change (lint LocalContextGetResourceValueCall).
    val resources = LocalResources.current
    LaunchedEffect(playlistVm, addVm, resources) {
        launch {
            addVm.added.collect { track ->
                playlistVm.onTrackAdded()
                playerVm.onPlaylistItemAdded(route.id, track)
            }
        }
        playlistVm.effects.collect { effect ->
            when (effect) {
                is PlaylistEffect.Deleted -> navController.afterPlaylistDeleted(resources.getString(R.string.playlist_deleted, effect.title))
            }
        }
    }
    PlaylistScreen(
        viewModel = playlistVm,
        addTracksViewModel = addVm,
        onOpenTrack = actions.onOpenTrack,
        onOpenProfile = actions.onOpenProfile,
        onBack = { navController.popBackStack() },
        player = playerVm,
        onAddToPlaylist = actions.onAddToPlaylist,
        onReport = onReport?.let { open -> { open(route.id) } },
    )
}

/** Reads the player state in a scope of its own, so a new position redraws the bar and not the screens above it. */
@Composable
private fun PlayerBar(
    state: State<PlayerUiState>,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenTrack: (String) -> Unit,
    modifier: Modifier,
    like: @Composable () -> Unit,
) {
    MiniPlayer(state.value, onPlayPause, onPrevious, onNext, onOpenTrack, modifier, like)
}

@Composable
private fun TrackDestination(
    container: AppContainer,
    navController: NavHostController,
    entry: NavBackStackEntry,
    session: SessionState,
    playerVm: PlayerViewModel,
    onReport: ((ReportTarget, String) -> Unit)?,
) {
    val translator = container.errorTranslator
    val routeId = entry.toRoute<TrackRoute>().id
    val playerState = playerVm.state.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { playerState.value.current?.id } }
    var follow by rememberSaveable(stateSaver = FollowStateSaver) { mutableStateOf(followStart(routeId, currentId)) }
    LaunchedEffect(currentId) { follow = followUpdate(follow, currentId) }
    val shownId = follow.shownId
    val userId = (session as? SessionState.LoggedIn)?.user?.id

    // Every view model is keyed by the track, so another track replaces the whole content.
    val trackVm = vm("track-$shownId") {
        TrackViewModel(
            trackId = shownId,
            tracks = container.tracksRepository,
            player = container.musicPlayer,
            peaks = container.peaksRepository,
            translator = translator,
            known = container.trackPreloader::known,
        )
    }
    val likeVm = vm("like-$shownId") {
        LikeViewModel(shownId, container.likesRepository, container.accountRepository, translator)
    }
    val commentsVm = vm("comments-$shownId") {
        CommentsViewModel(
            shownId, container.commentsRepository, container.accountRepository, container.safetyRepository, translator,
        )
    }
    val addVm = vm("add-$shownId") {
        AddToPlaylistViewModel(
            shownId, container.playlistsRepository, container.tracksRepository, container.accountRepository, translator,
            onAdded = playerVm::onPlaylistItemAdded,
        )
    }
    val ownerVm = vm("owner-$shownId") {
        TrackOwnerViewModel(container.tracksRepository, translator) { changed ->
            trackVm.onTrackChanged(changed)
            if (changed.status == TrackStatus.Published) {
                container.appScope.launch { container.uploadsRepository.onPublished(changed.id) }
            }
        }
    }
    val editVm = vm("edit-$shownId") {
        TrackEditViewModel(container.trackEditingRepository, container.tracksRepository, translator) { changed ->
            trackVm.onTrackChanged(changed)
        }
    }
    val editState by editVm.uiState.collectAsStateWithLifecycle()
    // The sheet holds both forms: the details, and the corrections of the analysis.
    val openEdit = {
        ownerVm.startEdit()
        editVm.open()
    }
    LaunchedEffect(ownerVm, editState.isOpen) { if (!editState.isOpen) ownerVm.cancelEdit() }
    LaunchedEffect(editVm) {
        editVm.effects.collect { effect ->
            if (effect == TrackEditEffect.Deleted) {
                playerVm.removeTrack(shownId)
                if (navController.currentBackStackEntry == entry) navController.popBackStack()
            }
        }
    }
    LaunchedEffect(trackVm, session) { if (session !is SessionState.Loading) trackVm.onSessionChanged(userId) }
    LaunchedEffect(likeVm, commentsVm) {
        merge(likeVm.effects, commentsVm.effects).collect { navController.navigate(LoginRoute()) }
    }
    val track = trackVm.uiState.collectAsStateWithLifecycle().value.track
    val likeState by likeVm.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(likeVm, track?.likes) { track?.let { likeVm.onLikesRead(it.likes) } }
    // Following and blocking the uploader, for someone else's track.
    val uploaderId = track?.ownerId?.takeIf { userId != null && it.isNotEmpty() && it != userId }
    val uploaderVm = uploaderId?.let { id ->
        vm("uploader-$id") { UploaderViewModel(id, container.usersRepository, container.safetyRepository, translator) }
    }
    val uploader = uploaderVm?.uiState?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(uploaderVm) {
        uploaderVm?.effects?.collect { effect ->
            if (effect == UploaderEffect.Blocked && navController.currentBackStackEntry == entry) {
                navController.popBackStack()
            }
        }
    }
    LaunchedEffect(track, ownerVm, commentsVm) {
        if (track != null) {
            ownerVm.onTrack(track)
            editVm.onTrack(track)
            commentsVm.onTrackOwner(track.ownerId)
        }
    }

    val speedVm = vm("playback-speed") { PlaybackSpeedViewModel(container.playbackSpeedStore) }
    val speed by speedVm.speed.collectAsStateWithLifecycle()

    val openProfile = { id: String -> navController.navigate(ProfileRoute(id)) }
    TrackScreen(
        viewModel = trackVm,
        speed = speed,
        onSpeedChange = speedVm::set,
        // A double tap, or the gesture with the button, must not close the screen below too.
        onMinimize = { if (navController.currentBackStackEntry == entry) navController.popBackStack() },
        onOpenProfile = openProfile,
        queue = { QueueSection(playerVm) },
        menuActions = listOfNotNull(
            PlayerMenuAction(stringResource(R.string.navigation_add_to_playlist), WatIcons.Playlists) { addVm.open() }.takeIf { userId != null },
            editState.takeIf { track != null && track.ownerId == userId && it.canEdit }?.let { edit ->
                PlayerMenuAction(stringResource(R.string.track_edit_details), WatIcons.Edit, enabled = !edit.isBusy, onClick = openEdit)
            },
            editState.takeIf { track != null && track.ownerId == userId && it.canDelete }?.let { edit ->
                PlayerMenuAction(
                    stringResource(R.string.track_delete_track),
                    WatIcons.Remove,
                    destructive = true,
                    enabled = !edit.isBusy,
                    onClick = editVm::requestDelete,
                )
            },
            uploaderVm?.takeIf { track?.status == TrackStatus.Published }?.let { up ->
                val following = uploader?.profile?.followedByMe == true
                val name = uploader?.profile?.displayName ?: track?.authorName?.ifEmpty { null }
                PlayerMenuAction(
                    when {
                        name == null -> stringResource(if (following) R.string.uploader_unfollow else R.string.uploader_follow)
                        following -> stringResource(R.string.uploader_unfollow_named, name)
                        else -> stringResource(R.string.uploader_follow_named, name)
                    },
                    if (following) WatIcons.Following else WatIcons.Follow,
                    enabled = uploader?.profile != null && uploader.isBusy.not(),
                    onClick = up::toggleFollow,
                )
            },
            onReport?.takeIf { track != null && track.ownerId != userId }?.let { open ->
                PlayerMenuAction(stringResource(R.string.navigation_report), WatIcons.Report) { open(ReportTarget.Track, shownId) }
            },
            uploaderVm?.let { up ->
                PlayerMenuAction(
                    stringResource(R.string.uploader_block),
                    WatIcons.Block,
                    destructive = true,
                    enabled = uploader?.isBusy != true,
                    onClick = up::requestBlock,
                )
            },
        ),
        like = { LikeButton(likeVm) },
        likeCount = likeState.likes,
        manage = { shown ->
            if (shown.ownerId == userId) TrackOwnerSection(ownerVm, onCorrect = openEdit)
            AddToPlaylistSheet(addVm)
        },
        social = { shown ->
            if (shown.status == TrackStatus.Published) {
                CommentsSection(
                    commentsVm,
                    onOpenProfile = openProfile,
                    onReport = { comment -> onReport?.invoke(ReportTarget.Comment, comment.id) },
                )
            }
        },
        onPlaySimilar = { similar, index ->
            playerVm.playFromList(similar, index, ListenSource.SIMILAR)
            similar.getOrNull(index)?.let { follow = FollowState(it.id, following = true) }
        },
    )
    if (uploaderVm != null && uploader != null) UploaderDialogs(uploaderVm, uploader)
    if (track != null && track.ownerId == userId) TrackEditDialogs(editVm, ownerVm, container.files)
}

/** Asks before blocking the uploader, and says why following or blocking failed. */
@Composable
private fun UploaderDialogs(viewModel: UploaderViewModel, state: UploaderUiState) {
    if (state.confirmBlock) {
        ConfirmDialog(
            title = state.profile?.displayName?.let { stringResource(R.string.profile_block_confirm, it) }
                ?: stringResource(R.string.uploader_block_confirm),
            text = stringResource(R.string.profile_block_explanation),
            confirmLabel = stringResource(R.string.profile_block),
            onConfirm = viewModel::confirmBlock,
            onDismiss = viewModel::cancelBlock,
        )
    }
    state.error?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            text = { Text(message) },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

/** "Add to playlist" from the menu of a row in a list. */
@Composable
private fun ListAddToPlaylistSheet(
    container: AppContainer,
    trackId: String,
    playerVm: PlayerViewModel,
    onClosed: () -> Unit,
) {
    val sheetVm = vm("list-add-$trackId") {
        AddToPlaylistViewModel(
            trackId, container.playlistsRepository, container.tracksRepository, container.accountRepository,
            container.errorTranslator, onAdded = playerVm::onPlaylistItemAdded,
        )
    }
    val state by sheetVm.uiState.collectAsStateWithLifecycle()
    var opened by rememberSaveable(trackId) { mutableStateOf(false) }
    LaunchedEffect(sheetVm) {
        sheetVm.open()
        opened = true
    }
    LaunchedEffect(opened, state.isOpen, state.isAvailable) {
        // The collected state can still be the one from before open(): ask the view model itself,
        // or the sheet closes before it is ever shown.
        val now = sheetVm.uiState.value
        if (opened && (!now.isOpen || !now.isAvailable)) onClosed()
    }
    AddToPlaylistSheet(sheetVm)
}

private const val FADE_MS = 700
private const val PLAYER_SLIDE_MS = 300

private val FollowStateSaver = Saver<FollowState, List<Any>>(
    save = { listOf(it.shownId, it.following) },
    restore = { FollowState(it[0] as String, it[1] as Boolean) },
)

/** [number] tells one opening of the dialog from the next, also for the same thing. */
private data class OpenReport(val subject: ReportSubject, val number: Int)

private val ReportSaver = Saver<OpenReport?, List<Any>>(
    save = { open -> open?.let { listOf(it.subject.target.name, it.subject.id, it.number) } ?: emptyList() },
    restore = { saved ->
        if (saved.isEmpty()) null
        else OpenReport(ReportSubject(ReportTarget.valueOf(saved[0] as String), saved[1] as String), saved[2] as Int)
    },
)

/** The message left for [entry] under [FLASH_KEY]; its arrival also refreshes the screen. */
@Composable
private fun flashOf(entry: NavBackStackEntry, onFlash: () -> Unit): String? {
    val flash by entry.savedStateHandle.getStateFlow<String?>(FLASH_KEY, null).collectAsState()
    val currentOnFlash by rememberUpdatedState(onFlash)
    LaunchedEffect(flash) { if (flash != null) currentOnFlash() }
    return flash
}

/** Home stays at the bottom of the stack, so "back" from any entry of the menu leads there. */
private fun NavHostController.navigateFromMenu(destination: MenuDestination, userId: String?) {
    val route: Any = when (destination) {
        MenuDestination.Home -> {
            popBackStack<HomeRoute>(inclusive = false)
            return
        }
        MenuDestination.Search -> SearchRoute
        MenuDestination.Browse -> BrowseRoute
        MenuDestination.Upload -> UploadRoute
        MenuDestination.Library -> LibraryRoute
        MenuDestination.MyUploads -> MyUploadsRoute
        MenuDestination.Likes -> LikesRoute
        MenuDestination.History -> HistoryRoute
        MenuDestination.NewPlaylist -> NewPlaylistRoute
        MenuDestination.MyProfile -> ProfileRoute(userId ?: return)
        MenuDestination.Settings -> SettingsRoute
        MenuDestination.Login -> LoginRoute()
        MenuDestination.Register -> RegisterRoute
    }
    navigate(route) {
        popUpTo<HomeRoute> { inclusive = false }
        launchSingleTop = true
    }
}

/** Back to the library, where a message says which playlist is gone. */
private fun NavHostController.afterPlaylistDeleted(message: String) {
    if (!popBackStack<LibraryRoute>(inclusive = false)) {
        navigate(LibraryRoute) { popUpTo<PlaylistRoute> { inclusive = true } }
    }
    currentBackStackEntry?.savedStateHandle?.set(FLASH_KEY, message)
}

/** The entry of the menu to mark for the current screen. */
private fun menuDestinationOf(entry: NavBackStackEntry, userId: String?): MenuDestination? {
    val d = entry.destination
    return when {
        d.hasRoute<HomeRoute>() -> MenuDestination.Home
        d.hasRoute<SearchRoute>() -> MenuDestination.Search
        d.hasRoute<BrowseRoute>() -> MenuDestination.Browse
        d.hasRoute<LibraryRoute>() -> MenuDestination.Library
        d.hasRoute<MyUploadsRoute>() -> MenuDestination.MyUploads
        d.hasRoute<LikesRoute>() -> MenuDestination.Likes
        d.hasRoute<HistoryRoute>() -> MenuDestination.History
        d.hasRoute<ProfileRoute>() ->
            MenuDestination.MyProfile.takeIf { entry.toRoute<ProfileRoute>().userId == userId }
        else -> null
    }
}

/** M1: only these have the menu and its gesture. */
private fun isMainScreen(d: NavDestination): Boolean =
    d.hasRoute<HomeRoute>() || d.hasRoute<SearchRoute>() || d.hasRoute<BrowseRoute>() ||
        d.hasRoute<LibraryRoute>() || d.hasRoute<MyUploadsRoute>() || d.hasRoute<LikesRoute>() ||
        d.hasRoute<HistoryRoute>()
