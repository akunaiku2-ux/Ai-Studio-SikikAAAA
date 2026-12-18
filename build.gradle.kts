import java.time.Duration

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Tes yang menggantung (deadlock/gantung coroutine) harus gagal-cepat dengan
// laporan yang bisa didiagnosis, bukan membakar timeout job CI 60 menit
// tanpa jejak (pernah terjadi pada PR #87: langkah Unit tests cancelled
// oleh timeout job, tanpa XML/laporan apa pun).
tasks.withType<Test>().configureEach {
    timeout.set(Duration.ofMinutes(3))
}
