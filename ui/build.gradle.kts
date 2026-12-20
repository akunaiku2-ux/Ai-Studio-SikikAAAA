import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.android.builtin.kotlin)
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

// Resolve the pinned Android runtime through Gradle; Robolectric tests themselves run offline.
val robolectricSdk by configurations.creating { isTransitive = false }
val prepareRobolectricSdk by tasks.registering(Sync::class) {
    from(robolectricSdk)
    into(layout.buildDirectory.dir("robolectric-sdk"))
}
tasks.withType<Test>().configureEach {
    dependsOn(prepareRobolectricSdk)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath)
}

dependencies {
    add(robolectricSdk.name, ui.robolectric.sdk)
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
    debugImplementation(libs.androidx.core.ktx)
}
