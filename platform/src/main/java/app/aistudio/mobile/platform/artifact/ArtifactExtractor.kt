package app.aistudio.mobile.platform.artifact

import app.aistudio.mobile.contract.ArtifactFile
import app.aistudio.mobile.contract.Part

/**
 * Ekstraksi artefak dari respons model (C.5.10): blok kode berpagar menjadi berkas.
 * Nama berkas diprioritaskan dari (1) komentar baris pertama `file: <path>`,
 * (2) info fence (```kotlin:Main.kt atau ```path/file.py), (3) nama generik
 * `snippet_N.<ext>`. Murni teks sehingga dapat diuji di JVM tanpa Android.
 */
object ArtifactExtractor {

    private val fileComment = Regex("^\\s*(?://|#|<!--|/\\*)\\s*file:\\s*(\\S+)\\s*(?:-->|\\*/)?\\s*$")
    private val fenceStart = Regex("^\\s*```([^\\s`]*)\\s*$")
    private val fenceEnd = Regex("^\\s*```\\s*$")

    fun textOf(parts: List<Part>): String =
        parts.filterIsInstance<Part.Text>()
            .filter { !it.isThought }
            .joinToString("") { it.text }

    fun extract(text: String): List<ArtifactFile> {
        val lines = text.replace("\r\n", "\n").split("\n")
        val results = LinkedHashMap<String, ArtifactFile>()
        var index = 0
        var i = 0
        while (i < lines.size) {
            val start = fenceStart.matchEntire(lines[i])
            if (start == null) {
                i++
                continue
            }
            val info = start.groupValues[1].trim()
            val codeLines = mutableListOf<String>()
            i++
            var closed = true
            while (i < lines.size && !fenceEnd.matches(lines[i])) {
                codeLines.add(lines[i])
                i++
            }
            if (i >= lines.size) closed = false
            i++
            if (!closed) continue

            index++
            var language: String? = null
            var path: String? = null

            if (info.isNotBlank()) {
                val colon = info.indexOf(':')
                if (colon > 0) {
                    language = info.substring(0, colon).takeIf { it.all { c -> c.isLetterOrDigit() || c == '-' || c == '+' } }
                    path = info.substring(colon + 1).takeIf { it.isNotBlank() }
                } else if (info.contains('/') || info.contains('.')) {
                    path = info
                    language = languageForExtension(info.substringAfterLast('.', ""))
                } else {
                    language = info
                }
            }

            if (codeLines.isNotEmpty()) {
                val comment = fileComment.matchEntire(codeLines.first())
                if (comment != null) {
                    path = comment.groupValues[1]
                    codeLines.removeAt(0)
                }
            }

            val content = codeLines.joinToString("\n").trim('\n')
            if (content.isBlank()) continue
            val resolvedPath = path?.takeIf { it.isNotBlank() }
                ?: "snippet_$index.${extensionFor(language)}"
            results[resolvedPath] = ArtifactFile(
                path = resolvedPath,
                language = language?.lowercase(),
                content = content,
            )
        }
        return results.values.toList()
    }

    fun extensionFor(language: String?): String = when (language?.lowercase()) {
        "kotlin" -> "kt"
        "java" -> "java"
        "python" -> "py"
        "javascript", "js" -> "js"
        "typescript", "ts" -> "ts"
        "json" -> "json"
        "html" -> "html"
        "css" -> "css"
        "xml" -> "xml"
        "bash", "sh", "shell" -> "sh"
        "sql" -> "sql"
        "rust" -> "rs"
        "go" -> "go"
        "c" -> "c"
        "cpp", "c++" -> "cpp"
        "csharp", "c#" -> "cs"
        "markdown", "md" -> "md"
        null, "", "text", "txt" -> "txt"
        else -> language.lowercase().filter { it.isLetterOrDigit() }.take(8).ifEmpty { "txt" }
    }

    fun languageForExtension(extension: String): String? = when (extension.lowercase()) {
        "kt", "kts" -> "kotlin"
        "py" -> "python"
        "js" -> "javascript"
        "ts" -> "typescript"
        "rs" -> "rust"
        "cs" -> "csharp"
        "md" -> "markdown"
        "sh" -> "bash"
        "txt" -> "text"
        "" -> null
        else -> extension.lowercase()
    }
}
