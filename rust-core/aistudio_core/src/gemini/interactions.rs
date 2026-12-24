#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::collections::{BTreeMap, HashSet};
use std::sync::Arc;
use std::time::Instant;

use serde_json::{json, Map, Value};

use crate::drive::codec::thinking_level_to_lower;
use crate::drive::encode_path_segment;
use crate::error::{CoreError, CoreResult};
use crate::gemini::wire::{
    format_fenced_code, normalize_thinking_level, rejects_max_output_tokens, require_model_id,
    strip_model_prefix, supports_per_part_media_resolution,
};
use crate::gemini::{sleep_or_cancel, GeminiClient};
use crate::sse::{SseItem, SseParser};
use crate::types::{
    CancelToken, FfiAuthContext, FfiCitation, FfiContent, FfiGenerateRequest, FfiGenerateResult,
    FfiMediaResolution, FfiPart, FfiSafetySetting, FfiStreamEvent, FfiUsageInfo,
};

fn extract_direct_error(val: &Value) -> Option<&Value> {
    val.get("error").filter(|v| !v.is_null()).or_else(|| {
        val.get("errors")
            .and_then(Value::as_array)
            .and_then(|arr| arr.first())
            .filter(|v| !v.is_null())
    })
}

fn extract_interaction_error(val: &Value) -> &Value {
    extract_direct_error(val)
        .or_else(|| val.get("interaction").and_then(extract_direct_error))
        .unwrap_or(&Value::Null)
}

pub async fn generate(
    client: &GeminiClient,
    auth: &FfiAuthContext,
    req: &FfiGenerateRequest,
) -> CoreResult<FfiGenerateResult> {
    let api_key = GeminiClient::require_api_key(auth)?;
    let url = format!("{}/v1beta/interactions", client.cfg.gemini_base_url);
    let body = build_interaction_body(req, false)?;
    let mut val = client.post_json_once(&url, api_key, &body).await?;

    let status = val
        .get("status")
        .and_then(Value::as_str)
        .unwrap_or("completed")
        .to_owned();
    if (status == "in_progress" || status == "queued") && extract_interaction_error(&val).is_null()
    {
        let id = val
            .get("id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .ok_or_else(|| CoreError::Parse {
                detail: "background interaction missing id".to_owned(),
            })?
            .to_owned();
        let cancel = CancelToken::new();
        val = poll_interaction(client, api_key, &id, &cancel).await?;
    }

    parse_interaction_result(&val)
}

pub async fn poll_interaction(
    client: &GeminiClient,
    api_key: &str,
    interaction_id: &str,
    cancel: &Arc<CancelToken>,
) -> CoreResult<Value> {
    let url = format!(
        "{}/v1beta/interactions/{}",
        client.cfg.gemini_base_url,
        encode_path_segment(interaction_id)
    );
    let start = Instant::now();
    let mut delay = client.cfg.poll_initial_delay;
    loop {
        if start.elapsed() > client.cfg.poll_timeout {
            return Err(CoreError::Timeout);
        }
        sleep_or_cancel(delay, cancel).await?;
        let val = tokio::select! {
            biased;
            () = cancel.cancelled() => {
                return Err(CoreError::Cancelled {
                    partial_text: String::new(),
                });
            }
            res = client.get_json_with_retry(&url, api_key) => res?,
        };
        let status = val.get("status").and_then(Value::as_str).unwrap_or("");
        if status == "cancelled" {
            return Err(CoreError::Cancelled {
                partial_text: String::new(),
            });
        }
        let err_val = extract_interaction_error(&val);
        if status == "failed" || !err_val.is_null() {
            return Err(CoreError::from_api_error_value(
                err_val,
                "interaction failed",
            ));
        }
        if matches!(status, "in_progress" | "queued" | "") {
            delay = (delay * 3 / 2).min(client.cfg.poll_max_delay);
        } else {
            // Terminal states: `completed`, `requires_action`, `incomplete`, etc.
            return Ok(val);
        }
    }
}

const MAX_STREAM_RESUMES: usize = 3;

struct StreamResume<'a> {
    interaction_id: Option<&'a str>,
    latest_event_id: Option<&'a str>,
    last_resumed_event_id: &'a mut Option<String>,
    resume_count: &'a mut usize,
    partial_text: &'a mut String,
}

async fn try_resume_stream(
    client: &GeminiClient,
    api_key: &str,
    cancel: &Arc<CancelToken>,
    resume: StreamResume<'_>,
) -> CoreResult<Option<reqwest::Response>> {
    if *resume.resume_count >= MAX_STREAM_RESUMES {
        return Ok(None);
    }
    let resume_event_id = resume
        .latest_event_id
        .filter(|s| !s.is_empty())
        .filter(|id| resume.last_resumed_event_id.as_deref() != Some(*id))
        .map(ToOwned::to_owned);
    let (Some(id), Some(last_id)) = (resume.interaction_id, resume_event_id) else {
        return Ok(None);
    };
    let resume_url = format!(
        "{}/v1beta/interactions/{}",
        client.cfg.gemini_base_url,
        encode_path_segment(id)
    );
    *resume.resume_count += 1;
    *resume.last_resumed_event_id = Some(last_id.clone());
    let resume_fut = client
        .http
        .get(&resume_url)
        .header(crate::gemini::API_KEY_HEADER, api_key)
        .header(reqwest::header::ACCEPT, "text/event-stream")
        .query(&[
            ("stream", "true"),
            ("alt", "sse"),
            ("last_event_id", last_id.as_str()),
        ])
        .send();
    let resumed = tokio::select! {
        biased;
        () = cancel.cancelled() => {
            return Err(CoreError::Cancelled {
                partial_text: std::mem::take(resume.partial_text),
            });
        }
        r = tokio::time::timeout(client.cfg.request_timeout, resume_fut) => r,
    };
    if let Ok(Ok(r)) = resumed {
        let st = r.status();
        if st.is_success() {
            return Ok(Some(r));
        }
        if matches!(st.as_u16(), 401 | 403) {
            let headers = r.headers().clone();
            let text = tokio::time::timeout(client.cfg.request_timeout, r.text())
                .await
                .ok()
                .and_then(Result::ok)
                .unwrap_or_default();
            return Err(CoreError::from_http(st, &headers, &text));
        }
    }
    Ok(None)
}

