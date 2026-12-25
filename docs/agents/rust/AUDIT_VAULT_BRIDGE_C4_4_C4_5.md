# Penelusuran C.4.4 dan C.4.5 — vault dan bridge

Baseline kode Rust `7f8a366` (#464). Ini pemeriksaan implementasi dan fungsi,
bukan audit keamanan menyeluruh, pengujian perangkat atau dua audit bersih.

| Subbutir | Bukti | Batas / pekerjaan tersisa |
|---|---|---|
| AES-256-GCM dan layout | `crypto.rs` `encrypt`/`decrypt`: nonce 12 byte acak di awal hasil, ciphertext dan tag; validasi kunci 32 byte dan panjang minimum. Tes `round_trip_and_unique_nonces`, `rejects_wrong_key_and_tampered_data`, `rejects_invalid_key_and_short_ciphertext`, `round_trip_empty_plaintext`. | Tes fungsional bukan pembuktian keamanan, kompatibilitas setiap implementasi atau operasi perangkat nyata. |
| SHA-256 | `crypto.rs` `sha256_hex` dan `sha256_matches_known_vectors`; adapter Kotlin tersedia. | Vektor dan fake bridge bukan pengujian seluruh lingkungan. |
| Pembersihan salinan kunci | `crypto.rs` memakai `Zeroizing` untuk salinan kunci dan fitur `aes-gcm/zeroize`; `ffi.rs` membersihkan `Vec` kunci setelah operasi dan plaintext input enkripsi. | Tidak membuktikan semua salinan JVM/UniFFI/perangkat, pembersihan saat panic, atau buffer pemanggil telah dihapus. |
| Alur Keystore yang diminta C.4.4 | `SecureStore.kt` justru menggunakan `SecretKey` Android Keystore langsung melalui `Cipher`, dengan AAD per akun/field; `docs/agents/platform/DECISIONS.md` D3. `SecureStoreTest` menginjeksi kunci buatan JVM. | Pencarian pemanggil pada `platform`, `app` dan `ui` tidak menemukan pemakaian `CoreGateway.encrypt/decrypt`: alur penyimpanan produksi bukan alur kunci mentah yang disuplai ke Rust seperti deskripsi literal C.4.4. Jangan mengekspor kunci Keystore non-exportable semata-mata agar tampak cocok. Perlu keputusan arsitektur yang aman dan verifikasi Keystore perangkat; tes JVM bukan bukti Keystore fisik. |
| Factory dan task native | `RustCoreFactory.kt` membuat `RustCoreGateway`/`FfiCoreBridge`; `rustbridge/build.gradle.kts` mendaftarkan task `buildRust`, binding UniFFI dan ABI arm64. #435 memulihkan jalur ini. | Build memerlukan toolchain, atau binding/library yang cocok bila `skipRustBuild` dipakai. Implementasi JVM alternatif masih ada tetapi tidak dipilih factory dan belum setara; status kode tidak aktif perlu ditentukan. |
| Ekspor dan pemetaan seluruh gateway | `INVENTARIS_CORE_GATEWAY.md` memetakan 20 metode ke `ffi.rs`, `RustCoreGateway.kt` dan modul tujuan; pencocokan ini statis. | Inventaris historis perlu dicocokkan ulang per field dan semantik; keberadaan fungsi bukan bukti semua kasus benar. |
| Async/callback/Flow/cancel | `ffi.rs` interface callback, `NativeBridge.kt`, `RustCoreGateway.kt`; `RustCoreGatewayTest.kt` memakai fake dan mencakup pembatalan/callback. | Pembatalan kolektor tetap berbeda dari `CoreError.Cancelled(partialText)` literal; callback nyata dan runtime ARM64 belum dibuktikan di perangkat. |
| Packaging ABI | `abiFilters` pada rustbridge/app; CI PR #456 [Rust #51773777826](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51773777826) dan [APK #51773777885](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51773777885) lulus. | Emulator smoke dilewati. Hasil PR sebelumnya tidak menggantikan ukuran dan verifikasi CI `main` terbaru atau eksekusi native pada perangkat. |

Perbedaan alur Keystore versus persyaratan literal serta seluruh batas di atas
harus masuk penilaian DoD; jangan menandai selesai berdasarkan tes mock.
