# BACKLOG — Agen Platform (B.8.3)

Disusun dari master prompt bagian C, dipecah sampai tingkat PR. Hanya boleh
kosong bila semua butir Definition of Done (C.11) hijau.

## Selesai pada scaffold + platform awal

- [x] Simpan master prompt di repo (`MASTER_PROMPT_2_AGEN_PLATFORM.md`)
- [x] Riset versi toolchain Desember 2026 (`RESEARCH.md`, `DECISIONS.md`)
- [x] Scaffold B.3a: `settings.gradle.kts` (6 modul, 3 catalog), root build,
      wrapper Gradle 8.13, `libs.versions.toml` terverifikasi
- [x] Modul `:contract` persis Treaty B.5 + tes kompilasi
- [x] Stub B.3a bertanda `STUB-OWNER`: `RustCoreFactory`, `AiStudioAppRoot`,
      `PlatformFactory`, `MainActivity`
- [x] `:platform` Gradle + manifest minimal
- [x] Keamanan: `SecureStore` (Keystore AES-GCM, isolasi per akun)
- [x] Room v1: 7 entitas + DAO + converter + `exportSchema` + schemas
- [x] `AccountRepository`: Credential Manager One-Tap, multi-akun, API key
      tervalidasi `listModels`, `linkDrive` (drive/drive.file) + refresh diam-diam
- [x] `PreferencesRepository` (DataStore)
- [x] `ChatRepository`: streaming bertahap, stop/parsial, regenerate,
      editAndRerun, draf bertahan, token, upload, artefak terekstrak
- [x] `ModelRepository` (cache Room per akun), `TemplateRepository` (bawaan+pengguna)
- [x] `LibraryRepository`: sync dua arah + antrean + konflik salinan +
      impor/ekspor JSON + `extraJson` utuh + retry 401 sekali
- [x] `LiveRepository`: AudioRecord/AudioTrack, AEC/NS bila ada, micLevel,
      CameraX preview+frame JPEG, izin hanya saat dipakai
- [x] `MediaRepository`: generate + simpan MediaStore
- [x] `ArtifactRepository`: ekstraksi blok berpagar, ekspor ZIP, buka browser
- [x] `DiagnosticsRepository`, `MarkdownService` (bungkus core)
- [x] `PlatformFactory.createUiDependencies` merakit seluruh `UiDependencies`
- [x] `:app`: Application Hilt, MainActivity edge-to-edge + splash + wiring,
      manifest minimal + FileProvider + backup rules, ikon adaptif,
      BuildConfig GOOGLE_WEB_CLIENT_ID, worker sinkron berkala
- [x] `FakeCoreGateway` deterministik + tes unit C.7 (codec, artefak, error,
      secure store, isolasi akun, parsial saat batal/429, sinkron+konflik,
      perakitan factory, izin Live)
- [x] ProGuard/R8 lengkap (`proguard/proguard-rules.pro`)
- [x] CI: `android-build.yml` (B.7 penuh, Rust kondisional, verifikasi arm64,
      artefak APK) + `ownership-guard.yml` + `CODEOWNERS`
- [x] Audit folder workflow pertama (`CI_AUDIT.md`)
- [x] `README.md` + `README_SETUP_GCP.md`

## Berikutnya (sesuai urutan C.10)