pub async fn stream_generate<F>(
    client: &GeminiClient,
    auth: &FfiAuthContext,
    req: &FfiGenerateRequest,
    cancel: &Arc<CancelToken>,
    mut on_event: F,
) -> CoreResult<()>
where
    F: FnMut(FfiStreamEvent),
{
    let api_key = GeminiClient::require_api_key(auth)?;
    let url = format!("{}/v1beta/interactions", client.cfg.gemini_base_url);
    let body = build_interaction_body(req, true)?;
    let mut resp = client.open_sse_stream(&url, api_key, &body, cancel).await?;

    let mut parser = SseParser::new();
    let mut partial_text = String::new();
    let mut interaction_id: Option<String> = None;
    let mut latest_event_id: Option<String> = None;
    let mut finished = false;
    let mut saw_done = false;
    let mut terminal_status: Option<String> = None;
    let mut resume_count = 0usize;
    let mut last_resumed_event_id: Option<String> = None;
    let mut pending_calls: BTreeMap<i64, (String, String)> = BTreeMap::new();
    let mut seen_citations: HashSet<String> = HashSet::new();

    let chunk_timeout = client
        .cfg
        .request_timeout
        .saturating_mul(2)
        .max(std::time::Duration::from_secs(1));

    loop {
        let next = tokio::select! {
            biased;
            () = cancel.cancelled() => {
                return Err(CoreError::Cancelled { partial_text });
            }
            chunk = tokio::time::timeout(chunk_timeout, resp.chunk()) => chunk,
        };
        let can_resume = terminal_status.is_none() && !saw_done;
        let (bytes, interruption) = match next {
            Ok(Ok(Some(b))) => (Some(b), None),
            Ok(Ok(None)) => (None, Some((can_resume, None))),
            Err(_) => (None, Some((can_resume, Some(CoreError::Timeout)))),
            Ok(Err(err)) => (None, Some((can_resume, Some(CoreError::from_reqwest(err))))),
        };
        let Some(bytes) = bytes else {
            if finished {
                break;
            }
            let Some((allow_resume, fallback_err)) = interruption else {
                break;
            };
            if allow_resume {
                if let Some(r) = try_resume_stream(
                    client,
                    api_key,
                    cancel,
                    StreamResume {
                        interaction_id: interaction_id.as_deref(),
                        latest_event_id: latest_event_id.as_deref(),
                        last_resumed_event_id: &mut last_resumed_event_id,
                        resume_count: &mut resume_count,
                        partial_text: &mut partial_text,
                    },
                )
                .await?
                {
                    resp = r;
                    parser = SseParser::new();
                    continue;
                }
            }
            if let Some(err) = fallback_err {
                return Err(err);
            }
            break;
        };
        for item in parser.push_items(&bytes)? {
            if cancel.is_cancelled() {
                return Err(CoreError::Cancelled { partial_text });
            }
            let sse = match item {
                SseItem::IdOnly(id) => {
                    latest_event_id = (!id.is_empty()).then_some(id);
                    continue;
                }
                SseItem::Event(event) => event,
            };
            if let Some(id) = sse.id.as_deref() {
                latest_event_id = (!id.is_empty()).then(|| id.to_owned());
            }
            let data = sse.data.trim();
            if data.is_empty() {
                continue;
            }
            if data == "[DONE]" {
                saw_done = true;
                continue;
            }
            let val: Value = serde_json::from_str(data).map_err(|e| CoreError::Parse {
                detail: format!("invalid JSON in Interactions SSE chunk: {e}"),
            })?;
            if let Some(eid) = val
                .get("event_id")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
            {
                latest_event_id = Some(eid.to_owned());
            } else if sse.id.as_deref().is_none_or(str::is_empty) {
                // This complete event is about to be processed but has no cursor of its
                // own. Resuming from an older cursor could replay already-delivered text
                // or side effects. A later ID-bearing frame can establish a safe cursor.
                latest_event_id = None;
            }
            let ev_type = val
                .get("event_type")
                .and_then(Value::as_str)
                .or(sse.event.as_deref())
                .unwrap_or("");

            match ev_type {
                "interaction.created" | "interaction.start" => {
                    if let Some(id) = val
                        .get("interaction")
                        .and_then(|i| i.get("id"))
                        .or_else(|| val.get("id"))
                        .and_then(Value::as_str)
                        .filter(|s| !s.is_empty())
                    {
                        if interaction_id.is_none() {
                            interaction_id = Some(id.to_owned());
                            on_event(FfiStreamEvent::InteractionId { id: id.to_owned() });
                        }
                    }
                }
                "step.start" | "content.start" => {
                    let idx = val.get("index").and_then(Value::as_i64).unwrap_or(0);
                    let step = val.get("step").or_else(|| val.get("content"));
                    if let Some(step_obj) = step.and_then(Value::as_object) {
                        let stype = step_obj.get("type").and_then(Value::as_str).unwrap_or("");
                        if stype == "function_call" {
                            let name = step_obj
                                .get("name")
                                .and_then(Value::as_str)
                                .unwrap_or_default()
                                .to_owned();
                            // Treat `null`, `{}`, or blank string as empty so subsequent
                            // `arguments_delta` chunks do not concatenate into `{}{...}`.
                            let initial_args = step_obj
                                .get("arguments")
                                .filter(|v| !is_empty_call_args(v))
                                .map(value_to_args_string)
                                .unwrap_or_default();
                            pending_calls.insert(idx, (name, initial_args));
                        } else if stype == "thought" {
                            if let Some(summary) = extract_thought_summary(step_obj) {
                                on_event(FfiStreamEvent::ThoughtDelta { text: summary });
                            }
                        } else if matches!(stype, "code_execution_call" | "code_execution_result") {
                            if let Some(formatted) = format_interaction_code_step(stype, step_obj) {
                                partial_text.push_str(&formatted);
                                on_event(FfiStreamEvent::TextDelta { text: formatted });
                            }
                        } else if matches!(
                            stype,
                            "google_search_result" | "google_maps_result" | "url_context_result"
                        ) {
                            let mut cits = Vec::new();
                            collect_citations_from_step(step_obj, &mut seen_citations, &mut cits);
                            if !cits.is_empty() {
                                on_event(FfiStreamEvent::Grounding { citations: cits });
                            }
                        } else if let Some(items) =
                            step_obj.get("content").and_then(Value::as_array)
                        {
                            for item in items {
                                if let Some(t) = item.get("text").and_then(Value::as_str) {
                                    if !t.is_empty() {
                                        partial_text.push_str(t);
                                        on_event(FfiStreamEvent::TextDelta { text: t.to_owned() });
                                    }
                                }
                            }
                            let mut cits = Vec::new();
                            collect_citations_from_step(step_obj, &mut seen_citations, &mut cits);
                            if !cits.is_empty() {
                                on_event(FfiStreamEvent::Grounding { citations: cits });
                            }
                        }
                    }
                }
                "step.delta" | "content.delta" => {
                    let idx = val.get("index").and_then(Value::as_i64).unwrap_or(0);
                    if let Some(delta) = val.get("delta").and_then(Value::as_object) {
                        let dtype = delta.get("type").and_then(Value::as_str).unwrap_or("");
                        match dtype {
                            "text" => {
                                if let Some(t) = delta.get("text").and_then(Value::as_str) {
                                    if !t.is_empty() {
                                        partial_text.push_str(t);
                                        on_event(FfiStreamEvent::TextDelta { text: t.to_owned() });
                                    }
                                }
                            }
                            "thought_summary" | "thought" => {
                                let t = delta
                                    .get("content")
                                    .and_then(|c| c.get("text"))
                                    .or_else(|| delta.get("text"))
                                    .or_else(|| delta.get("summary"))
                                    .and_then(Value::as_str)
                                    .unwrap_or_default();
                                if !t.is_empty() {
                                    on_event(FfiStreamEvent::ThoughtDelta { text: t.to_owned() });
                                }
                            }
                            "code_execution_call" | "code_execution_result" => {
                                if let Some(formatted) = format_interaction_code_step(dtype, delta)
                                {
                                    partial_text.push_str(&formatted);
                                    on_event(FfiStreamEvent::TextDelta { text: formatted });
                                }
                            }
                            "arguments_delta" => {
                                if let Some(chunk) = delta.get("arguments").and_then(Value::as_str)
                                {
                                    if let Some(entry) = pending_calls.get_mut(&idx) {
                                        entry.1.push_str(chunk);
                                    }
                                }
                            }
                            "function_call" => {
                                if let Some(name) = delta
                                    .get("name")
                                    .and_then(Value::as_str)
                                    .filter(|s| !s.trim().is_empty())
                                {
                                    let args_json = delta
                                        .get("arguments")
                                        .map(value_to_args_string)
                                        .unwrap_or_else(|| "{}".to_owned());
                                    pending_calls.remove(&idx);
                                    on_event(FfiStreamEvent::Call {
                                        name: name.to_owned(),
                                        args_json,
                                    });
                                }
                            }
                            _ => {}
                        }
                        if let Some(anns) = delta.get("annotations").and_then(Value::as_array) {
                            let mut cits = Vec::new();
                            collect_citations_from_annotations(
                                anns,
                                &mut seen_citations,
                                &mut cits,
                            );
                            if !cits.is_empty() {
                                on_event(FfiStreamEvent::Grounding { citations: cits });
                            }
                        }
                    }
                }
                "step.stop" | "content.stop" => {
                    let idx = val.get("index").and_then(Value::as_i64).unwrap_or(0);
                    if let Some(step_obj) = val
                        .get("step")
                        .or_else(|| val.get("content"))
                        .and_then(Value::as_object)
                    {
                        let mut cits = Vec::new();
                        collect_citations_from_step(step_obj, &mut seen_citations, &mut cits);
                        if !cits.is_empty() {
                            on_event(FfiStreamEvent::Grounding { citations: cits });
                        }
                    }
                    if let Some((name, args)) = pending_calls.remove(&idx) {
                        if !name.trim().is_empty() {
                            let args_json = if args.trim().is_empty() {
                                "{}".to_owned()
                            } else {
                                args
                            };
                            on_event(FfiStreamEvent::Call { name, args_json });
                        }
                    }
                }
                "interaction.status_update" => {
                    if interaction_id.is_none() {
                        if let Some(id) = val
                            .get("interaction_id")
                            .or_else(|| val.get("interaction").and_then(|i| i.get("id")))
                            .and_then(Value::as_str)
                            .filter(|s| !s.is_empty())
                        {
                            interaction_id = Some(id.to_owned());
                            on_event(FfiStreamEvent::InteractionId { id: id.to_owned() });
                        }
                    }
                    let status = val
                        .get("status")
                        .or_else(|| val.get("interaction").and_then(|i| i.get("status")))
                        .and_then(Value::as_str);
                    match status {
                        Some("failed") => {
                            let err_val = extract_interaction_error(&val);
                            let err = CoreError::from_api_error_value(
                                err_val,
                                "interaction failed during streaming",
                            );
                            return Err(err.with_partial_text(partial_text));
                        }
                        Some("cancelled") => {
                            return Err(CoreError::Cancelled { partial_text });
                        }
                        Some(st @ ("incomplete" | "requires_action" | "requires_continuation")) => {
                            terminal_status = Some(st.to_ascii_uppercase());
                        }
                        _ => {}
                    }
                }
                "interaction.cancelled" => {
                    return Err(CoreError::Cancelled { partial_text });
                }
                "error" | "interaction.failed" => {
                    let extracted = extract_interaction_error(&val);
                    let err_val = if extracted.is_null() { &val } else { extracted };
                    let err = CoreError::from_api_error_value(
                        err_val,
                        "interaction error during streaming",
                    );
                    return Err(err.with_partial_text(partial_text));
                }
                "interaction.completed" | "interaction.complete" | "interaction.incomplete" => {
                    let interaction = val.get("interaction").unwrap_or(&val);
                    if interaction_id.is_none() {
                        if let Some(id) = interaction
                            .get("id")
                            .and_then(Value::as_str)
                            .filter(|s| !s.is_empty())
                        {
                            interaction_id = Some(id.to_owned());
                            on_event(FfiStreamEvent::InteractionId { id: id.to_owned() });
                        }
                    }
                    let cits = extract_interaction_citations(interaction, &mut seen_citations);
                    if !cits.is_empty() {
                        on_event(FfiStreamEvent::Grounding { citations: cits });
                    }
                    if let Some(usage) = extract_interaction_usage(interaction) {
                        on_event(FfiStreamEvent::Usage { usage });
                    }
                    flush_pending_calls(
                        &mut pending_calls,
                        cancel,
                        &mut partial_text,
                        &mut on_event,
                    )?;
                    if !finished {
                        finished = true;
                        let default_reason = if ev_type == "interaction.incomplete" {
                            "INCOMPLETE"
                        } else {
                            "STOP"
                        };
                        let reason = interaction
                            .get("status")
                            .and_then(Value::as_str)
                            .map(str::trim)
                            .filter(|s| !s.is_empty())
                            .unwrap_or(default_reason)
                            .to_ascii_uppercase();
                        on_event(FfiStreamEvent::Finished { reason });
                    }
                }
                _ => {
                    if ev_type.is_empty() {
                        let err_val = extract_interaction_error(&val);
                        if !err_val.is_null() {
                            let err = CoreError::from_api_error_value(
                                err_val,
                                "interaction error during streaming",
                            );
                            return Err(err.with_partial_text(partial_text));
                        }
                    }
                }
            }
        }
    }
    let truncated_frame = parser.has_incomplete_frame();
    let _ = parser.finish()?;
    if !finished && terminal_status.is_none() && truncated_frame {
        return Err(CoreError::Network {
            detail: "Interactions SSE stream ended with an incomplete event".to_owned(),
        });
    }
    flush_pending_calls(&mut pending_calls, cancel, &mut partial_text, &mut on_event)?;
    if !finished {
        let default_reason = if saw_done { "STOP" } else { "INCOMPLETE" };
        on_event(FfiStreamEvent::Finished {
            reason: terminal_status.unwrap_or_else(|| default_reason.to_owned()),
        });
    }
    Ok(())
}

fn flush_pending_calls<F: FnMut(FfiStreamEvent)>(
    pending_calls: &mut BTreeMap<i64, (String, String)>,
    cancel: &Arc<CancelToken>,
    partial_text: &mut String,
    on_event: &mut F,
) -> CoreResult<()> {
    for (_, (name, args)) in std::mem::take(pending_calls) {
        if cancel.is_cancelled() {
            return Err(CoreError::Cancelled {
                partial_text: std::mem::take(partial_text),
            });
        }
        if name.trim().is_empty() {
            continue;
        }
        let args_json = if args.trim().is_empty() {
            "{}".to_owned()
        } else {
            args
        };
        on_event(FfiStreamEvent::Call { name, args_json });
    }
    Ok(())
}

/// Single foreground hop cap per `aistudio.google.com/docs/long-decode` (Dec 2026):
/// `gemini-4-carbon` and deprecated alias `gemini-4-argon` cap non-streaming hops at 32,768
/// tokens; streaming and all other models (`gemini-4-neon`, `gemini-4-hydrogen`, etc.) use
/// 65,536 tokens. Requests exceeding the cap enable `background: true` (with `store: true`).
fn foreground_hop_token_limit(model: &str, stream: bool) -> i32 {
    if !stream {
        let id = strip_model_prefix(model).to_ascii_lowercase();
        if id == "gemini-4-carbon"
            || id.starts_with("gemini-4-carbon-")
            || id == "gemini-4-argon"
            || id.starts_with("gemini-4-argon-")
        {
            return 32_768;
        }
    }
    65_536
}

