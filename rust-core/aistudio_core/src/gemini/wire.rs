#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::collections::HashSet;

use serde::Deserialize;
use serde_json::{json, Map, Value};

use crate::drive::codec::{
    media_resolution_to_wire, parse_part, serialize_part, thinking_level_to_upper,
};
use crate::error::{CoreError, CoreResult};
use crate::types::{
    FfiCitation, FfiContent, FfiGenerateRequest, FfiGenerateResult, FfiMediaResolution,
    FfiModelInfo, FfiPart, FfiRunSettings, FfiStreamEvent, FfiThinkingConfig, FfiThinkingLevel,
    FfiToolsConfig, FfiUsageInfo,
};

pub fn normalize_model_path(model: &str) -> String {
    let trimmed = model.trim().trim_start_matches('/');
    if trimmed.starts_with("models/") {
        trimmed.to_owned()
    } else {
        format!("models/{trimmed}")
    }
}

pub fn strip_model_prefix(model: &str) -> &str {
    let trimmed = model.trim().trim_start_matches('/');
    trimmed.strip_prefix("models/").unwrap_or(trimmed)
}

pub fn require_model_id(model: &str) -> CoreResult<&str> {
    let id = strip_model_prefix(model);
    if id.is_empty()
        || id == "."
        || id.contains('/')
        || id.contains('\\')
        || id.contains('?')
        || id.contains('#')
        || id.contains(':')
        || id.contains('%')
        || id.contains("..")
        || id.chars().any(|c| c.is_whitespace() || c.is_control())
    {
        return Err(CoreError::BadRequest {
            detail: "invalid or empty model id".to_owned(),
        });
    }
    Ok(id)
}

pub fn require_model_path(model: &str) -> CoreResult<String> {
    let id = require_model_id(model)?;
    Ok(format!("models/{id}"))
}

/// Validates a multi-segment API resource name (such as `files/abc` or `operations/123`) before
/// interpolating it into a request URL path.
pub fn validate_resource_name(name: &str) -> CoreResult<&str> {
    let trimmed = name.trim().trim_start_matches('/');
    if trimmed.is_empty()
        || trimmed.contains("..")
        || trimmed.contains('\\')
        || trimmed.contains('?')
        || trimmed.contains('#')
        || trimmed.contains('%')
        || trimmed.chars().any(|c| c.is_whitespace() || c.is_control())
        || trimmed.split('/').any(|seg| seg.is_empty() || seg == ".")
    {
        return Err(CoreError::Parse {
            detail: "invalid resource name returned by server".to_owned(),
        });
    }
    Ok(trimmed)
}

pub fn is_budget_generation_model(model: &str) -> bool {
    let id = strip_model_prefix(model).to_ascii_lowercase();
    id.starts_with("gemini-2.5") || id.starts_with("gemini-2.0") || id.contains("robotics-er-1.")
}

/// Returns `true` for Gemini 3+ models that support per-part / per-item media resolution
/// (including image-only `ultra_high`).
pub(crate) fn supports_per_part_media_resolution(model: &str) -> bool {
    let id = strip_model_prefix(model).to_ascii_lowercase();
    parse_gemini_version(&id).is_some_and(|v| v >= (3, 0))
}

/// Returns `true` for Nano Banana / Gemini 3 image generation models that do not support
/// `maxOutputTokens` (`gemini-nano-banana-*`, `gemini-3.1-flash-image*`,
/// `gemini-3.1-flash-lite-image*`, `gemini-3-pro-image*`; setting it can cause HTTP 400 or
/// incomplete outputs).
pub(crate) fn rejects_max_output_tokens(model: &str) -> bool {
    let id = strip_model_prefix(model).to_ascii_lowercase();
    id.contains("nano-banana")
        || id.starts_with("gemini-3.1-flash-image")
        || id.starts_with("gemini-3.1-flash-lite-image")
        || id.starts_with("gemini-3-pro-image")
}

/// Normalizes a requested thinking level to the nearest supported level for models with
/// restricted level sets (per Gemini thinking & image-generation docs, Oct 2026):
/// - `gemini-3-pro*`: `low`, `high`
/// - `gemini-3.1-flash-image*`, `gemini-3.1-flash-lite-image*`, `gemma-4-*`: `minimal`, `high`
/// - `nano-banana-3*` / `nano-banana-2.1*`: `minimal`, `medium`, `high`
/// - `gemini-4-*` (non-Live), `gemini-3.8-*`, `gemini-3.7-*`, `gemini-3.1-pro*`, `gemini-2.5-*`: `low`+
pub(crate) fn normalize_thinking_level(model: &str, lvl: FfiThinkingLevel) -> FfiThinkingLevel {
    let id = strip_model_prefix(model).to_ascii_lowercase();
    if id.starts_with("gemini-3.1-flash-lite-image")
        || id.starts_with("gemini-3.1-flash-image")
        || id.starts_with("gemma-4-")
    {
        return match lvl {
            FfiThinkingLevel::Low | FfiThinkingLevel::Medium => FfiThinkingLevel::High,
            other => other,
        };
    }
    if id.contains("nano-banana-3") || id.contains("nano-banana-2.1") {
        return match lvl {
            FfiThinkingLevel::Low => FfiThinkingLevel::Medium,
            other => other,
        };
    }
    if id.starts_with("gemini-3-pro") {
        return match lvl {
            FfiThinkingLevel::Minimal => FfiThinkingLevel::Low,
            FfiThinkingLevel::Medium => FfiThinkingLevel::High,
            other => other,
        };
    }
    if lvl != FfiThinkingLevel::Minimal {
        return lvl;
    }
    let no_minimal = (id.starts_with("gemini-4-") && !id.starts_with("gemini-4-live"))
        || id.starts_with("gemini-3.8-")
        || id.starts_with("gemini-3.7-")
        || id.starts_with("gemini-3.1-pro")
        || id.starts_with("gemini-2.5-");
    if no_minimal {
        FfiThinkingLevel::Low
    } else {
        lvl
    }
}

fn is_image_part(part: &FfiPart) -> bool {
    let mime = match part {
        FfiPart::InlineData { mime_type, .. } | FfiPart::FileData { mime_type, .. } => {
            mime_type.trim().as_bytes()
        }
        _ => return false,
    };
    mime.get(..6)
        .is_some_and(|prefix| prefix.eq_ignore_ascii_case(b"image/"))
}

pub fn build_generate_content_body(req: &FfiGenerateRequest) -> CoreResult<Value> {
    let mut root = Map::new();
    let ultra_high_per_part = req.settings.media_resolution == FfiMediaResolution::UltraHigh
        && supports_per_part_media_resolution(&req.model);

    let contents: Vec<Value> = req
        .contents
        .iter()
        .map(|c| {
            let parts: Vec<Value> = c
                .parts
                .iter()
                .map(|p| {
                    let mut val = serialize_part(p);
                    if ultra_high_per_part && is_image_part(p) {
                        if let Some(obj) = val.as_object_mut() {
                            obj.insert(
                                "mediaResolution".to_owned(),
                                json!({ "level": "MEDIA_RESOLUTION_ULTRA_HIGH" }),
                            );
                        }
                    }
                    val
                })
                .collect();
            json!({
                "role": c.role,
                "parts": parts,
            })
        })
        .collect();
    root.insert("contents".to_owned(), Value::Array(contents));

    if let Some(sys) = req
        .system_instruction
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        root.insert(
            "systemInstruction".to_owned(),
            json!({ "parts": [{ "text": sys }] }),
        );
    }

    let gen_cfg = build_generation_config(&req.model, &req.settings)?;
    if !gen_cfg.is_empty() {
        root.insert("generationConfig".to_owned(), Value::Object(gen_cfg));
    }

    if !req.settings.safety.is_empty() {
        let safety: Vec<Value> = req
            .settings
            .safety
            .iter()
            .map(|s| json!({ "category": s.category, "threshold": s.threshold }))
            .collect();
        root.insert("safetySettings".to_owned(), Value::Array(safety));
    }

    let tools = build_tools(&req.tools)?;
    if !tools.is_empty() {
        root.insert("tools".to_owned(), Value::Array(tools));
    }

    Ok(Value::Object(root))
}

