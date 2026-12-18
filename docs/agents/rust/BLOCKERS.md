# Blockers — Agen Rust (`rust-core` & `:rustbridge`)

Terakhir diperbarui: 2026-12-18.

## Blocker Aktif (Milik RUST)

_Tidak ada blocker aktif yang menghambat pembangunan, pengujian, atau kontrak `:rustbridge` / `rust-core`._

## Catatan Koordinasi Lintas Modul (Non-Blocker)

| ID | Referensi | Pemilik | Status | Ringkasan & Dampak ke RUST |
|---|---|---|---|---|
| R-1 | Issue `#9` | Platform | Terbuka (PR `#39`) | `ownership-guard.yml` sebelumnya memetakan semua cabang `arena/*` ke `platform`, sehingga menghasilkan status *false failure* (non-required) pada PR RUST. Platform telah membuka PR `#39` untuk mendukung awalan judul PR `[rust]`/`[platform]`/`[ui]`, `-PskipRustBuild` pada `testDebugUnitTest`/`lintDebug`, dan eksklusi `lib/riscv64/**`. |
| R-2 | Issue `#16` | Platform | **Tutup (PR `#38`)** | Terselesaikan di `main` (`953bd0a`): 4 temuan audit integrasi `CoreGateway` (reset `interactionId` saat `regenerate`/`editAndRerun`, `onlyThoughts` + fallback judul Drive di `LibraryRepositoryImpl`, probe `CoreGateway` + cek akses Drive di `DiagnosticsRepositoryImpl`, normalisasi MIME & `NonCancellable` `close()` di `LiveRepositoryImpl`) telah diperbaiki. |
| R-3 | Issue `#17` | UI | Terbuka | PR UI `#20` (`f8371d3`) sudah menerapkan konsumsi Markdown inkremental (`MarkdownSnapshot.kt`, satu instance `MarkdownStream` per `message.id`; perhatikan `Contract.kt` `MarkdownStream` tidak memiliki `close()`, handle native dibebaskan oleh `Cleaner` UniFFI 0.33.0 — komentar `#7817706067` telah dikoreksi). Yang masih tersisa di `LiveStreamScreen.kt` adalah filter `liveModels = models.filter { !it.isMedia }` yang menyembunyikan model `-live`/`native-audio` (karena `wire.rs` menandainya `isMedia = true`) dan justru menampilkan model chat teks biasa; UI disarankan menyaring ID `live`/`native-audio` dari daftar penuh sampai ada amandemen kontrak `ModelInfo` (`Issue #32`). |
| R-4 | Issue `#29` | Platform (koordinasi) | Terbuka | Rencana migrasi AGP 9.5 + Gradle 9.6 (`treaty-amendment`). `:rustbridge` sudah memakai `org.gradle.configuration-cache=true`, DSL `com.android.library` standar, `minSdk = 28`, `compileSdk = 36`, dan tanpa API Gradle lawas; siap diverifikasi setelah Platform membuka PR migrasi. |
| R-5 | `RUSTSEC-2026-0374` | Hulu (`uniffi`) | Terpantau | Peringatan *unmaintained* pada `basic-toml 0.1.10` (tanpa versi perbaikan hulu). Terverifikasi via `TREE_DIAG` (run `#50202039309`) **hanya aktif saat build** (`basic-toml 0.1.10 -> askama_derive 0.16.1 -> uniffi_bindgen 0.33.0 -> uniffi 0.33.0`), tidak masuk ke biner `.so` Android runtime. |
| R-6 | Issue `#32` | Platform (dari UI) | Terbuka | Permintaan UI untuk ekspos toggle Interactions di `ChatSession` dan metadata kapabilitas `ModelInfo` lebih rinci (amandemen kontrak aditif). Di sisi RUST, `useInteractionsApi = true` sudah didukung sejak giliran pertama tanpa `interactionId` awal, dan `wire.rs` sudah membaca `supportedGenerationMethods`. Menunggu usulan amandemen terkoordinasi dari Platform. |
