package app.aistudio.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AvatarUrlTest {
    @Test fun nullStaysNull() {
        assertNull(validHttpsAvatarUrl(null))
    }

    @Test fun plainHttpsUrlIsAcceptedVerbatim() {
        val url = "https://example.com/avatar.png"
        assertEquals(url, validHttpsAvatarUrl(url))
    }

    @Test fun uppercaseHttpsSchemeIsAccepted() {
        assertNotNull(validHttpsAvatarUrl("HTTPS://example.com/avatar.png"))
    }

    @Test fun nonHttpsSchemesAreRejected() {
        assertNull(validHttpsAvatarUrl("http://example.com/avatar.png"))
        assertNull(validHttpsAvatarUrl("ftp://example.com/avatar.png"))
        assertNull(validHttpsAvatarUrl("//example.com/avatar.png"))
    }

    @Test fun credentialBearingAndHostlessUrlsAreRejected() {
        assertNull(validHttpsAvatarUrl("https://user:password@example.com/avatar.png"))
        assertNull(validHttpsAvatarUrl("https://user@example.com/avatar.png"))
        assertNull(validHttpsAvatarUrl("https:///avatar.png"))
        assertNull(validHttpsAvatarUrl("example.com/avatar.png"))
    }
}
