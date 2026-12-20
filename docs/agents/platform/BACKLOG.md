# BACKLOG — Agen Platform (B.8.3)

Disusun dari master prompt bagian C, dipecah sampai tingkat PR. Hanya boleh
kosong bila semua butir Definition of Done (C.11) hijau.

## Tindak lanjut chat parsial

- [x] Rekonsiliasi suffix `CoreError.Cancelled.partialText` yang konsisten dengan delta terkonsumsi dan uji event/persistensi (#286).
- [ ] Verifikasi semantik pembatalan kolektor dan teks native yang belum terkirim lintas batas; #286 tidak menangani callback setelah Job berakhir.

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

## Lanjutan pasca-koreksi pemilik proyek (18 Des 2026)

Atas instruksi "lanjutkan sesuai master prompt", backlog diturunkan ulang
dari Bagian C dan dikerjakan berurutan — bukan ditutup berdasarkan klaim
sesi sebelumnya:

- [x] Issue #16 (RUST→Platform): 4 temuan integrasi CoreGateway diperbaiki
      + tes regresi (PR #38). Issue ditutup.
- [x] Issue #9 (RUST→Platform): guard mendukung `arena/*` via judul PR,
      `-PskipRustBuild` pada test/lint, `lib/riscv64/**` di excludes
      (PR #39). Issue #4 (UI→Platform, konsolidasi scaffold) ditutup
      sebagai terpenuhi oleh integrasi `main`.
- [x] Issue #32 (UI→Platform): amandemen aditif 0001 (toggle Interactions
      + kapabilitas ModelInfo) + persistensi Room v2/migrasi + mapping
      request + tes (PR #41, D21). RUST mengisi nilai kapabilitas
      (PR #46; Issue #42). Issue #32 ditutup dari sisi platform.
- [x] Konvergensi UI: layar Compose sungguhan ter-merge ke `main`
      (UI PR #20) — catatan lama "stub `AiStudioAppRoot`" tidak lagi
      berlaku; wiring `:app` tidak berubah dan CI terintegrasi hijau.
- [x] C.5.5 refresh model berkala: `ModelRefreshWorker` WorkManager
      harian (PR #43, D23).
- [x] C.5.8 Live lepas saat latar: observer `ProcessLifecycleOwner`
      `ON_STOP` menutup sesi (PR #43, D23) + tes.
- [x] C.5.3 pencarian: keputusan terdokumentasi D22 (judul terindeks;
      FTS konten ditunda sampai UI membutuhkannya).
- [x] Dokumentasi ketepatan versi & prosedur: baris usang RESEARCH.md
      diselaraskan ke katalog aktual (AGP 8.13.2, BOM 2026.06.01, Room
      2.8.5, CameraX 1.7.0, Lifecycle 2.10.0, Coroutines 1.11.0,
      Core 1.18.0/Activity 1.13.0); klarifikasi SHA-1 artefak CI di
      README_SETUP_GCP; daftar workflow di README; addendum CI_AUDIT.

Sisa di luar wewenang platform tidak berubah: B-1 (Client ID+SHA-1),
B-2 (keystore opsional), B-4 kini selesai oleh UI (PR #20), B-6 (token
uji 7 hari), AGP 9.5 treaty (Issue #29), instrumentasi emulator (B-7).
- [x] Issue #44 (UI→Platform): interactionId di-reset atomik saat mode
      Interactions/model berubah (PR #49).
- [x] Issue #47 (UI→Platform): runtime Robolectric dipin offline via
      Gradle di :platform/:app (PR #50) — tidak ada lagi unduhan
      android-all dari Maven Central saat tes.

## Lanjutan — audit B.8.4 sesi baru di atas `main` terkini

- [x] FileProvider (C.6): deklarasi ternyata sudah benar di
      manifest library `:platform` (authority + `file_paths`
      artifacts/web) dan diwarisi `:app` lewat merger — deklarasi
      duplikat di `:app` terbukti gagal merger di CI sehingga
      dibatalkan; ditambahkan tes penjaga merged-manifest
      `FileProviderManifestTest` di `:app` (sebelumnya tidak ada
      tes yang menyentuh jalur ekspor) (D24).
- [x] Keep eksplisit `AiStudioDatabase_Impl` di proguard (Room
      memuat impl lewat refleksi nama) (D24).
- [x] Smoke-check R8 di CI per C.4: dex APK wajib memuat marker
      `uniffi/aistudio_core/` dan `AiStudioDatabase_Impl`; tercatat
      di ringkasan job (D24).
- [x] Langkah "Diagnose assemble output" dibatasi `failure()`
      (hemat kuota C.8.3; log diag tetap terpakai saat gagal) (D24).
- Verifikasi ulang bersih: pencarian sesi oleh UI memakai
  `chats.sessions(query)` berbasis judul (D22 tetap berlaku, FTS
  konten belum dibutuhkan UI); `SyncWorker` terjadwal dari
  `MainActivity`; CI `main` hijau pada commit platform terkini;
  Issue #29 (AGP 9.5) tetap pekerjaan treaty terjadwal, bukan
  tunggakan platform.

## Lanjutan sesi berikutnya — reset state saat ganti/keluar akun (C.5.1)

- [x] `switchTo`/`signOut` kini membatalkan stream chat aktif
      (`cancelAllActiveStreams` + join; parsial tetap tersimpan)
      dan menutup sesi Live via hook `onAccountStateReset` yang
      dipasang `PlatformFactory` — sebelumnya state berjalan akun
      lama tertinggal di bawah akun baru. Tes regresi
      `accountSwitch_cancelsActiveStreamPreservesPartialAndClosesLive`
      dan `signOut_cancelsActiveStreamAndLeavesNoResurrectedRows`
      (model palsu baru `fake-slow`) (D25).
- [x] Dependensi `androidx.work.runtime.ktx` tak terpakai dihapus
      dari `:platform` (B.8.7; `:app` sudah mendeklarasikannya
      sendiri) (D25).
- Terverifikasi tetap bersih: penanganan batal `linkDrive`
  ramah (pesan Indonesia), throttling JPEG kamera Live ~400 ms,
  `SyncQueue` benar-benar diproses `sync()`, diagnostik lengkap
  per C.5.12, kontrak tak berubah oleh RUST #61/#67 (build
  `main` hijau pada tree tersebut), pencarian UI tetap berbasis
  judul sesuai D22.

## Lanjutan sesi berikutnya — mode drive.file berhenti anggun (C.5.1/C.5.6)

- [x] `sync()` pada mode `DRIVE_FILE_ONLY` berhenti sebelum
      panggilan Drive apa pun dengan pesan fallback JSON manual;
      antrean sync dipertahankan untuk penautan ulang scope
      penuh. Tes `driveFileOnlySync_skipsRemoteAndStatesManualFallback`
      (+ counter panggilan di `FakeCoreGateway`) (D26).
- [x] Komentar SPI `camera-camera2` di `platform/build.gradle.kts`
      (dependensi runtime tanpa impor — jangan dihapus) (D26).
- Terverifikasi tetap bersih: trigger CI `paths:` lengkap per
  C.8.1 (kedua event), `export()` artefak teruji, izin kamera
  Live degradasi anggun (bind preview dilewati), `room-ktx`
  terpakai (`withTransaction`), helper `enqueueUpsert` hidup.

## Lanjutan sesi berikutnya — activateAccount bersama + delete ter-scope + DataStore korup (D27)

- [x] `signIn` kini melewati `activateAccount` bersama: reset
      state akun lama saat akun benar-benar berganti (jalur
      masuk sebelumnya melewatkan hook D25); akun sama tidak
      direset. Tes `switchToSameAccount_keepsActiveStreamRunning`
      (D27).
- [x] Hapus templat ter-scope `accountId` (`deleteForAccountAndId`;
      `deleteById` lama dihapus) + `deleteSession` menolak sesi
      bukan milik akun aktif (C.5.3). Tes
      `templateDelete_scopedToActiveAccount`,
      `deleteSession_otherAccountSessionUntouched` (D27).
- [x] `Preferences.ui` menangani berkas DataStore korup → default
      (pola resmi `IOException`→`emptyPreferences`). Tes
      `preferencesCorruptFile_fallsBackToDefaults` (D27).
- [x] `testImplementation(libs.androidx.junit)` tak terpakai
      dihapus dari `:platform` (B.8.7) (D27).
- Terverifikasi tetap bersih: semua Flow per-akun
  (`sessions`/`models`/`templates`) memakai
  `observeActive().flatMapLatest`; `clearAccount` SecureStore
  menghapus seluruh berkas prefs akun secara sinkron; `signIn`
  menangani semua bentuk kegagalan Credential Manager dengan
  pesan Indonesia; `paths:` ui-checks lengkap (termasuk
  `contract/**`), tak perlu issue for:ui.

## Lanjutan sesi berikutnya — aliran Live selesai dari server menutup sesi (C.5.8)

- [x] `LiveSession.begin()` kini menutup sesi lokal (Failed ke
      UI + `close()`) bila aliran events inti selesai tanpa
      Failed — mikrofon/kamera tidak lagi terus berjalan ke
      kanal yang sudah berakhir. Fake diselaraskan (aliran
      terbuka default + mode selesai-segera opt-in). Tes
      `liveSession_closesWhenCoreStreamCompletes` (D28).
- Terverifikasi tetap bersih: CODEOWNERS cocok persis tabel B.2
  (plus `.gitignore`/`gradle.properties` milik platform);
  `MarkdownServiceImpl` delegasi murni per C.5.13; `generate`
  media memakai auth akun aktif; loop rekam/putar LiveSession
  terikat flag `closed` + scope yang dibatalkan saat `close()`;
  master prompt terlampir pemilik identik dengan salinan repo.

## Lanjutan — treaty 0002: supportsLive lewat cache Room (C.5.5)

- [x] Kolom `supportsLive` pada `model_cache` + Room v3 +
      `MIGRATION_2_3`; `ModelRepositoryImpl` memetakan dua arah;
      model fake `fake-live`; tes kapabilitas diperluas +
      round-trip cache + tes migrasi v2→v3 (D29).
- Sisa sisi RUST (bukan wilayah platform): `supports_live` di
  `FfiModelInfo`/`classify_model`/`Mappers.kt` — dijadwalkan
  amandemen 0002 sebagai PR rust berikutnya; sampai itu
  mendarat nilai yang diteruskan `false`.

## Lanjutan — Issue #97: exportJson ter-scope akun (C.5.6)

- [x] `exportJson` wajib akun aktif + sesi harus miliknya;
      sesi akun lain ditolak sebagai "tidak ditemukan". Tes
      `exportJson_scopedToActiveAccount` +
      `exportJson_withoutActiveAccount_throws` (D30).

## Lanjutan — Issue #93: kegagalan browser artefak (C.5.10)

- [x] `openInExternalBrowser` mempropagasi `CoreError` aman
      (persiapan/penangan/keamanan) tanpa path/konten di pesan;
      jalur sukses existing + tes tanpa penangan baru (D31).

## Lanjutan — Issue #147: semantik templat bawaan (C.5.1/C.5.3/C.5.7)

- [x] Edit bawaan menjadi override per akun (tampak, bukan
      tersembunyi); hapus bawaan bertahan via tombstone per akun;
      `save` membangkitkan id yang dihapus; PK komposit
      `(id, accountId)` (skema v4 + `MIGRATION_3_4`) menutup
      penimpaan lintas akun. 6 tes repository + 1 tes migrasi (D33).

## Lanjutan — Issue #165: artefak ter-scope akun (C.5.1/C.5.3/C.5.10)

- [x] `artifactsOf` mengikuti akun aktif (`flatMapLatest`), query
      DAO session-only diganti session+akun; `export` tervalidasi
      kepemilikan sesi (pola D30), ZIP atomik tmp→rename, aman
      terhadap pergantian akun di tengah jalan. 7 tes baru (D34).

## Lanjutan — Issue #107: close Live berbatas + startup batal (C.5.8)

- [x] Pasca-akuisisi `start()` dibersihkan pada kegagalan/batal;
      `close()` transport berbatas 3 dtk di IO+NonCancellable
      (termasuk transport pemblokir thread), `scope.cancel()` di
      `finally`. 3 tes baru: delay kooperatif, blokir thread,
      batal saat connect (D35).

## Lanjutan — Issue #176 / treaty 0003: aktivitas manual Live (C.5.8)

- [x] `LiveSession` mendelegasikan `supportsManualActivity` +
      `beginActivity`/`endActivity` (penjaga closed); fake
      mengimplementasikan pencatatan + penolakan tanpa opt-in.
      2 tes repository + 2 tes fake (D36).

## Lanjutan — Issue #90: createSession atomik batal (C.5.4)

- [x] Upsert sesi + enqueue sync dalam satu transaksi +
      `ensureActive()` di dalamnya: batal sebelum ID kembali =
      rollback penuh, tanpa sesi/op yatim. 2 tes baru (D37).

## Lanjutan — Issue #130: cleanup MediaStore (C.5.9)

- [x] Baris pending dihapus pada kegagalan stream/tulis/
      publikasi; hasil `update` divalidasi =1; jalur berkas
      eksternal menghapus parsial. Tes provider palsu:
      sukses, stream null, tulis gagal, update=0 (D32).

## Lanjutan — Issue #182: atomisitas operasi templat (C.5.7)

- [x] `save`/`delete` templat dalam satu transaksi Room +
      `ensureActive()`; penghapusan data akun `signOut` dan
      `activateAccount` sekelas ikut ditransaksikan. 8 tes baru:
      batal pra-jalan & di tengah, observasi tanpa emisi bawaan
      asli, interleaving lintas akun, signOut batal utuh (D38).

## Lanjutan — Audit B.8.4 putaran 1: atomisitas chat/pustaka + isolasi sesi (C.5.3/C.5.4/C.5.6)

- [x] `deleteSession`, pemotongan `regenerate`/`editAndRerun`,
      `updateSession`, impor/penimpaan/salinan-konflik pustaka, dan
      metadata push kini satu transaksi Room per operasi/sesi
      (+ `ensureActive()`); `getById` di `doSync` keluar dari
      `runCatching`. Isolasi kepemilikan sesi dilengkapi:
      `messages()` ter-scope akun aktif, send/regenerate/edit menolak
      sesi akun lain sebagai tidak ditemukan, draf/countTokens/update
      mengabaikan sesi akun lain. `MessageDao.deleteFrom` dihapus.
      13 tes baru (D39).
- [x] Putaran audit 2 (Treaty/dokumen/CI) atas `main` hasil D39:
      kontrak bersih sejak treaty 0003, DECISIONS berurutan, versi
      cocok, workflow/README lengkap. Temuan minor diperbaiki:
      langkah diagnostik CI `always()` → `failure()` (maksud D24),
      entri katalog mati `androidx-compose-ui` + `androidx-junit`
      dihapus (D40).
- [x] Putaran audit 3 atas `main` hasil D40 (sudut baru: default
      kontrak, pemakaian fungsi, codec, pesan error, backup, migrasi)
      — bersih kecuali dua helper mati yang dihapus
      (`AuthProvider.activeAuth`, `AccountRepositoryImpl.webClientId`)
      (D41). `setOnboardingWebClientId` dipertahankan sebagai API UI.
- [x] Putaran audit 4 atas `main` hasil D41 (pemetaan C.7, threading,
      sapuan impor) — bersih kecuali dua impor tak terpakai di kode
      utama, dihapus; sapuan impor tes nol kandidat (D42).
- [x] Putaran audit 5 (kepemilikan resource/konkurensi: stream,
      scope, singleton, intent, worker) — **bersih, nol temuan**.
- [x] Putaran audit 6 (berkas belum terbaca: AppModule/Application/
      Markdown/Preferences + sapuan nol TODO/impor/fungsi) —
      **bersih, nol temuan**. Dua putaran bersih berturut-turut
      (B.8.4) terpenuhi; rangkaian enam putaran ditutup (D43).
- [x] Konvergensi akhir (B.8.10/C.11): ketiga workflow `main` hijau
      pada `b6d38c7` (Android Build run `50434144216` + artefak APK
      release 5.902.512 bytes; Rust Core CI; UI checks); tidak ada
      issue terbuka milik platform. BACKLOG platform kosong — semua
      butir DoD hijau; tersisa hanya blocker eksternal terdokumentasi
      (B-1, B-2, B-6, B-7).

## Lanjutan — Issue #204: UPDATE kolom untuk penulisan sesi parsial (C.5.4)

- [x] `saveDraft` berupa UPDATE kolom draft ter-scope akun aktif
      (tanpa baca snapshot); `clearInteractionId` dan kolom hasil
      generasi `finalizeSession` sekelas. 4 tes baru:
      judul lestari, non-resureksi pasca-signOut pemilik, batal
      pra-jalan, draf selamat melewati finalisasi (D44).

## Lanjutan — B-7: smoke emulator arm64 (D45)

- [x] Job `emulator-smoke` dispatch-only di `android-build.yml`
      (ubuntu-latest KVM + image x86_64 API 35 native bridge ARM;
      macOS HVF terbukti `HV_UNSUPPORTED`): pasang APK
      debug, ukur cold start `am start -W`, verifikasi proses hidup,
      `connectedDebugAndroidTest` menjalankan `MainActivitySmokeTest`
      (launch MainActivity nyata: Hilt + native .so + Room). Bukti
      logcat/laporan sebagai artefak. Perangkat fisik tetap B-7(c).

## Lanjutan — Issue #29: migrasi AGP 9.5/Gradle 9.6 sisi platform (D46)

- [x] AGP 9.5.3 + Gradle 9.6.0 di main (katalog+wrapper, milik platform)
      dengan opt-out beregister `builtInKotlin`/`newDsl`/
      `disallowProvider=false` di gradle.properties; pipeline penuh
      hijau. Sisa treaty (semua agen): migrasikan built-in Kotlin
      modul-per-modul lalu cabut opt-out — dirinci di
      docs/agents/platform/TREATY_REQUEST_AGP95.md.

## Lanjutan — Issue #245: CAS revisi templat atomik (D47)

- [x] Amandemen treaty 0004 (PR #264): `PromptTemplate.revision` +
      `TemplateSaveResult`/`TemplateDeleteResult` + metode CAS
      ber-badan-default (aditif murni).
- [x] Implementasi produksi PLATFORM (PR #265): Room v5 kolom
      revisi, CAS SQL atomik simpan/hapus, revisi monoton termasuk
      jalur lama, 15 tes baru hijau. Adopsi di layar templat adalah
      tindak lanjut agen UI.

## Lanjutan — Issue #29: migrasi built-in Kotlin per modul (D48)

- [x] Amandemen treaty 0005: urutan migrasi per pemilik + gerbang
      verifikasi (label treaty-amendment).
- [x] Modul platform (`:contract`, `:platform`, `:app`) bermigrasi ke
      built-in Kotlin via plugin `com.android.built-in-kotlin` (PR
      implementasi D48); opt-out global TETAP untuk modul UI/RUST yang
      belum bermigrasi.
- [x] Langkah UI (`:ui`, `:designsystem`) — merged PR #303 (#280 CLOSED).
- [x] Langkah RUST (`:rustbridge` + Variant API SourceSet) — merged
      PR #306 (#281 CLOSED); `addGeneratedSourceDirectory` gagal pada
      Exec ("Cannot convert ... to a task") sehingga dipakai
      `addStaticSourceDirectory` + ordering `preBuild -> buildRust`.
- [x] Langkah final platform (PR #310, D51): opt-out global
      (`builtInKotlin`/`newDsl`/`disallowProvider`) dicabut, alias
      `kotlin-android` dicabut, Hilt 2.56.2 -> 2.60.1 (dukungan AGP 9
      new DSL) dan `enableAggregatingTask` D15 dinilai ulang — aktif
      kembali, CI penuh hijau.
- [x] Penutup #29 (B.2): PR [ui] #312 + [rust] #313 mencabut baris
      aplikasi plugin builtin di modulnya masing-masing; PR platform
      ini mencabut deklarasi root `apply false` + alias katalog
      `android-builtin-kotlin` (tidak ada lagi aplikasi plugin
      penanda di seluruh modul — Kotlin bawaan AGP 9 default).
- [x] Gerbang final #29: dispatch Emulator Smoke hijau — run
      `50594378727` success pada tree `9b558d30` (persis SHA
      `origin/main` saat dispatch; dispatch dari branch sesi yang
      dipin ke SHA main karena grup concurrency workflow-main
      membatalkan dispatch yang berjalan bersamaan dengan push
      paralel — dua attempt dispatch di ref main terverifikasi
      `cancelled` oleh pola itu, bukan kegagalan job).

## Lanjutan — Issue #276: anti-ABA CAS templat (D49)

- [x] Tombstone untuk semua id terhapus (legacy + CAS), revisi
      penghapusan dipertahankan; `deleteIfUnchanged` id hilang =
      Conflict tanpa tombstone; 4 tes regresi Room hijau.

## Lanjutan — Issue #283: token submisi klien chat (D50)

- [x] Amandemen treaty 0006 (PR #295): `ChatMessage.clientSubmissionId`
      + overload `send` bertoken ber-badan-default.
- [x] Implementasi produksi PLATFORM (PR ini): Room v6 kolom token,
      persist+echo, idempotensi (sessionId, token), bertahan saat
      batal; 5 tes chat + 1 tes migrasi hijau. Adopsi UI (korelasi
      eksak menggantikan heuristik #282) — issue pemilik diterbitkan.
