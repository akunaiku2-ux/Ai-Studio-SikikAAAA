package app.aistudio.mobile.platform.secure

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SecureStoreTest {

    private lateinit var context: Context
    private lateinit var store: SecureStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Kunci uji buatan sendiri; jalur produksi memakai AndroidKeyStore.
        val key = SecureStore.aesKeySpec(ByteArray(32) { i -> (i + 1).toByte() })
        store = SecureStore(context) { key }
    }

    @Test
    fun putGetRoundtrip_perAccountIsolation() {
        store.put("acc-1", SecureStore.FIELD_API_KEY, "kunci-satu")
        store.put("acc-2", SecureStore.FIELD_API_KEY, "kunci-dua")
        assertEquals("kunci-satu", store.get("acc-1", SecureStore.FIELD_API_KEY))
        assertEquals("kunci-dua", store.get("acc-2", SecureStore.FIELD_API_KEY))
        assertTrue(store.has("acc-1", SecureStore.FIELD_API_KEY))
        // Ciphertext tidak bisa dipindah antar akun: AAD mengikat akun+field.
        assertNull(store.get("acc-2", "field-lain"))
    }

    @Test
    fun clearAccount_removesOnlyThatAccount() {
        store.put("acc-1", SecureStore.FIELD_API_KEY, "kunci-satu")
        store.put("acc-2", SecureStore.FIELD_API_KEY, "kunci-dua")
        store.clearAccount("acc-1")
        assertFalse(store.has("acc-1", SecureStore.FIELD_API_KEY))
        assertEquals("kunci-dua", store.get("acc-2", SecureStore.FIELD_API_KEY))
    }

    @Test
    fun putNull_removesValue_andOnboardingSeparate() {
        store.put("acc-1", SecureStore.FIELD_API_KEY, "kunci")
        store.put("acc-1", SecureStore.FIELD_API_KEY, null)
        assertNull(store.get("acc-1", SecureStore.FIELD_API_KEY))
        store.putOnboarding(SecureStore.FIELD_WEB_CLIENT_ID, "client-id-uji")
        assertEquals("client-id-uji", store.getOnboarding(SecureStore.FIELD_WEB_CLIENT_ID))
        assertNull(store.get("acc-1", SecureStore.FIELD_WEB_CLIENT_ID))
    }
}
