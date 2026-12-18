# Shared design tokens

The values the web and Android clients share (#144). The web's [`index.css`](../../web/src/index.css) is the source (D-065); Android's [`ui/theme`](../../android/app/src/main/java/app/watify/ui/theme/) follows it. Change a value there first, then here, then on Android. The differences between the screens are in [android-web-audit.md](android-web-audit.md).

No Dynamic Color: the palette is Watify's own. `ContrastTest` on Android checks the contrast of these pairs.

## Colours

Contrast is the WCAG ratio on the background / on a surface. Text needs 4.5:1; icons, field edges and control fills need 3:1. The values are the same on both clients; the last column is what Android had before #144 where it differed.

### Light

| Web token | Value | Android (M3 role) | Contrast | Android before |
|---|---|---|---|---|
| `background` | `#f6f5fb` | `background` | – | |
| `surface` | `#ffffff` | `surface` | – | |
| `foreground` | `#1d1b33` | `onBackground`, `onSurface` | – | |
| `muted` | `#ecebf4` | `surfaceVariant` | – | |
| `muted-foreground` | `#565176` | `onSurfaceVariant` | 6.84 / 7.41 | `#736D96`, 4.45 / 4.82 |
| `border` | `#dbd8e8` | `outlineVariant` | decorative | |
| `input` | `#857fa5` | `outline` | 3.47 / 3.77 | `#DBD8E8`, 1.29 / 1.40 |
| `primary` (accent text) | `#9c5402` | `primary` | 5.26 / 5.70 | `#A65A02`, as `tertiary` |
| `action` (fill) | `#ffae1f` | `ColorScheme.action` | 1.71 / 1.85: never text or a thin control | `#D17600`, as `primary` |
| `action-foreground` | `#131224` | `ColorScheme.onAction` | 9.94 on the fill | |
| `danger` | `#b91c1c` | `error` | 5.97 / 6.47 | |
| `danger-foreground` | `#ffffff` | – | 6.47 on the fill | |

### Dark

| Web token | Value | Android (M3 role) | Contrast | Android before |
|---|---|---|---|---|
| `background` | `#131224` | `background` | – | |
| `surface` | `#1a182e` | `surface` | – | `#1D1B33` |
| `foreground` | `#ecebf4` | `onBackground`, `onSurface` | – | `#F6F5FB` |
| `muted` | `#2a2744` | `surfaceVariant` | – | |
| `muted-foreground` | `#a5a0be` | `onSurfaceVariant` | 7.35 / 6.90 | `#9690B2` |
| `border` | `#2a2744` | `outlineVariant` | decorative | |
| `input` | `#7d77a0` | `outline` | 4.40 / 4.13 | `#3F3B5C`, 1.75 / 1.58 |
| `primary` (accent text) | `#ffc24d` | `primary` | 11.47 / 10.77 | the same, as `tertiary` |
| `action` (fill) | `#ffae1f` | `ColorScheme.action` | 9.94 / 9.33 | the same, as `primary` |
| `action-foreground` | `#131224` | `ColorScheme.onAction` | 9.94 on the fill | |
| `danger` | `#f87171` | `error` | 6.66 / 6.25 | `#FCA5A5` |
| `danger-foreground` | `#131224` | – | 6.66 on the fill | |

`action-hover` (`#ffc24d`) has no Android role: a touch screen has no hover.

### Names on Android

M3 `primary` is the web's `primary`, because Material draws text buttons, radios, sliders and progress with it by itself. The fill of buttons is a name of its own, `action`, beside the colour scheme: use `ActionButton`, not Material's `Button`. An outlined button takes its edge from `outlineVariant` (web `border`): its label identifies it. Colours of the generated covers come from the track id on both clients and are not tokens. White signs on a dark veil over a cover are the same in both themes.

## Type

Text is Figtree; headings are Bricolage Grotesque with letter spacing -0.015em, on both clients. 1 px on the web is 1 sp here.

| Web | Size / line | Used for | Android style | Size / line | Match |
|---|---|---|---|---|---|
| `text-3xl` bold | 30 / 36 | Page title | `headlineMedium` (28 / 36); the top bar uses `titleLarge` (22 / 28) | 28 / 36 | kept: a top bar is the platform's page title |
| `text-xl` semibold | 20 / 28 | Section heading | `titleLarge` bold | 22 / 28 | kept |
| `text-lg` semibold | 18 / 28 | Dialog title | `titleMedium` semibold | 16 / 24 | kept |
| `text-base` | 16 / 24 | Body | `bodyLarge` | 16 / 24 | yes |
| `text-sm` | 14 / 20 | Rows, fields, meta | `bodyMedium`, `labelLarge` | 14 / 20 | yes |
| `text-xs` | 12 / 16 | Small print, group headings | `bodySmall`, `labelMedium` | 12 / 16 | yes |

The scale stays Material's: the sizes used most are equal and the rest differ by 2 sp. Group headings ("PLAYLISTS", "NOW PLAYING") are 12, semibold, capitals, `muted-foreground` on both.

## Corners

| Web class | px | Used for | Android shape | dp |
|---|---|---|---|---|
| `rounded-sm` | 4 | Playlist thumbnails of 28 | `Shapes.thumbnail` | 4 |
| `rounded-lg` | 8 | Covers from 40 to 80 | `small` | 8 |
| `rounded-xl` | 12 | Fields, menus, side menu entries, choices | `medium`, and `extraSmall`, which Material takes for fields and menus | 12 |
| `rounded-2xl` | 16 | Cards, lists, dialogs, large covers | `large` | 16 |
| `rounded-3xl` | 24 | Hero panels | `extraLarge` | 24 |
| `rounded-full` | – | Buttons, chips, avatars | `CircleShape` | – |

**Covers by size:** up to 32: 4. From 40 to 80: 8. From 120: 16 (`coverShape` on Android).

## Spacing

Both clients use steps of 4.

| Place | Web | Android | Match |
|---|---|---|---|
| Page edge on a phone | `px-4`, 16 | 16 | yes |
| Inside a card | `p-5`, 20 | 20 (`WatCard`) | yes |
| Inside a list row | `px-4 py-3`, 16 / 12 | 12 to 16 / 12 | yes |
| Between sections | 24 to 32 | 16 to 24 | kept: a phone is shorter |
| Touch target | 40 px buttons | at least 48 dp | kept: the platform's minimum |

## Icons

Both clients draw line icons on a 24 grid with a stroke of 2 and round ends: `web/src/components/icons.tsx`, `common/WatIcons.kt`. Transport signs (play, pause, next) are filled on both.

| Meaning | Web name | Android (`WatIcons`) |
|---|---|---|
| Private, link only | `lock`, `link` | `Lock`, `Link` |
| Home, search, browse, history, settings | `home`, `search`, `browse`, `history`, `settings` | `Home`, `Search`, `Browse`, `History`, `Settings` |
| Report, block | `report`, `block` | `Report`, `Block` |
| Edit, delete | `edit`, `remove` | `Edit`, `Remove` |
| Nothing here yet (tracks) | `music` | `Music` |
| Drag handle | – | `Grip` (Android only) |
| Back, share, menu, ⋮ | – | Material: platform signs |
