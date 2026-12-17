# Blockers — Agen Rust (`rust-core` & `:rustbridge`)

Terakhir diperbarui: 2026-12-17.

## Blocker Aktif (Milik RUST)

_Tidak ada blocker aktif yang menghambat pembangunan, pengujian, atau kontrak `:rustbridge` / `rust-core`._

## Catatan Koordinasi Lintas Modul (Non-Blocker)

| ID | Referensi | Pemilik | Status | Ringkasan & Dampak ke RUST |
|---|---|---|---|---|
| R-1 | Issue `#9` | Platform | Terbuka | `ownership-guard.yml` memetakan semua cabang `arena/*` ke `platform`, sehingga menghasilkan status *false failure* (non-required) pada PR RUST. Semua perubahan RUST tetap dibatasi ketat ke path milik RUST. |
| R-2 | Issue `#16` | Platform | Terbuka | Rekomendasi pemakaian streaming & penanganan `CoreError` di lapisan repository; tidak membutuhkan perubahan pada `Contract.kt` atau `rust-core`. |
| R-3 | Issue `#17` | UI | Terbuka | Catatan koordinasi untuk PR UI `#20`: filter `liveModels = models.filter { !it.isMedia }` masih menyertakan model chat teks biasa (`ModelInfo` di `Contract.kt` bersifat beku tanpa field `supportsLive`, sehingga UI disarankan menyaring ID `live`/`native-audio` sampai ada amendemen kontrak bila diperlukan), dan `markdown.newStream()` dipanggil ulang per pembaruan (disarankan menyimpan satu instance `MarkdownStream` per pesan aktif agar *incremental commit* optimal). |
| R-4 | Issue `#29` | Platform (koordinasi) | Terbuka | Rencana migrasi AGP 9.5 + Gradle 9.6 (`treaty-amendment`). `:rustbridge` sudah memakai `org.gradle.configuration-cache=true`, DSL `com.android.library` standar, `minSdk = 28`, `compileSdk = 36`, dan tanpa API Gradle lawas; siap diverifikasi setelah Platform membuka PR migrasi. |
| R-5 | `RUSTSEC-2026-0374` | Hulu (`uniffi`) | Terpantau | Peringatan *unmaintained* pada `basic-toml 0.1.10` (tanpa versi perbaikan hulu). Terverifikasi via `TREE_DIAG` (run `#50136314554`/`#50140264159`) **hanya aktif saat build** (`basic-toml 0.1.10 -> askama_derive 0.16.1 -> uniffi_bindgen 0.33.0 -> uniffi 0.33.0`), tidak masuk ke biner `.so` Android runtime. |
| R-6 | Issue `#32` | Platform (dari UI) | Terbuka | Permintaan UI untuk ekspos toggle Interactions di `ChatSession` dan metadata kapabilitas `ModelInfo` lebih rinci (amandemen kontrak aditif). Di sisi RUST, `useInteractionsApi = true` sudah didukung sejak giliran pertama tanpa `interactionId` awal, dan `wire.rs` sudah membaca `supportedGenerationMethods`. Menunggu usulan amandemen terkoordinasi dari Platform. |
