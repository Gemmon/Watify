package app.watify.ui.menu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.watify.R
import app.watify.core.session.User
import app.watify.core.settings.THEME_OPTIONS
import app.watify.core.settings.ThemeChoice
import app.watify.core.settings.themeLabel
import app.watify.data.account.SessionState
import app.watify.ui.common.UserAvatar
import app.watify.ui.common.WatIcons
import app.watify.ui.theme.BricolageGrotesque
import app.watify.ui.theme.Ink700
import app.watify.ui.theme.Ink900
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.WatifyTheme
import app.watify.ui.theme.action
import app.watify.ui.theme.isDark
import app.watify.ui.theme.onAction

/** Entries of the drawer; WatifyNavHost does the navigation. */
enum class MenuDestination {
    Home, Search, Browse, Upload, Library, MyUploads, Likes, History, NewPlaylist, MyProfile, Settings, Login, Register
}

/** One row of the drawer. Entries that open a panel, such as the queue, have no [MenuDestination]. */
data class MenuEntry(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val onClick: () -> Unit,
    /** A number on the right; 0 and null show nothing. */
    val badge: Int? = null,
    /** What the number counts, for a screen reader. */
    val badgeLabel: String? = null,
)

/** The content of the navigation drawer, with its own sheet. */
@Composable
fun AppMenu(
    session: SessionState,
    isLoggingOut: Boolean,
    /** null while the choice is not read yet. */
    theme: ThemeChoice?,
    /** The entry of the current screen; null when it has none. */
    current: MenuDestination?,
    onNavigate: (MenuDestination) -> Unit,
    onLogout: () -> Unit,
    onSelectTheme: (ThemeChoice) -> Unit,
    modifier: Modifier = Modifier,
    playlists: MenuPlaylists = MenuPlaylists.Hidden,
    onOpenPlaylist: (String) -> Unit = {},
    onRetryPlaylists: () -> Unit = {},
    /** More entries at the end of the first section. */
    extraMainEntries: List<MenuEntry> = emptyList(),
) {
    fun entry(label: String, icon: ImageVector, destination: MenuDestination) =
        MenuEntry(label, icon, selected = current == destination, onClick = { onNavigate(destination) })

    ModalDrawerSheet(
        modifier,
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        drawerShape = MaterialTheme.shapes.extraLarge.copy(topStart = CornerSizeZero, bottomStart = CornerSizeZero),
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 16.dp),
        ) {
            WatifyLogo(
                Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)
                    .semantics(mergeDescendants = true) { heading() },
            )
            MenuItem(entry(stringResource(R.string.menu_home), WatIcons.Home, MenuDestination.Home))
            MenuItem(entry(stringResource(R.string.search_title), WatIcons.Search, MenuDestination.Search))
            MenuItem(entry(stringResource(R.string.browse_title), WatIcons.Browse, MenuDestination.Browse))
            MenuItem(entry(stringResource(R.string.upload_title), WatIcons.Upload, MenuDestination.Upload))
            extraMainEntries.forEach { MenuItem(it) }

            when (session) {
                is SessionState.LoggedIn -> {
                    MenuDivider()
                    MenuItem(entry(stringResource(R.string.menu_library), WatIcons.Playlists, MenuDestination.Library))
                    MenuItem(entry(stringResource(R.string.uploads_title), WatIcons.Upload, MenuDestination.MyUploads))
                    MenuItem(entry(stringResource(R.string.menu_likes), WatIcons.Heart, MenuDestination.Likes))
                    MenuItem(entry(stringResource(R.string.history_title), WatIcons.History, MenuDestination.History))
                    MenuItem(entry(stringResource(R.string.menu_new_playlist), WatIcons.NewPlaylist, MenuDestination.NewPlaylist))
                    MenuPlaylistsSection(
                        playlists,
                        onOpen = onOpenPlaylist,
                        onOpenAll = { onNavigate(MenuDestination.Library) },
                        onRetry = onRetryPlaylists,
                    )
                    MenuDivider()
                    MenuItem(
                        entry(stringResource(R.string.menu_my_profile), WatIcons.Register, MenuDestination.MyProfile),
                        icon = { UserAvatar(session.user.displayName, session.user.avatarUrl, 32.dp) },
                        name = session.user.displayName,
                    )
                    // NavigationDrawerItem cannot be disabled, so the tap does nothing and TalkBack is told.
                    MenuItem(
                        MenuEntry(
                            if (isLoggingOut) stringResource(R.string.menu_logging_out) else stringResource(R.string.menu_log_out),
                            WatIcons.Logout,
                            selected = false,
                            onClick = { if (!isLoggingOut) onLogout() },
                        ),
                        modifier = Modifier.semantics { if (isLoggingOut) disabled() },
                    )
                }
                SessionState.Guest -> {
                    MenuDivider()
                    MenuItem(entry(stringResource(R.string.login_title), WatIcons.Login, MenuDestination.Login))
                    MenuItem(entry(stringResource(R.string.register_title), WatIcons.Register, MenuDestination.Register))
                }
                SessionState.Loading -> Unit
            }

            MenuItem(entry(stringResource(R.string.settings_title), WatIcons.Settings, MenuDestination.Settings))
            MenuDivider()
            ThemeChooser(theme, onSelectTheme)
        }
    }
}