fn build_interaction_body(req: &FfiGenerateRequest, stream: bool) -> CoreResult<Value> {
    let mut root = Map::new();
    root.insert(
        "model".to_owned(),
        Value::String(require_model_id(&req.model)?.to_owned()),
    );
    if stream {
        root.insert("stream".to_owned(), Value::Bool(true));
    }
    root.insert("store".to_owned(), Value::Bool(true));

    let slice: &[FfiContent] = if let Some(prev) = req
        .previous_interaction_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        root.insert(
            "previous_interaction_id".to_owned(),
            Value::String(prev.to_owned()),
        );
        req.contents.last().map(std::slice::from_ref).unwrap_or(&[])
    } else {
        &req.contents
    };

    let item_resolution = if supports_per_part_media_resolution(&req.model) {
        req.settings.media_resolution
    } else {
        FfiMediaResolution::Unspecified
    };
    let mut steps = Vec::new();
    for content in slice {
        steps.extend(content_to_interaction_steps(content, item_resolution));
    }
    root.insert("input".to_owned(), Value::Array(steps));

    // Tools, system_instruction, and generation_config are interaction-scoped (re-sent every turn).
    if let Some(sys) = req
        .system_instruction
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        root.insert(
            "system_instruction".to_owned(),
            Value::String(sys.to_owned()),
        );
    }

    let mut gen_cfg = Map::new();
    if let Some(t) = req.settings.temperature {
        let num = serde_json::Number::from_f64(t).ok_or_else(|| CoreError::BadRequest {
            detail: "temperature must be a finite number".to_owned(),
        })?;
        gen_cfg.insert("temperature".to_owned(), Value::Number(num));
    }
    if let Some(p) = req.settings.top_p {
        let num = serde_json::Number::from_f64(p).ok_or_else(|| CoreError::BadRequest {
            detail: "topP must be a finite number".to_owned(),
        })?;
        gen_cfg.insert("top_p".to_owned(), Value::Number(num));
    }
    if let Some(max) = req.settings.max_output_tokens {
        if !rejects_max_output_tokens(&req.model) {
            gen_cfg.insert("max_output_tokens".to_owned(), Value::from(max));
            if max > foreground_hop_token_limit(&req.model, stream) {
                // Exceeding the single foreground hop cap requires `background: true` (with
                // `store: true`, set above) so the server continues hops automatically.
                root.insert("background".to_owned(), Value::Bool(true));
            }
        }
    }
    if !req.settings.stop_sequences.is_empty() {
        gen_cfg.insert(
            "stop_sequences".to_owned(),
            json!(req.settings.stop_sequences),
        );
    }
    if let Some(ref tc) = req.settings.thinking {
        if let Some(lvl) = tc.level {
            let norm = normalize_thinking_level(&req.model, lvl);
            gen_cfg.insert(
                "thinking_level".to_owned(),
                Value::String(thinking_level_to_lower(norm).to_owned()),
            );
        }
        let summaries = if tc.include_thoughts { "auto" } else { "none" };
        gen_cfg.insert("thinking_summaries".to_owned(), json!(summaries));
    }
    if !gen_cfg.is_empty() {
        root.insert("generation_config".to_owned(), Value::Object(gen_cfg));
    }

    // Interactions API May 2026 breaking change (effective 2026-06-08): top-level
    // `response_mime_type` is removed; use polymorphic `TextResponseFormat`.
    let resp_mime = req
        .settings
        .response_mime_type
        .as_deref()
        .map(str::trim)
        .filter(|m| !m.is_empty());
    let resp_schema = match req
        .settings
        .response_schema_json
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        Some(trimmed) => {
            let parsed: Value =
                serde_json::from_str(trimmed).map_err(|e| CoreError::BadRequest {
                    detail: format!("invalid responseSchemaJson: {e}"),
                })?;
            Some(parsed)
        }
        None => None,
    };
    if resp_mime.is_some() || resp_schema.is_some() {
        let mut fmt = Map::new();
        fmt.insert("type".to_owned(), Value::String("text".to_owned()));
        if let Some(mime) = resp_mime {
            fmt.insert("mime_type".to_owned(), Value::String(mime.to_owned()));
        } else {
            fmt.insert(
                "mime_type".to_owned(),
                Value::String("application/json".to_owned()),
            );
        }
        if let Some(schema) = resp_schema {
            fmt.insert("schema".to_owned(), schema);
        }
        root.insert("response_format".to_owned(), Value::Object(fmt));
    }

    let mut safety: Vec<(&'static str, &'static str)> = Vec::new();
    for setting in &req.settings.safety {
        if let Some((cat, threshold)) = map_interaction_safety_setting(setting) {
            if let Some(existing) = safety.iter_mut().find(|(c, _)| *c == cat) {
                existing.1 = threshold;
            } else {
                safety.push((cat, threshold));
            }
        }
    }
    if !safety.is_empty() {
        let arr: Vec<Value> = safety
            .into_iter()
            .map(|(cat, threshold)| json!({ "type": cat, "threshold": threshold }))
            .collect();
        root.insert("safety_settings".to_owned(), Value::Array(arr));
    }

    let tools = build_interaction_tools(&req.tools)?;
    if !tools.is_empty() {
        root.insert("tools".to_owned(), Value::Array(tools));
    }

    Ok(Value::Object(root))
}

fn map_interaction_safety_setting(s: &FfiSafetySetting) -> Option<(&'static str, &'static str)> {
    let raw_cat = s.category.trim().to_ascii_lowercase();
    let cat = match raw_cat.strip_prefix("harm_category_").unwrap_or(&raw_cat) {
        "harassment" => "harassment",
        "hate_speech" => "hate_speech",
        "sexually_explicit" => "sexually_explicit",
        "dangerous_content" => "dangerous_content",
        "jailbreak" => "jailbreak",
        _ => return None,
    };
    let raw_thr = s.threshold.trim().to_ascii_lowercase();
    let threshold = match raw_thr.as_str() {
        "block_low_and_above" => "block_low_and_above",
        "block_medium_and_above" => "block_medium_and_above",
        "block_only_high" => "block_only_high",
        "off" | "block_none" => "off",
        _ => return None,
    };
    Some((cat, threshold))
}

fn media_resolution_for_interaction(kind: &str, res: FfiMediaResolution) -> Option<&'static str> {
    if kind == "audio" {
        return None;
    }
    match res {
        FfiMediaResolution::Unspecified => None,
        FfiMediaResolution::Low => Some("low"),
        FfiMediaResolution::Medium => Some("medium"),
        FfiMediaResolution::UltraHigh if kind == "image" => Some("ultra_high"),
        FfiMediaResolution::High | FfiMediaResolution::UltraHigh => Some("high"),
    }
}

fn content_to_interaction_steps(
    content: &FfiContent,
    item_resolution: FfiMediaResolution,
) -> Vec<Value> {
    let mut steps = Vec::new();
    let mut items = Vec::new();
    let is_model = content.role == "model";

    for part in &content.parts {
        match part {
            FfiPart::Text {
                text,
                is_thought,
                thought_signature,
            } => {
                if *is_thought {
                    flush_step(&mut steps, &mut items, is_model);
                    let mut st = Map::new();
                    st.insert("type".to_owned(), json!("thought"));
                    if !text.is_empty() {
                        st.insert(
                            "summary".to_owned(),
                            json!([{ "type": "text", "text": text }]),
                        );
                    }
                    if let Some(sig) = thought_signature {
                        st.insert("signature".to_owned(), json!(sig));
                    }
                    steps.push(Value::Object(st));
                } else {
                    let mut item = Map::new();
                    item.insert("type".to_owned(), json!("text"));
                    item.insert("text".to_owned(), json!(text));
                    if let Some(sig) = thought_signature {
                        item.insert("signature".to_owned(), json!(sig));
                    }
                    items.push(Value::Object(item));
                }
            }
            FfiPart::InlineData { mime_type, base64 } => {
                let kind = media_kind_for_mime(mime_type);
                let mut item = Map::new();
                item.insert("type".to_owned(), json!(kind));
                item.insert("mime_type".to_owned(), json!(mime_type));
                item.insert("data".to_owned(), json!(base64));
                if let Some(res) = media_resolution_for_interaction(kind, item_resolution) {
                    item.insert("resolution".to_owned(), json!(res));
                }
                items.push(Value::Object(item));
            }
            FfiPart::FileData {
                mime_type,
                file_uri,
            } => {
                let kind = media_kind_for_mime(mime_type);
                let mut item = Map::new();
                item.insert("type".to_owned(), json!(kind));
                item.insert("mime_type".to_owned(), json!(mime_type));
                item.insert("uri".to_owned(), json!(file_uri));
                if let Some(res) = media_resolution_for_interaction(kind, item_resolution) {
                    item.insert("resolution".to_owned(), json!(res));
                }
                items.push(Value::Object(item));
            }
            FfiPart::FunctionCall { name, args_json } => {
                flush_step(&mut steps, &mut items, is_model);
                let args: Value =
                    serde_json::from_str(args_json).unwrap_or_else(|_| Value::Object(Map::new()));
                steps.push(json!({
                    "type": "function_call",
                    "name": name,
                    "arguments": args,
                }));
            }
            FfiPart::FunctionResponse {
                name,
                response_json,
            } => {
                flush_step(&mut steps, &mut items, is_model);
                let text = if response_json.trim().is_empty() {
                    "{}"
                } else {
                    response_json.as_str()
                };
                steps.push(json!({
                    "type": "function_result",
                    "name": name,
                    "result": [{"type": "text", "text": text}],
                }));
            }
        }
    }
    flush_step(&mut steps, &mut items, is_model);
    steps
}

fn flush_step(steps: &mut Vec<Value>, items: &mut Vec<Value>, is_model: bool) {
    if !items.is_empty() {
        let taken = std::mem::take(items);
        let stype = if is_model {
            "model_output"
        } else {
            "user_input"
        };
        steps.push(json!({ "type": stype, "content": taken }));
    }
}

fn media_kind_for_mime(mime: &str) -> &'static str {
    let lower = mime.trim().to_ascii_lowercase();
    if lower.starts_with("image/") {
        "image"
    } else if lower.starts_with("audio/") {
        "audio"
    } else if lower.starts_with("video/") {
        "video"
    } else {
        "document"
    }
}

