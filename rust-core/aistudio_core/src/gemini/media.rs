#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::sync::Arc;
use std::time::Instant;

use base64::engine::general_purpose::STANDARD as BASE64;
use base64::Engine;
use serde_json::{json, Map, Value};

use crate::error::{sanitize_error_text, CoreError, CoreResult};
use crate::gemini::wire::{
    require_model_path, strip_model_prefix, supports_per_part_media_resolution,
    validate_resource_name,
};
use crate::gemini::{sleep_or_cancel, GeminiClient, API_KEY_HEADER};
use crate::runtime::with_retry;
use crate::types::{CancelToken, FfiAuthContext, FfiMediaEvent, FfiMediaRequest, FfiVoiceSpec};

pub async fn generate_media<F>(
    client: &GeminiClient,
    auth: &FfiAuthContext,
    req: &FfiMediaRequest,
    cancel: &Arc<CancelToken>,
    mut on_event: F,
) -> CoreResult<()>
where
    F: FnMut(FfiMediaEvent),
{
    let api_key = GeminiClient::require_api_key(auth)?;
    if cancel.is_cancelled() {
        return Err(CoreError::Cancelled {
            partial_text: String::new(),
        });
    }

    let mut emit = |ev| match ev {
        FfiMediaEvent::Result { mime_type, bytes } => on_event(FfiMediaEvent::Result {
            mime_type: normalize_media_mime(&mime_type),
            bytes,
        }),
        other => on_event(other),
    };

    let fut = async {
        match req {
            FfiMediaRequest::Image {
                model,
                prompt,
                aspect_ratio,
                count,
            } => {
                generate_image(
                    client,
                    api_key,
                    model,
                    prompt,
                    aspect_ratio,
                    *count,
                    &mut emit,
                )
                .await
            }
            FfiMediaRequest::Video {
                model,
                prompt,
                aspect_ratio,
                image_base64,
            } => {
                generate_video(
                    client,
                    api_key,
                    model,
                    prompt,
                    aspect_ratio,
                    image_base64.as_deref(),
                    cancel,
                    &mut emit,
                )
                .await
            }
            FfiMediaRequest::Speech {
                model,
                text,
                voices,
            } => generate_speech(client, api_key, model, text, voices, &mut emit).await,
            FfiMediaRequest::Music { model, prompt } => {
                generate_music(client, api_key, model, prompt, &mut emit).await
            }
        }
    };
    tokio::select! {
        biased;
        () = cancel.cancelled() => Err(CoreError::Cancelled { partial_text: String::new() }),
        res = fut => res,
    }
}

async fn generate_image<F: FnMut(FfiMediaEvent)>(
    client: &GeminiClient,
    api_key: &str,
    model: &str,
    prompt: &str,
    aspect_ratio: &str,
    count: i32,
    on_event: &mut F,
) -> CoreResult<()> {
    on_event(FfiMediaEvent::Progress { fraction: None });
    let short = strip_model_prefix(model).to_ascii_lowercase();
    let model_path = require_model_path(model)?;

    if short.starts_with("imagen") {
        let url = format!("{}/v1beta/{model_path}:predict", client.cfg.gemini_base_url);
        let mut params = Map::new();
        params.insert("sampleCount".to_owned(), json!(count.max(1)));
        let ratio = aspect_ratio.trim();
        if !ratio.is_empty() {
            params.insert("aspectRatio".to_owned(), json!(ratio));
        }
        let body = json!({
            "instances": [{ "prompt": prompt }],
            "parameters": Value::Object(params),
        });
        let val = client.post_json_once(&url, api_key, &body).await?;
        if let Some(err_val) = val.get("error").filter(|v| !v.is_null()) {
            return Err(CoreError::from_api_error_value(
                err_val,
                "image generation failed",
            ));
        }
        let preds = val
            .get("predictions")
            .and_then(Value::as_array)
            .filter(|a| !a.is_empty())
            .ok_or_else(|| {
                if let Some(reason) = val
                    .get("raiFilteredReason")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                {
                    CoreError::BadRequest {
                        detail: sanitize_error_text(reason),
                    }
                } else {
                    CoreError::Parse {
                        detail: "missing predictions in Imagen response".to_owned(),
                    }
                }
            })?;
        let mut emitted = false;
        let mut filtered_reasons: Vec<String> = Vec::new();
        for pred in preds {
            let Some(b64) = pred
                .get("bytesBase64Encoded")
                .and_then(Value::as_str)
                .filter(|s| !s.trim().is_empty())
            else {
                if let Some(reason) = pred
                    .get("raiFilteredReason")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                {
                    filtered_reasons.push(sanitize_error_text(reason));
                    continue;
                }
                return Err(CoreError::Parse {
                    detail: "missing bytesBase64Encoded in Imagen prediction".to_owned(),
                });
            };
            let mime = non_empty_mime(pred.get("mimeType"), "image/png");
            let bytes = decode_base64(b64)?;
            emitted = true;
            on_event(FfiMediaEvent::Result {
                mime_type: mime,
                bytes,
            });
        }
        if !emitted && !filtered_reasons.is_empty() {
            return Err(CoreError::BadRequest {
                detail: filtered_reasons.join("; "),
            });
        }
        return Ok(());
    }

    // Gemini native image generation (e.g., gemini-nano-banana-3, gemini-3.1-flash-image).
    // Gemini 3+ and Nano Banana reject `candidateCount > 1` with HTTP 400, so honor `count > 1`
    // via bounded sequential requests (capped at 4 to match Imagen / UI expectations).
    const MAX_NATIVE_IMAGE_COUNT: usize = 4;
    let url = format!(
        "{}/v1beta/{model_path}:generateContent",
        client.cfg.gemini_base_url
    );
    let mut gen_cfg = Map::new();
    gen_cfg.insert("responseModalities".to_owned(), json!(["IMAGE"]));
    let ratio = aspect_ratio.trim();
    if !ratio.is_empty() {
        gen_cfg.insert("imageConfig".to_owned(), json!({ "aspectRatio": ratio }));
    }
    let single_candidate_only =
        short.contains("nano-banana") || supports_per_part_media_resolution(model);
    if count > 1 && !single_candidate_only {
        gen_cfg.insert("candidateCount".to_owned(), json!(count));
    }
    let body = json!({
        "contents": [{ "role": "user", "parts": [{ "text": prompt }] }],
        "generationConfig": Value::Object(gen_cfg),
    });
    let iterations = if single_candidate_only {
        usize::try_from(count)
            .unwrap_or(1)
            .clamp(1, MAX_NATIVE_IMAGE_COUNT)
    } else {
        1
    };
    for idx in 0..iterations {
        let val = client.post_json_once(&url, api_key, &body).await?;
        emit_inline_media_from_generate(&val, "image/png", on_event)?;
        if iterations > 1 {
            on_event(FfiMediaEvent::Progress {
                fraction: Some((idx + 1) as f32 / iterations as f32),
            });
        }
    }
    Ok(())
}