private val CornerSizeZero = androidx.compose.foundation.shape.CornerSize(0.dp)

@Composable
private fun MenuItem(
    entry: MenuEntry,
    modifier: Modifier = Modifier,
    /** Whose entry it is, in a second line under a smaller label. */
    name: String? = null,
    icon: @Composable () -> Unit = {
        Icon(entry.icon, contentDescription = null, modifier = Modifier.size(20.dp))
    },
) {
    val colors = MaterialTheme.colorScheme
    NavigationDrawerItem(
        label = {
            if (name == null) {
                Text(entry.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Column {
                    Text(entry.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        selected = entry.selected,
        onClick = entry.onClick,
        icon = icon,
        badge = entry.badge?.takeIf { it > 0 }?.let { count -> { MenuBadge(count, entry.badgeLabel) } },
        shape = MaterialTheme.shapes.medium,
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = colors.secondaryContainer,
            unselectedContainerColor = Color.Transparent,
            selectedIconColor = colors.action,
            unselectedIconColor = colors.onSurfaceVariant,
            selectedTextColor = colors.onSecondaryContainer,
            unselectedTextColor = colors.onSurfaceVariant,
        ),
        modifier = modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    )
}

@Composable
private fun MenuBadge(count: Int, label: String?) {
    Surface(color = MaterialTheme.colorScheme.action, contentColor = MaterialTheme.colorScheme.onAction, shape = CircleShape) {
        Text(
            java.text.NumberFormat.getIntegerInstance().format(count),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(horizontal = 6.dp)
                .semantics { if (label != null) contentDescription = label },
        )
    }
}

/**
 * The mark and the name. The mark is a W whose last stroke ends in the point that sound waves
 * leave: the same drawing as the web logo (web/src/components/SideMenu.tsx, web/public/favicon.svg)
 * and the app icon, in their 32x32 units. Change them together.
 */
@Composable
fun WatifyLogo(modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.isDark
    // As on the web: an ink tile with amber lines in light mode, the other way round in dark mode.
    val tile = if (dark) MaterialTheme.colorScheme.action else Ink900
    val ink = if (dark) Ink950 else MaterialTheme.colorScheme.action
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Clipped: the outer wave reaches past the corner.
        Canvas(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp))) {
            val u = size.width / 32f
            val center = Offset(24.5f * u, 10.5f * u)
            val wave = Stroke(width = 2.2f * u)
            drawRect(tile)
            drawCircle(ink.copy(alpha = 0.7f), 7f * u, center, style = wave)
            drawCircle(ink.copy(alpha = 0.4f), 12.2f * u, center, style = wave)
            val w = logoW(u)
            // In the colour of the tile: cuts the waves back from the letter.
            drawPath(w, tile, style = Stroke(width = 6.2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(w, ink, style = Stroke(width = 2.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(ink, 3f * u, center)
        }
        Text(
            stringResource(R.string.app_name),
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            letterSpacing = (-0.4).sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun MenuDivider() {
    HorizontalDivider(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/** System, light or dark; every option is a radio button 48 dp high. */
@Composable
private fun ThemeChooser(theme: ThemeChoice?, onSelect: (ThemeChoice) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    Text(
        stringResource(R.string.menu_theme),
        style = MaterialTheme.typography.labelMedium,
        color = colors.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
    )
    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.surfaceVariant)
            .padding(2.dp)
            .selectableGroup(),
    ) {
        THEME_OPTIONS.forEach { option ->
            val selected = option == theme
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(if (selected) (if (dark) Ink700 else Color.White) else Color.Transparent)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(themeLabel(option)),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

/** `M5.5 12.5l3.7 12L13 15.5l2.1 6 2.1-6 3.8 9L24.5 10.5`, in units of [u]. */
private fun logoW(u: Float) = Path().apply {
    moveTo(5.5f * u, 12.5f * u)
    lineTo(9.2f * u, 24.5f * u)
    lineTo(13f * u, 15.5f * u)
    lineTo(15.1f * u, 21.5f * u)
    lineTo(17.2f * u, 15.5f * u)
    lineTo(21f * u, 24.5f * u)
    lineTo(24.5f * u, 10.5f * u)
}

// --- Previews ---

@Composable
internal fun AppMenuPreviewContent(playlists: MenuPlaylists = MenuPlaylists.Hidden) {
    AppMenu(
        session = SessionState.LoggedIn(User(id = "u1", email = "ala@example.com", displayName = "Ala Kowalska")),
        isLoggingOut = false,
        theme = ThemeChoice.System,
        current = MenuDestination.Browse,
        onNavigate = {},
        onLogout = {},
        onSelectTheme = {},
        playlists = playlists,
    )
}

@Preview(name = "Drawer, light", widthDp = 360, heightDp = 760)
@Composable
private fun AppMenuLightPreview() {
    WatifyTheme(ThemeChoice.Light) { AppMenuPreviewContent() }
}

@Preview(name = "Drawer, dark", widthDp = 360, heightDp = 760)
@Composable
private fun AppMenuDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { AppMenuPreviewContent() }
}
