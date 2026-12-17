# Laporan Ukuran & Metadata Biner — `libaistudio_core.so`

Pengukuran diambil langsung dari GitHub Actions (`ubuntu-latest`) menggunakan toolchain `rustc 1.100.1 (20ddd0171 2026-11-25)` dan Android NDK `27.3.13750724` (API level 28, ABI tunggal `arm64-v8a`).

## Ringkasan Ukuran

| Profil | Run CI | Commit | Ukuran Tidak Terkompresi | Ukuran Artefak ZIP | Status Strip |
| --- | --- | --- | ---: | ---: | --- |
| `release` (`main` push, PR `#27`) | [`#50127909455`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50127909455) | `e1945a7` | **4.325.656 byte** (~4,13 MiB / 4,33 MB) | **2.157.174 byte** (~2,06 MiB / 2,16 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#18`) | [`#50118150876`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50118150876) | `3fbb7f1` | 4.314.480 byte (~4,11 MiB / 4,31 MB) | 2.151.308 byte (~2,05 MiB / 2,15 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#15`) | [`#50114826212`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50114826212) | `d6ced01` | 4.314.480 byte (~4,11 MiB / 4,31 MB) | 2.151.283 byte (~2,05 MiB / 2,15 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#8` & `#2`) | [`#50080948027`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50080948027) / [`#50086446077`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50086446077) | `4ca76e9` / `c7962c4` | 4.294.008 byte (~4,10 MiB / 4,29 MB) | 2.141.281 byte (~2,04 MiB / 2,14 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#6`) | [`#50067057473`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50067057473) | `9054ee3` | 4.288.288 byte (~4,09 MiB / 4,29 MB) | 2.137.748 byte (~2,04 MiB / 2,14 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `debug` (PR `#27`) | [`#50126650283`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50126650283) | `b06e3c5` | 100.867.312 byte (~96,19 MiB / 97M) | — | Tidak di-strip |
| `debug` (PR `#15`) | [`#50113685779`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50113685779) | `8ee6098` | 100.704.384 byte (~96,04 MiB / 97M) | — | Tidak di-strip |

Artefak APK release penuh (R8 *full mode*, `arm64-v8a` tunggal, menyertakan `libaistudio_core.so`, dari workflow `Android Build` [`#50127909250`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50127909250) pada `e1945a7`): **3.864.962 byte** (~3,69 MiB / 3,86 MB).

## Profil Release & Optimasi Ukuran (`rust-core/Cargo.toml`)

```toml
[profile.release]
opt-level = "z"
lto = true
codegen-units = 1
panic = "abort"
strip = true
```

Catatan tambahan:
- `scripts/build-rust.sh release` menetapkan `CARGO_PROFILE_RELEASE_STRIP=none` saat `cargo ndk` agar metadata ELF UniFFI 0.33.0 tetap utuh untuk `uniffi-bindgen generate`, kemudian menjalankan `llvm-strip --strip-unneeded` pada salinan di `rustbridge/src/main/jniLibs/arm64-v8a/libaistudio_core.so`.
- Fitur default dinonaktifkan (`default-features = false`) pada `reqwest`, `rustls`, `tokio`, `pulldown-cmark`, `futures-util`, dan `uniffi`.
- `RUSTFLAGS` target `aarch64-linux-android` menambahkan `-C link-arg=-Wl,-z,max-page-size=16384` demi kepatuhan *16 KB page size* Google Play (Android 15/16).

## Verifikasi ELF & Eksklusivitas ABI (`release`, run `#50127909455`)

- **Direktori ABI di `rustbridge/src/main/jniLibs/`**: hanya `arm64-v8a`.
- **Kelas & Arsitektur**:
  ```text
  Class:                             ELF64
  Machine:                           AArch64
  ```
- **Segmen `LOAD` (semua sejajar `0x4000` / 16 KB)**:
  ```text
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x1e4164 0x1e4164 R   0x4000
  LOAD           0x1e4180 0x00000000001e8180 0x00000000001e8180 0x1f5450 0x1f5450 R E 0x4000
  LOAD           0x3d95d0 0x00000000003e15d0 0x00000000003e15d0 0x043298 0x043a30 RW  0x4000
  LOAD           0x41c868 0x0000000000428868 0x0000000000428868 0x003080 0x003a18 RW  0x4000
  ```
- **Pustaka Dinamis `NEEDED` (hanya pustaka sistem Android NDK; tanpa `libssl`, `libcrypto`, atau `libc++_shared`)**:
  ```text
  0x0000000000000001 (NEEDED)             Shared library: [libdl.so]
  0x0000000000000001 (NEEDED)             Shared library: [libm.so]
  0x0000000000000001 (NEEDED)             Shared library: [libc.so]
  ```
- **Simbol Dinamis UniFFI**: `uniffi_aistudio_core_fn_constructor_fficorebridge_new` terverifikasi ada lewat `readelf --dyn-syms -W` setelah proses strip.

## Catatan Dependensi TLS & Peluang Pemangkasan Lanjutan

- `reqwest` (`build_tls_config`) dan `tokio-tungstenite 0.30.0` sama-sama memakai `rustls 0.23` (`ring`) + `webpki-roots 0.26` saat runtime.
- Fitur `rustls-no-provider` milik `reqwest 0.13` masih memasukkan `rustls-platform-verifier 0.7.1` ke graf dependensi Cargo (dilewati saat runtime via `tls_backend_preconfigured`). Dengan LTO penuh, ukuran total `.so` release tetap 4,13 MiB tidak terkompresi (2,06 MiB ZIP), mencakup HTTP/2, WebSocket, TLS (`ring` + root CA), JSON, AES-GCM/SHA-256, dan parser Markdown `pulldown-cmark`.
