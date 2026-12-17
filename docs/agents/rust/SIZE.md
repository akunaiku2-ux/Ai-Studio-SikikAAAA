# Laporan Ukuran & Metadata Biner — `libaistudio_core.so`

Pengukuran diambil langsung dari GitHub Actions (`ubuntu-latest`) menggunakan toolchain `rustc 1.100.1 (20ddd0171 2026-11-25)` dan Android NDK `27.3.13750724` (API level 28, ABI tunggal `arm64-v8a`).

## Ringkasan Ukuran

| Profil | Run CI | Commit | Ukuran Tidak Terkompresi | Ukuran Artefak ZIP | Status Strip |
| --- | --- | --- | ---: | ---: | --- |
| `release` (`main` push, PR `#8`) | [`#50080948027`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50080948027) | `4ca76e9` | **4.294.008 byte** (~4,10 MiB / 4,29 MB) | **2.141.281 byte** (~2,04 MiB / 2,14 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#6`) | [`#50067057473`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50067057473) | `9054ee3` | 4.288.288 byte (~4,09 MiB / 4,29 MB) | 2.137.748 byte (~2,04 MiB / 2,14 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `debug` (PR `#5`) | [`#50062906637`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50062906637) | `f27f318` | 100.195.664 byte (~95,55 MiB / 96M) | — | Tidak di-strip |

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

## Verifikasi ELF & Eksklusivitas ABI (`release`, run `#50080948027`)

- **Direktori ABI di `rustbridge/src/main/jniLibs/`**: hanya `arm64-v8a`.
- **Kelas & Arsitektur**:
  ```text
  Class:                             ELF64
  Machine:                           AArch64
  ```
- **Segmen `LOAD` (semua sejajar `0x4000` / 16 KB)**:
  ```text
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x1e1c94 0x1e1c94 R   0x4000
  LOAD           0x1e1cc0 0x00000000001e5cc0 0x00000000001e5cc0 0x1f0000 0x1f0000 R E 0x4000
  LOAD           0x3d1cc0 0x00000000003d9cc0 0x00000000003d9cc0 0x043008 0x043340 RW  0x4000
  LOAD           0x414cc8 0x0000000000420cc8 0x0000000000420cc8 0x003080 0x003a10 RW  0x4000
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
- Fitur `rustls-no-provider` milik `reqwest 0.13` masih memasukkan `rustls-platform-verifier 0.7.1` ke graf dependensi Cargo (dilewati saat runtime via `tls_backend_preconfigured`). Dengan LTO penuh, ukuran total `.so` release tetap 4,10 MiB tidak terkompresi (2,04 MiB ZIP), mencakup HTTP/2, WebSocket, TLS (`ring` + root CA), JSON, AES-GCM/SHA-256, dan parser Markdown `pulldown-cmark`.
