#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use reqwest::header::HeaderMap;
use reqwest::StatusCode;
use serde_json::Value;

/// Canonical error enum exported over UniFFI as `CoreException` in Kotlin.
/// Field names avoid `message` to prevent collision with `Throwable.message`.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    #[error("bad request: {detail}")]
    BadRequest { detail: String },
    #[error("unauthorized: {detail}")]
    Unauthorized { detail: String },
    #[error("forbidden: {detail}")]
    Forbidden { detail: String },
    #[error("rate limited")]
    RateLimited { retry_after_seconds: Option<i32> },
    #[error("network error: {detail}")]
    Network { detail: String },
    #[error("request timeout")]
    Timeout,
    #[error("cancelled")]
    Cancelled { partial_text: String },
    #[error("parse error: {detail}")]
    Parse { detail: String },
    #[error("internal error: {detail}")]
    Internal { detail: String },
}

pub type CoreResult<T> = Result<T, CoreError>;

impl CoreError {
    pub fn from_reqwest(err: reqwest::Error) -> Self {
        // Request URLs can contain bearer-like upload/session tokens under arbitrary query
        // names. Strip the whole URL before formatting rather than maintaining a key allowlist.
        let err = err.without_url();
        if err.is_timeout() {
            Self::Timeout
        } else if err.is_builder() {
            Self::BadRequest {
                detail: sanitize_error_text(&err.to_string()),
            }
        } else if err.is_decode() && is_json_decode_error(&err) {
            Self::Parse {
                detail: sanitize_error_text(&err.to_string()),
            }
        } else {
            Self::Network {
                detail: sanitize_error_text(&err.to_string()),
            }
        }
    }

    pub fn from_http(status: StatusCode, headers: &HeaderMap, body: &str) -> Self {
        let detail = extract_api_error_message(body).unwrap_or_else(|| {
            format!(
                "HTTP {} {}",
                status.as_u16(),
                status.canonical_reason().unwrap_or("")
            )
        });
        let detail = sanitize_error_text(detail.trim());

        match status.as_u16() {
            400 | 404 | 409 | 413 | 422 => Self::BadRequest { detail },
            401 => Self::Unauthorized { detail },
            403 => Self::Forbidden { detail },
            408 | 504 => Self::Timeout,
            429 => Self::RateLimited {
                retry_after_seconds: parse_retry_after(headers),
            },
            500..=599 => Self::Network { detail },
            _ if status.is_client_error() => Self::BadRequest { detail },
            _ => Self::Internal { detail },
        }
    }

    pub fn is_retryable(&self) -> bool {
        matches!(
            self,
            Self::RateLimited { .. } | Self::Network { .. } | Self::Timeout
        )
    }

    /// Attaches accumulated `partial_text` when this error is `CoreError::Cancelled`
    /// (for example, a server-side `CANCELLED` status received mid-stream).
    pub fn with_partial_text(self, partial_text: String) -> Self {
        match self {
            Self::Cancelled { .. } => Self::Cancelled { partial_text },
            other => other,
        }
    }

