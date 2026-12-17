plugins {
    alias(libs.plugins.android.library)

}
android {
    namespace = "app.aistudio.mobile.rustbridge"
    compileSdk = 37
    defaultConfig {
        minSdk = 26
        ndk { abiFilters += "arm64-v8a" }
    }

}

dependencies { implementation(project(":contract")) }
