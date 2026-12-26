package app.aistudio.mobile

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aistudio.mobile.platform.secure.SecureStore
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Production Android Keystore storage with synthetic values, without credentials. */
@RunWith(AndroidJUnit4::class)
class AndroidKeystoreTest {
    @Test
    fun secretsRoundTripAndRejectCrossAccountOrFieldCopy() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val first = "keystore-test-${UUID.randomUUID()}"
        val second = "keystore-test-${UUID.randomUUID()}"
        val store = SecureStore(context)
        val secret = "synthetic-test-value"
        try {
            store.put(first, SecureStore.FIELD_API_KEY, secret)
            assertEquals(secret, store.get(first, SecureStore.FIELD_API_KEY))
            val prefsName = "secure_" + SecureStore.sha256Hex(first).take(32)
            val ciphertext = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                .getString(SecureStore.FIELD_API_KEY, null)!!
            assertFalse(ciphertext.contains(secret))
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = keyStore.getKey("aistudio_master_v1", null)
            assertTrue(key != null)
            assertNull(key.encoded)

            val secondPrefs = "secure_" + SecureStore.sha256Hex(second).take(32)
            context.getSharedPreferences(secondPrefs, Context.MODE_PRIVATE).edit()
                .putString(SecureStore.FIELD_API_KEY, ciphertext).commit()
            assertNull(store.get(second, SecureStore.FIELD_API_KEY))
            context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit()
                .putString(SecureStore.FIELD_DRIVE_TOKEN, ciphertext).commit()
            assertNull(store.get(first, SecureStore.FIELD_DRIVE_TOKEN))
            assertEquals(secret, store.get(first, SecureStore.FIELD_API_KEY))
        } finally {
            store.clearAccount(first)
            store.clearAccount(second)
        }
    }
}
