package app.aistudio.mobile

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.platform.data.AuthProvider
import app.aistudio.mobile.platform.data.db.AccountEntity
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.data.db.ChatMessageEntity
import app.aistudio.mobile.platform.library.LibraryRepositoryImpl
import app.aistudio.mobile.platform.secure.SecureStore
import app.aistudio.mobile.rustbridge.RustCoreFactory
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Manual import/export through the production repository, Room and native codec; no Drive. */
@RunWith(AndroidJUnit4::class)
class NativeRoomPromptTest {
    @Test
    fun importAppendExportPreservesIndexedMetadata() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AiStudioDatabase::class.java).build()
        try {
            db.accountDao().upsert(AccountEntity("test-account", "Test", "test@example.invalid", null, isActive = true))
            val repository = LibraryRepositoryImpl(
                db, RustCoreFactory.create(context), AuthProvider(db, SecureStore(context)), { null },
            )
            val session = repository.importJson(
                """{"chunkedPrompt":{"chunks":[
                  {"role":"user","text":"hello","future":"one"},
                  {"role":"model","text":"thinking","isThought":true,"future":"two"},
                  {"role":"user","text":"","future":"three"}
                ]}}""".trimIndent(),
            )
            val imported = db.messageDao().listForSession(session.id)
            assertEquals(3, imported.size)
            db.messageDao().upsert(
                ChatMessageEntity(
                    id = "appended", sessionId = session.id, accountId = "test-account",
                    role = "model", parts = listOf(Part.Text("reply")), usage = null,
                    citations = emptyList(), createdAtMillis = imported.last().createdAtMillis + 1,
                ),
            )
            val chunks = JSONObject(repository.exportJson(session.id))
                .getJSONObject("chunkedPrompt").getJSONArray("chunks")
            assertEquals(4, chunks.length())
            assertEquals("one", chunks.getJSONObject(0).getString("future"))
            assertEquals("two", chunks.getJSONObject(1).getString("future"))
            assertEquals("three", chunks.getJSONObject(2).getString("future"))
            assertEquals("reply", chunks.getJSONObject(3).getString("text"))
        } finally {
            db.close()
        }
    }
}
