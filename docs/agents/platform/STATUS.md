# STATUS — Agen Platform

Master prompt 2 (Agen Platform) tersimpan utuh di `MASTER_PROMPT_2_AGEN_PLATFORM.md`
folder ini sejak commit pertama sesi. Repo `main` saat mulai hanya berisi
`LICENSE`, sehingga sesuai B.3a agen ini adalah penulis scaffold pertama:
modul `:contract` persis Treaty B.5, stub bertanda `STUB-OWNER` untuk RUST/UI,
implementasi penuh `:platform` (Room, Keystore, Credential Manager, Drive,
live audio/kamera, chat, media, artefak, diagnostik) dan `:app` perakit APK,
plus CI `android-build.yml`/`ownership-guard.yml` dan dokumentasi GCP.
Toolchain dipin dari riset Desember 2026 (`RESEARCH.md`/`DECISIONS.md`);
sandbox sesi tidak memiliki JDK/Android SDK sehingga bukti build diambil
dari GitHub Actions (B.8.6) — status akhir (hijau/merah + tautan run)
ditulis di `FINAL_REPORT.md` setelah CI memberi bukti.

## Addendum — teks parsial pada pembatalan native

PR [#286](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/286) (`911261c`) menambahkan pemulihan suffix dari `CoreError.Cancelled.partialText` bila teks yang telah dikonsumsi adalah prefix-nya. Snapshot berbeda atau lebih pendek tidak menimpa teks yang sudah diterima. Tes repositori memeriksa event dan persistensi Room untuk lima kasus; [Android Build #50576869677](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50576869677) lulus unit test semua modul, build APK, ownership dan secret scan; emulator smoke khusus dispatch dilewati. Ini tidak menyelamatkan callback native yang datang setelah pembatalan kolektor Kotlin dan bukan bukti perangkat/layanan nyata. Issue #176 tetap terbuka untuk verifikasi lintas komponen.

## Status akhir (17 Des 2026) — SELESAI

- PR #2 **ter-merge ke `main`** (`c7962c4`); CI push-to-main hijau penuh:
  `assembleRelease` + R8, verifikasi arm64-only, artefak rilis terunggah,
  skema Room ter-commit otomatis (`bd85e96`). Rust Core CI di `main` hijau.
- Scaffold final di `main`: RUST (PR #5/#6/#8/#10) + platform (PR #2).
  Branch platform di-rebase ke scaffold RUST sebelum merge (D14).
- Bukti & audit lengkap: `FINAL_REPORT.md`. Tersisa milik agen lain:
  layar UI (Issue #12 `for:ui`), catatan RUST (Issue #11 `for:rust`),
  Client ID Web + keystore release pemilik proyek (BLOCKERS B-1/B-2).

## Status final pasca-audit (17 Des 2026) — backlog platform kosong

- PR lanjutan ter-merge dengan CI hijau: #14 Room/CameraX (D16), #19
  build-cache + bukti configuration-cache terblokir (D17), #24
  configuration-cache ON (D18), #25 secret-scan gitleaks + ukuran APK
  (C.11.3/C.11.5), #26 tes graf :app + retry 401 (D19), #30 audit
  workflow C.8.3 + terminalisasi BACKLOG (D20/B-7).
- Bukti utama di `main`: run push hijau berulang; artefak
  `app-release-apk` 3.859.601 bytes (3,68 MB) pada run `50124408280`;
  `.so` hanya `lib/arm64-v8a/`; secret-scan bersih atas seluruh riwayat.
- Dua putaran audit diri penuh (B.8.4) bersih — rinciannya di
  `BACKLOG.md` butir terakhir dan Addendum `FINAL_REPORT.md`.
- `gradle.properties`: `org.gradle.caching=true` +
  `org.gradle.configuration-cache=true` (keduanya aman & terbukti CI).
- Di luar wewenang platform (terdokumentasi, bukan tunggakan): B-1
  Client ID+SHA-1, B-2 keystore opsional, B-4 layar UI (Issue #12),
  B-6 token uji 7 hari, AGP 9.5 treaty (Issue #29), instrumentasi
  emulator (B-7, blocker ABI).
- BACKLOG platform: **kosong** (semua butir `[x]`; yang terakhir adalah
  butir dua putaran audit itu sendiri).

## Status lanjutan (18 Des 2026) — koreksi backlog dituntaskan

- Atas koreksi pemilik proyek ("lanjutkan sesuai master prompt"), seluruh
  Bagian C diaudit ulang terhadap repo dan tiga issue lintas-agen yang
  terbuka dituntaskan berurutan: **#16** (PR #38), **#9 + #4** (PR #39),
  **#32** (PR #41, amandemen treaty 0001 + Room v2). RUST menindaklanjuti
  kapabilitas model (PR #46).
- Celah C.5 yang ditemukan audit ulang kini tertutup: refresh model
  berkala via WorkManager (`ModelRefreshWorker`) dan sesi Live yang
  menutup dirinya saat aplikasi masuk latar (PR #43, D23). Pencarian
  sesi diputuskan berbasis judul terindeks (D22).
- UI sungguhan kini di `main` (PR #20) — seluruh klaim lama tentang stub
  `AiStudioAppRoot` pada dokumen platform ini dan BACKLOG telah
  diperbarui; konvergensi CI `main` (Android Build, Rust Core, UI checks)
  dipantau hijau sebelum penutupan.
- BACKLOG platform tetap kosong; dua putaran audit diri sesi ini
  (kode + treaty/dokumen) bersih dengan temuan-temuan di atas sudah
  dikerjakan, bukan hanya dicatat.

## Lanjutan (sesi baru, audit B.8.4 atas `main` terkini) — D24

- Audit ulang menguji jalur FileProvider (C.6) secara end-to-end:
  deklarasi ternyata sudah terpasang benar di manifest library
  `:platform` (diwarisi `:app` via merger; paths hanya
  `artifacts/`+`web/`), tetapi tidak ada tes yang menguncinya —
  ditambahkan tes penjaga merged-manifest
  `FileProviderManifestTest`. Deklarasi duplikat di `:app` sempat
  dicoba dan dibatalkan setelah CI membuktikan kegagalan merger.
  Sekalian: keep proguard `AiStudioDatabase_Impl`, smoke-check dex
  R8 di CI (C.4), pembatasan langkah diagnostik CI ke `failure()`
  (hemat kuota, C.8.3), dan blok FAILURE pada komentar diagnostik
  CI. Rincian: DECISIONS D24, FINAL_REPORT Addendum-3.
- Selebihnya terverifikasi tetap bersih: tidak ada TODO/stub,
  UI memakai pencarian sesi berbasis judul sesuai D22, backlog
  kosong, tidak ada issue terbuka milik platform (#29 treaty
  terjadwal, #17 RUST→UI, #12 for:ui).

## Lanjutan (sesi berikutnya) — reset state akun (C.5.1, D25)

- Celah isolasi diperbaiki: `switchTo`/`signOut` kini membatalkan
  stream chat aktif (join; parsial tetap tersimpan) dan menutup
  sesi Live akun lama via hook `onAccountStateReset` dari
  `PlatformFactory`, sebelum state akun lain disentuh/dihapus.
  Sebelumnya pekerjaan akun lama bisa terus berjalan di bawah
  akun baru. Tes regresi memakai model `fake-slow` baru.
- Dependensi WorkManager tak terpakai dihapus dari `:platform`
  (B.8.7). Rincian: DECISIONS D25, FINAL_REPORT Addendum-4.
- Audit lain bersih: batal `linkDrive` ramah berbahasa Indonesia,
  JPEG Live ter-throttle, `SyncQueue` diproses, diagnostik
  lengkap, kontrak tak berubah oleh RUST #61/#67.

## Lanjutan (sesi berikutnya) — mode drive.file (D26)

- `LibraryRepositoryImpl.sync()` kini memeriksa mode scope akun:
  pada `DRIVE_FILE_ONLY` sinkron berhenti anggun (tanpa panggilan
  Drive) dengan pesan pengarah ke impor/ekspor JSON manual —
  sebelumnya selalu mencoba folder yang tak mungkin terlihat
  pada scope itu. Antrean sync dipertahankan untuk penautan
  ulang scope penuh. Tes regresi + counter panggilan fake.
- Komentar SPI `camera-camera2` ditambahkan di build platform
  agar tidak terhapus keliru sebagai "tak terpakai".
- Terverifikasi bersih: `paths:` CI lengkap per C.8.1, tes
  `export()` artefak ada, degradasi izin kamera Live anggun.
  Rincian: DECISIONS D26, FINAL_REPORT Addendum-5.

## Lanjutan (sesi berikutnya) — activateAccount + isolasi delete + DataStore (D27)

- Celah isolasi lanjutan D25 ditutup: `signIn` kini memakai
  helper bersama `activateAccount` (reset hanya bila akun
  benar-benar berganti), hapus templat dan hapus sesi kini
  ter-scope ke akun aktif (C.5.3), dan `Preferences.ui` jatuh ke
  default bila berkas DataStore korup alih-alih menghentikan UI.
- Dependensi tes `androidx.test.ext:junit` tak terpakai dihapus
  dari `:platform`. Empat tes regresi baru.
- Terverifikasi bersih: Flow per-akun semua reaktif via
  `observeActive().flatMapLatest`; `clearAccount` sinkron tuntas;
  kegagalan `signIn` semua berbahasa Indonesia; workflow
  ui-checks lengkap tak perlu eskalasi. Rincian: DECISIONS D27,
  FINAL_REPORT Addendum-6.

## Lanjutan (sesi berikutnya) — akhir sesi Live dari server (D28)

- `LiveSession` kini menutup diri (Failed ke UI + `close()`)
  bila aliran events inti selesai tanpa kegagalan — sebelumnya
  mikrofon/kamera terus berjalan ke kanal yang berakhir.
  `FakeLiveChannel` diselaraskan ke semantik aliran-terbuka
  kanal nyata (+ mode selesai-segera opt-in); tes regresi baru.
- Terverifikasi bersih: CODEOWNERS = tabel B.2 persis, delegasi
  Markdown murni, loop Live terikat penutupan yang benar, dan
  master prompt terlampir identik dengan salinan repo.
  Rincian: DECISIONS D28, FINAL_REPORT Addendum-7.

## Lanjutan — treaty 0002 sisi platform (D29)

- `supportsLive` kini mengalir end-to-end di platform: kolom
  `model_cache` + Room v3 + `MIGRATION_2_3` + mapping dua arah
  `ModelRepositoryImpl` + model fake `fake-live` + tes
  kapabilitas/round-trip/migrasi. Sisi RUST (`supports_live`
  di DTO & klasifikasi) menyusul via PR rust sesuai amandemen;
  sampai itu nilai `false` diteruskan seperti sebelumnya.
  Rincian: DECISIONS D29, FINAL_REPORT Addendum-8.

## Lanjutan — Issue #97 (D30)

- `exportJson` kini terisolasi per akun aktif seperti
  `importJson`/`deleteSession`: tanpa akun aktif ditolak,
  sesi akun lain ditolak sebagai "tidak ditemukan". Tes
  regresi baru kedua-duanya.

## Lanjutan — Issue #93 (D31)

- `openInExternalBrowser` tidak lagi menelan semua exception:
  kegagalan persiapan/penangan/keamanan terpropagasi sebagai
  `CoreError` generik tanpa path/konten, sehingga UI dapat
  memberi umpan balik.

## Lanjutan — Issue #147 (D33)

- Templat bawaan kini berperilaku override per akun: edit bawaan
  tampil sebagai versi akun itu, hapus bawaan bertahan lewat
  tombstone, dan PK komposit `(id, accountId)` (Room v4) menutup
  penimpaan templat antar-akun ber-id sama. Treaty 0002
  (`supportsLive`) terverifikasi sudah terpasang penuh di `main`
  (D29) — sesi ini tidak mengubahnya.

## Lanjutan — Issue #165 (D34)

- Observasi & ekspor artefak kini ter-scope akun aktif di
  repository (bukan hanya guard UI): mengikuti pergantian akun,
  menolak sesi akun lain/tak dikenal tanpa membocorkan
  keberadaannya, dan ZIP ditulis atomik (tmp→rename) dengan
  validasi ulang akun sebelum URI diserahkan.

## Lanjutan — Issue #107 (D35)

- Siklus hidup Live tahan batal: startup yang gagal/batal setelah
  kanal inti diperoleh membersihkan sesi sebelum gagal diteruskan;
  `close()` kini berbatas 3 detik di IO (termasuk transport yang
  memblokir thread) dan selalu membatalkan scope worker.

## Lanjutan — Issue #176 / treaty 0003 (D36)

- Wrapper sesi Live kini mendelegasikan sinyal aktivitas manual
  (kapabilitas + begin/end) ke kanal inti sesuai amandemen 0003;
  fake merekam panggilan dan menolak tanpa opt-in config.

## Lanjutan — Issue #90 (D37)

- `createSession` kini atomik terhadap pembatalan: baris sesi +
  antrean sync dalam satu transaksi Room dengan `ensureActive()`
  di dalamnya — batal sebelum ID kembali menggugurkan keduanya,
  tak ada sesi yatim yang tak teridentifikasi UI.

## Lanjutan — Issue #130 (D32)

- Simpan galeri bersih saat gagal: baris MediaStore pending
  dihapus pada kegagalan stream/tulis/publikasi, hasil
  `update` divalidasi, dan berkas parsial jalur lama dihapus.

## Lanjutan — Issue #182 (D38)

- Operasi multi-tulis templat kini atomik: `save` (upsert override +
  hapus tombstone) dan `delete` (hapus baris + tulis tombstone) berjalan
  dalam satu transaksi Room dengan `ensureActive()` — batal/gagal di
  tengah tidak lagi dapat membuat bawaan asli muncul kembali atau
  mengekspos keadaan setengah ke pengamat Flow. Penghapusan data akun
  saat `signOut` dan `activateAccount` sekelas ikut ditransaksikan.
  Delapan tes regresi baru (batal, observasi emisi, interleaving
  lintas akun).

## Lanjutan — Audit B.8.4 putaran 1 (D39)

- Putaran audit penuh pertama atas `main` terkini menemukan dan
  menutup kelas atomisitas yang sama dengan #90/#182 di chat dan
  pustaka: `deleteSession`, pemotongan riwayat regenerate/edit,
  `updateSession`, impor/penimpaan/salinan konflik, dan metadata push —
  kini masing-masing satu transaksi Room + `ensureActive()`.
- Isolasi kepemilikan sesi (C.5.3) dilengkapi setara D30/D34:
  `messages()` ter-scope akun aktif; `send`/`regenerate`/`editAndRerun`
  menolak sesi akun lain sebagai tidak ditemukan sebelum penulisan;
  draf, hitung token, dan update mengabaikan sesi akun lain. 13 tes
  regresi baru; metode DAO mati `deleteFrom` dihapus.
- Sapuan lain bersih (TODO/catch/loop Live/indeks/diagnostik).

## Lanjutan — Audit B.8.4 putaran 2 (D40)

- Putaran Treaty/dokumen/CI atas `main` hasil D39: kontrak tak berubah
  sejak treaty 0003, DECISIONS D1–D39 berurutan, versi RESEARCH cocok
  katalog, workflow dan README lengkap per C.8/C.9. Dua temuan minor
  diperbaiki: langkah diagnostik CI yang kembali `always()` (melawan
  keputusan D24) dibatasi `failure()` lagi, dan dua entri katalog mati
  (`androidx-compose-ui`, `androidx-junit` + versinya) dihapus.

## Lanjutan — Audit B.8.4 putaran 3 (D41)

- Sudut baru disapu bersih: metode default kontrak, pemakaian fungsi
  lintas modul, cakupan field codec, bahasa pesan error, ketiadaan
  log/pola rahasia, aturan backup, rantai migrasi 1→4. Temuan tunggal
  berupa dua helper mati (`AuthProvider.activeAuth`,
  `AccountRepositoryImpl.webClientId`) dihapus; permukaan onboarding
  `PlatformFactory.setOnboardingWebClientId` dipertahankan untuk UI.

## Lanjutan — Audit B.8.4 putaran 4 (D42)

- Pemetaan C.7 lengkap ke tes nyata; threading bersih (tanpa
  GlobalScope/`!!`/blocking di main). Sapuan impor menemukan tepat
  dua impor tak terpakai di kode utama (nol di tes) — dihapus.
  Kelas temuan ini kini tertutup terverifikasi-habis.

## Lanjutan — Audit B.8.4 putaran 5–6 BERSIH; konvergensi akhir (D43)

- Putaran 5 (resource/konkurensi) dan putaran 6 (berkas belum terbaca +
  sapuan nol ulang) keduanya **tanpa temuan** — syarat dua putaran
  bersih berturut-turut terpenuhi; rangkaian enam putaran audit
  sesi ini ditutup.
- Konvergensi `main` (`b6d38c7`): Android Build, Rust Core CI, dan UI
  checks hijau; APK release 5.902.512 bytes (run `50434144216`).
  Tidak ada issue platform terbuka (#176 menunggu UI; #29 treaty;
  #12/#17/#141 milik UI). DoD C.11 terpenuhi; blocker tersisa
  eksternal (B-1/B-2/B-6/B-7 di BLOCKERS.md).

## Lanjutan — Issue #204 (D44)

- `saveDraft` kini UPDATE kolom draft ter-scope akun (tanpa baca
  snapshot): tidak menimpa perubahan sesi bersamaan dan tidak
  menghidupkan sesi terhapus. Pola yang sama untuk
  `clearInteractionId` dan kolom hasil generasi di `finalizeSession`
  (draf selama stream aman). 4 tes regresi baru.

## Lanjutan — B-7 smoke emulator arm64 (D45)

- Job `emulator-smoke` (workflow_dispatch, Ubuntu KVM + image x86_64
  native bridge; macOS HVF terbukti `HV_UNSUPPORTED` di semua label)
  memasang APK debug arm64-only di emulator API 35, mengukur cold
  start (run bukti `50537814941`: TotalTime 5429 ms emulator), dan
  menjalankan smoke launch `MainActivity` nyata
  (`MainActivitySmokeTest` hijau) — verifikasi runtime + native-load
  yang sebelumnya mustahil di CI. Perangkat fisik tetap ranah
  pemilik (B-7c).

## Lanjutan — Migrasi AGP 9.5.3/Gradle 9.6.0 (D46)

- Platform bermigrasi ke AGP 9.5.3 + Gradle 9.6.0 dengan opt-out
  sementara (`builtInKotlin=false`, `newDsl=false`,
  `disallowProvider=false`) agar build script semua modul tetap
  kompatibel tanpa menyentuh wilayah agen lain. #29 sisi platform
  selesai; sisa treaty = built-in Kotlin per modul (request treaty
  diterbitkan, issue tetap terbuka untuk sesi treaty).

## Lanjutan — CAS revisi templat (D47)

- Deteksi konflik templat kini atomik di sisi platform: token
  revisi per (akun, id) + simpan/hapus kondisional (amandemen
  treaty 0004, Room v5). Penjaga observasi UI (#244) tetap berfungsi
  dan dapat dimigrasikan UI ke CAS kapan pun tanpa perubahan
  kontrak lanjutan.

## Lanjutan — Migrasi built-in Kotlin per modul (D48)

- Modul platform (`:contract`, `:platform`, `:app`) bermigrasi ke
  built-in Kotlin AGP 9 (PR implementasi D48) lewat jalur resmi modul-per-modul
  (amandemen treaty 0005); opt-out global dipertahankan sampai UI
  dan RUST menyelesaikan langkahnya. #29 tetap terbuka sampai
  langkah final (pencabutan opt-out global) tuntas.

## Lanjutan — Anti-ABA CAS templat (D49)

- Lubang revisi pada D47 ditutup: penghapusan templat apa pun
  meninggalkan tombstone berrevisi, sehingga snapshot basi tidak
  dapat menyentuh templat pengganti ber-id sama. Issue #276 selesai
  di sisi platform.

## Lanjutan — Token submisi klien chat (D50)

- Kirim chat kini dapat dikorelasikan eksak: token klien terpersist
  pada pesan pengguna (Room v6) dan ter-echo di riwayat; kirim ulang
  bertoken sama tidak menduplikasi pesan pengguna. Issue #283
  selesai di sisi platform; adopsi pemanggilan oleh UI adalah
  langkah pemilik UI berikutnya.

## Lanjutan — Langkah final built-in Kotlin AGP 9 (D51)

- Seluruh modul kini memakai built-in Kotlin AGP 9 tanpa opt-out
  global (PR #310): `android.builtInKotlin`, `android.newDsl`, dan
  `android.sourceset.disallowProvider` dicabut setelah langkah UI
  (#303) dan RUST (#306). Plugin Hilt 2.56.2 terbukti tidak kompatibel
  dengan new DSL ("Android BaseExtension not found"), sehingga Hilt
  dinaikkan ke 2.60.1; `enableAggregatingTask=false` (D15) dicabut
  karena task agregasi hijau di Gradle 9.6 (CI penuh hijau). Sisa
  penutup #29: pencabutan baris plugin builtin per modul UI/RUST,
  kebersihan katalog/root, Emulator Smoke dispatch hijau.

- Penutup #29 tuntas: PR [ui] #312 + [rust] #313 mencabut baris
  plugin builtin per modul, PR platform kebersihan mencabut
  deklarasi root + alias katalog, dan dispatch Emulator Smoke
  hijau (run `50594378727` @ `9b558d30`, SHA main saat dispatch).
  Issue #29 ditutup dengan bukti tersebut.