    /// Maps a structured Google API `{"code", "status", "message"}` error object (e.g. from a
    /// mid-stream SSE payload, long-running operation, or Interactions API error) to `CoreError`.
    pub fn from_api_error_value(err_val: &Value, fallback: &str) -> Self {
        let obj = err_val.as_object();
        let raw_msg = obj
            .and_then(|m| m.get("message"))
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .or_else(|| err_val.as_str().filter(|s| !s.trim().is_empty()))
            .unwrap_or(fallback);
        let status_str = obj
            .and_then(|m| m.get("status"))
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let code_str = obj
            .and_then(|m| m.get("code"))
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let prefix = status_str.or(code_str);
        let formatted = match prefix {
            Some(st) if !raw_msg.starts_with(st) => format!("{st}: {raw_msg}"),
            _ => raw_msg.to_owned(),
        };
        let detail = sanitize_error_text(formatted.trim());
        let code = obj.and_then(|m| m.get("code")).and_then(Value::as_i64);
        match code {
            Some(1) => {
                return Self::Cancelled {
                    partial_text: String::new(),
                };
            }
            Some(16 | 401) => return Self::Unauthorized { detail },
            Some(7 | 403) => return Self::Forbidden { detail },
            Some(4 | 408 | 504) => return Self::Timeout,
            Some(8 | 429) => {
                return Self::RateLimited {
                    retry_after_seconds: None,
                };
            }
            Some(3 | 5 | 6 | 9 | 11 | 400..=499) => return Self::BadRequest { detail },
            Some(14 | 500..=599) => return Self::Network { detail },
            _ => {}
        }
        if let Some(cs) = code_str {
            match cs.to_ascii_lowercase().as_str() {
                "invalid_request"
                | "invalid_argument"
                | "failed_precondition"
                | "out_of_range"
                | "parameter_unknown"
                | "not_found"
                | "model_not_found"
                | "already_exists"
                | "safety"
                | "jailbreak"
                | "prohibited_content"
                | "blocklist"
                | "recitation"
                | "language"
                | "spii"
                | "content_blocked"
                | "image_safety"
                | "image_prohibited_content"
                | "image_recitation"
                | "image_other" => return Self::BadRequest { detail },
                "authentication" | "unauthenticated" => return Self::Unauthorized { detail },
                "permission_denied" | "payment_required" => return Self::Forbidden { detail },
                "rate_limit_exceeded"
                | "quota_exceeded"
                | "too_many_requests"
                | "resource_exhausted" => {
                    return Self::RateLimited {
                        retry_after_seconds: None,
                    };
                }
                "deadline_exceeded" | "timeout" => return Self::Timeout,
                "cancelled" | "canceled" => {
                    return Self::Cancelled {
                        partial_text: String::new(),
                    };
                }
                "service_unavailable" | "unavailable" => return Self::Network { detail },
                _ => {}
            }
        }
        match status_str.unwrap_or("") {
            "CANCELLED" => Self::Cancelled {
                partial_text: String::new(),
            },
            "INVALID_ARGUMENT"
            | "NOT_FOUND"
            | "ALREADY_EXISTS"
            | "FAILED_PRECONDITION"
            | "OUT_OF_RANGE" => Self::BadRequest { detail },
            "UNAUTHENTICATED" => Self::Unauthorized { detail },
            "PERMISSION_DENIED" => Self::Forbidden { detail },
            "RESOURCE_EXHAUSTED" => Self::RateLimited {
                retry_after_seconds: None,
            },
            "DEADLINE_EXCEEDED" => Self::Timeout,
            "UNAVAILABLE" => Self::Network { detail },
            _ => Self::Internal { detail },
        }
    }
}

pub fn parse_retry_after(headers: &HeaderMap) -> Option<i32> {
    let raw = headers.get(reqwest::header::RETRY_AFTER)?.to_str().ok()?;
    parse_retry_after_str(raw)
}

pub fn parse_retry_after_str(raw: &str) -> Option<i32> {
    let raw = raw.trim();
    if let Ok(secs) = raw.parse::<i64>() {
        return Some(i32::try_from(secs.max(0)).unwrap_or(i32::MAX));
    }
    if let Ok(secs_f) = raw.parse::<f64>() {
        if secs_f.is_finite() && secs_f >= 0.0 {
            let ceiled = secs_f.ceil();
            return Some(if ceiled >= f64::from(i32::MAX) {
                i32::MAX
            } else {
                ceiled as i32
            });
        }
    }
    parse_imf_fixdate_delay_secs(raw)
}

fn days_in_month(year: i64, month: u32) -> u32 {
    match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            let is_leap = (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0);
            if is_leap {
                29
            } else {
                28
            }
        }
        _ => 0,
    }
}

/// Parses an RFC 9110 IMF-fixdate (e.g. `Wed, 21 Oct 2026 07:28:00 GMT`) into a
/// non-negative delay in seconds relative to `SystemTime::now()`.
fn parse_imf_fixdate_delay_secs(raw: &str) -> Option<i32> {
    let (_, rest) = raw.split_once(',')?;
    let mut parts = rest.split_ascii_whitespace();
    let day: u32 = parts.next()?.parse().ok()?;
    let mon: u32 = match parts.next()? {
        "Jan" => 1,
        "Feb" => 2,
        "Mar" => 3,
        "Apr" => 4,
        "May" => 5,
        "Jun" => 6,
        "Jul" => 7,
        "Aug" => 8,
        "Sep" => 9,
        "Oct" => 10,
        "Nov" => 11,
        "Dec" => 12,
        _ => return None,
    };
    let year: i64 = parts.next()?.parse().ok()?;
    let time = parts.next()?;
    let tz = parts.next()?;
    if tz != "GMT"
        || parts.next().is_some()
        || !(1970..=9999).contains(&year)
        || day == 0
        || day > days_in_month(year, mon)
    {
        return None;
    }
    let mut tparts = time.split(':');
    let hour: u32 = tparts.next()?.parse().ok()?;
    let min: u32 = tparts.next()?.parse().ok()?;
    let sec: u32 = tparts.next()?.parse().ok()?;
    if tparts.next().is_some() || hour > 23 || min > 59 || sec > 60 {
        return None;
    }
    let days = days_from_civil(year, mon, day);
    let target =
        days * 86_400 + i64::from(hour) * 3_600 + i64::from(min) * 60 + i64::from(sec.min(59));
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .ok()?
        .as_secs() as i64;
    let delta = (target - now).max(0);
    i32::try_from(delta).ok().or(Some(i32::MAX))
}

