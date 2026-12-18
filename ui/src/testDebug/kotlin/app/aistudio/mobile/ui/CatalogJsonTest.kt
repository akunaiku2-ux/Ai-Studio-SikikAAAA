package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.Part
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogJsonTest {
    private val json = """{"title":"Demo","runSettings":{"model":"demo-chat"},"systemInstruction":{"parts":[{"text":"Be kind"}]},"chunkedPrompt":{"chunks":[{"role":"user","text":"Hi"},{"role":"model","text":"Hello"}]}}"""

    @Test fun textImportAndExportPreserveVisibleConversation() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = deps.library.importJson(json)
        assertEquals("Demo", session.title)
        assertEquals("Be kind", session.systemInstruction)
        assertEquals(listOf("Hi", "Hello"), deps.chats.messages(session.id).first().map {
            (it.parts.single() as Part.Text).text
        })
        val copy = deps.library.importJson(deps.library.exportJson(session.id))
        assertEquals(session.title, copy.title)
        assertEquals(session.model, copy.model)
        assertEquals(session.systemInstruction, copy.systemInstruction)
        assertEquals(deps.chats.messages(session.id).first().map { it.role to it.parts },
            deps.chats.messages(copy.id).first().map { it.role to it.parts })
    }

    @Test fun exportAndImportAreScopedToTheActiveDemoAccount() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val first = deps.library.importJson(json)
        deps.accounts.switchTo("secondary")
        assertTrue(deps.chats.sessions().first().isEmpty())
        try { deps.library.exportJson(first.id); fail("cross-account export") } catch (_: CoreError.BadRequest) { }
        val second = deps.library.importJson(json)
        assertEquals(listOf(second.id), deps.chats.sessions().first().map { it.id })
        deps.accounts.switchTo("primary")
        assertEquals(listOf(first.id), deps.chats.sessions().first().map { it.id })
        try { deps.library.exportJson(second.id); fail("cross-account export") } catch (_: CoreError.BadRequest) { }
    }

    @Test fun invalidOrUnsupportedInputDoesNotCreateSessions() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val invalid = listOf(
            "not json", "{} trailing", "[]", "{\"title\":3}",
            "{\"unknown\":true}",
            "{\"runSettings\":{\"temperature\":0.5}}",
            "{\"chunkedPrompt\":{\"chunks\":[{\"role\":\"user\",\"text\":\"hi\",\"parts\":[]}]}}",
            "{\"chunkedPrompt\":{\"chunks\":[{\"role\":\"system\",\"text\":\"hi\"}]}}",
            "{\"systemInstruction\":{\"parts\":[{\"text\":\"a\"},{\"text\":\"b\"}]}}",
        )
        for (input in invalid) {
            try { deps.library.importJson(input); fail("accepted $input") } catch (_: CoreError.Parse) { }
        }
        assertTrue(deps.chats.sessions().first().isEmpty())
    }

    @Test fun exportRejectsNonDefaultSettingsAndAttachmentsRatherThanDiscardingThem() = runBlocking {
        val deps = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = deps.chats.createSession("demo-chat")
        deps.chats.updateSession(session.copy(settings = session.settings.copy(temperature = 0.5)))
        try { deps.library.exportJson(session.id); fail("lost settings") } catch (_: CoreError.BadRequest) { }
        deps.chats.updateSession(session)
        deps.chats.send(session.id, "Hello", listOf(Part.FileData("image/png", "demo://file"))).first()
        try { deps.library.exportJson(session.id); fail("lost attachment") } catch (_: CoreError.BadRequest) { }
    }

    @Test fun missingAccountAndFailureScenarioAreRejected() = runBlocking {
        val empty = FakeUiDependencies(CatalogScenario.EMPTY)
        try { empty.library.importJson(json); fail("missing account") } catch (_: CoreError.Unauthorized) { }
        try { empty.library.exportJson("missing"); fail("missing account") } catch (_: CoreError.Unauthorized) { }
        val failed = FakeUiDependencies(CatalogScenario.FAILURE)
        try { failed.library.importJson(json); fail("failure scenario") } catch (_: CoreError.Network) { }
        assertTrue(failed.chats.sessions().first().isEmpty())
    }
}
