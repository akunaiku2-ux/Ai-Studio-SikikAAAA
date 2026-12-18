# CI_AUDIT — Audit folder `.github/workflows/` (C.8.3)

Audit baca-saja atas seluruh workflow yang ada di `main` pada saat pengerjaan.
Workflow milik agen lain hanya dilaporkan lewat Issue bila ada temuan; tidak
pernah diedit oleh platform.

## Yang diaudit

| Workflow | Pemilik (B.2) | Cache | Pemicu | Concurrency | Debug/Release |
|---|---|---|---|---|---|
| `android-build.yml` | platform | Gradle `setup-gradle@v4`; Rust `rust-cache@v2` kondisional | `push`→`main`, `pull_request`→`main`, dengan `paths` presisi | grup per-workflow+ref, cancel-in-progress | PR: debug; push main: release+R8 |
| `ownership-guard.yml` | platform | tidak perlu cache | `pull_request`→`main` saja | sama seperti di atas | — (skrip Python, tanpa build) |
| `rust-core.yml` | rust | — | — | — | Belum ada di repo saat audit ini (milik RUST) |
| `ui-checks.yml` | ui | — | — | — | Belum ada di repo saat audit ini (milik UI) |

## Pemeriksaan (instruksi audit CI/CD pemilik proyek)

1. **Cache sesuai teknologi nyata, tanpa ganda yang bentrok** — ✅
   Gradle hanya lewat `gradle/actions/setup-gradle@v4`; `setup-java` tidak
   memakai `cache: 'gradle'`. Rust hanya bila `scripts/build-rust.sh` ada
   (`Swatinem/rust-cache@v2`, `workspaces: rust-core -> target`) plus cache
   biner `cargo-ndk` terpisah yang tidak bertabrakan.
2. **Tanpa pemicu ganda** — ✅ `push` hanya ke `main`, `pull_request` hanya ke
   `main`. `android-build.yml` memakai `paths` berisi modul yang memengaruhi
   APK + workflow itu sendiri, sehingga PR dokumentasi agen lain tidak
   membakar kuota build APK.
3. **Concurrency** — ✅ `group: ${{ github.workflow }}-${{ github.ref }}`,
   `cancel-in-progress: true` pada kedua workflow.
4. **Debug di PR, release hanya di push** — ✅ termasuk langkah Rust
   (`debug` untuk PR, `release` untuk push) dan unggah artefak APK berumur
   pendek (7 hari).
5. **YAML valid** — ✅ divalidasi dengan PyYAML (`yaml.safe_load`) sebelum PR;
   ringkasan teknologi + cache dicantumkan di header komentar workflow dan
   wajib diulang di deskripsi PR.
6. **Permissions minimal** — ✅ `contents: read` (guard juga
   `pull-requests: read` untuk membaca label). Versi action dipin ke rilis
   utama yang dikenal (`actions/checkout@v4`, `actions/setup-java@v4`,
   `gradle/actions/setup-gradle@v4`, `android-actions/setup-android@v3`,
   `actions/cache@v4`, `actions/upload-artifact@v4`). `timeout-minutes`
   terpasang di setiap job.

## Temuan di luar wilayah (hanya dicatat)

- `rust-core.yml` dan `ui-checks.yml` belum ada — masing-masing pemilik
  (RUST/UI) yang membuatnya sesuai B.7. Bila nanti sudah ada, audit ini
  diulang dan temuan dilaporkan sebagai Issue `for:rust`/`for:ui`.
- Label GitHub `scaffold`, `treaty-amendment`, `for:rust`, `for:ui` harus
  ada di repo agar guard dan alur Issue bekerja; pembuatan label adalah
  tindakan repo satu kali (platform membuatnya lewat `gh label create`).

## Audit akhir sesi (17 Des 2026, menyertai FINAL_REPORT.md)

- Push-to-main `android-build.yml` (run 50086446762) **hijau penuh**:
  unit tests, lint, `assembleRelease`+R8, verifikasi arm64-only,
  commit-back skema Room, upload APK release. Rust Core CI di `main` hijau.
- Satu flake jaringan (unduhan android-all Robolectric) sempat menggagalkan
  unit tests di PR; rerun hijau — dicatat agar tidak disalahartikan regresi.
