package com.pai.android.agent.skills

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Каноническая подпись манифеста навыка.
 *
 * SHA-256 подтверждает только целостность файла, но не авторство: любой, кто
 * может записать скрипт и манифест, пересчитает и хеш. HMAC ключом приложения
 * (Android Keystore) отделяет «навык создан внутри PAI» от произвольно
 * подброшенного манифеста.
 */
object SkillSignature {

    private const val MAC_ALGORITHM = "HmacSHA256"

    /**
     * v1 — манифесты без типизированных параметров: старые подписи должны
     * продолжать проверяться, поэтому payload для них не меняется.
     * v2 — манифесты с parametersSchema или типизированными тестами.
     */
    fun payload(manifest: SkillManifest): ByteArray {
        val typed = manifest.parametersSchema.isNotBlank() ||
            manifest.tests.any { it.paramsJson.isNotBlank() }
        return buildString {
            appendLine(if (typed) "pai-skill-v2" else "pai-skill-v1")
            appendLine(manifest.id)
            appendLine(manifest.name)
            appendLine(manifest.description)
            appendLine(manifest.version)
            appendLine(manifest.author)
            appendLine(manifest.instructions)
            appendLine(manifest.endpoint)
            appendLine(manifest.type)
            appendLine(manifest.mainScript)
            appendLine(manifest.timeout)
            appendLine(manifest.triggers.joinToString("\u0000"))
            appendLine(manifest.skip_words.joinToString("\u0000"))
            appendLine(
                manifest.params.entries
                    .sortedBy { it.key }
                    .joinToString("\u0000") { "${it.key}=${it.value}" }
            )
            if (typed) appendLine(manifest.parametersSchema)
            appendLine(
                manifest.tests.joinToString("\u0000") {
                    if (typed) {
                        it.input + "\u0001" + it.expectedContains + "\u0001" + it.paramsJson
                    } else {
                        it.input + "\u0001" + it.expectedContains
                    }
                }
            )
            appendLine(manifest.capabilities.joinToString("\u0000"))
            append(manifest.sha256)
        }.toByteArray(Charsets.UTF_8)
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun sha256(text: String): String = sha256(text.toByteArray(Charsets.UTF_8))

    fun hmacHex(key: SecretKey, payload: ByteArray): String {
        val mac = Mac.getInstance(MAC_ALGORITHM)
        mac.init(key)
        return mac.doFinal(payload).joinToString("") { "%02x".format(it) }
    }

    fun hmacHex(secret: ByteArray, payload: ByteArray): String =
        hmacHex(SecretKeySpec(secret, MAC_ALGORITHM), payload)

    fun verify(key: SecretKey, manifest: SkillManifest, signature: String): Boolean {
        val expected = signature.trim().lowercase()
        if (expected.isBlank()) return false
        val actual = hmacHex(key, payload(manifest))
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            actual.toByteArray(Charsets.UTF_8)
        )
    }

    fun verify(secret: ByteArray, manifest: SkillManifest, signature: String): Boolean =
        verify(SecretKeySpec(secret, MAC_ALGORITHM), manifest, signature)
}