#[allow(clippy::too_many_arguments)]
async fn generate_video<F: FnMut(FfiMediaEvent)>(
    client: &GeminiClient,
    api_key: &str,
    model: &str,
    prompt: &str,
    aspect_ratio: &str,
    image_base64: Option<&str>,
    cancel: &Arc<CancelToken>,
    on_event: &mut F,
) -> CoreResult<()> {
    on_event(FfiMediaEvent::Progress {
        fraction: Some(0.0),
    });
    let model_path = require_model_path(model)?;
    let url = format!(
        "{}/v1beta/{model_path}:predictLongRunning",
        client.cfg.gemini_base_url
    );

    let mut instance = Map::new();
    instance.insert("prompt".to_owned(), json!(prompt));
    if let Some(b64) = image_base64.filter(|s| !s.trim().is_empty()) {
        let mime = sniff_image_mime_from_base64(b64);
        instance.insert(
            "image".to_owned(),
            json!({ "bytesBase64Encoded": b64.trim(), "mimeType": mime }),
        );
    }

    let mut params = Map::new();
    let ratio = aspect_ratio.trim();
    if !ratio.is_empty() {
        params.insert("aspectRatio".to_owned(), json!(ratio));
    }
    let body = json!({
        "instances": [Value::Object(instance)],
        "parameters": Value::Object(params),
    });

    let mut op = client.post_json_once(&url, api_key, &body).await?;
    if let Some(err_val) = op.get("error").filter(|v| !v.is_null()) {
        return Err(CoreError::from_api_error_value(
            err_val,
            "video generation failed",
        ));
    }
    let op_name = op
        .get("name")
        .and_then(Value::as_str)
        .ok_or_else(|| CoreError::Parse {
            detail: "missing operation name in Veo predictLongRunning response".to_owned(),
        })?
        .to_owned();

    let start = Instant::now();
    let mut delay = client.cfg.poll_initial_delay;
    loop {
        if let Some(err_val) = op.get("error").filter(|v| !v.is_null()) {
            return Err(CoreError::from_api_error_value(
                err_val,
                "video generation failed",
            ));
        }
        if op.get("done").and_then(Value::as_bool).unwrap_or(false) {
            break;
        }
        let frac = op
            .get("metadata")
            .and_then(|m| m.get("progressPercent"))
            .and_then(Value::as_f64)
            .map(|p| (p / 100.0).clamp(0.0, 0.99) as f32);
        on_event(FfiMediaEvent::Progress { fraction: frac });

        if start.elapsed() > client.cfg.poll_timeout {
            return Err(CoreError::Timeout);
        }
        sleep_or_cancel(delay, cancel).await?;
        let safe_op = validate_resource_name(&op_name)?;
        let poll_url = format!("{}/v1beta/{safe_op}", client.cfg.gemini_base_url);
        op = client.get_json_with_retry(&poll_url, api_key).await?;
        delay = (delay * 3 / 2).min(client.cfg.poll_max_delay);
    }

    on_event(FfiMediaEvent::Progress {
        fraction: Some(1.0),
    });

    let response = op.get("response").ok_or_else(|| CoreError::Parse {
        detail: "completed Veo operation missing response".to_owned(),
    })?;
    let samples = response
        .get("generateVideoResponse")
        .and_then(|r| r.get("generatedSamples"))
        .or_else(|| response.get("generatedSamples"))
        .or_else(|| response.get("videos"))
        .and_then(Value::as_array)
        .ok_or_else(|| {
            veo_filtered_error(response).unwrap_or_else(|| CoreError::Parse {
                detail: "missing generatedSamples in Veo response".to_owned(),
            })
        })?;

    let mut emitted = false;
    for sample in samples {
        let video = sample.get("video").unwrap_or(sample);
        let mime = non_empty_mime(video.get("mimeType"), "video/mp4");
        if let Some(b64) = video
            .get("bytesBase64Encoded")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
        {
            on_event(FfiMediaEvent::Result {
                mime_type: mime,
                bytes: decode_base64(b64)?,
            });
            emitted = true;
        } else if let Some(uri) = video
            .get("uri")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            let bytes = download_video_safely(client, api_key, uri).await?;
            on_event(FfiMediaEvent::Result {
                mime_type: mime,
                bytes,
            });
            emitted = true;
        }
    }

    if !emitted {
        let err = veo_filtered_error(response).unwrap_or_else(|| CoreError::Parse {
            detail: "Veo response contained no downloadable video".to_owned(),
        });
        return Err(err);
    }
    Ok(())
}

async fn download_video_safely(
    client: &GeminiClient,
    api_key: &str,
    uri: &str,
) -> CoreResult<Vec<u8>> {
    let base = url::Url::parse(&client.cfg.gemini_base_url).map_err(|_| CoreError::Parse {
        detail: "invalid Gemini base URL".to_owned(),
    })?;
    let initial = resolve_video_download_url(&base, uri)?;
    with_retry(&client.cfg, || async {
        let mut current = initial.to_string();
        for _ in 0..6 {
            let attach_key = is_same_origin_host(&client.cfg.gemini_base_url, &current);
            let mut rb = client
                .http
                .get(&current)
                .timeout(client.cfg.request_timeout);
            if attach_key {
                rb = rb.header(API_KEY_HEADER, api_key);
            }
            let resp = rb.send().await.map_err(CoreError::from_reqwest)?;
            let status = resp.status();
            let headers = resp.headers().clone();
            if status.is_redirection() {
                let Some(loc) = headers
                    .get(reqwest::header::LOCATION)
                    .and_then(|v| v.to_str().ok())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                else {
                    return Err(CoreError::from_http(status, &headers, ""));
                };
                let resp_url = resp.url().clone();
                let next = resolve_video_download_url(&resp_url, loc)?;
                if next == resp_url {
                    return Err(CoreError::from_http(status, &headers, ""));
                }
                current = next.into();
                continue;
            }
            if !status.is_success() {
                let text = resp.text().await.unwrap_or_default();
                return Err(CoreError::from_http(status, &headers, &text));
            }
            return resp
                .bytes()
                .await
                .map(|b| b.to_vec())
                .map_err(CoreError::from_reqwest);
        }
        Err(CoreError::Network {
            detail: "too many redirects downloading video".to_owned(),
        })
    })
    .await
}

