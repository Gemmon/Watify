package app.watify.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.watify.R

/** `--font-sans` z webu — statyczne instancje Figtree (res/font, licencja mobile/licenses/OFL-Figtree.txt). */
val Figtree = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal),
    Font(R.font.figtree_medium, FontWeight.Medium),
    Font(R.font.figtree_semibold, FontWeight.SemiBold),
    Font(R.font.figtree_bold, FontWeight.Bold),
)

/** `--font-display` z webu — Bricolage Grotesque (opsz 24, wdth 100; licencja OFL-BricolageGrotesque.txt). */
val BricolageGrotesque = FontFamily(
    Font(R.font.bricolage_grotesque_semibold, FontWeight.SemiBold),
    Font(R.font.bricolage_grotesque_bold, FontWeight.Bold),
)

/** Cyfry o stałej szerokości (`tabular-nums` w webie) — czasy, numery w rankingu. */
const val TABULAR_NUMS = "tnum"

private val base = Typography()

// h1–h3 w webie: font-display, letter-spacing -0.015em.
private fun TextStyle.display(weight: FontWeight) =
    copy(fontFamily = BricolageGrotesque, fontWeight = weight, letterSpacing = (-0.015).em)

private fun TextStyle.sans(weight: FontWeight) =
    copy(fontFamily = Figtree, fontWeight = weight, letterSpacing = 0.sp)

/** display / headline / title → Bricolage Grotesque; body / label → Figtree. */
val Typography = Typography(
    displayLarge = base.displayLarge.display(FontWeight.Bold),
    displayMedium = base.displayMedium.display(FontWeight.Bold),
    displaySmall = base.displaySmall.display(FontWeight.Bold),
    headlineLarge = base.headlineLarge.display(FontWeight.Bold),
    headlineMedium = base.headlineMedium.display(FontWeight.Bold),
    headlineSmall = base.headlineSmall.display(FontWeight.Bold),
    titleLarge = base.titleLarge.display(FontWeight.Bold),
    titleMedium = base.titleMedium.display(FontWeight.SemiBold),
    titleSmall = base.titleSmall.display(FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.sans(FontWeight.Normal),
    bodyMedium = base.bodyMedium.sans(FontWeight.Normal),
    bodySmall = base.bodySmall.sans(FontWeight.Normal),
    labelLarge = base.labelLarge.sans(FontWeight.SemiBold),
    labelMedium = base.labelMedium.sans(FontWeight.Medium),
    labelSmall = base.labelSmall.sans(FontWeight.Medium),
)

/** Zaokrąglenia jak w webie: rounded-lg (okładki), rounded-xl (pola, menu), rounded-2xl (karty), rounded-3xl. */
val Shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)
