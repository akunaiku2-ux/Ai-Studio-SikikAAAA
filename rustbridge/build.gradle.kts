import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.android.builtin.kotlin)
}

val uniffiBindingsDir = layout.buildDirectory.dir("generated/source/uniffi/main/kotlin")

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

val rustProfile: String = providers.gradleProperty("rustProfile")
    .orElse(providers.gradleProperty("rustBuildType"))
    .orNull
    ?.lowercase()
    ?.takeIf { it == "debug" || it == "release" }
    ?: if (gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }) {
        "release"
    } else {
        "debug"
    }

val buildRust by tasks.registering(Exec::class) {
    group = "build"
    description = "Builds libaistudio_core.so (arm64-v8a) and generates UniFFI Kotlin bindings."
    val skip = providers.gradleProperty("skipRustBuild").isPresent
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/build-rust.sh", rustProfile)
    inputs.property("rustProfile", rustProfile)
    inputs.file(rootProject.file("scripts/build-rust.sh"))
    inputs.file(rootProject.file("rust-core/Cargo.toml"))
    inputs.file(rootProject.file("rust-core/Cargo.lock"))
    inputs.file(rootProject.file("gradle/rust.versions.toml"))
    inputs.files(
        fileTree(rootProject.file("rust-core/aistudio_core")) {
            exclude("target/**")
        },
    )
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libaistudio_core.so"))
    outputs.dir(uniffiBindingsDir)
    onlyIf { !skip }
}

tasks.named("preBuild") {
    dependsOn(buildRust)
}

// Binding UniFFI adalah hasil task buildRust: daftarkan lewat Variant API
// AGP 9 menggantikan pola Provider pada SourceSet API lama
// (kotlin.srcDir(uniffiBindingsDir)) yang ditolak new DSL
// (android.sourceset.disallowProvider).
// addGeneratedSourceDirectory tidak dipakai: buildRust adalah Exec tanpa
// DirectoryProperty output bertipe, dan AGP gagal menyimpulkan task
// produsennya dari DirectoryProperty lepas ("Cannot convert ... to a task",
// CI PR #306 attempt 1). Urutan generate-sebelum-compile tetap dijamin
// wiring lama: preBuild bergantung pada buildRust (di atas), dan
// scripts/build-rust.sh menulis binding ke path tetap ini.
androidComponents {
    onVariants { variant ->
        variant.sources.kotlin?.addStaticSourceDirectory("build/generated/source/uniffi/main/kotlin")
    }
}

dependencies {
    api(project(":contract"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(rust.jna.aar) {
        artifact {
            type = "aar"
        }
    }

    testImplementation(rust.jna.jvm)
    testImplementation(rust.junit)
    testImplementation(rust.kotlinx.coroutines.test)
}
