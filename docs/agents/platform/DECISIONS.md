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
