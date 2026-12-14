package app.watify.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** CV1–CV5 w docs/mobile-spec.md — wartości referencyjne z tabeli (wyliczone z kodu webu). */
class CoverPaletteTest {

    private data class Ref(
        val seed: String,
        val hash: UInt,
        val hue: Int,
        val hue2: Int,
        val base: Int,
        val band: Int,
        val core: Int,
        val cx: Int,
        val cy: Int,
        val rings: Int,
    )

    private val refs = listOf(
        Ref("", 2166136261u, 61, 105, 0x642b00, 0x897d00, 0xb5e285, 74, 37, 7),
        Ref("a", 3826002220u, 340, 30, 0x60204f, 0xc35141, 0xffb97b, 55, 23, 7),
        Ref("r1", 206831020u, 220, 296, 0x004864, 0x8364c8, 0xf8b4ff, 71, 81, 6),
        Ref("00000000-0000-0000-0000-000000000000", 3192360657u, 177, 246, 0x004e3c, 0x0080cd, 0xb1ccff, 44, 67, 8),
        Ref("3f2a9c4e-7b1d-4e8a-9c3f-1a2b3c4d5e6f", 2979041223u, 183, 252, 0x004e43, 0x287ccf, 0xbbc9ff, 74, 35, 5),
        Ref("d8e1f0a2-5c6b-4f7e-8a9d-0b1c2d3e4f50", 2148423577u, 97, 186, 0x4e3b00, 0x009588, 0x4ee8ff, 69, 28, 8),
        Ref("zażółć", 995737850u, 170, 200, 0x004e34, 0x00929d, 0x61e3ff, 49, 74, 5),
    )

    private fun hex(c: Int) = "#%06x".format(c)

    /** Kolory równe z tolerancją ±2 na kanał. */
    private fun assertColor(message: String, expected: Int, actual: Int) {
        val ok = (0..2).all { shift ->
            val e = (expected shr (shift * 8)) and 0xff
            val a = (actual shr (shift * 8)) and 0xff
            abs(e - a) <= 2
        }
        assertTrue("$message: oczekiwano ${hex(expected)} ±2, jest ${hex(actual)}", ok && (actual ushr 24) == 0)
    }

    @Test
    fun `CV1 coverHash`() {
        for (r in refs) assertEquals("seed=\"${r.seed}\"", r.hash, coverHash(r.seed))
    }

    @Test
    fun `CV2 coverPalette - odcienie i L C`() {
        for (r in refs) {
            val p = coverPalette(r.seed)
            val m = "seed=\"${r.seed}\""
            assertEquals(m, r.hue, p.hue)
            assertEquals(m, r.hue.toDouble(), p.base.h, 1e-9)
            assertEquals(m, r.hue2.toDouble(), p.band.h, 1e-9)
            assertEquals(m, ((r.hue2 + 25) % 360).toDouble(), p.core.h, 1e-9)
            assertEquals(m, 0.36, p.base.l, 1e-9)
            assertEquals(m, 0.11, p.base.c, 1e-9)
            assertEquals(m, 0.58, p.band.l, 1e-9)
            assertEquals(m, 0.15, p.band.c, 1e-9)
            assertEquals(m, 0.86, p.core.l, 1e-9)
            assertEquals(m, 0.13, p.core.c, 1e-9)
        }
    }

    @Test
    fun `CV3 coverGeometry`() {
        for (r in refs) {
            assertEquals("seed=\"${r.seed}\"", CoverGeometry(r.cx, r.cy, r.rings), coverGeometry(r.seed))
        }
    }

    @Test
    fun `CV4 oklchToSrgb na barwach palety`() {
        for (r in refs) {
            val p = coverPalette(r.seed)
            assertColor("base seed=\"${r.seed}\"", r.base, oklchToSrgb(p.base))
            assertColor("band seed=\"${r.seed}\"", r.band, oklchToSrgb(p.band))
            assertColor("core seed=\"${r.seed}\"", r.core, oklchToSrgb(p.core))
        }
    }

    @Test
    fun `CV4 oklchToSrgb na barwach z tabeli bez coverPalette`() {
        for (r in refs) {
            val core = (r.hue2 + 25) % 360
            assertColor("base", r.base, oklchToSrgb(Oklch(0.36, 0.11, r.hue.toDouble())))
            assertColor("band", r.band, oklchToSrgb(Oklch(0.58, 0.15, r.hue2.toDouble())))
            assertColor("core", r.core, oklchToSrgb(Oklch(0.86, 0.13, core.toDouble())))
        }
    }

    @Test
    fun `CV5 biel i czern`() {
        assertEquals(0xFFFFFF, oklchToSrgb(Oklch(1.0, 0.0, 0.0)))
        assertEquals(0x000000, oklchToSrgb(Oklch(0.0, 0.0, 0.0)))
    }
}
