package app.aistudio.mobile.contract

/* ---------- Error (dipetakan ke pesan Indonesia di UI) ---------- */
sealed class CoreError(message: String) : Exception(message) {
    class BadRequest(val detail: String) : CoreError(detail) // 400
    class Unauthorized(val detail: String) : CoreError(detail) // 401 (Drive: auto-refresh di platform)
    class Forbidden(val detail: String) : CoreError(detail) // 403
    class RateLimited(val retryAfterSeconds: Int?) : CoreError("429") // 429 kuota
    class Network(val detail: String) : CoreError(detail)
    class Timeout : CoreError("timeout")
    class Cancelled(val partialText: String) : CoreError("cancelled") // teks parsial tetap aman
    class Parse(val detail: String) : CoreError(detail)
    class Internal(val detail: String) : CoreError(detail)
}
