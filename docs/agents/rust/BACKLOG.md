> **Koreksi audit terkini:** tanda centang T-06/T-07/T-18/T-19 di bawah mencatat pekerjaan historis, bukan bukti bahwa codec benar-benar lossless, Markdown worst-case non-kuadratik, audit baseline kini bersih, atau evaluasi final selesai. Lihat `EVALUASI_MASTER_PROMPT_TERKINI.md`. PR #317, #320, #326, #330, #334, #336, #338, #341, #348, #351, #357, #358, #359, #362, #369 dan #374 menutup sebagian kehilangan data codec; audit lanjutan thinking, system instruction dan chunks/parts masih terbuka.

# Backlog — Agen Rust

## Tindak lanjut audit terkini (terbuka)

- [ ] Uji alur codec ↔ Room/Platform ↔ Drive nyata dan varian metadata terindeks yang lebih luas; #511 sudah menguji impor/append/ekspor Room + codec native pada emulator tanpa Drive; #482/#485/#496 hanya menangani fallback text-only/ thought-only/teks kosong tertentu, belum mengatasi part beragam, pergeseran dengan edit atau identitas chunk stabil. Lihat `AUDIT_DRIVE_C4_2.md`.
- [ ] Susun laporan akhir berdasarkan baseline final dan buktikan seluruh subbutir, termasuk penyimpangan proses B.6 pada #41/#295 yang dicatat di `AUDIT_KONTRAK_B5_B6.md`.
- [x] Petakan bukti C.5, C.7–C.9 dan sebagian Treaty B.1–B.6/B.8 tanpa mengklaim audit final (#479/#493–#495).
- [x] Uji payload fake mapper LiveConfig/LiveEvent/UploadEvent/MediaEvent (#502); ini bukan verifikasi native di perangkat.

- [ ] Audit setiap subbutir master prompt dengan bukti primer dan dua putaran audit bersih setelah perbaikan.
- [ ] Selaraskan persyaratan C.4.4 tentang kunci Keystore yang disuplai ke Rust dengan `SecureStore` produksi yang memakai kunci Keystore langsung dan tidak memanggil `CoreGateway.encrypt/decrypt`; jangan mengekspor kunci non-exportable. Lihat `AUDIT_VAULT_BRIDGE_C4_4_C4_5.md`.
- [ ] Tentukan nasib implementasi JVM yang dipertahankan setelah #435 tetapi tidak dipakai factory produksi: kode tidak aktif bertentangan dengan B.8.7, sedangkan menghapusnya tanpa mempertimbangkan tujuan build tanpa toolchain akan membuang pekerjaan pemilik. Jangan mengklaim fallback JVM aktif.
- [ ] Tuntaskan verifikasi CI main setelah #439 dan catat pembatalan/rerun; APK PR bukan pengganti hasil main.
- [x] Hindari pemindaian ulang newline pada baris panjang, dengan tes potongan UTF-8 dan referensi retroaktif (#247).
- [x] Hindari parse ulang paragraf awal sederhana: ASCII (#257), Unicode (#266), dan tanda baca yang dibatasi (#269), dengan tes property tiap prefix dan fallback.
- [x] Hindari parse ulang fence awal sederhana tanpa info string untuk subset body terbatas (#279), dengan uji setiap prefix dan fallback.
- [ ] Tangani biaya parse ulang pending panjang untuk markup/karakter di luar jalur sederhana serta biaya penyalinan snapshot; ukur keduanya terpisah dan kaji API delta kompatibel lewat B.6 bila diperlukan.
- [x] Uji pembatalan kolektor, callback terlambat dan teks yang sudah dikonsumsi dengan fake native bridge (#248); pulihkan suffix yang konsisten dari error native yang sampai ke Platform (#286).
- [ ] Putuskan perbedaan literal pembatalan Flow/`CoreError.Cancelled(partialText)` tanpa melanggar structured concurrency; tes fake tidak membuktikan penyelamatan teks yang belum dikonsumsi.
- [x] Nonaktifkan replay otomatis POST Interactions/media (#235) dan `generateContent`/pembukaan stream (#240), dengan tes mock.
- [x] Hapus URL dari galat transport reqwest untuk mencegah kebocoran query sesi pada pesan (#251).
- [x] Redaksi URL HTTP(S) utuh di pesan error server termasuk path/query (#270).
- [ ] Audit URL sesi unggah lintas origin dan rahasia pada body error di luar URL/pola dikenal; aturan same-origin yang tidak terverifikasi tidak digabung. _(Perluasan redaksi pola tambahan telah masuk `5c104ed` dan diuji CI Rust pada `bb1dfc7`; redaksi pola bukan jaminan menyeluruh.)_
- [x] Hindari retry otomatis start sesi upload resumable (#260); jangan replay bila query offset ambigu dan dukung pembatalan query (#275).
- [x] Validasi offset respons dan status query, tolak offset melebihi chunk atau finalisasi dengan offset eksplisit yang tidak sesuai (#305); respons final tanpa header offset masih diterima berdasarkan status final.
- [x] Hindari cursor resume dari ID SSE pada frame belum lengkap dan uji pemulihan Interactions (#291).
- [x] Jaga urutan frame ID SSE/JSON dan reset SSE ID kosong (#299); nonaktifkan resume dari cursor lama setelah event tanpa ID untuk menghindari replay (#314).
- [ ] Audit seluruh perilaku resume/retry endpoint lain dan batas `last_resumed_event_id`; verifikasi layanan nyata tetap belum dilakukan. _(Perubahan `can_resume` masuk `5c104ed` dan diuji CI Rust pada `bb1dfc7`; inventaris retry create/generate/media tidak membuktikan seluruh endpoint.)_
- [x] Catat hasil CI release main dan ukuran/ABI `.so` pada baseline kode Rust `6c7dc24`, termasuk kegagalan awal dan rerun (lihat `SIZE.md`).
- [ ] Periksa ulang CI/ukuran pada baseline final, ukuran ZIP/AAR/APK terkini dan semua butir C.5; pembuktian pada `6c7dc24` belum mencakup perangkat nyata.
- [ ] Verifikasi Live nyata dan perangkat di Issue #176 bila tersedia; jangan menutup berdasarkan mock.

## Riwayat (bukan bukti DoD terkini)

- [x] **T-01**: Simpan `MASTER_PROMPT_1_AGEN_RUST.md` di workspace & GitHub (`docs/agents/rust/`).
- [x] **T-02**: Periksa `origin/main` dan bangun scaffold 6 modul Gradle + `:contract` v1 + stub minimal (Treaty B.3a).
- [x] **T-03**: Riset wajib API Gemini & Drive per Desember 2026 + verifikasi versi crate/Android (`RESEARCH.md`, `DECISIONS.md`).
- [x] **T-04**: Kerangka workspace Cargo `rust-core/` (`Cargo.toml`, `aistudio_core/Cargo.toml`, `uniffi.toml`, `error.rs`, `types.rs`, `runtime.rs`, `tokens.rs`, `crypto.rs`).
- [x] **T-05**: Parser SSE tahan banting berbasis byte (`sse.rs`) + uji potong eksaustif setiap batas byte (UTF-8 & emoji 4-byte).
- [x] **T-06**: Codec JSON AI Studio defensif & lossless (`drive/codec.rs`) + klien Drive REST v3 (`drive/mod.rs`) + uji round-trip.
- [x] **T-07**: Lexer Markdown inkremental (`markdown.rs`, `pulldown-cmark`) + uji kesetaraan properti (`proptest`) & uji kompleksitas non-kuadratik.
- [x] **T-08**: Klien Gemini (`gemini/wire.rs`, `gemini/mod.rs`): `generate`, `stream_generate`, `count_tokens`, `list_models`, retry eksponensial + jitter, pembatalan kooperatif dengan `partialText`, pemetaan error HTTP & `Retry-After`.
- [x] **T-09**: Interactions API (`gemini/interactions.rs`): stateful `previous_interaction_id`, `steps` schema, streaming SSE (termasuk resume `last_event_id`), polling tugas latar `background`.
- [x] **T-10**: Files API (`gemini/files.rs`): resumable upload streaming dari disk, resume query offset, progres, polling `PROCESSING -> ACTIVE`.
- [x] **T-11**: Media API (`gemini/media.rs`): Imagen + Gemini native image, Veo LRO + poll + unduh aman, TTS single/multi-speaker, Lyria 4/3.5/3 (dan legacy Lyria 2; penolakan `lyria-realtime-exp`), serta diagnostik pemblokiran `promptFeedback.blockReason` / `finishReason` / `error`.
- [x] **T-12**: Live API (`gemini/live.rs`): `BidiGenerateContent` via `tokio-tungstenite` + `rustls`, backpressure kanal berbatas, PCM 16k/24k, JPEG, transkrip, interupsi, `turnComplete`, `sessionResumption` + `goAway` reconnect, ping keep-alive, close 1000, kompatibilitas flag Gemini 2.5 vs 3/4 Live.
- [x] **T-13**: Jembatan UniFFI (`ffi.rs`, `bin/uniffi_bindgen.rs`) mengekspos seluruh `CoreGateway`.
- [x] **T-14**: Skrip `scripts/build-rust.sh <debug|release>` + modul Gradle `:rustbridge` (`RustCoreFactory`, `RustCoreGateway`, `NativeBridge`, `Mappers`, `consumer-rules.pro`, task `buildRust` → `preBuild`) + unit test JVM dengan fake binding.
- [x] **T-15**: Workflow CI `.github/workflows/rust-core.yml` sesuai Treaty B.7 & C.6 + validasi YAML.
- [x] **T-16**: Dorong ke GitHub, buka PR (`#5`–`#186`, termasuk `#151` Amandemen `0002`, `#153` `supportsLive` + YAML/live CI, `#156` `rust-core/Cargo.lock` + `--locked`, `#163` ADR-035, `#170` ADR-036, `#184` Amandemen `0003`, dan `#186` ADR-037), verifikasi seluruh check CI hijau (`yaml.safe_load`, `fmt`, `clippy --locked`, `test --locked`, `bash -n`/paritas versi/SHA-pin guard, bebas OpenSSL host + Android `--locked`, *gate* wajib `encoding_rs` + bukti `aes-gcm [zeroize]` + diagnostik `basic-toml`, `cargo audit` pada `Cargo.lock` ter-commit, step live `GEMINI_API_KEY` opsional khusus `push` `main`, `gitleaks`, `Ownership Guard`, build `.so` + `STRICT_CARGO_NDK=1` + `--locked` + uji idempotensi, `:rustbridge` compile + unit test, AAR release ABI/`proguard.txt`, dan `Android Build`).
- [x] **T-17**: Merge PR ke `main` (terbaru ter-merge: PR `#186` → `4b681b2`, didahului `#184` → `3693ce1`, `#170` → `98ba9ac`), pantau run CI `push` ke `main` (`Rust Core CI` `#50365356860` & `Android Build` `#50365356881` pada `4b681b2` lulus **4/4 `SUCCESS`**), catat ukuran `.so` (**4.192.832 byte** / ~4,00 MiB; **2.044.941 byte** ZIP; AAR **2.526.835 byte**; APK **5.900.508 byte**) di `SIZE.md`.
- [x] **T-18**: Audit diri bertahap (Putaran 1–45 + audit penuh siklus-19 ADR-035 & audit *adversarial* siklus-20 ADR-036, Treaty B.8.4) beserta audit penuh klausul-demi-klausul vs `MASTER_PROMPT_1_AGEN_RUST.md` (`AUDIT_MASTER_PROMPT_KODE.md`), plus audit integrasi lintas-agen → PR `#8`–`#170`; Issue `#11`, `#22`, `#42`, `#135` tutup; Issue `#17` selesai kode lintas modul (`#151`/`#153`/`#154`/`#162`, sengaja dibuka menunggu verifikasi perangkat/live); PR `#1` tutup; total 14 cache RUST usang dibersihkan (8 cache ~3,41 GiB + 6 cache `3.840.786.403 byte` / ~3,58 GiB); `BLOCKERS.md` & ADR-032–036 diperbarui.
- [x] **T-19**: Tulis `FINAL_REPORT.md` lengkap berbasis bukti, pastikan CI `main` hijau, kirim ringkasan akhir.
