# Blockers — 17 Desember 2026

**Kondisi kini (26 Desember 2026):** sandbox agen tetap tanpa JDK/Android SDK, sehingga seluruh build dan pengujian berjalan di GitHub Actions; scaffold bersama terintegrasi penuh di `main`, kepemilikan path dan metadata capability (amandemen 0001) lulus CI. Blocker yang benar-benar masih mengikat penyelesaian mandiri hanya yang eksternal: B-1 Client ID + SHA-1 Google untuk masuk/Drive nyata; B-2 secret keystore untuk tanda tangan rilis; B-6 token Drive uji; B-7c verifikasi perangkat nyata termasuk sesi Live nyata (#176) dan sisa verifikasi process-death pada #352/#335/#307/#252 (sisi kode selesai, bukti perangkat belum). Selama ini terbuka, DoD #141 tidak ditandai selesai. Bukti progres sesi terpasang per PR di issue #141; lihat juga STATUS.md terkini.

Bagian di bawah memuat riwayat, bukan seluruhnya kondisi saat ini. Baseline menggunakan SDK 36 dan scaffold terintegrasi di main; guard pada PR UI terbaru lulus, dan metadata capability telah ditambahkan melalui amandemen 0001, meskipun granularitas serta perilaku model nyata masih perlu diverifikasi. Lihat [audit baseline PR #134](AUDIT_MASTER_PROMPT_KODE.md) dan STATUS.md.

- Sandbox tidak memiliki JDK dan Android SDK. `./gradlew --version` gagal sebelum Gradle berjalan karena `JAVA_HOME` tidak disetel dan `java` tidak ditemukan. Resolver Google Maven dan unduhan SDK tidak termasuk host outbound sandbox. Build Android perlu runner dengan JDK, SDK 37, dan akses repositori Gradle/Google.
- Situs ArtCraft dan antarmuka AI Studio tidak tersedia melalui akses jaringan sandbox; GitHub README ArtCraft ditinjau sebagai sumber berbeda. Peta di bawah adalah rancangan berbasis kontrak, bukan verifikasi produk Desember 2026.
- `main` hanya memuat LICENSE saat fetch awal. Scaffold bersama dibuat di branch sesi sesuai B.3a. Rust, Platform, dan launcher belum terintegrasi.

## CI dan scaffold bersama

- [PR #1](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/1), job 154318626050: langkah `Install Android SDK platform` gagal exit 127 sebelum tes. `gh run view --log-failed` tidak dapat mengunduh arsip log dari host eksternal; metadata job dan check annotations melalui GitHub API tetap tersedia.
- `main` masih hanya LICENSE; PR #2 mendefinisikan scaffold berbeda (AGP 8.13, Gradle 8.13). Jangan menimpa file Platform setelah scaffold bersama masuk; sinkronkan dan sesuaikan hanya modul UI. Sampai check hijau jangan merge PR #1.
- Perbaikan PATH berhasil mencapai `sdkmanager`, tetapi run `50058357438` berhenti exit 1 saat memasang Android 37. Koordinasi baseline `compileSdk` dan scaffold dicatat di [issue #4](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/4). Hindari memaksa merge atau mengganti file PLATFORM di luar kepemilikan.
- Run `50059699931` pada PR #1 menjalankan scan native lebih dahulu (lulus), tetapi pemasangan SDK 37 tetap gagal. Job `154326957549` tidak mencapai Gradle. Belum ada scaffold bersama di `main` pada `d6494cf`.
- Run Platform `50060937899` pada PR #2 menyelesaikan unit test, lint, dan assemble, tetapi gagal di verifikasi ABI. Ini membuktikan baseline Platform dapat mencapai Gradle, bukan bahwa PR UI #1 sudah lulus. Issue #4 tetap melacak konsolidasi; tidak ada perubahan implementasi di luar wilayah UI pada iterasi ini.
- Setelah Platform #2 masuk, Ownership Guard job `154424064212` salah mengklasifikasikan branch sesi `arena/*` sebagai PLATFORM (workflow baris 91). Diff PR #1 terhadap `main` hanya berisi wilayah UI. Pemetaan diminta di issue #4; label bypass `scaffold` tidak digunakan karena scaffold bersama sudah terintegrasi.
