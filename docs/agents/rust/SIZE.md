# Laporan Ukuran & Metadata Biner — `libaistudio_core.so`

Pengukuran diambil langsung dari GitHub Actions (`ubuntu-latest`) menggunakan toolchain `rustc 1.100.1 (20ddd0171 2026-11-25)` dan Android NDK `27.3.13750724` (API level 28, ABI tunggal `arm64-v8a`).

## Ringkasan Ukuran

| Profil | Run CI | Commit | Ukuran Tidak Terkompresi | Ukuran Artefak ZIP | Status Strip |
| --- | --- | --- | ---: | ---: | --- |
| `release` (`main` push, PR `#74`) | [`#50224874206`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50224874206) | `814f621` | **4.160.424 byte** (~3,97 MiB / 4,16 MB) | **2.031.474 byte** (~1,94 MiB / 2,03 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#67`) | [`#50220370296`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50220370296) | `4f9601e` | 4.159.848 byte (~3,97 MiB / 4,16 MB) | 2.031.252 byte (~1,94 MiB / 2,03 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#61`) | [`#50217136389`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50217136389) | `d5fbce5` | 4.159.208 byte (~3,97 MiB / 4,16 MB) | 2.031.124 byte (~1,94 MiB / 2,03 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#52` + `#50`) | [`#50211980840`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50211980840) | `07f90d7` (kode `274c86d`) | 4.156.536 byte (~3,96 MiB / 4,16 MB) | 2.029.822 byte (~1,94 MiB / 2,03 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#46` + `#43`) | [`#50207478788`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50207478788) | `b11ba7a` (kode `c61022c`) | 4.152.640 byte (~3,96 MiB / 4,15 MB) | 2.027.134 byte (~1,93 MiB / 2,03 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#37`) | [`#50202039309`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50202039309) | `6d84f66` | 4.148.680 byte (~3,96 MiB / 4,15 MB) | 2.024.361 byte (~1,93 MiB / 2,02 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#33`/`#34`) | [`#50140264159`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50140264159) | `8214cd6` (kode `edc32e6`) | 4.147.600 byte (~3,96 MiB / 4,15 MB) | 2.023.827 byte (~1,93 MiB / 2,02 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#27`) | [`#50127909455`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50127909455) | `e1945a7` | 4.325.656 byte (~4,13 MiB / 4,33 MB) | 2.157.174 byte (~2,06 MiB / 2,16 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#18`) | [`#50118150876`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50118150876) | `3fbb7f1` | 4.314.480 byte (~4,11 MiB / 4,31 MB) | 2.151.308 byte (~2,05 MiB / 2,15 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#15`) | [`#50114826212`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50114826212) | `d6ced01` | 4.314.480 byte (~4,11 MiB / 4,31 MB) | 2.151.283 byte (~2,05 MiB / 2,15 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#8` & `#2`) | [`#50080948027`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50080948027) / [`#50086446077`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50086446077) | `4ca76e9` / `c7962c4` | 4.294.008 byte (~4,10 MiB / 4,29 MB) | 2.141.281 byte (~2,04 MiB / 2,14 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#6`) | [`#50067057473`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50067057473) | `9054ee3` | 4.288.288 byte (~4,09 MiB / 4,29 MB) | 2.137.748 byte (~2,04 MiB / 2,14 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `debug` (PR `#74`) | [`#50223782333`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50223782333) | `e3b397d` | 99.421.576 byte (~94,82 MiB / 99,42 MB) | 24.941.463 byte | Tidak di-strip |
| `debug` (PR `#67`) | [`#50219472583`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50219472583) | `cc3e2d5` | 99.352.408 byte (~94,75 MiB / 99,35 MB) | — | Tidak di-strip |
| `debug` (PR `#61`) | [`#50216294479`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50216294479) | `c80a8dd` | 99.359.816 byte (~94,76 MiB / 99,36 MB) | — | Tidak di-strip |
| `debug` (PR `#52`) | [`#50210673868`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50210673868) | `2726967` | 99.353.792 byte (~94,75 MiB / 99,35 MB) | — | Tidak di-strip |
| `debug` (PR `#46`) | [`#50206271977`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50206271977) | `6f6809e` | 99.362.752 byte (~94,76 MiB / 99,36 MB) | — | Tidak di-strip |
| `debug` (PR `#37`) | [`#50200156185`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50200156185) | `e237715` | 99.249.272 byte (~94,65 MiB / 99,25 MB) | — | Tidak di-strip |
| `debug` (PR `#33`) | [`#50136314554`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50136314554) | `db871b8` | 99.207.208 byte (~94,61 MiB / 99,21 MB) | — | Tidak di-strip |
| `debug` (PR `#27`) | [`#50126650283`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50126650283) | `b06e3c5` | 100.867.312 byte (~96,19 MiB / 100,87 MB) | — | Tidak di-strip |

Perbandingan: perbaikan audit siklus-8 (PR `#74`, ADR-023: kesetaraan definisi referensi tautan retroaktif & *forward* di `MarkdownLexer::advance_scanner` pada pagar kode/math dalam komentar HTML, kontainer daftar, dan blok `$$` tak tertutup, plus sanitasi *info-string* `format_fenced_code`) menambah **576 byte** pada `libaistudio_core.so` release (**+222 byte** ZIP) dibanding PR `#67` (`4f9601e`), dan tetap **165.232 byte** (~161,4 KiB) lebih kecil (**-125.700 byte** / ~122,8 KiB ZIP) dibanding PR `#27` (`e1945a7`) berkat pelepasan fitur `reqwest` `charset` (ADR-017, dijaga sebagai *gate* CI wajib `TREE_ENCODING_RS`).

- **AAR release `:rustbridge`** (`rustbridge-release.aar`, run [`#50224874206`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50224874206)): **2.500.576 byte** (~2,38 MiB / 2,50 MB, `+274 byte` vs `4f9601e`); terverifikasi hanya berisi `jni/arm64-v8a/libaistudio_core.so` dan `proguard.txt`.
- **Artefak APK release penuh** (R8 *full mode*, `arm64-v8a` tunggal, dari run `Android Build` `main` terakhir yang selesai sebelum antrean *concurrency* PR UI `#75`/`#77`: [`#50223224624`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50223224624) pada `4331eed`, PR `#72`): **5.861.129 byte** (~5,59 MiB / 5,86 MB, `+991 byte` vs `4f9601e` `5.860.138 byte` / `#50220370248`; `room-schemas` `3.869 byte`). Pada PR `#74`, `Android Build` [`#50223782404`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50223782404) lulus (`app-debug-apk` `44.552.859 byte`).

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

## Verifikasi ELF & Eksklusivitas ABI (`release`, run `#50224874206`)

- **Direktori ABI di `rustbridge/src/main/jniLibs/`**: hanya `arm64-v8a`.
- **Kelas & Arsitektur**:
  ```text
  Class:                             ELF64
  Machine:                           AArch64
  ```
- **Segmen `LOAD` (semua sejajar `0x4000` / 16 KB)**:
  ```text
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x1c096c 0x1c096c R   0x4000
  LOAD           0x1c0980 0x00000000001c4980 0x00000000001c4980 0x1f24c0 0x1f24c0 R E 0x4000
  LOAD           0x3b2e40 0x00000000003bae40 0x00000000003bae40 0x0414b8 0x0421c0 RW  0x4000
  LOAD           0x3f42f8 0x00000000004002f8 0x00000000004002f8 0x003080 0x003a18 RW  0x4000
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
- Fitur `rustls-no-provider` milik `reqwest 0.13` masih memasukkan `rustls-platform-verifier 0.7.1` ke graf dependensi Cargo (dilewati saat runtime via `tls_backend_preconfigured`). Dengan LTO penuh dan penghapusan fitur `charset` (`encoding_rs` dipastikan absen di `aarch64-linux-android` oleh *gate* CI wajib `TREE_ENCODING_RS`), ukuran total `.so` release terjaga di **3,97 MiB** tidak terkompresi (**1,94 MiB** ZIP), mencakup HTTP/2, WebSocket, TLS (`ring` + root CA), JSON, AES-GCM/SHA-256, dan parser Markdown `pulldown-cmark`.
