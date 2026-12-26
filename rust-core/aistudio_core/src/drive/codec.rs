#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::collections::HashSet;

use serde_json::{Map, Value};
use sha2::{Digest, Sha256};

use crate::error::{CoreError, CoreResult};
use crate::types::{
    FfiMediaResolution, FfiPart, FfiRunSettings, FfiSafetySetting, FfiStudioChunk, FfiStudioPrompt,
    FfiThinkingConfig, FfiThinkingLevel,
};

const ENV_TOP: &str = "_top";
const ENV_RUN_SETTINGS: &str = "_runSettings";
const ENV_RAW_RUN_SETTINGS: &str = "_rawRunSettings";
const ENV_THINKING_SHADOW: &str = "_thinkingShadow";
const ENV_SYSTEM_INSTRUCTION: &str = "_systemInstruction";
const ENV_RAW_SYSTEM_INSTRUCTION: &str = "_rawSystemInstruction";
const ENV_SYSTEM_PARTS: &str = "_systemParts";
const ENV_CHUNKED_PROMPT: &str = "_chunkedPrompt";
const ENV_RAW_CHUNKED_PROMPT: &str = "_rawChunkedPrompt";
const ENV_CHUNKS: &str = "_chunks";
const ENV_RAW_CHUNKS: &str = "_rawChunks";
const ENV_CHUNK_BASELINES: &str = "_chunkBaselines";

/// Defensively parses a Google AI Studio prompt JSON export (current `chunkedPrompt.chunks`
/// or legacy `contents`/`prompts`/`messages`/bare-array variants) while capturing all unknown
/// fields across every nesting level inside `StudioPrompt.extra_json`.
pub fn parse_prompt_json(json: &str) -> CoreResult<FfiStudioPrompt> {
    let value: Value = serde_json::from_str(json).map_err(|e| CoreError::Parse {
        detail: format!("invalid AI Studio prompt JSON: {e}"),
    })?;

    match value {
        Value::Array(arr) => {
            let (chunks, chunk_extras, raw_chunks) = parse_chunks_array(arr);
            let mut env = Map::new();
            insert_chunk_extras(&mut env, chunk_extras);
            insert_raw_chunks(&mut env, raw_chunks);
            insert_chunk_baselines(&mut env, &chunks);
            Ok(FfiStudioPrompt {
                title: String::new(),
                system_instruction: None,
                settings: FfiRunSettings::default(),
                model: None,
                chunks,
                extra_json: encode_envelope(env),
            })
        }
        Value::Object(mut obj) => {
            let mut env = Map::new();

            let title = match obj.remove("title") {
                Some(Value::String(s)) => s,
                Some(Value::Null) | None => String::new(),
                Some(other) => {
                    obj.insert("title".to_owned(), other);
                    String::new()
                }
            };
            let top_model = match obj.remove("model") {
                Some(Value::String(s)) => Some(s),
                Some(Value::Null) | None => None,
                Some(other) => {
                    obj.insert("model".to_owned(), other);
                    None
                }
            };

            let (settings, rs_model, rs_extra) = match obj.remove("runSettings") {
                Some(Value::Object(rs)) => {
                    let shadow = collect_thinking_shadow(&rs);
                    if !shadow.is_empty() {
                        env.insert(ENV_THINKING_SHADOW.to_owned(), Value::Object(shadow));
                    }
                    parse_run_settings(rs)
                }
                Some(other) => {
                    env.insert(ENV_RAW_RUN_SETTINGS.to_owned(), other);
                    (FfiRunSettings::default(), None, Map::new())
                }
                None => (FfiRunSettings::default(), None, Map::new()),
            };
            if !rs_extra.is_empty() {
                env.insert(ENV_RUN_SETTINGS.to_owned(), Value::Object(rs_extra));
            }
            let model = match (rs_model, top_model) {
                (Some(rm), Some(tm)) => {
                    obj.insert("model".to_owned(), Value::String(tm));
                    Some(rm)
                }
                (Some(rm), None) => Some(rm),
                (None, Some(tm)) => Some(tm),
                (None, None) => None,
            };

            let (system_instruction, sys_extra) = match obj.remove("systemInstruction") {
                Some(v) => {
                    if !v.is_object() {
                        env.insert(ENV_RAW_SYSTEM_INSTRUCTION.to_owned(), v.clone());
                    }
                    if let Some(parts) = noncanonical_system_parts(&v) {
                        env.insert(ENV_SYSTEM_PARTS.to_owned(), Value::Array(parts));
                    }
                    parse_system_instruction(v)
                }
                None => (None, Map::new()),
            };
            if !sys_extra.is_empty() {
                env.insert(ENV_SYSTEM_INSTRUCTION.to_owned(), Value::Object(sys_extra));
            }

            let (chunks, cp_extra, chunk_extras, raw_chunks) = if let Some(cp_val) =
                obj.remove("chunkedPrompt")
            {
                match cp_val {
                    Value::Object(mut cp) => {
                        let raw_chunks = take_array_field(&mut cp, "chunks").unwrap_or_default();
                        let (chunks, ce, rc) = parse_chunks_array(raw_chunks);
                        (chunks, cp, ce, rc)
                    }
                    other => {
                        env.insert(ENV_RAW_CHUNKED_PROMPT.to_owned(), other);
                        (Vec::new(), Map::new(), Vec::new(), Vec::new())
                    }
                }
            } else if let Some(arr) = take_array_field(&mut obj, "contents")
                .or_else(|| take_array_field(&mut obj, "prompts"))
                .or_else(|| take_array_field(&mut obj, "messages"))
                .or_else(|| take_array_field(&mut obj, "chunks"))
            {
                let (chunks, ce, rc) = parse_chunks_array(arr);
                (chunks, Map::new(), ce, rc)
            } else {
                (Vec::new(), Map::new(), Vec::new(), Vec::new())
            };

            if !cp_extra.is_empty() {
                env.insert(ENV_CHUNKED_PROMPT.to_owned(), Value::Object(cp_extra));
            }
            insert_chunk_extras(&mut env, chunk_extras);
            insert_raw_chunks(&mut env, raw_chunks);
            insert_chunk_baselines(&mut env, &chunks);

            if !obj.is_empty() {
                env.insert(ENV_TOP.to_owned(), Value::Object(obj));
            }

            Ok(FfiStudioPrompt {
                title,
                system_instruction,
                settings,
                model,
                chunks,
                extra_json: encode_envelope(env),
            })
        }
        _ => Err(CoreError::Parse {
            detail: "expected JSON object or array for AI Studio prompt".to_owned(),
        }),
    }
}

/// Serializes a [`FfiStudioPrompt`] back into Google AI Studio JSON format while restoring
/// all unknown fields captured in `extra_json`.
pub fn serialize_prompt_json(prompt: &FfiStudioPrompt) -> CoreResult<String> {
    let mut env = decode_envelope(&prompt.extra_json)?;

    let mut root = match env.remove(ENV_TOP) {
        Some(Value::Object(m)) => m,
        _ => Map::new(),
    };

    if !prompt.title.is_empty() {
        root.insert("title".to_owned(), Value::String(prompt.title.clone()));
    }

    let rs_extra = match env.remove(ENV_RUN_SETTINGS) {
        Some(Value::Object(m)) => m,
        _ => Map::new(),
    };
    let mut rs_obj = serialize_run_settings(&prompt.settings, prompt.model.as_deref(), rs_extra);
    if let Some(Value::Object(shadow)) = env.remove(ENV_THINKING_SHADOW) {
        restore_thinking_shadow(&mut rs_obj, &prompt.settings, shadow);
    }
    if let Some(raw) = env.remove(ENV_RAW_RUN_SETTINGS) {
        if prompt.settings != FfiRunSettings::default() {
            return Err(CoreError::BadRequest {
                detail: "cannot edit settings while preserving a non-object runSettings".to_owned(),
            });
        }
        if let Some(model) = &prompt.model {
            root.insert("model".to_owned(), Value::String(model.clone()));
        }
        root.insert("runSettings".to_owned(), raw);
    } else {
        root.insert("runSettings".to_owned(), Value::Object(rs_obj));
    }

    let sys_extra = match env.remove(ENV_SYSTEM_INSTRUCTION) {
        Some(Value::Object(m)) => m,
        _ => Map::new(),
    };
    let original_parts = match env.remove(ENV_SYSTEM_PARTS) {
        Some(Value::Array(parts)) => Some(parts),
        _ => None,
    };
    let sys_obj = serialize_system_instruction(
        prompt.system_instruction.as_deref(),
        sys_extra,
        original_parts,
    );
    if let Some(raw) = env.remove(ENV_RAW_SYSTEM_INSTRUCTION) {
        let value = match raw {
            Value::String(_) => {
                Value::String(prompt.system_instruction.clone().unwrap_or_default())
            }
            other if prompt.system_instruction.is_none() => other,
            _ => {
                return Err(CoreError::BadRequest {
                    detail: "cannot edit a non-text systemInstruction while preserving its original value"
                        .to_owned(),
                });
            }
        };
        root.insert("systemInstruction".to_owned(), value);
    } else {
        root.insert("systemInstruction".to_owned(), Value::Object(sys_obj));
    }

    let mut cp_obj = match env.remove(ENV_CHUNKED_PROMPT) {
        Some(Value::Object(m)) => m,
        _ => Map::new(),
    };
    let saved_chunk_extras = match env.remove(ENV_CHUNKS) {
        Some(Value::Array(arr)) => arr,
        _ => Vec::new(),
    };

    let raw_chunks = match env.remove(ENV_RAW_CHUNKS) {
        Some(Value::Array(arr)) => arr,
        _ => Vec::new(),
    };
    if let Some(Value::Array(baselines)) = env.remove(ENV_CHUNK_BASELINES) {
        validate_chunk_alignment(&prompt.chunks, &baselines)?;
    }
    let mut out_chunks = Vec::with_capacity(prompt.chunks.len());
    for (idx, chunk) in prompt.chunks.iter().enumerate() {
        let raw = raw_chunks
            .get(idx)
            .and_then(Value::as_object)
            .and_then(|m| m.get("raw"));
        if let Some(raw) = raw {
            let original_text = raw.as_str();
            if chunk.role == "user"
                && chunk.text.as_deref() == original_text
                && !chunk.is_thought
                && chunk.parts.is_empty()
            {
                out_chunks.push(raw.clone());
                continue;
            }
        }
        let extra = saved_chunk_extras
            .get(idx)
            .and_then(|v| v.as_object().cloned())
            .unwrap_or_default();
        let mut serialized = serialize_chunk(chunk, extra);
        if let Some(meta) = raw_chunks.get(idx).and_then(Value::as_object) {
            if let Some(Value::Array(parts)) = meta.get("parts") {
                let mut baseline = Map::new();
                for key in ["role", "text", "isThought", "thoughtSignature"] {
                    if let Some(value) = meta.get(key) {
                        baseline.insert(key.to_owned(), value.clone());
                    }
                }
                baseline.insert("parts".to_owned(), Value::Array(parts.clone()));
                let (baseline_chunk, _) = parse_chunk(baseline);
                if *chunk != baseline_chunk {
                    return Err(CoreError::BadRequest {
                        detail: format!(
                            "chunk {idx} contains preserved part data that cannot be reconciled after editing"
                        ),
                    });
                }
                serialized.insert("parts".to_owned(), Value::Array(parts.clone()));
                if let Some(signature) = meta.get("thoughtSignature") {
                    serialized.insert("thoughtSignature".to_owned(), signature.clone());
                } else {
                    serialized.remove("thoughtSignature");
                }
            }
        }
        out_chunks.push(Value::Object(serialized));
    }
    if !out_chunks.is_empty() && cp_obj.get("chunks").is_some_and(|value| !value.is_array()) {
        return Err(CoreError::BadRequest {
            detail: "cannot add chunks while preserving non-array chunkedPrompt.chunks".to_owned(),
        });
    }
    if !out_chunks.is_empty() || !cp_obj.contains_key("chunks") {
        cp_obj.insert("chunks".to_owned(), Value::Array(out_chunks));
    }
    if let Some(raw) = env.remove(ENV_RAW_CHUNKED_PROMPT) {
        if !prompt.chunks.is_empty() {
            return Err(CoreError::BadRequest {
                detail: "cannot add chunks while preserving a non-object chunkedPrompt".to_owned(),
            });
        }
        root.insert("chunkedPrompt".to_owned(), raw);
    } else {
        root.insert("chunkedPrompt".to_owned(), Value::Object(cp_obj));
    }

    // Merge any leftover keys if caller supplied non-envelope JSON directly.
    for (k, v) in env {
        root.entry(k).or_insert(v);
    }

    serde_json::to_string_pretty(&Value::Object(root)).map_err(|e| CoreError::Parse {
        detail: format!("failed to serialize AI Studio prompt JSON: {e}"),
    })
}

// Nested thinking values win during parsing. Retain a conflicting flat value
// separately so an unedited prompt can be exported without losing either one.
fn collect_thinking_shadow(rs: &Map<String, Value>) -> Map<String, Value> {
    let mut shadow = Map::new();
    let Some(nested) = rs.get("thinkingConfig").and_then(Value::as_object) else {
        return shadow;
    };
    for key in ["thinkingLevel", "thinkingBudget", "includeThoughts"] {
        if let (Some(flat), Some(inner)) = (rs.get(key), nested.get(key)) {
            let mut pair = Map::new();
            pair.insert("flat".to_owned(), flat.clone());
            pair.insert("nested".to_owned(), inner.clone());
            shadow.insert(key.to_owned(), Value::Object(pair));
        }
    }
    shadow
}

