import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.aistudio.mobile.rustbridge"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildFeatures {
        buildConfig = false
        resValues = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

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

// Note: Rust/cargo-ndk build task removed for environments without Rust/NDK toolchains.
// RustCoreFactory uses a pure-Kotlin CoreGateway implementation (JvmCoreGateway).

dependencies {
    api(project(":contract"))
    implementation(libs.kotlinx.coroutines.core)
    // JNA native dependencies unused without libaistudio_core.so:
    // implementation(rust.jna.aar) { artifact { type = "aar" } }
    // testImplementation(rust.jna.jvm)

    testImplementation(rust.junit)
    testImplementation(rust.kotlinx.coroutines.test)
}
