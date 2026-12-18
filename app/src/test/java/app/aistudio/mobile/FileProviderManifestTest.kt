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
 * Penjaga merged-manifest (C.6): FileProvider untuk ekspor artefak
 * dideklarasikan di manifest library `:platform` dan diwarisi `:app`
 * lewat manifest merger (authority "<applicationId>.fileprovider",
 * paths hanya cacheDir/artifacts + cacheDir/web). Tes ini mengunci
 * hasil gabungannya pada manifest :app — sebelum tes ini tidak ada
 * satu pun yang menyentuh jalur tersebut, sehingga deklarasi yang
 * hilang akan lolos CI dan baru crash runtime di perangkat
 * (`FileProvider.getUriForFile` pada `ArtifactRepositoryImpl`).
 *
 * Rantai yang diverifikasi: provider terdaftar di PackageManager +
 * meta-data FILE_PROVIDER_PATHS + `getUriForFile` berhasil untuk
 * berkas di `cacheDir/artifacts` (lokasi persis ekspor ZIP).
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