fn restore_thinking_shadow(
    rs: &mut Map<String, Value>,
    settings: &FfiRunSettings,
    shadow: Map<String, Value>,
) {
    for key in ["thinkingLevel", "thinkingBudget", "includeThoughts"] {
        let Some(pair) = shadow.get(key).and_then(Value::as_object) else {
            continue;
        };
        let (Some(flat), Some(original)) = (pair.get("flat"), pair.get("nested")) else {
            continue;
        };
        let Some(tc) = settings.thinking.as_ref() else {
            // The caller explicitly removed the typed thinking config. Avoid
            // resurrecting shadowed values while keeping unrelated extras.
            rs.remove(key);
            if let Some(Value::Object(nested)) = rs.get_mut("thinkingConfig") {
                nested.remove(key);
            }
            continue;
        };
        let inner = match key {
            "thinkingLevel" => {
                let previous = original.as_str().and_then(parse_thinking_level);
                if previous == tc.level {
                    original.clone()
                } else {
                    tc.level.map_or(Value::Null, |level| {
                        Value::String(thinking_level_to_upper(level).to_owned())
                    })
                }
            }
            "thinkingBudget" => {
                let previous = original.as_i64().and_then(|n| i32::try_from(n).ok());
                if previous == tc.budget_tokens {
                    original.clone()
                } else {
                    tc.budget_tokens.map_or(Value::Null, Value::from)
                }
            }
            _ => {
                let previous = original.as_bool().unwrap_or(true);
                if previous == tc.include_thoughts {
                    original.clone()
                } else {
                    Value::Bool(tc.include_thoughts)
                }
            }
        };
        rs.insert(key.to_owned(), flat.clone());
        if let Value::Object(nested) = rs
            .entry("thinkingConfig".to_owned())
            .or_insert_with(|| Value::Object(Map::new()))
        {
            nested.insert(key.to_owned(), inner);
        }
    }
}

fn parse_run_settings(
    mut rs: Map<String, Value>,
) -> (FfiRunSettings, Option<String>, Map<String, Value>) {
    let model = match rs.remove("model") {
        Some(Value::String(s)) => Some(s),
        Some(Value::Null) | None => None,
        Some(other) => {
            rs.insert("model".to_owned(), other);
            None
        }
    };
    let temperature = take_parsed_field(&mut rs, "temperature", Value::as_f64);
    let top_p = take_parsed_field(&mut rs, "topP", Value::as_f64);
    let top_k = take_parsed_field(&mut rs, "topK", |v| {
        v.as_i64().and_then(|n| i32::try_from(n).ok())
    });
    let max_output_tokens = take_parsed_field(&mut rs, "maxOutputTokens", |v| {
        v.as_i64().and_then(|n| i32::try_from(n).ok())
    });
    // Keep the original representation so unknown entries survive round trips.
    let stop_sequences = rs
        .get("stopSequences")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|v| v.as_str().map(ToOwned::to_owned))
                .collect()
        })
        .unwrap_or_default();
    let media_resolution = match rs.remove("mediaResolution") {
        Some(Value::String(raw)) => {
            let parsed = parse_media_resolution(&raw);
            if parsed == FfiMediaResolution::Unspecified
                && !raw
                    .trim()
                    .eq_ignore_ascii_case("MEDIA_RESOLUTION_UNSPECIFIED")
                && !raw.trim().eq_ignore_ascii_case("UNSPECIFIED")
            {
                rs.insert("mediaResolution".to_owned(), Value::String(raw));
            }
            parsed
        }
        Some(Value::Null) | None => FfiMediaResolution::Unspecified,
        Some(other) => {
            rs.insert("mediaResolution".to_owned(), other);
            FfiMediaResolution::Unspecified
        }
    };
    let response_mime_type = take_parsed_field(&mut rs, "responseMimeType", |v| {
        v.as_str().map(ToOwned::to_owned)
    });
    let response_schema_json = rs.remove("responseSchema").and_then(|v| match v {
        Value::Null => None,
        Value::String(s) => Some(s),
        other => serde_json::to_string(&other).ok(),
    });
    // Retain the original array in extras so fields and entries not represented by
    // FfiSafetySetting survive a parse/serialize round trip.
    let safety = rs
        .get("safetySettings")
        .and_then(Value::as_array)
        .map(|arr| arr.iter().filter_map(parse_safety_setting).collect())
        .unwrap_or_default();

    let thinking = parse_thinking_from_run_settings(&mut rs);

    (
        FfiRunSettings {
            temperature,
            top_p,
            top_k,
            max_output_tokens,
            stop_sequences,
            thinking,
            media_resolution,
            response_mime_type,
            response_schema_json,
            safety,
        },
        model,
        rs,
    )
}

// Preserve unrecognized values of known fields just like unknown fields. A later
// explicitly supplied typed value still wins when serializing the prompt.
fn take_parsed_field<T>(
    obj: &mut Map<String, Value>,
    key: &str,
    parse: impl FnOnce(&Value) -> Option<T>,
) -> Option<T> {
    let value = obj.remove(key)?;
    if let Some(parsed) = parse(&value) {
        Some(parsed)
    } else {
        obj.insert(key.to_owned(), value);
        None
    }
}

// Replace known string slots in order while retaining unrecognized items.
fn merge_stop_sequences(raw: Vec<Value>, sequences: &[String]) -> Vec<Value> {
    let mut values = sequences.iter();
    let mut output = Vec::new();
    for item in raw {
        if item.is_string() {
            if let Some(sequence) = values.next() {
                output.push(Value::String(sequence.clone()));
            }
        } else {
            output.push(item);
        }
    }
    output.extend(values.cloned().map(Value::String));
    output
}

fn parse_safety_setting(value: &Value) -> Option<FfiSafetySetting> {
    let obj = value.as_object()?;
    Some(FfiSafetySetting {
        category: obj.get("category")?.as_str()?.to_owned(),
        threshold: obj.get("threshold")?.as_str()?.to_owned(),
    })
}

// Match existing typed entries by exact value first, then category for threshold
// edits. Unrecognized entries remain verbatim; newly added settings are appended.
fn merge_safety_settings(raw: Vec<Value>, settings: &[FfiSafetySetting]) -> Vec<Value> {
    let mut used = vec![false; settings.len()];
    let mut output = Vec::new();
    for item in raw {
        let Some(original) = parse_safety_setting(&item) else {
            output.push(item);
            continue;
        };
        let exact = settings
            .iter()
            .enumerate()
            .position(|(i, setting)| !used[i] && *setting == original);
        let same_category = || {
            settings
                .iter()
                .enumerate()
                .position(|(i, setting)| !used[i] && setting.category == original.category)
        };
        if let Some(index) = exact.or_else(same_category) {
            used[index] = true;
            if let Value::Object(mut obj) = item {
                obj.insert(
                    "category".to_owned(),
                    Value::String(settings[index].category.clone()),
                );
                obj.insert(
                    "threshold".to_owned(),
                    Value::String(settings[index].threshold.clone()),
                );
                output.push(Value::Object(obj));
            }
        }
    }
    for (index, setting) in settings.iter().enumerate() {
        if !used[index] {
            let mut obj = Map::new();
            obj.insert(
                "category".to_owned(),
                Value::String(setting.category.clone()),
            );
            obj.insert(
                "threshold".to_owned(),
                Value::String(setting.threshold.clone()),
            );
            output.push(Value::Object(obj));
        }
    }
    output
}

fn take_array_field(obj: &mut Map<String, Value>, key: &str) -> Option<Vec<Value>> {
    if obj.get(key).is_some_and(Value::is_array) {
        if let Some(Value::Array(arr)) = obj.remove(key) {
            return Some(arr);
        }
    }
    None
}

fn parse_thinking_from_run_settings(rs: &mut Map<String, Value>) -> Option<FfiThinkingConfig> {
    let nested = rs.remove("thinkingConfig");
    let flat_level = rs.remove("thinkingLevel");
    let flat_budget = rs.remove("thinkingBudget");
    let flat_include = rs.remove("includeThoughts");

    let (nested_level, nested_budget, nested_include) = match nested {
        Some(Value::Object(mut tc)) => {
            let nl = tc.remove("thinkingLevel");
            let nb = tc.remove("thinkingBudget");
            let ni = tc.remove("includeThoughts");
            if !tc.is_empty() {
                rs.insert("thinkingConfig".to_owned(), Value::Object(tc));
            }
            (nl, nb, ni)
        }
        Some(Value::Null) | None => (None, None, None),
        Some(other) => {
            rs.insert("thinkingConfig".to_owned(), other);
            (None, None, None)
        }
    };

    let level_is_nested = nested_level.is_some();
    let raw_level = nested_level.or(flat_level);
    let budget_is_nested = nested_budget.is_some();
    let raw_budget = nested_budget.or(flat_budget);
    let include_is_nested = nested_include.is_some();
    let raw_include = nested_include.or(flat_include);

    if raw_level.is_none() && raw_budget.is_none() && raw_include.is_none() {
        return None;
    }

    let parsed_level = raw_level
        .as_ref()
        .and_then(Value::as_str)
        .and_then(parse_thinking_level);
    if parsed_level.is_none() {
        if let Some(raw) = raw_level {
            if level_is_nested {
                if let Value::Object(tc) = rs
                    .entry("thinkingConfig".to_owned())
                    .or_insert_with(|| Value::Object(Map::new()))
                {
                    tc.insert("thinkingLevel".to_owned(), raw);
                }
            } else {
                rs.insert("thinkingLevel".to_owned(), raw);
            }
        }
    }

    let budget_tokens = raw_budget
        .as_ref()
        .and_then(Value::as_i64)
        .and_then(|n| i32::try_from(n).ok());
    if budget_tokens.is_none() {
        if let Some(raw) = raw_budget {
            if budget_is_nested {
                if let Value::Object(tc) = rs
                    .entry("thinkingConfig".to_owned())
                    .or_insert_with(|| Value::Object(Map::new()))
                {
                    tc.insert("thinkingBudget".to_owned(), raw);
                }
            } else {
                rs.insert("thinkingBudget".to_owned(), raw);
            }
        }
    }

    let parsed_include = raw_include.as_ref().and_then(Value::as_bool);
    if parsed_include.is_none() {
        if let Some(raw) = raw_include {
            if include_is_nested {
                if let Value::Object(tc) = rs
                    .entry("thinkingConfig".to_owned())
                    .or_insert_with(|| Value::Object(Map::new()))
                {
                    tc.insert("includeThoughts".to_owned(), raw);
                }
            } else {
                rs.insert("includeThoughts".to_owned(), raw);
            }
        }
    }

    Some(FfiThinkingConfig {
        level: parsed_level,
        budget_tokens,
        include_thoughts: parsed_include.unwrap_or(true),
    })
}

fn serialize_run_settings(
    settings: &FfiRunSettings,
    model: Option<&str>,
    mut obj: Map<String, Value>,
) -> Map<String, Value> {
    if let Some(m) = model {
        obj.insert("model".to_owned(), Value::String(m.to_owned()));
    }
    if let Some(t) = settings.temperature {
        if let Some(num) = serde_json::Number::from_f64(t) {
            obj.insert("temperature".to_owned(), Value::Number(num));
        }
    }
    if let Some(p) = settings.top_p {
        if let Some(num) = serde_json::Number::from_f64(p) {
            obj.insert("topP".to_owned(), Value::Number(num));
        }
    }
    if let Some(k) = settings.top_k {
        obj.insert("topK".to_owned(), Value::from(k));
    }
    if let Some(max) = settings.max_output_tokens {
        obj.insert("maxOutputTokens".to_owned(), Value::from(max));
    }
    if let Some(raw) = obj.remove("stopSequences") {
        match raw {
            Value::Array(arr) => {
                obj.insert(
                    "stopSequences".to_owned(),
                    Value::Array(merge_stop_sequences(arr, &settings.stop_sequences)),
                );
            }
            other if settings.stop_sequences.is_empty() => {
                obj.insert("stopSequences".to_owned(), other);
            }
            _ => {
                obj.insert(
                    "stopSequences".to_owned(),
                    Value::Array(merge_stop_sequences(Vec::new(), &settings.stop_sequences)),
                );
            }
        }
    } else if !settings.stop_sequences.is_empty() {
        obj.insert(
            "stopSequences".to_owned(),
            Value::Array(merge_stop_sequences(Vec::new(), &settings.stop_sequences)),
        );
    }
    if let Some(mr) = media_resolution_to_wire(settings.media_resolution) {
        obj.insert("mediaResolution".to_owned(), Value::String(mr.to_owned()));
    }
    if let Some(ref mime) = settings.response_mime_type {
        obj.insert("responseMimeType".to_owned(), Value::String(mime.clone()));
    }
    if let Some(ref schema) = settings.response_schema_json {
        let val =
            serde_json::from_str::<Value>(schema).unwrap_or_else(|_| Value::String(schema.clone()));
        obj.insert("responseSchema".to_owned(), val);
    }
    if let Some(raw) = obj.remove("safetySettings") {
        match raw {
            Value::Array(arr) => {
                obj.insert(
                    "safetySettings".to_owned(),
                    Value::Array(merge_safety_settings(arr, &settings.safety)),
                );
            }
            other if settings.safety.is_empty() => {
                obj.insert("safetySettings".to_owned(), other);
            }
            _ => {
                obj.insert(
                    "safetySettings".to_owned(),
                    Value::Array(merge_safety_settings(Vec::new(), &settings.safety)),
                );
            }
        }
    } else if !settings.safety.is_empty() {
        obj.insert(
            "safetySettings".to_owned(),
            Value::Array(merge_safety_settings(Vec::new(), &settings.safety)),
        );
    }
    if let Some(ref tc) = settings.thinking {
        if let Some(lvl) = tc.level {
            // A preserved nested value would otherwise shadow the typed edit.
            if let Some(Value::Object(nested)) = obj.get_mut("thinkingConfig") {
                nested.remove("thinkingLevel");
            }
            obj.insert(
                "thinkingLevel".to_owned(),
                Value::String(thinking_level_to_upper(lvl).to_owned()),
            );
        }
        if let Some(budget) = tc.budget_tokens {
            // Nested values take precedence when parsing, so a typed edit must
            // remove any preserved unrecognized nested budget first.
            if let Some(Value::Object(nested)) = obj.get_mut("thinkingConfig") {
                nested.remove("thinkingBudget");
            }
            obj.insert("thinkingBudget".to_owned(), Value::from(budget));
        }
        let unknown_include = obj
            .get("thinkingConfig")
            .and_then(Value::as_object)
            .and_then(|nested| nested.get("includeThoughts"))
            .or_else(|| obj.get("includeThoughts"))
            .is_some_and(|raw| !raw.is_boolean());
        // The typed default is true, so we cannot distinguish unchanged true
        // from an explicit edit to true. Preserve the raw value in that case.
        if !unknown_include || !tc.include_thoughts {
            if let Some(Value::Object(nested)) = obj.get_mut("thinkingConfig") {
                nested.remove("includeThoughts");
            }
            obj.insert(
                "includeThoughts".to_owned(),
                Value::Bool(tc.include_thoughts),
            );
        }
    } else {
        // Clearing a typed thinking config must not leave a preserved unknown
        // value that causes the config to reappear on the next parse.
        for key in ["thinkingLevel", "thinkingBudget", "includeThoughts"] {
            obj.remove(key);
            if let Some(Value::Object(nested)) = obj.get_mut("thinkingConfig") {
                nested.remove(key);
            }
        }
    }
    obj
}

