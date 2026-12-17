package app.aistudio.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PromptJsonReadTest {
    @Test fun preservesUnicodeAndStripsLeadingBom() {
        val json = "{\"title\":\"Senja — 光\"}"
        assertEquals(json, readPromptJson(("\uFEFF$json").byteInputStream()))
    }

    @Test fun acceptsExactLimit() {
        assertEquals("{}", readPromptJson("{}".byteInputStream(), limit = 2))
    }

    @Test(expected = JsonSizeLimit::class)
    fun rejectsBytesPastLimit() {
        readPromptJson("{} ".byteInputStream(), limit = 2)
    }
}
