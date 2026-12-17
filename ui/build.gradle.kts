import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.aistudio.mobile.ui"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    testOptions { unitTests.isIncludeAndroidResources = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":contract"))
    implementation(project(":designsystem"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(ui.material)
    implementation(libs.androidx.activity.compose)
    implementation(ui.camera.view)
    implementation(ui.coil)
    implementation(ui.media.player)
    implementation(ui.media.ui)
    testImplementation(ui.junit)
    testImplementation(libs.robolectric)
    testImplementation(ui.compose.test.junit)
    debugImplementation(ui.compose.test.manifest)
}
