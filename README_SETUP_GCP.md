# README_SETUP_GCP — Agar Login Google & Sinkron Drive Langsung Jalan

Panduan langkah demi langkah menyiapkan **Google Cloud Console** supaya
AI Studio Mobile dapat login (One-Tap), memakai API Key Gemini, dan
menyinkronkan prompt ke folder Drive **"Google AI Studio"**.

Aplikasi hanya memakai **API resmi Google**: Credential Manager untuk
login, API Key milik pengguna sendiri untuk Gemini, dan OAuth
(`AuthorizationClient`) untuk token Drive. Tidak ada scraping sesi.

> Package name tetap di semua langkah: **`app.aistudio.mobile`**

---

## 1. Buat proyek Google Cloud

1. Buka [console.cloud.google.com](https://console.cloud.google.com) →
   dropdown proyek → **New Project**.
2. Beri nama (mis. `AI Studio Mobile`), catat **Project ID**-nya.
3. Aktifkan API yang dibutuhkan:
   **APIs & Services → Library** → aktifkan **Google Drive API**.
   (Gemini Developer API tidak perlu diaktifkan per-proyek — API Key dari
   Google AI Studio langsung dapat dipakai.)

## 2. Android Client ID (package + SHA-1)

Aplikasi Android harus terdaftar dengan **package name** dan **SHA-1**
sertifikat penandatangan. SHA-1 yang berbeda (debug vs release) wajib
didaftarkan sebagai entri terpisah.

### 2a. Ambil SHA-1 debug (mesin pengembangan)

```bash
# macOS/Linux — debug keystore default Android (password: android)
keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android
```

Cari baris `SHA1:`. Di Windows path-nya
`C:\Users\<user>\.android\debug.keystore`.

> Artefak dari CI dibangun dengan keystore debug **sementara milik runner**
> (baru di setiap run, SHA-1-nya selalu berubah) — untuk menguji artefak CI,
> daftarkan SHA-1 keystore release-mu (langkah 2b) dan pakai build release
> yang ditandatangani dengannya. SHA-1 pada langkah 2a berlaku untuk APK
> debug yang kamu bangun sendiri di mesinmu. Aturan emasnya: SHA-1 yang
> didaftarkan harus berasal dari keystore persis yang dipakai membangun APK
> yang akan diuji di perangkat.

### 2b. Ambil SHA-1 release (keystore milikmu)

Biasanya keystore release hanya ada di mesin pemilik (dan di GitHub
Secrets CI sebagai base64):

```bash
keytool -list -v -keystore /path/ke-release.jks -alias <alias> -storepass <password>
```

Bila kelak memakai Play App Signing, SHA-1 yang terdaftar di Play Console
(**Setup → App integrity → App signing key certificate**) juga harus
ditambahkan di sini.

### 2c. Daftarkan

**Credentials → Create Credentials → OAuth client ID → Android**:

- Package name: `app.aistudio.mobile`
- SHA-1: tempel SHA-1 debug → Create.
- Ulangi **sekali lagi** dengan SHA-1 release (Centangan Android kedua).

Dua entri Android (debug + release) dengan package yang sama adalah hal
yang benar dan dibutuhkan.

## 3. Web Client ID (wajib untuk Credential Manager)

**Credentials → Create Credentials → OAuth client ID → Web application**:

- Name: bebas, mis. `AI Studio Mobile Web`.
- Authorized JavaScript origins / redirect URIs: kosongkan (tidak dipakai
  aplikasi native ini).
- Create → salin **Client ID** (berakhiran `.apps.googleusercontent.com`).

Client ID inilah nilai `GOOGLE_WEB_CLIENT_ID`. Tanpa nilai ini One-Tap
login tidak akan berjalan (aplikasi menampilkan pesan yang menunjuk ke
panduan ini — memang disengaja, tidak ada nilai bawaan di Git).

Catatan: saat membuat Android Client di langkah 2, Google kadang
otomatis membuat Web Client dengan nama `Web client (auto created from
API key …)`. Client bawaan itu **juga boleh** dipakai selama berasal
dari proyek yang sama — tetapi agar jelas, buat/temukan Web Client ID
di halaman Credentials dan pakai yang itu secara konsisten.

## 4. OAuth Consent Screen (mode Testing + pengguna uji)

**Google Auth Platform → Branding / Audience (OAuth consent screen)**:

1. User Type: **External**.
2. App name: `AI Studio Mobile`, User support email: email milikmu.
3. **Audience: Publishing status = Testing** (cukup untuk pemakaian
   pribadi/uji). Tambahkan **email Google yang akan login** sebagai
   **Test user** (maksimum 100). Tanpa terdaftar sebagai test user,
   login akan gagal dengan layar "akses diblokir".
4. **Data Access (scopes)**: tambahkan kedua scope Drive:
   - `https://www.googleapis.com/auth/drive`
   - `https://www.googleapis.com/auth/drive.file`

   Klik **Add or remove scopes**, centang kedua scope Drive (Google Drive
   API), simpan. Scope inilah yang diminta aplikasi:
   `FULL_DRIVE` memakai `auth/drive` (sinkron dua arah penuh, termasuk
   folder `Google AI Studio` buatan web), `DRIVE_FILE_ONLY` memakai
   `auth/drive.file`.

### Konsekuensi status Testing yang harus diketahui

- Hanya test user yang dapat memberi izin. Tambahkan email yang akan
  dipakai login ponsel.
- Token untuk scope sensitif (`drive`) bagi test user **kedaluwarsa
  setelah 7 hari**; cukup tekan "hubungkan Drive" lagi di aplikasi.
  Ini perilaku Google untuk aplikasi belum terverifikasi, bukan bug.
- Folder **`Google AI Studio`** dibuat oleh web
  `aistudio.google.com/prompts` pada kunjungan pertama akun. Agar
  sinkron menemukan foldernya, **buka
  [aistudio.google.com/prompts](https://aistudio.google.com/prompts)
  sekali dengan akun yang sama** sebelum sinkron pertama di aplikasi.
- Untuk membuka ke publik tanpa batas pengguna uji/umur token, aplikasi
  harus melewati **verifikasi OAuth** Google (tombol di halaman consent
  screen) — proses manual pemilik, di luar kode aplikasi.

## 5. Isi GOOGLE_WEB_CLIENT_ID & build ulang

Di root repo, buat `local.properties` (sudah di-gitignore):

```properties
GOOGLE_WEB_CLIENT_ID=123456789012-abcdefghijklmnopqrstuvwxyz1234.apps.googleusercontent.com
```

Lalu build ulang (nilai dibaca ke `BuildConfig.GOOGLE_WEB_CLIENT_ID`):

```bash
./scripts/build-rust.sh debug   # bila skrip Rust sudah tersedia
./gradlew clean assembleDebug
./gradlew assembleRelease       # rilis (R8 aktif)
```

Untuk CI, isi GitHub Secret **`GOOGLE_WEB_CLIENT_ID`** dengan nilai yang
sama; workflow Android Build meneruskannya sebagai `-PGOOGLE_WEB_CLIENT_ID`.
Tanpa secret/nilai lokal, build CI tetap hijau (& aplikasi menampilkan
onboarding) — rahasia memang tidak boleh masuk Git.

## 6. API Key Gemini (di dalam aplikasi)

1. Buka [Google AI Studio → Get API key](https://aistudio.google.com/apikey)
   dengan akun yang sama, buat API key.
2. Di aplikasi: masuk dengan Google → tempel API Key pada onboarding/
   pengaturan akun. Aplikasi **memvalidasinya lewat daftar model**
   sebelum menyimpan, dan menyimpannya **terenkripsi per akun**
   (Android Keystore) — tidak pernah ke Git/log.
3. Untuk membuat banyak akun/profil: keluar-masuk akun lain; tiap akun
   punya API Key, token Drive, riwayat, dan drafnya sendiri yang terisolasi.

## 7. Hubungkan Drive di aplikasi (sekali per akun)

1. Setelah login, pilih mode sinkron:
   - **Drive penuh (`drive`)** — direkomendasikan: baca/tulis folder
     `Google AI Studio`, sinkron dua arah.
   - **Hanya berkas aplikasi (`drive.file`)** — fallback: aplikasi hanya
     menyentuh berkas buatannya sendiri; gunakan impor/ekspor JSON
     manual untuk prompt dari web.
2. Setujui layar izin Google. Token disimpan terenkripsi per akun.
3. Tekan **Sinkron**. Pertama kali aplikasi mencari folder
   `Google AI Studio` (langkah 4: buka prompts web sekali bila belum ada).

## 8. Penandatanganan release (opsional, untuk APK rilis sungguhan)

Tanpa langkah ini CI tetap memverifikasi build release dengan kunci debug.

```bash
keytool -genkeypair -v -keystore release.jks -alias aistudio \
  -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 release.jks   # macOS: base64 -i release.jks
```

Simpan `release.jks` **di luar Git** (password manager / penyimpanan aman
pemilik) — jangan pernah commit keystore. Isi GitHub Secrets repo:

| Secret | Isi |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | hasil base64 di atas |
| `RELEASE_STORE_PASSWORD` | password keystore |
| `RELEASE_KEY_ALIAS` | alias (`aistudio`) |
| `RELEASE_KEY_PASSWORD` | password kunci |

Push ke `main` berikutnya akan menandatangani `assembleRelease`
otomatis. Untuk build lokal, cara yang sama: buat
`app/keystore.properties`:

```properties
storeFile=/path/ke/release.jks
storePassword=...
keyAlias=aistudio
keyPassword=...
```

SHA-1 dari keystore ini adalah SHA-1 release pada langkah 2b — pastikan
sudah terdaftar, kalau tidak login di build release akan gagal (error 10).

## 9. Pemecahan masalah umum

| Gejala | Penyebab paling mungkin | Perbaikan |
|---|---|---|
| Login berakhir `DEVELOPER_ERROR` / **error 10** | Package/SHA-1 tidak cocok, atau `GOOGLE_WEB_CLIENT_ID` dari proyek lain/kosong | Daftarkan ulang SHA-1 **persis** dari keystore yang membangun APK (2a/2b); pastikan Web Client ID dari proyek yang sama (3) dan build ulang (5). |
| Sign-in gagal konfigurasi (**12500** / "configuration error") | Web Client ID belum terisi, atau Play services di perangkat belum mutakhir | Isi `local.properties`/secret lalu build ulang; perbarui Google Play services. |
| Tidak ada akun muncul di One-Tap | Email belum jadi **Test user**, atau consent screen belum disimpan | Tambahkan email ke Test users (4), simpan, coba lagi. |
| Layar izin Drive menolak scope | Scope Drive belum ditambahkan di consent screen, atau akun bukan test user | Tambahkan `drive` + `drive.file` di Data Access (4); pastikan akun terdaftar test user; setujui ulang. |
| Folder `Google AI Studio` tidak ditemukan | Folder buatan web belum ada untuk akun itu | Buka [aistudio.google.com/prompts](https://aistudio.google.com/prompts) sekali dengan akun yang sama, lalu sinkron lagi. |
| Sinkron berhenti 401 berulang | Token Drive kedaluwarsa (normal untuk test user: 7 hari) | Hubungkan ulang Drive di aplikasi (langkah 7). |
| API Key ditolak (401) | Key salah/sudah dicabut, atau belum dimasukkan | Buat key baru di AI Studio (6), simpan ulang di aplikasi. |
| Kuota habis (429) | Limit API Key tercapai | Tunggu sesuai pesan aplikasi (retry-after), atau periksa kuota di AI Studio. |

---

Setelah langkah 1–7 selesai, alur normalnya hanya: **login Google →
tempel API Key → hubungkan Drive → sinkron**. Detail alur token &
keterbatasannya didokumentasikan di
[`docs/agents/platform/RESEARCH.md`](docs/agents/platform/RESEARCH.md).
