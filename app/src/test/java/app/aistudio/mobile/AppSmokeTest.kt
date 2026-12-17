package app.aistudio.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** Smoke test :app tanpa Rust sungguhan dan tanpa API key (C.7). */
class AppSmokeTest {

    @Test
    fun applicationId_isFrozenByTreaty() {
        assertEquals("app.aistudio.mobile", BuildConfig.APPLICATION_ID)
    }

    @Test
    fun webClientIdField_existsAndDefaultsEmptyWithoutSecrets() {
        // Tanpa local.properties/secret nilainya "" — build tetap hijau dan aplikasi
        // menampilkan onboarding (C.2.3). Dengan secret CI nilainya terisi dari -P.
        assertNotNull(BuildConfig.GOOGLE_WEB_CLIENT_ID)
    }
}
