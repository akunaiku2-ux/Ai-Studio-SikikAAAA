# Laporan Akhir — Agen Rust

**Status**: Selesai. Seluruh butir *Definition of Done* (C.8) terpenuhi dan terverifikasi di `main` (commit kode terbaru `4ca76e9`, run CI [`#50080948027`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50080948027)).

---

## 1. Ringkasan Riset & Implementasi API Gemini / Drive (Desember 2026)

Detail lengkap riset tercatat di [`docs/agents/rust/RESEARCH.md`](./RESEARCH.md). Cakupan yang diimplementasikan di `rust-core/aistudio_core`:

- **Generate & Streaming (`gemini/mod.rs`, `gemini/wire.rs`)**: `generateContent`, `streamGenerateContent` (SSE), `countTokens`, dan `models.list` (paginasi dibatasi `MAX_MODEL_PAGES = 50`, klasifikasi heuristik `supportsThinking`, `supportsMultimodal`, `isMedia`, `isFast`). Mendukung Google Search Grounding, Google Maps Grounding, URL Context, Code Execution, Function Calling, Structured Output (`responseMimeType`/`responseSchemaJson`), `mediaResolution`, Safety Settings, dan ekstraksi `Citation`.
- **Konfigurasi Pemikiran (`thinkingLevel` vs `thinkingBudget`)**: Memetakan `thinkingLevel` (`MINIMAL`/`LOW`/`MEDIUM`/`HIGH`) untuk seri Gemini 3/4 dan `thinkingBudget` untuk seri 2.5, disertai `includeThoughts`. Tidak pernah mengirim keduanya bersamaan (mencegah HTTP 400). `thoughtSignature` diteruskan balik secara verbatim tanpa menggabungkan `Part`.
- **Interactions API (`gemini/interactions.rs`)**: `POST /v1beta/interactions` (aktif ketika `useInteractionsApi = true`) mendukung `previous_interaction_id`, `thinking_level` huruf kecil, skema `steps` Mei 2026, streaming SSE dengan resume `GET ...?stream=true&alt=sse&last_event_id=...`, serta polling tugas latar (`queued`/`in_progress`).
- **Live API (`gemini/live.rs`)**: WebSocket `BidiGenerateContent` via `tokio-tungstenite 0.30` + `rustls`, autentikasi lewat header `x-goog-api-key`, kanal keluar berbatas (`OUTBOUND_CHANNEL_CAPACITY = 64`), audio PCM 16 kHz masuk / 24 kHz keluar, frame JPEG, transkrip dua arah, interupsi, `turnComplete`, *keep-alive* ping, penutupan rapi kode 1000, serta `sessionResumption` + reconnect `goAway`. Flag `enableAffectiveDialog` dan `proactiveAudio` hanya dikirim untuk Gemini 2.5 Live (menghindari galat pada 3.1/3.8/4 Live).
- **Files & Media API (`gemini/files.rs`, `gemini/media.rs`)**:
  - Resumable/chunked upload streaming langsung dari disk (`tokio::fs::File`, tanpa memuat file penuh ke RAM), penanganan file 0-byte, pemulihan offset via `query` (dengan guard `server_offset > total_bytes`), progres `UploadEvent.Progress`, dan polling hingga `ACTIVE`.
  - Gambar (Gemini native `:generateContent` & Imagen `:predict`), Video Veo (`:predictLongRunning` + polling + unduh dengan guard asal host `is_same_origin_host` agar `x-goog-api-key` tidak bocor ke domain pihak ketiga), TTS single/multi-speaker, serta Lyria 3/3.5 (`:generateContent`) dan `lyria-002` (`:predict`). `lyria-realtime-exp` (dimatikan 15 Des 2026) ditolak eksplisit dengan `CoreError::BadRequest`.
