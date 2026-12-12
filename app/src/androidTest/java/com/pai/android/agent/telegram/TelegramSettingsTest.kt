package com.pai.android.agent.telegram

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.security.SecretVault
import com.pai.android.agent.skills.home.security.SecretCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TelegramSettingsTest {

    @Test
    fun tokenIsEncryptedAndAllowlistRoundTrips() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val cipher = SecretCipher()
        val settings = TelegramSettings(context, cipher, SecretVault(context, cipher))
        val token = "123456:TEST_TOKEN_${System.currentTimeMillis()}"
        try {
            settings.saveToken(token)
            assertEquals(token, settings.token())
            val raw = context.getSharedPreferences("pai_secret_vault", Context.MODE_PRIVATE)
                .getString("telegram.bot_token", "").orEmpty()
            assertFalse("token stored in plaintext", raw.contains(token))
            assertTrue("token is not encrypted", raw.startsWith("v1:"))

            settings.saveAllowedChats(setOf(42L, -100123L))
            assertEquals(setOf(42L, -100123L), settings.allowedChats())
        } finally {
            settings.saveToken("")
            settings.saveAllowedChats(emptySet())
        }
    }
}
