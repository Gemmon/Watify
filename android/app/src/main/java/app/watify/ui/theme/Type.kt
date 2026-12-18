package app.watify.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.watify.R

/** Text: static cuts of Figtree (res/font, licence in android/licenses/OFL-Figtree.txt). */
val Figtree = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal),
    Font(R.font.figtree_medium, FontWeight.Medium),
    Font(R.font.figtree_semibold, FontWeight.SemiBold),
    Font(R.font.figtree_bold, FontWeight.Bold),
)

/** Headings: Bricolage Grotesque (opsz 24, wdth 100; licence in OFL-BricolageGrotesque.txt). */
val BricolageGrotesque = FontFamily(
    Font(R.font.bricolage_grotesque_semibold, FontWeight.SemiBold),
    Font(R.font.bricolage_grotesque_bold, FontWeight.Bold),
)

/** Digits of one width, for times and numbers in lists. */
const val TABULAR_NUMS = "tnum"

private val base = Typography()

// Headings are set a little tighter.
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

/**
 * Corners, with the web's class for each. Material takes extraSmall for text fields and menus, which
 * are 12 on the web, so the small steps have names of their own: [Shapes.thumbnail] and small.
 */
val Shapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp), // rounded-xl: fields, menus
    small = RoundedCornerShape(8.dp), // rounded-lg: covers from 40 to 80 dp
    medium = RoundedCornerShape(12.dp), // rounded-xl: menu entries, choices
    large = RoundedCornerShape(16.dp), // rounded-2xl: cards, lists, covers from 120 dp
    extraLarge = RoundedCornerShape(24.dp), // rounded-3xl: hero panels, sheets
)

private val Thumbnail = RoundedCornerShape(4.dp)

/** Web `rounded-sm`: covers up to 32 dp. */
val Shapes.thumbnail: Shape get() = Thumbnail