fn system_text_part(value: &Value) -> Option<&str> {
    let obj = value.as_object().filter(|obj| obj.len() == 1)?;
    obj.get("text")?.as_str()
}

// Retain the original parts only when the normal serialized form would lose
// their boundaries or order. Canonical single-text inputs need no metadata.
fn noncanonical_system_parts(value: &Value) -> Option<Vec<Value>> {
    let parts = value.as_object()?.get("parts")?.as_array()?;
    let texts: Vec<&str> = parts.iter().filter_map(system_text_part).collect();
    if texts.is_empty() {
        return None;
    }
    let joined = texts.join("\n");
    let mut canonical = Vec::new();
    if !joined.is_empty() {
        let mut text = Map::new();
        text.insert("text".to_owned(), Value::String(joined));
        canonical.push(Value::Object(text));
    }
    canonical.extend(
        parts
            .iter()
            .filter(|part| system_text_part(part).is_none())
            .cloned(),
    );
    if canonical == *parts {
        None
    } else {
        Some(parts.clone())
    }
}

fn parse_system_instruction(val: Value) -> (Option<String>, Map<String, Value>) {
    match val {
        Value::Null => (None, Map::new()),
        Value::String(s) => {
            if s.is_empty() {
                (None, Map::new())
            } else {
                (Some(s), Map::new())
            }
        }
        Value::Object(mut obj) => {
            let mut extra_parts = Vec::new();
            let text_from_parts = obj.remove("parts").and_then(|v| {
                let Value::Array(arr) = v else {
                    obj.insert("parts".to_owned(), v);
                    return None;
                };
                if arr.is_empty() {
                    obj.insert("parts".to_owned(), Value::Array(arr));
                    return None;
                }
                let mut joined = Vec::new();
                for item in arr {
                    if let Some(s) = item
                        .as_object()
                        .filter(|m| m.len() == 1)
                        .and_then(|m| m.get("text"))
                        .and_then(Value::as_str)
                    {
                        joined.push(s.to_owned());
                    } else {
                        extra_parts.push(item);
                    }
                }
                if joined.is_empty() {
                    // No represented text parts: retain the original array as
                    // parts instead of moving it behind a generated text part.
                    obj.insert(
                        "parts".to_owned(),
                        Value::Array(std::mem::take(&mut extra_parts)),
                    );
                    None
                } else {
                    Some(joined.join("\n"))
                }
            });
            if !extra_parts.is_empty() {
                obj.insert("_extraParts".to_owned(), Value::Array(extra_parts));
            }
            // If parts already supplies the typed instruction, a simultaneous
            // direct text field is independent data and must remain in extras.
            let text_direct = if text_from_parts.is_some() {
                None
            } else {
                take_parsed_field(&mut obj, "text", |v| v.as_str().map(ToOwned::to_owned))
            };
            let text = text_from_parts.or(text_direct).filter(|s| !s.is_empty());
            (text, obj)
        }
        other => {
            let mut m = Map::new();
            m.insert("_raw".to_owned(), other);
            (None, m)
        }
    }
}

fn serialize_system_instruction(
    text: Option<&str>,
    mut obj: Map<String, Value>,
    original_parts: Option<Vec<Value>>,
) -> Map<String, Value> {
    if let Some(original) = original_parts {
        let joined = original
            .iter()
            .filter_map(system_text_part)
            .collect::<Vec<_>>()
            .join("\n");
        let previous = if joined.is_empty() {
            None
        } else {
            Some(joined.as_str())
        };
        let desired = text.filter(|t| !t.is_empty());
        // An empty text part prevents a preserved secondary direct text from
        // becoming the primary instruction when the caller clears the text.
        let replacement = desired.or_else(|| obj.get("text").and_then(Value::as_str).map(|_| ""));
        let parts = if previous == desired {
            original
        } else {
            let mut output = Vec::new();
            let mut inserted = false;
            for item in original {
                if system_text_part(&item).is_some() {
                    if !inserted {
                        if let Some(t) = replacement {
                            let mut part = Map::new();
                            part.insert("text".to_owned(), Value::String(t.to_owned()));
                            output.push(Value::Object(part));
                        }
                        inserted = true;
                    }
                } else {
                    output.push(item);
                }
            }
            output
        };
        obj.remove("_extraParts");
        obj.insert("parts".to_owned(), Value::Array(parts));
        return obj;
    }
    let extra_parts = match obj.remove("_extraParts") {
        Some(Value::Array(arr)) => arr,
        Some(other) => {
            obj.insert("_extraParts".to_owned(), other);
            Vec::new()
        }
        None => Vec::new(),
    };
    // An unrecognized or empty parts value occupies the parts key. Preserve
    // it and express an explicitly edited instruction in the direct text key.
    if obj.contains_key("parts") && extra_parts.is_empty() {
        if let Some(t) = text {
            if !t.is_empty() {
                obj.insert("text".to_owned(), Value::String(t.to_owned()));
            }
        }
        return obj;
    }
    let mut parts = Vec::new();
    let desired = text
        .filter(|t| !t.is_empty())
        .or_else(|| obj.get("text").and_then(Value::as_str).map(|_| ""));
    if let Some(t) = desired {
        let mut part = Map::new();
        part.insert("text".to_owned(), Value::String(t.to_owned()));
        parts.push(Value::Object(part));
    }
    parts.extend(extra_parts);
    if !parts.is_empty() {
        obj.insert("parts".to_owned(), Value::Array(parts));
    }
    obj
}

fn parse_chunks_array(arr: Vec<Value>) -> (Vec<FfiStudioChunk>, Vec<Value>, Vec<Value>) {
    let mut chunks = Vec::with_capacity(arr.len());
    let mut extras = Vec::with_capacity(arr.len());
    let mut raw_chunks = Vec::with_capacity(arr.len());
    for item in arr {
        match item {
            Value::Object(obj) => {
                let raw_parts = obj.get("parts").and_then(Value::as_array).cloned();
                let raw_signature = obj.get("thoughtSignature").cloned();
                let (chunk, extra) = parse_chunk(obj);
                let mut metadata = Value::Null;
                if let Some(parts) = raw_parts {
                    let normalized = serialize_chunk(&chunk, extra.clone());
                    let original_parts = Value::Array(parts);
                    if normalized.get("parts") != Some(&original_parts)
                        || normalized.get("thoughtSignature") != raw_signature.as_ref()
                    {
                        let mut saved = Map::new();
                        saved.insert("role".to_owned(), Value::String(chunk.role.clone()));
                        saved.insert(
                            "text".to_owned(),
                            chunk
                                .text
                                .as_ref()
                                .map_or(Value::Null, |s| Value::String(s.clone())),
                        );
                        saved.insert("isThought".to_owned(), Value::Bool(chunk.is_thought));
                        saved.insert("parts".to_owned(), original_parts);
                        if let Some(signature) = raw_signature {
                            saved.insert("thoughtSignature".to_owned(), signature);
                        }
                        metadata = Value::Object(saved);
                    }
                }
                chunks.push(chunk);
                extras.push(if extra.is_empty() {
                    Value::Null
                } else {
                    Value::Object(extra)
                });
                raw_chunks.push(metadata);
            }
            other => {
                chunks.push(FfiStudioChunk {
                    role: "user".to_owned(),
                    text: other.as_str().map(ToOwned::to_owned),
                    is_thought: false,
                    parts: Vec::new(),
                });
                let mut m = Map::new();
                m.insert("raw".to_owned(), other);
                extras.push(Value::Null);
                raw_chunks.push(Value::Object(m));
            }
        }
    }
    (chunks, extras, raw_chunks)
}

fn parse_chunk(mut obj: Map<String, Value>) -> (FfiStudioChunk, Map<String, Value>) {
    let raw_role = obj.remove("role");
    let role = raw_role
        .as_ref()
        .and_then(Value::as_str)
        .map(normalize_role)
        .unwrap_or_else(|| "user".to_owned());
    if let Some(raw) = raw_role {
        let known = raw.as_str().is_some_and(|s| {
            matches!(
                s.trim().to_ascii_lowercase().as_str(),
                "user" | "human" | "model" | "assistant" | "gemini" | "bot"
            )
        });
        if !known {
            obj.insert("role".to_owned(), raw);
        }
    }

    let text = take_parsed_field(&mut obj, "text", |v| v.as_str().map(ToOwned::to_owned));
    let thought_key = if obj.contains_key("isThought") {
        "isThought"
    } else {
        "thought"
    };
    let is_thought = take_parsed_field(&mut obj, thought_key, Value::as_bool).unwrap_or(false);
    let chunk_sig = obj
        .remove("thoughtSignature")
        .and_then(|v| v.as_str().map(ToOwned::to_owned));

    let mut parts = Vec::new();
    let mut unknown_parts = Vec::new();
    if let Some(raw_parts) = obj.remove("parts") {
        match raw_parts {
            Value::Array(arr) => {
                for p in arr {
                    if let Some(parsed) = parse_part(&p) {
                        parts.push(parsed);
                    } else {
                        unknown_parts.push(p);
                    }
                }
            }
            other => {
                obj.insert("parts".to_owned(), other);
            }
        }
    }
    if !unknown_parts.is_empty() {
        obj.insert("_unknownParts".to_owned(), Value::Array(unknown_parts));
    }

    if parts.is_empty() {
        if let Some(sig) = chunk_sig {
            parts.push(FfiPart::Text {
                text: text.clone().unwrap_or_default(),
                is_thought,
                thought_signature: Some(sig),
            });
        }
    } else if let Some(sig) = chunk_sig {
        let attached = parts.iter_mut().find_map(|p| match p {
            FfiPart::Text {
                thought_signature, ..
            } if thought_signature.is_none() => Some(thought_signature),
            _ => None,
        });
        if let Some(slot) = attached {
            *slot = Some(sig);
        } else if !parts.iter().any(|p| {
            matches!(
                p,
                FfiPart::Text {
                    thought_signature: Some(_),
                    ..
                }
            )
        }) {
            obj.insert("thoughtSignature".to_owned(), Value::String(sig));
        }
    }

    (
        FfiStudioChunk {
            role,
            text,
            is_thought,
            parts,
        },
        obj,
    )
}

fn serialize_chunk(chunk: &FfiStudioChunk, mut obj: Map<String, Value>) -> Map<String, Value> {
    // Unknown roles fall back to user in the typed model. An explicit typed
    // role different from that fallback replaces the raw value.
    let preserve_role = obj.get("role").is_some_and(|raw| {
        let fallback = raw
            .as_str()
            .map(normalize_role)
            .unwrap_or_else(|| "user".to_owned());
        chunk.role == fallback
    });
    if !preserve_role {
        obj.insert("role".to_owned(), Value::String(chunk.role.clone()));
    }
    if let Some(ref text) = chunk.text {
        obj.insert("text".to_owned(), Value::String(text.clone()));
    }
    if chunk.is_thought {
        obj.insert("isThought".to_owned(), Value::Bool(true));
    }
    let unknown_parts = match obj.remove("_unknownParts") {
        Some(Value::Array(arr)) => arr,
        Some(other) => {
            obj.insert("_unknownParts".to_owned(), other);
            Vec::new()
        }
        None => Vec::new(),
    };
    if !chunk.parts.is_empty() || !unknown_parts.is_empty() {
        let mut serialized: Vec<Value> = chunk.parts.iter().map(serialize_part).collect();
        serialized.extend(unknown_parts);
        obj.insert("parts".to_owned(), Value::Array(serialized));
    }
    obj
}

