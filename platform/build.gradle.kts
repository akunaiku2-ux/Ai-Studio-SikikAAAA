plugins {
    alias(libs.plugins.android.library)

}
android {
    namespace = "app.aistudio.mobile.platform"
    compileSdk = 37
    defaultConfig {
        minSdk = 26

    }

}

dependencies { implementation(project(":contract")) }