fn build_interaction_tools(tools: &crate::types::FfiToolsConfig) -> CoreResult<Vec<Value>> {
    let mut out = Vec::new();
    if tools.google_search {
        out.push(json!({ "type": "google_search" }));
    }
    if tools.google_maps {
        out.push(json!({ "type": "google_maps" }));
    }
    if tools.url_context {
        out.push(json!({ "type": "url_context" }));
    }
    if tools.code_execution {
        out.push(json!({ "type": "code_execution" }));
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
                for item in arr {
                    out.push(wrap_function_tool(item));
                }
            }
            Value::Object(mut obj) => {
                if let Some(Value::Array(arr)) = obj.remove("functionDeclarations") {
                    for item in arr {
                        out.push(wrap_function_tool(item));
                    }
                } else {
                    out.push(wrap_function_tool(Value::Object(obj)));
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

fn wrap_function_tool(mut val: Value) -> Value {
    if let Some(obj) = val.as_object_mut() {
        obj.entry("type".to_owned())
            .or_insert_with(|| json!("function"));
    }
    val
}

fn parse_interaction_result(val: &Value) -> CoreResult<FfiGenerateResult> {
    let status = val.get("status").and_then(Value::as_str);
    if status == Some("cancelled") {
        return Err(CoreError::Cancelled {
            partial_text: String::new(),
        });
    }
    let err_val = extract_interaction_error(val);
    if status == Some("failed") || !err_val.is_null() {
        return Err(CoreError::from_api_error_value(
            err_val,
            "interaction failed",
        ));
    }

    let interaction_id = val
        .get("id")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);
    let mut model_parts = Vec::new();
    let mut seen = HashSet::new();
    let citations = extract_interaction_citations(val, &mut seen);

    if let Some(steps) = val
        .get("steps")
        .or_else(|| val.get("outputs"))
        .and_then(Value::as_array)
    {
        for step in steps {
            let Some(obj) = step.as_object() else {
                continue;
            };
            let stype = obj.get("type").and_then(Value::as_str).unwrap_or("");
            match stype {
                "user_input" | "function_result" => {}
                "thought" => {
                    let text = extract_thought_summary(obj).unwrap_or_default();
                    let sig = obj
                        .get("signature")
                        .and_then(Value::as_str)
                        .map(ToOwned::to_owned);
                    if !text.is_empty() || sig.is_some() {
                        model_parts.push(FfiPart::Text {
                            text,
                            is_thought: true,
                            thought_signature: sig,
                        });
                    }
                }
                "code_execution_call" | "code_execution_result" => {
                    if let Some(formatted) = format_interaction_code_step(stype, obj) {
                        model_parts.push(FfiPart::Text {
                            text: formatted,
                            is_thought: false,
                            thought_signature: obj
                                .get("signature")
                                .and_then(Value::as_str)
                                .map(ToOwned::to_owned),
                        });
                    }
                }
                "function_call" => {
                    if let Some(name) = obj
                        .get("name")
                        .and_then(Value::as_str)
                        .filter(|s| !s.trim().is_empty())
                    {
                        let args_json = obj
                            .get("arguments")
                            .map(value_to_args_string)
                            .unwrap_or_else(|| "{}".to_owned());
                        model_parts.push(FfiPart::FunctionCall {
                            name: name.to_owned(),
                            args_json,
                        });
                    }
                }
                "model_output" => {
                    if let Some(items) = obj.get("content").and_then(Value::as_array) {
                        for item in items {
                            if let Some(p) = parse_interaction_content_item(item) {
                                model_parts.push(p);
                            }
                        }
                    }
                }
                "text" => {
                    if let Some(t) = obj.get("text").and_then(Value::as_str) {
                        model_parts.push(FfiPart::Text {
                            text: t.to_owned(),
                            is_thought: false,
                            thought_signature: obj
                                .get("signature")
                                .and_then(Value::as_str)
                                .map(ToOwned::to_owned),
                        });
                    }
                }
                _ => {
                    if let Some(p) = parse_interaction_content_item(step) {
                        model_parts.push(p);
                    }
                }
            }
        }
    }

    let contents = if model_parts.is_empty() {
        Vec::new()
    } else {
        vec![FfiContent {
            role: "model".to_owned(),
            parts: model_parts,
        }]
    };

    Ok(FfiGenerateResult {
        contents,
        usage: extract_interaction_usage(val),
        citations,
        interaction_id,
    })
}

fn parse_interaction_content_item(item: &Value) -> Option<FfiPart> {
    let obj = item.as_object()?;
    match obj.get("type").and_then(Value::as_str)? {
        "text" => Some(FfiPart::Text {
            text: obj.get("text")?.as_str()?.to_owned(),
            is_thought: false,
            thought_signature: obj
                .get("signature")
                .and_then(Value::as_str)
                .map(ToOwned::to_owned),
        }),
        "image" | "audio" | "video" | "document" => {
            let mime_type = obj
                .get("mime_type")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("application/octet-stream")
                .to_owned();
            if let Some(data) = obj
                .get("data")
                .and_then(Value::as_str)
                .filter(|s| !s.trim().is_empty())
            {
                Some(FfiPart::InlineData {
                    mime_type,
                    base64: data.to_owned(),
                })
            } else {
                obj.get("uri")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(|u| FfiPart::FileData {
                        mime_type,
                        file_uri: u.to_owned(),
                    })
            }
        }
        _ => None,
    }
}

fn extract_interaction_usage(val: &Value) -> Option<FfiUsageInfo> {
    let u = val.get("usage")?.as_object()?;
    let read = |k: &str| {
        u.get(k)
            .and_then(Value::as_i64)
            .and_then(|n| i32::try_from(n.max(0)).ok())
            .unwrap_or(0)
    };
    Some(FfiUsageInfo {
        prompt_tokens: read("total_input_tokens"),
        output_tokens: read("total_output_tokens"),
        thought_tokens: read("total_thought_tokens"),
        total_tokens: read("total_tokens"),
    })
}

fn extract_thought_summary(obj: &Map<String, Value>) -> Option<String> {
    if let Some(summary) = obj.get("summary") {
        match summary {
            Value::Array(items) => {
                let mut joined = String::new();
                for item in items {
                    if let Some(t) = item.get("text").and_then(Value::as_str) {
                        if !t.is_empty() {
                            joined.push_str(t);
                        }
                    }
                }
                if !joined.is_empty() {
                    return Some(joined);
                }
            }
            Value::String(s) if !s.is_empty() => return Some(s.clone()),
            _ => {}
        }
    }
    if let Some(items) = obj.get("content").and_then(Value::as_array) {
        let mut joined = String::new();
        for item in items {
            if let Some(t) = item.get("text").and_then(Value::as_str) {
                if !t.is_empty() {
                    joined.push_str(t);
                }
            }
        }
        if !joined.is_empty() {
            return Some(joined);
        }
    }
    obj.get("text")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned)
}

fn format_interaction_code_step(stype: &str, obj: &Map<String, Value>) -> Option<String> {
    match stype {
        "code_execution_call" => {
            let args = obj.get("arguments").and_then(Value::as_object)?;
            let code = args
                .get("code")
                .and_then(Value::as_str)
                .filter(|s| !s.trim().is_empty())?;
            let lang = args
                .get("language")
                .and_then(Value::as_str)
                .filter(|s| !s.trim().is_empty())
                .unwrap_or("python");
            Some(format_fenced_code(lang, code))
        }
        "code_execution_result" => {
            let result = obj
                .get("result")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())?;
            let is_error = obj
                .get("is_error")
                .and_then(Value::as_bool)
                .unwrap_or(false);
            let label = if is_error { "text" } else { "output" };
            Some(format_fenced_code(label, result))
        }
        _ => None,
    }
}

fn push_citation(
    kind: &str,
    uri: &str,
    title: Option<&str>,
    seen: &mut HashSet<String>,
    out: &mut Vec<FfiCitation>,
) {
    if uri.is_empty() || !seen.insert(uri.to_owned()) {
        return;
    }
    out.push(FfiCitation {
        title: title.filter(|s| !s.is_empty()).map(ToOwned::to_owned),
        uri: uri.to_owned(),
        kind: kind.to_owned(),
    });
}

fn collect_citations_from_annotations(
    annotations: &[Value],
    seen: &mut HashSet<String>,
    out: &mut Vec<FfiCitation>,
) {
    for ann in annotations {
        let atype = ann.get("type").and_then(Value::as_str).unwrap_or("");
        let kind = match atype {
            "place_citation" => "maps",
            "url_citation" | "" => "search",
            _ => continue,
        };
        let uri = ann
            .get("url")
            .or_else(|| ann.get("uri"))
            .or_else(|| ann.get("source"))
            .and_then(Value::as_str)
            .unwrap_or_default();
        let title = if kind == "maps" {
            ann.get("name").or_else(|| ann.get("title"))
        } else {
            ann.get("title").or_else(|| ann.get("name"))
        }
        .and_then(Value::as_str);
        push_citation(kind, uri, title, seen, out);
    }
}

fn collect_citations_from_result_items(
    kind: &str,
    items: &[Value],
    seen: &mut HashSet<String>,
    out: &mut Vec<FfiCitation>,
) {
    for item in items {
        let uri = item
            .get("url")
            .or_else(|| item.get("uri"))
            .or_else(|| item.get("retrieved_url"))
            .and_then(Value::as_str)
            .unwrap_or_default();
        let title = item
            .get("title")
            .or_else(|| item.get("name"))
            .and_then(Value::as_str);
        push_citation(kind, uri, title, seen, out);
    }
}

fn collect_citations_from_step(
    obj: &Map<String, Value>,
    seen: &mut HashSet<String>,
    out: &mut Vec<FfiCitation>,
) {
    if let Some(anns) = obj.get("annotations").and_then(Value::as_array) {
        collect_citations_from_annotations(anns, seen, out);
    }
    if let Some(items) = obj.get("content").and_then(Value::as_array) {
        for item in items {
            if let Some(anns) = item.get("annotations").and_then(Value::as_array) {
                collect_citations_from_annotations(anns, seen, out);
            }
        }
    }
    let kind = match obj.get("type").and_then(Value::as_str).unwrap_or("") {
        "google_search_result" => "search",
        "google_maps_result" => "maps",
        "url_context_result" => "url",
        _ => return,
    };
    if let Some(res) = obj.get("result") {
        if let Some(arr) = res.as_array() {
            collect_citations_from_result_items(kind, arr, seen, out);
        } else if let Some(places) = res.get("places").and_then(Value::as_array) {
            collect_citations_from_result_items(kind, places, seen, out);
        } else if res.is_object() {
            collect_citations_from_result_items(kind, std::slice::from_ref(res), seen, out);
        }
    }
    if let Some(arr) = obj.get("results").and_then(Value::as_array) {
        collect_citations_from_result_items(kind, arr, seen, out);
    }
}

fn extract_interaction_citations(val: &Value, seen: &mut HashSet<String>) -> Vec<FfiCitation> {
    let mut out = Vec::new();
    let Some(steps) = val
        .get("steps")
        .or_else(|| val.get("outputs"))
        .and_then(Value::as_array)
    else {
        return out;
    };
    for step in steps {
        if let Some(obj) = step.as_object() {
            collect_citations_from_step(obj, seen, &mut out);
        }
    }
    out
}

fn is_empty_call_args(val: &Value) -> bool {
    match val {
        Value::Null => true,
        Value::Object(map) => map.is_empty(),
        Value::String(s) => s.trim().is_empty(),
        _ => false,
    }
}

