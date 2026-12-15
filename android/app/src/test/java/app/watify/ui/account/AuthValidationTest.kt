package app.watify.ui.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthValidationTest {
    private val filler = "Aa1!"

    @Test
    fun `a new password has 8 to 128 characters`() {
        assertNotNull(AuthValidation.validateNewPassword(filler + "abc"))
        assertNull(AuthValidation.validateNewPassword(filler + "abcd"))
        assertNull(AuthValidation.validateNewPassword(filler + "a".repeat(124)))
        assertNotNull(AuthValidation.validateNewPassword(filler + "a".repeat(125)))
    }

    @Test
    fun `a new password needs both letter cases, a digit and a symbol`() {
        for (bad in listOf("", "ABCDEFG1!", "abcdefg1!", "Abcdefgh!", "Abcdefgh1")) {
            assertNotNull(bad, AuthValidation.validateNewPassword(bad))
        }
        assertNull(AuthValidation.validateNewPassword("Abcdefg1!"))
    }

    @Test
    fun `the list of rules agrees with the check`() {
        for (password in listOf("", "Ab1!", "ABCDEFG1!", "abcdefg1!", "Abcdefgh!", "Abcdefgh1", "Abcdefg1!")) {
            val allMet = AuthValidation.passwordRules(password).all { it.isMet }
            assertEquals(password, AuthValidation.validateNewPassword(password) == null, allMet)
        }
    }

    @Test
    fun `each missing kind of character breaks one rule`() {
        for (password in listOf("ABCDEFG1!", "abcdefg1!", "Abcdefgh!", "Abcdefgh1")) {
            assertEquals(password, 1, AuthValidation.passwordRules(password).count { !it.isMet })
        }
    }

    @Test
    fun `a display name has 1 to 50 characters`() {
        assertNotNull(AuthValidation.validateDisplayName(""))
        assertNotNull(AuthValidation.validateDisplayName("   "))
        assertNull(AuthValidation.validateDisplayName("J"))
        assertNull(AuthValidation.validateDisplayName("x".repeat(50)))
        assertNotNull(AuthValidation.validateDisplayName("x".repeat(51)))
    }

    @Test
    fun `an email needs the shape of an address`() {
        assertNull(AuthValidation.validateEmail("jan@example.com"))
        assertNotNull(AuthValidation.validateEmail(""))
        assertNotNull(AuthValidation.validateEmail("jan"))
        assertNotNull(AuthValidation.validateEmail("jan@"))
    }

    @Test
    fun `at login a password only has to be there`() {
        assertNull(AuthValidation.validateLoginPassword("a"))
        assertNotNull(AuthValidation.validateLoginPassword(""))
        assertTrue(AuthValidation.PASSWORD_MIN == 8 && AuthValidation.PASSWORD_MAX == 128)
    }
}
