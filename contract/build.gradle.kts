plugins {
    alias(libs.plugins.android.library)

}
android {
    namespace = "app.aistudio.mobile.contract"
    compileSdk = 37
    defaultConfig {
        minSdk = 26

    }

}
dependencies {
    api(libs.coroutines.core)
    api(libs.lifecycle.common)
    api(libs.camera.core)
}
