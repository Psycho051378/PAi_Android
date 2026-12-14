package com.pai.android.agent.skills

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SkillSignerInstrumentedTest {

    private val signer = KeystoreSkillSigner()

    private fun manifest() = SkillManifest(
        id = "signed_test",
        name = "Signed test",
        version = "1.0.0",
        description = "test",
        author = "PAi self-forged",
        instructions = "test",
        type = "python",
        mainScript = "signed_test.py",
        triggers = listOf("подписанный тест"),
        enabled = false,
        sha256 = SkillSignature.sha256("print('ok')"),
        tests = listOf(SkillTestCase("test", "ok"))
    )

    @Test
    fun signsAndVerifiesWithKeystoreHmac() {
        val original = manifest()
        val signed = original.copy(signature = signer.sign(original))
        assertTrue(signer.verify(signed))
    }

    @Test
    fun rejectsTamperedManifest() {
        val original = manifest()
        val signed = original.copy(signature = signer.sign(original))
        assertFalse(signer.verify(signed.copy(name = "Tampered")))
        assertFalse(signer.verify(signed.copy(triggers = listOf("другой триггер"))))
        assertFalse(signer.verify(signed.copy(signature = "")))
    }
}