pub fn build_count_tokens_body(req: &FfiGenerateRequest) -> CoreResult<Value> {
    let has_extra = req
        .system_instruction
        .as_deref()
        .is_some_and(|s| !s.trim().is_empty())
        || has_any_tool(&req.tools)
        || req.settings.media_resolution != FfiMediaResolution::Unspecified
        || req
            .settings
            .response_mime_type
            .as_deref()
            .is_some_and(|s| !s.trim().is_empty())
        || req
            .settings
            .response_schema_json
            .as_deref()
            .is_some_and(|s| !s.trim().is_empty())
        || !req.settings.safety.is_empty();

    if has_extra {
        let mut inner = match build_generate_content_body(req)? {
            Value::Object(m) => m,
            _ => Map::new(),
        };
        inner.insert(
            "model".to_owned(),
            Value::String(normalize_model_path(&req.model)),
        );
        Ok(json!({ "generateContentRequest": Value::Object(inner) }))
    } else {
        let contents: Vec<Value> = req
            .contents
            .iter()
            .map(|c| {
                json!({
                    "role": c.role,
                    "parts": c.parts.iter().map(serialize_part).collect::<Vec<_>>(),
                })
            })
            .collect();
        Ok(json!({ "contents": contents }))
    }
}

fn has_any_tool(tools: &FfiToolsConfig) -> bool {
    tools.google_search
        || tools.google_maps
        || tools.url_context
        || tools.code_execution
        || tools
            .function_declarations_json
            .as_deref()
            .is_some_and(|s| !s.trim().is_empty())
}

fn build_generation_config(model: &str, s: &FfiRunSettings) -> CoreResult<Map<String, Value>> {
    let mut cfg = Map::new();
    if let Some(t) = s.temperature {
        let num = serde_json::Number::from_f64(t).ok_or_else(|| CoreError::BadRequest {
            detail: "temperature must be a finite number".to_owned(),
        })?;
        cfg.insert("temperature".to_owned(), Value::Number(num));
    }
    if let Some(p) = s.top_p {
        let num = serde_json::Number::from_f64(p).ok_or_else(|| CoreError::BadRequest {
            detail: "topP must be a finite number".to_owned(),
        })?;
        cfg.insert("topP".to_owned(), Value::Number(num));
    }
    if let Some(k) = s.top_k {
        cfg.insert("topK".to_owned(), Value::from(k));
    }
    if let Some(max) = s.max_output_tokens {
        if !rejects_max_output_tokens(model) {
            cfg.insert("maxOutputTokens".to_owned(), Value::from(max));
        }
    }
    if !s.stop_sequences.is_empty() {
        cfg.insert("stopSequences".to_owned(), json!(s.stop_sequences));
    }
    // Global `generationConfig.mediaResolution` rejects `MEDIA_RESOLUTION_ULTRA_HIGH`; image
    // parts receive per-part `ULTRA_HIGH` on Gemini 3+, while global falls back to `HIGH`.
    let global_mr = match s.media_resolution {
        FfiMediaResolution::UltraHigh => FfiMediaResolution::High,
        other => other,
    };
    if let Some(mr) = media_resolution_to_wire(global_mr) {
        cfg.insert("mediaResolution".to_owned(), Value::String(mr.to_owned()));
    }
    if let Some(mime) = s
        .response_mime_type
        .as_deref()
        .map(str::trim)
        .filter(|m| !m.is_empty())
    {
        cfg.insert(
            "responseMimeType".to_owned(),
            Value::String(mime.to_owned()),
        );
    }
    if let Some(ref schema_raw) = s.response_schema_json {
        let trimmed = schema_raw.trim();
        if !trimmed.is_empty() {
            let schema: Value =
                serde_json::from_str(trimmed).map_err(|e| CoreError::BadRequest {
                    detail: format!("invalid responseSchemaJson: {e}"),
                })?;
            cfg.insert("responseSchema".to_owned(), schema);
            cfg.entry("responseMimeType".to_owned())
                .or_insert_with(|| Value::String("application/json".to_owned()));
        }
    }
    if let Some(ref tc) = s.thinking {
        let tc_obj = build_thinking_config(model, tc);
        if !tc_obj.is_empty() {
            cfg.insert("thinkingConfig".to_owned(), Value::Object(tc_obj));
        }
    }
    Ok(cfg)
}

/// Never emits `thinkingLevel` and `thinkingBudget` simultaneously (Gemini returns HTTP 400),
/// and omits `thinkingLevel` on budget-only models (Gemini 2.5 / Robotics-ER 1.x) when a caller
/// carries over a stale level setting after switching models.
pub fn build_thinking_config(model: &str, tc: &FfiThinkingConfig) -> Map<String, Value> {
    let mut obj = Map::new();
    let budget_only = is_budget_generation_model(model);
    match (tc.level, tc.budget_tokens) {
        (Some(lvl), Some(budget)) => {
            if budget_only {
                obj.insert("thinkingBudget".to_owned(), Value::from(budget));
            } else {
                let norm = normalize_thinking_level(model, lvl);
                obj.insert(
                    "thinkingLevel".to_owned(),
                    Value::String(thinking_level_to_upper(norm).to_owned()),
                );
            }
        }
        (Some(lvl), None) => {
            if !budget_only {
                let norm = normalize_thinking_level(model, lvl);
                obj.insert(
                    "thinkingLevel".to_owned(),
                    Value::String(thinking_level_to_upper(norm).to_owned()),
                );
            }
        }
        (None, Some(budget)) => {
            obj.insert("thinkingBudget".to_owned(), Value::from(budget));
        }
        (None, None) => {}
    }
    obj.insert(
        "includeThoughts".to_owned(),
        Value::Bool(tc.include_thoughts),
    );
    obj
}

fn build_tools(tools: &FfiToolsConfig) -> CoreResult<Vec<Value>> {
    let mut out = Vec::new();
    if tools.google_search {
        out.push(json!({ "googleSearch": {} }));
    }
    if tools.google_maps {
        out.push(json!({ "googleMaps": {} }));
    }
    if tools.url_context {
        out.push(json!({ "urlContext": {} }));
    }
    if tools.code_execution {
        out.push(json!({ "codeExecution": {} }));
    }
    if let Some(raw) = tools
        .function_declarations_json
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let val: Value = serde_json::from_str(raw).map_err(|e| CoreError::BadRequest {
            detail: format!("invalid functionDeclarationsJson: {e}"),
        })?;
        match val {
            Value::Array(arr) => {
                if !arr.is_empty() {
                    out.push(json!({ "functionDeclarations": arr }));
                }
            }
            Value::Object(obj) => {
                if let Some(decls) = obj.get("functionDeclarations") {
                    if !(obj.len() == 1 && decls.as_array().is_some_and(Vec::is_empty)) {
                        out.push(Value::Object(obj));
                    }
                } else {
                    out.push(json!({ "functionDeclarations": [Value::Object(obj)] }));
                }
            }
            _ => {
                return Err(CoreError::BadRequest {
                    detail: "functionDeclarationsJson must be a JSON array or object".to_owned(),
                });
            }
        }
    }
    Ok(out)
}