- `permissions` job build kini `contents: write` (hanya untuk commit-back
  skema pada push ke `main`) + `pull-requests: write` (komentar diagnostik);
  tidak ada kredensial lain di job ini.
- Komentar diagnostik PR kini memuat baris error kompilasi, error lint,
  suite tes gagal dari XML, dan ekor log — kegagalan tidak lagi senyap.

## Audit ulang folder `.github/workflows/` (C.8.3, 17 Des 2026 — pasca-RUST)

Folder kini berisi tiga workflow; diverifikasi tidak ada konflik atau
duplikasi berbahaya:

| Workflow | Pemilik | Pemicu | Job |
|---|---|---|---|
| `android-build.yml` | Platform | push+PR ke `main` (path filter semua modul + gradle + dirinya) | `build`, `secret-scan` |
| `rust-core.yml` | RUST | push+PR ke `main` (path filter rust-core/rustbridge/skrip) | `rust-checks`, `android-bridge` |
| `ownership-guard.yml` | Treaty | PR ke `main` | `guard` |

Temuan:

1. **Tidak ada tabrakan nama artefak.** `android-build.yml` mengunggah
   `app-debug-apk`, `app-release-apk`, `room-schemas`; `rust-core.yml`
   mengunggah `libaistudio_core-arm64-v8a-{debug,release}` dan
   `rustbridge-junit-report`.
2. **Overlap kompilasi Rust adalah desain, bukan konflik (D11).**
   `rust-core.yml:android-bridge` menjalankan `scripts/build-rust.sh`
   lalu mengompilasi/menguji `:rustbridge` dengan `-PskipRustBuild`;
   `android-build.yml` menjalankan skrip yang sama secara kondisional
   bila `.so` belum ada lalu membangun APK penuh. Keduanya memakai
   `Swatinem/rust-cache` sehingga biayanya terbatas; dan sejak perbaikan
   RUST (`613903f`) kompatibel configuration-cache di kedua sisi.
3. **Permissions terkecil per berkas.** `android-build.yml`:
   `contents: write` hanya untuk commit-back skema Room saat push ke
   `main` + `pull-requests: write` untuk komentar diagnostik;
   `secret-scan` read-only. `rust-core.yml` dan ownership-guard
   read-only (guard ditambah `pull-requests: read` untuk label).
4. **Concurrency** dengan `cancel-in-progress` terpasang di ketiga
   workflow — run usang dibatalkan, tidak menumpuk.
5. **Path filter sehat**: perubahan docs tidak memicu build; perubahan
   workflow sendiri selalu memicu workflow-nya.
6. **Versi action menyimpang antar-wilayah** (checkout v4 di
   platform/treaty vs v7 di RUST; setup-java v4 vs v6). CI menandai v4
   sebagai Node20-deprecated (dipaksa runtime Node24, tetap berfungsi).
   Platform menaikkan `actions/checkout` dan `actions/setup-java` di
   `android-build.yml` ke v5 (berkas wilayah platform); berkas agen
   lain tidak disentuh — penyeragaman penuh adalah urusan treaty.
7. `ui-checks.yml` dari agen UI masih belum ada di folder; bila UI
   membuatnya, audit ini diulang untuk berkas tersebut (catatan lama).

## Addendum audit folder workflow (18 Des 2026 — pasca koreksi)

- **`ui-checks.yml` kini ada di `main`** (workflow agen UI, berjalan pada
  push/PR yang relevan) — catatan audit pertama "belum ada" kedaluwarsa.
  Struktur ketiga workflow lain tidak berubah; tidak ada temuan baru pada
  berkas milik agen lain.
- **Ownership Guard kini mendukung branch `arena/*`** (PR #39, Issue #9):
  pemilik ditentukan dari awalan judul `[rust]`/`[platform]`/`[ui]`
  dengan fallback inferensi file berubah. PR Arena dari ketiga agen kini
  lolos guard sesuai pemilik judulnya.
- **`android-build.yml`**: `testDebugUnitTest`/`lintDebug` kini memakai
  `-PskipRustBuild` setelah step `build-rust.sh` eksplisit (PR #39), dan
  `checkout@v5`/`setup-java@v5` (PR #30) — dua temuan biaya CI dari audit
  sebelumnya tuntas.
