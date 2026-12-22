package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.Account
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Fungsi murni lampiran dan langkah penyiapan akun: cabang-cabangnya
// adalah gerbang perilaku (callback basi, batas ukuran, urutan onboarding)
// yang harus terkunci oleh tes unit langsung.
class AttachmentPureFunctionsTest {

    @Test fun uploadFractionIsNullWithoutKnownTotalAndClampedOtherwise() {
        assertNull(uploadFraction(0, 0))
        assertNull(uploadFraction(5, -1))
        assertEquals(0f, uploadFraction(0, 10))
        assertEquals(0.5f, uploadFraction(5, 10))
        assertEquals(1f, uploadFraction(10, 10))
        assertEquals(1f, uploadFraction(50, 10))
        assertEquals(0f, uploadFraction(-3, 10))
    }

    @Test fun pickerResultIsAcceptedOnlyForMatchingPendingEnabledKind() {
        assertTrue(acceptAttachmentPickerResult("document", "document", enabled = true, hasResult = true))
        assertTrue(!acceptAttachmentPickerResult(null, "document", enabled = true, hasResult = true))
        assertTrue(!acceptAttachmentPickerResult("camera", "document", enabled = true, hasResult = true))
        assertTrue(!acceptAttachmentPickerResult("document", "document", enabled = false, hasResult = true))
        assertTrue(!acceptAttachmentPickerResult("document", "document", enabled = true, hasResult = false))
    }

    @Test fun boundedCopyTransfersBytesUpToLimitExactly() {
        val source = byteArrayOf(1, 2, 3, 4, 5)
        val copied = ByteArrayOutputStream()
        copyAttachmentBounded(ByteArrayInputStream(source), copied, limit = 5)
        assertArrayEquals(source, copied.toByteArray())

        val empty = ByteArrayOutputStream()
        copyAttachmentBounded(ByteArrayInputStream(byteArrayOf()), empty, limit = 5)
        assertArrayEquals(byteArrayOf(), empty.toByteArray())
    }

    @Test fun boundedCopyRejectsOverflowAndNonPositiveLimit() {
        assertThrows(AttachmentLimitExceeded::class.java) {
            copyAttachmentBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3)), ByteArrayOutputStream(), limit = 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            copyAttachmentBounded(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), limit = 0)
        }
    }

    @Test fun boundedCopyHonoursCancellationChecksAndZeroByteReads() {
        assertThrows(IllegalStateException::class.java) {
            copyAttachmentBounded(
                ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), limit = 8,
            ) { throw IllegalStateException("cancelled") }
        }
        // Provider dokumen tertentu mengembalikan read(buffer)==0 untuk
        // data non-kosong; penyalinan harus tetap membuat kemajuan.
        val zeroThenByte = object : InputStream() {
            private var stage = 0
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = when (stage++) {
                0 -> 0
                1 -> -1
                else -> -1
            }
            override fun read(): Int = 'A'.code
        }
        val copied = ByteArrayOutputStream()
        copyAttachmentBounded(zeroThenByte, copied, limit = 8)
        assertArrayEquals(byteArrayOf('A'.code.toByte()), copied.toByteArray())
    }

    @Test fun accountSetupStepFollowsAccountKeyDriveOrder() {
        assertEquals(AccountSetupStep.ACCOUNT, accountSetupStep(null))
        assertEquals(
            AccountSetupStep.KEY,
            accountSetupStep(Account("1", "A", "a@x.invalid", null, hasApiKey = false, driveLinked = true, isActive = true)),
        )
        assertEquals(
            AccountSetupStep.KEY,
            accountSetupStep(Account("1", "A", "a@x.invalid", null, hasApiKey = false, driveLinked = false, isActive = true)),
        )
        assertEquals(
            AccountSetupStep.DRIVE,
            accountSetupStep(Account("1", "A", "a@x.invalid", null, hasApiKey = true, driveLinked = false, isActive = true)),
        )
        assertEquals(
            AccountSetupStep.READY,
            accountSetupStep(Account("1", "A", "a@x.invalid", null, hasApiKey = true, driveLinked = true, isActive = true)),
        )
    }
}