pub fn parse_part(val: &Value) -> Option<FfiPart> {
    let obj = val.as_object()?;
    if let Some(inline) = obj.get("inlineData").and_then(Value::as_object) {
        let mime_type = inline
            .get("mimeType")
            .and_then(Value::as_str)
            .unwrap_or("application/octet-stream")
            .to_owned();
        let base64 = inline
            .get("data")
            .and_then(Value::as_str)
            .unwrap_or_default()
            .to_owned();
        return Some(FfiPart::InlineData { mime_type, base64 });
    }
    if let Some(file) = obj.get("fileData").and_then(Value::as_object) {
        let mime_type = file
            .get("mimeType")
            .and_then(Value::as_str)
            .unwrap_or("application/octet-stream")
            .to_owned();
        let file_uri = file
            .get("fileUri")
            .and_then(Value::as_str)
            .unwrap_or_default()
            .to_owned();
        return Some(FfiPart::FileData {
            mime_type,
            file_uri,
        });
    }
    if let Some(fc) = obj.get("functionCall").and_then(Value::as_object) {
        let name = fc.get("name").and_then(Value::as_str)?.to_owned();
        let args = fc
            .get("args")
            .filter(|v| !v.is_null())
            .cloned()
            .unwrap_or(Value::Object(Map::new()));
        let args_json = serde_json::to_string(&args).unwrap_or_else(|_| "{}".to_owned());
        return Some(FfiPart::FunctionCall { name, args_json });
    }
    if let Some(fr) = obj.get("functionResponse").and_then(Value::as_object) {
        let name = fr.get("name").and_then(Value::as_str)?.to_owned();
        let resp = fr
            .get("response")
            .filter(|v| !v.is_null())
            .cloned()
            .unwrap_or(Value::Object(Map::new()));
        let response_json = serde_json::to_string(&resp).unwrap_or_else(|_| "{}".to_owned());
        return Some(FfiPart::FunctionResponse {
            name,
            response_json,
        });
    }
    let is_signature_only_text = obj.contains_key("thoughtSignature")
        && obj
            .keys()
            .all(|k| matches!(k.as_str(), "thought" | "isThought" | "thoughtSignature"));
    if obj.contains_key("text") || is_signature_only_text {
        let text = obj
            .get("text")
            .and_then(Value::as_str)
            .unwrap_or_default()
            .to_owned();
        let is_thought = obj
            .get("thought")
            .or_else(|| obj.get("isThought"))
            .and_then(Value::as_bool)
            .unwrap_or(false);
        let thought_signature = obj
            .get("thoughtSignature")
            .and_then(Value::as_str)
            .map(ToOwned::to_owned);
        return Some(FfiPart::Text {
            text,
            is_thought,
            thought_signature,
        });
    }
    None
}

pub fn serialize_part(part: &FfiPart) -> Value {
    let mut obj = Map::new();
    match part {
        FfiPart::Text {
            text,
            is_thought,
            thought_signature,
        } => {
            obj.insert("text".to_owned(), Value::String(text.clone()));
            if *is_thought {
                obj.insert("thought".to_owned(), Value::Bool(true));
            }
            if let Some(sig) = thought_signature {
                obj.insert("thoughtSignature".to_owned(), Value::String(sig.clone()));
            }
        }
        FfiPart::InlineData { mime_type, base64 } => {
            let mut inner = Map::new();
            inner.insert("mimeType".to_owned(), Value::String(mime_type.clone()));
            inner.insert("data".to_owned(), Value::String(base64.clone()));
            obj.insert("inlineData".to_owned(), Value::Object(inner));
        }
        FfiPart::FileData {
            mime_type,
            file_uri,
        } => {
            let mut inner = Map::new();
            inner.insert("mimeType".to_owned(), Value::String(mime_type.clone()));
            inner.insert("fileUri".to_owned(), Value::String(file_uri.clone()));
            obj.insert("fileData".to_owned(), Value::Object(inner));
        }
        FfiPart::FunctionCall { name, args_json } => {
            let mut inner = Map::new();
            inner.insert("name".to_owned(), Value::String(name.clone()));
            let args = serde_json::from_str::<Value>(args_json)
                .unwrap_or_else(|_| Value::Object(Map::new()));
            inner.insert("args".to_owned(), args);
            obj.insert("functionCall".to_owned(), Value::Object(inner));
        }
        FfiPart::FunctionResponse {
            name,
            response_json,
        } => {
            let mut inner = Map::new();
            inner.insert("name".to_owned(), Value::String(name.clone()));
            let resp = serde_json::from_str::<Value>(response_json)
                .unwrap_or_else(|_| Value::Object(Map::new()));
            inner.insert("response".to_owned(), resp);
            obj.insert("functionResponse".to_owned(), Value::Object(inner));
        }
    }
    Value::Object(obj)
}

pub fn parse_thinking_level(raw: &str) -> Option<FfiThinkingLevel> {
    match raw.trim().to_ascii_uppercase().as_str() {
        "MINIMAL" => Some(FfiThinkingLevel::Minimal),
        "LOW" => Some(FfiThinkingLevel::Low),
        "MEDIUM" => Some(FfiThinkingLevel::Medium),
        "HIGH" | "XHIGH" => Some(FfiThinkingLevel::High),
        _ => None,
    }
}

pub fn thinking_level_to_upper(level: FfiThinkingLevel) -> &'static str {
    match level {
        FfiThinkingLevel::Minimal => "MINIMAL",
        FfiThinkingLevel::Low => "LOW",
        FfiThinkingLevel::Medium => "MEDIUM",
        FfiThinkingLevel::High => "HIGH",
    }
}

pub fn thinking_level_to_lower(level: FfiThinkingLevel) -> &'static str {
    match level {
        FfiThinkingLevel::Minimal => "minimal",
        FfiThinkingLevel::Low => "low",
        FfiThinkingLevel::Medium => "medium",
        FfiThinkingLevel::High => "high",
    }
}

pub fn parse_media_resolution(raw: &str) -> FfiMediaResolution {
    match raw.trim().to_ascii_uppercase().as_str() {
        "LOW" | "MEDIA_RESOLUTION_LOW" => FfiMediaResolution::Low,
        "MEDIUM" | "MEDIA_RESOLUTION_MEDIUM" => FfiMediaResolution::Medium,
        "HIGH" | "MEDIA_RESOLUTION_HIGH" => FfiMediaResolution::High,
        "ULTRA_HIGH" | "MEDIA_RESOLUTION_ULTRA_HIGH" => FfiMediaResolution::UltraHigh,
        _ => FfiMediaResolution::Unspecified,
    }
}

pub fn media_resolution_to_wire(res: FfiMediaResolution) -> Option<&'static str> {
    match res {
        FfiMediaResolution::Unspecified => None,
        FfiMediaResolution::Low => Some("MEDIA_RESOLUTION_LOW"),
        FfiMediaResolution::Medium => Some("MEDIA_RESOLUTION_MEDIUM"),
        FfiMediaResolution::High => Some("MEDIA_RESOLUTION_HIGH"),
        FfiMediaResolution::UltraHigh => Some("MEDIA_RESOLUTION_ULTRA_HIGH"),
    }
}

fn normalize_role(raw: &str) -> String {
    match raw.trim().to_ascii_lowercase().as_str() {
        "model" | "assistant" | "gemini" | "bot" => "model".to_owned(),
        _ => "user".to_owned(),
    }
}

fn insert_raw_chunks(env: &mut Map<String, Value>, raw_chunks: Vec<Value>) {
    if raw_chunks.iter().any(|v| !v.is_null()) {
        env.insert(ENV_RAW_CHUNKS.to_owned(), Value::Array(raw_chunks));
    }
}

fn insert_chunk_extras(env: &mut Map<String, Value>, chunk_extras: Vec<Value>) {
    if chunk_extras.iter().any(|v| !v.is_null()) {
        env.insert(ENV_CHUNKS.to_owned(), Value::Array(chunk_extras));
    }
}

// Store fingerprints of typed chunks alongside index-based unknown metadata.
// These detect common structural edits without duplicating large text or media
// in extraJson. Identical chunks and moves combined with edits remain ambiguous
// without stable IDs in the shared contract; the digest is not authentication.
fn insert_chunk_baselines(env: &mut Map<String, Value>, chunks: &[FfiStudioChunk]) {
    if env.contains_key(ENV_CHUNKS) || env.contains_key(ENV_RAW_CHUNKS) {
        env.insert(
            ENV_CHUNK_BASELINES.to_owned(),
            Value::Array(chunks.iter().map(chunk_baseline).collect()),
        );
    }
}

fn chunk_baseline(chunk: &FfiStudioChunk) -> Value {
    let canonical = Value::Object(serialize_chunk(chunk, Map::new())).to_string();
    Value::String(hex::encode(Sha256::digest(canonical.as_bytes())))
}

// Platform may materialize a text-only chunk as one identical text part when
// storing it as a message. Thought-only and empty messages reconstruct with null text.
// Accept these exact representations as equivalent for
// alignment only; never ignore a signature, thought mismatch, or extra part.
// Existing baseline hashes remain readable without migrating stored extraJson.
fn text_only_fallback_baseline(chunk: &FfiStudioChunk) -> Option<Value> {
    match (&chunk.text, chunk.parts.as_slice()) {
        (
            Some(text),
            [FfiPart::Text {
                text: part_text,
                is_thought,
                thought_signature: None,
            }],
        ) if text == part_text && chunk.is_thought == *is_thought => {
            Some(chunk_baseline(&FfiStudioChunk {
                role: chunk.role.clone(),
                text: Some(text.clone()),
                is_thought: chunk.is_thought,
                parts: Vec::new(),
            }))
        }
        (
            None,
            [FfiPart::Text {
                text,
                is_thought: true,
                thought_signature: None,
            }],
        ) if chunk.is_thought => Some(chunk_baseline(&FfiStudioChunk {
            role: chunk.role.clone(),
            text: Some(text.clone()),
            is_thought: true,
            parts: Vec::new(),
        })),
        (
            None,
            [FfiPart::Text {
                text,
                is_thought: false,
                thought_signature: None,
            }],
        ) if !chunk.is_thought && text.is_empty() => Some(chunk_baseline(&FfiStudioChunk {
            role: chunk.role.clone(),
            text: Some(String::new()),
            is_thought: false,
            parts: Vec::new(),
        })),
        _ => None,
    }
}

fn validate_chunk_alignment(chunks: &[FfiStudioChunk], baselines: &[Value]) -> CoreResult<()> {
    let current: Vec<(Value, Option<Value>)> = chunks
        .iter()
        .map(|chunk| (chunk_baseline(chunk), text_only_fallback_baseline(chunk)))
        .collect();
    let matches = |idx: usize| {
        current[idx].0 == baselines[idx] || current[idx].1.as_ref() == Some(&baselines[idx])
    };
    if current.len() < baselines.len()
        || (current.len() > baselines.len() && !(0..baselines.len()).all(matches))
    {
        return Err(CoreError::BadRequest {
            detail: "cannot change chunk structure while preserving indexed metadata".to_owned(),
        });
    }
    let baseline_set: HashSet<&str> = baselines.iter().filter_map(Value::as_str).collect();
    for (idx, (fingerprint, fallback)) in current.iter().take(baselines.len()).enumerate() {
        if !matches(idx)
            && [Some(fingerprint), fallback.as_ref()]
                .into_iter()
                .flatten()
                .filter_map(Value::as_str)
                .any(|value| baseline_set.contains(value))
        {
            return Err(CoreError::BadRequest {
                detail: "cannot reorder chunks while preserving indexed metadata".to_owned(),
            });
        }
    }
    Ok(())
}

fn encode_envelope(env: Map<String, Value>) -> String {
    if env.is_empty() {
        "{}".to_owned()
    } else {
        serde_json::to_string(&Value::Object(env)).unwrap_or_else(|_| "{}".to_owned())
    }
}

