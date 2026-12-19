package app.aistudio.mobile.ui

import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import app.aistudio.mobile.contract.ArtifactFile
import app.aistudio.mobile.contract.CoreError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogArtifactExportTest {
    @Test fun zipIsReadableThroughNonExportedDebugProvider() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val fake = FakeUiDependencies(CatalogScenario.NORMAL, context)
        val session = fake.chats.createSession("demo-chat")
        val uri = Uri.parse(fake.artifacts.export(session.id))
        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.ui-catalog", uri.authority)
        val provider = context.packageManager.getProviderInfo(ComponentName(context, CatalogFileProvider::class.java), PackageManager.GET_META_DATA)
        assertFalse(provider.exported)
        assertTrue(provider.grantUriPermissions)
        val contents = mutableMapOf<String, String>()
        context.contentResolver.openInputStream(uri)!!.use { stream ->
            ZipInputStream(stream).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    contents[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                    zip.closeEntry()
                }
            }
        }
        assertEquals(setOf("src/Demo.kt", "docs/README.md"), contents.keys)
        assertTrue(contents.getValue("src/Demo.kt").contains("Halo dari katalog"))
    }

    @Test fun artifactAccessFollowsActiveAccountAndSessionLifecycle() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val fake = FakeUiDependencies(CatalogScenario.NORMAL, context)
        val session = fake.chats.createSession("demo-chat")
        assertEquals(2, fake.artifacts.artifactsOf(session.id).first().size)
        assertTrue(fake.artifacts.artifactsOf("missing").first().isEmpty())
        assertThrows(CoreError.BadRequest::class.java) {
            runBlocking { fake.artifacts.export("missing") }
        }
        fake.accounts.switchTo("secondary")
        assertTrue(fake.artifacts.artifactsOf(session.id).first().isEmpty())
        assertThrows(CoreError.BadRequest::class.java) {
            runBlocking { fake.artifacts.export(session.id) }
        }
        fake.accounts.switchTo("primary")
        assertEquals(2, fake.artifacts.artifactsOf(session.id).first().size)
        fake.chats.deleteSession(session.id)
        assertTrue(fake.artifacts.artifactsOf(session.id).first().isEmpty())
        assertThrows(CoreError.BadRequest::class.java) {
            runBlocking { fake.artifacts.export(session.id) }
        }
        val other = fake.chats.createSession("demo-chat")
        fake.accounts.signOut("primary")
        assertTrue(fake.artifacts.artifactsOf(other.id).first().isEmpty())
        assertThrows(CoreError.BadRequest::class.java) {
            runBlocking { fake.artifacts.export(other.id) }
        }
        Unit
    }

    @Test fun observingArtifactsTracksSwitchAndDeletionWithoutResubscribing() = runBlocking {
        val fake = FakeUiDependencies(CatalogScenario.NORMAL)
        val session = fake.chats.createSession("demo-chat")
        val updates = Channel<Int>(Channel.UNLIMITED)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            fake.artifacts.artifactsOf(session.id).collect { updates.send(it.size) }
        }
        suspend fun next() = withTimeout(5_000) { updates.receive() }
        assertEquals(2, next())
        fake.accounts.switchTo("secondary")
        assertEquals(0, next())
        fake.accounts.switchTo("primary")
        assertEquals(2, next())
        fake.chats.deleteSession(session.id)
        assertEquals(0, next())
        collector.cancel()
    }

    @Test fun signedOutCatalogCannotExport() = runBlocking {
        val fake = FakeUiDependencies(CatalogScenario.EMPTY, RuntimeEnvironment.getApplication())
        assertTrue(fake.artifacts.artifactsOf("missing").first().isEmpty())
        assertThrows(CoreError.Unauthorized::class.java) {
            runBlocking { fake.artifacts.export("missing") }
        }
        Unit
    }

    @Test fun unsafeOrDuplicatePathsDoNotLeaveAnExport() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val directory = File(context.cacheDir, "ui-catalog-artifacts")
        fun names() = directory.listFiles()?.map { it.name }?.toSet().orEmpty()
        val before = names()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { exportCatalogArtifacts(context, listOf(ArtifactFile("../secret", null, "x"))) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { exportCatalogArtifacts(context, listOf(ArtifactFile("a", null, "x"), ArtifactFile("a", null, "y"))) }
        }
        assertTrue((names() - before).isEmpty())
    }
    @Test fun cancelledBeforeReturningZipRemovesUnsharedFile() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val directory = File(context.cacheDir, "ui-catalog-artifacts")
        fun names() = directory.listFiles()?.map { it.name }?.toSet().orEmpty()
        val before = names()
        val prepared = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val export = launch {
            exportCatalogArtifacts(context, listOf(ArtifactFile("demo.txt", null, "private demo"))) {
                prepared.complete(Unit)
                release.await()
            }
        }
        withTimeout(5_000) { prepared.await() }
        assertEquals(1, (names() - before).size)
        export.cancelAndJoin()
        assertTrue((names() - before).isEmpty())
    }

    @Test fun failedFinalValidationRemovesUnsharedFile() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val directory = File(context.cacheDir, "ui-catalog-artifacts")
        fun names() = directory.listFiles()?.map { it.name }?.toSet().orEmpty()
        val before = names()
        assertThrows(CoreError.Unauthorized::class.java) {
            runBlocking {
                exportCatalogArtifacts(context, listOf(ArtifactFile("demo.txt", null, "private demo"))) {
                    throw CoreError.Unauthorized("account changed")
                }
            }
        }
        assertTrue((names() - before).isEmpty())
    }

}
