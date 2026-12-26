import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.secrets)
}

// Read GOOGLE_WEB_CLIENT_ID from Gradle property, .env (Secrets panel), or env var.
// Handled explicitly so an empty value always emits "" instead of invalid Java syntax.
val envProperties = Properties().apply {
    val envFile = rootProject.file(".env")
    if (envFile.isFile && envFile.canRead()) {
        envFile.inputStream().use { load(it) }
    }
}
val googleWebClientId: String =
    providers.gradleProperty("GOOGLE_WEB_CLIENT_ID").orNull
        ?: envProperties.getProperty("GOOGLE_WEB_CLIENT_ID")
        ?: System.getenv("GOOGLE_WEB_CLIENT_ID")
        ?: ""
val googleWebClientIdEscaped = googleWebClientId.trim().removeSurrounding("\"").replace("\\", "\\\\").replace("\"", "\\\"")

// Penandatanganan release opsional via keystore.properties (di-gitignore):
// storeFile=..., storePassword=..., keyAlias=..., keyPassword=...
// Tanpa itu, release CI ditandatangani kunci debug HANYA untuk verifikasi R8.
val keystoreProperties = Properties().apply {
    val ksFile = file("keystore.properties")
    if (ksFile.isFile) {
        ksFile.inputStream().use { load(it) }
    }
}
val hasReleaseSigning = keystoreProperties.getProperty("storeFile") != null

android {
    namespace = "app.aistudio.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.aistudio.mobile"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Kunci ABI Treaty B.3/C.2.1: APK hanya boleh berisi lib/arm64-v8a/.
        ndk {
            abiFilters += "arm64-v8a"
        }
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientIdEscaped\"")
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Keep the explicitly provided keystore when present; otherwise AGP creates
            // its standard debug key, including on clean CI runners.
            signingConfig = if (rootProject.file("debug.keystore").isFile) {
                signingConfigs.getByName("debugConfig")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        release {
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                rootProject.file("proguard/proguard-rules.pro"),
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // APK wajib hanya lib/arm64-v8a/ (C.2.1). abiFilters saja tidak selalu
            // menyaring .so multi-ABI dari AAR dependensi (mis. graphics-path),
            // jadi ABI lain disingkirkan eksplisit di sini; CI memverifikasi ulang.
            excludes += listOf(
                "lib/x86/**",
                "lib/x86_64/**",
                "lib/armeabi-v7a/**",
                "lib/mips/**",
                "lib/mips64/**",
                "lib/riscv64/**",
            )
        }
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

secrets {
    propertiesFileName = ".env"
    defaultPropertiesFileName = "app/secrets.defaults.properties"
    ignoreList.add("GOOGLE_WEB_CLIENT_ID")
}

// Langkah final #29 (treaty 0005) + nilai ulang D15:
// - Hilt dinaikkan 2.56.2 -> 2.60.1: rilis pertama yang mendukung AGP 9
//   new DSL (plugin lama gagal "Android BaseExtension not found" saat
//   android.newDsl=false dicabut; dagger#4944/#5083). 2.60.1 mensyaratkan
//   AGP >= 9.0 + Gradle >= 9.1 — stack kini AGP 9.5.3/Gradle 9.6.0.
// - Blok hilt { enableAggregatingTask = false } (D15, dagger#4976 di
//   Gradle 8.14) dicabut: CI PR langkah-final memverifikasi task
//   agregasi Hilt 2.60.1 hijau di stack baru. Lihat DECISIONS D51.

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
    implementation(project(":rustbridge"))
    implementation(project(":platform"))
    implementation(project(":ui"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)

    // Instrumentasi (job emulator-smoke dispatch-only, D45): smoke launch
    // MainActivity nyata di emulator arm64. Runner default AndroidJUnitRunner.
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.room.runtime)
    androidTestImplementation(libs.kotlinx.coroutines.core)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
