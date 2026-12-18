# Shared design tokens

The values the web and Android clients share (#144). The web's [`index.css`](../../web/src/index.css) is the source (D-065); Android's [`ui/theme`](../../android/app/src/main/java/app/watify/ui/theme/) follows it. Change a value there first, then here, then on Android. The differences between the screens are in [android-web-audit.md](android-web-audit.md).

State of the "Android now" columns: `dae84d4`, 2026-12-18, before any change. "Proposed" waits for the owner's approval. No Dynamic Color: the palette is Watify's own.

## Colours

Contrast is the WCAG ratio on the background / on a surface. Text needs 4.5:1; icons, field edges and control fills need 3:1.

### Light

| Web token | Web | Android now (M3 role) | Android now | Contrast now | Contrast of the web value | Match |
|---|---|---|---|---|---|---|
| `background` | `#f6f5fb` | `background` | `#F6F5FB` | – | – | yes |
| `surface` | `#ffffff` | `surface` | `#FFFFFF` | – | – | yes |
| `foreground` | `#1d1b33` | `onBackground`, `onSurface` | `#1D1B33` | – | – | yes |
| `muted` | `#ecebf4` | `surfaceVariant` | `#ECEBF4` | – | – | yes |
| `muted-foreground` | `#565176` | `onSurfaceVariant` | `#736D96` | **4.45** / 4.82 | 6.84 / 7.41 | **no** |
| `border` | `#dbd8e8` | `outlineVariant` | `#DBD8E8` | decorative | decorative | yes |
| `input` | `#857fa5` | `outline` | `#DBD8E8` | **1.29 / 1.40** | 3.47 / 3.77 | **no** |
| `primary` (accent text) | `#9c5402` | `tertiary` | `#A65A02` | 4.74 / 5.14 | 5.26 / 5.70 | **no** |
| `action` (fill) | `#ffae1f` | `primary` | `#D17600` | 3.07 / **3.33 as text** | 1.71 / 1.85: never text or a control's fill | **no** |
| `action-foreground` | `#131224` | `onPrimary` | `#131224` | 5.53 on the fill | 9.94 on the fill | yes |
| `danger` | `#b91c1c` | `error` | `#B91C1C` | 5.97 / 6.47 | the same | yes |

### Dark

| Web token | Web | Android now (M3 role) | Android now | Contrast now | Contrast of the web value | Match |
|---|---|---|---|---|---|---|
| `background` | `#131224` | `background` | `#131224` | – | – | yes |
| `surface` | `#1a182e` | `surface` | `#1D1B33` | – | – | **no** |
| `foreground` | `#ecebf4` | `onBackground`, `onSurface` | `#F6F5FB` | – | – | **no** |
| `muted` | `#2a2744` | `surfaceVariant` | `#2A2744` | – | – | yes |
| `muted-foreground` | `#a5a0be` | `onSurfaceVariant` | `#9690B2` | 6.08 / 5.51 | 7.35 / 6.90 | **no** |
| `border` | `#2a2744` | `outlineVariant` | `#2A2744` | decorative | decorative | yes |
| `input` | `#7d77a0` | `outline` | `#3F3B5C` | **1.75 / 1.58** | 4.40 / 4.13 | **no** |
| `primary` (accent text) | `#ffc24d` | `tertiary` | `#FFC24D` | 11.47 / 10.40 | 11.47 / 10.77 | yes |
| `action` (fill) | `#ffae1f` | `primary` | `#FFAE1F` | 9.94 / 9.01 | 9.94 / 9.33 | yes |
| `action-foreground` | `#131224` | `onPrimary` | `#131224` | 9.94 on the fill | the same | yes |
| `danger` | `#f87171` | `error` | `#FCA5A5` | 9.71 / 8.80 | 6.66 / 6.25 | **no** |

`action-hover` (`#ffc24d`) has no Android role: a touch screen has no hover.

### Proposed names on Android

| Web token | M3 role or name | Used for |
|---|---|---|
| `primary` | `primary` | Accent text, and what Material colours by itself: text buttons, radios, checkboxes, sliders, progress |
| `action`, `action-foreground` | `action`, `onAction` (own names beside the colour scheme) | Filled buttons, play buttons, the floating button, the avatar initial |
| `input` | `outline` | Edges of fields and outlined buttons |
| `border` | `outlineVariant` | Edges of cards, dividers |
| `muted`, `muted-foreground` | `surfaceVariant`, `onSurfaceVariant` | Quiet fills and secondary text |
| `danger` | `error` | Errors and destructive actions |

On the web, `border` draws the edge of an outlined button, whose label identifies it. Material takes the edge from `outline`; Android's `SecondaryButton` should name `outlineVariant` itself.

Colours outside the tokens now: the liked heart (`LikeButton.kt:57-58`), the drawer (`AppMenu.kt:183-190`), progress tracks (`MiniPlayer.kt:170`, `TrackScreen.kt:601`). Colours of the generated covers come from the track id on both clients and are not tokens. White signs on a dark veil over a cover stay as they are in both themes.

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

| Web class | px | Used for on the web | Android shape now | dp | Match |
|---|---|---|---|---|---|
| `rounded-sm` | 4 | 28 px playlist thumbnails | none | – | **no**, add |
| `rounded-md` | 6 | – | `extraSmall`: also Material's text fields | 6 | fields **no**: the web has 12 |
| `rounded-lg` | 8 | Covers of 40 to 80 px, menu entries | `small` | 8 | yes |
| `rounded-xl` | 12 | Fields, menus, side menu entries, choices | `medium` | 12 | yes |
| `rounded-2xl` | 16 | Cards, lists, dialogs, large covers | `large` | 16 | yes |
| `rounded-3xl` | 24 | Hero panels | `extraLarge` | 24 | yes |
| `rounded-full` | – | Buttons, chips, avatars | `CircleShape` | – | chips **no**: 8 |

**Covers by size:** up to 32: 4. From 40 to 80: 8. From 120: 16. Exceptions now: home cards (148 dp) and the cover editor (72 dp) have 12.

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

| Meaning | Web name | Android now | Proposed |
|---|---|---|---|
| Private | `lock` | text | add `Lock` |
| Link only | `link` | text | add `Link` |
| Home, Search, Settings | `home`, `search`, `settings` | filled Material | line versions |
| Browse | `browse` (grid) | `Top` (star) | add `Browse` |
| History | `history` (clock with an arrow back) | `Latest` (plain clock) | the web's drawing |
| Report | `report` (flag) | Material warning | add `Report` |
| Block | `block` | Material cross on the profile | `Block` |
| Edit, delete | `edit`, `remove` | Material | line versions |
| Drag handle | – | Material `Menu` | add `Grip` (Android only) |
| Back, share, menu, ⋮ | – | Material | kept: platform signs |