// Signed download URLs may be cross-origin, but never follow an HTTPS downgrade
// or accept embedded credentials. Preserve HTTP support for explicitly configured
// local/custom HTTP endpoints; do not include sensitive URLs in errors.
fn resolve_video_download_url(base: &url::Url, raw: &str) -> CoreResult<url::Url> {
    let target = base.join(raw).map_err(|_| CoreError::Parse {
        detail: "invalid video download URL".to_owned(),
    })?;
    if !matches!(target.scheme(), "http" | "https")
        || (base.scheme() == "https" && target.scheme() != "https")
        || !target.username().is_empty()
        || target.password().is_some()
    {
        return Err(CoreError::Parse {
            detail: "unsafe video download URL".to_owned(),
        });
    }
    Ok(target)
}

pub(crate) fn is_same_origin_host(base_url: &str, target_url: &str) -> bool {
    let Ok(base) = url::Url::parse(base_url) else {
        return false;
    };
    let Ok(target) = url::Url::parse(target_url) else {
        return false;
    };
    base.host_str().is_some()
        && base.host_str() == target.host_str()
        && base.port_or_known_default() == target.port_or_known_default()
        && target.scheme() == base.scheme()
}

async fn generate_speech<F: FnMut(FfiMediaEvent)>(
    client: &GeminiClient,
    api_key: &str,
    model: &str,
    text: &str,
    voices: &[FfiVoiceSpec],
    on_event: &mut F,
) -> CoreResult<()> {
    on_event(FfiMediaEvent::Progress { fraction: None });
    let model_path = require_model_path(model)?;
    let url = format!(
        "{}/v1beta/{model_path}:generateContent",
        client.cfg.gemini_base_url
    );

    let speech_config = if voices.len() >= 2 {
        let speakers: Vec<Value> = voices
            .iter()
            .map(|v| {
                let voice = v.voice.trim();
                let voice = if voice.is_empty() { "Puck" } else { voice };
                json!({
                    "speaker": v.speaker.trim(),
                    "voiceConfig": { "prebuiltVoiceConfig": { "voiceName": voice } }
                })
            })
            .collect();
        json!({ "multiSpeakerVoiceConfig": { "speakerVoiceConfigs": speakers } })
    } else {
        let voice_name = voices
            .first()
            .map(|v| v.voice.trim())
            .filter(|s| !s.is_empty())
            .unwrap_or("Puck");
        json!({ "voiceConfig": { "prebuiltVoiceConfig": { "voiceName": voice_name } } })
    };

    let body = json!({
        "contents": [{ "role": "user", "parts": [{ "text": text }] }],
        "generationConfig": {
            "responseModalities": ["AUDIO"],
            "speechConfig": speech_config,
        }
    });
    let val = client.post_json_once(&url, api_key, &body).await?;
    emit_inline_audio_from_generate(&val, "audio/wav", on_event)
}

/// Wraps headerless 16-bit signed little-endian PCM returned by Gemini TTS (`audio/l16` or
/// `audio/pcm`) in a 44-byte RIFF/WAVE header so ExoPlayer and MediaStore can play and save it.
fn wrap_raw_pcm_as_wav(mime_type: String, bytes: Vec<u8>) -> (String, Vec<u8>) {
    let lower = mime_type.trim().to_ascii_lowercase();
    let base = lower.split(';').next().unwrap_or("").trim();
    if base != "audio/l16" && base != "audio/pcm" {
        return (mime_type, bytes);
    }
    let Ok(data_len) = u32::try_from(bytes.len()) else {
        return (mime_type, bytes);
    };
    let Some(riff_size) = data_len.checked_add(36) else {
        return (mime_type, bytes);
    };
    let sample_rate = parse_mime_u32_param(&lower, "rate")
        .unwrap_or(24_000)
        .clamp(1, 384_000);
    let channels = parse_mime_u32_param(&lower, "channels")
        .unwrap_or(1)
        .clamp(1, 8) as u16;
    let bits_per_sample: u16 = 16;
    let block_align = channels * (bits_per_sample / 8);
    let byte_rate = sample_rate.saturating_mul(u32::from(block_align));

    let mut wav = Vec::with_capacity(44 + bytes.len());
    wav.extend_from_slice(b"RIFF");
    wav.extend_from_slice(&riff_size.to_le_bytes());
    wav.extend_from_slice(b"WAVE");
    wav.extend_from_slice(b"fmt ");
    wav.extend_from_slice(&16u32.to_le_bytes());
    wav.extend_from_slice(&1u16.to_le_bytes());
    wav.extend_from_slice(&channels.to_le_bytes());
    wav.extend_from_slice(&sample_rate.to_le_bytes());
    wav.extend_from_slice(&byte_rate.to_le_bytes());
    wav.extend_from_slice(&block_align.to_le_bytes());
    wav.extend_from_slice(&bits_per_sample.to_le_bytes());
    wav.extend_from_slice(b"data");
    wav.extend_from_slice(&data_len.to_le_bytes());
    wav.extend_from_slice(&bytes);
    ("audio/wav".to_owned(), wav)
}

fn parse_mime_u32_param(lower_mime: &str, key: &str) -> Option<u32> {
    for part in lower_mime.split(';').skip(1) {
        let Some((k, v)) = part.split_once('=') else {
            continue;
        };
        if k.trim() == key {
            return v.trim().trim_matches('"').parse::<u32>().ok();
        }
    }
    None
}

