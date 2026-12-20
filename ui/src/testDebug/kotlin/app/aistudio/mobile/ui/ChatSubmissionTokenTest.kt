package app.aistudio.mobile.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import app.aistudio.mobile.contract.ChatMessage
import app.aistudio.mobile.contract.ChatRepository
import app.aistudio.mobile.contract.ChatUiEvent
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.UiDependencies
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import android.app.Activity
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatSubmissionTokenTest {
    @get:Rule val compose = createComposeRule()
    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun lateAckFromIdenticalPreviousAttemptDoesNotClearNewDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val tokens = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<Channel<ChatUiEvent>>()
        var session = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String): kotlinx.coroutines.flow.Flow<ChatUiEvent> {
                    session = sessionId
                    tokens.add(clientSubmissionId)
                    return Channel<ChatUiEvent>(Channel.UNLIMITED).also { events.add(it) }.receiveAsFlow()
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("identical")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { events.size == 1 }
        compose.runOnIdle { events[0].close() }
        compose.waitUntil(10_000) { !compose.onNodeWithText(label(R.string.send_chat)).fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { tokens.size == 2 }
        assertNotEquals(tokens[0], tokens[1])
        fun ack(id: String, token: String) = ChatUiEvent.Message(ChatMessage(id, session, "user", listOf(Part.Text("identical")), null, emptyList(), 1, clientSubmissionId = token))
        runBlocking { events[1].send(ack("old", tokens[0])) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("identical").fetchSemanticsNodes().size >= 2 }
        input.assertTextContains("identical")
        runBlocking { events[1].send(ack("new", tokens[1])) }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
        events[1].close()
    }
    @Test fun persistedAckAfterStopStillClearsMatchingUnchangedDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
                override suspend fun stop(sessionId: String) = Unit
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Pending confirmation")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        compose.onNodeWithText(label(R.string.stop_chat)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.send_chat)).fetchSemanticsNodes().isNotEmpty() }
        input.assertTextContains("Pending confirmation")
        compose.runOnIdle { history.value = listOf(ChatMessage("user", session, "user", listOf(Part.Text("Pending confirmation")), null, emptyList(), 1, clientSubmissionId = token)) }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
    }
    @Test fun ackDoesNotEraseAReeditedDraftThatReturnsToTheSameText() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val events = Channel<ChatUiEvent>(Channel.UNLIMITED)
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String): kotlinx.coroutines.flow.Flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    return events.receiveAsFlow()
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Same text")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        input.performTextClearance()
        input.performTextInput("Same text")
        runBlocking { events.send(ChatUiEvent.Message(ChatMessage("user", session, "user", listOf(Part.Text("Same text")), null, emptyList(), 1, clientSubmissionId = token))) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Same text").fetchSemanticsNodes().size >= 2 }
        input.assertTextContains("Same text")
        events.close()
    }
    @Test fun pendingTokenRestoresAndAcknowledgesUnchangedDraftFromHistory() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Restorable draft")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { history.value = listOf(ChatMessage("user", session, "user", listOf(Part.Text("Restorable draft")), null, emptyList(), 1, clientSubmissionId = token)) }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
    }

    @Test fun pendingTokenRestorationDoesNotEraseDraftEditedAfterSend() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Original")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        input.performTextClearance()
        input.performTextInput("Original")
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { history.value = listOf(ChatMessage("user", session, "user", listOf(Part.Text("Original")), null, emptyList(), 1, clientSubmissionId = token)) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Original").fetchSemanticsNodes().size >= 2 }
        input.assertTextContains("Original")
    }

    // Issue #307: token pending adalah milik pasangan (akun, sesi) yang
    // mengirimnya. Berpindah akun tidak boleh membuangnya, dan ack yang
    // tiba saat akun lain aktif tidak boleh membersihkan apa pun.
    @Test fun pendingTokenSurvivesAccountSwitchRoundTripAndAckClearsDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Switch draft")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        // Berpindah ke akun kedua: state prompts akun pertama dipertahankan
        // registry per-akun, bukan dibuang; composer akun kedua bersih.
        compose.runOnIdle { runBlocking { base.accounts.switchTo("secondary") } }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithContentDescription(label(R.string.new_chat)).fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() }
        }
        // Ack milik akun pertama yang tiba saat akun kedua aktif tidak
        // boleh menyentuh composer akun kedua (sesi berbeda); StateFlow
        // akan memutar ulangnya nanti saat akun pertama kembali aktif.
        compose.runOnIdle {
            history.value = listOf(ChatMessage("user", session, "user", listOf(Part.Text("Switch draft")), null, emptyList(), 1, clientSubmissionId = token))
        }
        compose.waitForIdle()
        // Kembali ke akun pertama: draf dan token pending pulih; ack dari
        // histori (StateFlow memutar ulang nilai terakhir) membersihkannya.
        compose.runOnIdle { runBlocking { base.accounts.switchTo("primary") } }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
    }

    // Issue #307: sign-out melupakan state prompts akun (holder.removeState),
    // sehingga token lama yang basi tidak dapat membersihkan draf baru
    // berteks sama di sesi baru setelah masuk kembali.
    @Test fun staleTokenAfterSignOutAndReSignInDoesNotClearNewDraft() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val history = MutableStateFlow<List<ChatMessage>>(emptyList())
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = history
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
            }
        }
        compose.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Signed out draft")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        val staleSession = session
        val staleToken = token
        // Sign-out kedua akun lalu sign-in kembali: daftar akun demo pulih,
        // tetapi state prompts akun lama sudah dilupakan registry.
        // Choreography mengikuti ChatAccountRestorationTest: setelah
        // sign-out composer akun aktif hilang; setelah sign-in belum ada
        // sesi terpilih sehingga composer baru muncul sesudah new_chat.
        compose.runOnIdle { runBlocking { base.accounts.signOut("primary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { runBlocking { base.accounts.signOut("secondary") } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.no_active_account)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { runBlocking { base.accounts.signIn(Robolectric.buildActivity(Activity::class.java).setup().get()).getOrThrow() } }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(label(R.string.new_chat)).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText(label(R.string.chat_start)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(R.string.composer_hint)).fetchSemanticsNodes().isNotEmpty() }
        val freshInput = compose.onNodeWithText(label(R.string.composer_hint))
        freshInput.performTextInput("Signed out draft")
        // Ack basi (sesi+token lama) tiba di sesi baru: draf baru tetap utuh.
        compose.runOnIdle {
            history.value = listOf(ChatMessage("user", staleSession, "user", listOf(Part.Text("Signed out draft")), null, emptyList(), 1, clientSubmissionId = staleToken))
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Signed out draft").fetchSemanticsNodes().size >= 2 }
        freshInput.assertTextContains("Signed out draft")
    }
    @Test fun alreadyPersistedAckIsAppliedOnFirstHistoryEmissionAfterRestoration() {
        val base = FakeUiDependencies(CatalogScenario.NORMAL)
        val subscriptions = AtomicInteger()
        var persisted: ChatMessage? = null
        var session = ""
        var token = ""
        val deps = object : UiDependencies by base {
            override val chats = object : ChatRepository by base.chats {
                override fun messages(sessionId: String) = flow {
                    val attempt = subscriptions.incrementAndGet()
                    if (attempt == 1) emit(emptyList()) else emit(listOfNotNull(persisted))
                    awaitCancellation()
                }
                override fun send(sessionId: String, text: String, attachments: List<Part>, clientSubmissionId: String) = flow<ChatUiEvent> {
                    session = sessionId
                    token = clientSubmissionId
                    awaitCancellation()
                }
            }
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { AiStudioAppRoot(deps) }
        compose.onNodeWithContentDescription(label(R.string.new_chat)).performClick()
        val input = compose.onNodeWithText(label(R.string.composer_hint))
        input.performTextInput("Before restoration")
        compose.onNodeWithText(label(R.string.send_chat)).performClick()
        compose.waitUntil(10_000) { token.isNotEmpty() }
        compose.runOnIdle {
            persisted = ChatMessage("user", session, "user", listOf(Part.Text("Before restoration")), null, emptyList(), 1, clientSubmissionId = token)
        }
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(10_000) { subscriptions.get() >= 2 }
        compose.waitUntil(10_000) { input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.isEmpty() }
    }
}