fn value_to_args_string(val: &Value) -> String {
    match val {
        Value::Null => "{}".to_owned(),
        Value::String(s) => s.clone(),
        other => serde_json::to_string(other).unwrap_or_else(|_| "{}".to_owned()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::gemini::tests::{auth, mock_gemini};
    use wiremock::matchers::{method, path, query_param};
    use wiremock::{Mock, MockServer, ResponseTemplate};

    #[tokio::test]
    async fn interactions_stateful_background_polling() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());

        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "id": "int_42",
                "status": "in_progress"
            })))
            .mount(&server)
            .await;

        Mock::given(method("GET"))
            .and(path("/v1beta/interactions/int_42"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "id": "int_42",
                "status": "completed",
                "usage": {"total_input_tokens": 4, "total_output_tokens": 6, "total_thought_tokens": 2, "total_tokens": 12},
                "steps": [
                    {"type": "user_input", "content": [{"type": "text", "text": "Hi"}]},
                    {"type": "thought", "summary": "ok", "signature": "sig"},
                    {"type": "google_search_result", "result": [{"title": "Ref", "url": "https://r.example"}]},
                    {"type": "model_output", "content": [{"type": "text", "text": "Hello Phil!"}]}
                ]
            })))
            .mount(&server)
            .await;

        let req = FfiGenerateRequest {
            model: "models/gemini-3.8-flash".to_owned(),
            use_interactions_api: true,
            previous_interaction_id: Some("int_41".to_owned()),
            contents: vec![FfiContent {
                role: "user".to_owned(),
                parts: vec![FfiPart::Text {
                    text: "What is my name?".to_owned(),
                    is_thought: false,
                    thought_signature: None,
                }],
            }],
            ..Default::default()
        };
        let res = client.generate(&auth(), &req).await.unwrap();
        assert_eq!(res.interaction_id.as_deref(), Some("int_42"));
        assert_eq!(res.citations.len(), 1);
        assert_eq!(res.usage.unwrap().thought_tokens, 2);
        assert_eq!(res.contents[0].parts.len(), 2);
    }

    #[tokio::test]
    async fn interactions_streaming_steps_and_function_call() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let sse = concat!(
            "event: interaction.created\ndata: {\"event_type\":\"interaction.created\",\"interaction\":{\"id\":\"\"}}\n\n",
            "event: interaction.created\ndata: {\"event_type\":\"interaction.created\",\"interaction\":{\"id\":\"int_99\"}}\n\n",
            "event: step.start\ndata: {\"event_type\":\"step.start\",\"index\":0,\"step\":{\"type\":\"thought\"}}\n\n",
            "event: step.delta\ndata: {\"event_type\":\"step.delta\",\"index\":0,\"delta\":{\"type\":\"thought_summary\",\"text\":\"plan\"}}\n\n",
            "event: step.stop\ndata: {\"event_type\":\"step.stop\",\"index\":0}\n\n",
            "event: step.start\ndata: {\"event_type\":\"step.start\",\"index\":1,\"step\":{\"type\":\"function_call\",\"name\":\"weather\",\"arguments\":{}}}\n\n",
            "event: step.delta\ndata: {\"event_type\":\"step.delta\",\"index\":1,\"delta\":{\"type\":\"arguments_delta\",\"arguments\":\"{\\\"city\\\":\"}}\n\n",
            "event: step.delta\ndata: {\"event_type\":\"step.delta\",\"index\":1,\"delta\":{\"type\":\"arguments_delta\",\"arguments\":\"\\\"Aceh\\\"}\"}}\n\n",
            "event: step.stop\ndata: {\"event_type\":\"step.stop\",\"index\":1}\n\n",
            "event: step.start\ndata: {\"event_type\":\"step.start\",\"index\":9,\"step\":{\"type\":\"function_call\",\"name\":\"\"}}\n\n",
            "event: step.stop\ndata: {\"event_type\":\"step.stop\",\"index\":9}\n\n",
            "event: step.start\ndata: {\"event_type\":\"step.start\",\"index\":2,\"step\":{\"type\":\"model_output\"}}\n\n",
            "event: step.delta\ndata: {\"event_type\":\"step.delta\",\"index\":2,\"delta\":{\"type\":\"text\",\"text\":\"Done\",\"annotations\":[{\"type\":\"url_citation\",\"url\":\"https://aceh.example\",\"title\":\"Aceh\"},{\"type\":\"place_citation\",\"url\":\"https://maps.example/1\",\"name\":\"Banda\"}]}}\n\n",
            "event: interaction.completed\ndata: {\"event_type\":\"interaction.completed\",\"interaction\":{\"id\":\"int_99\",\"status\":\"completed\",\"usage\":{\"total_input_tokens\":1,\"total_output_tokens\":2,\"total_thought_tokens\":1,\"total_tokens\":4}}}\n\n"
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .and(query_param("alt", "sse"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .mount(&server)
            .await;

        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            use_interactions_api: true,
            ..Default::default()
        };
        let mut events = Vec::new();
        client
            .stream_generate(&auth(), &req, &CancelToken::new(), |e| events.push(e))
            .await
            .unwrap();
        let ids: Vec<_> = events
            .iter()
            .filter_map(|e| match e {
                FfiStreamEvent::InteractionId { id } => Some(id.as_str()),
                _ => None,
            })
            .collect();
        assert_eq!(ids, vec!["int_99"]);
        assert!(events
            .iter()
            .any(|e| matches!(e, FfiStreamEvent::ThoughtDelta { text } if text == "plan")));
        let calls: Vec<_> = events
            .iter()
            .filter_map(|e| match e {
                FfiStreamEvent::Call { name, args_json } => {
                    Some((name.as_str(), args_json.as_str()))
                }
                _ => None,
            })
            .collect();
        assert_eq!(calls, vec![("weather", "{\"city\":\"Aceh\"}")]);
        let has_url_cit = events.iter().any(|e| match e {
            FfiStreamEvent::Grounding { citations } => {
                citations.iter().any(|c| c.kind == "search")
                    && citations.iter().any(|c| c.kind == "maps")
            }
            _ => false,
        });
        assert!(has_url_cit);
        assert!(events
            .iter()
            .any(|e| matches!(e, FfiStreamEvent::TextDelta { text } if text == "Done")));
        assert!(events
            .iter()
            .any(|e| matches!(e, FfiStreamEvent::Finished { .. })));
    }

    #[test]
    fn build_interaction_tools_unwraps_function_declarations() {
        let tools = crate::types::FfiToolsConfig {
            function_declarations_json: Some(
                r#"{"functionDeclarations":[{"name":"get_weather","description":"Weather"}]}"#
                    .to_owned(),
            ),
            ..Default::default()
        };
        let built = build_interaction_tools(&tools).unwrap();
        assert_eq!(built.len(), 1);
        assert_eq!(built[0]["type"], "function");
        assert_eq!(built[0]["name"], "get_weather");
    }

    #[test]
    fn build_interaction_body_maps_safety_settings() {
        let mut req = FfiGenerateRequest {
            model: "gemini-4-hydrogen".to_owned(),
            use_interactions_api: true,
            ..Default::default()
        };
        req.settings.safety = vec![
            FfiSafetySetting {
                category: "HARM_CATEGORY_HATE_SPEECH".to_owned(),
                threshold: "BLOCK_LOW_AND_ABOVE".to_owned(),
            },
            FfiSafetySetting {
                category: "HARM_CATEGORY_HARASSMENT".to_owned(),
                threshold: "BLOCK_NONE".to_owned(),
            },
            FfiSafetySetting {
                category: "HARM_CATEGORY_UNSPECIFIED".to_owned(),
                threshold: "OFF".to_owned(),
            },
            FfiSafetySetting {
                category: "jailbreak".to_owned(),
                threshold: "BLOCK_ONLY_HIGH".to_owned(),
            },
            FfiSafetySetting {
                category: "hate_speech".to_owned(),
                threshold: "BLOCK_MEDIUM_AND_ABOVE".to_owned(),
            },
        ];
        req.settings.media_resolution = FfiMediaResolution::UltraHigh;
        req.contents = vec![FfiContent {
            role: "user".to_owned(),
            parts: vec![
                FfiPart::InlineData {
                    mime_type: "image/png".to_owned(),
                    base64: "AA==".to_owned(),
                },
                FfiPart::FileData {
                    mime_type: "video/mp4".to_owned(),
                    file_uri: "https://example.com/v.mp4".to_owned(),
                },
                FfiPart::FileData {
                    mime_type: "audio/mpeg".to_owned(),
                    file_uri: "https://example.com/a.mp3".to_owned(),
                },
            ],
        }];
        let body = build_interaction_body(&req, false).unwrap();
        assert_eq!(
            body["safety_settings"],
            json!([
                { "type": "hate_speech", "threshold": "block_medium_and_above" },
                { "type": "harassment", "threshold": "off" },
                { "type": "jailbreak", "threshold": "block_only_high" },
            ])
        );
        let items = &body["input"][0]["content"];
        assert_eq!(items[0]["resolution"], "ultra_high");
        assert_eq!(items[1]["resolution"], "high");
        assert!(items[2].get("resolution").is_none());

        req.model = "gemini-2.5-flash".to_owned();
        let body25 = build_interaction_body(&req, false).unwrap();
        let item0 = &body25["input"][0]["content"][0];
        assert!(item0.get("resolution").is_none());

        // Background failed interaction with `errors` array maps string code cleanly.
        let failed = json!({
            "id": "int_fail",
            "status": "failed",
            "errors": [{"code": "safety", "message": "Input blocked: policy"}]
        });
        assert!(matches!(
            parse_interaction_result(&failed),
            Err(CoreError::BadRequest { detail }) if detail.contains("safety")
        ));

        let cancelled = json!({ "id": "int_can", "status": "cancelled" });
        assert!(matches!(
            parse_interaction_result(&cancelled),
            Err(CoreError::Cancelled { partial_text }) if partial_text.is_empty()
        ));

        let nested_failed = json!({
            "event_type": "interaction.status_update",
            "interaction": {
                "status": "failed",
                "error": { "code": "rate_limit_exceeded", "message": "slow" }
            }
        });
        assert!(matches!(
            CoreError::from_api_error_value(extract_interaction_error(&nested_failed), "fb"),
            CoreError::RateLimited { .. }
        ));
    }

    #[tokio::test]
    async fn interactions_stream_surfaces_error_and_cancelled_events() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let sse = concat!(
            "event: step.delta\ndata: {\"event_type\":\"step.delta\",\"index\":0,\"delta\":{\"type\":\"text\",\"text\":\"part\"}}\n\n",
            "event: interaction.status_update\ndata: {\"event_type\":\"interaction.status_update\",\"status\":\"cancelled\"}\n\n"
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .up_to_n_times(1)
            .mount(&server)
            .await;

        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            use_interactions_api: true,
            ..Default::default()
        };
        let err = client
            .stream_generate(&auth(), &req, &CancelToken::new(), |_| {})
            .await
            .unwrap_err();
        assert_eq!(
            err,
            CoreError::Cancelled {
                partial_text: "part".to_owned()
            }
        );

        let err_sse = "event: error\ndata: {\"event_type\":\"error\",\"error\":{\"message\":\"quota hit\"}}\n\n";
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(err_sse),
            )
            .mount(&server)
            .await;
        let err2 = client
            .stream_generate(&auth(), &req, &CancelToken::new(), |_| {})
            .await
            .unwrap_err();
        assert!(matches!(err2, CoreError::Internal { detail } if detail == "quota hit"));

        let mut empty_mime_req = req.clone();
        empty_mime_req.settings.response_mime_type = Some("   ".to_owned());
        let empty_body = build_interaction_body(&empty_mime_req, false).unwrap();
        assert!(empty_body.get("response_mime_type").is_none());
        assert!(empty_body.get("response_format").is_none());

        let mut bad_req = req.clone();
        bad_req.settings.temperature = Some(f64::NAN);
        assert!(matches!(
            build_interaction_body(&bad_req, false),
            Err(CoreError::BadRequest { .. })
        ));

        // 2026 schema: thought summary array, thought_summary content.text delta, and code steps.
        let unary = json!({
            "id": "int_2026",
            "status": "completed",
            "steps": [
                {"type": "thought", "summary": [{"type": "text", "text": "step 1"}, {"type": "text", "text": " step 2"}], "signature": "sig-2026"},
                {"type": "code_execution_call", "arguments": {"language": "python", "code": "print(55)"}},
                {"type": "code_execution_result", "result": "55\n", "is_error": false},
                {"type": "model_output", "content": [{"type": "text", "text": "Answer: 55"}]}
            ]
        });
        let parsed = parse_interaction_result(&unary).unwrap();
        assert!(matches!(
            &parsed.contents[0].parts[0],
            FfiPart::Text { text, is_thought: true, thought_signature: Some(s) }
                if text == "step 1 step 2" && s == "sig-2026"
        ));
        assert!(matches!(
            &parsed.contents[0].parts[1],
            FfiPart::Text { text, .. } if text.contains("```python")
        ));
        assert!(matches!(
            &parsed.contents[0].parts[2],
            FfiPart::Text { text, .. } if text.contains("```output")
        ));

        let delta_sse = "event: step.delta\ndata: {\"event_type\":\"step.delta\",\"index\":0,\"delta\":{\"type\":\"thought_summary\",\"content\":{\"type\":\"text\",\"text\":\"GCD plan\"}}}\n\n";
        let server2 = MockServer::start().await;
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(delta_sse),
            )
            .mount(&server2)
            .await;
        let client2 = mock_gemini(&server2.uri());
        let mut evs2 = Vec::new();
        client2
            .stream_generate(&auth(), &req, &CancelToken::new(), |e| evs2.push(e))
            .await
            .unwrap();
        assert!(evs2
            .iter()
            .any(|e| matches!(e, FfiStreamEvent::ThoughtDelta { text } if text == "GCD plan")));
    }

    #[test]
    fn interactions_text_response_format_and_annotations() {
        let mut req = FfiGenerateRequest {
            model: "gemini-4-hydrogen".to_owned(),
            previous_interaction_id: Some("  int_prev  ".to_owned()),
            system_instruction: Some("   ".to_owned()),
            use_interactions_api: true,
            contents: vec![FfiContent {
                role: "user".to_owned(),
                parts: vec![FfiPart::FunctionResponse {
                    name: "weather".to_owned(),
                    response_json: "{\"temp\":30}".to_owned(),
                }],
            }],
            ..Default::default()
        };
        req.settings.response_schema_json = Some("{\"type\":\"object\"}".to_owned());
        req.settings.thinking = Some(crate::types::FfiThinkingConfig {
            level: Some(crate::types::FfiThinkingLevel::Minimal),
            budget_tokens: None,
            include_thoughts: true,
        });
        let body = build_interaction_body(&req, false).unwrap();
        assert_eq!(body["previous_interaction_id"], "int_prev");
        assert!(body.get("system_instruction").is_none());
        assert!(body.get("response_mime_type").is_none());
        let rf = &body["response_format"];
        assert_eq!(rf["type"], "text");
        assert_eq!(rf["mime_type"], "application/json");
        assert_eq!(rf["schema"]["type"], "object");
        assert_eq!(body["generation_config"]["thinking_level"], "low");
        let fr = &body["input"][0];
        assert_eq!(fr["type"], "function_result");
        assert_eq!(fr["result"][0]["type"], "text");
        assert_eq!(fr["result"][0]["text"], "{\"temp\":30}");

        // Gemini 3.6 Flash keeps `minimal`; unary annotations + url_context deduplicate by URI.
        req.model = "gemini-3.6-flash".to_owned();
        req.settings.response_mime_type = Some("text/plain".to_owned());
        req.settings.response_schema_json = None;
        let body36 = build_interaction_body(&req, false).unwrap();
        assert_eq!(body36["generation_config"]["thinking_level"], "minimal");
        assert_eq!(body36["response_format"]["mime_type"], "text/plain");
        assert!(body36["response_format"].get("schema").is_none());

        let unary = json!({
            "id": "",
            "status": "completed",
            "steps": [
                {"type": "url_context_result", "result": {"retrieved_url": "https://a.example", "title": "A"}},
                {"type": "google_maps_result", "result": {"places": [{"url": "https://m.example", "name": "Cafe"}]}},
                {"type": "model_output", "content": [{"type": "text", "text": "Hi", "annotations": [
                    {"type": "url_citation", "url": "https://a.example", "title": "A dup"},
                    {"type": "url_citation", "url": "https://b.example", "title": "B"}
                ]}]}
            ]
        });
        let parsed = parse_interaction_result(&unary).unwrap();
        assert!(parsed.interaction_id.is_none());
        let uris: Vec<_> = parsed.citations.iter().map(|c| c.uri.as_str()).collect();
        assert_eq!(uris.len(), 3);
        assert!(uris.contains(&"https://a.example"));
        assert!(uris.contains(&"https://m.example"));
        assert!(uris.contains(&"https://b.example"));

        req.settings.max_output_tokens = Some(100_000);
        let bg_body = build_interaction_body(&req, false).unwrap();
        assert_eq!(bg_body["background"], true);
        let stream_body = build_interaction_body(&req, true).unwrap();
        assert_eq!(stream_body["background"], true);
        req.settings.max_output_tokens = Some(65_536);
        let sync_body = build_interaction_body(&req, false).unwrap();
        assert!(sync_body.get("background").is_none());

        for model in ["gemini-4-carbon", "models/gemini-4-argon"] {
            req.model = model.to_owned();
            for (max, stream, want_bg) in [
                (32_768, false, false),
                (32_769, false, true),
                (40_000, true, false),
                (65_537, true, true),
            ] {
                req.settings.max_output_tokens = Some(max);
                let body = build_interaction_body(&req, stream).unwrap();
                assert_eq!(body.get("background") == Some(&json!(true)), want_bg);
            }
        }

        req.model = "gemini-nano-banana-3".to_owned();
        req.settings.max_output_tokens = Some(100_000);
        let nb_body = build_interaction_body(&req, true).unwrap();
        let gc = &nb_body["generation_config"];
        assert!(gc.get("max_output_tokens").is_none());
        assert!(nb_body.get("background").is_none());
    }

    #[tokio::test]
    async fn stream_handles_status_update_id_and_cancelled() {
        let srv = MockServer::start().await;
        let sse = concat!(
            "event: interaction.status_update\n",
            "data: {\"interaction_id\":\"int-su\",\"status\":\"in_progress\"}\n\n",
            "event: step.delta\n",
            "data: {\"index\":0,\"delta\":{\"type\":\"text\",\"text\":\"hi\"}}\n\n",
            "event: interaction.cancelled\n",
            "data: {\"event_type\":\"interaction.cancelled\"}\n\n",
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .and(query_param("alt", "sse"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .mount(&srv)
            .await;

        let client = mock_gemini(&srv.uri());
        let req = FfiGenerateRequest {
            model: "gemini-4-neon".to_owned(),
            use_interactions_api: true,
            ..FfiGenerateRequest::default()
        };
        let mut seen_id = None;
        let err = stream_generate(&client, &auth(), &req, &CancelToken::new(), |ev| {
            if let FfiStreamEvent::InteractionId { id } = ev {
                seen_id = Some(id);
            }
        })
        .await
        .unwrap_err();
        assert_eq!(seen_id.as_deref(), Some("int-su"));
        assert!(matches!(err, CoreError::Cancelled { partial_text } if partial_text == "hi"));
    }

    #[tokio::test]
    async fn poll_interaction_returns_incomplete_immediately() {
        let srv = MockServer::start().await;
        Mock::given(method("GET"))
            .and(path("/v1beta/interactions/int-inc"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "id": "int-inc",
                "status": "incomplete",
                "steps": [{
                    "type": "model_output",
                    "content": [{"type": "text", "text": "partial"}]
                }]
            })))
            .expect(1)
            .mount(&srv)
            .await;

        let client = mock_gemini(&srv.uri());
        let cancel = CancelToken::new();
        let val = poll_interaction(&client, "k", "int-inc", &cancel)
            .await
            .unwrap();
        assert_eq!(val["status"], "incomplete");
        let parsed = parse_interaction_result(&val).unwrap();
        assert_eq!(parsed.contents.len(), 1);

        // Cancel during an in-flight slow GET aborts promptly instead of waiting on timeout.
        let slow = std::time::Duration::from_secs(30);
        Mock::given(method("GET"))
            .and(path("/v1beta/interactions/int-slow"))
            .respond_with(ResponseTemplate::new(200).set_delay(slow))
            .mount(&srv)
            .await;
        let slow_cancel = CancelToken::new();
        let trigger = Arc::clone(&slow_cancel);
        tokio::spawn(async move {
            tokio::time::sleep(std::time::Duration::from_millis(50)).await;
            trigger.cancel();
        });
        let start = Instant::now();
        let err = poll_interaction(&client, "k", "int-slow", &slow_cancel)
            .await
            .unwrap_err();
        assert!(matches!(err, CoreError::Cancelled { .. }));
        assert!(start.elapsed() < std::time::Duration::from_secs(2));
    }

    #[tokio::test]
    async fn stream_resume_prefers_newer_json_event_id_over_prior_sse_id() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        async fn read_req(s: &mut tokio::net::TcpStream) -> String {
            let mut data = Vec::new();
            let mut buf = [0u8; 1024];
            loop {
                let n = s.read(&mut buf).await.unwrap();
                if n == 0 {
                    break;
                }
                data.extend_from_slice(&buf[..n]);
                if let Some(pos) = data.windows(4).position(|w| w == b"\r\n\r\n") {
                    let hdr = String::from_utf8_lossy(&data[..pos]).to_ascii_lowercase();
                    let cl: usize = hdr
                        .lines()
                        .find_map(|l| l.strip_prefix("content-length:"))
                        .and_then(|v| v.trim().parse().ok())
                        .unwrap_or(0);
                    if data.len() >= pos + 4 + cl {
                        break;
                    }
                }
            }
            String::from_utf8_lossy(&data).into_owned()
        }

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let (mut s1, _) = listener.accept().await.unwrap();
            let _ = read_req(&mut s1).await;
            let p1 = concat!(
                "id: sse-1\n",
                "event: interaction.created\n",
                "data: {\"event_type\":\"interaction.created\",\"event_id\":\"j-1\",",
                "\"interaction\":{\"id\":\"int-r\"}}\n\n",
                "event: step.delta\n",
                "data: {\"event_type\":\"step.delta\",\"event_id\":\"j-2\",",
                "\"index\":0,\"delta\":{\"type\":\"text\",\"text\":\"a\"}}\n\n",
            );
            let h1 = concat!(
                "HTTP/1.1 200 OK\r\n",
                "content-type: text/event-stream\r\n",
                "transfer-encoding: chunked\r\n",
                "connection: close\r\n\r\n",
            );
            s1.write_all(h1.as_bytes()).await.unwrap();
            let chunk = format!("{:x}\r\n{p1}\r\n", p1.len());
            s1.write_all(chunk.as_bytes()).await.unwrap();
            s1.flush().await.unwrap();
            let _ = s1.shutdown().await;

            let (mut s2, _) = listener.accept().await.unwrap();
            let req2 = read_req(&mut s2).await;
            let p2 = concat!(
                "event: step.delta\n",
                "data: {\"event_type\":\"step.delta\",\"event_id\":\"j-3\",",
                "\"index\":0,\"delta\":{\"type\":\"text\",\"text\":\"b\"}}\n\n",
                "event: interaction.completed\n",
                "data: {\"event_type\":\"interaction.completed\",",
                "\"interaction\":{\"id\":\"int-r\",\"status\":\"completed\"}}\n\n",
            );
            let resp2 = format!(
                "HTTP/1.1 200 OK\r\ncontent-type: text/event-stream\r\n\
                 content-length: {}\r\nconnection: close\r\n\r\n{p2}",
                p2.len()
            );
            s2.write_all(resp2.as_bytes()).await.unwrap();
            s2.flush().await.unwrap();
            let _ = s2.shutdown().await;
            req2
        });

        let client = mock_gemini(&format!("http://{addr}"));
        let req = FfiGenerateRequest {
            model: "gemini-4-neon".to_owned(),
            use_interactions_api: true,
            ..FfiGenerateRequest::default()
        };
        let mut text = String::new();
        stream_generate(&client, &auth(), &req, &CancelToken::new(), |ev| {
            if let FfiStreamEvent::TextDelta { text: t } = ev {
                text.push_str(&t);
            }
        })
        .await
        .unwrap();
        let req2 = server.await.unwrap();
        let first_line = req2.lines().next().unwrap_or("");
        assert!(
            first_line.contains("last_event_id=j-2"),
            "expected resume from j-2, got: {first_line}"
        );
        assert_eq!(text, "ab");
    }

    #[tokio::test]
    async fn stream_preserves_incomplete_terminal_status() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let sse = concat!(
            "event: interaction.created\n",
            "data: {\"event_type\":\"interaction.created\",\"interaction\":{\"id\":\"int-inc\"}}\n\n",
            "event: step.delta\n",
            "data: {\"event_type\":\"step.delta\",\"index\":0,\"delta\":{\"type\":\"text\",\"text\":\"cut\"}}\n\n",
            "event: interaction.status_update\n",
            "data: {\"event_type\":\"interaction.status_update\",\"status\":\"incomplete\"}\n\n",
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .expect(1)
            .mount(&server)
            .await;

        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            use_interactions_api: true,
            ..FfiGenerateRequest::default()
        };
        let mut reason = String::new();
        stream_generate(&client, &auth(), &req, &CancelToken::new(), |ev| {
            if let FfiStreamEvent::Finished { reason: r } = ev {
                reason = r;
            }
        })
        .await
        .unwrap();
        assert_eq!(reason, "INCOMPLETE");

        let server2 = MockServer::start().await;
        let client2 = mock_gemini(&server2.uri());
        let sse2 = concat!(
            "event: interaction.incomplete\n",
            "data: {\"event_type\":\"interaction.incomplete\",\"interaction\":",
            "{\"id\":\"int-inc2\",\"usage\":{\"total_input_tokens\":2,\"total_output_tokens\":5,\"total_tokens\":7}}}\n\n",
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse2),
            )
            .mount(&server2)
            .await;

        let mut reason2 = String::new();
        let mut got_usage = None;
        stream_generate(&client2, &auth(), &req, &CancelToken::new(), |ev| {
            if let FfiStreamEvent::Finished { reason: r } = ev {
                reason2 = r;
            } else if let FfiStreamEvent::Usage { usage } = ev {
                got_usage = Some(usage);
            }
        })
        .await
        .unwrap();
        assert_eq!(reason2, "INCOMPLETE");
        assert_eq!(got_usage.unwrap().total_tokens, 7);
    }

    #[tokio::test]
    async fn interactions_stream_cancelled_error_preserves_partial_text() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let sse = concat!(
            "event: content.delta\n",
            "data: {\"event_type\":\"content.delta\",",
            "\"delta\":{\"type\":\"text\",\"text\":\"draft \"}}\n\n",
            "event: interaction.failed\n",
            "data: {\"event_type\":\"interaction.failed\",",
            "\"error\":{\"code\":\"cancelled\",\"message\":\"stopped\"}}\n\n",
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .mount(&server)
            .await;

        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            use_interactions_api: true,
            ..FfiGenerateRequest::default()
        };
        let err = stream_generate(&client, &auth(), &req, &CancelToken::new(), |_| {})
            .await
            .unwrap_err();
        assert!(matches!(
            err,
            CoreError::Cancelled { partial_text } if partial_text == "draft "
        ));
    }

    #[tokio::test]
    async fn interactions_error_without_status_and_call_ordering_dedup() {
        let missing = json!({"error": {"code": "not_found", "message": "gone"}});
        assert!(matches!(
            parse_interaction_result(&missing),
            Err(CoreError::BadRequest { .. })
        ));
        let cancelled = json!({"status": "cancelled", "error": {"message": "stop"}});
        assert!(matches!(
            parse_interaction_result(&cancelled),
            Err(CoreError::Cancelled { .. })
        ));

        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        Mock::given(method("GET"))
            .and(path("/v1beta/interactions/int-err"))
            .respond_with(ResponseTemplate::new(200).set_body_json(missing))
            .expect(1)
            .mount(&server)
            .await;
        let poll_err = poll_interaction(&client, "k", "int-err", &CancelToken::new())
            .await
            .unwrap_err();
        assert!(matches!(poll_err, CoreError::BadRequest { .. }));

        let sse = concat!(
            "event: content.start\n",
            "data: {\"event_type\":\"content.start\",\"index\":0,",
            "\"content\":{\"type\":\"function_call\",\"name\":\"a\",\"arguments\":{}}}\n\n",
            "event: content.delta\n",
            "data: {\"event_type\":\"content.delta\",\"index\":0,",
            "\"delta\":{\"type\":\"function_call\",\"name\":\"a\",\"arguments\":{\"x\":1}}}\n\n",
            "event: content.stop\n",
            "data: {\"event_type\":\"content.stop\",\"index\":0}\n\n",
            "event: step.start\n",
            "data: {\"event_type\":\"step.start\",\"index\":1,",
            "\"step\":{\"type\":\"function_call\",\"name\":\"b\"}}\n\n",
            "event: step.delta\n",
            "data: {\"event_type\":\"step.delta\",\"index\":1,",
            "\"delta\":{\"type\":\"arguments_delta\",\"arguments\":\"{\\\"y\\\":2}\"}}\n\n",
            "event: interaction.completed\n",
            "data: {\"event_type\":\"interaction.completed\",",
            "\"interaction\":{\"status\":\"completed\"}}\n\n",
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .mount(&server)
            .await;
        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            use_interactions_api: true,
            ..FfiGenerateRequest::default()
        };
        let mut events = Vec::new();
        stream_generate(&client, &auth(), &req, &CancelToken::new(), |ev| {
            events.push(ev);
        })
        .await
        .unwrap();
        assert_eq!(events.len(), 3);
        assert!(matches!(
            &events[0],
            FfiStreamEvent::Call { name, .. } if name == "a"
        ));
        assert!(matches!(
            &events[1],
            FfiStreamEvent::Call { name, args_json } if name == "b" && args_json == "{\"y\":2}"
        ));
        assert!(matches!(events[2], FfiStreamEvent::Finished { .. }));
    }

    #[tokio::test]
    async fn interactions_signatures_null_args_and_blank_status() {
        let payload = json!({
            "id": "int-sig",
            "status": "completed",
            "steps": [
                {"type": "text", "text": "ok", "signature": "sig-t"},
                {"type": "code_execution_call", "arguments": {"code": "1"}, "signature": "sig-c"},
                {"type": "code_execution_result", "result": "2", "signature": "sig-r"},
                {"type": "function_call", "name": "ping", "arguments": null},
                {
                    "type": "model_output",
                    "content": [
                        {"type": "image", "mime_type": " ", "data": " ", "uri": " https://a/i "},
                        {"type": "image", "data": "", "uri": ""}
                    ]
                }
            ]
        });
        let parsed = parse_interaction_result(&payload).unwrap();
        let parts = &parsed.contents[0].parts;
        assert_eq!(parts.len(), 5);
        assert!(matches!(
            &parts[0],
            FfiPart::Text { text, thought_signature, .. }
                if text == "ok" && thought_signature.as_deref() == Some("sig-t")
        ));
        assert!(matches!(
            &parts[1],
            FfiPart::Text { thought_signature, .. }
                if thought_signature.as_deref() == Some("sig-c")
        ));
        assert!(matches!(
            &parts[2],
            FfiPart::Text { thought_signature, .. }
                if thought_signature.as_deref() == Some("sig-r")
        ));
        assert!(matches!(
            &parts[3],
            FfiPart::FunctionCall { name, args_json } if name == "ping" && args_json == "{}"
        ));
        assert!(matches!(
            &parts[4],
            FfiPart::FileData { mime_type, file_uri }
                if mime_type == "application/octet-stream" && file_uri == "https://a/i"
        ));

        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let sse = concat!(
            "data: {\"event_type\":\"interaction.completed\",",
            "\"interaction\":{\"id\":\"int-done\",\"status\":\" \"}}\n\n",
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .mount(&server)
            .await;
        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            use_interactions_api: true,
            ..FfiGenerateRequest::default()
        };
        let mut events = Vec::new();
        stream_generate(&client, &auth(), &req, &CancelToken::new(), |ev| {
            events.push(ev);
        })
        .await
        .unwrap();
        assert!(matches!(
            events.as_slice(),
            [
                FfiStreamEvent::InteractionId { .. },
                FfiStreamEvent::Finished { reason }
            ] if reason == "STOP"
        ));

        // Trailing transport truncation after interaction.completed finishes without resuming.
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let hits = Arc::new(std::sync::atomic::AtomicUsize::new(0));
        let hits_s = Arc::clone(&hits);
        tokio::spawn(async move {
            use tokio::io::{AsyncReadExt, AsyncWriteExt};
            let (mut sock, _) = listener.accept().await.unwrap();
            hits_s.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
            let mut buf = [0u8; 4096];
            let _ = sock.read(&mut buf).await;
            let body = concat!(
                "id: e1\ndata: {\"event_type\":\"interaction.completed\",",
                "\"interaction\":{\"id\":\"i9\"}}\n\n",
            );
            let head = format!(
                "HTTP/1.1 200 OK\r\ncontent-type: text/event-stream\r\ncontent-length: {}\r\n\r\n",
                body.len() + 64
            );
            let _ = sock.write_all(head.as_bytes()).await;
            let _ = sock.write_all(body.as_bytes()).await;
            let _ = sock.flush().await;
            let _ = sock.shutdown().await;
        });
        let c2 = mock_gemini(&format!("http://{addr}"));
        let mut ev2 = Vec::new();
        stream_generate(&c2, &auth(), &req, &CancelToken::new(), |ev| {
            ev2.push(ev);
        })
        .await
        .unwrap();
        assert_eq!(hits.load(std::sync::atomic::Ordering::SeqCst), 1);
        let done = ev2
            .iter()
            .any(|e| matches!(e, FfiStreamEvent::Finished { reason } if reason == "STOP"));
        assert!(done);
    }

    #[tokio::test]
    async fn resume_respects_order_of_json_ids_and_id_only_frames() {
        let cases = [
            ("id: s2\n\n", Some("s2")),
            (
                concat!(
                    "id: s2\n\n",
                    "data: {\"event_type\":\"step.delta\",\"event_id\":\"j2\",",
                    "\"delta\":{\"type\":\"text\",\"text\":\"x\"}}\n\n",
                ),
                Some("j2"),
            ),
            ("id:\n\n", None),
            (
                concat!(
                    "id:\n\n",
                    "data: {\"event_type\":\"step.delta\",\"event_id\":\"j2\",",
                    "\"delta\":{\"type\":\"text\",\"text\":\"x\"}}\n\n",
                ),
                Some("j2"),
            ),
            ("id:\n\nid: s3\n\n", Some("s3")),
            (
                concat!(
                    "data: {\"event_type\":\"step.delta\",\"delta\":{\"type\":\"text\",\"text\":\"x\"}}\n\n",
                    "data: {\"event_type\":\"step.delta\",\"event_id\":\"j2\",",
                    "\"delta\":{\"type\":\"text\",\"text\":\"y\"}}\n\n",
                ),
                Some("j2"),
            ),
            (
                "id:\ndata: {\"event_type\":\"step.delta\",\"delta\":{\"type\":\"text\",\"text\":\"x\"}}\n\n",
                None,
            ),
        ];
        for (suffix, expected_cursor) in cases {
            let server = MockServer::start().await;
            let initial = format!(
                "data: {{\"event_type\":\"interaction.created\",\"event_id\":\"j1\",\"interaction\":{{\"id\":\"int-order\"}}}}\n\n{suffix}"
            );
            Mock::given(method("POST"))
                .and(path("/v1beta/interactions"))
                .respond_with(
                    ResponseTemplate::new(200)
                        .insert_header("content-type", "text/event-stream")
                        .set_body_string(initial),
                )
                .expect(1)
                .mount(&server)
                .await;
            if let Some(cursor) = expected_cursor {
                Mock::given(method("GET"))
                    .and(path("/v1beta/interactions/int-order"))
                    .and(query_param("last_event_id", cursor))
                    .respond_with(
                        ResponseTemplate::new(200)
                            .insert_header("content-type", "text/event-stream")
                            .set_body_string(
                                "data: {\"event_type\":\"interaction.completed\",\"interaction\":{\"id\":\"int-order\",\"status\":\"completed\"}}\n\n",
                            ),
                    )
                    .expect(1)
                    .mount(&server)
                    .await;
            }
            let req = FfiGenerateRequest {
                model: "gemini-4-carbon".to_owned(),
                use_interactions_api: true,
                ..FfiGenerateRequest::default()
            };
            let mut reason = String::new();
            stream_generate(
                &mock_gemini(&server.uri()),
                &auth(),
                &req,
                &CancelToken::new(),
                |event| {
                    if let FfiStreamEvent::Finished { reason: r } = event {
                        reason = r;
                    }
                },
            )
            .await
            .unwrap();
            assert_eq!(
                reason,
                if expected_cursor.is_some() {
                    "COMPLETED"
                } else {
                    "INCOMPLETE"
                }
            );
            assert_eq!(
                server.received_requests().await.unwrap().len(),
                if expected_cursor.is_some() { 2 } else { 1 }
            );
        }
    }

    #[tokio::test]
    async fn resume_does_not_replay_events_without_a_cursor() {
        for suffix in [
            "data: {\"event_type\":\"step.delta\",\"delta\":{\"type\":\"text\",\"text\":\"already seen\"}}\n\n",
            "id:\ndata: {\"event_type\":\"step.delta\",\"delta\":{\"type\":\"text\",\"text\":\"already seen\"}}\n\n",
        ] {
            let server = MockServer::start().await;
            let body = format!(
                "data: {{\"event_type\":\"interaction.created\",\"event_id\":\"old\",\"interaction\":{{\"id\":\"int-nocursor\"}}}}\n\n{suffix}"
            );
            Mock::given(method("POST"))
                .and(path("/v1beta/interactions"))
                .respond_with(
                    ResponseTemplate::new(200)
                        .insert_header("content-type", "text/event-stream")
                        .set_body_string(body),
                )
                .expect(1)
                .mount(&server)
                .await;
            let req = FfiGenerateRequest {
                model: "gemini-4-carbon".to_owned(),
                use_interactions_api: true,
                ..FfiGenerateRequest::default()
            };
            let mut text = String::new();
            let mut reason = String::new();
            stream_generate(
                &mock_gemini(&server.uri()),
                &auth(),
                &req,
                &CancelToken::new(),
                |event| match event {
                    FfiStreamEvent::TextDelta { text: delta } => text.push_str(&delta),
                    FfiStreamEvent::Finished { reason: r } => reason = r,
                    _ => {}
                },
            )
            .await
            .unwrap();
            assert_eq!(text, "already seen");
            assert_eq!(reason, "INCOMPLETE");
            assert_eq!(server.received_requests().await.unwrap().len(), 1);
        }
    }

    #[tokio::test]
    async fn resume_ignores_id_from_unfinished_sse_event() {
        let server = MockServer::start().await;
        let initial = concat!(
            "id: e1\ndata: {\"event_type\":\"interaction.created\",",
            "\"interaction\":{\"id\":\"int-partial\"}}\n\n",
            "id: e2\ndata: {\"event_type\":\"step.delta\",\"delta\":",
        );
        let resumed = concat!(
            "id: e2\ndata: {\"event_type\":\"step.delta\",\"index\":0,",
            "\"delta\":{\"type\":\"text\",\"text\":\"recovered\"}}\n\n",
            "data: {\"event_type\":\"interaction.completed\",",
            "\"interaction\":{\"id\":\"int-partial\",\"status\":\"completed\"}}\n\n",
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(initial),
            )
            .expect(1)
            .mount(&server)
            .await;
        Mock::given(method("GET"))
            .and(path("/v1beta/interactions/int-partial"))
            .and(query_param("last_event_id", "e1"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(resumed),
            )
            .expect(1)
            .mount(&server)
            .await;
        let request = FfiGenerateRequest {
            model: "gemini-4-carbon".to_owned(),
            use_interactions_api: true,
            ..FfiGenerateRequest::default()
        };
        let mut text = String::new();
        stream_generate(
            &mock_gemini(&server.uri()),
            &auth(),
            &request,
            &CancelToken::new(),
            |event| {
                if let FfiStreamEvent::TextDelta { text: delta } = event {
                    text.push_str(&delta);
                }
            },
        )
        .await
        .unwrap();
        assert_eq!(text, "recovered");
    }

    #[tokio::test]
    async fn stream_resumes_on_clean_eof_and_idle_timeout() {
        let sse_ok = |b: &str| {
            ResponseTemplate::new(200)
                .insert_header("content-type", "text/event-stream")
                .set_body_string(b.to_owned())
        };
        let req = FfiGenerateRequest {
            model: "gemini-4-carbon".to_owned(),
            use_interactions_api: true,
            ..FfiGenerateRequest::default()
        };

        // 1. Clean EOF before terminal event resumes via `last_event_id`.
        let srv = MockServer::start().await;
        let p1 = concat!(
            "data: {\"event_type\":\"interaction.created\",\"event_id\":\"e1\",",
            "\"interaction\":{\"id\":\"int-eof\"}}\n\n",
            "data: {\"event_type\":\"step.delta\",\"event_id\":\"e2\",\"index\":0,",
            "\"delta\":{\"type\":\"text\",\"text\":\"hi\"}}\n\n",
        );
        let p2 = concat!(
            "data: {\"event_type\":\"step.delta\",\"event_id\":\"e3\",\"index\":0,",
            "\"delta\":{\"type\":\"text\",\"text\":\"!\"}}\n\n",
            "data: {\"event_type\":\"interaction.completed\",",
            "\"interaction\":{\"id\":\"int-eof\",\"status\":\"completed\"}}\n\n",
        );
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(sse_ok(p1))
            .expect(1)
            .mount(&srv)
            .await;
        Mock::given(method("GET"))
            .and(path("/v1beta/interactions/int-eof"))
            .and(query_param("last_event_id", "e2"))
            .respond_with(sse_ok(p2))
            .expect(1)
            .mount(&srv)
            .await;
        let (c1, mut text, mut reason) = (mock_gemini(&srv.uri()), String::new(), String::new());
        stream_generate(&c1, &auth(), &req, &CancelToken::new(), |ev| match ev {
            FfiStreamEvent::TextDelta { text: t } => text.push_str(&t),
            FfiStreamEvent::Finished { reason: r } => reason = r,
            _ => {}
        })
        .await
        .unwrap();
        assert_eq!((text.as_str(), reason.as_str()), ("hi!", "COMPLETED"));

        // 2. Idle chunk timeout resumes via `last_event_id`.
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            use tokio::io::{AsyncReadExt, AsyncWriteExt};
            let mut buf = [0u8; 4096];
            let (mut s1, _) = listener.accept().await.unwrap();
            let _ = s1.read(&mut buf).await;
            let body1 = concat!(
                "id: t1\ndata: {\"event_type\":\"interaction.created\",",
                "\"interaction\":{\"id\":\"int-to\"}}\n\n",
                "id: t2\ndata: {\"event_type\":\"step.delta\",\"index\":0,",
                "\"delta\":{\"type\":\"text\",\"text\":\"wait\"}}\n\n",
            );
            let h1 = concat!(
                "HTTP/1.1 200 OK\r\ncontent-type: text/event-stream\r\n",
                "transfer-encoding: chunked\r\n\r\n",
            );
            let first = format!("{h1}{:x}\r\n{body1}\r\n", body1.len());
            let _ = s1.write_all(first.as_bytes()).await;
            let _ = s1.flush().await;

            // Keep `s1` open so `chunk_timeout` triggers, then answer the resume GET.
            let (mut s2, _) = listener.accept().await.unwrap();
            let _ = s2.read(&mut buf).await;
            let body2 = concat!(
                "data: {\"event_type\":\"step.delta\",\"index\":0,",
                "\"delta\":{\"type\":\"text\",\"text\":\"-ok\"}}\n\n",
                "data: {\"event_type\":\"interaction.completed\",",
                "\"interaction\":{\"id\":\"int-to\",\"status\":\"completed\"}}\n\n",
            );
            let r2 = format!(
                "HTTP/1.1 200 OK\r\ncontent-type: text/event-stream\r\n\
                 content-length: {}\r\nconnection: close\r\n\r\n{body2}",
                body2.len()
            );
            let _ = s2.write_all(r2.as_bytes()).await;
            drop(s1);
        });
        let cfg = Arc::new(crate::runtime::RuntimeConfig {
            gemini_base_url: format!("http://{addr}"),
            request_timeout: std::time::Duration::from_millis(500),
            max_retries: 0,
            ..Default::default()
        });
        let fast = GeminiClient::new(crate::runtime::build_http_client(&cfg).unwrap(), cfg);
        let mut to_text = String::new();
        stream_generate(&fast, &auth(), &req, &CancelToken::new(), |ev| {
            if let FfiStreamEvent::TextDelta { text: t } = ev {
                to_text.push_str(&t);
            }
        })
        .await
        .unwrap();
        assert_eq!(to_text, "wait-ok");

        // 3. `requires_continuation`, clean EOF without terminal/id, and truncated frame.
        let cases = [
            (
                "event: interaction.status_update\ndata: {\"status\":\"requires_continuation\"}\n\n",
                Some("REQUIRES_CONTINUATION"),
            ),
            (
                concat!(
                    "data: {\"event_type\":\"step.delta\",\"index\":0,",
                    "\"delta\":{\"type\":\"text\",\"text\":\"x\"}}\n\n",
                ),
                Some("INCOMPLETE"),
            ),
            ("data: {\"event_type\":\"step.delta\"", None),
            ("id: pending\n", None),
            ("id:\n", None),
            ("\n\n", Some("INCOMPLETE")),
            (":\n", Some("INCOMPLETE")),
        ];
        for (body, expected) in cases {
            let s = MockServer::start().await;
            Mock::given(method("POST"))
                .and(path("/v1beta/interactions"))
                .respond_with(sse_ok(body))
                .mount(&s)
                .await;
            let (c, mut got) = (mock_gemini(&s.uri()), None);
            let res = stream_generate(&c, &auth(), &req, &CancelToken::new(), |ev| {
                if let FfiStreamEvent::Finished { reason: r } = ev {
                    got = Some(r);
                }
            })
            .await;
            match expected {
                Some(want) => {
                    res.unwrap();
                    assert_eq!(got.as_deref(), Some(want));
                }
                None => assert!(matches!(res, Err(CoreError::Network { .. }))),
            }
        }
    }

    #[tokio::test]
    async fn stream_does_not_resume_after_done_or_terminal_status() {
        use std::sync::atomic::{AtomicUsize, Ordering};
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let cases = [
            concat!(
                "id: e1\ndata: {\"event_type\":\"interaction.created\",",
                "\"interaction\":{\"id\":\"int-done\"}}\n\n",
                "id: e2\ndata: [DONE]\n\n",
            ),
            concat!(
                "id: e1\ndata: {\"event_type\":\"interaction.created\",",
                "\"interaction\":{\"id\":\"int-term\"}}\n\n",
                "id: e2\ndata: {\"event_type\":\"interaction.status_update\",",
                "\"status\":\"incomplete\"}\n\n",
            ),
        ];

        for body in cases {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let addr = listener.local_addr().unwrap();
            let hits = Arc::new(AtomicUsize::new(0));
            let hits_srv = Arc::clone(&hits);
            let body_owned = body.to_owned();
            let server = tokio::spawn(async move {
                while let Ok((mut sock, _)) = listener.accept().await {
                    hits_srv.fetch_add(1, Ordering::SeqCst);
                    let mut buf = [0u8; 4096];
                    let _ = sock.read(&mut buf).await;
                    let head = format!(
                        "HTTP/1.1 200 OK\r\ncontent-type: text/event-stream\r\n\
                         content-length: {}\r\nconnection: close\r\n\r\n",
                        body_owned.len() + 32
                    );
                    let _ = sock.write_all(head.as_bytes()).await;
                    let _ = sock.write_all(body_owned.as_bytes()).await;
                    let _ = sock.flush().await;
                    let _ = sock.shutdown().await;
                }
            });

            let client = mock_gemini(&format!("http://{addr}"));
            let req = FfiGenerateRequest {
                model: "gemini-4-neon".to_owned(),
                use_interactions_api: true,
                ..FfiGenerateRequest::default()
            };
            let res = stream_generate(&client, &auth(), &req, &CancelToken::new(), |_| {}).await;
            assert!(matches!(res, Err(CoreError::Network { .. })), "res={res:?}");
            assert_eq!(hits.load(Ordering::SeqCst), 1);
            server.abort();
        }
    }
}