async fn generate_music<F: FnMut(FfiMediaEvent)>(
    client: &GeminiClient,
    api_key: &str,
    model: &str,
    prompt: &str,
    on_event: &mut F,
) -> CoreResult<()> {
    let short = strip_model_prefix(model).to_ascii_lowercase();
    if short.contains("realtime") {
        return Err(CoreError::BadRequest {
            detail: "Lyria RealTime (lyria-realtime-exp) was shut down on 2026-12-15; use lyria-4, lyria-3.5, or lyria-3-clip-preview.".to_owned(),
        });
    }
    on_event(FfiMediaEvent::Progress { fraction: None });
    let model_path = require_model_path(model)?;

    if short.contains("lyria-002") {
        let url = format!("{}/v1beta/{model_path}:predict", client.cfg.gemini_base_url);
        let body = json!({ "instances": [{ "prompt": prompt }] });
        let val = client.post_json_once(&url, api_key, &body).await?;
        if let Some(err_val) = val.get("error").filter(|v| !v.is_null()) {
            return Err(CoreError::from_api_error_value(
                err_val,
                "music generation failed",
            ));
        }
        let preds = val
            .get("predictions")
            .and_then(Value::as_array)
            .filter(|a| !a.is_empty())
            .ok_or_else(|| {
                if let Some(reason) = val
                    .get("raiFilteredReason")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                {
                    CoreError::BadRequest {
                        detail: sanitize_error_text(reason),
                    }
                } else {
                    CoreError::Parse {
                        detail: "missing predictions in Lyria response".to_owned(),
                    }
                }
            })?;
        let mut emitted = false;
        let mut filtered_reasons: Vec<String> = Vec::new();
        for pred in preds {
            let Some(b64) = pred
                .get("audioContent")
                .and_then(Value::as_str)
                .filter(|s| !s.trim().is_empty())
                .or_else(|| {
                    pred.get("bytesBase64Encoded")
                        .and_then(Value::as_str)
                        .filter(|s| !s.trim().is_empty())
                })
            else {
                if let Some(reason) = pred
                    .get("raiFilteredReason")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                {
                    filtered_reasons.push(sanitize_error_text(reason));
                    continue;
                }
                return Err(CoreError::Parse {
                    detail: "missing audioContent in Lyria prediction".to_owned(),
                });
            };
            let mime = non_empty_mime(pred.get("mimeType"), "audio/wav");
            let (mime_type, bytes) = wrap_raw_pcm_as_wav(mime, decode_base64(b64)?);
            on_event(FfiMediaEvent::Result { mime_type, bytes });
            emitted = true;
        }
        if !emitted && !filtered_reasons.is_empty() {
            return Err(CoreError::BadRequest {
                detail: filtered_reasons.join("; "),
            });
        }
        return Ok(());
    }

    // Lyria 4 / Lyria 3.5 / Lyria 3 via generateContent.
    let url = format!(
        "{}/v1beta/{model_path}:generateContent",
        client.cfg.gemini_base_url
    );
    let body = json!({
        "contents": [{ "role": "user", "parts": [{ "text": prompt }] }],
        "generationConfig": { "responseModalities": ["AUDIO", "TEXT"] },
    });
    let val = client.post_json_once(&url, api_key, &body).await?;
    emit_inline_audio_from_generate(&val, "audio/mpeg", on_event)
}

fn emit_inline_audio_from_generate<F: FnMut(FfiMediaEvent)>(
    val: &Value,
    default_mime: &str,
    on_event: &mut F,
) -> CoreResult<()> {
    let mut emit = |ev| match ev {
        FfiMediaEvent::Result { mime_type, bytes } => {
            let (mime_type, bytes) = wrap_raw_pcm_as_wav(mime_type, bytes);
            on_event(FfiMediaEvent::Result { mime_type, bytes });
        }
        other => on_event(other),
    };
    emit_inline_media_from_generate(val, default_mime, &mut emit)
}

fn emit_inline_media_from_generate<F: FnMut(FfiMediaEvent)>(
    val: &Value,
    default_mime: &str,
    on_event: &mut F,
) -> CoreResult<()> {
    let mut emitted = false;
    if let Some(candidates) = val.get("candidates").and_then(Value::as_array) {
        for cand in candidates {
            if let Some(parts) = cand
                .get("content")
                .and_then(|c| c.get("parts"))
                .and_then(Value::as_array)
            {
                for part in parts {
                    // Skip intermediate thinking draft images emitted by native image models.
                    if part
                        .get("thought")
                        .and_then(Value::as_bool)
                        .unwrap_or(false)
                    {
                        continue;
                    }
                    if let Some(inline) = part.get("inlineData").and_then(Value::as_object) {
                        if let Some(b64) = inline
                            .get("data")
                            .and_then(Value::as_str)
                            .filter(|s| !s.trim().is_empty())
                        {
                            let mime = non_empty_mime(inline.get("mimeType"), default_mime);
                            on_event(FfiMediaEvent::Result {
                                mime_type: mime,
                                bytes: decode_base64(b64)?,
                            });
                            emitted = true;
                        }
                    }
                }
            }
        }
    }
    if !emitted {
        return Err(missing_inline_media_error(val));
    }
    Ok(())
}

fn is_media_block_reason(reason: &str) -> bool {
    matches!(
        reason,
        "SAFETY"
            | "PROHIBITED_CONTENT"
            | "RECITATION"
            | "BLOCKLIST"
            | "SPII"
            | "LANGUAGE"
            | "IMAGE_SAFETY"
            | "IMAGE_PROHIBITED_CONTENT"
            | "IMAGE_RECITATION"
            | "IMAGE_OTHER"
            | "NO_IMAGE"
            | "IMAGE_NO_IMAGE"
    )
}

fn missing_inline_media_error(val: &Value) -> CoreError {
    if let Some(err_val) = val.get("error").filter(|v| !v.is_null()) {
        return CoreError::from_api_error_value(err_val, "media generation failed");
    }
    if let Some(pf) = val.get("promptFeedback").and_then(Value::as_object) {
        if let Some(reason) = pf
            .get("blockReason")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            let msg = pf
                .get("blockReasonMessage")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let raw = match msg {
                Some(m) => format!("media prompt blocked ({reason}): {m}"),
                None => format!("media prompt blocked ({reason})"),
            };
            return CoreError::BadRequest {
                detail: sanitize_error_text(&raw),
            };
        }
    }
    if let Some(candidates) = val.get("candidates").and_then(Value::as_array) {
        for cand in candidates {
            if let Some(reason) = cand
                .get("finishReason")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| is_media_block_reason(s))
            {
                let msg = cand
                    .get("finishMessage")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty());
                let raw = match msg {
                    Some(m) => format!("media generation blocked ({reason}): {m}"),
                    None => format!("media generation blocked ({reason})"),
                };
                return CoreError::BadRequest {
                    detail: sanitize_error_text(&raw),
                };
            }
        }
    }
    CoreError::Parse {
        detail: "response contained no inline media payload".to_owned(),
    }
}

fn non_empty_mime(val: Option<&Value>, default_mime: &str) -> String {
    val.and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(default_mime)
        .to_owned()
}

fn veo_filtered_error(response: &Value) -> Option<CoreError> {
    let gvr = response.get("generateVideoResponse").unwrap_or(response);
    let reasons: Vec<&str> = gvr
        .get("raiMediaFilteredReasons")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .collect()
        })
        .unwrap_or_default();
    if !reasons.is_empty() {
        return Some(CoreError::BadRequest {
            detail: sanitize_error_text(&reasons.join("; ")),
        });
    }
    let count = gvr
        .get("raiMediaFilteredCount")
        .and_then(Value::as_i64)
        .unwrap_or(0);
    if count > 0 {
        return Some(CoreError::BadRequest {
            detail: format!("video generation filtered by safety policy ({count})"),
        });
    }
    None
}

