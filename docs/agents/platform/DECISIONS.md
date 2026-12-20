# DECISIONS — Agen Platform (B.8.1)

Setiap keputusan dicatat dengan konteks, opsi, dan alasan. Tidak ada keputusan
yang menunggu persetujuan manusia di tengah pekerjaan.

## D1 — Pin AGP 8.13, bukan AGP 9.5 terbaru

- **Konteks**: Per Desember 2026 stabil terbaru AGP adalah 9.5.x (Gradle ≥ 9.6),
  dan AGP 9 menghapus plugin `kotlin-android` (Kotlin bawaan AGP).
- **Opsi**: (a) langsung AGP 9.5, (b) AGP 8.13 plugin eksplisit.
- **Pilihan**: (b) untuk scaffold. AGP 9 mengubah cara ketiga agen menulis
  build file dan interaksinya dengan Hilt/KSP/Room versi Desember 2026 belum
  terverifikasi di proyek ini. Penulis scaffold pertama tidak boleh mengunci
  dua agen lain ke migrasi yang belum terbukti.
- **Tindak lanjut**: item backlog "Migrasi AGP 9 + Gradle 9.6 terkoordinasi"
  setelah build hijau stabil; dilakukan sebagai PR terpisah dengan label
  yang jelas, bukan diam-diam.

## D2 — Hilt hanya di `:app`; perakitan manual di `PlatformFactory`

- Treaty melarang UI memakai Hilt, dan titik masuk resmi platform adalah
  `PlatformFactory.createUiDependencies(context, core)`.
- `:app` menyediakan `CoreGateway` (dari `RustCoreFactory`) dan
  `UiDependencies` (dari `PlatformFactory`) lewat Hilt `SingletonComponent`.
  `:platform` sendiri tidak memakai plugin Hilt — semua repository dirakit
  `PlatformFactory`, sehingga dapat diuji tanpa graf DI.

## D3 — Keystore AES-GCM langsung, bukan EncryptedSharedPreferences

- `androidx.security-crypto` sudah deprecated. Platform mengenkripsi dengan
  kunci AES-256 di Android Keystore, AAD per `accountId:field`, ciphertext di
  SharedPreferences privat. Indistinguishable untuk kebutuhan C.5.2
  ("atau padanan yang direkomendasikan terbaru") tanpa dependensi deprecated.

## D4 — Room memakai codec teks Base64URL, bukan JSON

- `Part`/`RunSettings`/`ToolsConfig` disimpan sebagai teks hasil `PartCodec`
  (field Base64URL digabung `.`/`;`/`|`). Alasan: deterministik, aman untuk
  teks arbitrer, dan dapat diuji di JVM murni tanpa `org.json` Android.
  Field tak dikenal JSON Drive tetap dipertahankan utuh lewat kolom
  `extraJson` — itu ranahnya ekspor Drive, bukan codec Room.

## D5 — Configuration cache dimatikan sementara

- C.4 meminta configuration-cache yang aman. Pada scaffold awal task KSP2,
  Hilt, dan task Rust kustom belum terverifikasi bersama dalam satu proyek;
  `org.gradle.configuration-cache=false` disetel eksplisit dengan catatan di
  `gradle.properties`. Build-cache tetap aktif. Aktivasi configuration-cache
  adalah item backlog setelah dua run CI hijau berturut-turut.

## D6 — Dependensi API pada `:contract` untuk CameraX/Lifecycle

- Tanda tangan B.5 `LiveRepository.bindCameraPreview` mereferensikan
  `Preview.SurfaceProvider` dan `LifecycleOwner`, serta `AccountRepository`
  mereferensikan `android.app.Activity`. Karena itu `:contract` memang
  Android library dan membawa `camera-core` + `lifecycle-runtime` sebagai
  `api`. Tanda tangan tidak diubah satu karakter pun.

## D7 — Jembatan hasil Drive OAuth lewat `DriveAuthBridge`

- `AuthorizationClient.authorize` mengembalikan `PendingIntent`; hasilnya
  hanya bisa masuk lewat `onActivityResult`. `MainActivity` meneruskan
  hasilnya ke `DriveAuthBridge` (objek proses di `:platform`). Inilah
  satu-satunya cara repository menerima token tanpa Activity khusus.

## D8 — Frame video Live diikat saat preview di-bind

- `LiveRepository.start(config)` tidak menerima `LifecycleOwner`, jadi
  ImageAnalysis hanya dapat di-bind bersama preview lewat
  `bindCameraPreview` ketika sesi aktif dan `withVideo == true`. Tanpa
  permukaan yang di-bind UI, sesi audio tetap berjalan tanpa video. Ini
  degradasi yang disengaja dan didokumentasikan, bukan stub.

## D9 — Interactions API dirantai otomatis dari respons sebelumnya

- Entitas sesi menyimpan `interactionId` terakhir yang dikirim inti Rust;
  permintaan berikutnya memakai `useInteractionsApi = interactionId != null`.
  `ChatSession` kontrak tidak memiliki kolom flag, jadi tidak ada sumber
  kebenaran lain yang dapat dipakai platform tanpa melanggar kontrak.

## D10 — Library mendorong semua sesi lokal saat sinkron

- Sinkron dua arah berarti sesi yang dibuat lokal (tanpa `driveFileId`) ikut
  dibuatkan berkasnya di folder `Google AI Studio`. Konflik (remote dan
  lokal sama-sama berubah) disimpan sebagai salinan konflik lokal sebelum
  remote menimpa — tidak ada data yang hilang diam-diam. `extraJson` selalu
  diteruskan utuh ke `driveWritePrompt`.

## D11 — Task Gradle Rust melewati diri bila skrip belum ada

- `:rustbridge:buildRust` hanya berjalan bila `scripts/build-rust.sh` ada.
  Ini menjaga build scaffold (dan CI PR) tetap hijau sebelum agen RUST
  mendaratkan skrip + `.so`, persis semangat B.3a. Di CI utama skrip yang
  sama dijalankan eksplisit sebelum Gradle (C.8.1).

## D12 — Release tanpa secret ditandatangani kunci debug hanya di CI

- Sesuai B.7.4: bila secret penandatanganan tidak ada, `assembleRelease`
  memakai kunci debug **hanya** untuk memverifikasi R8/ProGuard. Signing
  sungguhan diaktifkan otomatis bila `app/keystore.properties` ada
  (dibangun CI dari GitHub Secrets pada push ke `main`).

## D13 — minSdk 26, targetSdk/compileSdk 36

- arm64-v8a modern: API 26 memberi `java.util.Base64`, `MediaStore` modern,
  dan Credential Manager yang sehat tanpa cabang kompatibilitas lama.

## D14 — Rebase ke scaffold RUST di main (PR #5 merged duluan); minSdk 28 (amandemen D13)

