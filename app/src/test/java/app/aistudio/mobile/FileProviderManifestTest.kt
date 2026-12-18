package app.aistudio.mobile

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * C.6 — manifest :app wajib mendeklarasikan FileProvider. Tanpa itu,
 * `ArtifactRepositoryImpl.export` dan `openInExternalBrowser` crash
 * runtime (`IllegalArgumentException`: authority tidak ditemukan),
 * dan CI tidak pernah menangkapnya karena tidak menyentuh jalur itu.
 *
 * Tes ini memverifikasi rantai nyata: provider terdaftar di
 * PackageManager dengan meta-data FILE_PROVIDER_PATHS, dan
 * `FileProvider.getUriForFile` berhasil untuk berkas di
 * `cacheDir/artifacts` — lokasi persis ekspor ZIP platform.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34]) // runtime dipin offline via Gradle (Issue #47)
class FileProviderManifestTest {

    @Test
    fun fileProvider_registeredWithPathsAndServesCacheArtifacts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val authority = "${context.packageName}.fileprovider"

        val info = context.packageManager.resolveContentProvider(authority, 0)
        assertNotNull("Provider $authority harus terdaftar di manifest :app", info)
        assertTrue(
            "meta-data FILE_PROVIDER_PATHS wajib terdaftar pada provider",
            info!!.metaData?.containsKey("android.support.FILE_PROVIDER_PATHS") == true,
        )

        val dir = File(context.cacheDir, "artifacts").apply { mkdirs() }
        val zip = File(dir, "uji.zip").apply { writeBytes(byteArrayOf(0)) }
        val uri = FileProvider.getUriForFile(context, authority, zip)
        assertEquals(authority, uri.authority)
        assertTrue(uri.toString().contains("uji.zip"))
    }
}
