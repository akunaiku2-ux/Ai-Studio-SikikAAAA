package app.aistudio.mobile.ui

import android.content.ActivityNotFoundException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JsonPickerLaunchTest {
    @Test fun successfulLaunchIsReported() {
        var launched = false
        assertTrue(launchJsonPicker { launched = true })
        assertTrue(launched)
    }

    @Test fun missingOrBlockedPickerIsReportedWithoutCrashing() {
        assertFalse(launchJsonPicker { throw ActivityNotFoundException() })
        assertFalse(launchJsonPicker { throw SecurityException("picker denied") })
    }

    @Test fun unexpectedFailureIsNotSilentlySwallowed() {
        try {
            launchJsonPicker { throw IllegalStateException("unexpected") }
            fail("Expected unexpected exception to propagate")
        } catch (error: IllegalStateException) {
            assertTrue(error.message == "unexpected")
        }
    }
}
