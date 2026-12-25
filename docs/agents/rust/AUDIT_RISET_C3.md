# Penelusuran C.3 — riset dan batas bukti

Baseline kode Rust `8c71390`, yang mengembalikan bridge produksi UniFFI di
#435. Ini penelusuran tambahan, **bukan** audit penuh tiap kalimat, verifikasi
semua sumber atau satu dari dua audit bersih. `RESEARCH.md` berisi klaim riset
historis; daftar ini tidak menganggap setiap klaim model atau tanggal tetap
mutakhir. Tes adalah mock kecuali disebut lain.

| Butir C.3 | Bukti yang ditemukan | Yang belum terbukti |
|---|---|---|
| 1: generate/stream/count/list | `RESEARCH.md` 1.1, `gemini/mod.rs`; tes `count_tokens_and_paginated_list_models`, parser `sse.rs`. | Kesesuaian seluruh field, model dan layanan aktual belum diaudit ulang. |
| 1: Interactions stateful/background | `RESEARCH.md` 1.2, `gemini/interactions.rs`, tes `interactions_stateful_background_polling` dan rangkaian tes resume. | Resume ketika kejadian jaringan berbeda serta kompatibilitas layanan aktual tidak dibuktikan oleh mock. |
| 1: upload | `RESEARCH.md` 1.5, `gemini/files.rs`, tes `resumable_chunked_upload_and_poll_active` dan kasus offset/error. | Kepercayaan URL lintas origin, kesesuaian semua perilaku layanan dan akun nyata belum dibuktikan. |
| 1: Imagen/Gemini Image, Veo, TTS, Lyria | `RESEARCH.md` 1.6, `gemini/media.rs`, tes `image_tts_and_lyria_generation` dan `veo_long_running_poll_and_download`. #439 membatasi URL unduhan dan redirect. | Ketersediaan model, seluruh kombinasi parameter, perilaku layanan dan CDN aktual belum diverifikasi. |
| 1: Live schema/audio/voices/affective/proactive/transkripsi | `RESEARCH.md` 1.7 dan daftar suara tambahan, `gemini/live.rs` `build_setup_message`, tes `live_session_handshake_io_and_go_away_reconnect`, `setup_includes_affective_and_proactive_only_for_gemini_2_5` dan tes manual. | Daftar suara/model dan fitur berubah seiring waktu; mikrofon, audio, interupsi dan reconnect pada layanan/perangkat nyata belum dibuktikan. Issue #176 tetap terbuka. |
| 2: thinking dan signature | `RESEARCH.md` 1.3, `gemini/wire.rs` tes `never_emits_both_thinking_level_and_budget` dan `builds_all_tools_and_preserves_thought_signature`; codec Drive juga menguji signature. | Tes representatif bukan bukti setiap kombinasi model, giliran dan skema server. |
| 3: tools/schema/media/safety/citations | `RESEARCH.md` 1.4, `gemini/wire.rs` `build_tools`, `build_generation_config`, ekstraksi grounding dan tes `builds_all_tools_and_preserves_thought_signature`. | Perlu audit bukti terpisah per tool/metadata dan interop; nama tes itu sendiri tidak membuktikan setiap kombinasi. |
| 4: Drive operasi/scope/skema | `RESEARCH.md` 2, `drive/mod.rs` tes `drive_crud_and_pagination`; `drive/codec.rs` tes `round_trip_preserves_unknown_fields_at_every_level` dan fixture sintetis lainnya. | Skema tak diketahui, rekonsiliasi metadata menurut indeks, migrasi data lama, serta scope dan interoperabilitas Drive sebenarnya belum terbukti menyeluruh. |
| 5: versi crate | `RESEARCH.md` 3 dan `rust-core/Cargo.lock`; Rust CI main [#51762580555](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51762580555) lulus pada `8c71390`. | Build terkunci membuktikan kompatibilitas konfigurasi itu, bukan bahwa setiap versi adalah versi stabil terbaru pada saat audit; versi tabel historis perlu diperiksa ulang satu per satu. |
| 6: REA / sumber resmi | Kebijakan sumber dan tautan historis ada di `RESEARCH.md`; tidak ada hasil inspeksi REA baru yang digunakan pada penelusuran ini. | Belum diaudit ulang seluruh riwayat pemakaian alat atau keaslian setiap sumber historis. |

Pemeriksaan GitHub saat ini menunjukkan Rust main `8c71390` lulus; Android
untuk commit itu dibatalkan (termasuk setelah rerun karena perubahan main
berikutnya). Jangan menganggap pembatalan sebagai sukses ataupun kegagalan tes.