fn decode_envelope(raw: &str) -> CoreResult<Map<String, Value>> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(Map::new());
    }
    let val: Value = serde_json::from_str(trimmed).map_err(|e| CoreError::Parse {
        detail: format!("invalid extraJson: {e}"),
    })?;
    match val {
        Value::Object(m) => Ok(m),
        _ => Err(CoreError::Parse {
            detail: "extraJson must be a JSON object".to_owned(),
        }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    const RICH_FIXTURE: &str = r#"{
      "title": "Demo Chat",
      "citations": [{"uri": "https://example.com"}],
      "futureTopField": {"nested": [1, 2, 3]},
      "runSettings": {
        "model": "models/gemini-3.8-flash",
        "temperature": 0.7,
        "topP": 0.95,
        "topK": 64,
        "maxOutputTokens": 8192,
        "stopSequences": ["END"],
        "thinkingLevel": "HIGH",
        "includeThoughts": true,
        "mediaResolution": "MEDIA_RESOLUTION_HIGH",
        "responseMimeType": "application/json",
        "responseSchema": {"type": "object"},
        "safetySettings": [{"category": "HARM_CATEGORY_HATE_SPEECH", "threshold": "BLOCK_NONE"}],
        "enableCodeExecution": true,
        "unknownRunSetting": "keep-me"
      },
      "systemInstruction": {
        "parts": [{"text": "Be concise."}],
        "customSys": 42
      },
      "chunkedPrompt": {
        "pendingInputs": [{"text": "", "role": "user"}],
        "chunks": [
          {
            "role": "user",
            "text": "Halo!",
            "tokenCount": 2,
            "createTime": "2026-12-01T00:00:00Z"
          },
          {
            "role": "model",
            "text": "Let me think...",
            "isThought": true,
            "thoughtSignature": "sig-abc-123",
            "tokenCount": 12
          },
          {
            "role": "model",
            "text": "Hai!",
            "finishReason": "STOP",
            "parts": [
              {"text": "Hai!", "thoughtSignature": "sig-final"},
              {"fileData": {"mimeType": "image/png", "fileUri": "https://example.com/f1"}}
            ],
            "driveDocument": {"id": "doc-99"}
          }
        ]
      }
    }"#;

    #[test]
    fn round_trip_preserves_unknown_fields_at_every_level() {
        let p1 = parse_prompt_json(RICH_FIXTURE).unwrap();
        assert_eq!(p1.title, "Demo Chat");
        assert_eq!(p1.model.as_deref(), Some("models/gemini-3.8-flash"));
        assert_eq!(p1.system_instruction.as_deref(), Some("Be concise."));
        assert_eq!(
            p1.settings.thinking.as_ref().and_then(|t| t.level),
            Some(FfiThinkingLevel::High)
        );
        assert_eq!(p1.chunks.len(), 3);
        assert!(p1.chunks[1].is_thought);
        assert_eq!(p1.chunks[2].parts.len(), 2);

        let serialized = serialize_prompt_json(&p1).unwrap();
        let val: Value = serde_json::from_str(&serialized).unwrap();

        assert_eq!(val["futureTopField"]["nested"][2], 3);
        assert_eq!(val["citations"][0]["uri"], "https://example.com");
        assert_eq!(val["runSettings"]["unknownRunSetting"], "keep-me");
        assert_eq!(val["runSettings"]["enableCodeExecution"], true);
        assert_eq!(val["systemInstruction"]["customSys"], 42);
        assert_eq!(val["chunkedPrompt"]["pendingInputs"][0]["role"], "user");
        assert_eq!(val["chunkedPrompt"]["chunks"][0]["tokenCount"], 2);
        assert_eq!(
            val["chunkedPrompt"]["chunks"][2]["driveDocument"]["id"],
            "doc-99"
        );
        assert_eq!(val["chunkedPrompt"]["chunks"][2]["finishReason"], "STOP");

        // Idempotency: parse -> serialize -> parse
        let p2 = parse_prompt_json(&serialized).unwrap();
        assert_eq!(p1, p2);
    }

    #[test]
    fn preserves_empty_or_unrecognized_system_parts_and_text_edits() {
        for parts in [
            json!([]),
            json!({"future": [1, 2]}),
            json!(null),
            json!("future"),
        ] {
            let raw = json!({"systemInstruction": {"parts": parts, "text": "original"}});
            let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
            assert_eq!(parsed.system_instruction.as_deref(), Some("original"));
            let output = serialize_prompt_json(&parsed).unwrap();
            let value: Value = serde_json::from_str(&output).unwrap();
            assert_eq!(value["systemInstruction"], raw["systemInstruction"]);
            assert_eq!(parse_prompt_json(&output).unwrap(), parsed);

            parsed.system_instruction = Some("edited".to_owned());
            let output = serialize_prompt_json(&parsed).unwrap();
            let value: Value = serde_json::from_str(&output).unwrap();
            assert_eq!(
                value["systemInstruction"]["parts"],
                raw["systemInstruction"]["parts"]
            );
            assert_eq!(value["systemInstruction"]["text"], "edited");
            let reparsed = parse_prompt_json(&output).unwrap();
            assert_eq!(reparsed.system_instruction.as_deref(), Some("edited"));
        }
    }

    #[test]
    fn preserves_chunk_part_extensions_order_and_chunk_signature() {
        let raw = json!({"chunkedPrompt": {"chunks": [{
            "role": "model", "text": "answer", "thoughtSignature": "signature",
            "parts": [
                {"futurePart": {"value": 1}},
                {"text": "hello", "futureText": true},
                {"inlineData": {"mimeType": "image/png", "data": "AA==", "future": 7}, "outer": "keep"},
                {"futureTail": [1, 2]}
            ]
        }]}});
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.chunks[0].parts.len(), 2);
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["chunkedPrompt"]["chunks"][0],
            raw["chunkedPrompt"]["chunks"][0]
        );
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);

        let mut edited = parsed.clone();
        edited.chunks[0].text = Some("changed".to_owned());
        assert!(matches!(
            serialize_prompt_json(&edited),
            Err(CoreError::BadRequest { .. })
        ));
        let mut edited = parsed.clone();
        edited.chunks[0].parts.clear();
        assert!(matches!(
            serialize_prompt_json(&edited),
            Err(CoreError::BadRequest { .. })
        ));
    }

    #[test]
    fn preserves_empty_parts_and_allows_editing_other_chunks() {
        let raw = json!({"chunkedPrompt": {"chunks": [
            {"role": "user", "parts": []}, {"role": "user", "text": "second"}
        ]}});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        parsed.chunks[1].text = Some("edited".to_owned());
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["chunkedPrompt"]["chunks"][0]["parts"], json!([]));
        assert_eq!(value["chunkedPrompt"]["chunks"][1]["text"], "edited");
    }

    #[test]
    fn fingerprint_set_matches_naive_reorder_detection_with_duplicates() {
        let chunk = |text: &str| FfiStudioChunk {
            role: "user".to_owned(),
            text: Some(text.to_owned()),
            is_thought: false,
            parts: Vec::new(),
        };
        let choices = [chunk("a"), chunk("b"), chunk("c")];
        for a in 0..3 {
            for b in 0..3 {
                for c in 0..3 {
                    let originals = [choices[a].clone(), choices[b].clone(), choices[c].clone()];
                    let baselines: Vec<Value> = originals.iter().map(chunk_baseline).collect();
                    for x in 0..3 {
                        for y in 0..3 {
                            for z in 0..3 {
                                let current =
                                    [choices[x].clone(), choices[y].clone(), choices[z].clone()];
                                let fingerprints: Vec<Value> =
                                    current.iter().map(chunk_baseline).collect();
                                let naive_reject =
                                    fingerprints.iter().enumerate().any(|(idx, value)| {
                                        value != &baselines[idx]
                                            && baselines
                                                .iter()
                                                .enumerate()
                                                .any(|(other, old)| other != idx && value == old)
                                    });
                                assert_eq!(
                                    validate_chunk_alignment(&current, &baselines).is_err(),
                                    naive_reject
                                );
                            }
                        }
                    }
                }
            }
        }
    }

    #[test]
    fn indexed_metadata_baseline_does_not_copy_typed_text() {
        let large_text = "typed text content ".repeat(4096);
        let raw = json!({"chunkedPrompt": {"chunks": [{
            "role": "user", "text": large_text, "future": "preserve"
        }]}});
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert!(!parsed.extra_json.contains("typed text content"));
        assert!(parsed.extra_json.len() < 512);
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            output["chunkedPrompt"]["chunks"],
            raw["chunkedPrompt"]["chunks"]
        );
    }

    #[test]
    fn platform_text_fallback_allows_append_with_indexed_metadata() {
        // Platform stores a text-only imported chunk as a text part and then
        // reconstructs both text and parts when preparing a Drive write.
        let input = json!({"chunkedPrompt": {"chunks": [
            {"role": "user", "text": "original", "future": "keep"}
        ]}});
        let mut prompt = parse_prompt_json(&input.to_string()).unwrap();
        assert!(prompt.chunks[0].parts.is_empty());
        prompt.chunks[0].parts.push(FfiPart::Text {
            text: "original".to_owned(),
            is_thought: false,
            thought_signature: None,
        });
        prompt.chunks.push(FfiStudioChunk {
            role: "model".to_owned(),
            text: Some("response".to_owned()),
            is_thought: false,
            parts: vec![FfiPart::Text {
                text: "response".to_owned(),
                is_thought: false,
                thought_signature: None,
            }],
        });
        let output: Value = serde_json::from_str(&serialize_prompt_json(&prompt).unwrap()).unwrap();
        assert_eq!(output["chunkedPrompt"]["chunks"][0]["future"], "keep");
        assert_eq!(output["chunkedPrompt"]["chunks"][1]["text"], "response");

        // A real change to the imported text or its signature is not the
        // platform's text-only fallback and must not bypass the guard.
        for part in [
            FfiPart::Text {
                text: "changed".to_owned(),
                is_thought: false,
                thought_signature: None,
            },
            FfiPart::Text {
                text: "original".to_owned(),
                is_thought: false,
                thought_signature: Some("signature".to_owned()),
            },
            FfiPart::Text {
                text: "original".to_owned(),
                is_thought: true,
                thought_signature: None,
            },
        ] {
            let mut changed = prompt.clone();
            changed.chunks[0].parts[0] = part;
            assert!(matches!(
                serialize_prompt_json(&changed),
                Err(CoreError::BadRequest { .. })
            ));
        }
        let mut swapped = prompt.clone();
        swapped.chunks.swap(0, 1);
        assert!(matches!(
            serialize_prompt_json(&swapped),
            Err(CoreError::BadRequest { .. })
        ));
    }

    #[test]
    fn platform_thought_only_fallback_allows_append_but_not_reordering() {
        let input = json!({"chunkedPrompt": {"chunks": [
            {"role": "model", "text": "thinking", "isThought": true, "future": "keep"},
            {"role": "user", "text": "question", "future": "other"}
        ]}});
        let mut prompt = parse_prompt_json(&input.to_string()).unwrap();
        prompt.chunks[0].text = None;
        prompt.chunks[0].parts.push(FfiPart::Text {
            text: "thinking".to_owned(),
            is_thought: true,
            thought_signature: None,
        });
        prompt.chunks.push(FfiStudioChunk {
            role: "model".to_owned(),
            text: Some("response".to_owned()),
            is_thought: false,
            parts: Vec::new(),
        });
        let output: Value = serde_json::from_str(&serialize_prompt_json(&prompt).unwrap()).unwrap();
        assert_eq!(output["chunkedPrompt"]["chunks"][0]["future"], "keep");
        assert_eq!(output["chunkedPrompt"]["chunks"][1]["future"], "other");

        let mut signed = prompt.clone();
        if let FfiPart::Text {
            thought_signature, ..
        } = &mut signed.chunks[0].parts[0]
        {
            *thought_signature = Some("signature".to_owned());
        }
        assert!(serialize_prompt_json(&signed).is_err());
        let mut reordered = prompt;
        reordered.chunks.swap(0, 1);
        assert!(serialize_prompt_json(&reordered).is_err());
    }

    #[test]
    fn platform_empty_text_fallback_allows_append_without_moving_metadata() {
        let input = json!({"chunkedPrompt": {"chunks": [
            {"role": "user", "text": "", "future": "keep"},
            {"role": "model", "text": "other", "future": "other-meta"}
        ]}});
        let mut prompt = parse_prompt_json(&input.to_string()).unwrap();
        prompt.chunks[0].text = None;
        prompt.chunks[0].parts.push(FfiPart::Text {
            text: String::new(),
            is_thought: false,
            thought_signature: None,
        });
        prompt.chunks.push(FfiStudioChunk {
            role: "user".to_owned(),
            text: Some("new".to_owned()),
            is_thought: false,
            parts: Vec::new(),
        });
        let output: Value = serde_json::from_str(&serialize_prompt_json(&prompt).unwrap()).unwrap();
        assert_eq!(output["chunkedPrompt"]["chunks"][0]["future"], "keep");
        assert_eq!(output["chunkedPrompt"]["chunks"][1]["future"], "other-meta");
        let mut changed = prompt.clone();
        changed.chunks[0].parts[0] = FfiPart::Text {
            text: "not empty".to_owned(),
            is_thought: false,
            thought_signature: None,
        };
        assert!(serialize_prompt_json(&changed).is_err());
        let mut signed = prompt.clone();
        signed.chunks[0].parts[0] = FfiPart::Text {
            text: String::new(),
            is_thought: false,
            thought_signature: Some("signature".to_owned()),
        };
        assert!(serialize_prompt_json(&signed).is_err());
        let mut extra_part = prompt.clone();
        extra_part.chunks[0].parts.push(FfiPart::Text {
            text: String::new(),
            is_thought: false,
            thought_signature: None,
        });
        assert!(serialize_prompt_json(&extra_part).is_err());
        let mut reordered = prompt;
        reordered.chunks.swap(0, 1);
        assert!(serialize_prompt_json(&reordered).is_err());
    }

    #[test]
    fn reconstructed_text_thought_and_empty_chunks_keep_metadata_on_append() {
        // Matches the three exported chunk shapes exercised by the Platform
        // library repository fake in its text-only import regression test.
        let input = json!({"chunkedPrompt": {"chunks": [
            {"role": "user", "text": "hello", "future": "one"},
            {"role": "model", "text": "thinking", "isThought": true, "future": "two"},
            {"role": "user", "text": "", "future": "three"}
        ]}});
        let mut prompt = parse_prompt_json(&input.to_string()).unwrap();
        for (idx, text, thought) in [(0, "hello", false), (1, "thinking", true), (2, "", false)] {
            prompt.chunks[idx].parts.push(FfiPart::Text {
                text: text.to_owned(),
                is_thought: thought,
                thought_signature: None,
            });
            if thought || text.is_empty() {
                prompt.chunks[idx].text = None;
            }
        }
        prompt.chunks.push(FfiStudioChunk {
            role: "model".to_owned(),
            text: Some("reply".to_owned()),
            is_thought: false,
            parts: Vec::new(),
        });
        let result: Value =
            serde_json::from_str(&serialize_prompt_json(&prompt).unwrap()).unwrap();
        let chunks = result["chunkedPrompt"]["chunks"].as_array().unwrap();
        assert_eq!(chunks.len(), 4);
        assert_eq!(chunks[0]["future"], "one");
        assert_eq!(chunks[1]["future"], "two");
        assert_eq!(chunks[2]["future"], "three");
        assert_eq!(chunks[3]["text"], "reply");
    }

    #[test]
    fn indexed_chunk_metadata_rejects_detectable_reordering_or_shift() {
        let input = json!({"chunkedPrompt": {"chunks": [
            {"role": "user", "text": "first", "future": "metadata-one"},
            {"role": "model", "text": "second", "future": "metadata-two"}
        ]}});
        let parsed = parse_prompt_json(&input.to_string()).unwrap();
        let mut reordered = parsed.clone();
        reordered.chunks.swap(0, 1);
        assert!(matches!(
            serialize_prompt_json(&reordered),
            Err(CoreError::BadRequest { .. })
        ));
        let mut removed = parsed.clone();
        removed.chunks.remove(0);
        assert!(matches!(
            serialize_prompt_json(&removed),
            Err(CoreError::BadRequest { .. })
        ));
        let mut inserted = parsed.clone();
        inserted.chunks.insert(
            0,
            FfiStudioChunk {
                role: "user".to_owned(),
                text: Some("new".to_owned()),
                is_thought: false,
                parts: Vec::new(),
            },
        );
        assert!(matches!(
            serialize_prompt_json(&inserted),
            Err(CoreError::BadRequest { .. })
        ));
        let mut appended = parsed.clone();
        appended.chunks.push(FfiStudioChunk {
            role: "user".to_owned(),
            text: Some("new".to_owned()),
            is_thought: false,
            parts: Vec::new(),
        });
        let output: Value =
            serde_json::from_str(&serialize_prompt_json(&appended).unwrap()).unwrap();
        assert_eq!(
            output["chunkedPrompt"]["chunks"][0]["future"],
            "metadata-one"
        );
        assert_eq!(
            output["chunkedPrompt"]["chunks"][1]["future"],
            "metadata-two"
        );
        assert!(output.get("_chunkBaselines").is_none());
    }

    #[test]
    fn preserves_non_object_chunks_and_converts_explicit_edits() {
        let raw = json!({"chunkedPrompt": {"chunks": [
            "hello", null, 7, false, ["future"], {"role": "model", "text": "ordinary"}
        ]}});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.chunks.len(), 6);
        assert_eq!(parsed.chunks[0].text.as_deref(), Some("hello"));
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["chunkedPrompt"]["chunks"],
            raw["chunkedPrompt"]["chunks"]
        );
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);

        parsed.chunks[0].text = Some("edited".to_owned());
        parsed.chunks[1].role = "model".to_owned();
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["chunkedPrompt"]["chunks"][0],
            json!({"role": "user", "text": "edited"})
        );
        assert_eq!(
            value["chunkedPrompt"]["chunks"][1],
            json!({"role": "model"})
        );
        assert_eq!(value["chunkedPrompt"]["chunks"][2], 7);
        let reparsed = parse_prompt_json(&output).unwrap();
        assert_eq!(reparsed.chunks, parsed.chunks);
    }

    #[test]
    fn preserves_bare_array_non_object_chunks() {
        let raw = json!([null, "text", 3]);
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["chunkedPrompt"]["chunks"], raw);
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
    }

    #[test]
    fn preserves_unknown_chunk_scalars_and_non_array_parts_with_typed_edits() {
        for role in [
            json!("future-agent"),
            json!({"future": "role"}),
            json!(null),
        ] {
            let raw = json!({"chunkedPrompt": {"chunks": [{
                "role": role, "text": {"future": "text"}, "isThought": "auto",
                "parts": {"future": [1, 2]}, "other": "keep"
            }]}});
            let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
            let chunk = &parsed.chunks[0];
            assert_eq!(chunk.role, "user");
            assert_eq!(chunk.text, None);
            assert!(!chunk.is_thought);
            assert!(chunk.parts.is_empty());
            let output = serialize_prompt_json(&parsed).unwrap();
            let value: Value = serde_json::from_str(&output).unwrap();
            assert_eq!(
                value["chunkedPrompt"]["chunks"][0],
                raw["chunkedPrompt"]["chunks"][0]
            );
            assert_eq!(parse_prompt_json(&output).unwrap(), parsed);

            parsed.chunks[0].role = "model".to_owned();
            parsed.chunks[0].text = Some("edited".to_owned());
            parsed.chunks[0].is_thought = true;
            let output = serialize_prompt_json(&parsed).unwrap();
            let value: Value = serde_json::from_str(&output).unwrap();
            let chunk = &value["chunkedPrompt"]["chunks"][0];
            assert_eq!(chunk["role"], "model");
            assert_eq!(chunk["text"], "edited");
            assert_eq!(chunk["isThought"], true);
            assert_eq!(chunk["parts"], raw["chunkedPrompt"]["chunks"][0]["parts"]);
            assert_eq!(chunk["other"], "keep");
            let reparsed = parse_prompt_json(&output).unwrap();
            assert_eq!(reparsed.chunks[0].role, "model");
            assert_eq!(reparsed.chunks[0].text.as_deref(), Some("edited"));
            assert!(reparsed.chunks[0].is_thought);
        }
    }

    #[test]
    fn preserves_unrecognized_legacy_thought_field() {
        let raw = json!({"chunkedPrompt": {"chunks": [{"thought": {"future": true}}]}});
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            output["chunkedPrompt"]["chunks"][0]["thought"],
            raw["chunkedPrompt"]["chunks"][0]["thought"]
        );
    }

    #[test]
    fn preserves_shadowed_flat_thinking_values_and_applies_nested_edits() {
        let raw = json!({"runSettings": {
            "thinkingLevel": "LOW", "thinkingBudget": 99, "includeThoughts": true,
            "thinkingConfig": {"thinkingLevel": "HIGH", "thinkingBudget": 12,
                "includeThoughts": false, "future": "keep"}
        }});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        let typed = parsed.settings.thinking.as_ref().unwrap();
        assert_eq!(typed.level, Some(FfiThinkingLevel::High));
        assert_eq!(typed.budget_tokens, Some(12));
        assert!(!typed.include_thoughts);
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["runSettings"], raw["runSettings"]);
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);

        let typed = parsed.settings.thinking.as_mut().unwrap();
        typed.level = Some(FfiThinkingLevel::Medium);
        typed.budget_tokens = None;
        typed.include_thoughts = true;
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["runSettings"]["thinkingLevel"], "LOW");
        assert_eq!(value["runSettings"]["thinkingBudget"], 99);
        assert_eq!(value["runSettings"]["includeThoughts"], true);
        assert_eq!(
            value["runSettings"]["thinkingConfig"]["thinkingLevel"],
            "MEDIUM"
        );
        assert_eq!(
            value["runSettings"]["thinkingConfig"]["thinkingBudget"],
            Value::Null
        );
        assert_eq!(
            value["runSettings"]["thinkingConfig"]["includeThoughts"],
            true
        );
        assert_eq!(value["runSettings"]["thinkingConfig"]["future"], "keep");
        assert_eq!(
            parse_prompt_json(&output).unwrap().settings.thinking,
            parsed.settings.thinking
        );
    }

    #[test]
    fn clearing_thinking_config_removes_unrecognized_single_fields() {
        for nested in [false, true] {
            let settings = if nested {
                json!({"thinkingConfig": {"thinkingLevel": "future", "thinkingBudget": "auto", "includeThoughts": "auto", "other": 1}})
            } else {
                json!({"thinkingLevel": "future", "thinkingBudget": "auto", "includeThoughts": "auto", "other": 1})
            };
            let raw = json!({"runSettings": settings});
            let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
            assert!(parsed.settings.thinking.is_some());
            parsed.settings.thinking = None;
            let output = serialize_prompt_json(&parsed).unwrap();
            let value: Value = serde_json::from_str(&output).unwrap();
            if nested {
                assert_eq!(value["runSettings"]["thinkingConfig"], json!({"other": 1}));
            } else {
                assert_eq!(value["runSettings"], json!({"other": 1}));
            }
            assert_eq!(parse_prompt_json(&output).unwrap().settings.thinking, None);
        }
    }

    #[test]
    fn clearing_thinking_preserves_unrecognized_config_container() {
        let raw = json!({"runSettings": {"thinkingConfig": "future"}});
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert!(parsed.settings.thinking.is_none());
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(output["runSettings"]["thinkingConfig"], "future");
    }

    #[test]
    fn clearing_thinking_config_removes_both_nested_and_flat_duplicates() {
        let raw = json!({"runSettings": {
            "thinkingLevel": "LOW", "thinkingBudget": 5, "includeThoughts": false,
            "thinkingConfig": {"thinkingLevel": "FUTURE", "thinkingBudget": {"auto": true},
                "includeThoughts": "auto", "future": "keep"}
        }});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert!(parsed.settings.thinking.is_some());
        parsed.settings.thinking = None;
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["runSettings"],
            json!({"thinkingConfig": {"future": "keep"}})
        );
        assert_eq!(parse_prompt_json(&output).unwrap().settings.thinking, None);
    }

    #[test]
    fn preserves_unknown_nested_and_shadowed_flat_thinking_values() {
        let raw = json!({"runSettings": {
            "thinkingLevel": "LOW", "thinkingBudget": 5, "includeThoughts": false,
            "thinkingConfig": {"thinkingLevel": "FUTURE", "thinkingBudget": {"auto": true},
                "includeThoughts": "auto"}
        }});
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["runSettings"], raw["runSettings"]);
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
    }

    #[test]
    fn preserves_unrecognized_include_thoughts_and_allows_false_override() {
        for raw_include in [
            json!(null),
            json!("auto"),
            json!({"future": true}),
            json!(7),
        ] {
            for nested in [false, true] {
                let settings = if nested {
                    json!({"thinkingConfig": {"includeThoughts": raw_include, "future": 1}})
                } else {
                    json!({"includeThoughts": raw_include})
                };
                let raw = json!({"runSettings": settings});
                let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
                assert!(parsed.settings.thinking.as_ref().unwrap().include_thoughts);
                let output = serialize_prompt_json(&parsed).unwrap();
                let value: Value = serde_json::from_str(&output).unwrap();
                if nested {
                    assert_eq!(
                        value["runSettings"]["thinkingConfig"]["includeThoughts"],
                        raw_include
                    );
                    assert_eq!(value["runSettings"]["thinkingConfig"]["future"], 1);
                } else {
                    assert_eq!(value["runSettings"]["includeThoughts"], raw_include);
                }
                assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
                parsed.settings.thinking.as_mut().unwrap().include_thoughts = false;
                let output = serialize_prompt_json(&parsed).unwrap();
                let value: Value = serde_json::from_str(&output).unwrap();
                assert_eq!(value["runSettings"]["includeThoughts"], false);
                if nested {
                    assert!(value["runSettings"]["thinkingConfig"]
                        .get("includeThoughts")
                        .is_none());
                    assert_eq!(value["runSettings"]["thinkingConfig"]["future"], 1);
                }
                assert!(
                    !parse_prompt_json(&output)
                        .unwrap()
                        .settings
                        .thinking
                        .unwrap()
                        .include_thoughts
                );
            }
        }
    }

    #[test]
    fn preserves_unrecognized_thinking_levels_and_allows_typed_edits() {
        for raw_level in [
            json!(null),
            json!("FUTURE_MAX"),
            json!({"future": true}),
            json!(7),
        ] {
            for nested in [false, true] {
                let settings = if nested {
                    json!({"thinkingConfig": {"thinkingLevel": raw_level, "future": 1}})
                } else {
                    json!({"thinkingLevel": raw_level})
                };
                let raw = json!({"runSettings": settings});
                let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
                assert_eq!(parsed.settings.thinking.as_ref().unwrap().level, None);
                let output = serialize_prompt_json(&parsed).unwrap();
                let value: Value = serde_json::from_str(&output).unwrap();
                if nested {
                    assert_eq!(
                        value["runSettings"]["thinkingConfig"]["thinkingLevel"],
                        raw_level
                    );
                    assert_eq!(value["runSettings"]["thinkingConfig"]["future"], 1);
                } else {
                    assert_eq!(value["runSettings"]["thinkingLevel"], raw_level);
                }
                assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
                parsed.settings.thinking.as_mut().unwrap().level = Some(FfiThinkingLevel::High);
                let output = serialize_prompt_json(&parsed).unwrap();
                let value: Value = serde_json::from_str(&output).unwrap();
                assert_eq!(value["runSettings"]["thinkingLevel"], "HIGH");
                if nested {
                    assert!(value["runSettings"]["thinkingConfig"]
                        .get("thinkingLevel")
                        .is_none());
                    assert_eq!(value["runSettings"]["thinkingConfig"]["future"], 1);
                }
                assert_eq!(
                    parse_prompt_json(&output)
                        .unwrap()
                        .settings
                        .thinking
                        .unwrap()
                        .level,
                    Some(FfiThinkingLevel::High)
                );
            }
        }
    }

    #[test]
    fn preserves_unrecognized_thinking_budgets_and_allows_typed_edits() {
        for raw_budget in [
            json!(null),
            json!("auto"),
            json!({"future": true}),
            json!(2147483648_u64),
        ] {
            for nested in [false, true] {
                let settings = if nested {
                    json!({"thinkingConfig": {"thinkingBudget": raw_budget, "future": 1}})
                } else {
                    json!({"thinkingBudget": raw_budget})
                };
                let raw = json!({"runSettings": settings});
                let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
                assert_eq!(
                    parsed.settings.thinking.as_ref().unwrap().budget_tokens,
                    None
                );
                let output = serialize_prompt_json(&parsed).unwrap();
                let value: Value = serde_json::from_str(&output).unwrap();
                if nested {
                    assert_eq!(
                        value["runSettings"]["thinkingConfig"]["thinkingBudget"],
                        raw_budget
                    );
                    assert_eq!(value["runSettings"]["thinkingConfig"]["future"], 1);
                } else {
                    assert_eq!(value["runSettings"]["thinkingBudget"], raw_budget);
                }
                assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
                parsed.settings.thinking.as_mut().unwrap().budget_tokens = Some(42);
                let output = serialize_prompt_json(&parsed).unwrap();
                let value: Value = serde_json::from_str(&output).unwrap();
                assert_eq!(value["runSettings"]["thinkingBudget"], 42);
                if nested {
                    assert!(value["runSettings"]["thinkingConfig"]
                        .get("thinkingBudget")
                        .is_none());
                    assert_eq!(value["runSettings"]["thinkingConfig"]["future"], 1);
                }
                assert_eq!(
                    parse_prompt_json(&output)
                        .unwrap()
                        .settings
                        .thinking
                        .unwrap()
                        .budget_tokens,
                    Some(42)
                );
            }
        }
    }

    #[test]
    fn preserves_mixed_system_part_order_and_boundaries_and_applies_edits() {
        let raw = json!({"systemInstruction": {"parts": [
            {"future": 1}, {"text": "one"}, {"fileData": {"uri": "x"}},
            {"text": "two"}, {"tail": true}
        ]}});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.system_instruction.as_deref(), Some("one\ntwo"));
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["systemInstruction"]["parts"],
            raw["systemInstruction"]["parts"]
        );
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);

        parsed.system_instruction = Some("edited".to_owned());
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["systemInstruction"]["parts"],
            json!([
                {"future": 1}, {"text": "edited"}, {"fileData": {"uri": "x"}}, {"tail": true}
            ])
        );
        assert_eq!(
            parse_prompt_json(&output)
                .unwrap()
                .system_instruction
                .as_deref(),
            Some("edited")
        );
        parsed.system_instruction = None;
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            output["systemInstruction"]["parts"],
            json!([
                {"future": 1}, {"fileData": {"uri": "x"}}, {"tail": true}
            ])
        );
    }

    #[test]
    fn clearing_system_instruction_does_not_promote_secondary_direct_text() {
        for parts in [
            json!([{"text": "primary"}]),
            json!([{"future": true}, {"text": "primary"}, {"text": "second"}]),
        ] {
            let raw = json!({"systemInstruction": {"parts": parts, "text": "secondary"}});
            let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
            assert!(parsed.system_instruction.is_some());
            parsed.system_instruction = None;
            let output = serialize_prompt_json(&parsed).unwrap();
            let value: Value = serde_json::from_str(&output).unwrap();
            assert_eq!(value["systemInstruction"]["text"], "secondary");
            assert!(value["systemInstruction"]["parts"]
                .as_array()
                .unwrap()
                .iter()
                .any(|p| p == &json!({"text": ""})));
            assert_eq!(parse_prompt_json(&output).unwrap().system_instruction, None);
        }
    }

    #[test]
    fn preserves_empty_simple_system_text_part() {
        let raw = json!({"systemInstruction": {"parts": [{"text": ""}]}});
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.system_instruction, None);
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["systemInstruction"]["parts"],
            raw["systemInstruction"]["parts"]
        );
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
    }

    #[test]
    fn preserves_nontext_only_system_parts_and_direct_text() {
        let raw = json!({"systemInstruction": {
            "parts": [{"fileData": {"uri": "future"}}, {"text": "extended", "extra": 1}, 17],
            "text": "direct"
        }});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.system_instruction.as_deref(), Some("direct"));
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["systemInstruction"], raw["systemInstruction"]);
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
        parsed.system_instruction = Some("changed".to_owned());
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["systemInstruction"]["parts"],
            raw["systemInstruction"]["parts"]
        );
        assert_eq!(value["systemInstruction"]["text"], "changed");
        assert_eq!(
            parse_prompt_json(&output).unwrap().system_instruction,
            parsed.system_instruction
        );
    }

    #[test]
    fn preserves_unrecognized_system_parts_without_typed_instruction() {
        let raw = json!({"systemInstruction": {"parts": {"future": true}}});
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.system_instruction, None);
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["systemInstruction"], raw["systemInstruction"]);
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
    }

    #[test]
    fn preserves_direct_system_text_when_parts_take_precedence() {
        let raw = json!({"systemInstruction": {
            "parts": [{"text": "primary"}], "text": "secondary", "future": 9
        }});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.system_instruction.as_deref(), Some("primary"));
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["systemInstruction"], raw["systemInstruction"]);
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
        parsed.system_instruction = Some("edited".to_owned());
        let value: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(value["systemInstruction"]["text"], "secondary");
        assert_eq!(value["systemInstruction"]["parts"][0]["text"], "edited");
    }

    #[test]
    fn preserves_unrecognized_direct_system_text() {
        let raw = json!({"systemInstruction": {"text": {"future": true}}});
        let parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.system_instruction, None);
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["systemInstruction"]["text"],
            raw["systemInstruction"]["text"]
        );
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);
    }

    #[test]
    fn preserves_unknown_stop_sequence_items_and_applies_edits() {
        let raw = json!({"runSettings": {"stopSequences": [
            {"future": true}, "one", 7, "two", null
        ]}});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.settings.stop_sequences, vec!["one", "two"]);
        let serialized = serialize_prompt_json(&parsed).unwrap();
        let output: Value = serde_json::from_str(&serialized).unwrap();
        assert_eq!(
            output["runSettings"]["stopSequences"],
            raw["runSettings"]["stopSequences"]
        );
        assert_eq!(parse_prompt_json(&serialized).unwrap(), parsed);

        parsed.settings.stop_sequences =
            vec!["new".to_owned(), "one".to_owned(), "last".to_owned()];
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            output["runSettings"]["stopSequences"],
            json!([
                {"future": true}, "new", 7, "one", null, "last"
            ])
        );
        parsed.settings.stop_sequences.clear();
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            output["runSettings"]["stopSequences"],
            json!([{"future": true}, 7, null])
        );
    }

    #[test]
    fn preserves_non_array_stop_sequences_until_explicit_replacement() {
        let raw = json!({"runSettings": {"stopSequences": {"future": true}}});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert!(parsed.settings.stop_sequences.is_empty());
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            output["runSettings"]["stopSequences"],
            raw["runSettings"]["stopSequences"]
        );
        parsed.settings.stop_sequences.push("stop".to_owned());
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(output["runSettings"]["stopSequences"], json!(["stop"]));
    }

    #[test]
    fn preserves_safety_entry_extensions_and_unknown_items_during_edits() {
        let raw = json!({"runSettings": {"safetySettings": [
            {"category": "A", "threshold": "LOW", "future": {"v": 7}},
            {"category": "FUTURE", "newShape": true},
            "unknown-entry",
            {"category": "B", "threshold": "HIGH", "metadata": [1, 2]}
        ]}});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.settings.safety.len(), 2);
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(
            value["runSettings"]["safetySettings"],
            raw["runSettings"]["safetySettings"]
        );
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);

        parsed.settings.safety[0].threshold = "HIGH".to_owned();
        parsed.settings.safety.remove(1);
        parsed.settings.safety.push(FfiSafetySetting {
            category: "C".to_owned(),
            threshold: "LOW".to_owned(),
        });
        let edited: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            edited["runSettings"]["safetySettings"],
            json!([
                {"category": "A", "threshold": "HIGH", "future": {"v": 7}},
                {"category": "FUTURE", "newShape": true},
                "unknown-entry",
                {"category": "C", "threshold": "LOW"}
            ])
        );
        let reparsed = parse_prompt_json(&edited.to_string()).unwrap();
        assert_eq!(reparsed.settings.safety, parsed.settings.safety);
    }

    #[test]
    fn preserves_non_array_safety_until_explicitly_replaced() {
        let raw = json!({"runSettings": {"safetySettings": {"future": true}}});
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert!(parsed.settings.safety.is_empty());
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            output["runSettings"]["safetySettings"],
            raw["runSettings"]["safetySettings"]
        );
        parsed.settings.safety.push(FfiSafetySetting {
            category: "A".to_owned(),
            threshold: "LOW".to_owned(),
        });
        let output: Value = serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(
            output["runSettings"]["safetySettings"],
            json!([{"category": "A", "threshold": "LOW"}])
        );
    }

    #[test]
    fn preserves_unrecognized_scalar_run_settings_and_allows_explicit_edits() {
        let raw = json!({
            "runSettings": {
                "temperature": {"mode": "auto"},
                "topP": "future-policy",
                "topK": 2147483648_u64,
                "maxOutputTokens": ["future"],
                "responseMimeType": 42,
                "futureField": {"nested": true}
            }
        });
        let mut parsed = parse_prompt_json(&raw.to_string()).unwrap();
        assert_eq!(parsed.settings.temperature, None);
        assert_eq!(parsed.settings.top_p, None);
        assert_eq!(parsed.settings.top_k, None);
        assert_eq!(parsed.settings.max_output_tokens, None);
        assert_eq!(parsed.settings.response_mime_type, None);
        let output = serialize_prompt_json(&parsed).unwrap();
        let value: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(value["runSettings"], raw["runSettings"]);
        assert_eq!(parse_prompt_json(&output).unwrap(), parsed);

        parsed.settings.temperature = Some(0.5);
        parsed.settings.top_k = Some(8);
        let updated: Value =
            serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
        assert_eq!(updated["runSettings"]["temperature"], json!(0.5));
        assert_eq!(updated["runSettings"]["topK"], json!(8));
        assert_eq!(updated["runSettings"]["topP"], raw["runSettings"]["topP"]);
        assert_eq!(
            updated["runSettings"]["futureField"],
            raw["runSettings"]["futureField"]
        );
    }

    #[test]
    fn parses_legacy_and_minimal_variants() {
        let minimal = parse_prompt_json("{}").unwrap();
        assert!(minimal.chunks.is_empty());
        assert_eq!(minimal.extra_json, "{}");

        let legacy = r#"{
          "model": "gemini-2.5-pro",
          "runSettings": {"thinkingBudget": 2048},
          "systemInstruction": "Plain string",
          "contents": [
            {"role": "human", "text": "Hi"},
            {"role": "assistant", "parts": [{"inlineData": {"mimeType": "audio/wav", "data": "AA=="}}]}
          ]
        }"#;
        let parsed = parse_prompt_json(legacy).unwrap();
        assert_eq!(parsed.model.as_deref(), Some("gemini-2.5-pro"));
        assert_eq!(parsed.system_instruction.as_deref(), Some("Plain string"));
        assert_eq!(
            parsed.settings.thinking.as_ref().unwrap().budget_tokens,
            Some(2048)
        );
        assert_eq!(parsed.chunks[0].role, "user");
        assert_eq!(parsed.chunks[1].role, "model");
        assert!(matches!(
            parsed.chunks[1].parts[0],
            FfiPart::InlineData { .. }
        ));

        let bare = parse_prompt_json(r#"[{"text":"orphan"}]"#).unwrap();
        assert_eq!(bare.chunks.len(), 1);
        assert_eq!(bare.chunks[0].role, "user");
    }

    #[test]
    fn flat_extra_json_from_caller_merges_into_root() {
        let prompt = FfiStudioPrompt {
            title: "Manual".to_owned(),
            system_instruction: None,
            settings: FfiRunSettings::default(),
            model: None,
            chunks: Vec::new(),
            extra_json: r#"{"customRoot":"ok"}"#.to_owned(),
        };
        let out = serialize_prompt_json(&prompt).unwrap();
        let val: Value = serde_json::from_str(&out).unwrap();
        assert_eq!(val["customRoot"], "ok");
    }

    #[test]
    fn preserves_nested_thinking_config_unknown_parts_and_dual_model() {
        let raw = r#"{
          "model": "top-legacy-model",
          "messages": "not-an-array",
          "runSettings": {
            "model": "models/gemini-3.8-flash",
            "thinkingConfig": {
              "thinkingLevel": "MEDIUM",
              "includeThoughts": false,
              "futureThinkingFlag": "keep"
            }
          },
          "systemInstruction": {
            "parts": [
              {"text": "Rule 1"},
              {"fileData": {"mimeType": "text/plain", "fileUri": "https://example.com/sys"}}
            ]
          },
          "chunkedPrompt": {
            "chunks": [
              {
                "role": "model",
                "parts": [
                  {"text": "Running code"},
                  {"executableCode": {"language": "PYTHON", "code": "print(1)"}},
                  {"codeExecutionResult": {"outcome": "OUTCOME_OK", "output": "1\n"}}
                ]
              }
            ]
          }
        }"#;
        let p1 = parse_prompt_json(raw).unwrap();
        assert_eq!(p1.model.as_deref(), Some("models/gemini-3.8-flash"));
        assert_eq!(
            p1.settings.thinking,
            Some(FfiThinkingConfig {
                level: Some(FfiThinkingLevel::Medium),
                budget_tokens: None,
                include_thoughts: false,
            })
        );
        let out = serialize_prompt_json(&p1).unwrap();
        let val: Value = serde_json::from_str(&out).unwrap();
        assert_eq!(val["model"], "top-legacy-model");
        assert_eq!(val["messages"], "not-an-array");
        assert_eq!(
            val["runSettings"]["thinkingConfig"]["futureThinkingFlag"],
            "keep"
        );
        assert_eq!(
            val["systemInstruction"]["parts"][1]["fileData"]["fileUri"],
            "https://example.com/sys"
        );
        assert_eq!(
            val["chunkedPrompt"]["chunks"][0]["parts"][1]["executableCode"]["code"],
            "print(1)"
        );
        assert_eq!(
            val["chunkedPrompt"]["chunks"][0]["parts"][2]["codeExecutionResult"]["output"],
            "1\n"
        );
        let p2 = parse_prompt_json(&out).unwrap();
        assert_eq!(p1, p2);

        // Non-object system instructions retain their type and original path.
        for raw in [json!(null), json!(42), json!([1, 2]), json!(false)] {
            let input = json!({"systemInstruction": raw});
            let mut parsed = parse_prompt_json(&input.to_string()).unwrap();
            let output: Value =
                serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
            assert_eq!(output["systemInstruction"], input["systemInstruction"]);
            assert_eq!(parsed, parse_prompt_json(&output.to_string()).unwrap());
            parsed.system_instruction = Some("new instruction".to_owned());
            assert!(matches!(
                serialize_prompt_json(&parsed),
                Err(CoreError::BadRequest { .. })
            ));
        }
        for text in ["", "hello"] {
            let mut parsed =
                parse_prompt_json(&json!({"systemInstruction": text}).to_string()).unwrap();
            let output: Value =
                serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
            assert_eq!(output["systemInstruction"], text);
            parsed.system_instruction = Some("edited".to_owned());
            let edited: Value =
                serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
            assert_eq!(edited["systemInstruction"], "edited");
        }

        // A non-object chunkedPrompt must remain at its original path and shape.
        for raw in [json!(null), json!("future"), json!(42), json!([1, 2])] {
            let input = json!({"chunkedPrompt": raw});
            let mut parsed = parse_prompt_json(&input.to_string()).unwrap();
            let output: Value =
                serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
            assert_eq!(output["chunkedPrompt"], input["chunkedPrompt"]);
            assert_eq!(parsed, parse_prompt_json(&output.to_string()).unwrap());
            parsed.chunks.push(FfiStudioChunk {
                role: "user".to_owned(),
                text: Some("new".to_owned()),
                is_thought: false,
                parts: Vec::new(),
            });
            assert!(matches!(
                serialize_prompt_json(&parsed),
                Err(CoreError::BadRequest { .. })
            ));
        }

        // Non-array chunkedPrompt.chunks must be preserved rather than overwritten with [].
        let weird_chunks = parse_prompt_json(r#"{"chunkedPrompt":{"chunks":"legacy"}}"#).unwrap();
        let weird_chunks_out = serialize_prompt_json(&weird_chunks).unwrap();
        let weird_chunks_val: Value = serde_json::from_str(&weird_chunks_out).unwrap();
        assert_eq!(weird_chunks_val["chunkedPrompt"]["chunks"], "legacy");
        assert_eq!(weird_chunks, parse_prompt_json(&weird_chunks_out).unwrap());

        for raw in [
            json!(null),
            json!("legacy"),
            json!(42),
            json!({"future": true}),
        ] {
            let input = json!({"chunkedPrompt": {"chunks": raw, "extension": true}});
            let mut parsed = parse_prompt_json(&input.to_string()).unwrap();
            let output: Value =
                serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
            assert_eq!(output["chunkedPrompt"], input["chunkedPrompt"]);
            parsed.chunks.push(FfiStudioChunk {
                role: "user".to_owned(),
                text: Some("new".to_owned()),
                is_thought: false,
                parts: Vec::new(),
            });
            assert!(matches!(
                serialize_prompt_json(&parsed),
                Err(CoreError::BadRequest { .. })
            ));
        }

        // Non-object settings stay at their original path; unrelated model edits remain possible.
        for raw in [json!(null), json!("raw-val"), json!(42), json!([1, 2])] {
            let input = json!({"runSettings": raw, "model": "old-model"});
            let mut parsed = parse_prompt_json(&input.to_string()).unwrap();
            let output: Value =
                serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
            assert_eq!(output["runSettings"], input["runSettings"]);
            assert_eq!(output["model"], "old-model");
            assert_eq!(parsed, parse_prompt_json(&output.to_string()).unwrap());
            parsed.model = Some("new-model".to_owned());
            let edited: Value =
                serde_json::from_str(&serialize_prompt_json(&parsed).unwrap()).unwrap();
            assert_eq!(edited["runSettings"], input["runSettings"]);
            assert_eq!(edited["model"], "new-model");
            parsed.settings.temperature = Some(0.5);
            assert!(matches!(
                serialize_prompt_json(&parsed),
                Err(CoreError::BadRequest { .. })
            ));
        }

        // Chunk-level thoughtSignature after a non-text part & unknown future enums are preserved.
        let future = r#"{
          "runSettings": {
            "thinkingLevel": "FUTURE_MAX",
            "mediaResolution": "MEDIA_RESOLUTION_8K"
          },
          "chunkedPrompt": {
            "chunks": [
              {
                "role": "model",
                "thoughtSignature": "sig-after-img",
                "parts": [
                  {"inlineData": {"mimeType": "image/png", "data": "AA=="}},
                  {"text": "caption"}
                ]
              }
            ]
          }
        }"#;
        let fp = parse_prompt_json(future).unwrap();
        assert!(matches!(
            &fp.chunks[0].parts[1],
            FfiPart::Text { thought_signature: Some(s), .. } if s == "sig-after-img"
        ));
        let fout = serialize_prompt_json(&fp).unwrap();
        let fval: Value = serde_json::from_str(&fout).unwrap();
        assert_eq!(fval["runSettings"]["thinkingLevel"], "FUTURE_MAX");
        assert_eq!(
            fval["runSettings"]["mediaResolution"],
            "MEDIA_RESOLUTION_8K"
        );
        assert_eq!(fp, parse_prompt_json(&fout).unwrap());
    }

    mod prop_tests {
        use super::*;
        use proptest::prelude::*;
        use serde_json::json;

        fn json_leaf() -> impl Strategy<Value = Value> {
            prop_oneof![
                any::<bool>().prop_map(Value::Bool),
                (-10_000i64..10_000i64).prop_map(Value::from),
                "[a-zA-Z0-9 _\\-]{0,16}".prop_map(Value::String),
            ]
        }

        fn unknown_key() -> impl Strategy<Value = String> {
            "x_[a-z0-9]{1,8}"
        }

        proptest! {
            #[test]
            fn parse_serialize_parse_is_idempotent_and_preserves_unknown_fields(
                title in "[a-zA-Z0-9 ]{0,20}",
                sys in proptest::option::of("[a-zA-Z0-9 ]{1,20}"),
                temp in proptest::option::of(0u32..=20u32),
                top_extra in prop::collection::btree_map(unknown_key(), json_leaf(), 0..4),
                rs_extra in prop::collection::btree_map(unknown_key(), json_leaf(), 0..4),
                tc_extra in prop::collection::btree_map(unknown_key(), json_leaf(), 0..3),
                chunk_text in "[a-zA-Z0-9 !?]{0,24}",
                chunk_extra in prop::collection::btree_map(unknown_key(), json_leaf(), 0..3),
                include_code_exec in any::<bool>(),
            ) {
                let mut root = Map::new();
                root.insert("title".to_owned(), Value::String(title));
                for (k, v) in &top_extra {
                    root.insert(k.clone(), v.clone());
                }
                let mut rs = Map::new();
                rs.insert("model".to_owned(), json!("models/gemini-3.8-flash"));
                if let Some(t) = temp {
                    rs.insert("temperature".to_owned(), json!((t as f64) / 10.0));
                }
                if !tc_extra.is_empty() {
                    let mut tc = Map::new();
                    for (k, v) in &tc_extra {
                        tc.insert(k.clone(), v.clone());
                    }
                    rs.insert("thinkingConfig".to_owned(), Value::Object(tc));
                }
                for (k, v) in &rs_extra {
                    rs.insert(k.clone(), v.clone());
                }
                root.insert("runSettings".to_owned(), Value::Object(rs));
                if let Some(s) = sys {
                    root.insert("systemInstruction".to_owned(), json!({"parts": [{"text": s}]}));
                }
                let mut chunk = Map::new();
                chunk.insert("role".to_owned(), json!("model"));
                chunk.insert("text".to_owned(), Value::String(chunk_text));
                if include_code_exec {
                    chunk.insert(
                        "parts".to_owned(),
                        json!([{"executableCode": {"language": "PYTHON", "code": "x = 1"}}]),
                    );
                }
                for (k, v) in &chunk_extra {
                    chunk.insert(k.clone(), v.clone());
                }
                root.insert("chunkedPrompt".to_owned(), json!({"chunks": [Value::Object(chunk)]}));

                let raw = serde_json::to_string(&Value::Object(root)).unwrap();
                let p1 = parse_prompt_json(&raw).unwrap();
                let s1 = serialize_prompt_json(&p1).unwrap();
                let v1: Value = serde_json::from_str(&s1).unwrap();
                for (k, v) in &top_extra {
                    prop_assert_eq!(&v1[k], v);
                }
                for (k, v) in &rs_extra {
                    prop_assert_eq!(&v1["runSettings"][k], v);
                }
                for (k, v) in &tc_extra {
                    prop_assert_eq!(&v1["runSettings"]["thinkingConfig"][k], v);
                }
                for (k, v) in &chunk_extra {
                    prop_assert_eq!(&v1["chunkedPrompt"]["chunks"][0][k], v);
                }
                if include_code_exec {
                    prop_assert_eq!(
                        &v1["chunkedPrompt"]["chunks"][0]["parts"][0]["executableCode"]["code"],
                        &json!("x = 1")
                    );
                }
                let p2 = parse_prompt_json(&s1).unwrap();
                prop_assert_eq!(p1, p2);
            }
        }
    }

    #[test]
    fn preserves_non_string_model_fields() {
        let raw = r#"{"model":{"id":"x"},"runSettings":{"model":42}}"#;
        let parsed = parse_prompt_json(raw).unwrap();
        assert!(parsed.model.is_none());
        let out = serialize_prompt_json(&parsed).unwrap();
        let v: Value = serde_json::from_str(&out).unwrap();
        assert_eq!(v["model"], serde_json::json!({"id": "x"}));
        assert_eq!(v["runSettings"]["model"], serde_json::json!(42));
    }

    #[test]
    fn preserves_unknown_parts_carrying_thought_signature() {
        let exec = serde_json::json!({
            "executableCode": {"language": "PYTHON", "code": "print(1)"},
            "thoughtSignature": "sig-exec"
        });
        assert!(parse_part(&exec).is_none());
        let tool = serde_json::json!({
            "toolCall": {"id": "tc-1", "name": "google_search"},
            "thoughtSignature": "sig-tool"
        });
        assert!(parse_part(&tool).is_none());
        let sig_only = serde_json::json!({"thought": true, "thoughtSignature": "sig-only"});
        assert_eq!(
            parse_part(&sig_only),
            Some(FfiPart::Text {
                text: String::new(),
                is_thought: true,
                thought_signature: Some("sig-only".to_owned()),
            })
        );

        let raw = serde_json::json!({
            "chunkedPrompt": {
                "chunks": [{"role": "model", "parts": [exec, sig_only]}]
            }
        })
        .to_string();
        let parsed = parse_prompt_json(&raw).unwrap();
        let out = serialize_prompt_json(&parsed).unwrap();
        let v: Value = serde_json::from_str(&out).unwrap();
        let parts = v["chunkedPrompt"]["chunks"][0]["parts"].as_array().unwrap();
        assert_eq!(parts[0]["executableCode"]["code"], "print(1)");
        assert_eq!(parts[0]["thoughtSignature"], "sig-exec");
        assert_eq!(parts[1]["thoughtSignature"], "sig-only");

        let null_call = serde_json::json!({"functionCall": {"name": "ping", "args": null}});
        assert_eq!(
            parse_part(&null_call),
            Some(FfiPart::FunctionCall {
                name: "ping".to_owned(),
                args_json: "{}".to_owned(),
            })
        );
        let null_resp = serde_json::json!({
            "functionResponse": {"name": "ping", "response": null}
        });
        assert_eq!(
            parse_part(&null_resp),
            Some(FfiPart::FunctionResponse {
                name: "ping".to_owned(),
                response_json: "{}".to_owned(),
            })
        );
    }
}