- **Google Drive REST v3 & Codec JSON AI Studio (`drive/mod.rs`, `drive/codec.rs`)**: Pencarian folder `Google AI Studio`, list berpaginasi, baca (`alt=media`), tulis/update (`multipart/related`), rename, hapus (seluruh literal query di-escape dan segmen path di-encode). Codec defensif berbasis `serde_json::Map` mempertahankan seluruh field tak dikenal di setiap level (`root`, `runSettings`, `systemInstruction`, `chunkedPrompt`, `chunks[i]`) melalui envelope `StudioPrompt.extraJson`, serta mendukung `isThought`, `thoughtSignature`, `inlineData`/`fileData`, dan varian legacy `contents[]`.
- **Komponen Inti Lain**:
  - **Parser SSE (`sse.rs`)**: Buffer byte mentah (`Vec<u8>`), mendukung `\r\n`/`\n`/`\r`, BOM, komentar, `data:` multibaris, dan event tanpa batas ukuran; aman terhadap pemotongan UTF-8 multi-byte/emoji di setiap batas byte.
  - **Lexer Markdown Inkremental (`markdown.rs`, `pulldown-cmark 0.13`)**: `append`/`finish` mengembalikan snapshot `MdBlock` (termasuk `CodeBlock.closed = false` saat belum tertutup), mendukung heading, paragraf, bold/italic/code/link, kode berbahasa, tabel, kutipan, daftar bersarang, garis horizontal, dan blok matematika `$$ ... $$`, dengan kompleksitas efektif sub-kuadratik.
  - **Kripto (`crypto.rs`)**: AES-256-GCM (kunci 32 byte, nonce acak 12 byte di awal ciphertext, `zeroize` pada buffer kunci) dan `sha256Hex`.
  - **Estimator Token (`tokens.rs`)**: Heuristik O(n) nol alokasi berbobot skrip (~±20–25% terhadap fixture referensi; lihat ADR-010).

---

## 2. Arsitektur Crate, Jembatan UniFFI & Konfirmasi TLS

- **Workspace `rust-core/`**: Satu crate pustaka `aistudio_core` (`crate-type = ["cdylib", "lib"]`, `edition = "2021"`, `license = "GPL-3.0-or-later"`) tanpa blok `unsafe`, tanpa `println!`/`dbg!`, tanpa `TODO`/`todo!()`/`unimplemented!()`, dan tanpa `.unwrap()`/`.expect()`/`panic!()` pada kode produksi (`#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic))]` di seluruh modul inti).
- **Runtime & Jaringan (`runtime.rs`)**: Satu runtime Tokio via `OnceLock` (`worker_threads = 2`, `max_blocking_threads = 4`, `aistudio-core-rt`). Retry eksponensial dengan jitter hanya untuk error sementara non-stream yang aman diulang (menghormati `Retry-After`). Sanitasi `key=` (`sanitize_error_text`) diterapkan pada pesan error HTTP/reqwest/WS; API key hanya dikirim lewat header `x-goog-api-key` dan token Drive lewat `Authorization: Bearer`.
- **Konfirmasi `rustls` tanpa OpenSSL**:
  - `reqwest 0.13` memakai `rustls-no-provider` + `rustls::ClientConfig` terprakonfigurasi (`ring` + `webpki-roots 0.26`) via `tls_backend_preconfigured` (ALPN `h2`/`http/1.1`).
  - `tokio-tungstenite 0.30` memakai fitur `rustls-tls-webpki-roots` (HTTP/1.1 TLS upgrade dengan `ring` default provider + `webpki-roots 0.26`).
  - Langkah wajib CI memeriksa `cargo tree -p aistudio_core -i <crate>` untuk `openssl`, `openssl-sys`, `native-tls`, dan `aws-lc-sys` — keempatnya **tidak ditemukan** (exit non-zero). `readelf -dW` pada `.so` release hanya menampilkan `libdl.so`, `libm.so`, dan `libc.so`.
  - Catatan transparan: `reqwest 0.13`'s `rustls-no-provider` tetap mencantumkan `rustls-platform-verifier 0.7.1` di graf Cargo, namun dilewati sepenuhnya saat runtime via `tls_backend_preconfigured` dan tidak memerlukan inisialisasi JNI Android.
- **Jembatan UniFFI (`ffi.rs`) & `:rustbridge`**:
  - `uniffi = "=0.33.0"` (proc-macro `setup_scaffolding!("aistudio_core")`, backend JNA `5.19.1`), generator binary `uniffi-bindgen` tersemat di crate yang sama di balik fitur `bindgen-cli` (`gradle/rust.versions.toml` mengunci `uniffi = "0.33.0"`, `cargoNdk = "4.1.2"`).
  - Seluruh **20 metode `CoreGateway`** terekspos lewat `FfiCoreBridge` dan diimplementasikan di `RustCoreGateway.kt` (0 metode terlewat).
  - 4 *foreign callback trait* (`FfiStreamListener`, `FfiUploadListener`, `FfiMediaListener`, `FfiLiveListener`) diadaptasi menjadi `callbackFlow` (`Channel.UNLIMITED`) dengan pembatalan kooperatif `awaitClose { handle.cancel() }` (menjaga `CoreError.Cancelled(partialText)`), serta `MutableSharedFlow(extraBufferCapacity = 256, DROP_OLDEST)` untuk `LiveChannel`.
  - Titik masuk tetap `RustCoreFactory.create(context)` (singleton thread-safe, tidak menahan `Activity` context), `consumer-rules.pro` untuk R8/ProGuard (termasuk R8 full mode: `RuntimeVisibleAnnotations`, `Structure$ByValue`/`ByReference`, dan `-dontwarn java.lang.foreign.**`), dan task Gradle `:rustbridge:buildRust` terhubung ke `preBuild` dengan deklarasi `inputs`/`outputs` (`UP-TO-DATE` antar task), `-PrustProfile` / `-PrustBuildType`, dan `-PskipRustBuild`.