PR RUST (#5) ter-merge ke `main` lebih dulu (B.3a: scaffold pemenang-pertama). Cabang platform di-rebase ke atasnya: berkas scaffold (settings, wrapper Gradle 8.14.8, katalog `libs`/`ui`/`rust`, `contract`, `rustbridge`/`designsystem`/`ui`, `scripts/build-rust.sh`) diambil dari `main`; wilayah platform (`app/**`, `platform/**`, workflow Android, `proguard/**`, dokumentasi platform) tetap milik kami. Stub duplikat dari scaffold awal kami dihapus (kontrak `src/main/java`, stub rustbridge/ui/designsystem, `MainActivity`/`PlatformFactory` versi `src/main/kotlin` dari scaffold `main` versi minimal).

Konsekuensi yang disengaja:
1. Katalog `libs` menjadi union: pin `main` dipertahankan (AGP 8.13.2, coroutines 1.11.0, lifecycle 2.10.0, Compose BOM 2026.06.01, CameraX 1.5.2, core-ktx 1.18.0) ditambah entri platform (Room 2.7.2, DataStore 1.1.7, Credentials 1.5.0, googleid 1.1.1, play-services-auth 21.3.0, Hilt 2.56.2, WorkManager 2.10.5, splashscreen 1.0.1, Robolectric 4.15.1, test ext) dengan Kotlin 2.2.20 + KSP 2.2.20-2.0.4 (pasangan yang terverifikasi riset).
2. minSdk diselaraskan ke 28 mengikuti scaffold `main` — D13 direvisi pada poin minSdk (targetSdk/compileSdk tetap 36).
3. `main` mendaftarkan katalog `ui`/`rust` di `settings.gradle.kts` dan terbukti berfungsi di Gradle 8.14.8 (CI RUST hijau), jadi penundaan registrasi pada keputusan awal kami gugur.
4. CI Android kini memasang toolchain Rust + cargo-ndk + NDK karena `:rustbridge:preBuild` menjalankan `scripts/build-rust.sh` melalui task `buildRust` milik RUST — setup meniru `rust-core.yml`.

## D15 — Task agregasi Hilt dimatikan (`enableAggregatingTask = false`)

`hiltAggregateDepsDebug` gagal dengan `NoSuchMethodError: com.squareup.javapoet.ClassName.canonicalName()` di classpath worker plugin Hilt pada kombinasi Hilt 2.56.2 + KSP 2.2.20 + Gradle 8.14.8 — isu dikenal (google/dagger#4976, #4048). Memaksa versi JavaPoet di konfigurasi proyek tidak menjangkau classpath worker plugin. Workaround terbukti: `hilt { enableAggregatingTask = false }` di `:app`; agregasi dilakukan annotation processor via classpath seperti biasa. Dampak: inkremental multi-modul sedikit lebih lambat, tidak ada perubahan semantik.

## D16 — Pemeliharaan terjadwal: Room 2.8.5 + CameraX 1.7.0

Item BACKLOG "Pemeliharaan terjadwal" dikerjakan pasca-DoD sebagai PR
terpisah yang diverifikasi CI penuh sebelum merge:
- Room 2.7.2 → 2.8.5 (katalog `libs`, wilayah platform). Tetap KSP2
  2.2.20-2.0.4 + Kotlin 2.2.20. Skema `1.json` dapat berubah format —
  commit-back CI di `main` yang memperbaruinya.
- CameraX 1.5.2 → 1.7.0 (kunci `camera` yang sama dipakai
  contract/platform). API yang dipakai platform (Preview, ImageCapture,
  ProcessCameraProvider, planes ImageProxy) stabil antar versi; CI penuh
  termasuk compile `:contract` dan tes `:rustbridge` menjadi bukti.
- Configuration-cache tetap **off** (D5): `rustbridge/build.gradle.kts`
  memilih profil Rust dari `gradle.startParameter.taskNames`, pola yang
  tidak ramah configuration-cache dan akan memengaruhi CI RUST juga;
  aktivasi membutuhkan koordinasi dengan agen RUST, bukan perubahan
  sepihak platform di `gradle.properties`.
- Migrasi AGP 9.5 tetap menunggu koordinasi antar-agen (D1) karena
  menyentuh build file semua modul.

## D17 — Build-cache aktif; configuration-cache terbukti terblokir di wilayah RUST (Issue #22)

Konteks: C.4 mewajibkan "aktifkan configuration-cache dan build-cache yang
aman". Keduanya dicoba nyata di PR #19, bukan disimpulkan dari dugaan:

- **Build-cache: AKTIF.** `org.gradle.caching=true` + flag `--no-build-cache`
  dibuang dari semua invocation CI. Hijau di CI; aman karena `pipefail`
  aktif dan input task ter-hash. `setup-gradle@v4` memulihkan build cache.
- **Configuration-cache: DITOLAK berdasarkan bukti.** Dengan
  `org.gradle.configuration-cache=true`, CI gagal:
  `Configuration cache entry discarded with 1 problem` —
  `Build_gradle$buildRust...isSatisfiedBy(build.gradle.kts:76)` pada
  `onlyIf { !project.hasProperty("skipRustBuild") }` di
  `rustbridge/build.gradle.kts` (file RUST). Mengakses `project` dari
  spesifikasi task saat eksekusi adalah masalah configuration-cache klasik.
  Workaround `configuration-cache.problems=warn` tidak memberi nilai:
  entry selalu dibuang untuk build yang menyentuh `:rustbridge`, sehingga
  cache tak pernah terpakai ulang.
- Perbaikan yang benar milik RUST, diusulkan persis di Issue #22:
  tangkap `val skipRustBuild = providers.gradleProperty("skipRustBuild").isPresent`
  saat konfigurasi, lalu `onlyIf { !skipRustBuild }`. Setelah RUST
  menerapkannya, platform mengaktifkan CC lagi lewat satu baris properties.

## D18 — Configuration-cache diaktifkan setelah RUST memperbaiki #22 (PR #23)

RUST menerapkan persis patch yang diusulkan Issue #22
(`val skip = providers.gradleProperty("skipRustBuild").isPresent` +
`onlyIf { !skip }`, commit `613903f`, merge PR #23). Penghalang yang
terbukti di D17 hilang. Platform mengaktifkan kembali
`org.gradle.configuration-cache=true` dan memverifikasi di CI PR ini
(build penuh + kedua invocation CC store/reuse dalam satu run:
unit tests, lint, assemble). Bila CI menemukan masalah CC baru, keputusan
ini di-revert dengan bukti yang sama seperti D17.

## D19 — Tes graf :app via panggilan langsung AppModule; framework hilt-testing gagal di CI

Percobaan pertama memakai framework resmi (`@HiltAndroidTest` +
`@BindValue` + `hilt-android-testing`) dan gagal dua kali di CI dengan
`KSP failed with exit code: PROCESSING_ERROR` pada kompilasi tes `:app`
(run `50124894062`, `50126011724`); pesan akar pemicu tertelan worker KSP
sehingga diagnostik lama tidak menampilkannya. Dugaan terkuat adalah
interaksi dengan D15 (`enableAggregatingTask=false`, workaround
dagger#4976) yang dibutuhkan transform pengujian Hilt, tetapi tanpa
pesan akar ini tetap dugaan — karenanya langkah diagnostik workflow kini
juga mencetak baris `Caused by:` agar kegagalan sejenis terbaca lain kali.

Keputusan: tes graf :app ditulis sebagai **panggilan langsung**
`AppModule.provideUiDependencies(context, fakeCore)` di Robolectric
(`AppModuleGraphTest` + `FakeCoreGatewayForApp`). Ini menguji rantai
runtime yang sama (modul → PlatformFactory → semua repository) tanpa
framework pengujian; resolvasi binding antar-modul tetap terbukti setiap
CI oleh `assembleDebug` (KSP main). Dependensi `hilt-android-testing`
dibuang lagi agar tak ada dependensi mati. Hipotesis yang belum teruji
bila framework ingin dicoba lagi: prosesor perlu di `kspTest`
secara eksplisit.

## D20 — AGP 9.5 ditunda-terdefinisi (treaty); tes instrumentasi = blocker ABI terdefinisi (B-7)

Dua butir backlog lama ditutup dengan keputusan eksplisit, bukan dibiarkan
menggantung (B.8: putuskan ambiguitas sendiri dan catat):

1. **AGP 9.5 + Gradle 9.6: DITUNDA secara terdefinisi.** Migrasi ini bukan
   sekadar naik versi: mulai AGP 9.0 plugin `org.jetbrains.kotlin.android`
   dihapus (Kotlin bawaan AGP), sehingga skrip build **semua** agen berubah,
   wrapper Gradle naik ke ≥9.6.0, dan KSP/Compose-compiler harus
   diselaraskan ulang. Itu pekerjaan treaty terkoordinasi (seperti D1),
   tidak bisa dikerjakan platform sepihak tanpa melanggar wilayah file.
   AGP 8.13.2 saat ini terdukung penuh dan seluruh CI hijau. Butir ini
   dilacak sebagai Issue berlabel `treaty-amendment` dengan pemicu yang
   jelas (jadwal bersama semua agen), bukan sebagai tunggakan platform.
2. **Tes instrumentasi/emulator: BLOCKER terdefinisi (BLOCKERS B-7).**
   Aplikasi wajib arm64-only (Treaty), sedangkan emulator CI standar
   adalah x86_64 — APK `.so` arm64 tidak ter-install di sana
   (`INSTALL_FAILED_NO_MATCHING_ABIS`). Alternatif yang dinilai:
   (a) emulator arm64-v8a di runner x86_64 = emulasi qemu murni,
   boot lazimnya >10 menit dan rapuh — tidak layak sebagai gerbang CI;
   (b) target Rust x86_64 untuk emulator = wilayah RUST + perubahan
   treaty (D11 `build-rust.sh`); (c) device farm arm64 = infrastruktur
   pemilik proyek. Tes C.7 yang bisa dijalankan di JVM sudah dipenuhi:
   unit Robolectric :platform/:app, graf :app nyata, retry 401 Drive.

## D21 — Amandemen aditif 0001 (Issue #32): toggle Interactions + kapabilitas ModelInfo

UI meminta (Issue #32) agar toggle Interactions per sesi dan metadata
kapabilitas model presisi tersedia tanpa menebak dari ID model. Karena
`ChatSession`/`ModelInfo` adalah kontrak beku B.5, perubahan ditempuh
lewat prosedur B.6: field baru berdefault di akhir dua data class
(`ChatSession.useInteractionsApi`, lima `supports*` di `ModelInfo`),
dokumen `docs/treaty/amendments/0001-*.md`, label `treaty-amendment`.
Field boolean eksplisit dipilih daripada enum-set agar konsisten dengan
gaya kontrak yang ada (`supportsThinking`/`supportsMultimodal`) dan
mudah dipersistensikan. Persistensi: Room v2 + `MIGRATION_1_2`
(sesi berinteraksi lama mempertahankan toggle=1). Request: toggle
mengontrol `useInteractionsApi`; `previousInteractionId` hanya saat
toggle aktif sehingga giliran pertama memulai interaksi stateful baru.
RUST mengisi kapabilitas dari `FfiModelInfo` pada siklusnya; default
false = belum terkonfirmasi (aman untuk UI).

## D22 — Pencarian sesi berbasis judul; FTS konten pesan ditunda terdefinisi

C.5.3 menyebut "indeks pencarian, pencarian instan". Implementasi saat ini
memakai query `title LIKE` terfilter `accountId` (daftar sesi UI hanya
mencari judul — `PromptsScreen`). Keputusan: pertahankan pencarian judul
yang terindeks per akun itu, dan tunda FTS4 konten pesan sampai UI
membutuhkan pencarian isi percakapan; menambah tabel FTS + migrasi sekarang
adalah abstraksi spekulatif (B.8.7). Titik ini dicatat agar tidak terlihat
sebagai kelupaan: butir "indeks pencarian" dipenuhi indeks `accountId`
pada `chat_sessions` untuk jalur pencarian yang benar-benar dipakai.

## D23 — Refresh model berkala via WorkManager; sesi Live ditutup saat aplikasi latar

Dua mekanisme siklus-hidup yang diminta C.5.5/C.5.8 dan sebelumnya belum
terpasang (ditemukan pada audit ulang 18 Des 2026):

- **Refresh model berkala**: `ModelRefreshWorker` periodik harian
  (constraint jaringan) memanggil `ModelRepository.refresh()` untuk akun
  aktif — pola identik `SyncWorker`. Tanpa akun aktif worker selesai
  tanpa efek.
- **Live saat latar**: `LiveRepositoryImpl` mengamati
  `ProcessLifecycleOwner`; `ON_STOP` menutup sesi aktif (mikrofon, kamera,
  dan channel inti) agar tidak ada perekaman/kamera bocor di latar.
  Repository tidak menerima `LifecycleOwner` aktivitas (kontrak B.5 hanya
  memakainya untuk preview kamera), sehingga owner selevel proses adalah
  titik yang benar. Observer dicabut pada `closeSession()`.

## D24 — Deklarasi FileProvider di manifest; smoke-check R8 di CI

Temuan awal audit B.8.4 sesi lanjutan (Des 2026) mengira provider
FileProvider belum terdeklarasi karena manifest `:app` tidak
memuatnya. Verifikasi merger membuktikan sebaliknya: provider sudah
dideklarasikan di manifest **library `:platform`** dengan authority
`${applicationId}.fileprovider` dan `res/xml/file_paths.xml` yang
hanya mengekspos `cacheDir/artifacts/` + `cacheDir/web/` — persis
dua direktori yang ditulis `ArtifactRepositoryImpl` — sehingga APK
`:app` mewarisinya lewat manifest merger dan tidak ada crash
runtime. Upaya pertama "memperbaiki" dengan deklarasi kedua di
`:app` justru gagal deterministik di CI (`processDebugMainManifest`:
meta-data `FILE_PROVIDER_PATHS` ganda), dibuktikan pada run PR ini.

Keputusan akhir (satu PR platform):

- **Satu deklarasi dipertahankan di `:platform`** (tempat
  `ArtifactRepositoryImpl` tinggal; juga membuat tes unit library
  Robolectric menemukan provider) — deklarasi duplikat di `:app`
  dibatalkan. C.6 terpenuhi secara runtime melalui merger.
- Tes regresi Robolectric `FileProviderManifestTest` (`:app`, SDK 34
  offline) mengunci **hasil merged-manifest**: provider terdaftar +
  meta-data `FILE_PROVIDER_PATHS` + `getUriForFile` berhasil untuk
  berkas di `cacheDir/artifacts`. Sebelumnya tidak ada satu pun tes
  yang menyentuh jalur ini, sehingga penghapusan deklarasi di
  `:platform` akan lolos CI dan baru crash di perangkat.
- Proguard: keep eksplisit `AiStudioDatabase_Impl` — Room memuatnya
  lewat refleksi nama kelas, sehingga nama wajib dipertahankan pada
  release ter-R8 (rule lama hanya menjaga kelas database abstrak).
- CI `android-build.yml`: langkah verifikasi APK kini juga melakukan
  smoke-check dex (marker `uniffi/aistudio_core/` +
  `AiStudioDatabase_Impl`) sesuai mandat C.4 "pemeriksaan keberadaan
  kelas kunci", dan mencatatnya di ringkasan job; langkah diagnostik
  "Diagnose assemble output" dibatasi `failure()` saja (sebelumnya
  `always()`: dua invokasi Gradle + anotasi `::error::` pada run
  hijau) demi hemat kuota sesuai audit C.8.3 — log `/tmp/diag-*.log`
  tetap tersedia bagi langkah komentar diagnostik saat gagal.

## D25 — Ganti/keluar akun membatalkan stream chat & menutup Live (C.5.1)

Audit sesi lanjutan menemukan celah isolasi: `switchTo` hanya
membalik flag `isActive`, dan `signOut` menghapus data — tetapi
**tidak satu pun** membatalkan stream chat yang sedang berjalan
maupun sesi Live aktif milik akun lama. Akibatnya pekerjaan akun
sebelumnya terus berjalan di bawah akun baru (kuota/panggilan API
atas nama akun lama; mikrofon/kamera Live tetap terbuka saat
pengguna mengira sudah berada di akun lain), dan pada `signOut`
penyimpanan parsial saat pembatalan manual belakangan bisa
menghidupkan kembali baris milik akun yang sudah dihapus. Ini
bertentangan dengan C.5.1: "`switchTo` mereset seluruh state yang
bergantung akun dengan bersih" dan "isolasi total".

Keputusan (satu PR platform, tanpa perubahan kontrak):

- `AccountRepositoryImpl` mendapat hook `onAccountStateReset`
  (suspend, default no-op) yang dipanggil di awal `switchTo`
  (setelah validasi akun tujuan ada) dan di awal `signOut`
  (sebelum kunci/data apa pun dihapus).
- `PlatformFactory` memasang hook tersebut ke
  `ChatRepositoryImpl.cancelAllActiveStreams()` (baru: batalkan
  semua job aktif lalu **join** — parsial tetap disimpan jalur
  `CancellationException` yang sudah ada; join menjamin tidak ada
  penulis tertinggal) dan `LiveRepositoryImpl.closeSession()`.
  Perakitan runtime satu-satunya memang lewat factory ini
  (`AppModule` :app dan para Worker sama-sama memakainya).
- Tes regresi di `PlatformRepositoriesTest` memakai model palsu
  baru `fake-slow` (stream tanpa akhir): ganti akun membatalkan
  stream + menutup channel Live + parsial tersimpan utuh di sesi
  akun lama; keluar akun membatalkan stream dan tidak
  meninggalkan baris yang terlahir kembali.
- Sekalian (B.8.7): dependensi `androidx.work.runtime.ktx` dihapus
  dari `:platform` — tidak dipakai sama sekali di modul itu
  (WorkManager hanya dipakai Worker di `:app`, yang sudah
  mendeklarasikannya sendiri).

## D26 — Mode drive.file: sync() berhenti anggun ke fallback JSON manual

Audit sesi ini menemukan `LibraryRepositoryImpl.doSync()` selalu
berupaya sinkron folder "Google AI Studio" tanpa memeriksa mode
scope akun. Pada mode `DRIVE_FILE_ONLY` (C.5.1: scope `drive.file`
dengan fallback impor/ekspor JSON manual) upaya itu mustahil —
scope tersebut hanya menjangkau berkas buatan aplikasi sendiri,
folder milik web tidak terlihat — sehingga pengguna mode ini
mendapat error menyesatkan ("Buka aistudio.google.com/prompts
sekali agar folder dibuat...") untuk folder yang sebenarnya tak
mungkin terlihat, dan `SyncWorker` harian mengulang panggilan
yang sama percumanya.

Keputusan (satu PR platform, tanpa perubahan kontrak):

- `doSync()` membaca `driveScopeMode` akun aktif dari Room; bila
  `DRIVE_FILE_ONLY`, sinkron berhenti **sebelum panggilan Drive
  apa pun** dengan pesan Indonesia yang mengarahkan ke ekspor/
  impor JSON manual (tersaji lewat `syncState` "error:<pesan>"
  yang sudah ada). Antrean `SyncQueue` dipertahankan utuh —
  diproses normal bila pengguna menautkan ulang Drive dengan
  scope penuh (`FULL_DRIVE`), tanpa kehilangan perubahan lokal.
- Tes regresi `driveFileOnlySync_skipsRemoteAndStatesManualFallback`
  (counter panggilan ditambahkan ke `FakeCoreGateway`) membuktikan
  nol panggilan `driveFindStudioFolder`/`driveList` dan pesan
  fallback JSON manual. Jalur `FULL_DRIVE` tak berubah (tes
  librarySync lama tetap hijau).
- Sekalian (B.8.7): komentar di `platform/build.gradle.kts`
  menandai `camera-camera2` sebagai dependensi SPI runtime
  CameraX yang wajib ada meski tanpa impor langsung — mencegah
  penghapusan keliru pada audit kebersihan berikutnya
  (`room-ktx` terverifikasi terpakai via `withTransaction`).

## D27 — Hook reset akun menyatu di activateAccount; delete ter-scope akun; DataStore korup → default

Audit sesi ini meneruskan keluarga temuan isolasi D25 dan menemukan
tiga celah sejenis plus satu kerapuhan:

- **`signIn` melewati reset akun**: jalur masuk/beralih akun via
  Credential Manager mengganti akun aktif tanpa memanggil hook
  D25, sehingga stream/Live akun lama tetap berjalan di bawah
  akun baru — celah yang sama dengan yang diperbaiki D25, lewat
  pintu lain.
- **Delete tak ter-scope akun**: `TemplateDao.deleteById` dan
  `ChatRepositoryImpl.deleteSession` menghapus berdasarkan id
  saja. Praktisnya UI hanya melihat milik akun aktif, tetapi
  mandat C.5.3 ("semua query terisolasi per akun") dilanggar pada
  jalur destruktif; id basi lintas-akun akan terhapus senyap.
- **DataStore tanpa jaring pengaman**: `PreferencesRepositoryImpl.ui`
  tidak menangani berkas korup — satu `CorruptionException`
  menghentikan pengoleksi UI tanpa jalan keluar.

Keputusan (satu PR platform, tanpa perubahan kontrak):

- Helper bersama `activateAccount(entity)` dipakai `switchTo`
  dan `signIn`: reset state lama hanya bila akun aktif benar-benar
  berganti (masuk ulang ke akun yang sama tidak mengganggu
  stream berjalan atas namanya); hook D25 tak berubah semantiknya
  untuk peralihan nyata.
- Hapus templat kini `deleteForAccountAndId` (query lama
  `deleteById` dihapus dari DAO); `deleteSession` menolak no-op
  bila sesi bukan milik akun aktif.
- `ui` DataStore dibungkus `.catch`: `IOException` (termasuk
  korupsi) jatuh ke `emptyPreferences()` (default), error lain
  diteruskan. Keterbatasan yang diterima: tulis setelah korup
  tetap gagal sampai proses restart (file dibaca ulang segar) —
  jalur baca (yang dipakai UI terus-menerus) dan itulah yang
  dilindungi.
- Dependensi tes `androidx.test.ext:junit` dihapus dari
  `:platform`: tidak ada impornya di mana pun dan tidak ada
  source set `androidTest` di seluruh repo (B-7).
- Tes regresi: `switchToSameAccount_keepsActiveStreamRunning`,
  `templateDelete_scopedToActiveAccount`,
  `deleteSession_otherAccountSessionUntouched`,
  `preferencesCorruptFile_fallsBackToDefaults`.

## D28 — Aliran events Live selesai dari server menutup sesi lokal

Audit sesi ini membaca internal `LiveSession` dan menemukan
lubang siklus hidup: pengumpul `coreChannel.events` di `begin()`
tidak berbuat apa-apa saat aliran inti **selesai tanpa**
`LiveEvent.Failed` (server mengakhiri sesi, mis. kedaluwarsa
sesi Live). Sesi lokal tetap dianggap terbuka: loop perekam terus
menangkap mikrofon dan mengirim audio ke kanal yang sudah mati,
aksesori kamera terus berjalan, dan UI tidak pernah diberi tahu —
bertentangan dengan semangat C.5.8 "siklus hidup aman" dan
penanganan interupsi.

Keputusan (satu PR platform, tanpa perubahan kontrak):

- Pengumpul events dibungkus `try/finally`: bila aliran selesai
  dan sesi belum ditutup oleh jalur lain (manual/latar/gagal),
  sesi memberi tahu UI lewat `LiveEvent.Failed("Sesi Live
  berakhir.")` lalu `close()` — mikrofon, efek AEC/NS, playback,
  kamera, observer latar, dan kanal inti dilepas lewat jalur
  penutupan yang sudah ada dan teruji. Penjaga `closed`
  mencegah Failed ganda setelah jalur Failed eksplisit.
- Fake diselaraskan dengan semantik nyata: `FakeLiveChannel`
  kini beraliran terbuka (`awaitCancellation` setelah dua event
  awal — seperti kanal inti sungguhan) dengan mode opt-in
  `liveEventsCompleteImmediately` pada `FakeCoreGateway` untuk
  meniru akhir sesi dari server. Sebelumnya aliran fake yang
  selalu selesai-segera menyembunyikan lubang ini dari seluruh
  tes Live.
- Tes regresi `liveSession_closesWhenCoreStreamCompletes`:
  UI menerima Failed, kanal fake tertutup tanpa close manual.
  Tes dibentengi `finally`-cancel pada langganan async-nya agar
  kegagalan tiba sebagai timeout 5 detik, bukan hang tanpa batas
  pada `runBlocking`.
- Infrastruktur tes: timeout 5 menit per task tes Gradle (+
  failFast, logging started/failed) diterapkan lewat
  `subprojects` di build root — konfigurasi di proyek root saja
  tidak menjangkau task tes modul. Dipicu hang CI berulang
  60 menit tanpa jejak pada PR ini.
- Penyebab hang yang ditemukan timeout itu: `FakeCoreGatewayTest`
  mengumpulkan `channel.events.toList()` tanpa batas — dengan
  aliran fake lama yang selesai-segera ia pulang, dengan aliran
  terbuka D28 ia menggantung selamanya. Diubah ke `take(2)`.
  Diagnostik workflow CI kini juga menyertakan baris STARTED
  terakhir dari log tes agar tes penghangat berikutnya langsung
  terlihat.
- Race pasca-merge (Issue #135, ditemukan Agen Rust): pada run
  `main` yang sibuk, tes `liveSession_closesWhenCoreStreamCompletes`
  kalah balapan — `downstream` adalah `SharedFlow` replay=0,
  sehingga `Failed` dari `finally` di thread IO hilang bila
  di-emit sebelum langganan async tes aktif (async DEFAULT
  berlangganan belakangan). Diperbaiki dengan memulai pengoleksi
  tes memakai `CoroutineStart.UNDISPATCHED`: langganan SharedFlow
  terdaftar sinkron saat `async` dibuat, sebelum gerbang latch
  dibuka — penyelesaian aliran inti hanya terjadi setelah
  pengoleksi UI terpasang.

## D29 — Treaty 0002: `supportsLive` mengalir lewat cache Room platform

Amandemen treaty 0002 (PR #151, agen RUST) menambah
`ModelInfo.supportsLive` berdefault `false` pada kontrak dan
menugaskan platform secara eksplisit: kolom baru di
`model_cache` + `MIGRATION_2_3` + pemetaan di
`ModelRepositoryImpl` (C.5.5). Sebelum PR ini, field itu hanya
ada di kontrak — tidak terpetakan di mana pun, sehingga selalu
`false` dan model Live API tidak bisa dibedakan dari model
media satu arah oleh UI (Issue #17 butir 1).

Keputusan (satu PR platform, sisi kontrak tidak disentuh):

- `ModelEntity.supportsLive` (`@ColumnInfo(defaultValue="0")`,
  mengikuti pola kolom kapabilitas v2) dan versi Room naik ke
  **3** dengan `MIGRATION_2_3`
  (`ALTER TABLE model_cache ADD COLUMN supportsLive INTEGER NOT
  NULL DEFAULT 0`); `Migrations.ALL` diperbarui sehingga
  `PlatformFactory` memasangnya. Berkas skema `3.json`
  dihasilkan KSP di CI dan di-commit langkah workflow pada
  push ke `main` (preseden yang sama dengan `2.json`).
- `ModelRepositoryImpl` memetakan dua arah
  (inti → cache saat `refresh()`, cache → domain di
  `toDomain()`) sehingga nilai bertahan lintas proses.
- `FakeCoreGateway` menambah model sintetis `fake-live`
  (`supportsLive=true`, `isMedia=true` mengikuti klasifikasi
  inti pada amandemen: model BidiGenerateContent-only tetap
  `isMedia`).
- Tes: `modelCapabilities_cachedPerAccountAndExposed`
  diperluas (nilai per model + round-trip cache lewat instance
  repository baru) dan `RoomMigrationTest.migration2to3_*`
  membuktikan baris lama utuh dengan default 0.
- Sisi RUST (`FfiModelInfo.supports_live`, `classify_model`,
  `Mappers.kt`) adalah PR rust berikutnya sesuai amandemen;
  sampai itu mendarat platform meneruskan `false` (perilaku
  eksisting tidak berubah), dan setelahnya nilai asli mengalir
  tanpa perubahan kode platform.

## D30 — `exportJson` ter-scope akun aktif (Issue #97, C.5.6)

`LibraryRepositoryImpl.exportJson` mengambil sesi berdasar ID
tanpa memeriksa akun aktif: ID sesi akun lokal lain mana pun
yang diketahui/dikirimkan dapat tereksport. Diperbaiki dengan
pola yang sama seperti `importJson` dan `deleteSession` (D27):
wajib ada akun aktif, dan sesi harus miliknya; sesi akun lain
ditolak dengan pesan yang identik dengan "tidak ditemukan"
(tanpa oracle keberadaan). Tes regresi
`exportJson_scopedToActiveAccount` (termasuk ganti akun) dan
`exportJson_withoutActiveAccount_throws`. Tanpa perubahan
kontrak.

## D31 — Kegagalan buka browser artefak dipropagasi aman (Issue #93, C.5.10)

`ArtifactRepositoryImpl.openInExternalBrowser` menelan semua
`Exception` dan kembali normal, sehingga browser tidak ada,
penolakan keamanan, FileProvider, dan galat I/O semuanya tampak
sukses di UI. Kini kegagalan dipropagasi sebagai
`CoreError.Internal` generik berbahasa Indonesia (tanpa path
berkas/konten HTML): persiapan pratinjau gagal → "tidak dapat
disiapkan"; tidak ada penangan (diperiksa eksplisit via
`resolveActivity` sebelum `startActivity`, dan
`ActivityNotFoundException` tetap ditangkap untuk race-nya) →
"tidak ada aplikasi…"; `SecurityException` → pesan generik
setara. Alur konfirmasi eksplisit pengguna dan grant URI baca
tidak berubah. Tes: jalur sukses existing mendaftarkan
penangan tiruan Robolectric; tes baru
`openInExternalBrowser_withoutHandler_throwsSafeError`
memastikan tanpa penangan terlempar `CoreError` aman. Tanpa
perubahan kontrak (tanda tangan tetap `Unit`, error lewat
exception yang sudah ditangkap UI).

## D32 — MediaStore: baris pending yatim dibersihkan, publikasi divalidasi (Issue #130, C.5.9)

`saveViaMediaStore` menyisipkan baris `IS_PENDING=1` lalu
melempar apa adanya bila stream null atau tulis/tutup gagal —
baris pending tertinggal sebagai entri yatim di galeri; dan
hasil `update()` penerbitan diabaikan sehingga kegagalan
publish dilaporkan sukses. Kini seluruh penulisan+penerbitan
dibungkus try/catch: kegagalan apa pun (termasuk pembatalan)
menghapus baris yang baru disisipkan sebelum melempar ulang,
dan `update` wajib mengembalikan tepat 1. Jalur berkas
eksternal API 26–28 memperoleh helper yang sama
(`writeBytesDeletingOnFailure`): kegagalan tulis menghapus
berkas parsial. Tes memakai `ContentProvider` palsu
terregister (`FakeMediaProviderForTest`): sukses (pending→
terbit, tanpa delete), stream null, tulis gagal (`/dev/full`),
update=0 — masing-masing memverifikasi delete tercatat; plus
tes helper berkas untuk jalur eksternal. Kegagalan `close()`
stream jatuh pada catch yang sama dengan kegagalan tulis
(tested via jalur tulis). Tanpa perubahan kontrak.

## D33 — Semantik templat bawaan: override + tombstone per akun; PK komposit (Issue #147, C.5.1/C.5.3/C.5.7)

Issue #147 menunjukkan dua cacat pada `TemplateRepositoryImpl`:
daftar memancarkan `(BUILTINS + user).distinctBy { id }` sehingga
edit templat bawaan (UI mempertahankan id) tersembunyi di balik
versi bawaan, dan hapus bawaan tidak bertahan; serta
`TemplateEntity` ber-PK global `id` dengan upsert REPLACE sehingga
dua akun yang menyimpan id sama saling menimpa baris (pelanggaran
isolasi C.5.1/C.5.3).

Keputusan (wilayah platform saja, tanpa perubahan kontrak — UI
tidak perlu berubah karena mempertahankan id saat edit adalah
persis perilaku override ini):

- **Override per akun**: baris pengguna ber-id sama dengan bawaan
  menaungi bawaan tersebut di daftar akun itu; `save` juga
  menghapus tombstone id tersebut (kebangkitan sebagai override).
- **Tombstone per akun**: tabel baru `template_tombstones`
  `(accountId, templateId)` mencatat penghapusan bawaan; daftar
  menyembunyikan bawaan yang ter-tombstone. `delete` menghapus
  baris override bila ada lalu mencatat tombstone untuk id bawaan.
  `signOut` ikut membersihkan tombstone akun.
- **PK komposit** `(id, accountId)` pada `templates` (skema v4,
  `MIGRATION_3_4` membuat ulang tabel dengan salinan baris utuh)
  menutup penimpaan lintas akun secara struktural.

Tes: `templateEdit_shadowsBuiltinForAccount`,
`templateDelete_hidesBuiltinOnlyForAccount`,
`templateDeleteAfterEdit_removesBuiltinCompletely`,
`templateSaveAfterDelete_resurrectsBuiltinAsOverride`,
`templateSameIdAcrossAccounts_doesNotOverwrite`,
`signOut_clearsTemplateTombstones`, dan
`migration3to4_compositePkPreservesRowsAndAllowsSameIdAcrossAccounts`
di `RoomMigrationTest`.

## D34 — Artefak ter-scope akun aktif di repository (Issue #165, C.5.1/C.5.3/C.5.10)

`ArtifactRepositoryImpl` tidak menerima `AuthProvider`:
`artifactsOf(sessionId)` dan `export(sessionId)` memfilter hanya
`sessionId` meski `ArtifactEntity` ber-`accountId`, sehingga id
sesi lama/akun lain yang sampai ke repository dapat membaca atau
mengekspor artefak akun lain.

Keputusan (platform saja, tanpa perubahan kontrak; pola guard
sama dengan D27/D30): repository menerima `AuthProvider`;
`artifactsOf` mengikuti akun aktif via `flatMapLatest` atas
`observeActive()` (kosong tanpa akun aktif) ke query baru
`observeForSessionAndAccount`; `export` menolak tanpa akun aktif
("Belum ada akun aktif.") dan menolak sesi tak dikenal/milik akun
lain sebagai "Sesi tidak ditemukan.", lalu membaca
`listForSessionAndAccount`. Query lama session-only di `ArtifactDao`
dihapus (tanpa pemakai lain). ZIP kini ditulis ke berkas `.tmp`
lalu diganti-atomik (`renameTo`, fallback salin+tindih, `.tmp`
dibersihkan saat gagal) — kegagalan tulis tak meninggalkan ZIP
parsial di jalur final; pergantian akun selama penulisan
memvalidasi ulang akun aktif sebelum URI diserahkan dan menghapus
ZIP bila berubah. Nama berkas ZIP mensterilkan `sessionId`.

Tes: `artifactsOf_scopedToActiveAccountAndFollowsSwitch`,
`artifactsOf_withoutActiveAccount_empty`,
`artifactsOf_unknownSession_empty`,
`export_otherAccountSession_throwsNotFound`,
`export_unknownSession_throwsNotFound`,
`export_withoutActiveAccount_throws`,
`export_ownerSession_succeedsWithoutTmpLeftovers`.

## D35 — Penutupan Live berbatas waktu; startup batal membersihkan kanal (Issue #107, C.5.8)

Dua celah siklus hidup dari inspeksi UI: (1) `start()` memperoleh
kanal inti lalu `begin()` sebelum kembali — kegagalan/batal di
antara keduanya membuat UI tak punya pegangan untuk menutup
kanal yang sudah diperoleh; (2) `close()` memanggil
`coreChannel.close()` dalam `NonCancellable` sebelum membatalkan
scope — transport yang tak pernah kembali menahan close()
selamanya dan menunda pembatalan worker.

Keputusan (platform saja): bagian pasca-akuisisi `start()`
dibungkus try/catch — pada kegagalan apa pun (CancellationException
termasuk) sesi-bidang dibersihkan dan sesi ditutup dalam
`NonCancellable` sebelum kegagalan diteruskan apa adanya.
Penutupan transport di `close()` kini berbatas 3 detik: close inti
berjalan sebagai job IO terpisah di scope sesi dan pemanggil
menunggunya dengan `join()` berbatas (`withTimeoutOrNull` pada
join, bukan pada panggilan itu sendiri — timeout di sekitar
panggilan pemblokir terbukti tetap menunggu blok selesai pada tes
blokir-thread). Setelah batas, job dibatalkan (transport
kooperatif berhenti; yang memblokir ditinggalkan di thread
IO-nya), dan `scope.cancel()` berada di `finally` sehingga
worker selalu berhenti. Urutan warisan #16.4 (transport ditutup
sebelum scope batal, dalam NonCancellable) dipertahankan.

Tes: `liveClose_boundedWhenTransportCloseDelays` (delay
kooperatif 60 dtk), `liveClose_boundedWhenTransportCloseBlocksThread`
(`Thread.sleep` 30 dtk di thread IO), dan
`liveStart_cancelledDuringConnect_closesAcquiredChannel` (batal
di tengah `liveConnect` menutup kanal yang sudah dibuat; start
berikutnya normal) — kait fake: `liveConnectDelayMs`,
`closeDelayMs`, `closeBlockMs`.

## D36 — Delegasi sinyal aktivitas manual Live di wrapper platform (treaty 0003, Issue #176)

Amandemen treaty 0003 (`0125233` rangkaian #184) menambahkan
`LiveConfig.manualActivityDetection`, `LiveChannel.supportsManualActivity`,
dan `beginActivity()`/`endActivity()` berdefault menolak. Sisi
rustbridge sudah lengkap (pemetaan config, properti dari UniFFI,
delegasi berpenjaga closed), tetapi wrapper platform
`LiveSession` tidak men-override ketiganya — akibatnya UI selalu
melihat `supportsManualActivity == false` dan sinyal selalu
ditolak dari lapisan platform, meski inti mendukung.

Keputusan (platform saja): `LiveSession` mendelegasikan
`supportsManualActivity` (getter ke kanal inti) serta
`beginActivity()`/`endActivity()` dengan penjaga `closed` yang
sama seperti `send*` (setelah tutup: no-op); penolakan inti
(BadRequest saat opt-in config mati) terpropagasi apa adanya.
`FakeLiveChannel` mengimplementasikan semantik yang sama
(tercatat per panggilan; BadRequest tanpa opt-in) dengan
`supportsManualActivity` yang dapat diatur tes.
`FailedLiveChannel` lokal tetap memakai default kontrak.

Tes: `liveManualActivity_delegatesToCoreChannel`,
`liveManualActivity_withoutConfigFlag_throwsBadRequest`
(repository), `liveChannel_manualActivity_recordsWhenEnabled`,
`liveChannel_manualActivity_throwsBadRequestWhenDisabled` (fake).

## D37 — createSession atomik terhadap pembatalan (Issue #90, C.5.4)

Urutan UI menerapkan templat (createSession → updateSession →
saveDraft) memiliki jendela tak terbersihkan: pembatalan setelah
repository menulis baris sesi tetapi sebelum ID kembali membuat
sesi yatim yang tak dapat diidentifikasi UI untuk dihapus.
`createSession` lama memang melakukan upsert sesi dan
enqueue sync sebagai dua suspend terpisah tanpa penjaga.

Evaluasi opsi issue: operasi atomik create-with-template/draft
atau id-supplied pemanggil sama-sama menuntut perubahan kontrak
(treaty) — tidak proporsional untuk satu jendela ini, karena UI
sudah membersihkan secara terbatas (PR #88) untuk kegagalan
setelah ID diterima. Dipilih **jaminan atomisitas di repository**
tanpa perubahan kontrak: upsert sesi + enqueue sync kini dalam
satu `withTransaction`, dengan `ensureActive()` di dalamnya
setelah penulisan terakhir — pembatalan pada titik mana pun di
dalam transaksi (termasuk jendela pasca-upsert) menggugurkan
transaksi (rollback Room), sehingga tidak ada sesi maupun op
sync yang tertinggal, dan pembatalan diteruskan apa adanya.
Tidak ada sesi ter-scope lain yang disentuh; updateSession/
saveDraft sesudahnya tetap satu upsert tunggal per panggilan.

Tes: `createSession_cancelledMidFlight_leavesNoOrphan`
(async dibatalkan sebelum selesai: tanpa sesi/antrean yatim),
`createSession_preCancelled_throwsAndCreatesNothing`. Jendela
pasca-upsert dicakup konstruksi transaksi + ensureActive di
dalamnya (Room in-memory tidak menangguhkan cukup lama untuk
disela secara deterministik dari luar).

## D38 — Operasi templat dan penghapusan akun atomik dalam transaksi (Issue #182, C.5.7)

Konteks: inspeksi UI atas #181 yang ter-merge — `TemplateRepositoryImpl.delete`
menghapus override lalu upsert tombstone sebagai operasi DAO terpisah,
dan `save` meng-upsert lalu menghapus tombstone secara terpisah pula.
Pembatalan, galat DB, atau kematian proses di antara operasi-operasi itu
meninggalkan keadaan setengah: menghapus bawaan yang sudah diedit dapat
menghilangkan override tetapi gagal sebelum tombstone tertulis, sehingga
bawaan asli muncul kembali padahal UI menerima error; pengamat Flow juga
dapat sempat melihat bawaan asli pada jendela non-atomik itu.

Keputusan: setiap operasi multi-tulis logis dalam domain ini dibungkus
satu `db.withTransaction { ... }` dengan `ensureActive()` sebagai
penulisan terakhir di dalamnya (pola D37):
- `TemplateRepositoryImpl.save`: upsert override + hapus tombstone.
- `TemplateRepositoryImpl.delete`: hapus baris akun+id + upsert tombstone
  (khusus id bawaan).
- `AccountRepositoryImpl.signOut`: seluruh rangkaian penghapusan data
  akun (sesi, pesan, artefak, templat, tombstone, antrean sync, cache
  model, baris akun) — batal/gagal di tengah menggugurkan semuanya,
  tidak ada sisa setengah akun yang yatim. Reset state berjalan dan
  pembersihan SecureStore tetap di luar transaksi: keduanya bukan
  penulisan Room dan urutannya disyaratkan D25.
- `AccountRepositoryImpl.activateAccount`: clearActive + upsert akun
  dalam satu transaksi.

Alternatif yang ditolak: mengandalkan urutan DAO + retry dari UI (tidak
menutup jendela observasi Flow maupun kematian proses di antara
penulisan); perubahan kontrak (atomisitas adalah urusan repository,
seperti D37 — tidak proporsional).

Tes: 8 tes baru di `PlatformRepositoriesTest` —
`templateDelete_preCancelled_leavesOverrideIntact`,
`templateDelete_cancelledMidFlight_leavesOverrideIntact`,
`templateSave_preCancelled_leavesTombstoneIntact`,
`templateSave_cancelledMidFlight_afterDelete_leavesTombstoneIntact`,
`templateDeleteAfterEdit_noEmissionExposesOriginalBuiltin` dan
`templateSaveAfterDelete_noEmissionExposesOriginalBuiltin` (observasi:
tidak ada emisi yang mengekspos bawaan asli setelah edit/hapus),
`templateOpsAcrossAccounts_interleavedStayIsolated`,
`signOut_preCancelled_leavesAccountDataIntact`. Penyelaan deterministik
di tengah transaksi tidak dapat dipaksakan dari luar dengan Room
in-memory (tidak menangguhkan cukup lama) — jendela pasca-tulis pertama
dicakup konstruksi transaksi + ensureActive di dalamnya, seperti D37.

## D39 — Atomisitas multi-tulis chat/pustaka + isolasi kepemilikan sesi (Audit B.8.4 putaran 1, C.5.3/C.5.4/C.5.6)

Konteks: putaran audit penuh pertama (B.8.4) atas `main` terkini
(`87a4c59`) menemukan kelas bug yang sama dengan #90/#182 masih hidup di
`ChatRepositoryImpl` dan `LibraryRepositoryImpl`, ditambah permukaan
baca/tulis sesi yang belum terisolasi terhadap akun aktif (C.5.3) dan
satu metode DAO mati. Sapuan bersih pada putaran yang sama: tanpa
TODO/stub/WebView/println, semua catch generik terverifikasi
(cleanup+rethrow atau fallback terdokumentasi; `CancellationException`
selalu dilempar ulang), loop Live terikat flag `closed` + `isActive`,
indeks Room lengkap, diagnostik lengkap per C.5.12.

Perbaikan (pola transaksi D37/D38: satu `withTransaction` +
`ensureActive()` terakhir di dalamnya):
- `deleteSession`: enqueue op delete + hapus pesan/artefak/antrean
  upsert/baris sesi dalam satu transaksi (sebelumnya lima penulisan
  terpisah — batal di tengah dapat meninggalkan sesi zombie atau op
  delete yatim).
- `regenerate`/`editAndRerun`: pemotongan riwayat (plus suntingan pada
  editAndRerun) + hapus artefak + reset interactionId dalam satu
  transaksi (`clearInteractionId` dipanggil di dalam transaksi
  pemanggilnya).
- `updateSession`: upsert + enqueue sync dalam satu transaksi —
  sekaligus mengoreksi catatan D37 yang menyebutnya upsert tunggal.
- Pustaka: `importPromptAsNewSession`, `overwriteSessionFromPrompt`,
  dan `saveConflictCopy` masing-masing satu transaksi per sesi
  (baris sesi + pesannya, plus antrean untuk salinan konflik); jalur
  push membungkus metadata hasil tulis remote + `clearUpsertsForSession`
  per sesi. Panggilan jaringan tetap di luar transaksi.
- `doSync`: `getById` suspend diangkat keluar dari `runCatching`
  (runCatching menelan `CancellationException` pada jendela sempit itu).

Isolasi kepemilikan sesi (pola D30/D34, perilaku akun lain identik
dengan "tidak ditemukan" tanpa membocorkan keberadaan):
- `messages(sessionId)` kini ter-scope akun aktif via `flatMapLatest`
  atas `observeActive()` — sesi akun lain menghasilkan daftar kosong.
- `generationFlow` (send/regenerate/editAndRerun) menolak sesi yang
  bukan milik akun aktif *sebelum* penulisan apa pun; `regenerate`/
  `editAndRerun` memeriksa kepemilikan sebelum pemotongan.
- `saveDraft`/`loadDraft`/`countTokens`/`updateSession` memperlakukan
  sesi akun lain sebagai tidak ada (draf tak tersentuh/tak terekspos;
  hitung token jatuh ke estimasi lokal; pembaruan diabaikan diam-diam
  seperti pola guard yang sudah ada).

`MessageDao.deleteFrom` dihapus (nol pemakai di kode maupun tes;
B.8.7 — penghapusan metode DAO tidak mengubah skema).

Tes: 13 tes baru di `PlatformRepositoriesTest` —
`deleteSession_preCancelled_leavesSessionMessagesAndQueueIntact`,
`deleteSession_cancelledMidFlight_leavesEverythingIntact`,
`updateSession_preCancelled_leavesTitleAndQueueUnchanged`,
`regenerate_preCancelled_leavesHistoryIntact`,
`editAndRerun_preCancelled_leavesMessagesIntact`,
`importJson_preCancelled_createsNothing`,
`importJson_cancelledMidFlight_createsNothing`,
`sync_preCancelled_leavesLocalSessionsUnchanged`,
`messages_otherAccountSession_hiddenUntilSwitch`,
`send_otherAccountSession_throwsNotFoundAndAppendsNothing`,
`draft_otherAccountSession_isolated`,
`countTokens_otherAccountSession_estimatesDraftOnly`,
`updateSession_otherAccountSession_ignored`. Penyelaan deterministik
di tengah transaksi Room in-memory tetap dicakup konstruksi transaksi
+ ensureActive (seperti D37/D38).

## D40 — Higiene workflow & katalog dari audit putaran 2 (B.8.4, C.8.3)

Konteks: putaran audit kedua (Treaty/dokumen/CI) atas `main` hasil D39.
Bersih terverifikasi: `Contract.kt` terakhir disentuh treaty 0003
(`3693ce1`, PR #184) — tidak ada commit platform yang mengubah kontrak;
DECISIONS D1–D39 berurutan tanpa lompatan; versi di `RESEARCH.md` cocok
katalog dan wrapper aktual (AGP 8.13.2, Gradle 8.14.8, Kotlin/KSP
2.2.20[-2.0.4], Room 2.8.5, CameraX 1.7.0, Hilt 2.56.2, BOM 2026.06.01);
`android-build.yml` memenuhi C.8.1 (pemicu push-main/PR-main dengan
paths lengkap, concurrency cancel-in-progress, setup-gradle@v4 +
rust-cache@v2 tanpa cache ganda, debug di PR / release+R8 di push,
verifikasi arm64 + smoke-check dex + ukuran APK, skema Room otomatis,
secret-scan gitleaks); `ownership-guard.yml` dan `CODEOWNERS` cocok
tabel B.2; `README.md`/`README_SETUP_GCP.md` lengkap per C.9;
BuildConfig `GOOGLE_WEB_CLIENT_ID` berantai gradle-prop → local.properties
→ env → kosong (C.2.3); rilis minify+shrink aktif (C.4).

Temuan (minor, higiene) dan perbaikan:
- Langkah "Diagnose assemble output" di `android-build.yml` ber-`if:
  always()` sehingga menjalankan dua invokasi Gradle ekstra pada setiap
  run — bertentangan dengan maksud D24 (dibatasi `failure()`, hemat
  kuota C.8.3) yang tercatat di BACKLOG tetapi tak pernah benar-benar
  diterapkan. Diubah ke `if: failure()`; langkah komentar diagnostik PR
  yang membaca log-nya sama-sama hanya berjalan saat gagal.
- Dua entri katalog `gradle/libs.versions.toml` tanpa pemakai di modul
  mana pun (terverifikasi dengan menyapu semua `build.gradle.kts`):
  `androidx-compose-ui` dan `androidx-junit` beserta kunci versinya
  `androidxJunit` — dihapus (B.8.7). Modul UI memperoleh Compose lewat
  BOM di katalognya sendiri; tes platform/app memakai Robolectric +
  androidx.test:core.

## D41 — Penghapusan dua helper mati (Audit B.8.4 putaran 3, B.8.7)

Konteks: putaran audit ketiga menyapu sudut yang belum disentuh dua
putaran sebelumnya — metode default kontrak (hanya `beginActivity`/
`endActivity` treaty 0003, keduanya sudah dioverride platform),
fungsi platform tanpa pemanggil di seluruh modul (termasuk UI dan
tes), cakupan field codec terhadap kelas kontrak, bahasa pesan error,
aturan backup, dan rantai migrasi Room. Sisanya bersih: codec
menjangkau seluruh field `Part`/`RunSettings`/`ToolsConfig`/
`UsageInfo`/`Citation` dengan tes round-trip, semua pesan error
berbahasa Indonesia, tidak ada `Log` dan tidak ada pola rahasia di
kode, backup tertutup total, rantai migrasi 1→2→3→4 lengkap.

Dihapus (nol pemakai terverifikasi di main, tes, dan modul UI):
- `AuthProvider.activeAuth()` — kemudahan yang tak pernah dipanggil;
  pemakai selalu memakai `activeAccountId()` + `authFor(id)` sendiri.
- `AccountRepositoryImpl.webClientId()` — metode publik di luar
  antarmuka kontrak tanpa pemanggil; resolusi client ID tetap lewat
  `WebClientIdResolver` langsung di titik pakai dan factory.

Dipertahankan dengan sengaja: `PlatformFactory.setOnboardingWebClientId`
— titik tulis API publik untuk jalur fallback onboarding C.2.3 yang
konsumennya adalah layar onboarding UI (backlog UI #12); bukan kode
mati melainkan permukaan integrasi antarmuka yang disediakan treaty.

## D42 — Penghapusan dua impor tak terpakai (Audit B.8.4 putaran 4, B.8.7)

Konteks: putaran audit keempat memetakan seluruh daftar perilaku C.7
ke tes yang ada (pemetaan RunSettings, isolasi multi-akun, parsial
saat batal, migrasi 1→2/2→3/3→4, konflik sinkron, pemetaan error,
retry 401, draf bertahan, ekstraksi artefak, enkripsi kunci, graf
Hilt `:app` — semua terpetakan), menyapu impor tak terpakai di kode
utama dan tes, serta disiplin threading: tanpa `GlobalScope`, tanpa
operator `!!`, tanpa `runBlocking`/`Thread.sleep` di kode produksi,
dispatcher IO untuk kerja blokir. Sapuan impor menemukan tepat dua
impor tak terpakai di kode utama (nol di tes):

- `kotlinx.coroutines.flow.StateFlow` di `LibraryRepositoryImpl`
  (nama tipe tak pernah muncul; yang dipakai `MutableStateFlow` +
  `asStateFlow()`).
- `kotlinx.coroutines.flow.flow` di `LiveRepositoryImpl` (builder
  `flow {}` tak dipakai; yang dipakai `flowOf`).

Keduanya dihapus. Perilaku tak berubah; keputusan ini menutup kelas
temuan impor-tak-terpakai secara terverifikasi-habis untuk kode
platform saat ini.

## D43 — Penutupan audit B.8.4: dua putaran bersih berturut-turut (putaran 5–6)

Keputusan penutup: rangkaian audit sesi ini terdiri dari putaran 1
(atomisitas chat/pustaka + isolasi sesi, D39), putaran 2 (Treaty/
dokumen/CI, D40), putaran 3 (fungsi mati, D41), putaran 4 (impor tak
terpakai, D42) — masing-masing menghasilkan temuan yang dikerjakan
penuh dalam PR terpisah dengan CI hijau — diikuti putaran 5 dan 6
dengan **nol temuan**:

- Putaran 5 menyapu kepemilikan resource dan konkurensi: semua
  stream tertutup via `use{}`, satu-satunya scope coroutine berumur
  proses adalah milik repository Live yang hidup seumur aplikasi
  (scope sesi per-Live dibatalkan di `close()`), singleton statis
  tanpa state berbahaya (`DriveAuthBridge` hanya memegang satu
  continuation dengan swap tersinkronisasi + pembersihan saat batal),
  intent hanya ACTION_VIEW browser (D31) dan bridge AuthorizationClient,
  query pencarian terikat parameter, worker periodik ber-constraint
  jaringan + kebijakan KEEP.
- Putaran 6 membaca berkas yang belum terbaca pada putaran sebelumnya
  (`AppModule`, `AiStudioApplication`, `MarkdownServiceImpl`,
  `PreferencesRepositoryImpl`) dan mengulang sapuan nol: tanpa
  TODO/stub, nol impor tak terpakai di kode utama dan tes, nol fungsi
  mati (dua yang tersisa adalah `@Provides` Hilt dan API onboarding
  publik untuk UI).

Dengan dua putaran bersih berturut-turut atas `main` yang sama
(`b6d38c7`, termasuk dua merge UI), syarat B.8.4 terpenuhi dan
hitung audit ditutup. Konvergensi akhir (B.8.10): ketiga workflow
`main` hijau (Android Build, Rust Core CI, UI checks), artefak APK
release terunggah (5.902.512 bytes pada run `50434144216`), dan tidak
ada issue terbuka milik platform (#176 tinggal menunggu sisi UI;
#29 treaty AGP terjadwal; #12/#17/#141 milik UI). Blocker eksternal
sisanya (B-1 Client ID+SHA-1, B-2 keystore opsional, B-6 token Drive
uji, B-7 ABI emulator) terdokumentasi di BLOCKERS.md dan bukan
tunggakan kode.

## D44 — Penulisan sesi parsial via UPDATE kolom (Issue #204, C.5.4)

Konteks: `saveDraft` lama membaca entitas sesi lalu `upsert(copy(draft =
…))` — REPLACE satu baris penuh dari snapshot yang dibaca sesaat
sebelumnya. Di antara baca dan tulis, perubahan lain (judul/model/
settings/interactionId/status sync dari generasi atau updateSession)
dapat tertimpa snapshot basi, dan sesi yang sudah dihapus dapat
terhidupkan kembali. Pola baca-snapshot-tulis yang sama hidup di dua
tempat lain: `clearInteractionId` dan upsert hasil generasi pada
`finalizeSession` (yang terakhir dapat menimpa draf yang disimpan
bersamaan).

Keputusan: penulisan parsial sesi memakai UPDATE kolom DAO
(`ChatSessionDao.updateDraft` ter-scope `accountId`+`id`,
`clearInteractionId`, `updateAfterGeneration` untuk
title/updatedAt/interactionId/syncPending). `saveDraft` tidak lagi
membaca entitas: akun aktif diambil dari `AuthProvider`, lalu satu
UPDATE ter-scope — baris sesi akun lain dan baris yang sudah terhapus
memperoleh nol baris terpengaruh, isolasi menjadi struktural di SQL,
bukan pemeriksaan baca. `clearInteractionId` dan finalisasi generasi
menulis hanya kolomnya masing-masing di dalam transaksi yang sama
seperti sebelumnya; bacaan yang masih diperlukan (judul awal,
driveFileId, syncPending pada finalisasi) tetap dilakukan. Tanpa
perubahan kontrak, skema, atau perilaku yang terlihat pengguna.

Tes: `saveDraft_afterTitleUpdate_preservesTitleAndSavesDraft`,
`saveDraft_afterOwnerSignOut_doesNotResurrectSession`,
`saveDraft_preCancelled_throwsAndLeavesDraftUnchanged`,
`saveDraft_survivesStreamFinalize` (draf utuh sesudah finalisasi;
judul otomatis tetap diterapkan). Interleaving sejati di tengah
panggilan tak dapat dipaksakan deterministik dengan Room in-memory —
jaminan diberikan konstruksi UPDATE tunggal ter-scope.

## D45 — Smoke emulator arm64 via workflow_dispatch (B-7 ditutup sebagian)

Keputusan D20 menolak image arm64 di runner x86_64 (emulasi qemu murni,
boot >10 menit, rapuh sebagai gerbang CI). Jalur macOS ternyata jalan
buntu: enam dispatch percobaan membuktikan semua label macOS menolak
boot arm64 dengan `HVF error: HV_UNSUPPORTED` (nested virtualization
tidak tersedia di host GitHub per Desember 2026; terbaca dari log boot
emulator sendiri, bukan tebakan). Jalur yang terbukti berhasil adalah
`ubuntu-latest` + KVM (`sudo chmod 666 /dev/kvm`; accel-check:
"KVM version 12 is installed and usable") menjalankan image `x86_64`
API 35 `google_apis` yang menyertakan native bridge ARM
(`libndk_translation.so`, `abilist=x86_64,arm64-v8a`): APK arm64-only
terpasang dan `libaistudio_core.so` termuat lewat terjemahan, sehingga
jalur produksi penuh MainActivity → Hilt → `RustCoreFactory.create` →
Room benar-benar tereksekusi di runtime Android nyata. Emulator
dikelola manual dalam skrip workflow (boot-wait action
emulator-runner terbukti timeout tanpa visibilitas penyebab; emulator
37.x juga menolak flag lama `-no-boot-animation`), dengan tunggu
berbatas dan telemetri per tahap sebagai anotasi CI. Job
`emulator-smoke` hanya berjalan dari `workflow_dispatch`: pasang APK
debug, ukur cold start `am start -W`, verifikasi proses hidup, lalu
`connectedDebugAndroidTest` menjalankan `MainActivitySmokeTest`;
logcat dan laporan terunggah sebagai artefak. Run bukti pertama:
`50537814941` success (boot ~60 dtk; cold start TotalTime 5429 ms —
angka emulator, bukan perangkat). Job build PR juga kini mengompilasi
`assembleDebugAndroidTest`. Job dispatch adalah verifikasi manual
terjadwal, bukan penahan merge PR. B-7 menyisakan hanya perangkat
fisik nyata (infrastruktur pemilik proyek).

## D46 — Migrasi AGP 9.5.3 + Gradle 9.6.0 dengan opt-out beregister (sisi platform Issue #29)

Platform mengeksekusi bagiannya dari migrasi treaty #29: katalog
`agp = "9.5.3"`, wrapper Gradle 9.6.0 (pasangan minimum/default resmi
AGP 9.5; NDK 28.2.13676358 dan Build Tools 36.0.0 sudah selaras).
Built-in Kotlin AGP 9 menuntut penghapusan plugin
`org.jetbrains.kotlin.android` dari semua modul — termasuk
rustbridge/ui/designsystem milik agen lain (Treaty B.2) — sehingga
sisi platform memakai opt-out resmi di `gradle.properties`:
`android.builtInKotlin=false`, `android.newDsl=false`, dan
`android.sourceset.disallowProvider=false` (pola Provider
`rustbridge/build.gradle.kts:25` ditolak AGP 9 tanpa opt-out). Seluruh
pipeline hijau di stack baru (tes semua modul, lint, assemble,
config-cache, buildRust). Penghapusan opt-out adalah langkah sesi
treaty berikutnya, dirinci di
`docs/agents/platform/TREATY_REQUEST_AGP95.md`: cabut plugin
kotlin-android di semua modul, migrasi `kotlinOptions` →
`compilerOptions` (baru `:app`/`:platform`), nilai ulang
`enableAggregatingTask` Hilt (D15).

## D47 — CAS revisi templat atomik + Room v5 (Issue #245, amandemen treaty 0004)

Amandemen treaty 0004 (PR #264, label `treaty-amendment`) menambah
`PromptTemplate.revision` (default 0 = belum tersimpan / bawaan polos),
tipe hasil `TemplateSaveResult`/`TemplateDeleteResult`, dan metode
interface `saveIfUnchanged`/`deleteIfUnchanged` dengan badan default
non-atomik agar implementer lama tetap kompilasi. Implementasi
produksi PLATFORM (PR #265) meng-override secara atomik:

- Room v4 → v5 (`MIGRATION_4_5`): kolom `revision` pada `templates`
  dan `template_tombstones`, default 1 untuk baris lama. Berkas
  `5.json` belum dikomit — identity hash Room tidak dapat
  direproduksi manual dari sandbox; akan digenerate build lokal
  berikutnya. Tes migrasi memakai DDL persis 4.json.
- Revisi naik monoton (+1 di atas revisi efektif, termasuk
  tombstone) pada setiap mutasi, juga di jalur lama `save`/`delete`,
  sehingga perubahan intervening apa pun — termasuk yang kembali
  identik kontennya — terdeteksi sebagai `Conflict` oleh CAS.
- `saveIfUnchanged`: SQL CAS dalam satu transaksi; jalur insert
  hanya bila revisi efektif (tombstone, atau 0 bila absen penuh)
  sama dengan harapan (pembuatan baru / kebangkitan teramati).
- `deleteIfUnchanged`: CAS SQL untuk override; bawaan polos
  ditombstone tepat bila harapan 0; tombstone adalah `Conflict`;
  tanpa akun aktif `Conflict` (tidak mengklaim Deleted palsu).

Pelajaran CI: binding parameter bertipe converter (`RunSettings`)
langsung di `@Query` UPDATE memicu KSP `PROCESSING_ERROR`;
DAO meneruskan JSON string ter-encode (`PartCodec.encodeSettings`)
dan revisi baru dihitung di Kotlin. Diagnostik workflow kini juga
menangkap baris `[ksp]`/`Caused by:` pada komentar PR.

Tes: 14 tes baru `PlatformRepositoriesTest` (balapan bersamaan,
basi, identik-konten, ganti akun, restart DB berkas, batal,
tanpa akun, kebangkitan id) + 1 tes migrasi v4→v5. Adopsi metode
CAS oleh UI adalah tindak lanjut agen UI; metode lama tak berubah
semantiknya.

## D48 — Migrasi built-in Kotlin per modul (Issue #29, amandemen treaty 0005)

Panduan resmi AGP mendukung migrasi modul-per-modul: opt-out global
`android.builtInKotlin=false` tetap aktif, modul yang bermigrasi
menerapkan `com.android.built-in-kotlin` (versi katalog = AGP) dan
mencabut `org.jetbrains.kotlin.android` hanya di modulnya. Urutan
treaty (amandemen 0005): PLATFORM (`:contract`, `:platform`, `:app`)
→ UI (`:ui`, `:designsystem`) → RUST (`:rustbridge` + Variant API
untuk pola Provider SourceSet baris 25) → langkah final platform
mencabut opt-out global + alias `kotlin-android` dan menilai ulang
`enableAggregatingTask` Hilt (D15). Gerbang tiap langkah: pipeline
penuh hijau; langkah final wajib Emulator Smoke dispatch hijau.
Bagian platform dikerjakan pada PR implementasi D48; langkah UI/RUST
diterbitkan sebagai issue per pemilik agar B.2 tetap utuh.

## D49 — Revisi penghapusan dipertahankan untuk semua id (anti-ABA CAS, Issue #276)

Tinjauan atas D47 menemukan lubang ABA: `delete()`/`deleteIfUnchanged()`
lama hanya menombstone id bawaan, sehingga templat pengguna non-bawaan
yang dihapus lalu dibuat ulang menerima revisi 1 lagi — snapshot basi
ber-revisi 1 dari sebelum penghapusan dapat menimpa/menghapus
penggantinya, melanggar monotonisitas amandemen 0004. Perbaikan:
tombstone ditulis untuk SETIAP penghapusan berhasil (legacy maupun
CAS) di revisi efektif + 1; `deleteIfUnchanged` atas id yang tidak
pernah ada kini `Conflict` dan tidak menulis tombstone. Pembuatan
ulang (legacy `save` maupun CAS) wajib melewati revisi tombstone.
Tes: ABA jalur legacy dan CAS, tombstone rev 2 teramati, id hilang
Conflict — di `PlatformRepositoriesTest`. Fake UI (#268) sudah
melindungi skenario ini di sisinya; kini implementasi Room setara.

## D50 — Token submisi klien untuk korelasi kirim chat (Issue #283, amandemen treaty 0006)

Heuristik konten UI (#282) untuk membersihkan draf tidak dapat
membedakan kirim identik tumpang-tindih maupun ack tertunda.
Amandemen 0006 menambah secara aditif `ChatMessage.clientSubmissionId`
dan overload `send(..., clientSubmissionId)` ber-badan-default.
Implementasi produksi PLATFORM (PR berikutnya): persist token pada
pesan pengguna (Room v6), echo di riwayat/event, idempotensi
(sessionId, token) tanpa duplikat, token bertahan saat generasi
dibatalkan, terisolasi per sesi/akun; token tidak masuk JSON Drive.
Adopsi UI (generate token + korelasi eksak menggantikan heuristik)
adalah langkah pemilik UI terpisah.

## D51 — Langkah final migrasi built-in Kotlin AGP 9 + Hilt 2.60.1 (Issue #29, amandemen treaty 0005)

Setelah langkah UI (PR #303) dan RUST (PR #306) — binding UniFFI
kini via Variant API `addStaticSourceDirectory` karena
`addGeneratedSourceDirectory` gagal menyimpulkan task produsen
`Exec` dari `DirectoryProperty` lepas ("Cannot convert ... to a
task") — langkah final platform (PR #310) mencabut ketiga opt-out
global transisi (`android.builtInKotlin`, `android.newDsl`,
`android.sourceset.disallowProvider`), aplikasi plugin
`com.android.built-in-kotlin` dari modul platform, dan alias
`kotlin-android`. Percobaan pertama membuktikan Hilt 2.56.2 tidak
dapat diterapkan pada new DSL AGP 9 ("Android BaseExtension not
found", dagger#4944/#5083); Hilt dinaikkan ke **2.60.1** (rilis
pertama berdukungan AGP 9, mensyaratkan AGP >= 9.0/Gradle >= 9.1).
Nilai ulang D15: `enableAggregatingTask=false` dicabut — kegagalan
dagger#4976 terjadi di Gradle 8.14; CI penuh PR #310 hijau
(Build & Test APK, ui, rust-core) membuktikan task agregasi dan
seluruh suite Robolectric hijau di stack AGP 9.5.3/Gradle 9.6.0.
Sisa penutup #29 (urutan B.2): PR [ui]/[rust] mencabut baris plugin
builtin di modulnya, PR platform mencabut deklarasi root + alias
katalog builtin, dan Emulator Smoke dispatch hijau.

