# Catatan Keputusan Arsitektur — Agen Rust

## ADR-001: Pin `uniffi =0.33.0` dengan Proc-Macro & Backend JNA
- **Konteks**: C.2.2 mewajibkan versi crate `uniffi` dan generator binding identik, serta memilih pendekatan paling stabil.
- **Opsi**: (a) UDL + `build.rs`, (b) Proc-macro + JNA (`uniffi 0.33.0`), (c) `uniffi-bindgen-kotlin-jni` eksperimental.
- **Keputusan**: (b) Proc-macro (`uniffi::setup_scaffolding!("aistudio_core")`) dengan backend JNA (`net.java.dev.jna:jna:5.19.1`). Binary `uniffi-bindgen` disematkan langsung di `aistudio_core` di balik fitur opsional `bindgen-cli` (`uniffi/cli`, `uniffi/cargo-metadata`) sehingga generator selalu 100% cocok dengan versi library di `Cargo.lock`.
- **Alasan**: `uniffi-bindgen-kotlin-jni` baru diperkenalkan di 0.33.0 dan masih eksperimental (memiliki bug Android `FindClass` dari thread Tokio #3116). Proc-macro di 0.33.0 mendukung enum rekursif (`MdBlock`/`MdInline`) dan `#[uniffi::export(foreign)]` secara native tanpa duplikasi definisi UDL.

## ADR-002: TLS `rustls` + `ring` + `webpki-roots` via `tls_backend_preconfigured`
- **Konteks**: C.2.1 melarang `openssl`/`openssl-sys`/`native-tls`. Di `reqwest 0.13`, default TLS adalah `aws-lc-rs` + `rustls-platform-verifier`.
- **Opsi**: (a) `reqwest` 0.13 default (`aws-lc-rs` + `rustls-platform-verifier`), (b) `reqwest` 0.13 `rustls-no-provider` + `rustls` (`ring`) + `webpki-roots 0.26` via `tls_backend_preconfigured`, (c) bertahan di `reqwest` 0.12.
- **Keputusan**: (b).
- **Alasan**: `rustls-platform-verifier` di Android mewajibkan inisialisasi JNI (`init_hosted`) dan artefak AAR Maven khusus serta pernah menolak sertifikat tanpa OCSP responder. `aws-lc-sys` mengompilasi kode C besar dan rawan bentrok simbol `OPENSSL_free`/`sdallocx` di Android. Dengan `ring` + `webpki-roots 0.26`, `reqwest` dan `tokio-tungstenite 0.30` berbagi satu provider kripto dan satu tabel root CA (versi `0.26` yang sama persis dengan `tokio-tungstenite 0.30`) tanpa inisialisasi JNI dan tanpa OpenSSL. Catatan: fitur `rustls-no-provider` milik `reqwest 0.13` tetap mencantumkan `dep:rustls-platform-verifier` secara transitif di graf dependensi Cargo (`rustls-platform-verifier 0.7.1`, yang di target host menarik `rustls-native-certs`/`openssl-probe`), namun sepenuhnya dilewati saat runtime lewat `tls_backend_preconfigured` dan dieliminasi oleh LTO saat build release. Pemeriksaan CI memastikan `openssl`, `openssl-sys`, `native-tls`, dan `aws-lc-sys` tidak ada di pohon dependensi `aistudio_core`.

## ADR-003: Satu Runtime Tokio Terbatas via `OnceLock` (Tanpa `uniffi/tokio`)
- **Konteks**: C.2.5 mewajibkan satu runtime multi-thread kecil via `OnceLock` dengan jumlah thread terbatas demi baterai dan RAM.
- **Keputusan**: `runtime::handle()` membuat satu runtime Tokio (`worker_threads = 2`, `max_blocking_threads = 4`). Fungsi `async` UniFFI di-spawn eksplisit ke runtime ini dan `await` pada `JoinHandle`-nya, sehingga fitur `uniffi/tokio` (yang memakai runtime global terpisah) tidak diperlukan.

## ADR-004: Strip `.so` Setelah `uniffi-bindgen` & Penyelarasan Halaman 16 KB
- **Konteks**: `[profile.release] strip = true` menghapus simbol/metadata ELF yang dibutuhkan `uniffi-bindgen` ketika mengekstrak metadata dari `.so`. Selain itu Google Play mewajibkan *16 KB page alignment* untuk target API 35+.
- **Keputusan**: `Cargo.toml` tetap menyetel `strip = true`, `lto = true`, `codegen-units = 1`, `opt-level = "z"`, `panic = "abort"`. Pada mode `release`, `scripts/build-rust.sh` membangun sementara dengan `CARGO_PROFILE_RELEASE_STRIP=none`, menjalankan `uniffi-bindgen generate`, memverifikasi ekspor Kotlin penting ada, lalu menjalankan `llvm-strip --strip-unneeded` pada `libaistudio_core.so`. `RUSTFLAGS` menyertakan `-C link-arg=-Wl,-z,max-page-size=16384`.

## ADR-005: Pembatalan Stream Kooperatif untuk Menjaga `partialText`
- **Konteks**: B.5 & C.4.1 mewajibkan pembatalan `streamGenerate` mengembalikan `CoreError.Cancelled(partialText)` dengan teks parsial utuh.
- **Keputusan**: `FfiTaskHandle` menyimpan `Arc<CancelToken>` (`AtomicBool` + `tokio::sync::Notify`). Loop stream `tokio::select!` pada notifikasi pembatalan, lalu mengirim `CoreError::Cancelled { partial_text }` melalui callback sebelum menutup stream HTTP.

## ADR-006: Envelope `extraJson` Multi-Level pada Codec Drive AI Studio
- **Konteks**: B.5 membekukan `StudioPrompt` dengan satu field `extraJson: String`, sedangkan C.4.2 mewajibkan field tak dikenal dipertahankan utuh di setiap level (`root`, `runSettings`, `systemInstruction`, `chunkedPrompt`, `chunks[i]`).
- **Keputusan**: Jika ada field tak dikenal di level mana pun, `extraJson` menyimpan objek envelope berpenanda `{"_top": ..., "_runSettings": ..., "_systemInstruction": ..., "_chunkedPrompt": ..., "_chunks": [...]}` (hanya kunci non-kosong). Saat `serializePromptJson`, envelope dibongkar kembali ke level asalnya. Jika pemanggil mengirim JSON datar kustom tanpa kunci internal, isinya digabungkan ke level root.

## ADR-007: Normalisasi ID Model & Heuristik Klasifikasi `listModels`
- **Konteks**: `models.list` mengembalikan `name` seperti `"models/gemini-3.8-flash"`.
- **Keputusan**: `ModelInfo.id` menanggalkan awalan `"models/"` agar bersih bagi UI, sementara semua pemanggilan endpoint menerima baik `"gemini-3.8-flash"` maupun `"models/gemini-3.8-flash"`.
- **Heuristik klasifikasi**:
  - `isMedia`: ID mengandung `imagen`, `veo`, `lyria`, `-image`, `nano-banana`, `-tts`, atau `-live`.
  - `supportsThinking`: field `thinking == true` dari API, atau ID mengandung `thinking`, `gemini-2.5`, `gemini-3`, `gemini-4` (kecuali `embedding`, `aqa`, `imagen`, `veo`, `lyria`, `-tts`, `live`).
  - `supportsMultimodal`: bukan `embedding`/`aqa`, dan ID diawali `gemini-`, `learnlm`, `veo`, `lyria-3`, atau `nano-banana`.
  - `isFast`: ID mengandung `flash`, `lite`, `carbon`, atau `argon` (selama bukan `embedding`).

## ADR-008: Pencegahan Konflik `thinkingLevel` vs `thinkingBudget`
- **Konteks**: Gemini API mengembalikan `400` jika `thinkingLevel` dan `thinkingBudget` dikirim bersamaan.
- **Keputusan**: Jika keduanya terisi di `ThinkingConfig`, untuk model `gemini-2.5` (atau `2.0`) hanya `thinkingBudget` yang dikirim; untuk Gemini 3/4 dan lainnya hanya `thinkingLevel` yang dikirim. Jika hanya salah satu yang terisi, kirim field tersebut.

## ADR-009: Scaffold Gradle AGP 8.13.2 / Gradle 8.14.8 / `minSdk = 28`
- **Konteks**: Repositori kosong saat Agen Rust mulai (Treaty B.3a).
- **Keputusan**: Membuat scaffold 6 modul dengan AGP 8.13.2, Gradle 8.14.8 (wrapper resmi dari tag `gradle/gradle@v8.14.9`), Kotlin 2.2.21, `compileSdk = 36`, `minSdk = 28`.
- **Alasan**: AGP 8.13.2 adalah rilis 8.x stabil terakhir yang sepenuhnya kompatibel dengan plugin `org.jetbrains.kotlin.android`, Hilt, KSP, dan `compileSdk = 36` (tidak memaksa migrasi AGP 9 `builtInKotlin` pada agen lain). `minSdk = 28` (Android 9) mengaktifkan `Cleaner` modern UniFFI 0.33.0 tanpa penalti mode kompatibilitas Java 8.

## ADR-010: Kalibrasi Estimator Token Lokal (`estimateTokensLocal`)
- **Konteks**: C.4.1 meminta estimator token lokal cepat yang didokumentasikan akurasinya.
- **Keputusan**: Pendekatan berbobot skrip berbasis karakter (O(n), nol alokasi):
  - Teks Latin/ASCII alfanumerik: ~1 token per 4 karakter (0.25).
  - Spasi/baris baru: ~1 token per 8 karakter (0.125), karena spasi biasanya menempel pada token kata.
  - Tanda baca/simbol kode: ~0.45 token per karakter.
  - Karakter CJK (Han/Hiragana/Katakana/Hangul): ~0.67 token per karakter (~1.5 aksara/token).
  - Non-ASCII lain (aksara Arab/Aksara lain/emoji): ~0.85–1.5 token per skalar Unicode (emoji > `U+FFFF` = 1.5).
  - Hasil dibulatkan ke atas (`ceil`), minimal 1 untuk string non-kosong dan 0 untuk string kosong.
- **Akurasi**: Pada fixture referensi (Inggris, Indonesia, kode Rust/Kotlin, CJK, emoji campuran), galat berada dalam kisaran ~±20–25% terhadap tokenizer SentencePiece/BPE Gemini, cukup untuk indikator langsung sambil menunggu `countTokens` resmi.

## ADR-011: Isolasi Branch Sesi
- **Konteks**: Lingkungan repositori mengunci sesi aktif pada satu branch (`arena/d8e9e39f-ai-studio-sikikaaaa`) dan melarang perpindahan/pembuatan branch lain, sedangkan Treaty B.4 menyarankan awalan `rust/`.
- **Keputusan**: Seluruh pekerjaan tetap dilakukan pada branch sesi aktif dan digabungkan ke `main` melalui Pull Request (`[rust] ...`).

## ADR-012: Penamaan `FfiLiveChannel::close_session` & Ketangguhan `scripts/build-rust.sh`
- **Konteks**: Saat audit dan uji CI release ditemukan tiga kendala konkret: (1) objek UniFFI 0.33.0 di Kotlin mengimplementasikan `java.lang.AutoCloseable`, sehingga metode Rust bernama `close` bentrok dengan `AutoCloseable.close()`; (2) `cargo-ndk v4.1.2` melewati penyalinan `.so` ketika fungsi `is_fresh` menganggap file tujuan di `jniLibs/` masih baru (mis. setelah `llvm-strip` in-place atau perpindahan `debug` ↔ `release`); (3) pada Android NDK 27 (`27.3.13750724`), `toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip` berupa *symlink* ke `llvm-objcopy` sehingga `find -type f` melewatkannya.
- **Keputusan**:
  1. Ganti nama metode FFI penutupan sesi WebSocket menjadi `FfiLiveChannel::close_session`, yang di-map kembali ke `suspend fun close()` pada adapter Kotlin `LiveChannel` di `NativeBridge.kt` (tanpa mengubah kontrak B.5).
  2. Simpan stamp SHA-256 (`profile|unstripped_sha|uniffi_toml_sha|output_sha`) di `rustbridge/build/generated/source/uniffi/.build-stamp` (di luar `jniLibs/`). Jika stamp, `.so` tujuan, dan binding Kotlin masih cocok, `scripts/build-rust.sh` melewati penyalinan, `uniffi-bindgen`, dan `llvm-strip` secara instan; jika berbeda (termasuk saat perpindahan `debug` ↔ `release` atau pasca-`gradlew clean`), salin ulang dari `target/aarch64-linux-android/<profile>/libaistudio_core.so`, regenerasi binding, dan strip bila `release`. Task `:rustbridge:buildRust` juga mendeklarasikan `inputs`/`outputs` Gradle dan menerima `-PrustBuildType` selain `-PrustProfile`.
  3. Cari `llvm-strip` dengan `\( -type f -o -type l \)` disertai fallback `command -v llvm-strip`.

## ADR-013: Pemisahan `responseId` vs `interactionId` & Aturan R8 Full Mode
- **Konteks**: Audit lintas-agen terhadap `ChatRepositoryImpl` (PR `#2` Platform) menunjukkan bahwa `useInteractionsApi = session.interactionId != null` dan `previousInteractionId = session.interactionId` aktif otomatis begitu `interactionId` terisi. Selain itu `:app` mengaktifkan `isMinifyEnabled = true` dengan R8 full mode (AGP 8.13.2).
- **Keputusan**:
  1. `wire::parse_generate_response` hanya membaca `interactionId` eksplisit (tidak lagi memetakan `responseId` milik `:generateContent` ke `GenerateResult.interactionId`, karena `responseId` bukan `previous_interaction_id` yang valid untuk `/v1beta/interactions`).
  2. `interactions::stream_generate` memakai `BTreeMap` untuk `pending_calls` agar urutan flush panggilan fungsi saat EOF deterministik.
  3. `rustbridge/consumer-rules.pro` menambahkan `-keepattributes RuntimeVisibleAnnotations,InnerClasses,EnclosingMethod,Signature`, keep untuk `Structure$ByValue`/`ByReference`, dan `-dontwarn` untuk `java.lang.foreign.**` / `java.nio.file.**` agar JNA 5.19.1 + UniFFI 0.33.0 aman di R8 full mode.

## ADR-014: Pengerasan Integrasi Pasca-Merge `:platform` & Audit PR `#1` (`[ui]`)
- **Konteks**: Audit menyeluruh terhadap seluruh 20 pemanggil `CoreGateway` di `app/` dan `platform/` pasca-merge PR `#2`/`#13`, serta pemanggil UI di PR `#1`, mengungkap sejumlah celah integrasi nyata di `rust-core/` dan `rustbridge/`.
- **Keputusan**:
  1. **Markdown streaming (`markdown.rs`)**: `advance_scanner` kini mengumpulkan kandidat `split` sepanjang satu pemindaian, mengosongkannya bila definisi tautan referensi (`[ref]: ...`) muncul belakangan dalam `append` yang sama (meski `committed_text` masih kosong), dan hanya memanggil `parse_markdown` sekali (dari kandidat terakhir ke belakang) setelah loop selesai, sehingga pemanggilan `append(dokumenPenuh)` tetap `O(N)` alih-alih `O(N²)`.
  2. **Google Drive sync (`drive/mod.rs`)**: `driveList` menyaring `mimeType = 'application/vnd.google-makersuite.prompt' or mimeType = 'application/json'` agar subfolder dan lampiran (PDF/gambar/Docs) di folder `Google AI Studio` tidak memicu HTTP `403 fileNotDownloadable` atau galat parse di `LibraryRepositoryImpl.sync()`. `write_prompt` pada `PATCH` menghilangkan field `mimeType` agar file prompt asli tetap mempertahankan `application/vnd.google-makersuite.prompt`. `read_prompt` melakukan *best-effort* `GET ?fields=name` (dan memangkas akhiran `.json` secara aman UTF-8) bila JSON prompt tidak memuat `title`.
  3. **Gemini TTS (`gemini/media.rs`)**: PCM mentah 16-bit signed *little-endian* (`audio/l16` / `audio/pcm`, membaca parameter `rate` default `24000` dan `channels` default `1`) dibungkus header RIFF/WAVE 44-byte dan dikirim sebagai `audio/wav` agar `MediaRepositoryImpl` dan ExoPlayer dapat menyimpan/memutarnya langsung; `audio/wav` dan format terwadahi lain diteruskan utuh. Seluruh cabang `generate_media` juga dibungkus `tokio::select!` pada `CancelToken`, dan `is_same_origin_host` turut memeriksa port.
  4. **Gemini Live (`gemini/live.rs` & `RustCoreGateway.kt`)**: `LiveSessionHandle` memakai `CancelToken` + `try_send(Close)` agar `close()` tidak pernah deadlock saat channel keluar penuh (64 frame) atau sedang *backoff* rekoneksi; galat `ws.send` dan kode `1001` memicu rekoneksi; `dial_and_setup` meneruskan kode/alasan `CloseFrame` yang disanitasi; `inlineData` hanya didekode bila `mimeType` kosong atau diawali `audio/`. Di `RustCoreGateway`, `LiveEvent` yang tiba sebelum kolektor pertama berlangganan ditahan di `ArrayDeque` (maks. 256, `DROP_OLDEST`) lalu dikuras lewat `onSubscription`, dan `LiveChannel.close()` berjalan dalam `withContext(NonCancellable)` agar penutupan tetap selesai meski `scope` pemanggil sudah dibatalkan.
  5. **SSE, Interactions & FFI (`gemini/{mod,wire,interactions}.rs`, `ffi.rs`, `RustCoreFactory.kt`)**: `open_sse_stream_with_retry` dan loop `resp.chunk()` memakai timeout (`request_timeout` dan `2 * request_timeout`); pembatalan dicek di dalam loop event SSE serta saat *resume* `GET` Interactions; `promptFeedback.blockReason` dipetakan ke `Finished`; `build_interaction_tools` membongkar `{"functionDeclarations":[...]}`; `master_key` di `ffi::encrypt`/`decrypt` di-`zeroize()` segera setelah dipakai; konstruksi `FfiCoreBridge()` dibungkus `mapErrors`.

## ADR-015: Kompatibilitas Gradle Configuration-Cache di `:rustbridge:buildRust` (PR `#23` / Issue `#22`)
- **Konteks**: Saat Platform mengaktifkan `org.gradle.configuration-cache=true`, `rustbridge/build.gradle.kts` mendeklarasikan `val skipRustBuild` di level teratas skrip Kotlin DSL. Di Gradle Kotlin DSL, properti *top-level* menjadi field pada kelas skrip `Build_gradle` (`Project`), sehingga penangkapannya di dalam `onlyIf { !skipRustBuild }` ikut menangkap `this` (`Project`) dan membatalkan serialisasi configuration-cache.
- **Keputusan**: Pindahkan deklarasi `val skip = providers.gradleProperty("skipRustBuild").isPresent` ke dalam blok `tasks.registering { ... }` agar `onlyIf { !skip }` hanya menangkap primitif lokal `Boolean`. (Setelah PR `#23` mendarat, Platform menyalakan kembali `org.gradle.configuration-cache=true` di PR `#24`.)

## ADR-016: Pengerasan Keamanan Redirect, Pembatalan Tugas, Codec Lossless & Audit CI
- **Konteks**: Audit mendalam baris-demi-baris pasca-PR `#24`/`#25` terhadap seluruh modul `rust-core/`, `rustbridge/`, dan `rust-core.yml` menemukan celah halus terkait pengalihan HTTP lintas-origin, pembatalan coroutine Kotlin, memori sensitif, kesesuaian WHATWG SSE, *lossless* JSON AI Studio, dan cakupan CI.
- **Keputusan**:
  1. **Kebijakan redirect lintas-origin (`runtime.rs`, `gemini/media.rs`, `drive/mod.rs`)**: `reqwest 0.13.5` `remove_sensitive_headers` hanya menghapus `Authorization`/`Cookie`/`Proxy-Authorization`/`WWW-Authenticate`, **bukan** header kustom `x-goog-api-key`. `build_http_client` kini menggunakan `redirect::Policy::custom` yang mengikuti maksimal 10 redirect *same-origin* dan menghentikan (`attempt.stop()`) redirect lintas-origin. `download_video_safely` (maks. 5 hop) dan `DriveClient::read_prompt` (maks. 3 hop) mengikuti `Location` secara eksplisit serta hanya melampirkan `x-goog-api-key` / `Authorization: Bearer` ketika host, port, dan skema cocok persis (*same-origin*).
  2. **Pembatalan & kebersihan memori (`runtime.rs`, `ffi.rs`, `gemini/live.rs`, `NativeBridge.kt`)**: `run_on_runtime` membungkus `JoinHandle` dengan guard `AbortOnDrop` agar pembatalan `suspend fun` dari Kotlin langsung membatalkan tugas Tokio (mencegah polling `interactions` atau handshake `liveConnect` yatim-piatu). `runtime::handle()` menyinkronkan inisialisasi dingin dengan `Mutex`. `ffi::encrypt` turut memanggil `plain.zeroize()`; `FfiLiveChannel::close_session` memanggil `inner.close().await` langsung tanpa spawn. `LiveSessionHandle` mengimplementasikan `Drop` (langsung membatalkan `CancelToken`), menyimpan `api_key` dalam `Zeroizing<String>`, membatasi penutupan graceful WebSocket dengan timeout 2 detik, membungkus `ws.send(setup)` dalam `connect_timeout`, menghentikan loop rekoneksi saat galat tidak *retryable*, memetakan `1007` ke `BadRequest`, menyaring `CloseFrame.reason` di loop sesi, dan menghindari alokasi saat mengecek `audio/`. `UniffiNativeBridge` membebaskan `FfiTaskHandle` via `close()` sekali saja dengan `AtomicBoolean`.
  3. **Codec AI Studio *lossless* + `proptest!` (`drive/codec.rs`)**: Kunci tak dikenal di dalam `thinkingConfig` (serta nilai non-objek non-null), `model` root saat `runSettings.model` juga ada, field legacy non-array (`contents`/`prompts`/`messages`/`chunks`), part non-teks di `systemInstruction.parts` (`_extraParts`), dan varian `parts` tak dikenal di `chunk` seperti `executableCode`/`codeExecutionResult` (`_unknownParts`) kini dipertahankan penuh tanpa pembungkusan ganda `runSettings` non-objek (`_raw`). Ditambahkan `proptest!` yang memverifikasi idempotensi `parse -> serialize -> parse` dan pelestarian field tak dikenal (C.4.2).
  4. **SSE, Error, Files, Interactions, Wire & Markdown**: `SseParser` memperbarui `last_event_id` saat baris `id:` diterima termasuk frame tanpa `data:` (WHATWG EventSource §9.2.6). `error.rs` mendukung `Retry-After` format HTTP-date RFC 9110 (`IMF-fixdate`, tanpa dependensi tambahan), membongkar wrapper array JSON `[{"error":...}]`, dan menyensor `access_token=` serta `Bearer ...`. `files.rs` membungkus seluruh `upload_file` dengan `tokio::select!` pada `CancelToken`, menolak path non-file reguler, menyesuaikan ukuran buffer baca ke `min(chunk_size, max(total_bytes, 1))`, memakai `bytes::Bytes` untuk clone `O(1)` saat retry, serta memulihkan metadata final dari `query` bila `x-goog-upload-status: final`. `wire::require_model_id`/`require_model_path` menolak ID model kosong atau mengandung karakter injeksi path (`/`, `?`, `#`, `..`). `interactions.rs` memvalidasi `temperature`/`top_p` berhingga, menangani event SSE `error`/`interaction.failed` serta `status_update: cancelled`, melacak `event_id` JSON untuk resume, dan memeriksa fallback `outputs` untuk sitasi. `markdown.rs` menangani definisi referensi tautan multi-baris dan blok kode berpagar dengan indentasi 4 spasi di dalam lanjutan daftar. `media.rs` hanya mendekode 16 karakter base64 pertama saat mendeteksi MIME gambar, dan turut membungkus PCM mentah pada `generate_music`.
  5. **Hardening `Cargo.toml` & `rust-core.yml`**: Menghapus entri `tokio` duplikat di `[dev-dependencies]`; menambahkan `clippy --features bindgen-cli --bin uniffi-bindgen`, audit `cargo tree --target aarch64-linux-android` untuk dependensi TLS terlarang, serta `cargo audit` (RustSec) di job `rust-checks` (tetap hanya memakai `Swatinem/rust-cache@v2`).




