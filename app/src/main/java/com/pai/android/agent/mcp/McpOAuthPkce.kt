package com.pai.android.agent.mcp

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * PKCE S256. Base64url реализован локально, чтобы код работал на minSdk 24
 * и проверялся обычными JVM-тестами.
 */
object McpOAuthPkce {

    private const val ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun verifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return base64Url(bytes)
    }

    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return base64Url(digest)
    }

    fun state(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return base64Url(bytes)
    }

    fun base64Url(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size * 4 + 2) / 3)
        var index = 0
        while (index < bytes.size) {
            val b0 = bytes[index].toInt() and 0xFF
            val b1 = if (index + 1 < bytes.size) bytes[index + 1].toInt() and 0xFF else 0
            val b2 = if (index + 2 < bytes.size) bytes[index + 2].toInt() and 0xFF else 0
            out.append(ALPHABET[b0 shr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 shr 4)])
            if (index + 1 < bytes.size) {
                out.append(ALPHABET[((b1 and 0x0F) shl 2) or (b2 shr 6)])
            }
            if (index + 2 < bytes.size) {
                out.append(ALPHABET[b2 and 0x3F])
            }
            index += 3
        }
        return out.toString()
    }
}
