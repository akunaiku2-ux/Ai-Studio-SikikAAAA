# Amandemen 0005 — Migrasi built-in Kotlin AGP 9 per modul (Issue #29)

- Tanggal: 20 Desember 2026
- Pengusul: PLATFORM (Issue #29, menindaklanjuti D46 + TREATY_REQUEST_AGP95)
- Label: treaty-amendment
- Sifat: keputusan koordinasi build (B.6) — tanpa perubahan API/tipe
  kontrak `:contract` dan tanpa perubahan perilaku runtime.

## Latar

Sejak AGP 9.0, Kotlin adalah bawaan AGP; plugin
`org.jetbrains.kotlin.android` tidak kompatibel dengan DSL baru.
Sisi platform (D46/PR #262) telah memigrasikan AGP 9.5.3 + Gradle
9.6.0 dengan opt-out global sementara di `gradle.properties`
(`android.builtInKotlin=false`, `android.newDsl=false`,
`android.sourceset.disallowProvider=false`). Panduan resmi Google
mendukung **migrasi modul-per-modul**: selama opt-out global aktif,
modul yang bermigrasi menerapkan plugin `com.android.built-in-kotlin`
(versi sama dengan AGP) dan mencabut aplikasi
`org.jetbrains.kotlin.android` hanya di modulnya sendiri.

## Keputusan urutan migrasi

1. **Opt-out global tetap aktif** selama transisi
   (`android.builtInKotlin=false` di `gradle.properties`).
2. Tiap pemilik memigrasikan modulnya sendiri (B.2), dengan langkah
   identik per modul:
   - terapkan `com.android.built-in-kotlin` (versi = AGP dari katalog);
   - cabut aplikasi `org.jetbrains.kotlin.android`;
   - `android.kotlinOptions {}` → `kotlin { compilerOptions {} }`;
   - direktori sumber Kotlin tambahan hanya via
     `android.sourceSets { kotlin.directories }` atau Variant API
     (`addStaticSourceDirectory`/`addGeneratedSourceDirectory`) —
     bukan `kotlin.sourceSets`, bukan `java.directories`,
     bukan Provider pada SourceSet API lama;
   - plugin Kotlin lain (compose) tetap diterapkan; versi katalog
     yang dideklarasikan (>= 2.2.10) menyelaraskan KGP runtime AGP 9.5.
3. **Urutan**: PLATFORM lebih dulu (`:contract`, `:platform`, `:app`),
   lalu UI (`:ui`, `:designsystem`), lalu RUST (`:rustbridge` —
   termasuk mengganti pola Provider SourceSet pada
   `rustbridge/build.gradle.kts:25` ke Variant API).
4. **Langkah final** (PLATFORM, setelah ketiga pemilik terkonfirmasi
   selesai): cabut opt-out global (`builtInKotlin`, `newDsl`, dan
   `sourceset.disallowProvider` bila langkah RUST selesai), cabut
   aplikasi `com.android.built-in-kotlin` per modul, cabut alias
   `kotlin-android` dari katalog + root, dan nilai ulang
   `hilt { enableAggregatingTask = false }` (D15) di stack built-in.

## Gerbang verifikasi tiap langkah

Pipeline penuh hijau pada PR modulnya: tes modul terdampak, lint,
assemble, configuration-cache + build-cache, APK tetap arm64-only.
Langkah final juga wajib dispatch **Emulator Smoke** hijau.

## Kompatibilitas

Tidak ada perubahan kontrak API, skema Room, atau perilaku aplikasi.
Perubahan murni pada skrip build per modul pemilik masing-masing;
tidak ada PR yang melintasi wilayah pemilik lain (B.2) — koordinasi
lewat amandemen ini.