- **Skrip Build & CI**: `scripts/build-rust.sh <debug|release>` bersifat idempotent dan cepat pada build ulang no-op lewat stamp SHA-256 (`rustbridge/build/generated/source/uniffi/.build-stamp`), memvalidasi `ANDROID_NDK_HOME`, memasang target `aarch64-linux-android` & `cargo-ndk 4.1.2` bila perlu, menjaga `jniLibs/` eksklusif `arm64-v8a`, menyelaraskan halaman ELF 16 KB (`-Wl,-z,max-page-size=16384`), menghasilkan binding Kotlin ke direktori ter-`.gitignore`, dan melakukan `llvm-strip --strip-unneeded` pada mode `release`. Workflow `.github/workflows/rust-core.yml` mematuhi Treaty B.7 & C.6 (hanya `Swatinem/rust-cache@v2`, `paths:` terfilter, `concurrency`, `permissions: contents: read`, debug di PR, release hanya di `push` ke `main`).

---

## 3. Bukti Verifikasi & CI

Karena sandbox tidak memiliki toolchain Rust/Java/Android SDK lokal, seluruh build dan pengujian diverifikasi di GitHub Actions (`ubuntu-latest`):

### Riwayat PR & Run CI Hijau
| PR | Tujuan | Commit Merge | Run CI |
| --- | --- | --- | --- |
| [`#3`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/3) | Simpan master prompt Agen Rust di repo | `d6494cf` | (docs-only) |
| [`#5`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/5) | Scaffold 6 modul Gradle (B.3a), `aistudio_core`, `rustbridge`, `build-rust.sh`, CI | `23c0309` | PR hijau [`#50064018925`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50064018925) (debug) |
| [`#6`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/6) | Fix pencarian symlink `llvm-strip` di NDK 27 & selaraskan `webpki-roots = "0.26"` | `9054ee3` | PR hijau [`#50065841243`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50065841243); `main` release hijau [`#50067057473`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50067057473) |
| [`#7`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/7) | Dokumentasi awal `SIZE.md`, `FINAL_REPORT.md`, ADR-012 | `e0f4895` | (docs-only) |
| [`#8`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/8) | Pisahkan `responseId` dari `interactionId`, `BTreeMap` flush EOF, caching stamp `build-rust.sh` + `inputs`/`outputs` Gradle + alias `-PrustBuildType`, aturan R8 full mode | `4ca76e9` | PR hijau [`#50079842136`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50079842136); **`main` release hijau [`#50080948027`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50080948027)** |

### Hasil Run CI `main` Release Terbaru ([`#50080948027`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50080948027), commit `4ca76e9`)
- **Job 1 — `Format, Clippy, Test & TLS Audit`** (`154401288565`, **28s**, `success`):
  - `cargo fmt --all -- --check`: **OK**
  - `cargo clippy --lib -- -D warnings` & `cargo clippy --all-targets -- -D warnings`: **OK**
  - `cargo test`: **`test result: ok. 41 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.27s`** (+ 0 doctests). Mencakup seluruh butir C.5 (codec Drive round-trip & legacy, SSE potong eksaustif setiap batas byte UTF-8/emoji & event besar, pemetaan error HTTP/`Retry-After`, sanitasi `key=`, pembatalan dengan `partialText`, pemisahan `responseId` vs `interactionId`, estimator token, lexer markdown + `proptest` + uji sub-kuadratik, AES-GCM/SHA-256, upload resumable + 0-byte + recovery `query`, polling Interactions/Veo, media image/TTS/Lyria + guard origin API key, Live WS handshake/IO/`goAway` reconnect/flag 2.5 vs 3/4, dan `live_gemini_smoke_optional` yang dilewati bersih bila `GEMINI_API_KEY` kosong).
  - Audit pohon TLS (`openssl`, `openssl-sys`, `native-tls`, `aws-lc-sys`): **OK (semua absen)**.
