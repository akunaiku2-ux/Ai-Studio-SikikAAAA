# RESEARCH — Agen Platform (C.3)

Riset diverifikasi pada Desember 2026 dari halaman release resmi
`developer.android.com` (AGP, Room, CameraX, AndroidX versions) dan metadata
Maven. Prinsip: hanya versi yang benar-benar ter-resolve yang dipin; tidak ada
angka karangan. Bila angka di bawah ini bertabrakan dengan katalog, **katalog
`gradle/libs.versions.toml` yang berlaku** dan file ini wajib diperbarui pada
siklus berikutnya.

## Versi final yang dipin (`gradle/libs.versions.toml`)

| Komponen | Versi dipin | Catatan verifikasi (Des 2026) |
|---|---|---|
| Gradle wrapper | 8.14.8 | Pasangan AGP 8.13.2 (wrapper aktual di `gradle-wrapper.properties`). |
| Android Gradle Plugin | 8.13.0 | Garis stabil terakhir lini 8.x; lihat keputusan AGP 9 di bawah. |
| Kotlin | 2.2.20 | Terakhir stabil lini 2.2 saat pemilihan awal. |
| KSP | 2.2.20-2.0.4 | KSP mengikuti rilis Kotlin; KSP2 menjadi default. |
| Compose BOM | 2025.08.00 | BOM adalah satu-satunya sumber versi Compose anak (material3 dkk.). |
| Core KTX / Activity Compose | 1.17.0 / 1.11.0 | Stabil, ter-resolve di Google Maven. |
| Lifecycle | 2.9.2 | `collectAsState`/Room/WorkManager kompatibel. |
| Coroutines | 1.10.2 | Termasuk `kotlinx-coroutines-test`. |
| Room | 2.7.2 | KSP Kotlin (bukan Java); `exportSchema` + `room.schemaLocation`. Room 2.8.5 (stabil Sep 2026) **sudah dipin** sejak PR #14/DECISIONS D16 — API yang dipakai kode ini stabil antarkedua versi. |
| DataStore Preferences | 1.1.7 | API `preferencesDataStore` stabil; cukup untuk UiPreferences. |
| Credential Manager | 1.5.0 (`credentials` + `credentials-play-services-auth`) | One-Tap `GetGoogleIdOption` + `GoogleIdTokenCredential`. |
| Play Services Auth | 21.3.0 | Menyediakan `Identity.getAuthorizationClient` (AuthorizationClient) untuk token Drive. |
| CameraX | 1.5.1 | `Preview`, `ImageAnalysis.OUTPUT_IMAGE_FORMAT_JPEG`, `ProcessCameraProvider`. Lini 1.7.0 (Nov 2026) kompatibel dan dapat dinaikkan kemudian. |
| WorkManager | 2.10.5 | `CoroutineWorker` untuk sinkron berkala. |
| Hilt | 2.56.2 | Dipakai hanya di `:app` (lihat DECISIONS D2). |
| Splashscreen | 1.0.1 | `installSplashScreen()` + `Theme.SplashScreen`. |
| Robolectric / JUnit | 4.15.1 / 4.13.2 | Tes JVM Android untuk Room/SecureStore tanpa emulator. |

### Soal AGP 9 (penting)

Per Desember 2026, stabil terbaru adalah AGP 9.5.x dengan Gradle ≥ 9.6.
Perubahan besarnya: **AGP 9 mengompilasi Kotlin sendiri** — plugin
`org.jetbrains.kotlin.android` dihapus dari build; compiler plugin Compose dan
KSP tetap terpisah. Itu mengubah berkas build **semua agen sekaligus** sehingga
tidak aman dipilih sepihak oleh satu agen pada scaffold awal (penulis pertama
tidak boleh mengunci tiga agen ke toolchain yang belum terverifikasi terhadap
Hilt/KSP/Room versi Desember 2026). Karena itu scaffold ini memin AGP 8.13
dengan plugin eksplisit, dan migrasi AGP 9 dicatat sebagai item backlog
terkoordinasi (lihat DECISIONS.md D1 dan BACKLOG.md).

## Credential Manager (login One-Tap)

- `GetGoogleIdOption` wajib memakai **Web Client ID** (`setServerClientId`)
  dari proyek GCP yang sama dengan Android Client ID. Tanpa itu login gagal
  konfigurasi — aplikasi menampilkan pesan yang menunjuk ke
  `README_SETUP_GCP.md`.
