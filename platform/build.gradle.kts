import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.android.built.in.kotlin)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.aistudio.mobile.platform"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
        // versionCode/versionName bukan properti defaultConfig library di AGP 8
        // (error kompilasi skrip di CI); BuildConfig versi memakai default AGP.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Runtime Android Robolectric dipin & diresolve lewat Gradle; tes berjalan offline
// tanpa unduhan runtime dari Maven Central saat tes (Issue #47). Artefak masuk
// cache Gradle yang dikelola setup-gradle@v4 di CI (satu cache, tanpa cache ganda).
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
    add(robolectricSdk.name, libs.robolectric.sdk34)
    implementation(project(":contract"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.play.services.auth)
    implementation(libs.googleid)
    implementation(libs.androidx.camera.core)
    // camera-camera2: implementasi runtime CameraX via SPI (tidak ada impor
    // langsung) — wajib ada agar binding kamera bekerja; jangan dihapus.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.lifecycle.process)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
}
