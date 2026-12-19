package app.watify.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class UserAvatarTest {
    @Test
    fun `a new signature is the same picture and a new object is another one`() {
        val key = avatarCacheKey("https://s/avatars/u1/a?X-Amz-Signature=1")
        assertEquals(key, avatarCacheKey("https://s/avatars/u1/a?X-Amz-Signature=2"))
        assertNotEquals(key, avatarCacheKey("https://s/avatars/u1/b?X-Amz-Signature=1"))
    }
}
