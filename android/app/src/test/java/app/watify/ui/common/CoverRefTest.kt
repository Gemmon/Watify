package app.watify.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CoverRefTest {
    @Test
    fun `the cache key follows the cover version, not the link`() {
        val first = CoverRef("t1", isLarge = false, url = "https://s/a?sig=1", version = "v1")
        assertEquals(first.cacheKey, first.copy(url = "https://s/a?sig=2").cacheKey)
        assertNotEquals(first.cacheKey, first.copy(version = "v2").cacheKey)
        assertNotEquals(first.cacheKey, first.copy(isLarge = true).cacheKey)
    }

    @Test
    fun `queue covers learn the newest version seen`() {
        CoverVersions.note("queued", "v1")
        CoverVersions.note("queued", null)
        assertEquals("v1", CoverVersions.all.value["queued"])
        CoverVersions.note("queued", "v2")
        assertEquals("v2", CoverVersions.all.value["queued"])
    }
}
