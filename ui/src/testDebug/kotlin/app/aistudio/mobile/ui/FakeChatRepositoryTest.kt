package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.Part
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class FakeChatRepositoryTest {
    @Test fun draftsAndSessionsAreIsolatedAcrossAccounts() = runBlocking {
        val active = MutableStateFlow<String?>("first")
        val fake = FakeChatRepository(active, CatalogScenario.NORMAL)
        val session = fake.createSession("demo")
        fake.saveDraft(session.id, "private demo draft")
        active.value = "second"
        assertTrue(fake.sessions().first().isEmpty())
        assertEquals("", fake.loadDraft(session.id))
        fake.saveDraft(session.id, "wrong account write")
        assertEquals("", fake.loadDraft(session.id))
        active.value = "first"
        assertEquals(listOf(session), fake.sessions().first())
        assertEquals("private demo draft", fake.loadDraft(session.id))
    }

    @Test fun draftWritesAfterDeletionOrWithoutAccountAreIgnored() = runBlocking {
        val active = MutableStateFlow<String?>("first")
        val fake = FakeChatRepository(active, CatalogScenario.NORMAL)
        val session = fake.createSession("demo")
        fake.saveDraft(session.id, "before deletion")
        fake.deleteSession(session.id)
        fake.saveDraft(session.id, "late write")
        assertEquals("", fake.loadDraft(session.id))
        active.value = null
        fake.saveDraft(session.id, "no account")
        assertEquals("", fake.loadDraft(session.id))
        active.value = "first"
        assertTrue(fake.sessions().first().isEmpty())
        assertEquals("", fake.loadDraft(session.id))
    }

    @Test fun failureCommitsPartialMessageWithoutStreamingFlag() = runBlocking {
        val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.FAILURE)
        val session = fake.createSession("demo")
        val events = fake.send(session.id, "halo", emptyList()).toList()
        val failure = events.last() as ChatUiEvent.Failure
        assertTrue(failure.error is CoreError.Network)
        assertEquals(failure.partial, fake.messages(session.id).first().last())
        assertFalse(fake.messages(session.id).first().last().isStreaming)
    }
    @Test fun editingPreservesAttachmentsAndRemovesLaterTurns() = runBlocking {
        val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.NORMAL)
        val session = fake.createSession("demo")
        val attachment = Part.FileData("image/png", "demo://image")
        fake.send(session.id, "original", listOf(attachment)).toList()
        fake.send(session.id, "later", emptyList()).toList()
        val before = fake.messages(session.id).first()
        fake.editAndRerun(session.id, before.first().id, "edited").toList()
        val after = fake.messages(session.id).first()
        assertEquals(2, after.size)
        assertEquals(listOf(Part.Text("edited"), attachment), after.first().parts)
        assertEquals("model", after.last().role)
        assertTrue(after.none { it.parts.contains(Part.Text("later")) })
    }

    @Test fun regenerationReplacesTargetAndFollowingTurns() = runBlocking {
        val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.NORMAL)
        val session = fake.createSession("demo")
        fake.send(session.id, "first", emptyList()).toList()
        fake.send(session.id, "second", emptyList()).toList()
        val before = fake.messages(session.id).first()
        fake.regenerate(session.id, before[1].id).toList()
        val after = fake.messages(session.id).first()
        assertEquals(2, after.size)
        assertEquals(before.first(), after.first())
        assertNotEquals(before[1].id, after[1].id)
        assertEquals("model", after[1].role)
    }
    @Test fun tokenRetryIsIdempotentAndScopedToSession() = runBlocking {
        val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.NORMAL)
        val a = fake.createSession("demo")
        val b = fake.createSession("demo")
        fake.send(a.id, "same", emptyList(), "token").toList()
        fake.send(a.id, "same", emptyList(), "token").toList()
        fake.send(b.id, "same", emptyList(), "token").toList()
        val first = fake.messages(a.id).first().filter { it.role == "user" }
        val second = fake.messages(b.id).first().filter { it.role == "user" }
        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertEquals("token", first.single().clientSubmissionId)
        assertEquals("token", second.single().clientSubmissionId)
    }
    @Test fun concurrentTokenRetriesPersistOneUserMessageAndSurviveCancellation() = runBlocking {
        val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.SLOW)
        val session = fake.createSession("demo")
        val events = (1..8).map {
            async(Dispatchers.Default) { fake.send(session.id, "same", emptyList(), "token").first() }
        }.awaitAll()
        val user = fake.messages(session.id).first().filter { it.role == "user" }
        assertEquals(1, user.size)
        assertEquals("token", user.single().clientSubmissionId)
        assertTrue(events.all { it is ChatUiEvent.Message && it.message.id == user.single().id })
    }
    @Test fun stoppingOneRemainingStreamAfterAnotherFinishesStopsOnlyItsOwnResponse() = runBlocking {
        withTimeout(10_000) {
            val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.NORMAL)
            val session = fake.createSession("demo")
            val firstChunk = CompletableDeferred<Unit>()
            val secondChunk = CompletableDeferred<Unit>()
            val releaseSecond = CompletableDeferred<Unit>()
            val firstEvents = CopyOnWriteArrayList<ChatUiEvent>()
            val secondEvents = CopyOnWriteArrayList<ChatUiEvent>()
            val first = async(Dispatchers.Default) {
                fake.send(session.id, "first", emptyList()).collect { event ->
                    firstEvents.add(event)
                    if (event is ChatUiEvent.Message && event.message.role == "model") firstChunk.complete(Unit)
                }
            }
            val second = async(Dispatchers.Default) {
                fake.send(session.id, "second", emptyList()).collect { event ->
                    secondEvents.add(event)
                    if (event is ChatUiEvent.Message && event.message.role == "model" && !secondChunk.isCompleted) {
                        secondChunk.complete(Unit)
                        releaseSecond.await()
                    }
                }
            }
            try {
                firstChunk.await()
                secondChunk.await()
                first.await()
                fake.stop(session.id)
                releaseSecond.complete(Unit)
                second.await()
                fun lastText(events: List<ChatUiEvent>): String = events.filterIsInstance<ChatUiEvent.Message>()
                    .map { it.message }.last { it.role == "model" }.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                assertEquals("Ini respons demo. Tidak ada permintaan jaringan. Silakan coba lagi.", lastText(firstEvents))
                assertEquals("Ini respons demo.", lastText(secondEvents))
            } finally {
                releaseSecond.complete(Unit)
                first.cancel()
                second.cancel()
            }
        }
    }

    @Test fun stopMarksAllOverlappingStreamsInTheSameSession() = runBlocking {
        withTimeout(10_000) {
            val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.NORMAL)
            val session = fake.createSession("demo")
            val entered = List(2) { CompletableDeferred<Unit>() }
            val release = CompletableDeferred<Unit>()
            val captured = List(2) { CopyOnWriteArrayList<ChatUiEvent>() }
            val jobs = (0..1).map { index -> async(Dispatchers.Default) {
                fake.send(session.id, "turn $index", emptyList()).collect { event ->
                    captured[index].add(event)
                    if (event is ChatUiEvent.Message && event.message.role == "model" && !entered[index].isCompleted) {
                        entered[index].complete(Unit)
                        release.await()
                    }
                }
            } }
            try {
                entered.forEach { it.await() }
                fake.stop(session.id)
                release.complete(Unit)
                jobs.awaitAll()
                captured.forEach { events ->
                    val result = events.filterIsInstance<ChatUiEvent.Message>().map { it.message }.last { it.role == "model" }
                    assertEquals("Ini respons demo.", result.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
                    assertFalse(result.isStreaming)
                }
            } finally {
                release.complete(Unit)
                jobs.forEach { it.cancel() }
            }
        }
    }

    @Test fun concurrentSessionCreationGeneratesUniqueIds() = runBlocking {
        val fake = FakeChatRepository(MutableStateFlow<String?>("first"), CatalogScenario.NORMAL)
        val sessions = (1..200).map { async(Dispatchers.Default) { fake.createSession("demo") } }.awaitAll()
        assertEquals(200, sessions.map { it.id }.toSet().size)
        assertEquals(200, fake.sessions().first().size)
    }

}
