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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import app.watify.core.settings.THEME_OPTIONS
import app.watify.core.settings.ThemeChoice
import app.watify.core.settings.themeLabel
import app.watify.data.account.SessionState
import app.watify.data.account.User
import app.watify.ui.common.WatIcons
import app.watify.ui.theme.Accent300
import app.watify.ui.theme.Accent400
import app.watify.ui.theme.BricolageGrotesque
import app.watify.ui.theme.Ink300
import app.watify.ui.theme.Ink400
import app.watify.ui.theme.Ink500
import app.watify.ui.theme.Ink600
import app.watify.ui.theme.Ink900
import app.watify.ui.theme.Ink950
import app.watify.ui.theme.WatifyTheme
import app.watify.ui.theme.isDark

/** Pozycje szuflady nawigacji (nawigację wykonuje WatifyNavHost). */
enum class MenuDestination { Recordings, Top, Upload, MyPlaylists, NewPlaylist, MyProfile, Login, Register }

/**
 * Pozycja szuflady (wiersz z ikoną). Poza [MenuDestination] można dopisać własne pozycje przez
 * `AppMenu(extraMainEntries = …)` — np. „Kolejka” (panel, nie ekran) z licznikiem [badge].
 */
data class MenuEntry(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val onClick: () -> Unit,
    /** Licznik po prawej (0 lub null — bez licznika), np. liczba utworów w kolejce. */
    val badge: Int? = null,
    /** Dopisek dla czytnika ekranu po liczniku, np. „w kolejce”. */
    val badgeLabel: String? = null,
)

/** Pierwsza sekcja szuflady (jak `SideMenu` w webie): Najnowsze, Najwyżej oceniane, Wgraj nagranie. */
fun mainMenuEntries(current: MenuDestination?, onNavigate: (MenuDestination) -> Unit): List<MenuEntry> = listOf(
    MenuEntry("Najnowsze", WatIcons.Latest, current == MenuDestination.Recordings, { onNavigate(MenuDestination.Recordings) }),
    MenuEntry("Najwyżej oceniane", WatIcons.Top, current == MenuDestination.Top, { onNavigate(MenuDestination.Top) }),
    MenuEntry("Wgraj nagranie", WatIcons.Upload, current == MenuDestination.Upload, { onNavigate(MenuDestination.Upload) }),
)

/** Sekcja playlist (tylko zalogowani). */
fun playlistMenuEntries(current: MenuDestination?, onNavigate: (MenuDestination) -> Unit): List<MenuEntry> = listOf(
    MenuEntry("Moje playlisty", WatIcons.Playlists, current == MenuDestination.MyPlaylists, { onNavigate(MenuDestination.MyPlaylists) }),
    MenuEntry("Nowa playlista", WatIcons.NewPlaylist, current == MenuDestination.NewPlaylist, { onNavigate(MenuDestination.NewPlaylist) }),
)

/**
 * Zawartość szuflady z lewej (rysowana w `ModalNavigationDrawer` przez WatifyNavHost) — sekcja
 * „Menu i motyw” w docs/mobile-spec.md, wygląd jak menu boczne w webie (`Layout.tsx`). Zawiera własny
 * `ModalDrawerSheet`.
 */
@Composable
fun AppMenu(
    session: SessionState,
    isLoggingOut: Boolean,
    /** null — wybór jeszcze nie wczytany (żadna opcja nie jest zaznaczona). */
    theme: ThemeChoice?,
    /** Pozycja odpowiadająca bieżącemu ekranowi (zaznaczona); null — ekran spoza menu. */
    current: MenuDestination?,
    onNavigate: (MenuDestination) -> Unit,
    onLogout: () -> Unit,
    onSelectTheme: (ThemeChoice) -> Unit,
    modifier: Modifier = Modifier,
    /** Dodatkowe pozycje na końcu pierwszej sekcji (np. „Kolejka”). */
    extraMainEntries: List<MenuEntry> = emptyList(),
) {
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
            MenuHeader(session)

            (mainMenuEntries(current, onNavigate) + extraMainEntries).forEach { MenuItem(it) }

            // LUKA: spec wymienia separator przed każdą grupą; rysujemy go tylko przed niepustą (gość nie ma
            // playlist, Loading — ani playlist, ani konta), żeby nie było dwóch kresek pod rząd.
            when (session) {
                is SessionState.LoggedIn -> {
                    MenuDivider()
                    playlistMenuEntries(current, onNavigate).forEach { MenuItem(it) }
                    MenuDivider()
                    MenuItem(
                        MenuEntry(
                            "Mój profil",
                            WatIcons.Register,
                            current == MenuDestination.MyProfile,
                            { onNavigate(MenuDestination.MyProfile) },
                        ),
                        icon = { Avatar(session.user.displayName) },
                    )
                    // NavigationDrawerItem nie ma `enabled` — w trakcie wylogowania klik nic nie robi,
                    // a czytnik ekranu dostaje stan „nieaktywne”.
                    MenuItem(
                        MenuEntry(
                            if (isLoggingOut) "Wylogowywanie…" else "Wyloguj",
                            WatIcons.Logout,
                            selected = false,
                            onClick = { if (!isLoggingOut) onLogout() },
                        ),
                        modifier = Modifier.semantics { if (isLoggingOut) disabled() },
                    )
                }
                SessionState.Guest -> {
                    MenuDivider()
                    MenuItem(MenuEntry("Zaloguj", WatIcons.Login, current == MenuDestination.Login, { onNavigate(MenuDestination.Login) }))
                    MenuItem(
                        MenuEntry("Zarejestruj", WatIcons.Register, current == MenuDestination.Register, { onNavigate(MenuDestination.Register) }),
                    )
                }
                SessionState.Loading -> Unit
            }

            MenuDivider()
            ThemeChooser(theme, onSelectTheme)
        }
    }
}

