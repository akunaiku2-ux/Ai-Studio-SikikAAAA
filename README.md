# AI Studio Mobile

Aplikasi Android **100% native (arm64-v8a)** untuk memakai fitur
[Google AI Studio](https://aistudio.google.com) dari ponsel: chat Gemini
streaming, model multimoda, Live (audio/video), media, dan sinkronisasi
perpustakaan prompt ke folder Drive **"Google AI Studio"**.

Arsitektur *Hybrid Native Dual-Layer*:

- **Inti Rust** — `libaistudio_core.so` (`aarch64-linux-android`) lewat
  `cargo-ndk` + UniFFI (async + callback ke Kotlin). Semua jalur data memakai
  **API resmi Google** (Gemini Developer API, Drive REST v3 lewat Rust,
  Credential Manager, AuthorizationClient). Tidak ada scraping cookie sesi
  dan tidak ada RPC tertutup.
- **Antarmuka** — Kotlin + Jetpack Compose **Material 3 Expressive**, tanpa
  WebView/CustomTabs sebagai UI utama.
- **Zero secret leak** — tidak ada API Key, token, atau Web Client ID di Git.
  Nilai dibaca dari `local.properties` / `BuildConfig` / GitHub Secrets.

> Status: lihat `docs/agents/platform/STATUS.md` dan `FINAL_REPORT.md`.
> Login Google + sinkron Drive butuh penyiapan sekali di Google Cloud
> Console — ikuti **[README_SETUP_GCP.md](README_SETUP_GCP.md)**.

## Peta modul (Treaty B.2/B.3)

| Modul | Pemilik | Isi |
|---|---|---|
| `:contract` | bersama (amandemen B.6) | Tipe & antarmuka beku Treaty B.5: `CoreGateway`, repository, model, error |
| `:rustbridge` | RUST | `RustCoreFactory` — implementasi `CoreGateway` via UniFFI |
| `:designsystem` | UI | Sistem desain Material 3 Expressive |
| `:ui` | UI | Layar Compose; titik masuk `AiStudioAppRoot(deps)` |
| `:platform` | PLATFORM | Room offline-first, Keystore, Credential Manager, Drive auth, audio/kamera live, semua repository, `PlatformFactory` |
| `:app` | PLATFORM | Perakit APK: `Application`, `MainActivity`, Hilt, `BuildConfig` |

Arah dependensi satu arah (tanpa siklus):

```
:contract                              <- dipakai semua
:rustbridge -> :contract
:designsystem -> (mandiri)
:ui         -> :contract, :designsystem
:platform   -> :contract
:app        -> :contract, :rustbridge, :platform, :ui
```

Karena itu `:ui` dan `:platform` dapat dikembangkan/diuji tanpa pernah
memuat `.so` Rust. Hanya `:app` yang merakit semuanya menjadi APK.

## Menyiapkan rahasia lokal

Tidak ada rahasia di repo. Untuk login Google sungguhan, buat file
`local.properties` (sudah di-gitignore) di root proyek:

```properties
# dari Google Cloud Console (lihat README_SETUP_GCP.md)
GOOGLE_WEB_CLIENT_ID=123456789012-xxxx.apps.googleusercontent.com
```

Tanpa nilai ini build tetap hijau; aplikasi menampilkan onboarding yang
menjelaskan cara mengisinya. API Key Gemini dimasukkan pemilik lewat
aplikasi (disimpan terenkripsi per akun, divalidasi via daftar model).

## Build

```bash
# 1) Rust core (hanya bila scripts/build-rust.sh sudah tersedia dari agen RUST)
./scripts/build-rust.sh debug     # atau: release

# 2) Tes unit semua modul (tanpa Rust sungguhan & tanpa API key — memakai FakeCoreGateway)
./gradlew testDebugUnitTest

# 3) Lint + APK debug (artefak CI PR)
./gradlew lintDebug assembleDebug

# 4) APK release arm64-v8a + R8 (artefak CI push ke main)
./gradlew assembleRelease
```

APK akhir **hanya** boleh berisi `lib/arm64-v8a/` — CI memverifikasinya
otomatis (`unzip -l` + gagal bila ada ABI lain) dan mencatat ukuran APK di
ringkasan job.

Penandatanganan release:

- Lokal/pemilik: buat `app/keystore.properties` (di-gitignore):
  `storeFile=`, `storePassword=`, `keyAlias=`, `keyPassword=`.
- CI: isi GitHub Secrets `RELEASE_KEYSTORE_BASE64`,
  `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.
  Tanpa itu, release CI ditandatangani kunci debug hanya untuk verifikasi
  R8 (lihat `docs/agents/platform/DECISIONS.md` D12).

## Tes

```bash
./gradlew testDebugUnitTest     # JVM + Robolectric: Room, isolasi akun,
                                # streaming/parsial, sinkron Drive + konflik,
                                # enkripsi kunci, ekstraksi artefak, izin Live
./gradlew lintDebug
```

Tes tidak membutuhkan `.so` Rust maupun API key: `FakeCoreGateway`
(`platform/src/test/.../fake/`) deterministik dan dikendalikan lewat nama
model (`fake-error-429`, `fake-cancel`, dst.).

CI (GitHub Actions):

- **Android Build** (`android-build.yml`): PR → tes + lint + `assembleDebug`;
  push ke `main` → tes + lint + `assembleRelease` + verifikasi arm64-only +
  unggah APK.
- **Ownership Guard** (`ownership-guard.yml`): memastikan setiap PR hanya
  menyentuh path milik agennya (Treaty B.2). Label `scaffold` membypass
  untuk PR scaffold awal.
- **Secret scan** (`secret-scan` di `android-build.yml`): gitleaks atas
  seluruh riwayat git pada setiap PR/push.
- Workflow agen lain di repo yang sama: **Rust Core CI** (`rust-core.yml`)
  dan **UI checks** (`ui-checks.yml`).

## Tiga agen

| Agen | Awalan branch | Miliknya (ringkas) |
|---|---|---|
| RUST — Rust Core Engineer | `rust/` | `rust-core/**`, `rustbridge/**`, `scripts/build-rust.sh`, workflow rust-core |
| PLATFORM — Android Platform/Data/Delivery | `platform/` | `app/**`, `platform/**`, Gradle root/catalog, workflow android-build + ownership-guard, README (utama + GCP) |
| UI — UI & Design System Engineer | `ui/` | `designsystem/**`, `ui/**`, catalog ui, workflow ui-checks |

Master prompt ketiga agen disimpan di `docs/agents/platform/` (platform),
`docs/agents/rust/`, dan `docs/agents/ui/` milik masing-masing.
Aturan mainnya ada di **Treaty** (Bagian B setiap master prompt) — bila ada
pertentangan, Treaty yang menang.

## Dokumentasi platform

- `docs/agents/platform/RESEARCH.md` — versi toolchain terverifikasi Des 2026
- `docs/agents/platform/DECISIONS.md` — keputusan & alasannya
- `docs/agents/platform/BACKLOG.md`, `BLOCKERS.md`, `CI_AUDIT.md`, `FINAL_REPORT.md`
