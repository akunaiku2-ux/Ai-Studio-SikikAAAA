package app.aistudio.mobile.platform.secure

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Penyimpanan rahasia per akun: API Key, token Drive, dan Client ID onboarding.
 *
 * Keputusan (lihat DECISIONS.md): `androidx.security` EncryptedSharedPreferences
 * sudah deprecated, jadi rahasia dilindungi langsung AES-256/GCM oleh kunci di
 * Android Keystore (kunci tidak pernah keluar dari Keystore) dan hanya ciphertext
 * Base64 yang ditulis ke SharedPreferences privat per akun. AAD mengikat tiap
 * ciphertext ke akun+field-nya sehingga ciphertext tidak bisa dipindah antar akun.
 * Tidak ada rahasia yang pernah masuk log.
 */
class SecureStore(
    context: Context,
    private val keyProvider: () -> SecretKey = { androidKeyStoreKey() },
) {
    private val appContext: Context = context.applicationContext

    fun put(accountId: String, field: String, value: String?) {
        val prefs = prefsFor(accountId)
        if (value == null) {
            prefs.edit().remove(field).apply()
            return
        }
        val sealed = encryptWith(keyProvider(), aad(accountId, field), value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(field, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    fun get(accountId: String, field: String): String? {
        val stored = prefsFor(accountId).getString(field, null) ?: return null
        return try {
            val sealed = Base64.decode(stored, Base64.NO_WRAP)
            String(decryptWith(keyProvider(), aad(accountId, field), sealed), Charsets.UTF_8)
        } catch (e: Exception) {
            null // ciphertext rusak / kunci berubah: anggap tidak ada, jangan bocorkan error mentah
        }
    }

    fun has(accountId: String, field: String): Boolean =
        !prefsFor(accountId).getString(field, null).isNullOrEmpty()

    fun clearAccount(accountId: String) {
        // commit() sinkron: sign-out harus benar-benar menghapus sebelum akun dianggap hilang.
        prefsFor(accountId).edit().clear().commit()
    }

    /** Nilai global onboarding (mis. fallback GOOGLE_WEB_CLIENT_ID), tetap terenkripsi. */
    fun putOnboarding(field: String, value: String?) = put(ONBOARDING_ACCOUNT, field, value)
    fun getOnboarding(field: String): String? = get(ONBOARDING_ACCOUNT, field)

    private fun prefsFor(accountId: String) =
        appContext.getSharedPreferences("secure_" + sha256Hex(accountId).take(32), Context.MODE_PRIVATE)

    private fun aad(accountId: String, field: String): ByteArray =
        "$accountId:$field".toByteArray(Charsets.UTF_8)

    companion object {
        const val FIELD_API_KEY = "api_key"
        const val FIELD_DRIVE_TOKEN = "drive_token"
        const val FIELD_WEB_CLIENT_ID = "google_web_client_id"
        const val ONBOARDING_ACCOUNT = "__onboarding__"
        private const val KEY_ALIAS = "aistudio_master_v1"
        private const val IV_SIZE = 12
        private const val GCM_TAG_BITS = 128

        fun sha256Hex(value: String): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun encryptWith(key: SecretKey, aad: ByteArray, plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(aad)
            return cipher.iv + cipher.doFinal(plain)
        }

        fun decryptWith(key: SecretKey, aad: ByteArray, sealed: ByteArray): ByteArray {
            require(sealed.size > IV_SIZE) { "ciphertext terlalu pendek" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec: AlgorithmParameterSpec =
                GCMParameterSpec(GCM_TAG_BITS, sealed.copyOfRange(0, IV_SIZE))
            cipher.init(Cipher.DECRYPT_MODE, key, spec)
            cipher.updateAAD(aad)
            return cipher.doFinal(sealed.copyOfRange(IV_SIZE, sealed.size))
        }

        /** Kunci AES-256 di Android Keystore; dibuat sekali, tidak pernah diekspor. */
        fun androidKeyStoreKey(): SecretKey {
            val keyStore = KeyStore.getInstance("AndroidKeyStore")
            keyStore.load(null)
            (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            generator.init(spec, SecureRandom())
            return generator.generateKey()
        }

        /** Kunci langsung dari byte (hanya untuk tes JVM dengan kunci buatan sendiri). */
        fun aesKeySpec(rawKey: ByteArray): SecretKey = SecretKeySpec(rawKey, "AES")
    }
}
