package app.aistudio.mobile.ui

import android.Manifest
import app.aistudio.mobile.contract.ChatSession
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.LiveEvent
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.ToolsConfig
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// Helper murni Live dan riwayat: pemetaan galat Live, izin kontekstual,
// reducer transkrip Live, label tool aktif, dan pengelompokan riwayat
// berdasarkan tanggal lokal — semuanya sebelumnya tanpa tes langsung.
class LiveAndHistoryPureFunctionsTest {

    @Test fun liveErrorMessagesMapEveryErrorKindSafely() {
        assertEquals(R.string.chat_auth_error, liveErrorMessage(CoreError.Unauthorized("secret")))
        assertEquals(R.string.chat_auth_error, liveErrorMessage(CoreError.Forbidden("secret")))
        assertEquals(R.string.chat_network_error, liveErrorMessage(CoreError.Network("secret")))
        assertEquals(R.string.chat_network_error, liveErrorMessage(CoreError.Timeout()))
        assertEquals(R.string.chat_quota_error, liveErrorMessage(CoreError.RateLimited(3)))
        assertEquals(R.string.live_connection_error, liveErrorMessage(CoreError.BadRequest("secret")))
        assertEquals(R.string.live_connection_error, liveErrorMessage(IllegalStateException("secret")))
    }

    @Test fun livePermissionsRequestAudioAlwaysAndCameraOnlyForVideo() {
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), livePermissions(video = false))
        assertEquals(
            listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA),
            livePermissions(video = true),
        )
    }

    @Test fun transcriptReducerAppendsTrimsAndResetsInterruption() {
        var state = LiveTranscript(interrupted = true)
        for (index in 0 until 205) {
            state = state.apply(LiveEvent.Transcript("line-$index", fromUser = index % 2 == 0))
        }
        assertEquals(200, state.lines.size)
        assertEquals("line-5", state.lines.first().text)
        assertEquals("line-204", state.lines.last().text)
        assertTrue(!state.interrupted)

        assertTrue(state.apply(LiveEvent.Interrupted).interrupted)
        val error = CoreError.Network("secret")
        assertEquals(error, state.apply(LiveEvent.Failed(error)).failure)
        assertSame(state, state.apply(LiveEvent.AudioChunk(byteArrayOf(1))))
        assertSame(state, state.apply(LiveEvent.TurnComplete))
    }

    @Test fun activeToolLabelsFollowFixedOrderAndJsonPresence() {
        assertEquals(emptyList<Int>(), activeToolLabels(ToolsConfig()))
        assertEquals(
            listOf(R.string.run_search, R.string.run_maps, R.string.run_url, R.string.run_code, R.string.run_functions),
            activeToolLabels(
                ToolsConfig(
                    googleSearch = true, googleMaps = true, urlContext = true,
                    codeExecution = true, functionDeclarationsJson = "[]",
                ),
            ),
        )
        assertEquals(
            listOf(R.string.run_url),
            activeToolLabels(ToolsConfig(urlContext = true, functionDeclarationsJson = "  ")),
        )
    }

    private fun session(id: String, instant: String) = ChatSession(
        id = id, title = id, model = "model", systemInstruction = null,
        settings = RunSettings(), tools = ToolsConfig(),
        updatedAtMillis = Instant.parse(instant).toEpochMilli(), driveFileId = null,
    )

    @Test fun historyGroupsByLocalDateInDescendingOrder() {
        val today = LocalDate.of(2026, 12, 22)
        val utc = ZoneId.of("UTC")
        val sessions = listOf(
            session("older", "2026-12-15T12:00:00Z"),
            session("week-old", "2026-12-16T12:00:00Z"),
            session("today-early", "2026-12-22T01:00:00Z"),
            session("yesterday", "2026-12-21T23:59:00Z"),
            session("today-late", "2026-12-22T20:00:00Z"),
            session("future", "2026-12-25T00:00:00Z"),
        )
        val grouped = groupHistory(sessions, today, utc)
        assertEquals(listOf("future", "today-late", "today-early"), grouped.getValue(HistoryBucket.TODAY).map { it.id })
        assertEquals(listOf("yesterday"), grouped.getValue(HistoryBucket.YESTERDAY).map { it.id })
        assertEquals(listOf("week-old"), grouped.getValue(HistoryBucket.WEEK).map { it.id })
        assertEquals(listOf("older"), grouped.getValue(HistoryBucket.OLDER).map { it.id })
    }

    @Test fun historyBucketUsesTheGivenZone() {
        val today = LocalDate.of(2026, 12, 22)
        val sessions = listOf(session("edge", "2026-12-21T23:30:00Z"))
        // Di UTC: 21 Des 23:30 = kemarin. Di Asia/Jakarta (UTC+7): 22 Des 06:30 = hari ini.
        assertEquals(
            listOf("edge"),
            groupHistory(sessions, today, ZoneId.of("UTC")).getValue(HistoryBucket.YESTERDAY).map { it.id },
        )
        assertEquals(
            listOf("edge"),
            groupHistory(sessions, today, ZoneId.of("Asia/Jakarta")).getValue(HistoryBucket.TODAY).map { it.id },
        )
    }
}
