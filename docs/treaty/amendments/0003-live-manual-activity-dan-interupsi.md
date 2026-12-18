# Amandemen 0003 — Sinyal aktivitas manual Live API & semantik interupsi

- Pengusul: Agen 1 — RUST (menindaklanjuti Issue #176 dari Agen UI; terkait #107)
- Jenis: aditif murni (Treaty B.6) — tidak ada tipe/anggota yang dihapus,
  diganti nama, atau diubah tipe maupun semantiknya. Seluruh implementor
  `LiveChannel` dan pemanggil `LiveConfig` eksisting tetap terkompilasi tanpa
  perubahan melalui nilai/implementasi default.
- Berlabel: `treaty-amendment`

## Penilaian semantik Gemini Live API (`BidiGenerateContent`)

Berdasarkan referensi resmi WebSocket Gemini Live API (`ai.google.dev/api/live`,
diperbarui 9 Oktober 2026) dan panduan kapabilitas Live API
(`aistudio.google.com/docs/live-api/capabilities`, per Desember 2026):

1. `BidiGenerateContentClientMessage` hanya mendukung `setup`, `clientContent`,
   `realtimeInput`, dan `toolResponse` (plus `contextUpdate` untuk
   `systemInstruction`/`tools` pada model Live terbaru). **Tidak ada** pesan
   *interrupt-only* / pembatalan giliran terpisah yang bekerja saat *Automatic
   Activity Detection* (AAD / server-side VAD) aktif.
2. Pada mode **AAD default** (`automaticActivityDetection.disabled` tidak
   disetel / `false`):
   - `realtimeInput.activityStart` dan `activityEnd` **secara eksplisit dilarang**
     oleh spesifikasi (*"This can only be sent if automatic activity detection
     is disabled"*).
   - `realtimeInput.audioStreamEnd: true` hanya menandai akhir aliran mikrofon
     (memfinalisasi giliran pengguna), **bukan** memotong respons model.
   - Paket audio kosong/diam tidak memicu interupsi.
   - `clientContent` kosong (`turnComplete: true` tanpa `turns`) bukan kontrak
     pembatalan yang didukung dan dilaporkan memicu penutupan WS `1007`;
     `clientContent` dengan `turnComplete: false` kosong tidak didokumentasikan
     sebagai perintah pembatalan, dan *interleaving* `clientContent` dengan
     `realtimeInput` tidak memiliki jaminan urutan.
   - Oleh karena itu, pada mode AAD default, interupsi server-side hanya terjadi
     saat pengguna berbicara (*voice barge-in*), mengirim input teks baru
     (`sendText`), atau menutup sesi (`close()`).
3. Pada mode **Manual Activity Detection (Manual VAD / Push-to-Talk)**
   (`setup.realtimeInputConfig.automaticActivityDetection.disabled = true` dan
   `activityHandling = "START_OF_ACTIVITY_INTERRUPTS"`):
   - Didukung lintas seluruh model `BidiGenerateContent` (Gemini 2.5, 3.1, 3.8,
     dan 4 Live).
   - `realtimeInput.activityStart: {}` membuka aktivitas pengguna dan — karena
     `START_OF_ACTIVITY_INTERRUPTS` — langsung memotong generasi model yang
     sedang berjalan; server melewatkan `generationComplete` dan mengirim
     `serverContent.interrupted: true` diikuti `serverContent.turnComplete: true`.
   - `realtimeInput.activityEnd: {}` menutup aktivitas pengguna agar server dapat
     memproses giliran tersebut.
   - Saat AAD dimatikan, server **tidak** lagi mendeteksi bicara secara otomatis;
     klien wajib mengapit setiap giliran audio dengan `beginActivity()` dan
     `endActivity()`, serta **tidak** boleh mengirim `audioStreamEnd`.

## Mengapa tidak ada `interrupt()` standalone tanpa `endActivity()`

`activityStart` membuka *user turn* di server, bukan perintah *cancel-and-stay-idle*.
Menyediakan `interrupt()` terpisah tanpa pasangan `endActivity()` berisiko
meninggalkan giliran pengguna tetap terbuka, sedangkan mengirim pasangan kosong
`activityStart` → `activityEnd` tidak dijamin bebas efek samping (dapat memicu
balasan baru). Penamaan `beginActivity()` / `endActivity()` mencerminkan primitif
protokol resmi secara jujur tanpa menjanjikan perilaku yang tidak dijamin server.

## Perubahan aditif pada kontrak (`Contract.kt`)

1. `LiveConfig` — properti baru di akhir berdefault `false`:
   `val manualActivityDetection: Boolean = false`
   - `false`: perilaku eksisting tidak berubah (AAD aktif; `setup` tidak
     menyertakan `realtimeInputConfig`).
   - `true`: transport menyetel `realtimeInputConfig.automaticActivityDetection.disabled = true`
     dan `realtimeInputConfig.activityHandling = "START_OF_ACTIVITY_INTERRUPTS"`
     pada setiap pesan `setup` (termasuk saat *reconnect*).
2. `LiveChannel` — tiga anggota default baru:
   - `val supportsManualActivity: Boolean get() = false`
   - `suspend fun beginActivity()` — default melempar `CoreError.BadRequest`.
     Pada sesi `manualActivityDetection = true`, mengantrekan
     `{"realtimeInput":{"activityStart":{}}}` (sekaligus menginterupsi generasi
     model aktif).
   - `suspend fun endActivity()` — default melempar `CoreError.BadRequest`.
     Pada sesi `manualActivityDetection = true`, mengantrekan
     `{"realtimeInput":{"activityEnd":{}}}`.

## Jaminan semantik (cancellation, idempotence, antrean, urutan, galat)

- **Cancellation**: `beginActivity()` / `endActivity()` kooperatif terhadap
  pembatalan coroutine pemanggil. Bila dibatalkan sebelum masuk ke loop sesi
  (mis. kanal keluar penuh), state aktivitas tidak berubah dan frame tidak
  dikirim. `beginActivity()` **tidak** memblokir menunggu `LiveEvent.Interrupted`
  (karena server tidak mengirimnya saat sedang *idle*).
- **Idempotence & konkurensi**: state `activityActive` dikelola berurutan di
  dalam loop sesi transport dan hanya dimutasi setelah `ws.send` sukses.
  `beginActivity()` saat `activityActive == true` dan `endActivity()` saat
  `activityActive == false` adalah *no-op* (tidak mengirim frame duplikat/yatim).
  Saat WebSocket *reconnect*, `activityActive` di-reset ke `false`.
- **Antrean keluar & masuk**: perintah dikirim FIFO bersama `sendAudio`/
  `sendVideoFrame`/`sendText` pada kanal berbatas (`64`) agar *pre-roll* audio
  dan batas giliran tetap terurut. Transport meneruskan event server sesuai
  urutan asli (`AudioChunk`/`Transcript` → `Interrupted` → `TurnComplete`).
- **Unsupported & galat**:
  - Setelah `close()` (atau saat sesi ditutup server): gagal cepat dengan
    `CoreError.Network` (tidak memblokir jaringan).
  - Saat `manualActivityDetection == false` (atau implementor belum mendukung):
    `supportsManualActivity == false` dan panggilan melempar `CoreError.BadRequest`
    tanpa menyentuh jaringan.
  - Penolakan server (WS close `1003`/`1007`/`1009`) atau galat kirim asinkron
    dilaporkan melalui `LiveEvent.Failed` (sama seperti `sendAudio`/`sendText`).
  - *Catatan verifikasi*: karena `GEMINI_API_KEY` belum terkonfigurasi di CI,
    verifikasi awal memakai server WebSocket tiruan lokal; uji *live* dan
    perangkat fisik ARM64 tetap diperlukan untuk konfirmasi *end-to-end*.

## Tindak lanjut pemilik implementasi (PR terpisah per agen)

- **RUST** (PR `[rust]` berikutnya): tambah `manual_activity_detection` pada
  `FfiLiveConfig`, setel `realtimeInputConfig` di `build_setup_message`, ekspos
  `supports_manual_activity` / `begin_activity` / `end_activity` melalui UniFFI
  & `:rustbridge`, beserta tes WebSocket & JVM.
- **PLATFORM** (via Issue #176): teruskan `supportsManualActivity`,
  `beginActivity()`, dan `endActivity()` di `LiveRepositoryImpl.LiveSession`;
  saat `beginActivity()` dipanggil pada mode manual, *flush* `AudioTrack` dan
  buang `AudioChunk` *in-flight* hanya bila giliran model sedang aktif (reset
  pada `LiveEvent.Interrupted`, `LiveEvent.TurnComplete`, atau `endActivity()`);
  jangan kirim `audioStreamEnd` saat `manualActivityDetection = true`.
- **UI** (via Issue #176): hanya tampilkan kontrol *manual interrupt / push-to-talk*
  bila `channel.supportsManualActivity == true` (dengan pasangan `beginActivity()`
  dan `endActivity()`). Pada mode AAD default, jangan memberi label interupsi
  manual pada `close()` atau mengirim paket audio kosong.
