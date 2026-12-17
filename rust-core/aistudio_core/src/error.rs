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
        if err.is_timeout() {
            Self::Timeout
        } else if err.is_decode() {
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
}

pub fn parse_retry_after(headers: &HeaderMap) -> Option<i32> {
    let raw = headers
        .get(reqwest::header::RETRY_AFTER)?
        .to_str()
        .ok()?
        .trim();
    if let Ok(secs) = raw.parse::<i64>() {
        return i32::try_from(secs.max(0)).ok();
    }
    if let Ok(secs_f) = raw.parse::<f64>() {
        if secs_f.is_finite() && secs_f >= 0.0 {
            return i32::try_from(secs_f.ceil() as i64).ok();
        }
    }
    parse_imf_fixdate_delay_secs(raw)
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
        || !(1..=31).contains(&day)
        || !(1970..=9999).contains(&year)
    {
        return None;
    }
    let mut tparts = time.split(':');
    let hour: i64 = tparts.next()?.parse().ok()?;
    let min: i64 = tparts.next()?.parse().ok()?;
    let sec: i64 = tparts.next()?.parse().ok()?;
    if tparts.next().is_some() || hour > 23 || min > 59 || sec > 60 {
        return None;
    }
    let days = days_from_civil(year, mon, day);
    let target = days * 86_400 + hour * 3_600 + min * 60 + sec.min(59);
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

fn extract_api_error_message(body: &str) -> Option<String> {
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Ok(val) = serde_json::from_str::<Value>(trimmed) {
        let root = val.as_array().and_then(|arr| arr.first()).unwrap_or(&val);
        if let Some(msg) = root
            .get("error")
            .and_then(|e| e.get("message"))
            .and_then(Value::as_str)
        {
            if let Some(status) = root
                .get("error")
                .and_then(|e| e.get("status"))
                .and_then(Value::as_str)
            {
                return Some(format!("{status}: {msg}"));
            }
            return Some(msg.to_owned());
        }
        if let Some(msg) = root.get("message").and_then(Value::as_str) {
            return Some(msg.to_owned());
        }
    }
    let truncated: String = trimmed.chars().take(512).collect();
    Some(truncated)
}

/// Strip potential secret tokens (`key=...`, `access_token=...`, `Bearer ...`) from error text
/// so credentials are never surfaced in UI strings or logs.
pub fn sanitize_error_text(input: &str) -> String {
    let step1 = redact_param_value(input, "key=");
    let step2 = redact_param_value(&step1, "access_token=");
    redact_bearer_token(&step2)
}

fn is_token_delimiter(c: char) -> bool {
    c.is_whitespace() || matches!(c, '&' | ')' | '"' | '\'' | ',' | '}' | ']' | '>' | ';')
}

fn redact_param_value(input: &str, needle: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(pos) = rest.find(needle) {
        out.push_str(&rest[..pos]);
        out.push_str(needle);
        out.push_str("[REDACTED]");
        let after = &rest[pos + needle.len()..];
        let end = after.find(is_token_delimiter).unwrap_or(after.len());
        rest = &after[end..];
    }
    out.push_str(rest);
    out
}

fn redact_bearer_token(input: &str) -> String {
    const PREFIX: &str = "bearer ";
    let lower = input.to_ascii_lowercase();
    let mut out = String::with_capacity(input.len());
    let mut cursor = 0;
    while let Some(rel) = lower[cursor..].find(PREFIX) {
        let start = cursor + rel;
        out.push_str(&input[cursor..start + PREFIX.len()]);
        out.push_str("[REDACTED]");
        let after = &input[start + PREFIX.len()..];
        let end = after.find(is_token_delimiter).unwrap_or(after.len());
        cursor = start + PREFIX.len() + end;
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
            "error sending request for url (https://example.com/v1?key=[REDACTED]&alt=sse)"
        );
        let auth = "Authorization: Bearer dummy_bearer_tok, access_token=tok_xyz;";
        assert_eq!(
            sanitize_error_text(auth),
            "Authorization: Bearer [REDACTED], access_token=[REDACTED];"
        );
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
    }
}