pub fn parse_generate_response(val: &Value) -> CoreResult<FfiGenerateResult> {
    let mut contents = Vec::new();
    let mut citations = Vec::new();
    let mut seen = HashSet::new();

    if let Some(candidates) = val.get("candidates").and_then(Value::as_array) {
        for cand in candidates {
            if let Some(content) = cand.get("content").and_then(Value::as_object) {
                let role = content
                    .get("role")
                    .and_then(Value::as_str)
                    .unwrap_or("model")
                    .to_owned();
                let parts = content
                    .get("parts")
                    .and_then(Value::as_array)
                    .map(|arr| {
                        arr.iter()
                            .filter_map(|raw| {
                                parse_part(raw).or_else(|| {
                                    format_code_execution_part(raw).map(|text| FfiPart::Text {
                                        text,
                                        is_thought: false,
                                        thought_signature: raw
                                            .get("thoughtSignature")
                                            .and_then(Value::as_str)
                                            .map(ToOwned::to_owned),
                                    })
                                })
                            })
                            .collect::<Vec<_>>()
                    })
                    .unwrap_or_default();
                contents.push(FfiContent { role, parts });
            }
            for cit in extract_citations(cand) {
                let key = format!("{}|{}", cit.kind, cit.uri);
                if seen.insert(key) {
                    citations.push(cit);
                }
            }
        }
    }

    let usage = extract_usage(val);
    // Only record an explicit Interactions API `interactionId`; `:generateContent` returns
    // `responseId`, which is not a valid `previous_interaction_id` for `/v1beta/interactions`.
    let interaction_id = val
        .get("interactionId")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);

    Ok(FfiGenerateResult {
        contents,
        usage,
        citations,
        interaction_id,
    })
}

pub fn parse_stream_chunk(
    val: &Value,
    seen_citations: &mut HashSet<String>,
) -> Vec<FfiStreamEvent> {
    let mut events = Vec::new();
    let mut new_citations = Vec::new();
    let mut finish_reason: Option<String> = None;

    if let Some(candidates) = val.get("candidates").and_then(Value::as_array) {
        if let Some(cand) = candidates.first() {
            if let Some(parts) = cand
                .get("content")
                .and_then(|c| c.get("parts"))
                .and_then(Value::as_array)
            {
                for raw_part in parts {
                    match parse_part(raw_part) {
                        Some(FfiPart::Text {
                            text, is_thought, ..
                        }) if !text.is_empty() => {
                            if is_thought {
                                events.push(FfiStreamEvent::ThoughtDelta { text });
                            } else {
                                events.push(FfiStreamEvent::TextDelta { text });
                            }
                        }
                        Some(FfiPart::FunctionCall { name, args_json }) => {
                            events.push(FfiStreamEvent::Call { name, args_json });
                        }
                        None => {
                            if let Some(text) = format_code_execution_part(raw_part) {
                                events.push(FfiStreamEvent::TextDelta { text });
                            }
                        }
                        _ => {}
                    }
                }
            }
            for cit in extract_citations(cand) {
                let key = format!("{}|{}", cit.kind, cit.uri);
                if seen_citations.insert(key) {
                    new_citations.push(cit);
                }
            }
            if let Some(reason) = cand
                .get("finishReason")
                .and_then(Value::as_str)
                .filter(|r| !r.is_empty() && *r != "FINISH_REASON_UNSPECIFIED")
            {
                finish_reason = Some(reason.to_owned());
            }
        }
    }

    if !new_citations.is_empty() {
        events.push(FfiStreamEvent::Grounding {
            citations: new_citations,
        });
    }
    if let Some(usage) = extract_usage(val) {
        events.push(FfiStreamEvent::Usage { usage });
    }
    if finish_reason.is_none() {
        if let Some(reason) = val
            .get("promptFeedback")
            .and_then(|pf| pf.get("blockReason"))
            .and_then(Value::as_str)
            .filter(|r| !r.is_empty() && *r != "BLOCK_REASON_UNSPECIFIED")
        {
            finish_reason = Some(reason.to_owned());
        }
    }
    if let Some(reason) = finish_reason {
        events.push(FfiStreamEvent::Finished { reason });
    }
    events
}

pub fn extract_usage(val: &Value) -> Option<FfiUsageInfo> {
    let u = val.get("usageMetadata")?.as_object()?;
    let prompt_tokens = read_i32(u, "promptTokenCount");
    let output_tokens = read_i32(u, "candidatesTokenCount");
    let thought_tokens = read_i32(u, "thoughtsTokenCount");
    let total_tokens = read_i32(u, "totalTokenCount");
    Some(FfiUsageInfo {
        prompt_tokens,
        output_tokens,
        thought_tokens,
        total_tokens,
    })
}

fn read_i32(map: &Map<String, Value>, key: &str) -> i32 {
    map.get(key)
        .and_then(Value::as_i64)
        .and_then(|n| i32::try_from(n.max(0)).ok())
        .unwrap_or(0)
}

