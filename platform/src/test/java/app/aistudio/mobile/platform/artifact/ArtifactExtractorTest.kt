package app.aistudio.mobile.platform.artifact

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtifactExtractorTest {

    @Test
    fun extract_fileCommentWins() {
        val text = """
            Berikut kodenya:
            ```kotlin
            // file: Main.kt
            fun main() { println("halo") }
            ```
        """.trimIndent()
        val files = ArtifactExtractor.extract(text)
        assertEquals(1, files.size)
        assertEquals("Main.kt", files[0].path)
        assertEquals("kotlin", files[0].language)
        assertTrue(files[0].content.contains("fun main"))
        assertTrue(!files[0].content.contains("file: Main.kt"))
    }

    @Test
    fun extract_fenceInfoPathAndUntitled() {
        val text = """
            ```python:scripts/util.py
            print("x")
            ```
            ```json
            {"a": 1}
            ```
        """.trimIndent()
        val files = ArtifactExtractor.extract(text)
        assertEquals(2, files.size)
        assertEquals("scripts/util.py", files[0].path)
        assertEquals("python", files[0].language)
        assertEquals("snippet_2.json", files[1].path)
        assertEquals("json", files[1].language)
    }

    @Test
    fun extract_unclosedFenceIgnoredAndNoFenceEmpty() {
        assertTrue(ArtifactExtractor.extract("teks biasa tanpa kode").isEmpty())
        assertTrue(ArtifactExtractor.extract("```kotlin\nval x = 1").isEmpty())
    }

    @Test
    fun extract_duplicatePathKeepsLast() {
        val text = """
            ```kotlin:a.kt
            val v = 1
            ```
            ```kotlin:a.kt
            val v = 2
            ```
        """.trimIndent()
        val files = ArtifactExtractor.extract(text)
        assertEquals(1, files.size)
        assertTrue(files[0].content.contains("v = 2"))
    }
}