- Respons `GoogleIdTokenCredential` berisi ID token JWT; klaim `sub`, `email`,
  `name`, `picture` dibaca dari payload (decode Base64URL) untuk profil lokal.
  Token **tidak disimpan** (hanya identitas akun + rahasia per akun terenkripsi).
- `accountId` lokal diturunkan dari `sub` Google yang stabil antarperangkat.

## Drive: scope, consent screen Testing, dan token

- `FULL_DRIVE` = `https://www.googleapis.com/auth/drive` diperlukan untuk
  membaca/memutakhirkan folder **`Google AI Studio`** yang dibuat web
  `aistudio.google.com/prompts` (folder itu bukan milik aplikasi, jadi
  `drive.file` saja **tidak cukup** untuk sinkron dua arah penuh).
  `DRIVE_FILE_ONLY` = `.../auth/drive.file` hanya mengakses berkas buatan
  aplikasi sendiri; mode ini tetap berguna dengan impor/ekspor JSON manual.
- Proyek GCP berstatus OAuth consent **Testing**: hanya pengguna uji yang
  didaftarkan yang dapat memberi izin, dan token untuk scope sensitif
  (`drive`) **kedaluwarsa dalam 7 hari** bagi pengguna uji — pengguna harus
  menghubungkan ulang Drive secara berkala sampai aplikasi terverifikasi
  produksi. Ini keterbatasan platform Google, bukan bug aplikasi.
- Token akses dibaca dari `AuthorizationClient.authorize(...)`. Bila Play
  services menuntut interaksi pengguna, `PendingIntent` diluncurkan lewat
  `DriveAuthBridge` (`MainActivity.onActivityResult`). Penyegaran diam-diam
  (dipakai alur 401 → refresh → coba ulang sekali) hanya berhasil bila izin
  yang sudah ada masih berlaku; bila tidak, pengguna diminta menghubungkan
  ulang — lihat BLOCKERS.md.
- Folder dibuat web AI Studio: bila `driveFindStudioFolder` mengembalikan
  null, aplikasi memberi pesan agar pengguna membuka
  `aistudio.google.com/prompts` sekali.

## Keamanan penyimpanan

- `androidx.security-crypto` (`EncryptedSharedPreferences`) **deprecated**
  pada lini terbaru; pengganti yang direkomendasikan adalah
  `EncryptedFile`/DataStore terenkripsi atau penyimpanan manual dengan kunci
  **Android Keystore**. Platform memilih pola terakhir: kunci AES-256/GCM di
  Keystore (tidak pernah diekspor), ciphertext Base64 di SharedPreferences
  privat per akun, AAD = `accountId:field` sehingga ciphertext tidak dapat
  dipindah antar akun.
- `android:allowBackup="false"` + `dataExtractionRules`/`backup_rules`
  mengecualikan database dan sharedprefs dari backup/transfer perangkat.
- Tidak ada rahasia di log/PR/Git: `GOOGLE_WEB_CLIENT_ID` dari
  `local.properties`/`BuildConfig`/secret CI; keystore release opsional lewat
  secret CI (lihat README_SETUP_GCP.md).

## Izin runtime & perangkat keras

- Mikrofon (`RECORD_AUDIO`) dan kamera (`CAMERA`) adalah izin *dangerous*:
  diminta runtime **hanya saat** fitur Live/preview dipakai, bukan saat
  aplikasi dingin. `LiveRepositoryImpl.start` memeriksa ulang izin dan
  mengembalikan `LiveEvent.Failed` yang jelas bila ditolak.
- AudioRecord memakai `VOICE_COMMUNICATION` (jalur AEC/NS tersedia),
  16 kHz mono PCM16 masuk; AudioTrack 24 kHz mono PCM16 keluar. `Interrupted`
  mem-flush AudioTrack.
- CameraX: preview dirender UI lewat `bindCameraPreview`; frame JPEG untuk
  Live hanya diikat ketika sesi aktif dan `config.withVideo == true`
  (laju dibatasi 400 ms/frame, `KEEP_ONLY_LATEST`).

## Media3 & Coil

Playback media dan pemuatan gambar adalah urusan UI (`:ui` memiliki
`Media3`/`Coil 3` bila dibutuhkan layar sungguhannya). Platform tidak
menambahkan dependensi itu agar tidak ada dependensi tak terpakai (B.8.7):
platform hanya menyediakan URI `MediaStore` yang dapat diputar UI.
