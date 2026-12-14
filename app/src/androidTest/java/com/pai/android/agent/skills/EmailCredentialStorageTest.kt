package com.pai.android.agent.skills

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.skills.home.security.SecretCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EmailCredentialStorageTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs by lazy {
        context.getSharedPreferences("email_accounts", Context.MODE_PRIVATE)
    }

    private fun rawAccounts(): List<String> {
        val count = prefs.getInt("account_count", 0)
        return (0 until count).mapNotNull { prefs.getString("account_$it", null) }
    }

    @Test
    fun passwordIsEncryptedAtRestAndReadableBySkill() {
        val skill = EmailSkill(context, SecretCipher())
        val id = "test-encrypted-${System.currentTimeMillis()}"
        val account = EmailAccount(
            id = id,
            displayName = "Test",
            imapServer = "imap.example.com",
            smtpServer = "smtp.example.com",
            username = "test@example.com",
            password = "secret-password-123"
        )
        try {
            skill.addAccount(account)
            val raw = rawAccounts()
            assertTrue(raw.any { it.startsWith("v1:") })
            assertFalse(raw.any { it.contains("secret-password-123") })
            assertEquals(
                "secret-password-123",
                skill.listAccounts().first { it.id == id }.password
            )
        } finally {
            skill.removeAccount(id)
        }
    }

    @Test
    fun legacyPlaintextIsMigratedOnRead() {
        val id = "test-legacy-${System.currentTimeMillis()}"
        val account = EmailAccount(
            id = id,
            displayName = "Legacy",
            imapServer = "imap.example.com",
            smtpServer = "smtp.example.com",
            username = "legacy@example.com",
            password = "legacy-password"
        )
        val index = prefs.getInt("account_count", 0)
        prefs.edit()
            .putInt("account_count", index + 1)
            .putString("account_$index", account.toJson())
            .commit()

        val skill = EmailSkill(context, SecretCipher())
        try {
            assertEquals(
                "legacy-password",
                skill.listAccounts().first { it.id == id }.password
            )
            val migrated = prefs.getString("account_$index", null).orEmpty()
            assertTrue(migrated.startsWith("v1:"))
            assertFalse(migrated.contains("legacy-password"))
        } finally {
            skill.removeAccount(id)
        }
    }
}