private val CornerSizeZero = androidx.compose.foundation.shape.CornerSize(0.dp)

/** Wiersz menu: ikona (w aktywnej pozycji w kolorze akcentu), etykieta, opcjonalny licznik. */
@Composable
private fun MenuItem(
    entry: MenuEntry,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit = {
        Icon(entry.icon, contentDescription = null, modifier = Modifier.size(20.dp))
    },
) {
    val dark = MaterialTheme.colorScheme.isDark
    NavigationDrawerItem(
        label = { Text(entry.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        selected = entry.selected,
        onClick = entry.onClick,
        icon = icon,
        badge = entry.badge?.takeIf { it > 0 }?.let { count -> { MenuBadge(count, entry.badgeLabel) } },
        shape = MaterialTheme.shapes.medium,
        colors = NavigationDrawerItemDefaults.colors(
            // Web: aktywna bg-ink-900 text-white / dark:bg-white/10; ikona accent-400.
            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            unselectedContainerColor = Color.Transparent,
            selectedIconColor = Accent400,
            unselectedIconColor = if (dark) Ink500 else Ink400,
            selectedTextColor = Color.White,
            unselectedTextColor = if (dark) Ink300 else Ink600,
        ),
        modifier = modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    )
}

/** Licznik w pozycji menu (bg-accent-400, tekst ink-950). */
@Composable
private fun MenuBadge(count: Int, label: String?) {
    Surface(color = Accent400, contentColor = Ink950, shape = CircleShape) {
        Text(
            "$count",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(horizontal = 6.dp)
                .semantics { if (label != null) contentDescription = "$count $label" },
        )
    }
}

/** Kółko z inicjałem (jak w webie przy „Mój profil”) — dekoracja. */
@Composable
private fun Avatar(name: String) {
    Box(
        Modifier.size(24.dp).clip(CircleShape).background(Accent400).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().firstOrNull()?.uppercase() ?: "?",
            color = Ink950,
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun MenuHeader(session: SessionState) {
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        WatifyLogo(Modifier.semantics(mergeDescendants = true) { heading() })
        if (session is SessionState.LoggedIn) {
            Text(
                session.user.displayName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Znak Watify: fale rozchodzące się od punktu (ten sam motyw co okładki) + nazwa krojem display — `Logo`
 * z `Layout.tsx`. Czytnik ekranu czyta tylko „Watify”.
 */
@Composable
fun WatifyLogo(modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.isDark
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Przycięte do zaokrąglonego kwadratu (w SVG fale wystają za narożnik).
        Canvas(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp))) {
            val u = size.width / 32f // viewBox 32×32
            val center = Offset(11 * u, 21 * u)
            val ring = Stroke(width = 2.5f * u)
            drawRoundRect(if (dark) Accent400 else Ink900, cornerRadius = CornerRadius(9 * u))
            drawCircle(if (dark) Ink950.copy(alpha = 0.4f) else Accent400.copy(alpha = 0.6f), 14 * u, center, style = ring)
            drawCircle(if (dark) Ink950.copy(alpha = 0.7f) else Accent400, 8.5f * u, center, style = ring)
            drawCircle(if (dark) Ink950 else Accent300, 3.2f * u, center)
        }
        Text(
            "Watify",
            fontFamily = BricolageGrotesque,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            letterSpacing = (-0.4).sp,
            color = if (dark) Color.White else Ink950,
        )
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/** „Motyw”: przełącznik segmentowy jak w webie; każda opcja to pole wyboru (radio) o wysokości 48 dp. */
@Composable
private fun ThemeChooser(theme: ThemeChoice?, onSelect: (ThemeChoice) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    Text(
        "Motyw",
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
                    .background(if (selected) (if (dark) Color.White.copy(alpha = 0.15f) else Color.White) else Color.Transparent)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    themeLabel(option),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

// --- Podglądy ---

@Composable
internal fun AppMenuPreviewContent() {
    AppMenu(
        session = SessionState.LoggedIn(User(id = "u1", email = "ala@example.com", displayName = "Ala Kowalska")),
        isLoggingOut = false,
        theme = ThemeChoice.System,
        current = MenuDestination.Top,
        onNavigate = {},
        onLogout = {},
        onSelectTheme = {},
    )
}

@Preview(name = "Szuflada — jasny", widthDp = 360, heightDp = 760)
@Composable
private fun AppMenuLightPreview() {
    WatifyTheme(ThemeChoice.Light) { AppMenuPreviewContent() }
}

@Preview(name = "Szuflada — ciemny", widthDp = 360, heightDp = 760)
@Composable
private fun AppMenuDarkPreview() {
    WatifyTheme(ThemeChoice.Dark) { AppMenuPreviewContent() }
}
