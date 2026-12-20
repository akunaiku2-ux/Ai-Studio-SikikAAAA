import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.android.builtin.kotlin)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.aistudio.mobile.designsystem"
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
    // Roborazzi only writes disposable actual captures under build/; StudioGoldenTest
    // separately requires and compares the committed references pixel by pixel.
    systemProperty("roborazzi.test.record", "true")
    systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath)
}

dependencies {
    add(robolectricSdk.name, ui.robolectric.sdk)
    implementation(platform(libs.androidx.compose.bom))
    implementation(ui.material)
    testImplementation(ui.junit)
    testImplementation(libs.robolectric)
    testImplementation(ui.compose.test.junit)
    testImplementation(ui.roborazzi)
    testImplementation(ui.roborazzi.compose)
    debugImplementation(ui.compose.test.manifest)
}
