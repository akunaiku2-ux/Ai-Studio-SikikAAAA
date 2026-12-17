package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.ToolsConfig
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryBucketsTest {
    @Test fun groupsByLocalDayAndSortsNewestFirst() {
        val zone = ZoneId.of("Asia/Jakarta")
        fun session(id: String, time: String) = ChatSession(id, id, "test", null, RunSettings(), ToolsConfig(), Instant.parse(time).toEpochMilli(), null)
        val grouped = groupHistory(listOf(
            session("older", "2026-12-09T18:00:00Z"), session("yesterday", "2026-12-15T18:00:00Z"),
            session("today", "2026-12-16T17:00:00Z"), session("week", "2026-12-10T17:00:00Z"),
        ), LocalDate.of(2026, 12, 17), zone)
        assertEquals(HistoryBucket.entries, grouped.keys.toList())
        assertEquals(listOf("today", "yesterday", "week", "older"), grouped.values.flatten().map { it.id })
    }
}
