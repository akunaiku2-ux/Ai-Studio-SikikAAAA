# Penelusuran C.4.1 — Gemini client

Baseline implementasi `d9dbb4e` (#453); ini inventaris per subbutir, bukan
pernyataan bahwa seluruh kombinasi diuji atau audit bersih. Pengujian yang
dikutip adalah mock kecuali dinyatakan lain. Hasil PR #453: Rust
[#51769223530](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51769223530)
dan APK [#51769223585](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51769223585)
lulus; emulator smoke dilewati. CI main untuk commit itu perlu dipantau.

| Subbutir | Bukti yang ditemukan | Batas / pekerjaan tersisa |
|---|---|---|
| Klien bersama, rustls, API key | `runtime.rs` `build_http_client`/`build_tls_config`, `gemini/mod.rs` `require_api_key`; workflow Rust memeriksa pohon TLS. | Tidak membuktikan seluruh alur log, penyimpanan atau lingkungan runtime bebas rahasia. |
| Generate/stream | `gemini/mod.rs`, `gemini/wire.rs`, tes non-replay dan `stream_generate_distinguishes_clean_eof_and_truncated_frame`. | Layanan nyata dan seluruh bentuk respons belum dibuktikan; retry POST dinonaktifkan agar operasi tidak terduplikasi. |
| Interactions stateful/background | `gemini/interactions.rs`, `interactions_stateful_background_polling`, tes resume/cursor dan status terminal. | Validitas semantik resume pada layanan nyata dan seluruh kondisi jaringan belum diverifikasi. |
| Count/list dan klasifikasi | `count_tokens_and_paginated_list_models`, tes klasifikasi di `gemini/wire.rs`. #453 menolak token berulang dan hasil masih berpaginasi setelah 50 halaman alih-alih mengembalikan daftar parsial sebagai sukses. | Batas 50 adalah trade-off: katalog sah di atas batas akan gagal, bukan dipotong diam-diam. Heuristik model dan layanan nyata tetap belum diverifikasi menyeluruh. |
| SSE UTF-8/CRLF/comment/multiline/ukuran | `sse.rs` `exhaustive_byte_splits_for_multibyte_utf8_and_emoji`, `parses_crlf_lf_cr_comments_bom_and_multiline_data`, `handles_unbounded_large_event`; tes Interactions frame/cursor. | Setiap satu titik potong dan beberapa pola tambahan diuji, bukan semua kombinasi pembagian; memori fisik tetap terbatas. |
| Pembatalan dan partial text | Tes Rust `stream_generate_preserves_partial_text_on_cancellation`, `interactions_stream_cancelled_error_preserves_partial_text`; fake bridge `RustCoreGatewayTest` untuk pembatalan kolektor. | **Belum sesuai literal sepenuhnya**: pembatalan kolektor meneruskan `CancellationException`; teks yang belum disampaikan tidak dijamin tersedia sebagai `CoreError.Cancelled(partialText)`. |
| HTTP/error/retry | `error.rs` dan `runtime.rs`; tes status/Retry-After dan retry. #235/#240 meniadakan replay POST generasi; #260 untuk mulai upload. | Audit seluruh endpoint dan redaksi semua bentuk rahasia belum selesai; non-replay mengurangi pemulihan otomatis. |
| Files resumable/progres/poll | `gemini/files.rs` `resumable_chunked_upload_and_poll_active`, kasus query offset ambigu, regresi dan pembatalan. | Offset final tanpa header diterima berdasarkan status final; kepercayaan URL lintas origin dan interoperabilitas layanan nyata belum terbukti. |
| Imagen/Gemini Image, Veo, TTS, Lyria | `gemini/media.rs` `image_tts_and_lyria_generation`, `veo_long_running_poll_and_download`; #439 menguji redirect dan validasi URL. | Ketersediaan model, parameter dan layanan nyata tidak dibuktikan mock; URL HTTPS lintas origin tetap diizinkan dan bukan allowlist tepercaya. |
| Live setup/input/output/interupsi/turnComplete | `gemini/live.rs` `live_session_handshake_io_and_go_away_reconnect`, tes sinyal manual FIFO dan smoke harness mock. | Smoke layanan nyata opsional belum dibuktikan; audio, mikrofon, interupsi, TalkBack dan perangkat ARM64 tetap terbuka di #176. |
| Live close/keepalive/reconnect/backpressure | `live.rs` kanal terbatas, tes close penuh, reconnect, resume dan handle; amendemen treaty 0003. | Tidak semua kegagalan pengiriman direplay; koneksi dan siklus hidup pada jaringan/perangkat nyata belum terbukti. |
| Estimator token | `tokens.rs` `heuristic_matches_reference_ranges`; `gemini/mod.rs` `live_count_tokens_calibration_optional`. | Rentang fixture bersifat heuristik, bukan kalibrasi `countTokens` aktual bila tes opsional dilewati. |

Evaluasi lengkap juga harus menyelaraskan setiap field kontrak B.5, seluruh
kasus C.5, bukti rilis terbaru, dan dua audit bersih. Lihat
`EVALUASI_MASTER_PROMPT_TERKINI.md`, `AUDIT_RISET_C3.md` dan `BACKLOG.md`.
