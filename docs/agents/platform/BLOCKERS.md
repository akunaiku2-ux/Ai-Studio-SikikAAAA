# BLOCKERS — Agen Platform (B.8.5)

Halangan tidak menghentikan pekerjaan lain; di bawah ini yang benar-benar
membutuhkan pemilik proyek atau agen lain, beserta cara memberikannya.

## B-1. GOOGLE_WEB_CLIENT_ID + registrasi SHA-1 (pemilik proyek)

- **Dibutuhkan**: proyek GCP milik pemilik dengan (a) Android OAuth Client
  untuk package `app.aistudio.mobile` + SHA-1 debug & release, dan (b) Web
  OAuth Client ID yang nilainya diisi ke `local.properties`
  (`GOOGLE_WEB_CLIENT_ID=...`) atau GitHub Secret `GOOGLE_WEB_CLIENT_ID`.
- **Tanpa ini**: build tetap hijau; login One-Tap dan link Drive menampilkan
  pesan konfigurasi. Aplikasi tetap dapat diuji dengan Fake atas nama akun
  lokal semu? Tidak — login sungguhan hanya hidup setelah ini.
- **Cara**: ikuti `README_SETUP_GCP.md` langkah demi langkah (sudah lengkap
  termasuk cara mengambil SHA-1).

## B-2. Keystore release + secret CI (pemilik proyek, opsional)

- **Dibutuhkan untuk rilis bertanda tangan sungguhan**: keystore release
  pemilik. Tanpa itu CI tetap memverifikasi R8 dengan kunci debug (B.7.4).
- **Cara**: buat keystore (`keytool -genkeypair`), simpan **aman** (jangan
  pernah commit), lalu isi GitHub Secrets: `RELEASE_KEYSTORE_BASE64`
  (base64 dari berkas `.jks`), `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
  `RELEASE_KEY_PASSWORD`. Workflow push ke `main` akan menandatangani
  otomatis. Detail di `README_SETUP_GCP.md`.

## B-3. `.so` Rust sungguhan (agen RUST) — TERSELESAIKAN

PR RUST #5 (dan lanjutan #6/#8/#10) ter-merge ke `main`: `RustCoreFactory`
sungguhan + `scripts/build-rust.sh` + bindings UniFFI kini menjadi
scaffold res
mi repo. CI platform membangun `libaistudio_core.so` dari skrip itu di
setiap run (task `buildRust` RUST). Catatan lama di bawah ini hanya riwayat:

## B-3 (riwayat). `.so` Rust sungguhan (agen RUST)

- `RustCoreFactory` masih stub B.3a. Tanpa `.so`, fitur yang menyentuh jaringan
  sungguhan (generate/listModels/Drive/Live/media dari Rust) tidak dapat
  berjalan di perangkat; seluruh platform tetap teruji lewat `FakeCoreGateway`.
- Dibuka sebagai GitHub Issue berlabel `for:rust`.

## B-4. Layar UI sungguhan (agen UI)

- `AiStudioAppRoot` masih stub B.3a. Platform sudah menyediakan seluruh
  `UiDependencies`; UI sungguhan tinggal mengonsumsi kontrak.
- Dibuka sebagai GitHub Issue #12 berlabel `for:ui` (platform sudah
  mengirimkannya menyertai PR #2).

## B-5. Lingkungan build lokal sesi

- Sandbox agen ini tidak memiliki JDK/Android SDK dan akses keluarnya
  dibatasi ke GitHub/npm/PyPI, jadi Gradle tidak dapat dijalankan lokal.
  Verifikasi build dilakukan lewat GitHub Actions (B.8.6) dan bukti CI
  dicatat di `FINAL_REPORT.md`. Ini bukan blocker produk.

## B-6. Token Drive pengguna uji berumur 7 hari (keterbatasan Google)

- Selama OAuth consent berstatus Testing, token untuk scope `drive` bagi
  pengguna uji kedaluwarsa dalam 7 hari dan pengguna harus menghubungkan
  ulang Drive. Penyegaran diam-diam (`refreshDriveToken`) berhasil selama
  izin masih berlaku; setelah kedaluwarsa penuh, aplikasi meminta pengguna
  menekan "hubungkan Drive" lagi. Solusi permanen adalah verifikasi
  aplikasi OAuth (di luar kendali kode) — dicatat di README_SETUP_GCP.md.

## B-7. Tes instrumentasi/emulator terhalang ABI arm64-only (keputusan D20)

- Status: blocker terdefinisi; bukan kegagalan platform. C.7 dipenuhi
  jalur Robolectric/JVM (unit :platform + :contract + :rustbridge,
  `AppModuleGraphTest` :app, `DriveSync401RetryTest`).
- Akar masalah: aplikasi wajib **arm64-only** (Treaty, diverifikasi CI
  tiap run), sedangkan emulator CI standar (x86_64) menolak APK berisi
  hanya `lib/arm64-v8a/*.so` (`INSTALL_FAILED_NO_MATCHING_ABIS`).
- Jalan keluar yang dinilai: (a) image emulator arm64-v8a di runner
  x86_64 = emulasi qemu murni, boot >10 menit dan rapuh sebagai gerbang
  CI; (b) `.so` x86_64 untuk emulator = target & skrip milik RUST +
  perubahan treaty; (c) device farm arm64 fisik = infrastruktur pemilik
  proyek.
- **Status terkini (D45):** terwujud via Ubuntu KVM + native bridge —
  job `emulator-smoke` (dispatch manual, run bukti `50537814941`
  success) berjalan di `ubuntu-latest` (KVM usable setelah
  `chmod 666 /dev/kvm`) dengan image x86_64 API 35 `google_apis`
  (`libndk_translation.so`): APK debug arm64-only dipasang, cold start
  diukur (TotalTime 5429 ms emulator), `MainActivitySmokeTest` hijau
  via `connectedDebugAndroidTest` (memuat `libaistudio_core.so`
  sungguhan lewat terjemahan ARM). Runner macOS terbukti tak bisa:
  `HVF error: HV_UNSUPPORTED` di semua label (Des 2026). Tersisa hanya
  verifikasi di perangkat fisik nyata (butir c, infrastruktur
  pemilik). C.7 tetap dipenuhi jalur JVM untuk gerbang tiap PR;
  emulator adalah verifikasi terjadwal tambahan.
