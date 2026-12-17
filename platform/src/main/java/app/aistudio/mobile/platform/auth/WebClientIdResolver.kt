package app.aistudio.mobile.platform.auth

import app.aistudio.mobile.platform.secure.SecureStore

/**
 * Urutan sumber GOOGLE_WEB_CLIENT_ID (Treaty C.2.3):
 * 1) nilai onboarding yang disimpan terenkripsi (PlatformFactory.setOnboardingWebClientId),
 * 2) BuildConfig aplikasi (dari local.properties / argumen Gradle / secret CI).
 * Tidak ada nilai hardcode di Git.
 */
object WebClientIdResolver {
    fun resolve(secureStore: SecureStore): String {
        secureStore.getOnboarding(SecureStore.FIELD_WEB_CLIENT_ID)
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return try {
            val clazz = Class.forName("app.aistudio.mobile.BuildConfig")
            clazz.getField("GOOGLE_WEB_CLIENT_ID").get(null) as? String ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    const val NOT_CONFIGURED_MESSAGE =
        "Google Web Client ID belum dikonfigurasi. Buat Android Client ID + Web Client ID " +
            "lalu isi GOOGLE_WEB_CLIENT_ID di local.properties (lihat README_SETUP_GCP.md), lalu build ulang."
}
