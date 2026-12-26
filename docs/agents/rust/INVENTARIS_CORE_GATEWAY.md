# Inventaris CoreGateway — penelusuran statis terbatas

Baseline kode `0ebb052ca03edf96c7c8eb37f94ff421a30817d5` (PR #305). Tiga berkas sumber kontrak/adapter/FFI di bawah tidak berubah antara baseline itu dan `386fa4c` pada saat audit. Lampiran master prompt B.5 adalah kontrak awal; kontrak repo memuat amendemen tambahan yang tidak seluruhnya menyangkut `CoreGateway`.

Ini adalah **inventaris keberadaan jalur**, bukan bukti bahwa semua field, kasus error, kinerja, layanan eksternal atau perilaku perangkat memenuhi prompt. Nama dan tanda tangan diperiksa pada [`Contract.kt`](../../../contract/src/main/kotlin/app/aistudio/mobile/contract/Contract.kt#L164), override pada [`RustCoreGateway.kt`](../../../rustbridge/src/main/kotlin/app/aistudio/mobile/rustbridge/RustCoreGateway.kt#L43), ekspor [`FfiCoreBridge`](../../../rust-core/aistudio_core/src/ffi.rs#L154), implementasi dan tes pada path di tabel. Pencarian nama menemukan **20/20 override**; ini sendiri tidak memverifikasi semantik.

| Kontrak | Ekspor FFI | Tujuan Rust / bukti perilaku terbatas |
|---|---|---|
| `streamGenerate` | `start_stream_generate` | `gemini/mod.rs` `stream_generate`; `stream_generate_preserves_partial_text_on_cancellation`; tes bridge `streamGenerateMapsEventsAndCancelsNativeTaskOnFlowCancel` dan `collectorCancellationKeepsConsumedTextAndCancelsNativeTask`. Pembatalan kolektor tidak mengembalikan `CoreError.Cancelled` secara literal. |
| `generate` | `generate` | `gemini/mod.rs` `generate`; `generate_returns_result_with_citations`; bridge `mapsGenerateCountModelsDrivePromptCryptoAndMarkdown`. |
| `countTokens` | `count_tokens` | `gemini/mod.rs` `count_tokens`; `count_tokens_and_paginated_list_models`; bridge pemetaan di atas. Kalibrasi API nyata opsional dilewati. |
| `estimateTokensLocal` | `estimate_tokens_local` | `tokens.rs` `estimate_tokens_local`, `empty_and_whitespace`, `heuristic_matches_reference_ranges`; rentang estimasi bukan bukti akurasi universal. |
| `listModels` | `list_models` | `gemini/mod.rs` `list_models`, `wire.rs` klasifikasi; `count_tokens_and_paginated_list_models`, `mapsModelInfoCapabilities`. |
| `uploadFile` | `start_upload_file` | `gemini/files.rs` `upload_file`, `resumable_chunked_upload_and_poll_active`, `upload_rejects_inconsistent_server_offsets_without_success`; bridge `uploadAndMediaCancelNativeTaskAndPropagateErrors`; server mock, origin upload nyata belum diverifikasi. |
| `liveConnect` | `live_connect` | `gemini/live.rs`; tes bridge `liveChannelForwardsEventsAndCommands`, `forwardsManualActivityDetectionAndSignals`; tes native WS mock dan smoke opsional. Perangkat/audio/layanan nyata belum diverifikasi. |
| `generateMedia` | `start_generate_media` | `gemini/media.rs` `generate_media`, tes `image_tts_and_lyria_generation` dan `veo_long_running_poll_and_download`; callback/cancel diuji fake bridge, bukan layanan media nyata. |
| `driveFindStudioFolder` | `drive_find_studio_folder` | `drive/mod.rs` `find_studio_folder`, tes `drive_crud_and_pagination`. |
| `driveList` | `drive_list` | `drive/mod.rs` `list`, tes `drive_crud_and_pagination` dan `drive_filters_prompt_mimes_preserves_patch_mime_and_fills_title`. |
| `driveReadPrompt` | `drive_read_prompt` | `drive/mod.rs` `read_prompt`, `drive_crud_and_pagination`; juga pengujian redirect lintas origin di modul yang sama. |
| `driveWritePrompt` | `drive_write_prompt` | `drive/mod.rs` `write_prompt`, `drive_crud_and_pagination`, `drive_write_prompt_retries_patch_only_not_post_create`. |
| `driveRename` | `drive_rename` | `drive/mod.rs` `rename`, `drive_crud_and_pagination`. |
| `driveDelete` | `drive_delete` | `drive/mod.rs` `delete`, `drive_crud_and_pagination`. |
| `parsePromptJson` | `parse_prompt_json` | `drive/codec.rs` `parse_prompt_json`, `parses_legacy_and_minimal_variants` dan tes round-trip. |
| `serializePromptJson` | `serialize_prompt_json` | `drive/codec.rs` `serialize_prompt_json`, `round_trip_preserves_unknown_fields_at_every_level` dan proptest stabilitas. Tidak membuktikan semua skema masa depan. |
| `newMarkdownStream` | `new_markdown_stream`, `FfiMarkdownStream.append/finish` | `markdown.rs`, `incremental_matches_single_pass_across_random_splits`, tes prefix dan fallback; snapshot penuh dan sebagian input masih memiliki biaya worst-case kuadratik. |
| `encrypt` | `encrypt` | `crypto.rs`, tes fungsional round-trip dan error input; pemetaan diuji fake bridge. Bukan bukti pengujian Keystore pada perangkat. |
| `decrypt` | `decrypt` | `crypto.rs`, tes fungsional round-trip dan data rusak; pemetaan diuji fake bridge. Bukan bukti pengujian Keystore pada perangkat. |
| `sha256Hex` | `sha256_hex` | `crypto.rs` tes vektor fungsi dan pemetaan fake bridge; tidak menguji lingkungan perangkat fisik. |

## Pembaruan setelah penggantian bridge

Commit `5c104ed` sempat mengganti factory dengan gateway JVM sehingga inventaris
native di bawah tidak membuktikan APK pada commit tersebut. #435 memulihkan
factory, bridge, wiring dan tes native secara selektif. #472 menambah tes JVM
`MappersRoundTripTest` untuk field `GenerateRequest`, `AuthContext`, semua
varian `Part`, `RunSettings`, dan round-trip `StudioPrompt.extraJson`; #475
menambah semua varian `StreamEvent` dan `MediaRequest` dengan payload. CI PR
[#51780687734](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51780687734)
dan [#51782608304](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51782608304)
lulus job Rust serta Android/rustbridge. APK PR #475
[#51782608359](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51782608359)
lulus, emulator smoke dilewati. Hasil fake mapper tidak membuktikan perilaku
native ARM64 pada perangkat atau semua jalur layanan. CI `main` untuk `43202b2`
perlu dipantau tersendiri.

## Pemetaan payload lanjutan (#502)

[#502](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/502)
menambah tes fake untuk seluruh field `LiveConfig` dan payload event Live,
upload serta media, termasuk byte array dan galat terklasifikasi. Rust main
[#51925561788](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51925561788)
pada `324d38d` lulus 6 tes mapper dan 16 tes gateway; Android main
[#51925561782](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51925561782)
juga lulus. Emulator smoke dilewati. Tes JVM dengan binding fake bukan
pembuktian native pada perangkat atau layanan; #176 tetap terbuka.

## Pemeriksaan yang dijalankan dan batasnya

- Ekstraksi regex nama `fun` di dalam `interface CoreGateway` dan override di `RustCoreGateway.kt`: 20 nama, tidak ada nama kontrak yang hilang; override tambahan adalah metode `LiveChannel` dan `MarkdownStream` terbenam. Pemeriksaan nama bukan pemeriksaan tipe atau uji runtime.
- Pencarian `todo!`, `unimplemented!`, `TODO`, `STUB-OWNER` pada `rust-core/aistudio_core/src` dan `rustbridge/src/main` tidak menemukan kecocokan. Tidak membuktikan tidak ada implementasi tak lengkap tanpa penanda tersebut.
- [`Rust Core CI #50586322028`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50586322028) adalah CI PR #305: 137 tes Rust lulus/3 ignored, format/clippy/TLS serta Android/rustbridge lulus. Unit test fake tidak menggantikan pengujian native pada perangkat; CI PR bukan bukti seluruh workflow main final.
- C.8 masih belum terbukti penuh: mismatch pembatalan kolektor, biaya Markdown worst-case, verifikasi endpoint/layanan nyata yang relevan, pembuktian subpersyaratan lainnya, dan dua putaran audit bersih setelah perbaikan. Issue #176 tetap terbuka.
