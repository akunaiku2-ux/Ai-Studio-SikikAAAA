# Status C.7–C.9 dan DoD Rust — belum terpenuhi

Baseline sumber `60dd70e`, setelah PR #485 dan audit kontrak #494. Pemetaan ini memisahkan bukti yang ada dari butir yang belum selesai; bukan audit per kalimat penuh dan bukan dua putaran bersih. Build/test/Cargo hanya dijalankan di GitHub sesuai instruksi pengguna.

## C.7 urutan kerja

Scaffold, dokumen riset/backlog dan implementasi Rust/bridge telah dibuat bertahap; sejarah PR dan audit terperinci dirujuk di [evaluasi](EVALUASI_MASTER_PROMPT_TERKINI.md). C.7 menyebut urutan sebagai saran, bukan syarat membuktikan tiap aktivitas terjadi dalam jam pertama. Waktu dan urutan historis lengkap belum direkonstruksi. Dua audit bersih dan konvergensi setelah backlog selesai belum terjadi.

## C.8 Definition of Done

| Butir | Bukti | Status dan kekurangan |
|---|---|---|
| 1. Semua `CoreGateway` native, UniFFI, tanpa stub/penanda | [Inventaris](INVENTARIS_CORE_GATEWAY.md): 20 nama kontrak/override; pencarian statis pada `rust-core/aistudio_core/src` dan `rustbridge/src/main` untuk `todo!`, `unimplemented!`, `TODO`, `STUB-OWNER` tidak menghasilkan kecocokan pada baseline ini. | Belum terbukti: nama dan pencarian string tidak membuktikan semantik seluruh fungsi. Callback cancellation Kotlin berbeda dari bunyi literal partialText; gateway JVM alternatif masih ada meski factory memilih native; cakupan fungsi/field dan integrasi tidak universal. |
| 2. test, clippy `-D warnings`, fmt; seluruh C.5 | [Rust main #51917635027](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51917635027) pada `8aa639b`: fmt/clippy/TLS dan **180 lulus/3 ignored**, juga job Android/bridge sukses. [Audit C.5](AUDIT_PENGUJIAN_C5.md) merinci tes. | Run tersebut sukses namun cakupan semua butir belum terbukti: kalibrasi estimator nyata, komposisi Room/native, dan beberapa properti lintas boundary masih terbuka. Ignored bukan lulus. |
| 3. Tanpa OpenSSL/native-tls berdasarkan cargo tree | Job TLS audit pada run di atas sukses; [audit build](AUDIT_BUILD_CI_B7_C2.md) menjelaskan pemeriksaan pohon host/Android. | Bukti berlaku untuk target dan konfigurasi yang diuji, bukan semua varian yang mungkin. Cargo audit sebelumnya memperingatkan `basic-toml` unmaintained. |
| 4. Release `.so` arm64, ukuran, build/test JVM bridge | Run Rust main di atas sukses; [SIZE.md](SIZE.md) mencatat `.so` **4.218.712 byte**, ZIP **2.059.929 byte**, ELF AArch64 dan dependensi dinamis. | Spesifik run `8aa639b`, bukan baseline final; tidak membuktikan eksekusi `.so` pada perangkat. Ukuran AAR/APK pada commit itu belum dicatat. |
| 5. Workflow Rust hijau di main, memenuhi B.7 | Rust main `8aa639b` sukses. [Audit B.7/C.2/C.6](AUDIT_BUILD_CI_B7_C2.md), termasuk setup-gradle tanpa cache dan filter path yang diperluas. | Sukses satu run bukan bukti semua subbutir B.7 terselesaikan atau konvergensi commit final. Android main pada `8aa639b` [#51917634945](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51917634945) dibatalkan, bukan sukses; periksa descendant. |
| 6. Riset, keputusan, ukuran, laporan; dua audit bersih | Semua dokumen bernama ada; audit topikal menemukan dan mendokumentasikan celah. | **Belum terpenuhi**: dua audit penuh berturut-turut tanpa temuan pada baseline yang sama belum dilakukan, dan laporan lama belum tervalidasi sebagai laporan akhir. |

## C.9 laporan akhir

`FINAL_REPORT.md` ada sebagai laporan historis, bukan bukti DoD terbaru. Ringkasan riset/protokol, arsitektur/rustls, log CI serta ukuran, keputusan/amandemen dan blockers perlu dikonsolidasikan setelah perubahan dan verifikasi selesai. [Audit riset](AUDIT_RISET_C3.md), [audit kontrak](AUDIT_KONTRAK_B5_B6.md), [SIZE.md](SIZE.md) dan [blockers](BLOCKERS.md) adalah titik awal, bukan pengganti laporan final terverifikasi.

Celah besar tetap: konservasi metadata Drive tidak universal, biaya Markdown worst-case masih kuadratik, ketidakcocokan literal Keystore dan cancellation, layanan/perangkat nyata, matriks setiap subbutir dan dua audit penuh. Jangan menutup Issue #176 atau mengklaim selesai berdasarkan run ini.