pub fn extract_citations(candidate: &Value) -> Vec<FfiCitation> {
    let mut out = Vec::new();
    if let Some(chunks) = candidate
        .get("groundingMetadata")
        .and_then(|gm| gm.get("groundingChunks"))
        .and_then(Value::as_array)
    {
        for chunk in chunks {
            if let Some(web) = chunk.get("web").and_then(Value::as_object) {
                if let Some(uri) = web
                    .get("uri")
                    .and_then(Value::as_str)
                    .filter(|s| !s.is_empty())
                {
                    out.push(FfiCitation {
                        title: web
                            .get("title")
                            .and_then(Value::as_str)
                            .map(ToOwned::to_owned),
                        uri: uri.to_owned(),
                        kind: "search".to_owned(),
                    });
                }
            }
            if let Some(maps) = chunk.get("maps").and_then(Value::as_object) {
                if let Some(uri) = maps
                    .get("uri")
                    .and_then(Value::as_str)
                    .filter(|s| !s.is_empty())
                {
                    out.push(FfiCitation {
                        title: maps
                            .get("title")
                            .and_then(Value::as_str)
                            .map(ToOwned::to_owned),
                        uri: uri.to_owned(),
                        kind: "maps".to_owned(),
                    });
                }
            }
            if let Some(ctx) = chunk.get("retrievedContext").and_then(Value::as_object) {
                if let Some(uri) = ctx
                    .get("uri")
                    .and_then(Value::as_str)
                    .filter(|s| !s.is_empty())
                {
                    out.push(FfiCitation {
                        title: ctx
                            .get("title")
                            .and_then(Value::as_str)
                            .map(ToOwned::to_owned),
                        uri: uri.to_owned(),
                        kind: "url".to_owned(),
                    });
                }
            }
        }
    }
    if let Some(urls) = candidate
        .get("urlContextMetadata")
        .and_then(|m| m.get("urlMetadata"))
        .and_then(Value::as_array)
    {
        for item in urls {
            if let Some(uri) = item
                .get("retrievedUrl")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
            {
                out.push(FfiCitation {
                    title: None,
                    uri: uri.to_owned(),
                    kind: "url".to_owned(),
                });
            }
        }
    }
    out
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ListModelsResponse {
    #[serde(default)]
    pub models: Vec<ModelWire>,
    pub next_page_token: Option<String>,
}

pub(crate) fn format_fenced_code(language: &str, body: &str) -> String {
    let mut fence_len = 3usize;
    for line in body.lines() {
        let ticks = line.trim_start().bytes().take_while(|&b| b == b'`').count();
        if ticks >= fence_len {
            fence_len = ticks + 1;
        }
    }
    let fence = "`".repeat(fence_len);
    let lang = language
        .trim()
        .replace(['`', '\r', '\n'], "")
        .to_ascii_lowercase();
    let trimmed_body = body.trim_end_matches(['\r', '\n']);
    format!("\n{fence}{lang}\n{trimmed_body}\n{fence}\n")
}

fn format_code_execution_part(raw: &Value) -> Option<String> {
    let obj = raw.as_object()?;
    if let Some(exec) = obj.get("executableCode").and_then(Value::as_object) {
        let code = exec
            .get("code")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())?;
        let lang = exec
            .get("language")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty() && !s.eq_ignore_ascii_case("LANGUAGE_UNSPECIFIED"))
            .unwrap_or("python");
        return Some(format_fenced_code(lang, code));
    }
    if let Some(res) = obj.get("codeExecutionResult").and_then(Value::as_object) {
        let output = res
            .get("output")
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())?;
        let outcome = res
            .get("outcome")
            .and_then(Value::as_str)
            .unwrap_or("OUTCOME_OK");
        let label = if outcome.eq_ignore_ascii_case("OUTCOME_OK") {
            "output"
        } else {
            "text"
        };
        return Some(format_fenced_code(label, output));
    }
    None
}

#[derive(Debug, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ModelWire {
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub base_model_id: Option<String>,
    #[serde(default)]
    pub display_name: String,
    pub description: Option<String>,
    pub input_token_limit: Option<i64>,
    pub output_token_limit: Option<i64>,
    #[serde(default)]
    pub thinking: Option<bool>,
    #[serde(default)]
    pub supported_generation_methods: Vec<String>,
}

/// Extracts `(major, minor)` from a `gemini-<major>[.<minor>]` identifier delimited by `-` or EOL.
fn parse_gemini_version(id: &str) -> Option<(u32, u32)> {
    let rest = id.strip_prefix("gemini-")?;
    let major_end = rest.bytes().take_while(u8::is_ascii_digit).count();
    if major_end == 0 {
        return None;
    }
    let major: u32 = rest[..major_end].parse().ok()?;
    let after_major = &rest[major_end..];
    if let Some(after_dot) = after_major.strip_prefix('.') {
        let minor_end = after_dot.bytes().take_while(u8::is_ascii_digit).count();
        if minor_end == 0 {
            return None;
        }
        let after_minor = &after_dot[minor_end..];
        if !after_minor.is_empty() && !after_minor.starts_with('-') {
            return None;
        }
        let minor: u32 = after_dot[..minor_end].parse().ok()?;
        Some((major, minor))
    } else if after_major.is_empty() || after_major.starts_with('-') {
        Some((major, 0))
    } else {
        None
    }
}

