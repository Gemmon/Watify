package app.watify.ui.common

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// Colours and geometry of the generated cover.

data class Oklch(val l: Double, val c: Double, val h: Double)

data class CoverPalette(val hue: Int, val base: Oklch, val band: Oklch, val core: Oklch)

/** The layout in a 0..100 view box. */
data class CoverGeometry(val cx: Int, val cy: Int, val rings: Int)

private const val FNV_OFFSET = 2166136261u
private const val FNV_PRIME = 16777619u

/** FNV-1a over UTF-16 units. */
fun coverHash(seed: String): UInt {
    var h = FNV_OFFSET
    for (ch in seed) {
        h = h xor ch.code.toUInt()
        h *= FNV_PRIME // UInt overflows modulo 2^32, which is what the hash needs.
    }
    return h
}

fun coverPalette(seed: String): CoverPalette {
    val h = coverHash(seed)
    val hue = (h % 360u).toInt()
    // The second hue is 30 to 110 degrees away: harmonious, but not the same colour twice.
    val hue2 = (hue + 30 + ((h shr 9) % 80u).toInt()) % 360
    return CoverPalette(
        hue = hue,
        base = Oklch(0.36, 0.11, hue.toDouble()),
        band = Oklch(0.58, 0.15, hue2.toDouble()),
        core = Oklch(0.86, 0.13, ((hue2 + 25) % 360).toDouble()),
    )
}

fun coverGeometry(seed: String): CoverGeometry {
    val h = coverHash(seed)
    // The centre of the waves sits in one of the quarters, with 5 to 8 rings.
    return CoverGeometry(
        cx = 18 + ((h shr 3) % 64u).toInt(),
        cy = 18 + ((h shr 11) % 64u).toInt(),
        rings = 5 + ((h shr 17) % 4u).toInt(),
    )
}

/** OKLCH to sRGB 0xRRGGBB, with the channels cut to [0, 1]. */
fun oklchToSrgb(color: Oklch): Int {
    // OKLCH → OKLab.
    val hRad = Math.toRadians(color.h)
    val a = color.c * cos(hRad)
    val b = color.c * sin(hRad)
    // OKLab → liniowe sRGB (Björn Ottosson, https://bottosson.github.io/posts/oklab/).
    val l = (color.l + 0.3963377774 * a + 0.2158037573 * b).cube()
    val m = (color.l - 0.1055613458 * a - 0.0638541728 * b).cube()
    val s = (color.l - 0.0894841775 * a - 1.2914855480 * b).cube()
    val r = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
    val g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
    val bl = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    return (channel(r) shl 16) or (channel(g) shl 8) or channel(bl)
}

private fun Double.cube() = this * this * this

/** A linear channel to 0..255: the sRGB curve, cut to [0, 1], rounded. */
private fun channel(linear: Double): Int {
    val encoded = if (linear <= 0.0031308) 12.92 * linear else 1.055 * linear.pow(1 / 2.4) - 0.055
    return (encoded.coerceIn(0.0, 1.0) * 255).roundToInt()
}
