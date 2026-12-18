# Riset Teknis — Agen Rust (Desember 2026)

Tanggal riset: 2026-12-17. Semua endpoint resmi Google dan versi dependensi diverifikasi terhadap dokumentasi resmi, release notes GitHub, dan registri per Desember 2026.

## 1. Gemini Developer API (`generativelanguage.googleapis.com`)

Autentikasi: header HTTP `x-goog-api-key` (dan header `x-goog-api-key` pada handshake WebSocket agar API key tidak masuk URL/log). Tidak ada scraping cookie sesi atau RPC tertutup.

### 1.1. `generateContent` & `streamGenerateContent`
- Unary: `POST /v1beta/models/{model}:generateContent`
- Streaming (SSE): `POST /v1beta/models/{model}:streamGenerateContent?alt=sse`
- `countTokens`: `POST /v1beta/models/{model}:countTokens`
- `models.list`: `GET /v1beta/models` (mendukung paginasi `pageToken` / `nextPageToken`).
- Setiap event SSE `data:` memuat fragmen JSON `GenerateContentResponse`.

### 1.2. Interactions API (`/v1beta/interactions`)
- Endpoint: `POST /v1beta/interactions` (streaming: `?alt=sse` dengan `"stream": true`).
- Poll / baca ulang: `GET /v1beta/interactions/{id}` (resume stream: `?stream=true&last_event_id=...`).
- Perubahan besar Mei/Juni 2026 (skema lama `outputs`/`content.delta` dihapus 8 Juni 2026):
  - Respons memakai array `steps` bertipe (`user_input`, `model_output`, `thought`, `function_call`, `function_result`, serta step tool server-side seperti `google_search_result`, `code_execution_result`).
  - `POST` hanya mengembalikan step keluaran model; `GET` mengembalikan linimasa penuh termasuk `user_input`.
  - Event SSE: `interaction.created`, `step.start`, `step.delta` (`text`, `thought_signature`, `thought_summary`, `arguments_delta`, `image`, `audio`), `step.stop`, `interaction.status_update`, `interaction.completed`. Pada skema resmi 2026: `step.delta` bertipe `thought_summary` membawa teks di `delta.content.text`, sedangkan step unary `thought` menyimpan `summary` sebagai array blok konten `[{"type":"text","text":"..."}]` (parser juga menerima fallback string polos). `generation_config.thinking_summaries` memakai `"auto"` atau `"none"`.
  - Step/delta `code_execution_call` (`arguments.language`, `arguments.code`) dan `code_execution_result` (`result`, `is_error`) diformat sebagai blok kode berpagar dinamis (panjang pagar melebihi rangkaian `` ` `` terpanjang di isi) agar aman saat keluaran berisi ```` ``` ````.
  - Untuk pertahanan ekstra, parser juga menerima alias lama (`interaction.start`, `content.start/delta/stop`, `interaction.complete`, `outputs`).
- *Stateful turns*: `previous_interaction_id` membawa riwayat percakapan di server (`store: true` adalah default). Parameter `tools`, `system_instruction`, dan `generation_config` bersifat *interaction-scoped* sehingga wajib dikirim ulang setiap giliran.
- *Background execution*: `"background": true` mengembalikan status `in_progress`; klien melakukan polling `GET /v1beta/interactions/{id}` hingga `completed` / `requires_action` / `failed` / `cancelled`.
- `usage`: `total_input_tokens`, `total_output_tokens`, `total_thought_tokens`, `total_tokens`.
- `generation_config.thinking_level` memakai huruf kecil (`"minimal"`, `"low"`, `"medium"`, `"high"`).

### 1.3. Konfigurasi Pemikiran (`thinkingConfig`) & `thoughtSignature`
- **Aturan keras**: dilarang mengirim `thinkingLevel` dan `thinkingBudget` bersamaan (mengembalikan HTTP `400`).
- **Gemini 3 & Gemini 4** (mis. `gemini-3.8-flash`, `gemini-4-argon`, `gemini-4-carbon`, `gemini-4-neon`, `gemini-4-hydrogen`): memakai `generationConfig.thinkingConfig.thinkingLevel` (`MINIMAL`, `LOW`, `MEDIUM`, `HIGH`).
- **Gemini 2.5**: memakai `generationConfig.thinkingConfig.thinkingBudget` (`0` = nonaktif pada Flash/Flash-Lite, `-1` = dinamis, atau batas integer).
- `includeThoughts`: meminta ringkasan pikiran (`part.thought == true`).
- `thoughtSignature`: representasi terenkripsi di `part.thoughtSignature`; wajib dipertahankan dan dikirim balik apa adanya tanpa menggabungkan/memodifikasi `Part`.
- Token pikiran dilaporkan di `usageMetadata.thoughtsTokenCount`.

### 1.4. Tools, Structured Output, Grounding, `mediaResolution`, Safety
- `tools`: `googleSearch: {}`, `googleMaps: {}`, `urlContext: {}`, `codeExecution: {}`, `functionDeclarations: [...]`.
- Grounding / sitasi:
  - `candidates[].groundingMetadata.groundingChunks[]`: `web { title, uri }` (`kind = "search"`), `maps { title, uri }` (`kind = "maps"`), `retrievedContext { title, uri }` (`kind = "url"`).
  - `candidates[].urlContextMetadata.urlMetadata[]`: `retrievedUrl` (`kind = "url"`).
- Structured output: `generationConfig.responseMimeType` dan `generationConfig.responseSchema` (JSON Schema).
- `generationConfig.mediaResolution`: `MEDIA_RESOLUTION_LOW`, `MEDIA_RESOLUTION_MEDIUM`, `MEDIA_RESOLUTION_HIGH`, `MEDIA_RESOLUTION_ULTRA_HIGH` (diabaikan bila `UNSPECIFIED`).
- `safetySettings`: `[{ category, threshold }]`.

### 1.5. Files API (Resumable Upload)
- Mulai sesi: `POST /upload/v1beta/files?uploadType=resumable` dengan header:
  - `X-Goog-Upload-Protocol: resumable`
  - `X-Goog-Upload-Command: start`
  - `X-Goog-Upload-Header-Content-Length: <bytes>`
  - `X-Goog-Upload-Header-Content-Type: <mime>`
  - Body: `{"file": {"displayName": "..."}}`
- URL unggah diambil dari header respons `X-Goog-Upload-URL` (fallback `Location`).
- Unggah chunk (kelipatan 256 KiB; default 8 MiB agar memori rendah): `POST <upload_url>` dengan `X-Goog-Upload-Offset` dan `X-Goog-Upload-Command: upload` (atau `upload, finalize` pada chunk terakhir).
- Pemulihan kegagalan sementara: `X-Goog-Upload-Command: query` membaca `X-Goog-Upload-Size-Received` lalu seek ulang dari offset tersebut.
- Polling status: `GET /v1beta/{name}` hingga `state == "ACTIVE"` (`PROCESSING` tunggu, `FAILED` error).

### 1.6. Media APIs (Imagen / Gemini Image, Veo, TTS, Lyria)
- **Image**:
  - Imagen (`imagen-*`): `POST /v1beta/models/{model}:predict` (`instances: [{prompt}]`, `parameters: {sampleCount, aspectRatio}`), keluaran `predictions[].bytesBase64Encoded`.
  - Gemini Native Image (`gemini-nano-banana-*`, `gemini-*-image`): `POST /v1beta/models/{model}:generateContent` dengan `generationConfig.responseModalities = ["IMAGE"]` dan `imageConfig: {aspectRatio}`, keluaran `candidates[].content.parts[].inlineData`.
- **Video (Veo)**:
  - `POST /v1beta/models/{model}:predictLongRunning` (`instances: [{prompt, image?: {bytesBase64Encoded, mimeType}}]`, `parameters: {aspectRatio}`).
  - Poll `GET /v1beta/{operation.name}` hingga `done == true` (backoff terbatas).
  - Ambil video dari `response.generateVideoResponse.generatedSamples[].video` (fallback `generatedSamples[]` / `videos[]`). Jika berupa `uri`, unduh dengan `x-goog-api-key` **hanya** jika host cocok dengan host Gemini API.
- **Speech (TTS)**:
  - `POST /v1beta/models/{model}:generateContent` (wajib `v1beta`) dengan `responseModalities: ["AUDIO"]` dan `speechConfig`:
    - Single-speaker: `voiceConfig.prebuiltVoiceConfig.voiceName`.
    - Multi-speaker: `multiSpeakerVoiceConfig.speakerVoiceConfigs[{speaker, voiceConfig}]`.
  - Gemini 3.8 TTS mengembalikan `audio/wav` (24 kHz mono PCM 16-bit *little-endian* dengan header RIFF); mode streaming serta model 2.5/3.1 sebelumnya mengembalikan PCM mentah 16-bit signed *little-endian* (`audio/L16;codec=pcm;rate=24000`, mono default 24 kHz; `rate=` dapat bervariasi). Mulai ADR-014, `audio/l16` dan `audio/pcm` dibungkus header RIFF/WAVE 44-byte menjadi `audio/wav`, sementara format terwadahi lain diteruskan utuh.
- **Music (Lyria)**:
  - **Penting (Desember 2026)**: `lyria-realtime-exp` / Live Music API resmi dimatikan pada **15 Desember 2026**. Permintaan ke model `realtime` ditolak dengan `CoreError.BadRequest` yang jelas.
  - `lyria-3.5`, `lyria-3-pro-preview`, `lyria-3-clip-preview`: `POST /v1beta/models/{model}:generateContent` dengan `responseModalities: ["AUDIO", "TEXT"]` (default MP3 44.1 kHz stereo; MIME type server diteruskan utuh).
  - Legacy `lyria-002`: `POST /v1beta/models/{model}:predict`, keluaran `predictions[].audioContent`.

### 1.7. Live API (`BidiGenerateContent`)
- Endpoint: `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent`.
- Pesan pertama wajib `setup` (`model: "models/..."`, `generationConfig.responseModalities`, `speechConfig`, `systemInstruction`, `inputAudioTranscription: {}`, `outputAudioTranscription: {}`, `sessionResumption`). Tunggu `setupComplete` sebelum mengirim input.
- **Perbedaan versi Live API (Oktober 2026)**: `enableAffectiveDialog` dihapus pada Gemini 3.8 Live / Gemini 4 Live dan tidak didukung pada Gemini 3.1 Flash Live Preview; `proactiveAudio` aktif permanen pada Gemini 3.8/4 Live (mengirim `false` mengembalikan error) dan hanya dapat dikonfigurasi pada Gemini 2.5 Flash Live. Klien hanya menyertakan kedua field tersebut untuk model `gemini-2.5-*` saat diminta `true`.
- Input realtime:
  - Audio PCM 16-bit LE 16 kHz: `realtimeInput.audio` (`mimeType: "audio/pcm;rate=16000"`).
  - Video JPEG: `realtimeInput.video` (`mimeType: "image/jpeg"`).
  - Teks: `realtimeInput.text`.
- Output server:
  - Audio PCM 24 kHz: `serverContent.modelTurn.parts[].inlineData`.
  - Transkrip: `serverContent.inputTranscription.text` (user) dan `serverContent.outputTranscription.text` (model).
  - Interupsi & selesai giliran: `serverContent.interrupted`, `serverContent.turnComplete`.
  - Resumption & pemutusan terencana: `sessionResumptionUpdate.newHandle` dan `goAway` (reconnect dengan `handle`). `sessionResumptionUpdate` hanya memperbarui handle bila `resumable != false` dan `newHandle` tidak kosong (selama generasi/tool call, server dapat mengirim `resumable: false` sementara). Handle yang *poisoned* (gagal dial `1007`/`1008` atau putus cepat `1011` di bawah ambang sehat `min(connect_timeout, 5s)`) dibersihkan agar reconnect berikutnya membuka sesi baru yang bersih. `contextWindowCompression` sengaja **tidak** diaktifkan secara default karena bug server `1011` pada sesi audio+video `gemini-3.1-flash-live-preview`.
- **Catatan timeout 120 detik**: server menutup koneksi tanpa aktivitas klien selama 120 detik dengan kode WS `1008` tanpa `goAway`; frame Ping/Pong WebSocket tidak mereset timer ini (tetapi tetap dikirim berkala untuk mendeteksi TCP half-open di jaringan seluler).

## 2. Google Drive REST v3 & Skema JSON Prompt AI Studio

- Base URL: `https://www.googleapis.com`, autentikasi `Authorization: Bearer <driveAccessToken>`.
- Pencarian folder: `GET /drive/v3/files?q=name = 'Google AI Studio' and mimeType = 'application/vnd.google-apps.folder' and trashed = false`.
- Daftar berpaginasi: `GET /drive/v3/files?q='<id>' in parents and trashed = false and (mimeType = 'application/vnd.google-makersuite.prompt' or mimeType = 'application/json')&orderBy=modifiedTime desc` (menyaring subfolder dan lampiran non-prompt seperti PDF/gambar/Docs di folder `Google AI Studio`, karena prompt asli AI Studio memakai `application/vnd.google-makersuite.prompt`).
- Baca isi: `GET /drive/v3/files/{fileId}?alt=media` (dengan fallback *best-effort* `GET /drive/v3/files/{fileId}?fields=name` bila JSON prompt tidak memiliki `title`).
- Tulis/update atomik: `POST /upload/drive/v3/files?uploadType=multipart` (baru, `application/json`) atau `PATCH /upload/drive/v3/files/{fileId}?uploadType=multipart` (update, tanpa field `mimeType` agar `application/vnd.google-makersuite.prompt` asli tetap terjaga).
- Rename/delete: `PATCH /drive/v3/files/{fileId}` dan `DELETE /drive/v3/files/{fileId}`.
- Scope `drive.file` hanya melihat file yang dibuat/dibuka aplikasi; fallback impor/ekspor manual disediakan oleh `parsePromptJson` / `serializePromptJson`.
- Skema JSON asli AI Studio:
  - `runSettings`: `model`, `temperature`, `topP`, `topK`, `maxOutputTokens`, `stopSequences`, `responseMimeType`, `responseSchema`, `safetySettings`, `mediaResolution`, `thinkingLevel` / `thinkingBudget` / `includeThoughts` (atau `thinkingConfig`), plus field tak dikenal.
  - `systemInstruction`: bisa `{}`, string, `{"text": "..."}`, atau `{"parts": [{"text": "..."}]}`.
  - `chunkedPrompt.chunks[]` (varian lama: `contents`, `prompts`, `messages`, `chunks`, atau array JSON langsung): `role`, `text`, `isThought`, `thoughtSignature`, `parts[]` (`text`, `thought`, `thoughtSignature`, `inlineData`, `fileData`, `functionCall`, `functionResponse`), plus metadata tak dikenal (`tokenCount`, `createTime`, `finishReason`, `driveDocument`, dll.).
  - `chunkedPrompt.pendingInputs` dan field root tak dikenal (mis. `citations`).

## 3. Versi Crate Rust & Ekosistem Android Terverifikasi (Desember 2026)

| Komponen | Versi | Catatan Verifikasi |
|---|---|---|
| `uniffi` | `=0.33.0` | Dirilis 2026-11-20. Proc-macro + JNA stabil (`uniffi-bindgen-kotlin-jni` masih eksperimental dengan isu Android `FindClass` #3116). Mendukung enum rekursif & `#[uniffi::export(foreign)]`. |
| `cargo-ndk` | `4.1.2` | Tag `v4.1.2` di `bbqsrc/cargo-ndk`. |
| `reqwest` | `0.13.5` | `default-features = false`, fitur `rustls-no-provider`, `json`, `http2`, `gzip`, `query` (fitur `charset` dilepas di ADR-017 untuk memangkas `encoding_rs` + `mime`; streaming memakai `response.chunk().await`, dan `resp.text()` memakai `String::from_utf8_lossy`). Menghindari `aws-lc-sys` dan `native-tls`. |
| `rustls` | `0.23` | `default-features = false`, fitur `ring`, `std`, `tls12`, `logging` + `webpki-roots = "0.26"` via `tls_backend_preconfigured` agar tidak memanggil `rustls-platform-verifier` (butuh JNI init di Android). |
| `tokio-tungstenite` | `0.30.0` | `rustls-tls-webpki-roots` (berbagi `rustls 0.23` & `webpki-roots 0.26`, nol duplikasi tabel root CA saat runtime). |
| `tokio` | `1` | `rt-multi-thread`, `net`, `time`, `sync`, `fs`, `io-util`, `macros`. |
| `pulldown-cmark` | `0.13` | `default-features = false` (tanpa HTML renderer/CLI), mendukung `ENABLE_TABLES` & `ENABLE_MATH`. |
| `aes-gcm` | `0.10` (`features = ["zeroize"]`) | AES-256-GCM + `aead::OsRng` (`getrandom`); fitur `zeroize` aktif (PR `#142`) agar *expanded key schedule* dan *GHASH subkey* internal `Aes256Gcm` dihapus saat drop (`aes-gcm v0.10.3 [aes,alloc,default,getrandom,rand_core,zeroize]`). |
| `sha2` / `hex` / `base64` / `zeroize` | `0.10` / `0.4` / `0.22` / `1.8` | Kriptografi & encoding murni Rust. |
| `wiremock` / `proptest` / `tempfile` | `0.6` / `1` / `3` | Dev-dependencies untuk uji tiruan & uji berbasis properti. |
| `net.java.dev.jna:jna` | `5.19.1` | Dirilis 2026-06-12 (`@aar` untuk Android, JAR untuk unit test JVM). |
| Gradle / AGP / Kotlin | `8.14.8` / `8.13.2` / `2.2.20` | `compileSdk = 36`, `minSdk = 28`, Java 17 (scaffold awal `2.2.21`, diselaraskan ke `2.2.20` oleh katalog `libs.versions.toml` `:platform` di PR `#2`). |

## Pembaruan Verifikasi API (2026-12-18 — Amandemen 0001 / Issue `#42`)

- **Resource `Model` (`GET /v1beta/models`)**: Berdasarkan `ai.google.dev/api/models`, field yang tersedia hanya `name`, `baseModelId`, `version`, `displayName`, `description`, `inputTokenLimit`, `outputTokenLimit`, `supportedGenerationMethods`, `thinking`, `temperature`, `maxTemperature`, `topP`, dan `topK`. Tidak ada field boolean wire khusus untuk `supportsThinkingLevels`, `supportsThinkingBudget`, `supportsTools`, `supportsMediaResolution`, maupun `supportsSafetySettings`.
- **Keluarga Gemini 4 & 3 (Des 2026)**: `gemini-4-argon` dinyatakan *deprecated* per 15 Des 2026 (otomatis diarahkan ke `gemini-4-carbon`); seri aktif mencakup `gemini-4-carbon` (*deliberate*), `gemini-4-neon` (*moderate*), dan `gemini-4-hydrogen` (*fast*). Gemini 4, Gemini 3.x, `nano-banana-3`/`2.1`, dan `gemini-robotics-er-2` memakai `thinkingLevel`; `gemini-2.5-*` dan `gemini-robotics-er-1.6` memakai `thinkingBudget` pada `:generateContent`/Live.
- **Live & Transkripsi/Terjemahan**: `gemini-4-live`, `gemini-3.8-live-extended-thinking`, dan `gemini-3.1-flash-live-preview` mendukung `thinkingLevel`; **`gemini-3.8-live`** tidak mendukung `thinkingLevel` (harus dihilangkan dari setup). `gemini-3.5-transcribe` / `gemini-transcribe-1` dan `gemini-3.5-live-translate` / `gemini-4-live-translate` tidak mendukung thinking maupun tools.
- **Media Resolution & Interactions `safety_settings`**: `mediaResolution` global pada `generationConfig` didukung seluruh model multimodal Gemini 2.5/3/4 (`low`/`medium`/`high`/`unspecified`; `ultra_high` hanya per-part untuk gambar). Pada Interactions API (`ai.google.dev/api/interactions-api`), `safety_settings` berada di level teratas dengan `type` huruf kecil (`harassment`, `hate_speech`, `sexually_explicit`, `dangerous_content`, `jailbreak`) dan `threshold` (`off`, `block_only_high`, `block_medium_and_above`, `block_low_and_above`).

### Tambahan Audit Siklus-5 (2026-12-18 — ADR-020)

- **`gemini-live-1` GA (`aistudio.google.com/docs/changelog`, 16 Des 2026)**: Model Live produksi GA pada `BidiGenerateContent` dan Live Interactions API (128K/64K, audio/video/image/text, *configurable thinking levels*, Google Search & *multi-step tool calling*). `gemini-live-duplex-1` hanya mendukung Live Interactions API (WebRTC/WS), bukan `BidiGenerateContent`.
- **Media Resolution `ULTRA_HIGH` (`ai.google.dev/gemini-api/docs/generate-content/media-resolution` & `interactions/media-resolution`)**: `MEDIA_RESOLUTION_ULTRA_HIGH` tidak tersedia secara global di `generationConfig.mediaResolution` — hanya per-part/per-item untuk gambar (2.240 token; `N/A` untuk video/audio/PDF) pada Gemini 3/4. Pada Interactions API, item media (`image`/`video`/`document`) menerima field `resolution` huruf kecil (`low`/`medium`/`high`/`ultra_high`).
- **Kode galat string Interactions API (`ai.google.dev/gemini-api/docs/api-errors`, 23 Okt 2026)**: Menggunakan string `code` (bukan integer HTTP/gRPC), a.l. `invalid_request`, `failed_precondition`, `out_of_range`, `parameter_unknown`, `not_found`, `model_not_found`, `already_exists`, `safety`, `jailbreak`, `prohibited_content`, `blocklist`, `recitation`, `language`, `spii`, `content_blocked`, `image_*`, `authentication` (401), `payment_required` (402, jangan retry), `permission_denied` (403), `rate_limit_exceeded`/`quota_exceeded`/`too_many_requests` (429), `service_unavailable` (503). Pada *background interaction* (`status: "failed"`), galat muncul pada array `errors`.

### Tambahan Audit Siklus-6 (2026-12-18 — ADR-021)

- **Interactions API *breaking changes* Mei 2026 (`ai.google.dev/gemini-api/docs/interactions-breaking-changes-may-2026`, `structured-output`, 21 Okt 2026)**: Skema lama dihapus 8 Juni 2026. `response_mime_type` top-level dihapus; structured output menggunakan objek polimorfik `response_format: { "type": "text", "mime_type": "application/json", "schema": ... }` (`mime_type`: `application/json` | `text/plain`).
- **Sitasi & *function calling* Interactions (`interactions/google-search`, `interactions/maps-grounding`, `interactions/url-context`, `interactions/function-calling`, `streaming`, Mei–Okt 2026)**: `google_search_result.result` hanya berisi `search_suggestions` HTML; sitasi sumber berada di `model_output.content[].annotations` (`type: "url_citation"` dengan `url`/`title`, `type: "place_citation"` dengan `url`/`name`). Pada streaming `function_call`, `step.start` mengirim `"arguments": {}` dan `step.delta` mengirim `{"type": "arguments_delta", "arguments": "..."}`. `function_result.result` berbentuk array konten `[{"type": "text", "text": "..."}]` (dengan `call_id` opsional dari `function_call.id`).
- **Dukungan `thinking_level: minimal` (`generate-content/thinking`, `live-api/capabilities`, Okt 2026)**: Didukung pada `gemini-3.6-flash`, `gemini-3.5-flash-lite`, `gemini-3.1-flash-lite`, `gemini-3-flash-preview`, `gemini-4-live`, `gemini-3.1-flash-live-preview`, `gemini-nano-banana-3`/`2.1`, dan `gemini-robotics-er-2-preview`. **Tidak didukung** pada Gemini 4 non-Live (`carbon`/`argon`/`neon`/`hydrogen`), `gemini-3.8-flash`, `gemini-3.8-live-extended-thinking`, `gemini-3/3.1-pro*`, maupun `gemini-2.5-*` di Interactions API (level terendah `low`).
- **Native image & Lyria (`music-generation`, `image-generation`, Sep–Okt 2026)**: `lyria-3.5`, `lyria-3-clip-preview`, dan `lyria-4` menerima input teks+gambar dan melayani `generateContent` maupun Interactions API di `v1beta`. Pada `:generateContent` Gemini 3/4 & Nano Banana (`gemini-3.1-flash-image`, `gemini-nano-banana-3`), `candidateCount` dipatok 1 (`> 1` ditolak HTTP 400).

### Tambahan Audit Siklus-7 (2026-12-18 — ADR-022)

- **Status terminal & *long decode* Interactions API (`api/interactions-api-v1`, `gemini-api/docs/long-decode`, `background-execution`, Sep–Okt 2026)**: Hanya `in_progress` dan `queued` yang bersifat *non-terminal*; `incomplete` adalah status terminal (mis. kehabisan `max_output_tokens`). `max_output_tokens > 65.536` dengan `background=false` mengembalikan HTTP 400; untuk *long decode* hingga 1M token diperlukan `background=true` dan `store=true`.
- **Sub-himpunan `thinkingLevel` terbatas (`generate-content/thinking`, 14 Okt 2026)**: `gemini-3-pro-preview` hanya mendukung `low` dan `high`; `gemini-3.1-flash-lite-image` hanya mendukung `minimal` dan `high`; `gemini-nano-banana-3` dan `gemini-nano-banana-2.1` hanya mendukung `minimal`, `medium`, dan `high`. Pada Gemini 3/4, `thinkingBudget` berstatus *deprecated* (dipetakan ke `thinkingLevel` terdekat dengan peringatan jika dikirim sendiri, HTTP 400 jika digabung dengan `thinkingLevel`).

### Tambahan Audit Siklus-9 (2026-12-18 — ADR-024)

- **Streaming *long decode* (`gemini-api/docs/long-decode`, `thinking`, `deep-research`, `aistudio.google.com/docs`, Okt–Des 2026)**: Baik permintaan streaming maupun non-streaming pada Interactions API mengembalikan HTTP 400 bila `max_output_tokens > 65.536` dengan `background=false`. Untuk *long decode* hingga 1M token (Gemini 4 `carbon`/`argon`/`neon`/`hydrogen`) secara streaming, `POST /v1beta/interactions` menerima kombinasi `background: true`, `stream: true`, dan `store: true`, dengan rekoneksi berulang menggunakan `GET /v1beta/interactions/{id}?stream=true&last_event_id=...` saat koneksi panjang terputus.
- **`maxOutputTokens` pada Nano Banana (`discuss.ai.google.dev/t/187561`, 14 Des 2026)**: Model pembuatan gambar Nano Banana (`gemini-nano-banana-3` dan `gemini-3.1-flash-image`) tidak mendukung `maxOutputTokens` (mengembalikan HTTP 400 `INVALID_ARGUMENT` pada `gemini-nano-banana-3` dan dapat memicu keluaran tidak lengkap pada `gemini-3.1-flash-image`).

### Tambahan Audit Siklus-10 (2026-12-18 — ADR-025)

- **Matriks lengkap Nano Banana / Gemini 3 Image (`gemini-api/docs/generate-content/image-generation`, Okt 2026)**: Seluruh keluarga Nano Banana — `gemini-nano-banana-3`, `gemini-nano-banana-2.1`, `gemini-3.1-flash-image` (Nano Banana 2), `gemini-3.1-flash-lite-image` (Nano Banana 2 Lite), dan `gemini-3-pro-image` (Nano Banana Pro) — tidak mendukung `maxOutputTokens` (wajib dihilangkan agar tidak memicu permintaan gagal atau keluaran tidak lengkap). Untuk `thinkingLevel`, baik `gemini-3.1-flash-image` maupun `gemini-3.1-flash-lite-image` hanya mendukung `minimal` dan `high` (default `minimal`), sedangkan `gemini-nano-banana-3` dan `gemini-nano-banana-2.1` mendukung `minimal`, `medium`, dan `high` (default `medium`).
- **Lyria 4 (`gemini-api/docs/music-generation`, Sep–Okt 2026)**: `lyria-4`, `lyria-3.5`, dan `lyria-3-clip-preview` semuanya melayani `generateContent` dan Interactions API (`v1beta`). `lyria-4` menghasilkan MP3 48 kHz stereo default (atau WAV 48 kHz) berdurasi ~45 detik–5 menit; pesan penolakan `lyria-realtime-exp` kini turut merujuk `lyria-4`.

### Tambahan Audit Siklus-11 (2026-12-18 — ADR-026)

- **Gemini 3.7 Flash & Gemma 4 (`whats-new-gemini-3.7`, `thinking`, `gemma/docs/core/gemma_on_gemini_api`, Jul–Okt 2026)**: `gemini-3.7-flash` hanya mendukung `thinking_level` `low`, `medium` (default), dan `high` (menolak `minimal`). Model Gemma 4 yang di-host di Gemini API (`gemma-4-31b-it`, `gemma-4-26b-a4b-it`) mendukung *thinking* berbasis *toggle* dengan hanya dua nilai `thinking_level`: `minimal` (nonaktif) dan `high` (aktif).
- **Status `incomplete` pada Interactions API streaming (`interactions-api-v1`, `google/adk-js#1555`, Des 2026)**: Ketika giliran streaming terpotong (mis. mencapai `max_output_tokens`), server dapat memancarkan `interaction.status_update` berstatus `incomplete` (atau `interaction.incomplete`) tanpa `interaction.completed`; klien tidak boleh menimpa alasan akhir menjadi `STOP`.
- **Filter RAI Veo & status Imagen (`discuss.ai.google.dev/t/113605`, `gemini-api/docs/image-generation`, Okt 2026)**: Ketika seluruh video Veo disaring oleh kebijakan RAI, operasi selesai dengan `done: true` dan `response.generateVideoResponse` memuat `raiMediaFilteredCount` / `raiMediaFilteredReasons` tanpa `generatedSamples`. Catatan katalog: keluarga legacy Imagen telah dinonaktifkan pada Gemini API (pengguna diarahkan ke Nano Banana); jalur `imagen*` tetap dipertahankan demi kompatibilitas kontrak/uji sambil memeriksa `error` dan `raiFilteredReason`.

### Tambahan Audit Siklus-12 (2026-12-18 — ADR-027)

- **Live API header `x-goog-api-key` & batas diam (`discuss.ai.google.dev/t/215384`, `live-api/get-started-websocket`, Des 2026)**: Autentikasi WebSocket `wss://.../BidiGenerateContent` memakai header `x-goog-api-key` terkonfirmasi aktif pada 17 Des 2026 (lebih aman daripada `?key=` di query string); batas diam klien 120 detik menutup dengan kode `1008` tanpa `goAway`.
- **`thinkingBudget` pada Gemini 4 & `thinking_level` pada Gemini 2.5 Interactions (`gemini-api/docs/thinking`, `interactions/thinking`, Okt–Des 2026)**: Pada Gemini 4 `generateContent`, `thinkingBudget` tunggal berstatus *deprecated* dan dipetakan ke `thinkingLevel` terdekat dengan peringatan (bukan HTTP 400; hanya penggabungan keduanya yang ditolak 400). Pada Interactions API, `gemini-2.5-{pro,flash,flash-lite}` mendukung `thinking_level` (`low`/`medium`/`high`) dan `thinking_summaries` (`auto`/`none`).

### Tambahan Audit Siklus-13 (2026-12-18 — ADR-028)

- **Peninjauan siklus hidup Live API terkait Issue `#107` (`[UI → Platform] Bound Live close and clean up on cancelled startup`)**: Di sisi Rust, `LiveSessionHandle::close` tidak memiliki titik `.await` (hanya memanggil `cancel.cancel()` dan `try_send(LiveCommand::Close)`), dan `FfiCoreBridge::live_connect` dijalankan lewat `run_on_runtime` (`AbortOnDrop`) serta `Drop for LiveSessionHandle`. Mengubah `FfiLiveChannel::close_session` menjadi sinkron (`close_now()`) menghilangkan alokasi `RustFuture` UniFFI sehingga penutupan FFI tidak mungkin tersuspensi atau diblokir jaringan; pembersihan `coreChannel` pasca-`core.liveConnect` pada startup yang dibatalkan, pembatasan `LiveSession.close`, serta penolakan eksplisit `LiveSession.sendText` saat `closed == true` sepenuhnya berada di `platform/.../LiveRepositoryImpl.kt`.

### Tambahan Audit Siklus-14 (2026-12-18 — ADR-029)

- **`thoughtSignature` pada part *tool* & eksekusi kode (`gemini-api/docs/generate-content/tool-combination`, `cloud.google.com/.../rest/v1/Content`, Des 2026)**: Gemini API menyematkan `thoughtSignature` (bersama `id` / `tool_type`) pada part non-teks seperti `executableCode`, `codeExecutionResult`, `toolCall`, dan `toolResponse`. Karena itu `parse_part` tidak boleh menganggap setiap objek bertanda `thoughtSignature` sebagai part teks kosong; hanya objek yang kuncinya terbatas pada `thought`/`isThought`/`thoughtSignature` (tanpa kunci payload lain) yang boleh dipetakan ke `FfiPart::Text`.
- **Verifikasi `tokio-tungstenite 0.30.0` vs `webpki-roots 0.26` (`docs.rs/crate/tokio-tungstenite/latest/source/Cargo.toml`, Des 2026)**: Fitur `rustls-tls-webpki-roots` pada `tokio-tungstenite 0.30.0` bergantung pada `webpki-roots = "0.26.0"`, sehingga dependensi langsung `webpki-roots = "0.26"` di `aistudio_core/Cargo.toml` tidak menggandakan bundel sertifikat akar TLS (tetap ditahan hingga `tokio-tungstenite` menaikkan versi mayornya).

### Tambahan Audit Siklus-17 (2026-12-18 — Daftar Suara Prebuilt Live API & TTS, C.3.1)

- **30 suara studio *prebuilt* resmi Gemini Live API & TTS** (sumber: `https://ai.google.dev/gemini-api/docs/generate-content/speech-generation` dan `https://ai.google.dev/gemini-api/docs/live-api/capabilities`, diverifikasi 2026-12-18). Berlaku pada Gemini 2.5 / 3.1 / 3.8 Live & TTS; pada `gemini-4-live` tersedia juga *Extended Voice Library* (>2.000 suara *prebuilt*) dan pada Gemini 3.8 TTS tersedia ratusan suara tambahan melalui `GET /v1beta/voices` (`type=prebuilt`), serta suara kustom `voice_...` (*voice design/replication/remixing*, TTS) dan `voicekey_...` (*stateless*, 7 hari). Di Live API (`BidiGenerateContent`), `voiceName` dikirim pada `setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName` (dan pada `gemini-3.8-live` / `gemini-4-live` mendukung `language_code` BCP-47 opsional; default `Zephyr` bila `voice_config` dikosongkan).

| Suara & Karakter | Suara & Karakter | Suara & Karakter |
| --- | --- | --- |
| **Zephyr** — Bright | **Puck** — Upbeat | **Charon** — Informative |
| **Kore** — Firm | **Fenrir** — Excitable | **Leda** — Youthful |
| **Orus** — Firm | **Aoede** — Breezy | **Callirrhoe** — Easy-going |
| **Autonoe** — Bright | **Enceladus** — Breathy | **Iapetus** — Clear |
| **Umbriel** — Easy-going | **Algieba** — Smooth | **Despina** — Smooth |
| **Erinome** — Clear | **Algenib** — Gravelly | **Rasalgethi** — Informative |
| **Laomedeia** — Upbeat | **Achernar** — Soft | **Alnilam** — Firm |
| **Schedar** — Even | **Gacrux** — Mature | **Pulcherrima** — Forward |
| **Achird** — Friendly | **Zubenelgenubi** — Casual | **Vindemiatrix** — Gentle |
| **Sadachbia** — Lively | **Sadaltager** — Knowledgeable | **Sulafat** — Warm |

- **Native image `count > 1` (`gemini-nano-banana-*` / Gemini 3+)**: Karena `:generateContent` menolak `candidateCount > 1` dengan HTTP 400 (lihat siklus-6), mulai PR `#142` (ADR-032) `gemini/media.rs` memenuhi `count > 1` lewat permintaan sekuensial terbatas (`clamp(1, 4)`) tanpa mengirim `candidateCount`, dengan laporan `Progress` dan pembatalan langsung via `tokio::select!`.


