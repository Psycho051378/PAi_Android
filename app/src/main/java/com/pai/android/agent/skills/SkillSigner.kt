package com.pai.android.agent.skills

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.inject.Inject

/**
 * Подписывает манифесты ключом Android Keystore. Ключ нельзя экспортировать,
 * поэтому подделать подпись, даже записав свои .json и .py в workspace, нельзя.
 */
interface SkillSigner {
    fun sign(manifest: SkillManifest): String
    fun verify(manifest: SkillManifest): Boolean
}

class KeystoreSkillSigner @Inject constructor() : SkillSigner {

    private val key: SecretKey by lazy { loadOrCreateKey() }

    override fun sign(manifest: SkillManifest): String =
        SkillSignature.hmacHex(key, SkillSignature.payload(manifest))

    override fun verify(manifest: SkillManifest): Boolean =
        manifest.signature.isNotBlank() &&
            SkillSignature.verify(key, manifest, manifest.signature)

    @Synchronized
    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let {
            return it
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "pai_skill_signing_v1"
    }
}