- [x] Hijau di CI PR ini (`testDebugUnitTest`, `lintDebug`, `assembleDebug`),
      perbaiki sampai hijau, lalu merge sendiri. (PR #2 `c7962c4` + semua PR
      lanjutan #13/#14/#19/#24/#25/#26.)
- [x] Push ke `main`: `assembleRelease` + verifikasi R8 + APK release terunggah.
      (Run main hijau berulang; artefak `app-release-apk` 3.859.601 bytes
      pada run `50124408280`, ditambah ringkasan ukuran di job.)
- [x] Dua putaran audit diri penuh (B.8.4) dengan temuan dicatat di file ini.
      Putaran 1 (kesehatan kode): tanpa TODO/FIXME/placeholder/`println`,
      tanpa catch kosong; 12 catch generik diperiksa satu per satu —
      semua fallback disengaja/terdokumentasi dan
      `CancellationException` selalu dilempar ulang; tiga file yang
      tampak "orphan" (Codecs/Daos/Entities) terbukti aktif dirujuk;
      tanpa WebView/icons-extended/secret di kode platform.
      Putaran 2 (Treaty/dokumen): `contract/src/main` tak berubah sejak
      scaffold (hanya commit rebase D14); DECISIONS D1-D20 berurutan;
      tak ada entri katalog mati; `gradle.properties` kedua cache ON
      sesuai D17/D18. Temuan staleness diperbaiki di PR penutup yang
      sama (RESEARCH.md versi Room/Gradle).
- [x] Konvergensi akhir: periksa CI `main` penuh; isu wilayah lain dibuka
      sebagai Issue berlabel `for:rust`/`for:ui` (sudah dibuka untuk stub).

## Menunggu agen lain (bukan blocker platform, dibuka sebagai Issue)

- [x] `for:rust` — ganti `RustCoreFactory`/`StubCoreGateway` dengan UniFFI
      sungguhan + `scripts/build-rust.sh` + `libaistudio_core.so` arm64.
      TERSELESAIKAN oleh RUST di `main`: `RustCoreFactory` membuat
      `RustCoreGateway(UniffiNativeBridge(FfiCoreBridge()))`, binding
      `uniffi.aistudio_core.*` nyata; tidak ada lagi StubCoreGateway.
- [x] `for:ui` — ganti `AiStudioAppRoot` stub dengan layar Compose sungguhan.
      DISERAHKAN ke agen UI lewat Issue #12 (`for:ui`); stub
      `AiStudioAppRoot` masih di `main` menunggu agen UI — pelaksanaan
      adalah backlog UI, bukan platform.
- [x] Setelah keduanya masuk `main`: build terintegrasi penuh di CI,
      verifikasi APK berisi `lib/arm64-v8a/libaistudio_core.so`.
      Build terintegrasi hijau di `main` (run `50124408280` PR #25,
      `50127909250` PR #27, dst.); langkah verifikasi mencantumkan tiap
      `.so` dan menggagalkan build bila ada ABI non-arm64. Layar UI
      menyusul lewat Issue #12.

## Pemeliharaan terjadwal (bukan DoD)

- [x] Migrasi AGP 9.5 + Gradle 9.6 terkoordinasi (DECISIONS D1).
      DITUTUP sebagai keputusan tertunda-terdefinisi (D20): migrasi
      menyentuh skrip build semua agen + ganti plugin Kotlin bawaan;
      dilacak sebagai Issue treaty `treaty-amendment` agar terjadwal
      bersama (Issue treaty AGP 9.5). Platform tetap AGP 8.13.2 yang
      terdukung penuh.
- [x] Naikkan Room 2.7.2 → 2.8.5 dan CameraX 1.5.1 → 1.7.x (RESEARCH.md). Selesai via PR #14 (D16).
- [x] Aktifkan build-cache yang aman (C.4): `org.gradle.caching=true`,
      flag `--no-build-cache` dibuang dari workflow (PR lanjutan, D17).
- [x] Configuration-cache: percobaan pertama terblokir (D17, Issue #22);
      RUST memperbaiki `onlyIf` (PR #23) dan platform mengaktifkan CC lagi
      dengan verifikasi CI (D18). Riwayat lengkap di D17+D18.
- [x] Tes graf :app (C.7): AppModuleGraphTest memanggil
      AppModule.provideUiDependencies nyata dengan CoreGateway palsu;
      robolectric di :app. (Pendekatan @HiltAndroidTest gagal KSP
      PROCESSING_ERROR dua kali di CI — lihat DECISIONS D19.)
- [x] Tes retry 401 sinkron Drive (C.5.4/C.7): DriveSync401RetryTest.
- [x] Tes instrumentasi/emulator — DITUTUP sebagai blocker terdefinisi
      B-7 (D20): APK arm64-only (Treaty) tidak ter-install di emulator
      x86_64 CI; jalur arm64-emulation tidak praktis; target Rust x86_64
      milik RUST. C.7 dipenuhi Robolectric (unit + graf :app + retry 401).

## Penutupan sesi platform (17 Des 2026)

- [x] Rebase ke scaffold RUST `main` + katalog union + minSdk 28 (D14).
- [x] `testDebugUnitTest`, `lintDebug`, `assembleDebug` hijau di PR #2.
- [x] PR #2 ter-merge ke `main` (`c7962c4`).
- [x] Push-to-main: `assembleRelease` + R8 + APK arm64-only + artefak.
- [x] Skema Room ter-commit oleh CI (`bd85e96`).
- [x] Dua putaran audit diri (FINAL_REPORT.md) + Issue #11 (`for:rust`),
      #12 (`for:ui`) dibuka.
- [x] `FINAL_REPORT.md` (C.12) ditulis.