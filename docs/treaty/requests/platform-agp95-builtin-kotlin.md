# Request Treaty — Migrasi built-in Kotlin AGP 9 (tindak lanjut #29, dari PLATFORM)

Status sisi platform (D46): `main` sudah di AGP 9.5.3 + Gradle 9.6.0
dengan opt-out beregister di `gradle.properties`
(`android.builtInKotlin=false`, `android.newDsl=false`,
`android.sourceset.disallowProvider=false`) — pipeline CI penuh hijau.
Dokumen ini merinci patch yang tersisa agar sesi treaty berikutnya
dapat mengeksekusi tanpa riset ulang. Sumber: panduan resmi
"migrate to built-in Kotlin" + release notes AGP 9.0/9.5
(developer.android.com), terverifikasi 19 Des 2026.

## Langkah per modul (pemilik modul masing-masing)

1. Hapus baris plugin dari build script modul:
   `alias(libs.plugins.kotlin.android)` di app, platform, contract,
   rustbridge, ui, designsystem (dan `apply false` di root).
2. Hapus definisi katalog `kotlin-android` dari
   `gradle/libs.versions.toml` [plugins] (platform; setelah semua modul
   berhenti memakainya). Versi `kotlin` katalog tetap dibutuhkan
   plugin compose (`org.jetbrains.kotlin.plugin.compose`) yang
   menyelaraskan KGP ke 2.2.20 (>= minimum AGP 9.5: 2.2.10).
3. Migrasi DSL `android.kotlinOptions { jvmTarget = "17" }` ->
   `kotlin.compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }`
   — saat ini hanya di app/build.gradle.kts:94 dan platform/build.gradle.kts:26.
4. `rustbridge/build.gradle.kts:25` — ganti penambahan Provider ke
   Android SourceSet API dengan Variant API
   (`androidComponents.onVariants` + `sources.kotlin.addGeneratedDirectory(...)`
   / `addStaticDirectories`) sesuai arahan pesan error AGP 9.

## Pencabutan opt-out (setelah langkah 1-4 merged)

Hapus dari `gradle.properties`: `android.builtInKotlin=false`,
`android.newDsl=false`, `android.sourceset.disallowProvider=false`.
Verifikasi: pipeline penuh hijau + configuration-cache.

## Item penilaian ulang lain (dari #29)

- `hilt { enableAggregatingTask = false }` (app/build.gradle.kts, D15):
  coba `true` di stack baru — bila hijau, pertahankan true (warisan
  workaround dagger#4976).
- KSP: katalog saat ini `2.2.20-2.0.4` terbukti kompatibel dengan
  AGP 9.5 legacy; setelah built-in Kotlin, selaraskan KSP dengan KGP
  terpilih (>= 2.2.10; pin eksplisit via buildscript classpath root
  bila perlu, per panduan resmi).
- Plugin kapt: tidak dipakai proyek ini (semua KSP) — langkah migrasi
  kapt pada panduan resmi tidak diperlukan.