/// Howard Hinnant's civil-to-days algorithm (days since 1970-01-01).
fn days_from_civil(year: i64, month: u32, day: u32) -> i64 {
    let y = year - i64::from(month <= 2);
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let m = i64::from(month);
    let doy = (153 * (m + if m > 2 { -3 } else { 9 }) + 2) / 5 + i64::from(day) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

fn format_error_object(err: &Value) -> Option<String> {
    let msg = err.get("message").and_then(Value::as_str)?.trim();
    if msg.is_empty() {
        return None;
    }
    let non_empty = |k: &str| {
        err.get(k)
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
    };
    let prefix = non_empty("status").or_else(|| non_empty("code"));
    match prefix {
        Some(st) if !msg.starts_with(st) => Some(format!("{st}: {msg}")),
        _ => Some(msg.to_owned()),
    }
}

fn extract_api_error_message(body: &str) -> Option<String> {
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Ok(val) = serde_json::from_str::<Value>(trimmed) {
        let root = val.as_array().and_then(|arr| arr.first()).unwrap_or(&val);
        let err_obj = root.get("error").filter(|v| v.is_object());
        let err_obj = err_obj.or_else(|| root.get("errors")?.as_array()?.first());
        if let Some(formatted) = err_obj.and_then(format_error_object) {
            return Some(formatted);
        }
        if let Some(msg) = root
            .get("error")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            return Some(msg.to_owned());
        }
        if let Some(msg) = root
            .get("message")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            return Some(msg.to_owned());
        }
    }
    let truncated: String = trimmed.chars().take(512).collect();
    Some(truncated)
}

/// Returns `true` when `err`'s cause chain includes a `serde_json::Error`.
/// In `reqwest` 0.13, truncated response bodies (e.g. mid-body TCP EOF/reset) are reported as
/// `is_decode()` via its response decoder and must remain retryable `CoreError::Network`.
fn is_json_decode_error(err: &reqwest::Error) -> bool {
    let mut cur = std::error::Error::source(err);
    while let Some(src) = cur {
        if src.is::<serde_json::Error>() {
            return true;
        }
        cur = src.source();
    }
    false
}

/// Returns `true` when `value` is non-empty and consists strictly of visible ASCII bytes
/// (`0x21..=0x7E`), making it safe to transmit in `x-goog-api-key` or `Authorization: Bearer`.
pub(crate) fn is_valid_token_header(value: &str) -> bool {
    !value.is_empty() && value.bytes().all(|b| b.is_ascii_graphic())
}

/// Redact HTTP(S) URLs and known credential forms from error text before display or logging.
/// Secrets outside these recognized forms are not guaranteed to be detected.
pub fn sanitize_error_text(input: &str) -> String {
    let mut s = redact_http_urls(input);
    for needle in [
        "x-goog-api-key=",
        "access_token=",
        "refresh_token=",
        "id_token=",
        "client_secret=",
        "session_token=",
        "upload_token=",
        "api-key=",
        "api_key=",
        "apikey=",
        "key=",
    ] {
        s = redact_param_value(&s, needle);
    }
    s = redact_header_value(&s, "x-goog-api-key:");
    s = redact_bearer_token(&s);
    redact_google_api_keys(&s)
}

const REDACTED_MARKER: &str = "[REDACTED]";