/// Strips optional `;param=...` suffixes and lowercases the MIME essence so Android `MediaStore`
/// and file extension derivation receive a clean RFC media type (e.g. `audio/wav`).
fn normalize_media_mime(raw: &str) -> String {
    let essence = raw.split(';').next().unwrap_or(raw).trim();
    if essence.is_empty() {
        "application/octet-stream".to_owned()
    } else {
        essence.to_ascii_lowercase()
    }
}

fn decode_base64(raw: &str) -> CoreResult<Vec<u8>> {
    let trimmed = raw.trim();
    let decoded = if trimmed.bytes().any(|b| b.is_ascii_whitespace()) {
        let compact: Vec<u8> = trimmed
            .bytes()
            .filter(|b| !b.is_ascii_whitespace())
            .collect();
        BASE64.decode(&compact)
    } else {
        BASE64.decode(trimmed)
    };
    decoded.map_err(|e| CoreError::Parse {
        detail: format!("invalid base64 media payload: {e}"),
    })
}

fn sniff_image_mime_from_base64(b64: &str) -> &'static str {
    let prefix: Vec<u8> = b64
        .bytes()
        .filter(|b| !b.is_ascii_whitespace())
        .take(16)
        .collect();
    if prefix.len() < 4 {
        return "image/png";
    }
    let aligned = prefix.len() - (prefix.len() % 4);
    let Ok(bytes) = BASE64.decode(&prefix[..aligned]) else {
        return "image/png";
    };
    if bytes.starts_with(&[0xFF, 0xD8, 0xFF]) {
        "image/jpeg"
    } else if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        "image/webp"
    } else {
        "image/png"
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::gemini::tests::{auth, mock_gemini};
    use wiremock::matchers::{method, path};
    use wiremock::{Mock, MockServer, ResponseTemplate};

    #[tokio::test]
    async fn veo_long_running_poll_and_download() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let video_url = format!("{}/download/vid.mp4", server.uri());

        Mock::given(method("POST"))
            .and(path("/v1beta/models/veo-3:predictLongRunning"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "name": "operations/veo-1",
                "done": false,
                "metadata": {"progressPercent": 25}
            })))
            .mount(&server)
            .await;

        Mock::given(method("GET"))
            .and(path("/v1beta/operations/veo-1"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "name": "operations/veo-1",
                "done": true,
                "response": {
                    "generateVideoResponse": {
                        "generatedSamples": [{"video": {"uri": video_url, "mimeType": "video/mp4"}}]
                    }
                }
            })))
            .mount(&server)
            .await;

        Mock::given(method("GET"))
            .and(path("/download/vid.mp4"))
            .respond_with(ResponseTemplate::new(200).set_body_bytes(b"MP4DATA".to_vec()))
            .mount(&server)
            .await;

        let mut events = Vec::new();
        generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Video {
                model: "veo-3".to_owned(),
                prompt: "ocean wave".to_owned(),
                aspect_ratio: "16:9".to_owned(),
                image_base64: None,
            },
            &CancelToken::new(),
            |e| events.push(e),
        )
        .await
        .unwrap();

        assert!(events.iter().any(|e| matches!(e, FfiMediaEvent::Progress { fraction: Some(f) } if (*f - 0.25).abs() < 0.01)));
        assert!(events.iter().any(|e| matches!(e, FfiMediaEvent::Result { mime_type, bytes } if mime_type == "video/mp4" && bytes == b"MP4DATA")));
    }

    #[tokio::test]
    async fn image_tts_and_lyria_generation() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let b64 = BASE64.encode(b"PAYLOAD");

        // Imagen
        Mock::given(method("POST"))
            .and(path("/v1beta/models/imagen-4:predict"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "predictions": [{"bytesBase64Encoded": b64, "mimeType": "image/jpeg"}]
            })))
            .mount(&server)
            .await;
        let mut evs = Vec::new();
        generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Image {
                model: "imagen-4".to_owned(),
                prompt: "cat".to_owned(),
                aspect_ratio: "1:1".to_owned(),
                count: 1,
            },
            &CancelToken::new(),
            |e| evs.push(e),
        )
        .await
        .unwrap();
        assert!(evs.iter().any(
            |e| matches!(e, FfiMediaEvent::Result { mime_type, .. } if mime_type == "image/jpeg")
        ));

        // Native Gemini image skips intermediate thought draft parts and strips MIME params.
        Mock::given(method("POST"))
            .and(path("/v1beta/models/gemini-nano-banana-3:generateContent"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "candidates": [{"content": {"parts": [
                    {"thought": true, "inlineData": {"mimeType": "image/png", "data": BASE64.encode(b"DRAFT")}},
                    {"inlineData": {"mimeType": "IMAGE/PNG; charset=binary", "data": BASE64.encode(b"FINAL")}}
                ]}}]
            })))
            .mount(&server)
            .await;
        let mut nat_evs = Vec::new();
        generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Image {
                model: "gemini-nano-banana-3".to_owned(),
                prompt: "sunset".to_owned(),
                aspect_ratio: "16:9".to_owned(),
                count: 2,
            },
            &CancelToken::new(),
            |e| nat_evs.push(e),
        )
        .await
        .unwrap();
        let reqs = server.received_requests().await.unwrap();
        let nat_reqs: Vec<_> = reqs
            .iter()
            .filter(|r| r.url.path() == "/v1beta/models/gemini-nano-banana-3:generateContent")
            .collect();
        assert_eq!(nat_reqs.len(), 2);
        for req in nat_reqs {
            let nat_body: Value = req.body_json().unwrap();
            assert!(nat_body["generationConfig"].get("candidateCount").is_none());
        }
        assert!(nat_evs.iter().any(|e| matches!(
            e,
            FfiMediaEvent::Progress { fraction: Some(f) } if (*f - 0.5).abs() < 1e-6
        )));
        let nat_results: Vec<_> = nat_evs
            .into_iter()
            .filter_map(|e| match e {
                FfiMediaEvent::Result { mime_type, bytes } => Some((mime_type, bytes)),
                _ => None,
            })
            .collect();
        assert_eq!(
            nat_results,
            vec![
                ("image/png".to_owned(), b"FINAL".to_vec()),
                ("image/png".to_owned(), b"FINAL".to_vec()),
            ]
        );

        // Multi-speaker TTS
        Mock::given(method("POST"))
            .and(path("/v1beta/models/gemini-3.8-flash-tts:generateContent"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "candidates": [{"content": {"parts": [{"inlineData": {"mimeType": "audio/wav", "data": b64}}]}}]
            })))
            .mount(&server)
            .await;
        let mut tts_evs = Vec::new();
        generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Speech {
                model: "gemini-3.8-flash-tts".to_owned(),
                text: "Hello!".to_owned(),
                voices: vec![
                    FfiVoiceSpec {
                        speaker: "A".to_owned(),
                        voice: "Puck".to_owned(),
                    },
                    FfiVoiceSpec {
                        speaker: "B".to_owned(),
                        voice: "Zephyr".to_owned(),
                    },
                ],
            },
            &CancelToken::new(),
            |e| tts_evs.push(e),
        )
        .await
        .unwrap();
        assert!(tts_evs.iter().any(
            |e| matches!(e, FfiMediaEvent::Result { mime_type, .. } if mime_type == "audio/wav")
        ));

        // Lyria 3.5
        Mock::given(method("POST"))
            .and(path("/v1beta/models/lyria-3.5:generateContent"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "candidates": [{"content": {"parts": [{"inlineData": {"mimeType": "audio/mpeg", "data": b64}}]}}]
            })))
            .mount(&server)
            .await;
        let mut mus_evs = Vec::new();
        generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Music {
                model: "lyria-3.5".to_owned(),
                prompt: "ambient".to_owned(),
            },
            &CancelToken::new(),
            |e| mus_evs.push(e),
        )
        .await
        .unwrap();
        assert!(mus_evs.iter().any(
            |e| matches!(e, FfiMediaEvent::Result { mime_type, .. } if mime_type == "audio/mpeg")
        ));

        // Empty Imagen predictions array returns Parse error instead of silent Ok.
        Mock::given(method("POST"))
            .and(path("/v1beta/models/imagen-4-empty:predict"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({"predictions": []})))
            .mount(&server)
            .await;
        let empty_err = generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Image {
                model: "imagen-4-empty".to_owned(),
                prompt: "cat".to_owned(),
                aspect_ratio: "1:1".to_owned(),
                count: 1,
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(empty_err, CoreError::Parse { .. }));

        // Deprecated Lyria RealTime rejected clearly
        let err = generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Music {
                model: "lyria-realtime-exp".to_owned(),
                prompt: "x".to_owned(),
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(err, CoreError::BadRequest { .. }));
    }

    #[test]
    fn video_download_url_rejects_downgrade_and_credentials() {
        let base = url::Url::parse("https://api.example.test/v1beta/operation").unwrap();
        for raw in [
            "http://cdn.example.test/video?token=secret",
            "https://user:secret@cdn.example.test/video",
            "file:///tmp/video",
        ] {
            let err = resolve_video_download_url(&base, raw).unwrap_err();
            assert!(matches!(err, CoreError::Parse { .. }));
            assert!(!format!("{err:?}").contains("secret"));
        }
        assert_eq!(
            resolve_video_download_url(&base, "https://cdn.example.test/video?sig=x")
                .unwrap()
                .as_str(),
            "https://cdn.example.test/video?sig=x"
        );
        let local = url::Url::parse("http://localhost/api").unwrap();
        assert_eq!(
            resolve_video_download_url(&local, "/video")
                .unwrap()
                .as_str(),
            "http://localhost/video"
        );
    }

    #[test]
    fn api_key_origin_check_prevents_leak() {
        assert!(is_same_origin_host(
            "https://generativelanguage.googleapis.com",
            "https://generativelanguage.googleapis.com/v1beta/files/x:download"
        ));
        assert!(!is_same_origin_host(
            "https://generativelanguage.googleapis.com",
            "https://storage.googleapis.com/bucket/signed.mp4"
        ));
        assert!(!is_same_origin_host(
            "https://generativelanguage.googleapis.com",
            "https://generativelanguage.googleapis.com:8443/v1beta/files/x"
        ));
    }

    #[test]
    fn tts_wraps_raw_pcm_l16_as_wav_and_keeps_wav_unchanged() {
        let pcm = vec![0x01, 0x02, 0x03, 0x04];
        let (mime, wav) =
            wrap_raw_pcm_as_wav("audio/L16;codec=pcm;rate=24000".to_owned(), pcm.clone());
        assert_eq!(mime, "audio/wav");
        assert_eq!(wav.len(), 48);
        assert_eq!(&wav[0..4], b"RIFF");
        assert_eq!(u32::from_le_bytes([wav[4], wav[5], wav[6], wav[7]]), 40);
        assert_eq!(&wav[8..12], b"WAVE");
        assert_eq!(u16::from_le_bytes([wav[22], wav[23]]), 1);
        assert_eq!(
            u32::from_le_bytes([wav[24], wav[25], wav[26], wav[27]]),
            24_000
        );
        assert_eq!(&wav[40..44], &4u32.to_le_bytes());
        assert_eq!(&wav[44..], &pcm[..]);

        let (kept_mime, kept) = wrap_raw_pcm_as_wav("audio/wav".to_owned(), b"RIFF...".to_vec());
        assert_eq!(kept_mime, "audio/wav");
        assert_eq!(kept, b"RIFF...");
        assert_eq!(normalize_media_mime("AUDIO/WAV; rate=24000"), "audio/wav");
        assert_eq!(decode_base64("QU\nJD\r\n").unwrap(), b"ABC");
    }

    #[tokio::test]
    async fn video_download_rejects_same_origin_redirect_with_credentials() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let credential_uri = server.uri().replacen("http://", "http://user:secret@", 1);
        let location = format!("{credential_uri}/target");
        Mock::given(method("GET"))
            .and(path("/start"))
            .respond_with(ResponseTemplate::new(302).insert_header("location", location.as_str()))
            .mount(&server)
            .await;
        let err = download_video_safely(&client, "api-key", &format!("{}/start", server.uri()))
            .await
            .unwrap_err();
        assert!(matches!(err, CoreError::Parse { .. }));
        assert!(!format!("{err:?}").contains("secret"));
        let requests = server.received_requests().await.unwrap();
        assert_eq!(requests.len(), 1);
        assert_eq!(requests[0].url.path(), "/start");
    }

    #[tokio::test]
    async fn video_download_strips_api_key_across_cross_origin_redirect() {
        let api_server = MockServer::start().await;
        let cdn_server = MockServer::start().await;
        let client = mock_gemini(&api_server.uri());
        let cdn_url = format!("{}/signed.mp4", cdn_server.uri());

        Mock::given(method("GET"))
            .and(path("/v1beta/files/v1:download"))
            .and(wiremock::matchers::header("x-goog-api-key", "test-api-key"))
            .respond_with(ResponseTemplate::new(302).insert_header("location", cdn_url.as_str()))
            .mount(&api_server)
            .await;

        Mock::given(method("GET"))
            .and(path("/signed.mp4"))
            .respond_with(ResponseTemplate::new(200).set_body_bytes(b"CDN_MP4".to_vec()))
            .mount(&cdn_server)
            .await;

        let initial = format!("{}/v1beta/files/v1:download", api_server.uri());
        let bytes = download_video_safely(&client, "test-api-key", &initial)
            .await
            .unwrap();
        assert_eq!(bytes, b"CDN_MP4");

        let cdn_reqs = cdn_server.received_requests().await.unwrap();
        assert_eq!(cdn_reqs.len(), 1);
        assert!(
            !cdn_reqs[0].headers.contains_key("x-goog-api-key"),
            "x-goog-api-key leaked to cross-origin redirect target"
        );
    }

    #[test]
    fn missing_inline_media_maps_safety_and_block_reasons() {
        let mut emit = |_| {};
        let pf = json!({
            "promptFeedback": {
                "blockReason": "SAFETY",
                "blockReasonMessage": "blocked key=secret123"
            }
        });
        assert!(matches!(
            emit_inline_media_from_generate(&pf, "image/png", &mut emit),
            Err(CoreError::BadRequest { detail })
                if detail.contains("SAFETY") && !detail.contains("secret123")
        ));

        let cand = json!({
            "candidates": [{
                "finishReason": "IMAGE_SAFETY",
                "finishMessage": "policy"
            }]
        });
        assert!(matches!(
            emit_inline_media_from_generate(&cand, "image/png", &mut emit),
            Err(CoreError::BadRequest { detail }) if detail.contains("IMAGE_SAFETY")
        ));

        let empty = json!({"candidates": [{"finishReason": "STOP"}]});
        assert!(matches!(
            emit_inline_media_from_generate(&empty, "image/png", &mut emit),
            Err(CoreError::Parse { .. })
        ));
    }

    #[tokio::test]
    async fn veo_rai_filter_maps_to_bad_request_and_blank_aspect_omitted() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());

        Mock::given(method("POST"))
            .and(path("/v1beta/models/veo-3:predictLongRunning"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "name": "operations/veo-rai",
                "done": true,
                "response": {
                    "generateVideoResponse": {
                        "raiMediaFilteredCount": 1,
                        "raiMediaFilteredReasons": ["blocked by policy key=secret99"]
                    }
                }
            })))
            .mount(&server)
            .await;

        let err = generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Video {
                model: "veo-3".to_owned(),
                prompt: "test".to_owned(),
                aspect_ratio: "  ".to_owned(),
                image_base64: None,
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        let ok = matches!(
            &err,
            CoreError::BadRequest { detail }
                if detail.contains("blocked by policy") && !detail.contains("secret99")
        );
        assert!(ok, "unexpected error: {err:?}");

        let reqs = server.received_requests().await.unwrap();
        let sent: Value = serde_json::from_slice(&reqs[0].body).unwrap();
        assert!(sent["parameters"].get("aspectRatio").is_none());

        assert_eq!(non_empty_mime(Some(&json!("  ")), "image/png"), "image/png");
        assert_eq!(
            non_empty_mime(Some(&json!("image/jpeg")), "image/png"),
            "image/jpeg"
        );
        assert!(matches!(
            veo_filtered_error(&json!({"raiMediaFilteredCount": 2})),
            Some(CoreError::BadRequest { detail }) if detail.contains("(2)")
        ));
    }

    #[tokio::test]
    async fn imagen_per_prediction_rai_veo_init_error_and_tts_trimming() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let img_b64 = BASE64.encode(b"\x89PNG");

        // 1. Imagen partial RAI filter skips filtered entry and emits valid image.
        Mock::given(method("POST"))
            .and(path("/v1beta/models/imagen-3.0:predict"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "predictions": [
                    {"raiFilteredReason": "policy hit"},
                    {"bytesBase64Encoded": img_b64, "mimeType": "image/png"}
                ]
            })))
            .mount(&server)
            .await;
        let mut emitted = Vec::new();
        generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Image {
                model: "imagen-3.0".to_owned(),
                prompt: "p".to_owned(),
                aspect_ratio: "1:1".to_owned(),
                count: 2,
            },
            &CancelToken::new(),
            |ev| emitted.push(ev),
        )
        .await
        .unwrap();
        let results: Vec<_> = emitted
            .iter()
            .filter(|e| matches!(e, FfiMediaEvent::Result { bytes, .. } if bytes == b"\x89PNG"))
            .collect();
        assert_eq!(results.len(), 1);

        // 2. Imagen all-filtered predictions return sanitized BadRequest.
        let server2 = MockServer::start().await;
        let client2 = mock_gemini(&server2.uri());
        Mock::given(method("POST"))
            .and(path("/v1beta/models/imagen-3.0:predict"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "predictions": [{"raiFilteredReason": "blocked key=secret42"}]
            })))
            .mount(&server2)
            .await;
        let err = generate_media(
            &client2,
            &auth(),
            &FfiMediaRequest::Image {
                model: "imagen-3.0".to_owned(),
                prompt: "p".to_owned(),
                aspect_ratio: "1:1".to_owned(),
                count: 1,
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(
            &err,
            CoreError::BadRequest { detail }
                if detail.contains("blocked") && !detail.contains("secret42")
        ));

        // 3. Veo initial response carrying `error` without `name` maps API error.
        Mock::given(method("POST"))
            .and(path("/v1beta/models/veo-3:predictLongRunning"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "error": {"code": 400, "status": "INVALID_ARGUMENT", "message": "bad prompt"}
            })))
            .mount(&server2)
            .await;
        let veo_err = generate_media(
            &client2,
            &auth(),
            &FfiMediaRequest::Video {
                model: "veo-3".to_owned(),
                prompt: "p".to_owned(),
                aspect_ratio: "16:9".to_owned(),
                image_base64: None,
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(veo_err, CoreError::BadRequest { .. }));

        // 4. TTS trims speaker/voice and falls back blank voice to "Puck".
        let wav_b64 = BASE64.encode(b"\x00\x01");
        Mock::given(method("POST"))
            .and(path("/v1beta/models/gemini-2.5-flash-tts:generateContent"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "candidates": [{"content": {"parts": [
                    {"inlineData": {"mimeType": "audio/wav", "data": wav_b64}}
                ]}}]
            })))
            .mount(&server2)
            .await;
        generate_media(
            &client2,
            &auth(),
            &FfiMediaRequest::Speech {
                model: "gemini-2.5-flash-tts".to_owned(),
                text: "hi".to_owned(),
                voices: vec![
                    FfiVoiceSpec {
                        speaker: " Host ".to_owned(),
                        voice: "   ".to_owned(),
                    },
                    FfiVoiceSpec {
                        speaker: "Guest ".to_owned(),
                        voice: " Kore ".to_owned(),
                    },
                ],
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap();
        let reqs = server2.received_requests().await.unwrap();
        let sent: Value = serde_json::from_slice(&reqs.last().unwrap().body).unwrap();
        let sc = &sent["generationConfig"]["speechConfig"]["multiSpeakerVoiceConfig"];
        let cfgs = sc["speakerVoiceConfigs"].as_array().unwrap();
        assert_eq!(cfgs[0]["speaker"], "Host");
        assert_eq!(
            cfgs[0]["voiceConfig"]["prebuiltVoiceConfig"]["voiceName"],
            "Puck"
        );
        assert_eq!(cfgs[1]["speaker"], "Guest");
        assert_eq!(
            cfgs[1]["voiceConfig"]["prebuiltVoiceConfig"]["voiceName"],
            "Kore"
        );
    }

    #[tokio::test]
    async fn veo_poll_error_without_done_fails_immediately() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        Mock::given(method("POST"))
            .and(path("/v1beta/models/veo-3:predictLongRunning"))
            .respond_with(
                ResponseTemplate::new(200)
                    .set_body_json(json!({"name": "operations/v1", "done": false})),
            )
            .expect(1)
            .mount(&server)
            .await;
        Mock::given(method("GET"))
            .and(path("/v1beta/operations/v1"))
            .respond_with(
                ResponseTemplate::new(200)
                    .set_body_json(json!({"error": {"code": 7, "message": "denied"}})),
            )
            .expect(1)
            .mount(&server)
            .await;

        let err = generate_media(
            &client,
            &auth(),
            &FfiMediaRequest::Video {
                model: "veo-3".to_owned(),
                prompt: "wave".to_owned(),
                aspect_ratio: String::new(),
                image_base64: None,
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(err, CoreError::Forbidden { .. }));

        // Empty bytesBase64Encoded falls through to video.uri; blank inlineData.data is ignored;
        // Lyria 002 raiFilteredReason maps to BadRequest.
        let s2 = MockServer::start().await;
        let c2 = mock_gemini(&s2.uri());
        let dl = format!("{}/video.mp4", s2.uri());
        Mock::given(method("POST"))
            .and(path("/v1beta/models/veo-3:predictLongRunning"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "name": "operations/v2",
                "done": true,
                "response": {
                    "generateVideoResponse": {
                        "generatedSamples": [{
                            "video": {
                                "bytesBase64Encoded": "  ",
                                "uri": dl,
                                "mimeType": "video/mp4"
                            }
                        }]
                    }
                }
            })))
            .mount(&s2)
            .await;
        Mock::given(method("GET"))
            .and(path("/video.mp4"))
            .respond_with(ResponseTemplate::new(200).set_body_bytes(b"MP4DATA".as_slice()))
            .mount(&s2)
            .await;
        let mut got = Vec::new();
        generate_media(
            &c2,
            &auth(),
            &FfiMediaRequest::Video {
                model: "veo-3".to_owned(),
                prompt: "wave".to_owned(),
                aspect_ratio: String::new(),
                image_base64: None,
            },
            &CancelToken::new(),
            |ev| {
                if let FfiMediaEvent::Result { bytes, .. } = ev {
                    got.push(bytes);
                }
            },
        )
        .await
        .unwrap();
        assert_eq!(got, vec![b"MP4DATA".to_vec()]);

        Mock::given(method("POST"))
            .and(path("/v1beta/models/lyria-002:predict"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "predictions": [{"raiFilteredReason": "copyright"}]
            })))
            .mount(&s2)
            .await;
        let music_err = generate_media(
            &c2,
            &auth(),
            &FfiMediaRequest::Music {
                model: "lyria-002".to_owned(),
                prompt: "song".to_owned(),
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(
            music_err,
            CoreError::BadRequest { detail } if detail.contains("copyright")
        ));

        let empty_inline = json!({
            "candidates": [{
                "finishReason": "SAFETY",
                "content": {"parts": [{"inlineData": {"mimeType": "image/png", "data": " "}}]}
            }]
        });
        let mut noop = |_| {};
        let inline_res = emit_inline_media_from_generate(&empty_inline, "image/png", &mut noop);
        assert!(matches!(inline_res, Err(CoreError::BadRequest { .. })));

        // Lyria 002 top-level raiFilteredReason and blank audioContent fallback.
        let s3 = MockServer::start().await;
        let c3 = mock_gemini(&s3.uri());
        Mock::given(method("POST"))
            .and(path("/v1beta/models/lyria-002:predict"))
            .respond_with(
                ResponseTemplate::new(200).set_body_json(json!({"raiFilteredReason": "policy"})),
            )
            .up_to_n_times(1)
            .mount(&s3)
            .await;
        let top_err = generate_media(
            &c3,
            &auth(),
            &FfiMediaRequest::Music {
                model: "lyria-002".to_owned(),
                prompt: "x".to_owned(),
            },
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(top_err, CoreError::BadRequest { detail } if detail.contains("policy")));

        Mock::given(method("POST"))
            .and(path("/v1beta/models/lyria-002:predict"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "predictions": [{
                    "audioContent": "   ",
                    "bytesBase64Encoded": "AQID",
                    "mimeType": "audio/mpeg"
                }]
            })))
            .mount(&s3)
            .await;
        let mut music_bytes = Vec::new();
        generate_media(
            &c3,
            &auth(),
            &FfiMediaRequest::Music {
                model: "lyria-002".to_owned(),
                prompt: "y".to_owned(),
            },
            &CancelToken::new(),
            |ev| {
                if let FfiMediaEvent::Result { bytes, .. } = ev {
                    music_bytes.push(bytes);
                }
            },
        )
        .await
        .unwrap();
        assert_eq!(music_bytes, vec![vec![1, 2, 3]]);

        // Explicit same-URL redirect in video download fails on hop 1 without retrying.
        let loop_uri = format!("{}/vid/loop.mp4", s3.uri());
        Mock::given(method("GET"))
            .and(path("/vid/loop.mp4"))
            .respond_with(ResponseTemplate::new(302).insert_header("location", "/vid/loop.mp4"))
            .expect(1)
            .mount(&s3)
            .await;
        let dl_err = download_video_safely(&c3, "k", &loop_uri)
            .await
            .unwrap_err();
        assert!(matches!(dl_err, CoreError::Internal { detail } if detail.contains("302")));
    }
}
