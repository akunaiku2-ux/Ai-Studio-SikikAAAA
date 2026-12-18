# Blockers — Agen Rust (`rust-core` & `:rustbridge`)

Terakhir diperbarui: 2026-12-18.

## Blocker Aktif (Milik RUST)

_Tidak ada blocker aktif yang menghambat pembangunan, pengujian, atau kontrak `:rustbridge` / `rust-core`._

## Catatan Koordinasi Lintas Modul (Non-Blocker)

| ID | Referensi | Pemilik | Status | Ringkasan & Dampak ke RUST |
|---|---|---|---|---|
| R-1 | Issue `#9` | Platform | **Tutup (PR `#39`)** | Terselesaikan di `main` (`1289267`): `ownership-guard.yml` mengenali awalan judul PR `[rust]`/`[platform]`/`[ui]` pada cabang `arena/*` (terverifikasi hijau pada PR `#40` & `#46`), disertai `-PskipRustBuild` pada `testDebugUnitTest`/`lintDebug` dan eksklusi `lib/riscv64/**`. |
| R-2 | Issue `#16` | Platform | **Tutup (PR `#38`)** | Terselesaikan di `main` (`953bd0a`): 4 temuan audit integrasi `CoreGateway` (reset `interactionId` saat `regenerate`/`editAndRerun`, `onlyThoughts` + fallback judul Drive di `LibraryRepositoryImpl`, probe `CoreGateway` + cek akses Drive di `DiagnosticsRepositoryImpl`, normalisasi MIME & `NonCancellable` `close()` di `LiveRepositoryImpl`) telah diperbaiki. |
| R-3 | Issue `#17` | UI | Terbuka | PR UI `#20` (`f8371d3`) sudah menerapkan konsumsi Markdown inkremental (`MarkdownSnapshot.kt`, satu instance `MarkdownStream` per `message.id`; `Contract.kt` `MarkdownStream` tidak memiliki `close()`, handle native dibebaskan oleh `Cleaner` UniFFI 0.33.0 — komentar `#7817706067` telah dikoreksi). Yang masih tersisa di `LiveStreamScreen.kt` adalah filter `liveModels = models.filter { !it.isMedia }` yang menyembunyikan model `-live`/`native-audio` (karena `wire.rs` menandainya `isMedia = true`) dan justru menampilkan model chat teks biasa; UI disarankan menyaring ID `live`/`native-audio` dari daftar penuh sampai ada amandemen `supportsLive` (belum tercakup Amandemen 0001). |
| R-4 | Issue `#29` | Platform (koordinasi) | Terbuka | Rencana migrasi AGP 9.5 + Gradle 9.6 (`treaty-amendment`). `:rustbridge` sudah memakai `org.gradle.configuration-cache=true`, DSL `com.android.library` standar, `minSdk = 28`, `compileSdk = 36`, dan tanpa API Gradle lawas; siap diverifikasi setelah Platform membuka PR migrasi. |
| R-5 | `RUSTSEC-2026-0374` | Hulu (`uniffi`) | Terpantau | Peringatan *unmaintained* pada `basic-toml 0.1.10` (tanpa versi perbaikan hulu). Terverifikasi via `TREE_DIAG` (run `#50211980840`) **hanya aktif saat build** (`basic-toml 0.1.10 -> askama_derive 0.16.1 -> uniffi_bindgen 0.33.0 -> uniffi 0.33.0`), tidak masuk ke biner `.so` Android runtime. |
| R-6 | Issue `#32`, `#42`, `#44` | Platform / RUST / UI | **Tutup (PR `#41`, `#45`, `#46`, `#49`, `#51`, `#52`)** | Amandemen treaty aditif 0001 (`docs/treaty/amendments/0001-interactions-mode-dan-kapabilitas-model.md`, PR `#41` `46f9b83`) selesai lintas seluruh modul: RUST mengisi 5 kapabilitas presisi `ModelInfo` + `safety_settings` Interactions (PR `#46` `c61022c`, ADR-019) dan mengamankan `ULTRA_HIGH` per-part, `thinkingLevel` usang pada model *budget-only*, `gemini-live-1`, serta galat string/array `errors` Interactions (PR `#52` `274c86d`, ADR-020); UI menghormati kapabilitas & membuka toggle Interactions/ganti model pada chat aktif (PR `#45` `257d6fd`, PR `#51` `3aaad89`); Platform mereset `interactionId` saat mode/model berubah (PR `#49` `1613b83`, Issue `#44` ditutup). |
| R-7 | Issue `#47` | Platform | **Tutup (PR `#50`)** | Runtime Robolectric SDK 34 dipin offline via `gradle/libs.versions.toml` (`robolectric-sdk34`) di PR `#50` (`07f90d7`), menghilangkan ketergantungan unduhan Maven Central saat uji unit Android (yang sebelumnya sempat memicu 1 kali *retry* pada `Android Build` PR `#52` `#50210673940`). `Rust Core CI` `#50211980840` pada `07f90d7` terverifikasi hijau penuh. |
