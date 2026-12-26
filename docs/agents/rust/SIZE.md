# Laporan Ukuran & Metadata Biner — `libaistudio_core.so`

Pengukuran diambil langsung dari GitHub Actions (`ubuntu-latest`) menggunakan toolchain `rustc 1.100.1 (20ddd0171 2026-11-25)` dan Android NDK `27.3.13750724` (API level 28, ABI tunggal `arm64-v8a`).

## Pengukuran main setelah mapper Live (#502)

Pada `324d38d`, [Rust #51925561788](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51925561788)
dan [Android #51925561782](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51925561782)
keduanya sukses. Rust mencatat **181 lulus/3 ignored**, fmt/clippy/TLS, build
release ARM64 dan tes JVM bridge: 6 tes mapper + 16 tes gateway, tanpa gagal.
Anotasi `RustCoreMetrics` mencatat `.so` **4.218.776 byte**, ELF64 AArch64,
empat LOAD `0x4000` dan NEEDED libdl/libm/libc; rustc 1.101.0, NDK 27.3.13750724.
Anotasi `RustbridgeReleaseAar` mencatat AAR **2.620.421 byte** dengan
`jni/arm64-v8a/libaistudio_core.so` dan `proguard.txt`. Metadata artefak
GitHub mencatat ZIP `.so` **2.059.914 byte** dan ZIP artefak APK release
**5.708.764 byte**; yang terakhir **bukan** ukuran APK tidak terkompresi.
Pengunduhan artefak APK gagal EOF, sehingga ukuran file APK individual belum
terverifikasi. Emulator dan smoke layanan nyata dilewati; angka ini bukan
baseline final atau pengujian pada perangkat fisik.

## Pengukuran main setelah fallback thought-only (#485)

[Rust Core CI #51917635027](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51917635027)
pada `8aa639b` sukses: **180 tes lulus/3 ignored**, fmt/clippy/TLS,
release ARM64 dan tes JVM bridge. Anotasi `RustCoreMetrics`: `.so`
**4.218.712 byte**, ELF64 AArch64, empat LOAD `0x4000`, NEEDED `libdl.so`,
`libm.so`, `libc.so`; rustc 1.101.0, NDK 27.3.13750724 menurut runner.
Metadata GitHub mencatat ZIP release **2.059.929 byte**. Dibanding run
`43202b2` dengan rustc/NDK sama, `.so` naik 1.160 byte dan ZIP naik 728 byte;
bukan benchmark performa. [Android #51917634945](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51917634945)
dibatalkan. Tes layanan/live eksplisit dilewati; ukuran AAR/APK dan perangkat
fisik belum diverifikasi pada commit ini. Ini bukan pengukuran final.

## Pengukuran main setelah tes mapper (#475)

Pada `43202b2bb1542cd3b619d0ccc720488fe4e51e3c`,
[Rust Core CI #51783174066](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51783174066)
sukses: fmt/clippy/TLS, **178 lulus/3 ignored**, build release ARM64 dan tes
JVM rustbridge. Anotasi `RustCoreMetrics` mencatat `.so` **4.217.552 byte**,
ELF64 AArch64, empat LOAD `0x4000`, NEEDED `libdl.so`, `libm.so`, `libc.so`;
`rustc 1.101.0`, NDK `27.3.13750724` menurut runner. Metadata artefak GitHub
mencatat ZIP `libaistudio_core-arm64-v8a-release` **2.059.201 byte**. Ini
pengukuran run tersebut, bukan perbandingan terkontrol dengan compiler lama.
Ukuran AAR/APK belum diukur pada commit ini; Android main
[#51783174089](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51783174089)
dibatalkan, bukan lulus. Smoke layanan/live dilewati; verifikasi fisik dan
baseline final masih terbuka.

## Pengukuran setelah validasi offset upload (#305)

Pada `0ebb052ca03edf96c7c8eb37f94ff421a30817d5`, [Rust Core CI #50586812504](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50586812504) lulus fmt/clippy/TLS, **137 tes/3 ignored**, build release ARM64 dan tes JVM rustbridge. Anotasi `RustCoreMetrics` mencatat `.so` **4.200.056 byte** (~4,006 MiB), naik **256 byte** dari `570f8fd`; ELF64 AArch64, keempat segmen LOAD beralign `0x4000`, NEEDED `libdl.so`, `libm.so`, `libc.so` (Rust 1.100.1, NDK 27.3.13750724). Ukuran ZIP/AAR/APK pada baseline ini belum diverifikasi dalam laporan.

[Android Build #50586812535](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50586812535) pada `0ebb052` **dibatalkan**; jangan dihitung lulus. [Android Build #50587266036](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50587266036) pada descendant `38f557a3274f0afab886b484590ea98465a35765` lulus unit test semua modul, lint dan APK release. `rust-core` tidak berubah di antara dua commit, tetapi `rustbridge/build.gradle.kts` berubah, sehingga kedua run tidak identik. Emulator smoke dan smoke Gemini nyata dilewati; ini tidak membuktikan layanan atau perangkat fisik.

## Pengukuran setelah perbaikan cursor SSE (#299)

Pada `570f8fdd6cb498fdd0feadbfb626b67a7fe3a392`, [Rust Core CI #50584562666](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50584562666) lulus format/clippy/TLS, 136 tes (3 ignored), build release arm64 dan tes rustbridge. Anotasi `RustCoreMetrics` mencatat `.so` **4.199.800 byte** (~4,005 MiB), **1.776 byte lebih besar** dari `6c7dc24`; ELF64 AArch64, empat segmen LOAD selaras `0x4000`, NEEDED hanya `libdl.so`, `libm.so`, `libc.so` (Rust 1.100.1, NDK 27.3.13750724). Ukuran ZIP/AAR/APK untuk baseline ini belum dihitung di laporan ini.

Android Build pada commit itu [#50584562679](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50584562679) **dibatalkan**, bukan lulus. Android Build berikutnya [#50584667459](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50584667459) pada descendant `9c164ebcb3ed8c507f453010f836dd4b5a29d531` lulus tes semua modul, lint dan APK release; tidak ada perubahan pada `rust-core`, `rustbridge`, `scripts/build-rust.sh` atau `gradle/rust.versions.toml` di antara dua commit tersebut. Emulator smoke dilewati; smoke Gemini nyata pada Rust CI dilewati karena konfigurasi secret/model/opt-in tidak tersedia. Ini bukan verifikasi layanan maupun perangkat fisik.

## Pengukuran baseline kode Rust terbaru yang diverifikasi

Pada commit `6c7dc2453f40e7a73e426bd0ab439f2a569c33c4` (merge PR #270), anotasi `RustCoreMetrics` pada [Rust Core CI #50571394376, job rerun](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50571394376/job/156045803345) mencatat **4.198.024 byte** (~4,004 MiB) untuk `.so` release yang di-strip, naik **5.192 byte** dari `4b681b2`. Rust `1.100.1`, NDK `27.3.13750724`; ELF64 AArch64, keempat segmen LOAD beralign `0x4000`, `NEEDED` hanya `libdl.so`, `libm.so`, `libc.so`. Langkah eksklusivitas ABI, JVM unit test, serta bundle dan inspeksi AAR release berhasil pada rerun. Ukuran ZIP/AAR/APK untuk baseline ini belum diverifikasi dan tidak disimpulkan dari angka historis di bawah.

Run pertama gagal di tahap Gradle karena plugin Kotlin Android 2.2.20 tidak dapat di-resolve dari repositori yang dikonfigurasi; sebab lebih spesifik belum terbukti. Rerun job gagal kemudian lulus. [Android Build #50571394387](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50571394387) juga lulus build APK dan secret scan; emulator dispatch-only dilewati. Smoke Gemini nyata dilewati karena secret/model/opt-in tidak tersedia. Hasil ini tidak membuktikan pengujian perangkat fisik atau layanan nyata.

## Ringkasan Ukuran

| Profil | Run CI | Commit | Ukuran Tidak Terkompresi | Ukuran Artefak ZIP | Status Strip |
| --- | --- | --- | ---: | ---: | --- |
| `release` (`main` push, PR `#186`) | [`#50365356860`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50365356860) | `4b681b2` | **4.192.832 byte** (~4,00 MiB / 4,19 MB) | **2.044.941 byte** (~1,95 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#170`) | [`#50302582483`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50302582483) | `98ba9ac` | 4.176.088 byte (~3,98 MiB / 4,18 MB) | 2.039.610 byte (~1,95 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#163`) | [`#50295599799`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50295599799) | `35fab4f` | 4.174.880 byte (~3,98 MiB / 4,17 MB) | 2.038.763 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#156`) | [`#50291033877`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50291033877) | `22e36b4` | 4.174.880 byte (~3,98 MiB / 4,17 MB) | 2.038.930 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#142`) | [`#50280836883`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50280836883) | `abff036` | 4.174.752 byte (~3,98 MiB / 4,17 MB) | 2.038.607 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#133`) | [`#50269754130`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50269754130) | `35b301a` | 4.174.320 byte (~3,98 MiB / 4,17 MB) | 2.037.936 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#124`) | [`#50261601526`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50261601526) | `b97545a` | 4.173.872 byte (~3,98 MiB / 4,17 MB) | 2.037.704 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#115`) | [`#50255580509`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50255580509) | `3e9ea8a` | 4.173.056 byte (~3,98 MiB / 4,17 MB) | 2.037.104 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#111`) | [`#50247702496`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50247702496) | `6583183` | 4.172.160 byte (~3,98 MiB / 4,17 MB) | 2.036.443 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#104`) | [`#50243975827`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50243975827) | `6e19716` | 4.173.464 byte (~3,98 MiB / 4,17 MB) | 2.037.171 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#95`) | [`#50238608456`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50238608456) | `277777e` | 4.171.240 byte (~3,98 MiB / 4,17 MB) | 2.035.740 byte (~1,94 MiB / 2,04 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#85`) | [`#50232932442`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50232932442) | `c3b37f0` | 4.163.144 byte (~3,97 MiB / 4,16 MB) | 2.032.963 byte (~1,94 MiB / 2,03 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#82`) | [`#50228639622`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50228639622) | `7555775` | 4.161.216 byte (~3,97 MiB / 4,16 MB) | 2.031.784 byte (~1,94 MiB / 2,03 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
| `release` (`main` push, PR `#74`) | [`#50224874206`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50224874206) | `814f621` | 4.160.424 byte (~3,97 MiB / 4,16 MB) | 2.031.474 byte (~1,94 MiB / 2,03 MB) | `llvm-strip --strip-unneeded` (pasca-`uniffi-bindgen`) |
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
| `debug` (PR `#156`) | [`#50289968151`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50289968151) | `0130782` | 99.760.392 byte (~95,14 MiB / 99,76 MB) | 25.026.244 byte | Tidak di-strip |
| `debug` (PR `#142`) | [`#50278985909`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50278985909) | `53531d1` | 99.814.328 byte (~95,19 MiB / 99,81 MB) | 25.035.662 byte | Tidak di-strip |
| `debug` (PR `#133`) | [`#50268476703`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50268476703) | `aaaf796` | 99.715.784 byte (~95,10 MiB / 99,72 MB) | 25.000.486 byte | Tidak di-strip |
| `debug` (PR `#124`) | [`#50260493790`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50260493790) | `2795fc9` | 99.805.352 byte (~95,18 MiB / 99,81 MB) | 25.039.827 byte | Tidak di-strip |
| `debug` (PR `#115`) | [`#50254462120`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50254462120) | `ce8ac44` | 99.623.144 byte (~95,01 MiB / 99,62 MB) | 24.986.671 byte | Tidak di-strip |
| `debug` (PR `#111`) | [`#50246874667`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50246874667) | `f202c0c` | 99.662.528 byte (~95,05 MiB / 99,66 MB) | 25.003.538 byte | Tidak di-strip |
| `debug` (PR `#104`) | [`#50243041074`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50243041074) | `b9ea776` | 99.614.896 byte (~95,00 MiB / 99,61 MB) | 24.950.632 byte | Tidak di-strip |
| `debug` (PR `#95`) | [`#50237445521`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50237445521) | `54c3f2a` | 99.724.344 byte (~95,10 MiB / 99,72 MB) | 25.017.406 byte | Tidak di-strip |
| `debug` (PR `#85`) | [`#50231386557`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50231386557) | `2fd10ad` | 99.534.464 byte (~94,92 MiB / 99,53 MB) | 24.975.439 byte | Tidak di-strip |
| `debug` (PR `#82`) | [`#50227584107`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50227584107) | `bde7f1f` | 99.636.784 byte (~95,02 MiB / 99,64 MB) | 25.004.796 byte | Tidak di-strip |
| `debug` (PR `#74`) | [`#50223782333`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50223782333) | `e3b397d` | 99.421.576 byte (~94,82 MiB / 99,42 MB) | 24.941.463 byte | Tidak di-strip |
| `debug` (PR `#67`) | [`#50219472583`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50219472583) | `cc3e2d5` | 99.352.408 byte (~94,75 MiB / 99,35 MB) | — | Tidak di-strip |
| `debug` (PR `#61`) | [`#50216294479`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50216294479) | `c80a8dd` | 99.359.816 byte (~94,76 MiB / 99,36 MB) | — | Tidak di-strip |
| `debug` (PR `#52`) | [`#50210673868`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50210673868) | `2726967` | 99.353.792 byte (~94,75 MiB / 99,35 MB) | — | Tidak di-strip |
| `debug` (PR `#46`) | [`#50206271977`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50206271977) | `6f6809e` | 99.362.752 byte (~94,76 MiB / 99,36 MB) | — | Tidak di-strip |
| `debug` (PR `#37`) | [`#50200156185`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50200156185) | `e237715` | 99.249.272 byte (~94,65 MiB / 99,25 MB) | — | Tidak di-strip |
| `debug` (PR `#33`) | [`#50136314554`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50136314554) | `db871b8` | 99.207.208 byte (~94,61 MiB / 99,21 MB) | — | Tidak di-strip |
| `debug` (PR `#27`) | [`#50126650283`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50126650283) | `b06e3c5` | 100.867.312 byte (~96,19 MiB / 100,87 MB) | — | Tidak di-strip |

Perbandingan: penambahan `ModelInfo.supportsLive` (PR `#151`/`#153`) dan `rust-core/Cargo.lock` + `--locked` (PR `#156`, ADR-034) hanya menambah **128 byte** pada `libaistudio_core.so` release (**+323 byte** ZIP, 0 crate baru) dibanding PR `#142` (`abff036`), dan tetap **150.776 byte** (~147,2 KiB) lebih kecil (**-118.244 byte** / ~115,5 KiB ZIP) dibanding PR `#27` (`e1945a7`) berkat pelepasan fitur `reqwest` `charset` (ADR-017, dijaga sebagai *gate* CI wajib `TREE_ENCODING_RS`).

- **AAR release `:rustbridge`** (`rustbridge-release.aar`, run [`#50365356860`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50365356860), `4b681b2`): **2.526.835 byte** (~2,41 MiB / 2,53 MB, **`+13.763 byte`** vs `98ba9ac` `2.513.072 byte`); terverifikasi hanya berisi `jni/arm64-v8a/libaistudio_core.so` dan `proguard.txt`.
- **Artefak APK penuh**: Pada `push` `main` `4b681b2` (PR `#186`), `Android Build` [`#50365356881`](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50365356881) lulus penuh (`app-release-apk` **5.900.508 byte** / ~5,63 MiB, `room-schemas` `7.981 byte`). Pada PR `#186` (`1d52217`), `Android Build` `#50363868200` menghasilkan `app-debug-apk` `44.848.614 byte` dan `libaistudio_core-arm64-v8a-debug` ZIP `25.141.010 byte`.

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

## Verifikasi ELF & Eksklusivitas ABI (`release`, run `#50291033877`)

- **Direktori ABI di `rustbridge/src/main/jniLibs/`**: hanya `arm64-v8a`.
- **Kelas & Arsitektur**:
  ```text
  Class:                             ELF64
  Machine:                           AArch64
  ```
- **Segmen `LOAD` (semua sejajar `0x4000` / 16 KB)**:
  ```text
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x1c20b8 0x1c20b8 R   0x4000
  LOAD           0x1c20c0 0x00000000001c60c0 0x00000000001c60c0 0x1f4560 0x1f4560 R E 0x4000
  LOAD           0x3b6620 0x00000000003be620 0x00000000003be620 0x041550 0x0419e0 RW  0x4000
  LOAD           0x3f7b70 0x0000000000403b70 0x0000000000403b70 0x003080 0x003a18 RW  0x4000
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
- Fitur `rustls-no-provider` milik `reqwest 0.13` masih memasukkan `rustls-platform-verifier 0.7.1` ke graf dependensi Cargo (dilewati saat runtime via `tls_backend_preconfigured`). Dengan LTO penuh dan penghapusan fitur `charset` (`encoding_rs` dipastikan absen di `aarch64-linux-android` oleh *gate* CI wajib `TREE_ENCODING_RS`), ukuran total `.so` release terjaga di **3,98 MiB** tidak terkompresi (**1,94 MiB** ZIP), mencakup HTTP/2, WebSocket, TLS (`ring` + root CA), JSON, AES-GCM/SHA-256, dan parser Markdown `pulldown-cmark`.