- **Job 2 — `Android arm64-v8a Build & Rustbridge Tests`** (`154401722780`, **2m59s**, `success`):
  - `scripts/build-rust.sh release` (`rustc 1.100.1`, NDK `27.3.13750724`): **OK** (4.294.008 byte tidak terkompresi / 4,10 MiB; artefak ZIP `libaistudio_core-arm64-v8a-release` = 2.141.281 byte).
  - Eksklusivitas ABI: hanya `arm64-v8a`; `ELF64 AArch64`; 4 segmen `LOAD` semuanya `0x4000` (16 KB); `NEEDED` hanya `[libdl.so]`, `[libm.so]`, `[libc.so]`; simbol ekspor `uniffi_aistudio_core_fn_constructor_fficorebridge_new` terverifikasi.
  - Gradle: `:rustbridge:preDebugBuild --dry-run` memuat `:rustbridge:buildRust`; `:contract:compileDebugKotlin`, `:rustbridge:compileDebugKotlin`, `:app:compileDebugKotlin`, dan **`:rustbridge:compileReleaseKotlin`** semuanya **OK**.
  - Unit test JVM `:rustbridge:testDebugUnitTest`: **`app.aistudio.mobile.rustbridge.RustCoreGatewayTest: tests=5, failures=0, errors=0`**.
- **Rincian ukuran & ELF lengkap**: [`docs/agents/rust/SIZE.md`](./SIZE.md).
- **Audit diri (Treaty B.8.4)**:
  - Putaran 1–2 (PR `#5` & `#6`): memperbaiki `FfiLiveChannel::close` → `close_session`, batas `MAX_MODEL_PAGES = 50`, guard `server_offset > total_bytes` + uji 0-byte/`query`, `tokio` fitur `macros` non-test, `cargo-ndk` `is_fresh`, pemeriksaan dynsym UniFFI, symlink `llvm-strip` di NDK 27, dan `webpki-roots = "0.26"`.
  - Putaran 3–4 (pasca-PR `#6`): dua putaran berturut-turut tanpa temuan cacat kode/CI baru.
  - Putaran 5 (audit integrasi pasca-pembaruan PR `#2` Platform → PR `#8` & Issue [`#9`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/9)): memisahkan `responseId` dari `interactionId`, mengganti `pending_calls` ke `BTreeMap`, menambahkan stamp SHA-256 `build-rust.sh` + `inputs`/`outputs` Gradle + alias `-PrustBuildType`, memperkuat `consumer-rules.pro` untuk R8 full mode, dan membuka Issue `#9` (`for:platform`) untuk `ownership-guard.yml` (`arena/*`), `-PskipRustBuild` pada `android-build.yml`, serta `lib/riscv64/**`.

---

## 4. Keputusan Penting, Amandemen Kontrak & Halangan

- **Keputusan arsitektur (ADR-001 s.d. ADR-013)**: terdokumentasi di [`docs/agents/rust/DECISIONS.md`](./DECISIONS.md).
- **Amandemen kontrak (B.6)**: **Tidak ada.** Kontrak v1 pada `contract/.../Contract.kt` tetap dibekukan dan tidak diubah.
- **Halangan tersisa**: **Tidak ada** halangan untuk DoD Agen Rust. Catatan lingkungan & lintas-agen:
  1. Uji smoke langsung terhadap endpoint Gemini (`live_gemini_smoke_optional`) belum dijalankan karena `GEMINI_API_KEY` tidak disediakan di sandbox/CI; jalankan secara opsional dengan `GEMINI_API_KEY=... cargo test --manifest-path rust-core/Cargo.toml live_gemini_smoke_optional`.
  2. Sandbox tidak memiliki Rust/Java/Android SDK lokal dan memblokir host unduh log mentah GitHub/Azure, sehingga seluruh verifikasi dijalankan melalui GitHub Actions (`RustCoreMetrics`, `RustTestSummary`, `RustbridgeTests`, dan anotasi terkompresi gzip+base64).
  3. Di repositori masih terdapat PR terbuka milik agen lain (`#1` `[ui]` dan `#2` `[platform]`) yang tidak disentuh sesuai Treaty B.2 (`Rust Core CI` di PR `#2` hijau; kegagalan CI terbaru keduanya berada di file milik masing-masing: `designsystem/AiStudioTheme.kt` dan `platform/live/LiveRepositoryImpl.kt`). Catatan kompatibilitas wilayah Platform telah dibuka di Issue [`#9`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/9) (`for:platform`).
