package app.aistudio.mobile.rustbridge

import app.aistudio.mobile.contract.CoreError
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.ceil

internal object JvmCryptoAndTokens {
    private const val AES_KEY_LEN = 32
    private const val NONCE_LEN = 12
    private const val GCM_TAG_BITS = 128
    private const val MIN_SEALED_LEN = NONCE_LEN + 16
    private val secureRandom = SecureRandom()

    fun encrypt(masterKey: ByteArray, plain: ByteArray): ByteArray {
        validateKey(masterKey)
        val nonce = ByteArray(NONCE_LEN).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(masterKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        val ciphertext = cipher.doFinal(plain)
        return nonce + ciphertext
    }

    fun decrypt(masterKey: ByteArray, sealed: ByteArray): ByteArray {
        if (sealed.size < MIN_SEALED_LEN) {
            throw CoreError.BadRequest("sealed payload too short: expected at least $MIN_SEALED_LEN bytes, got ${sealed.size}")
        }
        validateKey(masterKey)
        val nonce = sealed.copyOfRange(0, NONCE_LEN)
        val ciphertext = sealed.copyOfRange(NONCE_LEN, sealed.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(masterKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.doFinal(ciphertext)
        } catch (_: Exception) {
            throw CoreError.BadRequest("decryption failed: invalid key or corrupted ciphertext")
        }
    }

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            hex.append(String.format("%02x", b))
        }
        return hex.toString()
    }

    fun estimateTokensLocal(text: String): Int {
        if (text.isEmpty()) return 0
        var weight = 0.0
        var i = 0
        while (i < text.length) {
            val code = text.codePointAt(i)
            i += Character.charCount(code)
            weight += when {
                code < 128 && Character.isLetter(code) -> 0.25
                code in '0'.code..'9'.code -> 1.0
                code < 128 && Character.isWhitespace(code) -> 0.125
                code < 128 -> 0.45
                code in 0x00C0..0x024F -> 0.40
                isCjk(code) -> 0.67
                code > 0xFFFF -> 1.5
                else -> 0.85
            }
        }
        val est = ceil(weight)
        return when {
            est < 1.0 -> 1
            est >= Int.MAX_VALUE.toDouble() -> Int.MAX_VALUE
            else -> est.toInt()
        }
    }

    private fun validateKey(key: ByteArray) {
        if (key.size != AES_KEY_LEN) {
            throw CoreError.BadRequest("master key must be $AES_KEY_LEN bytes for AES-256-GCM, got ${key.size}")
        }
    }

    private fun isCjk(code: Int): Boolean =
        code in 0x3000..0x303F ||
            code in 0x3040..0x309F ||
            code in 0x30A0..0x30FF ||
            code in 0x3400..0x4DBF ||
            code in 0x4E00..0x9FFF ||
            code in 0xAC00..0xD7AF ||
            code in 0xF900..0xFAFF ||
            code in 0xFF00..0xFFEF
}
