plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
}
android {
    namespace = "app.aistudio.mobile.designsystem"
    compileSdk = 37
    defaultConfig {
        minSdk = 26

    }
    buildFeatures { compose = true }
}
dependencies {
    implementation(platform(ui.bom))
    implementation(ui.material)
}

dependencies { testImplementation(ui.junit) }