/// Classifies Gemini `models.list` entries using API metadata (`thinking`, `baseModelId`,
/// `supportedGenerationMethods`) with conservative family classification (ADR-007, ADR-019,
/// ADR-034, ADR-035).
///
/// The five precision capability flags (Treaty Amendment 0001) and `supports_live` (Treaty
/// Amendment 0002) are conservative: `false` means unconfirmed so the UI disables the
/// corresponding control or excludes the model from Live mode rather than guessing.
pub fn classify_model(wire: ModelWire) -> FfiModelInfo {
    let id = strip_model_prefix(&wire.name).to_owned();
    let lower = id.to_ascii_lowercase();
    let base_lower = wire
        .base_model_id
        .as_deref()
        .map(strip_model_prefix)
        .map(str::to_ascii_lowercase)
        .filter(|s| !s.is_empty());
    let base_ref = base_lower.as_deref();
    let version = parse_gemini_version(&lower).or_else(|| base_ref.and_then(parse_gemini_version));

    let has_methods = !wire.supported_generation_methods.is_empty();
    let supports_method = |target: &str| {
        wire.supported_generation_methods
            .iter()
            .any(|m| m.eq_ignore_ascii_case(target))
    };
    let can_generate = supports_method("generateContent");
    let can_bidi = supports_method("bidiGenerateContent");
    let can_predict = supports_method("predict") || supports_method("predictLongRunning");
    let can_embed = supports_method("embedContent")
        || supports_method("batchEmbedContents")
        || supports_method("embedText")
        || supports_method("generateAnswer");

    let is_embedding = lower.contains("embedding")
        || lower == "aqa"
        || lower.contains("aqa-")
        || (has_methods && can_embed && !can_generate && !can_bidi && !can_predict);
    let is_tts = lower.contains("-tts");
    let is_transcribe = lower.contains("transcribe");
    let is_translate = lower.contains("live-translate");
    let is_image_gen =
        lower.contains("imagen") || lower.contains("-image") || lower.contains("nano-banana");
    let is_live = lower.contains("-live")
        || lower.contains("native-audio")
        || (has_methods && can_bidi && !can_generate);
    let is_media = is_image_gen
        || lower.contains("veo")
        || lower.contains("lyria")
        || is_tts
        || is_live
        || (has_methods && !can_generate && (can_bidi || can_predict));

    let is_nano_banana_levels =
        lower.contains("nano-banana-3") || lower.contains("nano-banana-2.1");
    let is_robotics_levels = lower.contains("robotics-er-2");
    let is_robotics_budget = lower.contains("robotics-er-1.");
    let is_legacy_image = is_image_gen && version.is_some_and(|v| v < (3, 0));

    let supports_thinking = match wire.thinking {
        Some(flag) => flag,
        None => {
            !is_embedding
                && !is_transcribe
                && !is_translate
                && !is_legacy_image
                && !lower.contains("imagen")
                && !lower.contains("veo")
                && !lower.contains("lyria")
                && !is_tts
                && !is_live
                && (lower.contains("thinking")
                    || version.is_some_and(|v| v >= (2, 5))
                    || is_nano_banana_levels)
        }
    };
    let supports_multimodal = !is_embedding
        && !is_transcribe
        && (lower.starts_with("gemini-")
            || lower.starts_with("learnlm")
            || lower.starts_with("veo")
            || lower.starts_with("lyria-3")
            || lower.starts_with("lyria-4")
            || lower.contains("nano-banana"));
    let is_fast = !is_embedding
        && (lower.contains("flash") || lower.contains("lite") || lower.contains("hydrogen"));

    // `GET /v1beta/models` only exposes `thinking`, `baseModelId`, and
    // `supportedGenerationMethods`; derive precision flags strictly for confirmed families.
    let is_gemini_family =
        lower.starts_with("gemini-") || base_ref.is_some_and(|b| b.starts_with("gemini-"));
    let is_38_live_no_levels = (lower.starts_with("gemini-3.8-live")
        || base_ref.is_some_and(|b| b.starts_with("gemini-3.8-live")))
        && !lower.contains("extended-thinking")
        && !base_ref.is_some_and(|b| b.contains("extended-thinking"));
    let matches_live_v1 = |s: &str| s == "gemini-live-1" || s.starts_with("gemini-live-1-");
    let is_gemini_live_v1 = matches_live_v1(&lower) || base_ref.is_some_and(matches_live_v1);
    let is_gemma_4 =
        lower.starts_with("gemma-4-") || base_ref.is_some_and(|b| b.starts_with("gemma-4-"));
    let supports_thinking_levels = supports_thinking
        && !is_38_live_no_levels
        && !is_transcribe
        && !is_translate
        && !is_tts
        && !is_embedding
        && (version.is_some_and(|v| v >= (3, 0))
            || is_gemini_live_v1
            || is_nano_banana_levels
            || is_robotics_levels
            || is_gemma_4);
    let supports_thinking_budget = supports_thinking
        && !supports_thinking_levels
        && !is_transcribe
        && !is_translate
        && !is_tts
        && !is_embedding
        && !is_image_gen
        && (version == Some((2, 5)) || is_robotics_budget);

    let is_known_alias = lower == "gemini-flash-latest"
        || lower == "gemini-pro-latest"
        || lower == "gemini-flash-lite-latest";
    let is_confirmed_version = version.is_some_and(|v| v >= (2, 0)) || is_known_alias;
    let is_gemini_generate = is_gemini_family
        && is_confirmed_version
        && !is_embedding
        && !is_media
        && !is_transcribe
        && !is_translate
        && (!has_methods || can_generate);
    let is_confirmed_gemini_chat = is_gemini_generate
        && !lower.contains("2.0-flash-lite")
        && !lower.contains("omni-")
        && !lower.contains("robotics-")
        && !lower.contains("computer-use");
    let is_standard_live_chat = is_live
        && is_gemini_family
        && (version.is_some_and(|v| v >= (2, 0)) || is_gemini_live_v1)
        && !is_transcribe
        && !is_translate
        && (!has_methods || can_bidi);

    let supports_tools = is_confirmed_gemini_chat || is_standard_live_chat;
    let supports_media_resolution =
        supports_multimodal && (is_confirmed_gemini_chat || is_standard_live_chat);
    let supports_safety_settings = is_gemini_generate;
    let is_live_duplex =
        lower.contains("live-duplex") || base_ref.is_some_and(|b| b.contains("live-duplex"));
    let supports_live = (is_live || can_bidi)
        && !is_transcribe
        && !is_translate
        && !is_embedding
        && !is_tts
        && !is_image_gen
        && !is_live_duplex
        && (!has_methods || can_bidi);

    let display_name = if wire.display_name.is_empty() {
        id.clone()
    } else {
        wire.display_name
    };
    FfiModelInfo {
        id,
        display_name,
        description: wire.description,
        input_token_limit: wire.input_token_limit.and_then(|n| i32::try_from(n).ok()),
        output_token_limit: wire.output_token_limit.and_then(|n| i32::try_from(n).ok()),
        supports_thinking,
        supports_multimodal,
        is_media,
        is_fast,
        supports_thinking_levels,
        supports_thinking_budget,
        supports_tools,
        supports_media_resolution,
        supports_safety_settings,
        supports_live,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::FfiThinkingLevel;

    #[test]
    fn never_emits_both_thinking_level_and_budget() {
        let both = FfiThinkingConfig {
            level: Some(FfiThinkingLevel::High),
            budget_tokens: Some(4096),
            include_thoughts: true,
        };
        let g4 = build_thinking_config("gemini-4-argon", &both);
        assert_eq!(g4.get("thinkingLevel"), Some(&json!("HIGH")));
        assert!(!g4.contains_key("thinkingBudget"));

        let g25 = build_thinking_config("models/gemini-2.5-pro", &both);
        assert_eq!(g25.get("thinkingBudget"), Some(&json!(4096)));
        assert!(!g25.contains_key("thinkingLevel"));
    }

    #[test]
    fn builds_all_tools_and_preserves_thought_signature() {
        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            system_instruction: Some("Sys".to_owned()),
            contents: vec![FfiContent {
                role: "model".to_owned(),
                parts: vec![FfiPart::Text {
                    text: "answer".to_owned(),
                    is_thought: false,
                    thought_signature: Some("sig-xyz".to_owned()),
                }],
            }],
            tools: FfiToolsConfig {
                google_search: true,
                google_maps: true,
                url_context: true,
                code_execution: true,
                function_declarations_json: Some(r#"[{"name":"ping"}]"#.to_owned()),
            },
            ..Default::default()
        };
        let body = build_generate_content_body(&req).unwrap();
        assert_eq!(
            body["contents"][0]["parts"][0]["thoughtSignature"],
            "sig-xyz"
        );
        assert_eq!(body["tools"].as_array().unwrap().len(), 5);
    }

    #[test]
    fn classifies_2026_models() {
        let flash = classify_model(ModelWire {
            name: "models/gemini-3.8-flash".to_owned(),
            display_name: "Gemini 3.8 Flash".to_owned(),
            input_token_limit: Some(1_048_576),
            output_token_limit: Some(65_536),
            supported_generation_methods: vec!["generateContent".to_owned()],
            ..Default::default()
        });
        assert_eq!(flash.id, "gemini-3.8-flash");
        assert!(
            flash.supports_thinking
                && flash.supports_multimodal
                && flash.is_fast
                && !flash.is_media
                && flash.supports_thinking_levels
                && !flash.supports_thinking_budget
                && flash.supports_tools
                && flash.supports_media_resolution
                && flash.supports_safety_settings
        );

        let veo = classify_model(ModelWire {
            name: "models/veo-3".to_owned(),
            supported_generation_methods: vec!["predictLongRunning".to_owned()],
            ..Default::default()
        });
        assert!(
            veo.is_media
                && !veo.supports_thinking
                && !veo.supports_thinking_levels
                && !veo.supports_thinking_budget
                && !veo.supports_tools
                && !veo.supports_media_resolution
                && !veo.supports_safety_settings
        );

        let emb = classify_model(ModelWire {
            name: "models/text-embedding-004".to_owned(),
            display_name: "Embed".to_owned(),
            supported_generation_methods: vec!["embedContent".to_owned()],
            ..Default::default()
        });
        assert!(
            !emb.supports_thinking
                && !emb.supports_multimodal
                && !emb.is_fast
                && !emb.supports_tools
                && !emb.supports_media_resolution
                && !emb.supports_safety_settings
        );

        let native_audio = classify_model(ModelWire {
            name: "models/gemini-2.5-flash-native-audio-preview".to_owned(),
            display_name: "Native Audio".to_owned(),
            supported_generation_methods: vec!["bidiGenerateContent".to_owned()],
            ..Default::default()
        });
        assert!(native_audio.is_media);
    }

    #[test]
    fn classifies_precision_model_capabilities() {
        let caps = |m: &FfiModelInfo| {
            (
                m.supports_thinking_levels,
                m.supports_thinking_budget,
                m.supports_tools,
                m.supports_media_resolution,
                m.supports_safety_settings,
            )
        };
        let gen_methods = vec!["generateContent".to_owned()];
        let bidi_methods = vec!["bidiGenerateContent".to_owned()];

        // Gemini 4 Hydrogen: fast + levels + full tools/media/safety.
        let hydrogen = classify_model(ModelWire {
            name: "models/gemini-4-hydrogen".to_owned(),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert!(hydrogen.is_fast);
        assert_eq!(caps(&hydrogen), (true, false, true, true, true));

        // Gemini 4 Carbon (deliberate), Argon (deprecated alias -> Carbon), and Neon (moderate)
        // are not classified as fast (aistudio.google.com/docs/latest-model, Dec 2026).
        for id in ["gemini-4-carbon", "gemini-4-argon", "gemini-4-neon"] {
            let m = classify_model(ModelWire {
                name: format!("models/{id}"),
                supported_generation_methods: gen_methods.clone(),
                ..Default::default()
            });
            assert!(!m.is_fast, "{id} must not be marked is_fast");
            assert_eq!(caps(&m), (true, false, true, true, true));
        }

        // Gemini 2.5 uses thinkingBudget (never thinkingLevel on generateContent).
        let g25_lite = classify_model(ModelWire {
            name: "models/gemini-2.5-flash-lite".to_owned(),
            thinking: Some(true),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&g25_lite), (false, true, true, true, true));

        // Explicit `thinking: false` overrides generation heuristic.
        let g25_no_think = classify_model(ModelWire {
            name: "models/gemini-2.5-flash".to_owned(),
            thinking: Some(false),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert!(!g25_no_think.supports_thinking);
        assert_eq!(caps(&g25_no_think), (false, false, true, true, true));

        // Unversioned alias uses baseModelId when present, stays conservative otherwise.
        let alias_resolved = classify_model(ModelWire {
            name: "models/gemini-flash-latest".to_owned(),
            base_model_id: Some("gemini-3.8-flash".to_owned()),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&alias_resolved), (true, false, true, true, true));

        let alias_unknown = classify_model(ModelWire {
            name: "models/gemini-flash-latest".to_owned(),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&alias_unknown), (false, false, true, true, true));

        // Live models: gemini-3.8-live forbids thinkingLevel; extended-thinking & 4-live allow it.
        let g4_live = classify_model(ModelWire {
            name: "models/gemini-4-live".to_owned(),
            thinking: Some(true),
            supported_generation_methods: bidi_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&g4_live), (true, false, true, true, false));

        let g38_live = classify_model(ModelWire {
            name: "models/gemini-3.8-live".to_owned(),
            thinking: Some(true),
            supported_generation_methods: bidi_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&g38_live), (false, false, true, true, false));

        let g38_live_et = classify_model(ModelWire {
            name: "models/gemini-3.8-live-extended-thinking".to_owned(),
            thinking: Some(true),
            supported_generation_methods: bidi_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&g38_live_et), (true, false, true, true, false));

        let g25_live = classify_model(ModelWire {
            name: "models/gemini-2.5-flash-native-audio-preview".to_owned(),
            thinking: Some(true),
            supported_generation_methods: bidi_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&g25_live), (false, true, true, true, false));

        // GA Gemini Live 1 supports thinking levels, tools, and media resolution on BidiGenerateContent.
        let live_v1 = classify_model(ModelWire {
            name: "models/gemini-live-1".to_owned(),
            thinking: Some(true),
            supported_generation_methods: bidi_methods.clone(),
            ..Default::default()
        });
        assert!(live_v1.is_media);
        assert_eq!(caps(&live_v1), (true, false, true, true, false));

        // Live Duplex 1 (Live Interactions API only) and Transcribe Live 1 stay conservative.
        let duplex_v1 = classify_model(ModelWire {
            name: "models/gemini-live-duplex-1".to_owned(),
            thinking: Some(true),
            supported_generation_methods: vec!["liveInteractions".to_owned()],
            ..Default::default()
        });
        assert_eq!(caps(&duplex_v1), (false, false, false, false, false));

        let transcribe_live = classify_model(ModelWire {
            name: "models/gemini-transcribe-live-1".to_owned(),
            supported_generation_methods: bidi_methods,
            ..Default::default()
        });
        assert_eq!(caps(&transcribe_live), (false, false, false, false, false));

        // Nano Banana & robotics thinking variants.
        let nb3 = classify_model(ModelWire {
            name: "models/gemini-nano-banana-3".to_owned(),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert!(nb3.is_media);
        assert_eq!(caps(&nb3), (true, false, false, false, false));

        let rob1 = classify_model(ModelWire {
            name: "models/gemini-robotics-er-1.6-preview".to_owned(),
            thinking: Some(true),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&rob1), (false, true, false, false, false));

        let rob2 = classify_model(ModelWire {
            name: "models/gemini-robotics-er-2-preview".to_owned(),
            thinking: Some(true),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&rob2), (true, false, false, false, false));

        let g20_flash = classify_model(ModelWire {
            name: "models/gemini-2.0-flash".to_owned(),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&g20_flash), (false, false, true, true, true));

        let embed_only = classify_model(ModelWire {
            name: "models/gemini-4-hydrogen".to_owned(),
            supported_generation_methods: vec!["embedContent".to_owned()],
            ..Default::default()
        });
        assert!(!embed_only.supports_thinking);
        assert_eq!(caps(&embed_only), (false, false, false, false, false));

        // Legacy 2.0, transcribe, live-translate, 2.5 image, gemma, unknown stay conservative.
        let g20_lite = classify_model(ModelWire {
            name: "models/gemini-2.0-flash-lite".to_owned(),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert_eq!(caps(&g20_lite), (false, false, false, false, true));

        let transcribe = classify_model(ModelWire {
            name: "models/gemini-3.5-transcribe".to_owned(),
            supported_generation_methods: gen_methods.clone(),
            ..Default::default()
        });
        assert!(!transcribe.supports_thinking && !transcribe.supports_multimodal);
        assert_eq!(caps(&transcribe), (false, false, false, false, false));

        for name in [
            "models/gemini-4-live-translate",
            "models/gemini-2.5-flash-image",
            "models/gemini-3.8-flash-tts",
            "models/gemini-1.5-pro-002",
            "models/gemma-3-27b-it",
            "models/deep-research-max-preview-04-2026",
            "models/gemini-future-unknown",
            "models/custom-model",
        ] {
            let m = classify_model(ModelWire {
                name: name.to_owned(),
                supported_generation_methods: gen_methods.clone(),
                ..Default::default()
            });
            assert_eq!(caps(&m), (false, false, false, false, false), "{name}");
        }
    }

    #[test]
    fn classifies_supports_live_flag() {
        let bidi = vec!["bidiGenerateContent".to_owned()];
        let gen = vec!["generateContent".to_owned()];
        let dual = vec![
            "generateContent".to_owned(),
            "bidiGenerateContent".to_owned(),
        ];

        for (name, methods, expected_live, expected_media) in [
            ("models/gemini-live-1", bidi.clone(), true, true),
            (
                "models/gemini-2.5-flash-live-preview",
                bidi.clone(),
                true,
                true,
            ),
            (
                "models/gemini-2.5-flash-native-audio-preview",
                bidi.clone(),
                true,
                true,
            ),
            ("models/gemini-3.8-live", bidi.clone(), true, true),
            ("models/gemini-4-live", vec![], true, true),
            ("models/gemini-2.0-flash-exp", dual, true, false),
            (
                "models/gemini-live-duplex-1",
                vec!["liveInteractions".to_owned()],
                false,
                true,
            ),
            ("models/gemini-live-duplex-1", vec![], false, true),
            ("models/gemini-transcribe-live-1", bidi.clone(), false, true),
            ("models/gemini-4-live-translate", bidi, false, true),
            ("models/gemini-3.8-flash", gen.clone(), false, false),
            ("models/gemini-nano-banana-3", gen.clone(), false, true),
            ("models/gemini-2.5-flash-preview-tts", gen, false, true),
            (
                "models/veo-3",
                vec!["predictLongRunning".to_owned()],
                false,
                true,
            ),
            (
                "models/gemini-embedding-001",
                vec!["embedContent".to_owned()],
                false,
                false,
            ),
        ] {
            let m = classify_model(ModelWire {
                name: name.to_owned(),
                supported_generation_methods: methods,
                ..Default::default()
            });
            assert_eq!(m.supports_live, expected_live, "supports_live for {name}");
            assert_eq!(m.is_media, expected_media, "is_media for {name}");
        }
    }

    #[test]
    fn parse_generate_response_ignores_response_id_for_interaction_id() {
        let with_response_id = json!({
            "responseId": "resp_abc123",
            "candidates": []
        });
        let parsed = parse_generate_response(&with_response_id).unwrap();
        assert_eq!(parsed.interaction_id, None);

        let with_interaction_id = json!({
            "interactionId": "int_xyz789",
            "candidates": []
        });
        let parsed2 = parse_generate_response(&with_interaction_id).unwrap();
        assert_eq!(parsed2.interaction_id.as_deref(), Some("int_xyz789"));
    }

    #[test]
    fn require_model_path_rejects_empty_and_traversal() {
        assert_eq!(
            require_model_path("gemini-3.8-flash").unwrap(),
            "models/gemini-3.8-flash"
        );
        assert_eq!(
            require_model_path("models/gemini-4-argon").unwrap(),
            "models/gemini-4-argon"
        );
        assert!(matches!(
            require_model_path(""),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            require_model_path("models/"),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            require_model_path("../secret?x=1"),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            require_model_path("."),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            require_model_path("gemini 3:foo"),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            require_model_path("..%2Fsecret"),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            require_model_path("gemini%3a1"),
            Err(CoreError::BadRequest { .. })
        ));
        assert_eq!(
            validate_resource_name("files/abc-123").unwrap(),
            "files/abc-123"
        );
        assert!(validate_resource_name("files/../secret").is_err());
        assert!(validate_resource_name("files/.").is_err());
        assert!(validate_resource_name(".").is_err());
        assert!(validate_resource_name("files/a?b=1").is_err());
        assert!(validate_resource_name("files/a%2Fb").is_err());
        assert!(validate_resource_name("files/%2e%2e/x").is_err());
        assert!(validate_resource_name("").is_err());
    }

    #[test]
    fn maps_ultra_high_media_resolution_and_budget_only_thinking() {
        let stale_level = FfiThinkingConfig {
            level: Some(FfiThinkingLevel::High),
            budget_tokens: None,
            include_thoughts: true,
        };
        let g25_stale = build_thinking_config("gemini-2.5-flash", &stale_level);
        assert!(!g25_stale.contains_key("thinkingLevel"));
        assert!(!g25_stale.contains_key("thinkingBudget"));
        assert_eq!(g25_stale.get("includeThoughts"), Some(&json!(true)));

        let rob_both = build_thinking_config(
            "gemini-robotics-er-1.6-preview",
            &FfiThinkingConfig {
                level: Some(FfiThinkingLevel::High),
                budget_tokens: Some(1024),
                include_thoughts: false,
            },
        );
        assert_eq!(rob_both.get("thinkingBudget"), Some(&json!(1024)));
        assert!(!rob_both.contains_key("thinkingLevel"));

        let mut req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            contents: vec![FfiContent {
                role: "user".to_owned(),
                parts: vec![
                    FfiPart::InlineData {
                        mime_type: "image/jpeg".to_owned(),
                        base64: "AA==".to_owned(),
                    },
                    FfiPart::FileData {
                        mime_type: "video/mp4".to_owned(),
                        file_uri: "https://example.com/v.mp4".to_owned(),
                    },
                ],
            }],
            ..Default::default()
        };
        req.settings.media_resolution = FfiMediaResolution::UltraHigh;
        let body = build_generate_content_body(&req).unwrap();
        assert_eq!(
            body["generationConfig"]["mediaResolution"],
            "MEDIA_RESOLUTION_HIGH"
        );
        let parts = &body["contents"][0]["parts"];
        assert_eq!(
            parts[0]["mediaResolution"]["level"],
            "MEDIA_RESOLUTION_ULTRA_HIGH"
        );
        assert!(parts[1].get("mediaResolution").is_none());

        // countTokens wraps in generateContentRequest when media_resolution is specified.
        let ct = build_count_tokens_body(&req).unwrap();
        assert!(ct.get("generateContentRequest").is_some());

        // Gemini 2.5 clamps global ULTRA_HIGH to HIGH without per-part mediaResolution.
        req.model = "gemini-2.5-pro".to_owned();
        let body25 = build_generate_content_body(&req).unwrap();
        assert_eq!(
            body25["generationConfig"]["mediaResolution"],
            "MEDIA_RESOLUTION_HIGH"
        );
        let p0 = &body25["contents"][0]["parts"][0];
        assert!(p0.get("mediaResolution").is_none());

        // Minimal thinkingLevel clamps to LOW on Gemini 4 non-Live and 3.8, kept on 3.6 Flash.
        let min_cfg = FfiThinkingConfig {
            level: Some(FfiThinkingLevel::Minimal),
            budget_tokens: None,
            include_thoughts: false,
        };
        let tc4 = build_thinking_config("gemini-4-hydrogen", &min_cfg);
        assert_eq!(tc4["thinkingLevel"], "LOW");
        let tc38 = build_thinking_config("gemini-3.8-flash", &min_cfg);
        assert_eq!(tc38["thinkingLevel"], "LOW");
        let tc36 = build_thinking_config("gemini-3.6-flash", &min_cfg);
        assert_eq!(tc36["thinkingLevel"], "MINIMAL");
        let tc4l = build_thinking_config("gemini-4-live", &min_cfg);
        assert_eq!(tc4l["thinkingLevel"], "MINIMAL");

        // `gemini-live-10` must not falsely match `gemini-live-1`; `lyria-4` is multimodal.
        let live10_json = json!({
            "name": "models/gemini-live-10",
            "thinking": true,
            "supportedGenerationMethods": ["bidiGenerateContent"]
        });
        let live10: ModelWire = serde_json::from_value(live10_json).unwrap();
        let m_live10 = classify_model(live10);
        assert!(!m_live10.supports_thinking_levels);
        let lyria4_json = json!({
            "name": "models/lyria-4",
            "supportedGenerationMethods": ["generateContent"]
        });
        let lyria4: ModelWire = serde_json::from_value(lyria4_json).unwrap();
        let m_lyria4 = classify_model(lyria4);
        assert!(m_lyria4.supports_multimodal);
    }

    #[test]
    fn formats_code_execution_parts_with_safe_fence() {
        let mut seen = HashSet::new();
        let chunk = json!({
            "candidates": [{
                "content": {
                    "parts": [
                        {"executableCode": {"language": "PYTHON", "code": "print('```hi```')"}},
                        {"codeExecutionResult": {"outcome": "OUTCOME_OK", "output": "```hi```\n"}}
                    ]
                }
            }]
        });
        let evs = parse_stream_chunk(&chunk, &mut seen);
        assert_eq!(evs.len(), 2);
        let is_py_fence = match &evs[0] {
            FfiStreamEvent::TextDelta { text } => {
                text.contains("```python") && text.contains("print")
            }
            _ => false,
        };
        assert!(is_py_fence);
        // Inner line starting with ``` forces a 4-backtick outer fence.
        assert!(matches!(
            &evs[1],
            FfiStreamEvent::TextDelta { text } if text.contains("````output")
        ));
        let sanitized = format_fenced_code("py`th\non", "x = 1");
        assert!(sanitized.starts_with("\n```python\n"));
    }

    #[test]
    fn normalizes_restricted_thinking_levels_and_schema_mime() {
        assert_eq!(
            normalize_thinking_level("gemini-3-pro-preview", FfiThinkingLevel::Medium),
            FfiThinkingLevel::High
        );
        assert_eq!(
            normalize_thinking_level("gemini-3-pro-preview", FfiThinkingLevel::Minimal),
            FfiThinkingLevel::Low
        );
        assert_eq!(
            normalize_thinking_level("gemini-3.1-flash-lite-image", FfiThinkingLevel::Low),
            FfiThinkingLevel::High
        );
        assert_eq!(
            normalize_thinking_level("gemini-nano-banana-3", FfiThinkingLevel::Low),
            FfiThinkingLevel::Medium
        );
        assert_eq!(
            normalize_thinking_level("gemini-4-carbon", FfiThinkingLevel::Minimal),
            FfiThinkingLevel::Low
        );

        let mut req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            system_instruction: Some("   \n\t ".to_owned()),
            contents: vec![],
            settings: FfiRunSettings {
                response_schema_json: Some(r#"{"type":"object"}"#.to_owned()),
                ..FfiRunSettings::default()
            },
            tools: FfiToolsConfig::default(),
            use_interactions_api: false,
            previous_interaction_id: None,
        };
        let body = build_generate_content_body(&req).unwrap();
        assert!(body.get("systemInstruction").is_none());
        let mime = &body["generationConfig"]["responseMimeType"];
        assert_eq!(mime, "application/json");
        req.settings.response_schema_json = None;
        let cnt = build_count_tokens_body(&req).unwrap();
        assert!(cnt.get("generateContentRequest").is_none());

        req.model = "gemini-nano-banana-3".to_owned();
        req.settings.max_output_tokens = Some(8192);
        let nb = build_generate_content_body(&req).unwrap();
        assert!(nb.get("generationConfig").is_none());
        req.model = "gemini-3.1-flash-image-preview".to_owned();
        let fi = build_generate_content_body(&req).unwrap();
        assert!(fi.get("generationConfig").is_none());
        req.model = "gemini-3.1-flash-lite-image".to_owned();
        let fli = build_generate_content_body(&req).unwrap();
        assert!(fli.get("generationConfig").is_none());
        req.model = "gemini-3-pro-image".to_owned();
        let pi = build_generate_content_body(&req).unwrap();
        assert!(pi.get("generationConfig").is_none());
        assert_eq!(
            normalize_thinking_level("gemini-3.1-flash-image", FfiThinkingLevel::Low),
            FfiThinkingLevel::High
        );
        assert_eq!(
            normalize_thinking_level("gemini-3.1-flash-image", FfiThinkingLevel::Medium),
            FfiThinkingLevel::High
        );
        assert_eq!(
            normalize_thinking_level("gemini-3.1-flash-image", FfiThinkingLevel::Minimal),
            FfiThinkingLevel::Minimal
        );
    }

    #[test]
    fn gemini_37_flash_and_gemma_4_thinking_levels() {
        assert_eq!(
            normalize_thinking_level("gemini-3.7-flash", FfiThinkingLevel::Minimal),
            FfiThinkingLevel::Low
        );
        assert_eq!(
            normalize_thinking_level("gemini-3.7-flash", FfiThinkingLevel::Medium),
            FfiThinkingLevel::Medium
        );
        assert_eq!(
            normalize_thinking_level("gemma-4-31b-it", FfiThinkingLevel::Minimal),
            FfiThinkingLevel::Minimal
        );
        assert_eq!(
            normalize_thinking_level("gemma-4-31b-it", FfiThinkingLevel::Low),
            FfiThinkingLevel::High
        );
        assert_eq!(
            normalize_thinking_level("gemma-4-26b-a4b-it", FfiThinkingLevel::Medium),
            FfiThinkingLevel::High
        );
        let g4_on = classify_model(ModelWire {
            name: "models/gemma-4-31b-it".to_owned(),
            thinking: Some(true),
            ..ModelWire::default()
        });
        assert!(g4_on.supports_thinking);
        assert!(g4_on.supports_thinking_levels);
        assert!(!g4_on.supports_thinking_budget);

        let g4_unknown = classify_model(ModelWire {
            name: "models/gemma-4-31b-it".to_owned(),
            ..ModelWire::default()
        });
        assert!(!g4_unknown.supports_thinking);
        assert!(!g4_unknown.supports_thinking_levels);
        assert!(require_model_id("gemini-3.8\\flash").is_err());
        assert!(validate_resource_name("files\\abc").is_err());
        assert!(require_model_id("gemini-3.8\0flash").is_err());
        assert!(require_model_id("gemini-3.8\x7f").is_err());
        assert!(validate_resource_name("files/abc\0").is_err());

        let signed_exec = json!({
            "candidates": [{
                "content": {
                    "role": "model",
                    "parts": [
                        {
                            "executableCode": {"language": "PYTHON", "code": "print(7)"},
                            "thoughtSignature": "sig-1"
                        },
                        {
                            "codeExecutionResult": {"outcome": "OUTCOME_OK", "output": "7\n"},
                            "thoughtSignature": "sig-2"
                        }
                    ]
                }
            }]
        });
        let res = parse_generate_response(&signed_exec).unwrap();
        assert_eq!(res.contents[0].parts.len(), 2);
        assert!(matches!(
            &res.contents[0].parts[0],
            FfiPart::Text { text, thought_signature, .. }
                if text.contains("print(7)") && thought_signature.as_deref() == Some("sig-1")
        ));
        assert!(matches!(
            &res.contents[0].parts[1],
            FfiPart::Text { text, thought_signature, .. }
                if text.contains("7\n") && thought_signature.as_deref() == Some("sig-2")
        ));
        let mut seen = HashSet::new();
        let evs = parse_stream_chunk(&signed_exec, &mut seen);
        assert_eq!(evs.len(), 2);

        let mut req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            ..FfiGenerateRequest::default()
        };
        req.tools.function_declarations_json = Some(r#"{"functionDeclarations":[]}"#.to_owned());
        let body = build_generate_content_body(&req).unwrap();
        assert!(body.get("tools").is_none());
    }
}