// A server-provided error may echo an upload URL whose path or arbitrary query parameter is a
// capability. Remove the entire URL instead of guessing which parameter names contain secrets.
fn redact_http_urls(input: &str) -> String {
    let lower = input.to_ascii_lowercase();
    let mut out = String::with_capacity(input.len());
    let mut cursor = 0;
    loop {
        let rest = &lower[cursor..];
        let next = match (rest.find("http://"), rest.find("https://")) {
            (Some(a), Some(b)) => Some(a.min(b)),
            (Some(a), None) | (None, Some(a)) => Some(a),
            (None, None) => None,
        };
        let Some(offset) = next else {
            out.push_str(&input[cursor..]);
            break;
        };
        let start = cursor + offset;
        out.push_str(&input[cursor..start]);
        out.push_str("[REDACTED_URL]");
        let len = input[start..]
            .find(|c: char| c.is_whitespace() || matches!(c, '"' | '<' | '>'))
            .unwrap_or(input.len() - start);
        cursor = start + len;
    }
    out
}

fn is_token_delimiter(c: char) -> bool {
    c.is_whitespace() || matches!(c, '&' | ')' | '"' | '\'' | ',' | '}' | ']' | '>' | ';')
}

fn is_key_boundary(input: &str, start: usize) -> bool {
    match input[..start].chars().next_back() {
        None => true,
        Some(c) => !c.is_ascii_alphanumeric(),
    }
}

fn redact_param_value(input: &str, needle_lower: &str) -> String {
    let lower = input.to_ascii_lowercase();
    let mut out = String::with_capacity(input.len());
    let mut cursor = 0;
    while let Some(rel) = lower[cursor..].find(needle_lower) {
        let start = cursor + rel;
        let match_end = start + needle_lower.len();
        if !is_key_boundary(input, start) {
            out.push_str(&input[cursor..match_end]);
            cursor = match_end;
            continue;
        }
        out.push_str(&input[cursor..match_end]);
        let after = &input[match_end..];
        if after.starts_with(REDACTED_MARKER) {
            out.push_str(REDACTED_MARKER);
            cursor = match_end + REDACTED_MARKER.len();
        } else {
            out.push_str(REDACTED_MARKER);
            let end = after.find(is_token_delimiter).unwrap_or(after.len());
            cursor = match_end + end;
        }
    }
    out.push_str(&input[cursor..]);
    out
}

fn redact_header_value(input: &str, header_lower: &str) -> String {
    let lower = input.to_ascii_lowercase();
    let mut out = String::with_capacity(input.len());
    let mut cursor = 0;
    while let Some(rel) = lower[cursor..].find(header_lower) {
        let start = cursor + rel;
        let header_end = start + header_lower.len();
        if !is_key_boundary(input, start) {
            out.push_str(&input[cursor..header_end]);
            cursor = header_end;
            continue;
        }
        let after_colon = &input[header_end..];
        let ws_len = after_colon
            .bytes()
            .take_while(|&b| b == b' ' || b == b'\t')
            .count();
        out.push_str(&input[cursor..header_end + ws_len]);
        let val_slice = &after_colon[ws_len..];
        if val_slice.starts_with(REDACTED_MARKER) {
            out.push_str(REDACTED_MARKER);
            cursor = header_end + ws_len + REDACTED_MARKER.len();
        } else {
            let end = val_slice
                .find(is_token_delimiter)
                .unwrap_or(val_slice.len());
            if end > 0 {
                out.push_str(REDACTED_MARKER);
            }
            cursor = header_end + ws_len + end;
        }
    }
    out.push_str(&input[cursor..]);
    out
}

fn redact_bearer_token(input: &str) -> String {
    const PREFIX: &str = "bearer";
    let lower = input.to_ascii_lowercase();
    let mut out = String::with_capacity(input.len());
    let mut cursor = 0;
    while let Some(rel) = lower[cursor..].find(PREFIX) {
        let start = cursor + rel;
        let prefix_end = start + PREFIX.len();
        let after = &input[prefix_end..];
        let ws_len = after
            .bytes()
            .take_while(|&b| b == b' ' || b == b'\t')
            .count();
        if !is_key_boundary(input, start) || ws_len == 0 {
            out.push_str(&input[cursor..prefix_end]);
            cursor = prefix_end;
            continue;
        }
        out.push_str(&input[cursor..prefix_end + ws_len]);
        let tok_slice = &after[ws_len..];
        if tok_slice.starts_with(REDACTED_MARKER) {
            out.push_str(REDACTED_MARKER);
            cursor = prefix_end + ws_len + REDACTED_MARKER.len();
        } else {
            let end = tok_slice
                .find(is_token_delimiter)
                .unwrap_or(tok_slice.len());
            if end > 0 {
                out.push_str(REDACTED_MARKER);
            }
            cursor = prefix_end + ws_len + end;
        }
    }
    out.push_str(&input[cursor..]);
    out
}

