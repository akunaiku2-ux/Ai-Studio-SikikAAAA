# Aset katalog debug

`res/raw/catalog_video_landscape.mp4` dan `catalog_video_portrait.mp4` adalah
pola uji sintetis satu detik tanpa audio, bukan video hasil model. Keduanya
hanya dikemas dalam build debug. Dibuat dengan FFmpeg 7.0.2, `testsrc`, H.264
Constrained Baseline, yuv420p, 12 fps, `-preset veryslow -crf 32` dan
`-movflags +faststart`. Ukuran masing-masing 256×144 dan 144×256 piksel.
Contoh regenerasi (gunakan versi FFmpeg yang sama untuk hasil byte identik):

```sh
ffmpeg -f lavfi -i 'testsrc=size=256x144:rate=12:duration=1' \
  -vf format=yuv420p -c:v libx264 -profile:v baseline -preset veryslow \
  -crf 32 -movflags +faststart -an catalog_video_landscape.mp4
ffmpeg -f lavfi -i 'testsrc=size=144x256:rate=12:duration=1' \
  -vf format=yuv420p -c:v libx264 -profile:v baseline -preset veryslow \
  -crf 32 -movflags +faststart -an catalog_video_portrait.mp4
```

Kedua file telah didekode dengan FFmpeg pada lingkungan kerja. Tes JVM memeriksa
MIME, atom MP4, dimensi, determinisme dan pilihan rasio; pengujian pemutaran
Media3 serta berbagi/penyimpanan pada perangkat tetap diperlukan.
