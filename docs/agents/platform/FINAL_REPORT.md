# FINAL REPORT — Agen Platform (Master Prompt 2)

Tanggal: 17 Desember 2026 · Branch sesi: `arena/841a93e6-ai-studio-sikikaaaa`
PR: #2 `[platform] Scaffold awal (B.3a) + implementasi platform penuh & CI APK`
— **MERGED** ke `main` (merge commit `c7962c4`), CI push-to-main hijau penuh,
skema Room ter-commit otomatis (`bd85e96`).

## Ringkasan eksekutif

Seluruh lingkup Agen Platform selesai dan terverifikasi dari GitHub Actions:
modul `:platform` mengimplementasikan seluruh kontrak B.5 (Room offline-first,
Keystore per-akun, Credential Manager One-Tap, Drive OAuth + sync dua arah,
chat streaming tahan-batal, Live audio/kamera, media/artefak/diagnostik),
modul `:app` merakitnya dengan Hilt di atas `RustCoreFactory` RUST sungguhan,
dan CI membuktikan APK debug (PR) maupun release+R8 (main) yang **hanya
berisi `lib/arm64-v8a/`**.

Karena scaffold RUST menang duluan (PR #5, Treaty B.3a), branch platform
di-rebase ke atas scaffold `main` dan katalog versi disatukan (union) —
keputusan D14. Satu-satunya sentuhan di luar wilayah platform adalah
`testImplementation(libs.junit)` pada `contract/build.gradle.kts` agar
`ContractCompileTest` ter-compile (aditif, bukan perubahan API B.5) dan
dicatat terbuka sebagai Issue #11 untuk RUST.

## Bukti CI (B.8.6 — sandbox tanpa JDK/Android SDK)

PR #2, head `1ec06c8` — semua hijau:

| Pemeriksaan | Hasil |
|---|---|
| `testDebugUnitTest` (semua modul, incl. bindings UniFFI + `.so` RUST) | ✅ |
| `lintDebug` | ✅ |
| `assembleDebug` + verifikasi arm64-only + artefak `app-debug.apk` | ✅ |
| Ownership Guard (label `scaffold`) | ✅ |
| Rust Core CI (workflow RUST di branch ini) | ✅ |

Push ke `main` (run `50086446762`): `assembleRelease` + verifikasi R8 ✅,
verifikasi arm64-only ✅, artefak `app-release.apk` ✅, langkah
`Commit Room schemas` ✅ → commit `bd85e96 [ci] Skema Room ter-generate`
berisi `platform/schemas/app.aistudio.mobile.platform.data.db.AiStudioDatabase/1.json`.
Rust Core CI di `main` ✅. Satu kegagalan sesaat tercatat: unduhan artefak
Robolectric dari Maven (flake jaringan, bukan kode) — rerun hijau.

## Kepatuhan Treaty (hasil audit)

- APK hanya `lib/arm64-v8a/`: `abiFilters` + `packaging.jniLibs.excludes` ABI
  lain di `:app`, struktur `jniLibs` dijaga `scripts/build-rust.sh` RUST
  (16 KB page alignment), CI menggagalkan build bila ABI lain muncul.
- Hanya API resmi Google (Gemini Developer API via Rust, Drive REST v3 via
  Rust, Credential Manager, AuthorizationClient). Nol scraping cookie/RPC
  tertutup; nol WebView sebagai UI (tidak ada `WebView` di kode).
- Nol `material-icons-extended` (grep bersih di seluruh modul).
- Zero secret leak: API key hanya di Keystore terenkripsi per-akun;
  `GOOGLE_WEB_CLIENT_ID` berantai dari property/`local.properties`/env,
  tidak pernah di Git (placeholder contoh di README adalah format contoh);
  `keystore.properties` masuk `.gitignore`.
- Izin runtime hanya saat fitur dipakai (mikrofon/kamera diperiksa di
  `start()`/`bindCameraPreview`; deklarasi manifest tetap ada sesuai
  kebutuhan sistem).
- Kepemilikan file B.2 dihormati: PR #2 hanya mengubah wilayah platform +
  label `scaffold` B.3a; `rust-core/**`, `rustbridge/**`, `ui/**`,
  `designsystem/**`, workflow agen lain tidak disentuh (scaffold RUST
  diambil apa adanya dari `main` saat rebase).
- Kontrak B.5 tidak diubah satu signature pun (amandemen hanya via B.6).

## Dua putaran audit diri (C.11)

**Putaran 1 — kepatuhan & kebocoran:** grep `material-icons-extended`,
`WebView`, pola secret (`AIza…`, `apps.googleusercontent.com` berisi nilai),
`TODO/FIXME` (bersih), `applicationId`/`namespace` root
(`app.aistudio.mobile`), cache CI (hanya `setup-gradle@v4` untuk Gradle +
`rust-cache` kondisional; `actions/cache` hanya untuk biner cargo-ndk),
diff PR per wilayah. Temuan: placeholder Client ID contoh di README
(aman, bukan secret), satu baris junit di `contract` (tercatat Issue #11).

**Putaran 2 — konsistensi & integrasi:** pengakuan jujur atas kegagalan yang
sempat tertutup pipeline `tee` tanpa `pipefail` (diagnostik kini memposting
error kompilasi/lint + suite tes gagal dari XML sebagai komentar PR),
verifikasi signature kontrak RUST di `main` cocok dengan pemakaian platform,
skema Room commit-back bekerja di push pertama, dokumentasi
(README/SETUP GCP) cocok dengan perilaku onboarding. Temuan lanjutan yang
sudah diperbaiki di sesi yang sama: package Google ID Credential Manager,
`ImageCapture` pengganti format JPEG `ImageAnalysis`, Hilt aggregating
task (D15), FileProvider milik `:platform`, dependensi WorkManager `:app`.

## Keputusan penting (indeks DECISIONS.md D1–D15)

D1 pin AGP 8.13 (AGP 9 terkoordinasi nanti) · D2 Hilt hanya di `:app` ·
D3 Keystore AES-GCM langsung · D4 codec Room Base64URL · D5
configuration-cache off · D9 `useInteractionsApi` berantai · D10 sync
library + salinan konflik · D11 Rust kondisional di CI · D12 release tanpa
secret = kunci debug khusus verifikasi R8 · D13 minSdk (direvisi D14) ·
D14 rebase ke scaffold RUST + katalog union + minSdk 28 · D15 Hilt
aggregating task dimatikan.

## Yang tersisa (bukan milik platform)

1. **Agen UI** — layar Compose penuh di atas `UiDependencies` (Issue #12,
   label `for:ui`). `AiStudioAppRoot` masih stub kosong; designsystem kosong.
2. **Agen RUST** — Issue #11: tinjau baris junit di `contract`; hindari
   eksekusi ganda `build-rust.sh` (usul `-PskipRustBuild`/up-to-date).
3. **Pemilik proyek** — `GOOGLE_WEB_CLIENT_ID` + SHA-1 (B-1) dan keystore
   release (B-2) mengikuti `README_SETUP_GCP.md`; tanpa itu aplikasi tetap
   ter-build dan onboarding menampilkan petunjuk.
4. Pemeliharaan terjadwal: migrasi AGP 9.5 + Gradle 9.6 terkoordinasi
   (kini Issue treaty #29, DECISIONS D20); tes instrumentasi terkunci
   blocker ABI (BLOCKERS B-7). Room 2.8.5 + CameraX 1.7.0 sudah selesai
   (PR #14, D16) — lihat Addendum di bawah.

## Cara memverifikasi ulang

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug   # PR-check setara
./gradlew assembleRelease                             # push ke main (R8)
# APK harus hanya berisi lib/arm64-v8a/:
unzip -l app/build/outputs/apk/release/app-release.apk | grep '\.so'
```

## Addendum pasca-laporan (17 Des 2026) — celah audit ditutup dengan bukti

Laporan di atas ditulis saat misi utama selesai (PR #2). Peninjauan ulang
terhadap master prompt Bagian C menemukan celah bukti yang kemudian
dikerjakan berurutan sampai tuntas — semuanya ter-merge dan terverifikasi
CI hijau di PR masing-masing:

- **PR #14 (D16)** — Room 2.8.5 + CameraX 1.7.0.
- **PR #19 (D17)** — build-cache aktif (`org.gradle.caching=true`, flag
  `--no-build-cache` dibuang). Percobaan configuration-cache gagal dengan
  bukti CI (`onlyIf { project.hasProperty }` di `rustbridge:76`) lalu
  di-revert sesuai bukti; RUST memperbaiki penghalangnya (Issue #22).
- **PR #24 (D18)** — configuration-cache **ON** setelah perbaikan RUST
  (PR #23/commit `613903f`); reuse terbukti (run lebih singkat).
- **PR #25** — job `secret-scan` (gitleaks seluruh riwayat, config di
  `docs/agents/platform/.gitleaks.toml`) hijau; ukuran APK kini tercatat
  di ringkasan job. Bukti ukuran dari artefak run `main` `50124408280`:
  `app-release-apk` = **3.859.601 bytes (3,68 MB)**, `room-schemas` terunggah.
- **PR #26 (D19)** — tes C.7 baru: `AppModuleGraphTest` (graf :app nyata
  via `AppModule.provideUiDependencies` + CoreGateway palsu) dan
  `DriveSync401RetryTest` (401 → refresh sekali → retry sekali, C.5.4).
  Pendekatan framework `@HiltAndroidTest` gagal KSP dua kali di CI dan
  diganti pendekatan langsung ini; langkah diagnostik workflow kini juga
  mencetak baris `Caused by:`.
- **PR #30 (D20, B-7)** — audit ulang folder workflow (C.8.3): tiga
  workflow tanpa tabrakan artefak, overlap Rust = desain D11; BACKLOG
  diterminalkan seluruhnya (RUST UniFFI selesai di `main`; UI diserahkan
  via Issue #12; AGP 9.5 → Issue treaty #29; instrumentasi → blocker ABI
  B-7 karena APK arm64-only tidak ter-install di emulator x86_64);
  bump `actions/checkout@v5` + `actions/setup-java@v5`.

**Dua putaran audit diri penuh (B.8.4)** menyertai addendum ini: (1)
kesehatan kode — tanpa TODO/placeholder/catch kosong/secret/WebView;
12 catch generik terverifikasi fallback disengaja dengan
`CancellationException` selalu dilempar ulang; (2) kepatuhan Treaty —
`contract/src/main` tak berubah sejak scaffold, DECISIONS D1–D20
berurutan, tak ada dependensi katalog mati. Staleness dokumentasi yang
ditemukan (versi Room/Gradle di RESEARCH.md, status pemeliharaan di
laporan ini) diperbaiki pada PR yang sama.

BUILD dan seluruh DoD C.11 kini terbukti di `main` (run push-to-main
hijau berulang termasuk `assembleRelease`+R8, secret-scan, dan ukuran
APK tercatat). Tersisa hanya hal-hal di luar wewenang platform:
B-1 (Client ID+SHA-1), B-2 (keystore, opsional), B-4 (layar UI, Issue
#12), B-6 (token AVAIL 7 hari), AGP 9.5 (Issue treaty #29), dan jalur
instrumentasi (B-7) — semuanya terdokumentasi dengan pemilik yang jelas.

## Addendum-2 (18 Des 2026) — koreksi atas instruksi pemilik proyek

Pemilik proyek menolak penutupan sesi sebelumnya sebagai prematur dan
memerintahkan "lanjutkan sesuai master prompt". Seluruh Bagian C
diaudit ulang terhadap repo; temuan berikut dikerjakan berurutan sampai
tuntas (masing-masing PR kecil, CI hijau, merge sendiri):

- **UI kini sungguhan.** Baris laporan utama yang menyebut
  "`AiStudioAppRoot` masih stub kosong; designsystem kosong" **tidak lagi
  berlaku**: agen UI me-merge layar Compose penuh (PR #20) dan gating
  kapabilitas + toggle Interactions (PR #45). Wiring `:app` tidak berubah
  (titik masuk tetap `AiStudioAppRoot(deps)`), dan konvergensi CI `main`
  (Android Build + Rust Core + UI checks) hijau.
- **Issue #16** (audit RUST): empat temuan integrasi CoreGateway
  diperbaiki + 7 tes regresi (PR #38).
- **Issue #9/#4** (RUST/UI): ownership-guard kini mendukung branch
  `arena/*` via prefix judul PR; `-PskipRustBuild` pada test/lint;
  `lib/riscv64/**` di excludes (PR #39).
- **Issue #32** (UI): amandemen treaty aditif 0001 — toggle Interactions
  per sesi + lima field kapabilitas `ModelInfo` — beserta persistensi
  Room v2 + migrasi + mapping request + tes (PR #41, DECISIONS D21);
  RUST mengisi nilai kapabilitas (PR #46, menutup Issue #42).
- **Issue #44** (UI): `interactionId` di-reset atomik saat mode
  Interactions atau model berubah (PR #49).
- **Issue #47** (UI): runtime Robolectric dipin offline via Gradle di
  `:platform`/`:app` — tes tidak lagi mengunduh `android-all` dari Maven
  Central saat berjalan (PR #50).
- **Celah C.5 yang ditemukan audit ulang:** refresh model berkala kini
  via `ModelRefreshWorker` (WorkManager) dan sesi Live menutup dirinya
  saat aplikasi masuk latar via `ProcessLifecycleOwner` (PR #43, D23);
  pencarian sesi diputuskan berbasis judul terindeks (D22).
- **Dokumentasi ketepatan versi:** RESEARCH.md diselaraskan ke katalog
  aktual; klarifikasi SHA-1 artefak CI (keystore runner ephemeral) di
  README_SETUP_GCP; daftar workflow lengkap di README.

**Bukti C.12.3 terkini** (run push `main` setelah PR #43):
https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50207478743
— artefak `app-release-apk` = **5.843.847 bytes (5,57 MB)** (tumbuh dari
3,68 MB era stub karena UI sungguhan + `.so` Rust nyata kini terakit),
`room-schemas` = 3.869 bytes (skema v2 ter-commit), daftar `.so` tetap
hanya `lib/arm64-v8a/`.

**Dua putaran audit diri sesi lanjutan:** putaran pertama menemukan
persis item-item di atas (tiga isu lintas-agen terbuka, dua celah C.5,
sejumlah staleness dokumentasi) — semuanya dikerjakan; putaran kedua
memverifikasi ulang kontrak (hanya berubah lewat amandemen aditif 0001),
katalog vs RESEARCH, dan keadaan akhir `main` sebelum penutupan ini.

Sisa di luar wewenang platform tidak berubah: B-1 (Client ID + SHA-1
pemilik proyek), B-2 (keystore release opsional), B-6 (token uji 7 hari),
AGP 9.5 treaty (Issue #29), instrumentasi emulator (blocker ABI B-7).

## Addendum-3 — audit lanjutan di atas `main` terkini (D24)

Sesi lanjutan menjalankan audit B.8.4 baru terhadap prompt Bagian C
kalimat-per-kalimat di atas `main` terkini. Satu celah cakupan
bukti ditemukan dan dikunci, disertai dua penguatan CI:

- **FileProvider (C.6) diverifikasi end-to-end dan dikunci tes** —
  `export()` dan `openInExternalBrowser()` pada
  `ArtifactRepositoryImpl` memakai `FileProvider.getUriForFile`.
  Deklarasi provider ternyata sudah ada dan benar di manifest
  library `:platform` (authority `${applicationId}.fileprovider`,
  `file_paths.xml` hanya `cacheDir/artifacts/` + `cacheDir/web/`),
  diwarisi `:app` lewat manifest merger. Temuan nyatanya adalah
  ketiadaan bukti: tidak ada tes yang menyentuh jalur ini.
  Ditambahkan `FileProviderManifestTest` di `:app` yang
  memverifikasi merged-manifest (provider + meta-data +
  `getUriForFile` ke `cacheDir/artifacts`). Deklarasi duplikat di
  manifest `:app` sempat ditambahkan lalu dibatalkan — CI
  membuktikan merger menolak meta-data `FILE_PROVIDER_PATHS` ganda
  (`processDebugMainManifest` gagal deterministik).
- **Keep `AiStudioDatabase_Impl`** ditambahkan ke proguard (Room
  memuat impl database lewat refleksi nama kelas; rule lama hanya
  menjaga kelas abstraknya).
- **Smoke-check R8 (C.4)** ditambahkan ke langkah verifikasi APK
  CI: dex wajib memuat marker `uniffi/aistudio_core/` dan
  `AiStudioDatabase_Impl`, tercatat di ringkasan job.
- Langkah CI "Diagnose assemble output" dibatasi `failure()`
  (hemat kuota per audit C.8.3); log diagnostiknya tetap dikonsumsi
  langkah komentar diagnostik saat build gagal.

Seluruh perbaikan berada di wilayah platform (`app/**`, `proguard/**`,
workflow `android-build.yml`, dokumen platform) dan diverifikasi
oleh CI pada PR yang memuat addendum ini. Tidak ada perubahan
kontrak; tidak ada temuan lain pada putaran audit ini (pencarian
sesi UI terkonfirmasi berbasis judul sesuai D22, `SyncWorker`
terjadwal dari `MainActivity`, backlog kosong, CI `main` hijau).

## Addendum-4 — reset state akun saat ganti/keluar (C.5.1, D25)

Audit sesi berikutnya menemukan celah isolasi antar-akun:
`AccountRepositoryImpl.switchTo` hanya membalik flag akun aktif
dan `signOut` menghapus data, tanpa membatalkan stream chat yang
sedang berjalan atau sesi Live aktif milik akun lama. Stream/sesi
akun sebelumnya dengan demikian terus berjalan di bawah akun baru
(panggilan API atas nama akun lama; mikrofon/kamera tetap terbuka),
melanggar mandat C.5.1 "`switchTo` mereset seluruh state yang
bergantung akun dengan bersih".

Perbaikan (wilayah platform saja, tanpa perubahan kontrak):

- Hook `onAccountStateReset` pada `AccountRepositoryImpl`,
  dipanggil sebelum perpindahan akun dan sebelum penghapusan data
  saat keluar akun.
- `PlatformFactory` memasang hook ke
  `ChatRepositoryImpl.cancelAllActiveStreams()` (baru: cancel +
  join semua job aktif; parsial tetap disimpan jalur
  `CancellationException` yang sudah ada, join mencegah baris
  "terlahir kembali" pasca-signOut) dan
  `LiveRepositoryImpl.closeSession()`.
- Tes regresi baru dengan model palsu `fake-slow`:
  `accountSwitch_cancelsActiveStreamPreservesPartialAndClosesLive`
  dan `signOut_cancelsActiveStreamAndLeavesNoResurrectedRows`.
- Dependensi `androidx.work.runtime.ktx` yang tak terpakai di
  `:platform` dihapus (B.8.7).

Area lain yang diverifikasi bersih pada putaran ini: penanganan
pembatalan `linkDrive` (pesan Indonesia yang ramah), throttle JPEG
kamera Live (~400 ms via `ImageCapture`), antrean `SyncQueue`
benar-benar diproses `sync()`, kelengkapan `DiagnosticsRepository`
(C.5.12), dan konsistensi kontrak dengan platform sesudah RUST
#61/#67 (build `main` hijau pada tree tersebut). Pencarian sesi UI
terkonfirmasi tetap berbasis judul sesuai D22.

## Addendum-5 — Mode drive.file berhenti anggun pada sync() (D26)

Audit sesi berikutnya menemukan `LibraryRepositoryImpl.doSync()`
tidak pernah memeriksa mode scope akun: pada mode
`DRIVE_FILE_ONLY` ia tetap mencoba menemukan/menyinkron folder
"Google AI Studio" milik web yang secara desain tidak terlihat
oleh scope `drive.file`, menghasilkan pesan error menyesatkan dan
panggilan Drive percuma berulang (termasuk dari `SyncWorker`
harian). Padahal C.5.1 menetapkan mode ini berfallback ke
impor/ekspor JSON manual.

Perbaikan (wilayah platform saja, tanpa perubahan kontrak):
`doSync()` kini membaca `driveScopeMode` akun aktif dan, bila
`DRIVE_FILE_ONLY`, berhenti sebelum panggilan Drive apa pun
dengan pesan Indonesia pengarah ke JSON manual (via `syncState`
yang sudah ada). Baris `SyncQueue` tidak dihapus — diproses
normal bila pengguna menautkan ulang dengan scope penuh. Tes
regresi `driveFileOnlySync_skipsRemoteAndStatesManualFallback`
membuktikan nol panggilan remote; jalur `FULL_DRIVE` tak berubah.
Komentar SPI ditambahkan pada dependensi `camera-camera2` di
build `:platform` (runtime wajib CameraX meski tanpa impor).

Area lain yang diverifikasi bersih putaran ini: daftar `paths:`
trigger CI lengkap sesuai C.8.1 untuk push maupun
pull_request; ekspor ZIP artefak memang teruji
(`PlatformRepositoriesTest`); penolakan izin kamera pada Live
berdegenerasi anggun (bind preview dilewati, sesi audio jalan);
`room-ktx` terpakai (`withTransaction` di chat/model). Fokus audio
saat panggilan telepon masuk: tidak ditangani eksplisit —
Android merutekan audio menjauh dari AudioRecord/AudioTrack
selama panggilan dan sesi Live sudah ditutup deterministik saat
aplikasi latar (D23), sehingga degradasi saat interupsi lewat
latar-tertutup sudah ter-cover; penanganan eksplisit per perubahan fokus
dinilai tak sebanding risikonya untuk hasil saat ini.

## Addendum-6 — activateAccount bersama; delete ter-scope akun; DataStore korup → default (D27)

Audit sesi berikutnya memperluas keluarga temuan isolasi D25 ke
jalur-jalur transisi akun lain dan menemukan tiga celah:

- **`signIn` melewati reset akun**: peralihan akun lewat
  Credential Manager mengganti akun aktif tanpa memanggil hook
  D25 — stream/Live akun lama tetap berjalan. Kini `switchTo` dan
  `signIn` berbagi helper `activateAccount(...)`: reset state
  hanya bila akun aktif berubah, sehingga masuk ulang ke akun
  yang sama tidak mengganggu stream yang sedang berjalan.
- **Penghapusan tak ter-scope**: `TemplateDao.deleteById` dan
  `deleteSession` menghapus berdasarkan id lintas-akun. Kini
  `deleteForAccountAndId(accountId, id)` (query lama dihapus dari
  DAO) dan `deleteSession` menolak no-op untuk sesi bukan milik
  akun aktif — sesuai mandat C.5.3 bahwa semua query terisolasi
  per akun, termasuk jalur destruktif.
- **DataStore korup menghentikan UI**: `Preferences.ui` kini
  membungkus `.catch` — `IOException`/korupsi jatuh ke
  `emptyPreferences()` (default) mengikuti pola resmi DataStore.
  Keterbatasan yang diterima dan dicatat di D27: penulisan setelah
  korup tetap gagal sampai restart proses; jalur baca yang
  diandalkan UI itulah yang dilindungi.

Sekalian: dependensi tes `androidx.test.ext:junit` dihapus dari
`:platform` (tak ada impor maupun source set `androidTest`).
Empat tes regresi baru: `switchToSameAccount_keepsActiveStreamRunning`,
`templateDelete_scopedToActiveAccount`,
`deleteSession_otherAccountSessionUntouched`,
`preferencesCorruptFile_fallsBackToDefaults`.

Area lain yang terverifikasi bersih putaran ini: seluruh Flow
per-akun (`sessions`, `models`, `templates`) reaktif terhadap
ganti akun via `observeActive().flatMapLatest`;
`SecureStore.clearAccount` menghapus seluruh berkas prefs akun
secara sinkron (`commit()`); semua cabang kegagalan `signIn`
berpesan Indonesia yang ramah; `paths:` workflow `ui-checks`
lengkap termasuk `contract/**` sehingga tidak ada temuan yang
perlu dieskalasikan ke Agen UI.

## Addendum-7 — Aliran Live selesai dari server menutup sesi lokal (D28)

Audit sesi berikutnya (master prompt yang dilampirkan pemilik
terverifikasi identik dengan salinan repo — tidak ada amandemen
baru) membaca internal `LiveSession` dan menemukan lubang siklus
hidup: bila aliran `coreChannel.events` selesai tanpa
`LiveEvent.Failed` (server mengakhiri sesi, mis. kedaluwarsa),
sesi lokal tidak menutup diri — mikrofon dan kamera terus
berjalan mengirim audio/frame ke kanal yang sudah mati dan UI
tidak pernah diberi tahu. Aliran `FakeLiveChannel` yang selalu
selesai-segera selama ini menyembunyikan perilaku itu dari
seluruh tes Live.

Perbaikan (wilayah platform saja, tanpa perubahan kontrak):
pengumpul events di `begin()` kini dalam `try/finally` — pada
penyelesaian alami yang bukan dari penutupan lokal, sesi
memancarkan `LiveEvent.Failed("Sesi Live berakhir.")` ke UI lalu
memanggil `close()` yang sudah teruji (mikrofon/AEC/NS/playback/
kamera/observer/kanal inti dilepas; penjaga `closed` mencegah
Failed ganda). `FakeLiveChannel` diselaraskan: aliran terbuka
secara default seperti kanal inti sungguhan, dengan mode opt-in
`liveEventsCompleteImmediately` di `FakeCoreGateway` untuk
meniru akhir sesi dari server. Tes regresi baru:
`liveSession_closesWhenCoreStreamCompletes`.

Area lain yang terverifikasi bersih putaran ini: `CODEOWNERS`
cocok persis tabel kepemilikan B.2 (ditambah `.gitignore` dan
`gradle.properties` milik platform); `MarkdownServiceImpl`
delegasi murni sesuai C.5.13; `MediaRepository.generate` memakai
auth akun aktif; loop perekaman/pemutaran `LiveSession` terikat
flag `closed` dan scope yang dibatalkan oleh `close()`.

## Addendum-8 — Treaty 0002 sisi platform: supportsLive lewat cache Room (D29)

Amandemen treaty 0002 (PR #151) menambah `ModelInfo.supportsLive`
pada kontrak dan menugaskan implementasi platformnya secara
eksplisit. Audit mendapati field itu belum terpetakan di mana
pun di platform (selalu `false` dari default kontrak).

Perbaikan (wilayah platform saja): kolom `supportsLive` pada
`ModelEntity`/`model_cache` dengan versi Room naik ke 3 dan
`MIGRATION_2_3` (default 0, pola sama dengan kolom kapabilitas
v2); `ModelRepositoryImpl` memetakan dua arah sehingga nilai
bertahan lintas proses di cache per akun; `FakeCoreGateway`
menambah model `fake-live` (`supportsLive=true`, `isMedia=true`
mengikuti klasifikasi inti). Tes diperluas:
`modelCapabilities_cachedPerAccountAndExposed` kini juga
memverifikasi round-trip cache lewat instance repository baru,
dan `RoomMigrationTest.migration2to3_*` membuktikan migrasi
v2→v3 mempertahankan baris lama dengan default 0. Berkas skema
`3.json` dihasilkan KSP di CI dan di-commit langkah workflow
pada push ke `main` (preseden `2.json`).

Sisi RUST (`FfiModelInfo.supports_live`, `classify_model`,
`Mappers.kt` di rustbridge) adalah tindak lanjut PR rust
berikutnya menurut amandemen; sampai itu mendarat platform
meneruskan `false` — perilaku eksisting tidak berubah — dan
setelahnya nilai asli mengalir tanpa perubahan kode platform.

## Addendum-9 — Issue #97: exportJson ter-scope akun aktif (D30)

Audit atas issue dari pemilik sendiri menemukan
`LibraryRepositoryImpl.exportJson` mengekspor sesi berdasar ID
tanpa memeriksa akun aktif (berbeda dengan `importJson` yang
selalu berjangkar ke akun aktif) — ID sesi akun lokal lain
dapat tereksport.

Perbaikan (wilayah platform saja, tanpa perubahan kontrak):
`exportJson` kini wajib memiliki akun aktif dan sesi harus
miliknya — pola yang sama dengan `deleteSession` (D27). Sesi
akun lain ditolak dengan pesan identik "Sesi tidak ditemukan."
sehingga tidak ada oracle keberadaan. Tes regresi:
`exportJson_scopedToActiveAccount` (termasuk setelah ganti
akun) dan `exportJson_withoutActiveAccount_throws`; jalur
bahagia tetap ter-cover tes round-trip Drive yang ada.

## Addendum-10 — Issue #93: kegagalan browser artefak dipropagasi (D31)

`ArtifactRepositoryImpl.openInExternalBrowser` menangkap semua
`Exception` dan kembali normal: browser hilang, penolakan
keamanan, galat FileProvider/I/O semuanya dilaporkan sebagai
sukses dan UI tidak dapat memberi umpan balik (padahal UI
sudah menangkap exception untuk menampilkan kegagalan).

Perbaikan (wilayah platform saja): kegagalan persiapan berkas
pratinjau → `CoreError.Internal` generik; ketiadaan penangan
diperiksa eksplisit lewat `resolveActivity` sebelum
`startActivity` (dan `ActivityNotFoundException` tetap
ditangkap bila penangan hilang di tengah jalan);
`SecurityException` dibungkus pesan generik setara. Pesan
tidak memuat path berkas maupun konten HTML. Alur konfirmasi
eksplisit dan grant URI baca (`FLAG_GRANT_READ_URI_PERMISSION`)
tidak berubah; tanda tangan kontrak tetap `Unit`. Tes: jalur
sukses mendaftarkan penangan tiruan Robolectric, tes baru
`openInExternalBrowser_withoutHandler_throwsSafeError`.

## Addendum-11 — Issue #130: cleanup MediaStore pada kegagalan simpan (D32)

Inspeksi `saveViaMediaStore` menemukan tiga lubang: stream
null atau tulis/tutup gagal setelah baris `IS_PENDING=1`
disisipkan → baris yatim tertinggal di galeri; hasil
`update()` penerbitan diabaikan → gagal terbit dilaporkan
sukses. Jalur berkas eksternal API 26–28 serupa: berkas
parsial tertinggal saat tulis gagal.

Perbaikan (wilayah platform saja): penulisan+penerbitan
dibungkus try/catch yang menghapus baris yang baru disisipkan
pada kegagalan apa pun (termasuk pembatalan) lalu melempar
ulang; `update` wajib mengembalikan tepat 1. Helper internal
`writeBytesDeletingOnFailure` memberi semantik yang sama untuk
jalur berkas eksternal. Tes deterministik dengan
`ContentProvider` palsu terregister untuk authority `media`:
sukses (pending → terbit, tanpa delete), buka stream gagal
(FileNotFoundException dari provider), tulis gagal
(`/dev/full` → ENOSPC), dan update=0 — masing-masing
memverifikasi baris terhapus; kegagalan `close()` stream jatuh
pada catch yang sama dengan kegagalan tulis. Tanpa perubahan
kontrak.

## Addendum-12 — Issue #147: semantik templat bawaan (D33)

Audit sesi ini atas issue terbuka platform menemukan cacat
semantik templat bawaan yang masih hidup di `main`: daftar
templat memancarkan `(BUILTINS + user).distinctBy { id }`
sehingga edit atas templat bawaan (UI mempertahankan id asli)
tersembunyi di balik versi bawaan yang tak berubah, dan
penghapusan bawaan tidak bertahan karena bawaan tidak punya
baris Room untuk dihapus. Selain itu `TemplateEntity`
berkunci utama global `id` dengan upsert REPLACE — dua akun
yang menyimpan templat ber-id sama saling menimpa baris,
melanggar isolasi per akun (C.5.1/C.5.3).

Perbaikan (platform saja, tanpa perubahan kontrak; UI tidak
perlu berubah): semantik **override per akun** — baris pengguna
ber-id sama dengan bawaan menaungi bawaan di akun itu, dan
`save` menghapus penanda hapusnya; **tombstone per akun** pada
tabel baru `template_tombstones` membuat hapus bawaan bertahan;
dan **PK komposit `(id, accountId)`** (Room v4, `MIGRATION_3_4`
membuat ulang tabel `templates` dengan salinan baris utuh)
menutup penimpaan lintas akun secara struktural. `signOut`
ikut membersihkan tombstone akun. Enam tes repository baru
(edit menaungi, hapus per akun, edit-lalu-hapus, bangkit
setelah hapus, id sama lintas akun, signOut bersih) plus tes
migrasi v3→v4 di `RoomMigrationTest`.

Pada putaran yang sama terverifikasi treaty amandemen 0002
(`ModelInfo.supportsLive`, D29) sudah terpasang penuh di
`main` — kontrak, inti Rust, pemetaan rustbridge, cache Room
v3, mapping platform, fake, dan konsumsi UI — sehingga sesi
ini tidak mengubahnya.

## Addendum-13 — Issue #165: artefak ter-scope akun aktif (D34)

Audit lanjutan atas issue terbuka platform menemukan
`ArtifactRepositoryImpl` membaca dan mengekspor artefak hanya
berdasarkan `sessionId` tanpa `AuthProvider`, meski
`ArtifactEntity` memiliki `accountId` — id sesi lama atau milik
akun lain yang sampai ke repository akan membaca/mengekspor
artefak akun tersebut; guard navigasi UI bukan pemeriksaan
otorisasi repository.

Perbaikan mengikuti pola guard yang sudah mapan (D27/D30):
repository menerima `AuthProvider`; `artifactsOf` mengikuti
akun aktif lewat `flatMapLatest` atas aliran akun aktif
(kosong tanpa akun) ke query DAO baru session+akun (query
session-only lama dihapus tanpa pemakai); `export` menolak
tanpa akun aktif dan menolak sesi tak dikenal atau milik akun
lain dengan pesan identik "Sesi tidak ditemukan.". Sekaligus
siklus hidup ZIP diperketat sesuai permintaan issue: berkas
ditulis ke `.tmp` lalu diganti-atomik ke nama final (fallback
salin+tindih; `.tmp` dibersihkan saat gagal) sehingga kegagalan
tulis tidak meninggalkan arsip parsial, nama berkas
mensterilkan `sessionId`, dan pergantian akun selama penulisan
divalidasi ulang sebelum URI diserahkan (ZIP dihapus + ditolak
bila akun berubah). Tujuh tes baru mencakup akun pemilik, akun
lain, tanpa akun, sesi usang/tak dikenal, pergantian akun
selama observasi, dan ketiadaan sisa `.tmp`.

## Addendum-14 — Issue #107: close Live berbatas & startup batal bersih (D35)

Inspeksi UI menemukan dua celah pembatalan pada siklus hidup
Live: `start()` dapat gagal/batal setelah kanal inti diperoleh
tetapi sebelum dikembalikan — menyisakan kanal tanpa pemilik
yang dapat menutupnya — dan `LiveSession.close()` memanggil
penutupan transport dalam `NonCancellable` sebelum membatalkan
scope, sehingga transport yang tidak pernah kembali menahan
close() selamanya dan menunda pembatalan seluruh worker.

Perbaikan: bagian pasca-akuisisi `start()` dibungkus
try/catch yang membersihkan sesi (bidang `session` + `close()`
dalam `NonCancellable`) pada kegagalan apa pun termasuk
pembatalan, lalu meneruskan kegagalan apa adanya. Penutupan
transport kini berbatas 3 detik: close inti berjalan sebagai
job IO terpisah dan pemanggil menunggunya dengan `join()`
berbatas — join dapat ditinggalkan timeout meski transport
memblokir thread-nya sendiri dan mengabaikan cancellation
(thread yang macet ditinggalkan, bukan ditunggu; timeout yang
dibungkus langsung pada panggilan pemblokir terbukti tetap
menunggu blok selesai) — dan `scope.cancel()`
berada di `finally` agar worker berhenti pada semua jalur.
Urutan warisan Issue #16.4 dipertahankan. Tes regresi mencakup
close yang tertunda kooperatif 60 detik, close yang memblokir
thread 30 detik, dan pembatalan di tengah `liveConnect`
(kanal yang sudah dibuat tertutup; start berikutnya normal),
didukung kait deterministik pada `FakeCoreGateway`.

## Addendum-15 — Treaty 0003: delegasi aktivitas manual Live (D36, Issue #176)

Amandemen treaty 0003 menambahkan opt-in
`LiveConfig.manualActivityDetection` serta
`supportsManualActivity` dan `beginActivity()`/`endActivity()`
pada `LiveChannel` (default kontrak: kapabilitas `false`,
sinyal ditolak `BadRequest`). Sisi rustbridge sudah
melengkapinya — pemetaan config ke FFI, properti kapabilitas
dari UniFFI, dan delegasi berpenjaga closed — tetapi wrapper
platform `LiveSession` tidak men-override satu pun anggota itu,
sehingga seluruh sesi Live dari repository selalu tampak tidak
mendukung dan selalu menolak sinyal dari lapisan platform.

Sesi ini melengkapinya dari sisi platform: `LiveSession`
mendelegasikan ketiganya ke kanal inti dengan penjaga `closed`
yang sama seperti `send*` (no-op setelah tutup), penolakan
inti terpropagasi apa adanya, dan `FakeLiveChannel`
mengimplementasikan semantik yang sama — sinyal tercatat per
panggilan bila opt-in aktif, `BadRequest` bila tidak, dengan
kapabilitas yang dapat diatur tes. Empat tes baru (dua delegasi
repository termasuk no-op pasca-tutup, dua perilaku fake)
mengunci semantiknya.

## Addendum-16 — Issue #90: createSession atomik terhadap pembatalan (D37)

Urutan UI menerapkan templat — `createSession`, lalu
`updateSession`, lalu `saveDraft` — memiliki jendela yang tidak
dapat dibersihkan UI: pembatalan setelah repository menulis
baris sesi tetapi sebelum ID sempat kembali meninggalkan sesi
yatim yang tidak dapat diidentifikasi untuk dihapus.
Implementasi lama memang menulis baris sesi dan antrean sync
sebagai dua operasi suspend terpisah tanpa penjaga pembatalan.

Dua opsi yang diajukan issue (operasi atomik
create-with-template/draft, atau id dari pemanggil) sama-sama
menuntut perubahan kontrak treaty — tidak proporsional karena
UI sudah menangani kegagalan setelah ID diterima (PR #88).
Dipilih jaminan atomisitas di repository tanpa perubahan
kontrak: upsert sesi dan enqueue sync kini berjalan dalam satu
transaksi Room dengan `ensureActive()` setelah penulisan
terakhir di dalamnya, sehingga pembatalan pada titik mana pun
— termasuk tepat setelah upsert — menggugurkan transaksi
secara utuh (rollback) dan meneruskan pembatalan apa adanya:
tidak ada sesi maupun operasi sync yang tertinggal, dan tidak
ada sesi milik akun lain yang tersentuh. Tes regresi mencakup
pembatalan di tengah pembuatan (async dibatalkan sebelum selesai) dan
coroutine yang telah batal sebelum panggilan, keduanya
memastikan nol sesi dan nol antrean tertinggal.

## Addendum-17 — Issue #182: atomisitas operasi templat (D38)

Inspeksi UI atas #181 menemukan operasi multi-tulis templat belum
atomik: `delete` menghapus override lalu menulis tombstone sebagai dua
operasi DAO terpisah, dan `save` meng-upsert lalu menghapus tombstone
secara terpisah — batal/gagal/proses mati di antaranya dapat membuat
bawaan asli muncul kembali padahal UI menerima error, dan pengamat Flow
dapat sempat melihat keadaan setengah. Kini `save` dan `delete` templat
berjalan dalam satu transaksi Room dengan `ensureActive()` di dalamnya
(pola D37), sehingga kegagalan pada titik mana pun menggugurkan seluruh
operasi: tidak ada override hilang tanpa tombstone, tidak ada tombstone
terhapus tanpa override pengganti, dan tidak ada emisi setengah yang
terlihat. Kelas atomisitas yang sama ditutup untuk penghapusan data akun
saat `signOut` (seluruh wipe data akun dalam satu transaksi; reset state
dan SecureStore tetap di luar seperti disyaratkan D25) dan untuk
`activateAccount`. Delapan tes regresi baru mencakup pembatalan sebelum
dan di tengah `save`/`delete`, observasi emisi yang tidak pernah
mengekspos bawaan asli setelah edit/hapus, interleaving operasi antar
akun, dan `signOut` yang batal meninggalkan data akun utuh.

## Addendum-18 — Audit B.8.4 putaran 1: atomisitas chat/pustaka + isolasi sesi (D39)

Putaran audit penuh pertama atas `main` terkini menemukan kelas
atomisitas yang sama dengan #90/#182 masih terbuka di repository chat
dan pustaka, dan menutupnya dengan pola yang sama (satu transaksi Room
+ `ensureActive()`): `deleteSession` (sebelumnya lima penulisan
terpisah — batal di tengah bisa meninggalkan sesi zombie atau op delete
yatim yang menghapus berkas remote untuk sesi yang masih ada),
pemotongan riwayat pada `regenerate`/`editAndRerun` beserta artefak dan
reset interactionId, pasangan upsert+enqueue pada `updateSession`
(sekaligus mengoreksi catatan D37), serta impor/penimpaan/salinan
konflik pada pustaka (sesi + seluruh pesannya per transaksi; jaringan
tetap di luar transaksi). Putaran yang sama juga melengkapi isolasi
C.5.3 yang setara dengan D30/D34 untuk permukaan sesi: `messages()`
ter-scope akun aktif, generasi menolak sesi akun lain sebagai tidak
ditemukan sebelum penulisan apa pun, dan draf/hitung-token/pembaruan
memperlakukan sesi akun lain sebagai tidak ada. Satu metode DAO mati
(`deleteFrom`) dihapus dan satu jendela penelanan pembatalan pada
`doSync` diperbaiki. Tiga belas tes regresi baru mencakup pembatalan
pra-jalan dan di tengah untuk semua operasi di atas serta keseluruhan
isolasi kepemilikan sesi. Sapuan lain putaran ini bersih: tanpa
TODO/stub/WebView, semua catch generik dan runCatching terverifikasi
aman terhadap CancellationException, indeks Room dan diagnostik lengkap.

## Addendum-19 — Audit B.8.4 putaran 2: higiene workflow & katalog (D40)

Putaran audit kedua (Treaty/dokumen/CI) atas `main` hasil D39 bersih
pada hal-hal substantif: kontrak tak berubah sejak treaty 0003,
DECISIONS berurutan D1–D39, versi riset cocok katalog aktual, workflow
CI memenuhi C.8.1/B.7, kepemilikan path cocok Treaty B.2, dan kedua
README lengkap per C.9. Dua temuan higiene minor diperbaiki: langkah
diagnostik `always()` di workflow dikembalikan ke `failure()` sesuai
maksud D24 (menghemat dua invokasi Gradle per run), dan dua entri
katalog tak terpakai (`androidx-compose-ui`, `androidx-junit`) dihapus
setelah pemindaian seluruh skrip build membuktikan tak ada pemakainya.
Putaran 1 dan 2 masing-masing menghasilkan temuan yang kini sudah
dikerjakan; sesuai protokol B.8.4, dua putaran bersih berturut-turut
tetap wajib sebelum penutupan — dihitung ulang dari putaran berikutnya.

## Addendum-20 — Audit B.8.4 putaran 3: dua helper mati (D41)

Putaran audit ketiga menyapu sudut yang belum disentuh dua putaran
sebelumnya dan hampir seluruhnya bersih: satu-satunya metode default
kontrak adalah `beginActivity`/`endActivity` treaty 0003 yang sudah
dioverride platform; codec Room menjangkau seluruh field kelas kontrak
dengan tes round-trip; seluruh pesan error berbahasa Indonesia; tidak
ada logging dan tidak ada pola rahasia di kode produksi; aturan backup
tertutup total; rantai migrasi Room 1→2→3→4 lengkap. Temuan tunggal:
dua helper tanpa pemanggil di seluruh repositori — `AuthProvider.
activeAuth()` dan `AccountRepositoryImpl.webClientId()` — dihapus.
`PlatformFactory.setOnboardingWebClientId` dipertahankan sebagai
permukaan API onboarding untuk UI (C.2.3). Karena putaran ini masih
menghasilkan temuan (sekecil apa pun), hitungan dua putaran bersih
berturut-turut dimulai lagi dari putaran berikutnya.

## Addendum-21 — Audit B.8.4 putaran 4: dua impor tak terpakai (D42)

Putaran audit keempat memetakan seluruh butir C.7 ke tes nyata —
semuanya terpetakan, termasuk ketiga migrasi Room dan retry 401
sinkron — dan menyapu higienitas threading (tanpa `GlobalScope`,
tanpa `!!`, tanpa blocking di main) serta impor tak terpakai di
seluruh kode utama dan tes. Temuan akhir hanya dua impor tak
terpakai (`flow.StateFlow` di pustaka, `flow.flow` di Live) yang kini
dihapus; sapuan yang sama pada kode tes menemukan nol kandidat.
Dengan temuan sekecil ini sekalipun, protokol B.8.4 tetap menuntut
dua putaran bersih berturut-turut: hitungan dimulai dari putaran
berikutnya, dan kelas impor-tak-terpakai kini tertutup terverifikasi.

## Addendum-22 — Audit B.8.4 putaran 5–6 bersih; konvergensi akhir (D43)

Putaran 5 menyapu kepemilikan resource dan konkurensi (stream selalu
tertutup, scope coroutine berumur proses hanya pada repository Live,
jembatan AuthorizationClient tanpa tangkapan Activity, worker
ber-constraint jaringan) dan putaran 6 membaca berkas yang belum
tersentuh putaran sebelumnya (`AppModule`, `AiStudioApplication`,
`MarkdownServiceImpl`, `PreferencesRepositoryImpl`) lalu mengulang
sapuan nol (TODO, impor, fungsi mati). **Kedua putaran tanpa temuan**
— syarat dua putaran bersih berturut-turut B.8.4 terpenuhi atas
`main` `b6d38c7`, dan rangkaian audit sesi ini resmi ditutup setelah
enam putaran (empat menghasilkan temuan D39–D42 yang sudah dikerjakan
dan ter-merge dengan CI hijau; dua terakhir bersih).

Konvergensi akhir (B.8.10) pada `main` terkini: Android Build hijau
(run `50434144216` @`b6d38c7`, artefak `app-release-apk` 5.902.512
bytes, `.so` hanya `lib/arm64-v8a/`), Rust Core CI hijau, UI checks
hijau. Tidak ada issue terbuka milik platform: #176 selesai di sisi
platform (D36) dan menunggu UI, #29 treaty AGP 9.5 terjadwal,
#12/#17/#141 milik UI. Definition of Done platform (C.11) terpenuhi
dengan bukti CI, artefak, dan enam putaran audit terdokumentasi;
blocker yang tersisa bersifat eksternal (kredensial pemilik proyek
dan ABI emulator) sebagaimana tercatat di BLOCKERS.md.

## Addendum-23 — Issue #204: UPDATE kolom untuk penulisan sesi parsial (D44)

`saveDraft` tidak lagi membaca snapshot entitas lalu meng-upsert
seluruh baris: kini satu `UPDATE chat_sessions SET draft` yang
ter-scope akun aktif dan id sesi, sehingga draf tidak dapat menimpa
perubahan sesi bersamaan (judul/model/interactionId/status sync) dan
sesi yang sudah dihapus pemiliknya tidak dapat terhidupkan kembali —
keduanya risiko nyata pada pola REPLACE lama. Kelas perbaikan yang
sama diterapkan pada `clearInteractionId` dan pada upsert hasil
generasi di `finalizeSession` (kini `updateAfterGeneration` yang hanya
menulis kolom hasil generasi), sehingga draf yang disimpan UI selama
stream berjalan tidak lagi tertimpa snapshot `latest`. Empat tes
regresi baru mencakup pelestarian judul saat draf disimpan, sesi yang
dihapus pemiliknya tidak terhidupkan kembali, pembatalan pra-jalan, dan draf yang
selamat melewati finalisasi stream dengan judul otomatis tetap
terbentuk.

## Addendum-24 — B-7: smoke emulator via dispatch (D45)

Ruang kemungkinan dipetakan secara empiris oleh enam dispatch
percobaan sebelum jalur yang benar ditemukan. Runner macOS
(`macos-14` pensiun; `macos-latest`/macOS 26 dan `macos-15`) menolak
boot arm64 dengan `HVF error: HV_UNSUPPORTED` dari log boot emulator
sendiri — nested virtualization tidak tersedia di host GitHub per
Desember 2026. Boot-wait action emulator-runner timeout tanpa
visibilitas; emulator 37.x juga menolak flag lama
`-no-boot-animation`; shell default GitHub (`bash -e`) sempat
mematikan skrip manual pada kegagalan pertama. Jalur terbukti: job
`emulator-smoke` (hanya `workflow_dispatch`) di `ubuntu-latest` —
`chmod 666 /dev/kvm` (accel-check: "KVM version 12 is installed and
usable"), emulator dikelola manual dalam skrip dengan tunggu
berbatas dan telemetri anotasi per tahap — menjalankan image
`x86_64` API 35 `google_apis` yang menyertakan native bridge
(`libndk_translation.so`, `abilist=x86_64,arm64-v8a`), sehingga APK
arm64-only terpasang dan `libaistudio_core.so` termuat lewat
terjemahan ARM. Run bukti `50537814941` **success**: boot_completed
dalam 6 iterasi (~60 dtk), cold start `am start -W` TotalTime
5429 ms (angka emulator KVM+terjemahan, bukan angka perangkat),
proses hidup, dan `MainActivitySmokeTest` hijau via
`connectedDebugAndroidTest` — pertama kalinya jalur produksi penuh
(Hilt di `AiStudioApplication` → `RustCoreFactory.create` → Room →
compose root) tereksekusi di runtime Android nyata. Job build PR
kini juga mengompilasi `assembleDebugAndroidTest` agar regresi
kompilasi tes instrumentasi tertangkap di CI biasa, dengan error
`e:` tampil di komentar diagnostik PR. Artefak
`emulator-smoke-evidence` memuat log boot, logcat, dan laporan
instrumentasi. B-7 kini menyisakan hanya perangkat fisik
(infrastruktur pemilik); bukti login/sync akun nyata tetap B-1/B-6.

## Addendum-25 — Migrasi AGP 9.5.3 + Gradle 9.6.0 sisi platform (D46, Issue #29)

Versi target terverifikasi dari dokumentasi resmi: AGP 9.5.x
membutuhkan Gradle ≥ 9.6.0 (default 9.6.0), Build Tools 36.0.0,
JDK 17, NDK default 28.2.13676358 — semuanya telah dipakai CI; API
maks. didukung AGP 9.5 adalah 37 (compileSdk 36 tetap valid).
Migrasi penuh ke built-in Kotlin menuntut penghapusan plugin
`org.jetbrains.kotlin.android` dari keenam build script modul,
termasuk wilayah RUST/UI (Treaty B.2), sehingga platform memakai
jalur opt-out resmi AGP 9 di `gradle.properties` (milik platform):
`android.builtInKotlin=false` + `android.newDsl=false` untuk
kompatibilitas plugin Kotlin 2.2.20, plus
`android.sourceset.disallowProvider=false` karena
`rustbridge/build.gradle.kts:25` masih menambahkan Provider ke
Android SourceSet API (pesan error AGP 9 sendiri menamai opt-out
ini). Hasil: seluruh pipeline CI hijau di stack baru (attempt-2
rerun; kegagalan pertamanya 429 sesaat Maven Central) — tes unit
semua modul, lint, assembleDebug/Release, smoke R8, verifikasi APK
arm64-only, configuration-cache, buildRust. Sisa pekerjaan treaty
(mencabut opt-out setelah migrasi built-in Kotlin per modul +
`kotlinOptions` -> `compilerOptions` + penilaian ulang
`enableAggregatingTask` Hilt D15) dirinci sebagai request treaty
`docs/agents/platform/TREATY_REQUEST_AGP95.md`; Issue #29 tetap terbuka untuk
sesi treaty tersebut dengan sisi platform selesai.

## Addendum-26 — CAS revisi templat atomik (D47, Issue #245)

Issue #245 meminta deteksi konflik templat atomik menggantikan
penjaga observasi UI yang tidak menutup balapan
observasi→simpan/hapus, perubahan intervening identik-konten, dan
pemulihan lintas kematian proses. Amandemen treaty 0004 (PR #264)
menambah token revisi + hasil konflik tipikal secara aditif;
implementasi produksi PLATFORM (PR #265) menaikkan revisi monoton
pada templates/tombstones (Room v5) dan meng-override
`saveIfUnchanged`/`deleteIfUnchanged` dengan CAS SQL satu transaksi
(0 baris cocok = `Conflict` tanpa menulis). Kegagalan KSP awal
dilacak ke binding tipe converter pada `@Query` dan diperbaiki
dengan meneruskan JSON ter-encode; workflow kini menangkap baris
`[ksp]` pada diagnostik PR. 15 tes baru mencakup daftar #245:
edit bersamaan, hapus basi, id sama/kebangkitan, ganti akun,
restart (DB berkas dibuka ulang), pembatalan, dan migrasi v4→v5.
Sisi platform Issue #245 tuntas; adopsi pemanggilan CAS oleh UI
adalah tindak lanjut agen UI.

## Addendum-27 — Migrasi built-in Kotlin modul platform (D48, Issue #29)

Amandemen treaty 0005 menetapkan urutan migrasi built-in Kotlin
per-modul sesuai panduan resmi: opt-out global tetap aktif selama
transisi dan tiap modul bermigrasi dengan plugin
`com.android.built-in-kotlin` (versi AGP) menggantikan aplikasi
`org.jetbrains.kotlin.android`, `kotlinOptions` → `compilerOptions`
di `:app`/`:platform`. Platform mengeksekusi langkahnya untuk
`:contract`, `:platform`, `:app` pada PR implementasi D48; pipeline penuh hijau di stack
campuran (modul platform built-in, modul lain tetap KGP di bawah
opt-out global). Langkah `:ui`/`:designsystem` (UI) dan
`:rustbridge` termasuk perbaikan Variant API SourceSet (RUST)
diterbitkan sebagai issue per pemilik; langkah final — mencabut
opt-out global, alias katalog `kotlin-android`, dan penilaian ulang
`enableAggregatingTask` Hilt (D15) — dilakukan platform setelah
ketiganya terkonfirmasi, dengan gerbang Emulator Smoke dispatch.

## Addendum-28 — Anti-ABA CAS templat (D49, Issue #276)

Inspection atas PR #265 menemukan bahwa penghapusan templat
non-bawaan tidak meninggalkan tombstone: baris hilang, revisi efektif
kembali ke 0, dan pembuatan ulang menghasilkan revisi 1 — sama
dengan snapshot pra-hapus, sehingga CAS basi dapat menimpa atau
menghapus pengganti (pelanggaran monotonisitas amandemen 0004).
D49 menombstone setiap penghapusan berhasil di revisi efektif + 1
pada kedua jalur hapus, menjadikan pembuatan ulang selalu melewati
revisi penghapusan; `deleteIfUnchanged` atas id yang tidak pernah ada
kini `Conflict` tanpa efek samping. Tes regresi Room mencakup ABA
jalur legacy dan CAS, observasi tombstone, dan kasus id hilang.

## Addendum-29 — Token submisi klien chat (D50, Issue #283)

Heuristik pembersihan draf berbasis konten (#282) tidak dapat
membedakan kirim identik tumpang-tindih dari acknowledgment
tertunda. Amandemen treaty 0006 menambah token submisi klien secara
aditif (`ChatMessage.clientSubmissionId` + overload `send`
ber-badan-default); implementasi platform mempersist token pada
pesan pengguna (Room v6, `MIGRATION_5_6`), men-echo-nya di riwayat,
dan memperlakukan kirim ulang `(sessionId, token)` yang sama secara
idempoten tanpa pesan pengguna duplikat — token terlanjur
terpersist sebelum streaming sehingga pembatalan generasi tidak
menghilangkannya. Tes Room mencakup persist/echo, kirim identik
ber-token berbeda, retry idempoten, batal, isolasi sesi, dan
migrasi v5→v6. UI mengadopsi token untuk korelasi eksak sebagai
langkah pemilik terpisah; heuristik konten lama tidak lagi menjadi
satu-satunya penjaga setelah adopsi itu.

## Addendum-30 — Langkah final built-in Kotlin AGP 9 (D51, Issue #29)

Migrasi terkoordinasi AGP 9.5/Gradle 9.6 (amandemen treaty 0005)
dituntaskan sisi platform: ketiga opt-out global transisi dicabut
setelah langkah UI dan RUST merged, aplikasi plugin penanda
`com.android.built-in-kotlin` dicabut dari modul platform, dan alias
`kotlin-android` dihapus dari katalog maupun root. Dua temuan CI
menentukan bentuk akhir: `addGeneratedSourceDirectory` tidak dapat
menyimpulkan task `Exec` produsen binding UniFFI dari
`DirectoryProperty` lepas sehingga dipakai
`addStaticSourceDirectory` dengan ordering `preBuild -> buildRust`
yang sudah ada; dan plugin Hilt 2.56.2 gagal pada new DSL AGP 9
("Android BaseExtension not found") sehingga Hilt dinaikkan ke
2.60.1 — sekaligus memungkinkan pencabutan `enableAggregatingTask =
false` (D15) dengan bukti CI penuh hijau termasuk suite Robolectric.
Penutup administratif #29 tersisa pada pencabutan baris plugin per
modul UI/RUST, kebersihan katalog/root, dan gerbang Emulator Smoke.
