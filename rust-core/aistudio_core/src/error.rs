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
    None
}

fn extract_api_error_message(body: &str) -> Option<String> {
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Ok(val) = serde_json::from_str::<Value>(trimmed) {
        if let Some(msg) = val
            .get("error")
            .and_then(|e| e.get("message"))
            .and_then(Value::as_str)
        {
            if let Some(status) = val
                .get("error")
                .and_then(|e| e.get("status"))
                .and_then(Value::as_str)
            {
                return Some(format!("{status}: {msg}"));
            }
            return Some(msg.to_owned());
        }
        if let Some(msg) = val.get("message").and_then(Value::as_str) {
            return Some(msg.to_owned());
        }
    }
    let truncated: String = trimmed.chars().take(512).collect();
    Some(truncated)
}

/// Strip potential `key=...` query tokens from error text so secrets are never surfaced in logs.
pub fn sanitize_error_text(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(pos) = rest.find("key=") {
        out.push_str(&rest[..pos]);
        out.push_str("key=[REDACTED]");
        let after = &rest[pos + 4..];
        let end = after
            .find(|c: char| c == '&' || c.is_whitespace() || c == ')' || c == '"')
            .unwrap_or(after.len());
        rest = &after[end..];
    }
    out.push_str(rest);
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
    }
}
