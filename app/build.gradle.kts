plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
}
android {
    namespace = "app.aistudio.mobile"
    compileSdk = 37
    defaultConfig {
        minSdk = 26
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
}
dependencies {
    implementation(platform(ui.bom))
    implementation(ui.material)
}
android { defaultConfig { applicationId = "app.aistudio.mobile"; targetSdk = 37 } }
dependencies {
    implementation(libs.activity.compose)
    implementation(project(":contract"))
    implementation(project(":platform"))
    implementation(project(":rustbridge"))
    implementation(project(":ui"))
}