fn redact_google_api_keys(input: &str) -> String {
    const PREFIX: &str = "AIza";
    let mut out = String::with_capacity(input.len());
    let mut cursor = 0;
    while let Some(rel) = input[cursor..].find(PREFIX) {
        let start = cursor + rel;
        let after_prefix = &input[start + PREFIX.len()..];
        let tail_len = after_prefix
            .bytes()
            .take_while(|b| b.is_ascii_alphanumeric() || *b == b'-' || *b == b'_')
            .count();
        if is_key_boundary(input, start) && tail_len >= 20 {
            out.push_str(&input[cursor..start]);
            out.push_str(REDACTED_MARKER);
            cursor = start + PREFIX.len() + tail_len;
        } else {
            let next = start + PREFIX.len();
            out.push_str(&input[cursor..next]);
            cursor = next;
        }
    }
    out.push_str(&input[cursor..]);
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use reqwest::header::HeaderValue;

    #[test]
    fn maps_http_statuses_and_retry_after() {
        let empty = HeaderMap::new();
        assert!(matches!(
            CoreError::from_http(
                StatusCode::BAD_REQUEST,
                &empty,
                r#"{"error":{"status":"INVALID_ARGUMENT","message":"bad field"}}"#
            ),
            CoreError::BadRequest { detail } if detail == "INVALID_ARGUMENT: bad field"
        ));
        assert!(matches!(
            CoreError::from_http(StatusCode::UNAUTHORIZED, &empty, ""),
            CoreError::Unauthorized { .. }
        ));
        assert!(matches!(
            CoreError::from_http(StatusCode::FORBIDDEN, &empty, "denied"),
            CoreError::Forbidden { detail } if detail == "denied"
        ));
        assert!(matches!(
            CoreError::from_http(StatusCode::GATEWAY_TIMEOUT, &empty, ""),
            CoreError::Timeout
        ));
        assert!(matches!(
            CoreError::from_http(StatusCode::SERVICE_UNAVAILABLE, &empty, "busy"),
            CoreError::Network { .. }
        ));

        let mut headers = HeaderMap::new();
        headers.insert(reqwest::header::RETRY_AFTER, HeaderValue::from_static("42"));
        assert_eq!(
            CoreError::from_http(StatusCode::TOO_MANY_REQUESTS, &headers, ""),
            CoreError::RateLimited {
                retry_after_seconds: Some(42)
            }
        );

        headers.insert(
            reqwest::header::RETRY_AFTER,
            HeaderValue::from_static("not-a-num"),
        );
        assert_eq!(
            CoreError::from_http(StatusCode::TOO_MANY_REQUESTS, &headers, ""),
            CoreError::RateLimited {
                retry_after_seconds: None
            }
        );
    }

    #[test]
    fn sanitizes_api_key_query_param() {
        let raw = "error sending request for url (https://example.com/v1?key=SECRET123&alt=sse)";
        assert_eq!(
            sanitize_error_text(raw),
            "error sending request for url ([REDACTED_URL]"
        );
        let auth = "Authorization: Bearer dummy_bearer_tok, access_token=tok_xyz;";
        assert_eq!(
            sanitize_error_text(auth),
            "Authorization: Bearer [REDACTED], access_token=[REDACTED];"
        );
        assert_eq!(
            sanitize_error_text("X-Goog-Api-Key: sec_val&API_KEY=abc&monkey=keep Bearer  tok2"),
            "X-Goog-Api-Key: [REDACTED]&API_KEY=[REDACTED]&monkey=keep Bearer  [REDACTED]"
        );
        assert_eq!(sanitize_error_text("cupbearer safe"), "cupbearer safe");
        assert_eq!(
            sanitize_error_text("Bearer\ttok_tab bearer\t tok_mix"),
            "Bearer\t[REDACTED] bearer\t [REDACTED]"
        );
        assert_eq!(
            sanitize_error_text("bearer_token safe cupbearer\tsafe"),
            "bearer_token safe cupbearer\tsafe"
        );
    }

    #[test]
    fn redacts_urls_echoed_in_server_error_messages() {
        let msg = "failed https://upload.example/private-session?upload_id=secret and HTTPS://example.test/second?arbitrary=other done";
        assert_eq!(
            sanitize_error_text(msg),
            "failed [REDACTED_URL] and [REDACTED_URL] done"
        );
        let body = serde_json::json!({
            "error": {"status": "INVALID_ARGUMENT", "message": msg}
        });
        let error = CoreError::from_http(
            StatusCode::BAD_REQUEST,
            &HeaderMap::new(),
            &body.to_string(),
        );
        let text = format!("{error:?} {error}");
        assert!(!text.contains("private-session"));
        assert!(!text.contains("secret"));
        assert!(!text.contains("other"));
        assert!(text.contains("[REDACTED_URL]"));
    }

    #[test]
    fn parses_http_date_retry_after_and_array_error() {
        let mut headers = HeaderMap::new();
        headers.insert(
            reqwest::header::RETRY_AFTER,
            HeaderValue::from_static("Thu, 01 Jan 1970 00:00:00 GMT"),
        );
        assert_eq!(parse_retry_after(&headers), Some(0));

        headers.insert(
            reqwest::header::RETRY_AFTER,
            HeaderValue::from_static("Fri, 31 Dec 2099 23:59:59 GMT"),
        );
        assert!(parse_retry_after(&headers).is_some_and(|s| s > 0));
        assert_eq!(parse_retry_after_str("999999999999"), Some(i32::MAX));
        assert_eq!(parse_retry_after_str("1e20"), Some(i32::MAX));
        assert_eq!(parse_retry_after_str("Sun, 31 Feb 2099 00:00:00 GMT"), None);
        assert_eq!(parse_retry_after_str("Thu, 01 Jan 2099 -5:00:00 GMT"), None);
        assert!(parse_retry_after_str("Fri, 29 Feb 2096 00:00:00 GMT").is_some());
        assert_eq!(days_from_civil(1970, 1, 1), 0);
        assert_eq!(days_from_civil(2026, 12, 17), 20_804);

        let arr_err = CoreError::from_http(
            StatusCode::BAD_REQUEST,
            &HeaderMap::new(),
            r#"[{"error":{"status":"INVALID_ARGUMENT","message":"bad stream"}}]"#,
        );
        assert!(matches!(
            arr_err,
            CoreError::BadRequest { detail } if detail == "INVALID_ARGUMENT: bad stream"
        ));
        let rl = serde_json::json!({
            "code": 429,
            "status": "RESOURCE_EXHAUSTED",
            "message": "slow"
        });
        assert!(matches!(
            CoreError::from_api_error_value(&rl, "fallback"),
            CoreError::RateLimited {
                retry_after_seconds: None
            }
        ));
        let auth = crate::types::FfiAuthContext {
            api_key: Some("super-secret-api-token".to_owned()),
            drive_access_token: Some("super-secret-drive-token".to_owned()),
        };
        let dbg = format!("{auth:?}");
        assert!(!dbg.contains("super-secret"));
        assert!(dbg.contains("[REDACTED]"));

        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": 8, "message": "grpc quota"}),
                "fallback"
            ),
            CoreError::RateLimited {
                retry_after_seconds: None
            }
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": 16, "message": "bad token"}),
                "fallback"
            ),
            CoreError::Unauthorized { detail } if detail == "bad token"
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": 401, "message": "bad key=xyz"}),
                "fallback"
            ),
            CoreError::Unauthorized { detail } if detail == "bad key=[REDACTED]"
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": "safety", "message": "Input blocked: policy"}),
                "fallback"
            ),
            CoreError::BadRequest { detail } if detail == "safety: Input blocked: policy"
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": "invalid_request", "message": "bad param"}),
                "fallback"
            ),
            CoreError::BadRequest { detail } if detail == "invalid_request: bad param"
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": "authentication", "message": "invalid key"}),
                "fallback"
            ),
            CoreError::Unauthorized { .. }
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": "payment_required", "message": "no credit"}),
                "fallback"
            ),
            CoreError::Forbidden { .. }
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": "rate_limit_exceeded", "message": "slow down"}),
                "fallback"
            ),
            CoreError::RateLimited {
                retry_after_seconds: None
            }
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": "service_unavailable", "message": "busy"}),
                "fallback"
            ),
            CoreError::Network { .. }
        ));
        assert!(matches!(
            CoreError::from_api_error_value(&serde_json::json!({"code": 1}), "fallback"),
            CoreError::Cancelled { partial_text } if partial_text.is_empty()
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"code": "cancelled", "message": "stopped"}),
                "fallback"
            ),
            CoreError::Cancelled { .. }
        ));
        assert!(matches!(
            CoreError::from_api_error_value(
                &serde_json::json!({"status": "CANCELLED", "message": "aborted"}),
                "fallback"
            )
            .with_partial_text("saved so far".to_owned()),
            CoreError::Cancelled { partial_text } if partial_text == "saved so far"
        ));
        assert!(matches!(
            CoreError::BadRequest {
                detail: "bad".to_owned()
            }
            .with_partial_text("ignored".to_owned()),
            CoreError::BadRequest { detail } if detail == "bad"
        ));

        let headers = HeaderMap::new();
        let err = CoreError::from_http(
            StatusCode::BAD_REQUEST,
            &headers,
            r#"{"errors":[{"code":"invalid_request","message":"bad field"}]}"#,
        );
        assert!(matches!(
            err,
            CoreError::BadRequest { detail } if detail == "invalid_request: bad field"
        ));
        let empty_status = CoreError::from_http(
            StatusCode::BAD_REQUEST,
            &headers,
            r#"{"error":{"status":"  ","message":"plain msg"}}"#,
        );
        assert!(matches!(
            empty_status,
            CoreError::BadRequest { detail } if detail == "plain msg"
        ));

        assert!(is_valid_token_header("test-key_123.xyz"));
        assert!(!is_valid_token_header(""));
        assert!(!is_valid_token_header("abc def"));
        assert!(!is_valid_token_header("abc\r\ndef"));
        assert!(!is_valid_token_header("abc\u{200b}def"));
    }

    #[tokio::test]
    async fn reqwest_builder_error_is_non_retryable_bad_request() {
        let client = reqwest::Client::new();
        let err = client
            .get("http://127.0.0.1")
            .header("x-test", "bad\nval")
            .send()
            .await
            .unwrap_err();
        let mapped = CoreError::from_reqwest(err);
        assert!(matches!(mapped, CoreError::BadRequest { .. }), "{mapped:?}");
        assert!(!mapped.is_retryable());
    }

    #[tokio::test]
    async fn reqwest_errors_never_expose_session_urls() {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        drop(listener);
        let err = reqwest::Client::new()
            .get(format!("http://{addr}/upload?upload_id=session-secret"))
            .send()
            .await
            .unwrap_err();
        assert!(err.url().is_some());
        let mapped = CoreError::from_reqwest(err);
        assert!(matches!(mapped, CoreError::Network { .. }));
        let rendered = format!("{mapped:?} {mapped}");
        assert!(!rendered.contains("session-secret"));
        assert!(!rendered.contains("upload_id"));
        assert!(!rendered.contains(&addr.to_string()));
    }

    #[test]
    fn api_error_trims_status_and_maps_other_4xx() {
        let padded = serde_json::json!({"status": " RESOURCE_EXHAUSTED ", "message": "slow"});
        assert!(matches!(
            CoreError::from_api_error_value(&padded, "fb"),
            CoreError::RateLimited { .. }
        ));
        let gone = serde_json::json!({"code": 410, "message": "gone"});
        assert!(matches!(
            CoreError::from_api_error_value(&gone, "fb"),
            CoreError::BadRequest { .. }
        ));
        let unauth = serde_json::json!({"code": 401, "message": "no"});
        assert!(matches!(
            CoreError::from_api_error_value(&unauth, "fb"),
            CoreError::Unauthorized { .. }
        ));
    }

    #[test]
    fn redacts_bare_api_keys_and_extra_token_params() {
        let bare = "invalid API key AIzaSyD_example_1234567890abcdef. Please check.";
        assert_eq!(
            sanitize_error_text(bare),
            "invalid API key [REDACTED]. Please check."
        );
        let embedded = "prefixAIzaSyD_example_1234567890abcdef";
        assert_eq!(sanitize_error_text(embedded), embedded);
        let short = "AIzaShort1234";
        assert_eq!(sanitize_error_text(short), short);
        let params = concat!(
            "refresh_token=rt1 client_secret=cs2 id_token=it3 ",
            "api-key=ak4 session_token=st5 upload_token=ut6",
        );
        assert_eq!(
            sanitize_error_text(params),
            concat!(
                "refresh_token=[REDACTED] client_secret=[REDACTED] id_token=[REDACTED] ",
                "api-key=[REDACTED] session_token=[REDACTED] upload_token=[REDACTED]",
            )
        );
    }
}
