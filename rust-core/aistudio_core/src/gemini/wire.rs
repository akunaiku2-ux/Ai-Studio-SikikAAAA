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
    FfiCitation, FfiContent, FfiGenerateRequest, FfiGenerateResult, FfiModelInfo, FfiPart,
    FfiRunSettings, FfiStreamEvent, FfiThinkingConfig, FfiToolsConfig, FfiUsageInfo,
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
        || id.contains('?')
        || id.contains('#')
        || id.contains(':')
        || id.contains("..")
        || id.chars().any(char::is_whitespace)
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
        || trimmed.contains('?')
        || trimmed.contains('#')
        || trimmed.chars().any(char::is_whitespace)
        || trimmed.split('/').any(str::is_empty)
    {
        return Err(CoreError::Parse {
            detail: "invalid resource name returned by server".to_owned(),
        });
    }
    Ok(trimmed)
}

pub fn is_budget_generation_model(model: &str) -> bool {
    let id = strip_model_prefix(model).to_ascii_lowercase();
    id.starts_with("gemini-2.5") || id.starts_with("gemini-2.0")
}

pub fn build_generate_content_body(req: &FfiGenerateRequest) -> CoreResult<Value> {
    let mut root = Map::new();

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
    root.insert("contents".to_owned(), Value::Array(contents));

    if let Some(sys) = req.system_instruction.as_deref().filter(|s| !s.is_empty()) {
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
        .is_some_and(|s| !s.is_empty())
        || has_any_tool(&req.tools)
        || req
            .settings
            .response_mime_type
            .as_deref()
            .is_some_and(|s| !s.is_empty())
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
        cfg.insert("maxOutputTokens".to_owned(), Value::from(max));
    }
    if !s.stop_sequences.is_empty() {
        cfg.insert("stopSequences".to_owned(), json!(s.stop_sequences));
    }
    if let Some(mr) = media_resolution_to_wire(s.media_resolution) {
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

/// Never emits `thinkingLevel` and `thinkingBudget` simultaneously (Gemini returns HTTP 400).
pub fn build_thinking_config(model: &str, tc: &FfiThinkingConfig) -> Map<String, Value> {
    let mut obj = Map::new();
    match (tc.level, tc.budget_tokens) {
        (Some(lvl), Some(budget)) => {
            if is_budget_generation_model(model) {
                obj.insert("thinkingBudget".to_owned(), Value::from(budget));
            } else {
                obj.insert(
                    "thinkingLevel".to_owned(),
                    Value::String(thinking_level_to_upper(lvl).to_owned()),
                );
            }
        }
        (Some(lvl), None) => {
            obj.insert(
                "thinkingLevel".to_owned(),
                Value::String(thinking_level_to_upper(lvl).to_owned()),
            );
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
                if obj.contains_key("functionDeclarations") {
                    out.push(Value::Object(obj));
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
                                        thought_signature: None,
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
    let lang = language.trim().to_ascii_lowercase();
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

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ModelWire {
    #[serde(default)]
    pub name: String,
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

/// Classifies Gemini `models.list` entries using API metadata (`thinking`,
/// `supportedGenerationMethods`) with defensive name heuristics as fallback (ADR-007).
pub fn classify_model(wire: ModelWire) -> FfiModelInfo {
    let id = strip_model_prefix(&wire.name).to_owned();
    let lower = id.to_ascii_lowercase();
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
    let is_media = lower.contains("imagen")
        || lower.contains("veo")
        || lower.contains("lyria")
        || lower.contains("-image")
        || lower.contains("nano-banana")
        || lower.contains("-tts")
        || lower.contains("-live")
        || lower.contains("native-audio")
        || (has_methods && !can_generate && (can_bidi || can_predict));
    let supports_thinking = match wire.thinking {
        Some(flag) => flag,
        None => {
            !is_embedding
                && !lower.contains("imagen")
                && !lower.contains("veo")
                && !lower.contains("lyria")
                && !lower.contains("-tts")
                && !lower.contains("-live")
                && (lower.contains("thinking")
                    || lower.contains("gemini-2.5")
                    || lower.contains("gemini-3")
                    || lower.contains("gemini-4")
                    || lower.contains("nano-banana-3"))
        }
    };
    let supports_multimodal = !is_embedding
        && (lower.starts_with("gemini-")
            || lower.starts_with("learnlm")
            || lower.starts_with("veo")
            || lower.starts_with("lyria-3")
            || lower.contains("nano-banana"));
    let is_fast = !is_embedding
        && (lower.contains("flash")
            || lower.contains("lite")
            || lower.contains("carbon")
            || lower.contains("argon"));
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
            description: None,
            input_token_limit: Some(1_048_576),
            output_token_limit: Some(65_536),
            thinking: None,
            supported_generation_methods: vec!["generateContent".to_owned()],
        });
        assert_eq!(flash.id, "gemini-3.8-flash");
        assert!(
            flash.supports_thinking
                && flash.supports_multimodal
                && flash.is_fast
                && !flash.is_media
        );

        let veo = classify_model(ModelWire {
            name: "models/veo-3".to_owned(),
            display_name: String::new(),
            description: None,
            input_token_limit: None,
            output_token_limit: None,
            thinking: None,
            supported_generation_methods: vec!["predictLongRunning".to_owned()],
        });
        assert!(veo.is_media && !veo.supports_thinking);

        let emb = classify_model(ModelWire {
            name: "models/text-embedding-004".to_owned(),
            display_name: "Embed".to_owned(),
            description: None,
            input_token_limit: None,
            output_token_limit: None,
            thinking: None,
            supported_generation_methods: vec!["embedContent".to_owned()],
        });
        assert!(!emb.supports_thinking && !emb.supports_multimodal && !emb.is_fast);

        let native_audio = classify_model(ModelWire {
            name: "models/gemini-2.5-flash-native-audio-preview".to_owned(),
            display_name: "Native Audio".to_owned(),
            description: None,
            input_token_limit: None,
            output_token_limit: None,
            thinking: None,
            supported_generation_methods: vec!["bidiGenerateContent".to_owned()],
        });
        assert!(native_audio.is_media);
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
        assert_eq!(
            validate_resource_name("files/abc-123").unwrap(),
            "files/abc-123"
        );
        assert!(validate_resource_name("files/../secret").is_err());
        assert!(validate_resource_name("files/a?b=1").is_err());
        assert!(validate_resource_name("").is_err());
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
    }
}
