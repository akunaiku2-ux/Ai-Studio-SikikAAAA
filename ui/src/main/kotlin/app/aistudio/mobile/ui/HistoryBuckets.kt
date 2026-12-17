package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatSession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal enum class HistoryBucket(val label: Int) {
    TODAY(R.string.history_today), YESTERDAY(R.string.history_yesterday), WEEK(R.string.history_week), OLDER(R.string.history_older),
}

internal fun groupHistory(sessions: List<ChatSession>, today: LocalDate, zone: ZoneId): Map<HistoryBucket, List<ChatSession>> =
    sessions.sortedByDescending { it.updatedAtMillis }.groupBy { session ->
        val date = Instant.ofEpochMilli(session.updatedAtMillis).atZone(zone).toLocalDate()
        when {
            date >= today -> HistoryBucket.TODAY
            date == today.minusDays(1) -> HistoryBucket.YESTERDAY
            date >= today.minusDays(6) -> HistoryBucket.WEEK
            else -> HistoryBucket.OLDER
        }
    }
