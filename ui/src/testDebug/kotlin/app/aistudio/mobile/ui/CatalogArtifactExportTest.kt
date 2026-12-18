package app.aistudio.mobile.ui

import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import app.aistudio.mobile.contract.ArtifactFile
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
        val uri = Uri.parse(fake.artifacts.export("demo-session"))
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
}
