package com.pai.android.agent.skills.home.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecretCipherInstrumentedTest {

    private val cipher = SecretCipher()

    @Test
    fun encryptDecryptRoundTrip() {
        val plain = "router-password-123"
        val encrypted = cipher.encrypt(plain)

        assertTrue(encrypted != null && encrypted!!.startsWith("v1:"))
        assertNotEquals(plain, encrypted)
        assertEquals(plain, cipher.decrypt(encrypted!!))
    }

    @Test
    fun legacyPlainValueIsReadAsIs() {
        assertEquals("legacy-pass", cipher.decrypt("legacy-pass"))
        assertEquals("", cipher.decrypt(""))
    }
}
