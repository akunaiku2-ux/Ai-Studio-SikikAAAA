package app.aistudio.mobile.ui

import android.os.Bundle
import androidx.compose.runtime.saveable.Saver
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel

/** Batas total karakter konten baseline yang disimpan penuh di Bundle (Issue #252). */
internal const val TEMPLATE_SNAPSHOT_MAX_CHARS = 64 * 1024

/**
 * Perkiraan ukuran konten yang akan masuk Bundle. Baseline penuh hanya
 * disimpan bila perkiraan ini di bawah [TEMPLATE_SNAPSHOT_MAX_CHARS];
 * bila tidak, hanya (id, revision) yang disimpan (baseline ringan) agar
 * saved-state tidak mendekati batas transaksi Binder (~1 MB bersama).
 */
internal fun PromptTemplate.snapshotChars(): Long =
    id.length.toLong() + title.length + category.length +
        (systemInstruction?.length ?: 0) + userPrompt.length +
        (settings.responseMimeType?.length ?: 0) +
        (settings.responseSchemaJson?.length ?: 0) +
        settings.stopSequences.sumOf { it.length + 16 } +
        settings.safety.sumOf { it.category.length + it.threshold.length + 16 }

/**
 * Baseline ringan hasil restore dari Bundle ringkas: konten dikosongkan,
 * hanya id + revision yang dipertahankan. Konten asli tidak dapat
 * direkonstruksi; editor membandingkan baseline ini berdasarkan revision
 * saja (revision monotonik per perubahan konten — amandemen treaty 0004)
 * dan mengambil settings dari data tersimpan saat revision sama.
 * Template asli yang tersimpan penuh tidak pernah memenuhi predikat ini
 * kecuali bila seluruh kontennya memang kosong/default, dalam keadaan
 * mana perbandingan revision tetap ekuivalen.
 */
internal fun PromptTemplate.isLightBaseline(): Boolean =
    title.isEmpty() && category.isEmpty() && systemInstruction == null && userPrompt.isEmpty() &&
        settings == RunSettings() && revision > 0L

/** Preserve the observed editor baseline across recreation, not just the editable text. */
internal val TemplateSnapshotSaver = Saver<PromptTemplate?, Bundle>(
    save = { templateToBundle(it) },
    restore = { bundleToTemplate(it) },
)

/** Serialisasi baseline ke Bundle (paruh murni yang dapat dites langsung). */
internal fun templateToBundle(template: PromptTemplate?): Bundle = Bundle().apply {
        if (template != null) {
            putString("id", template.id)
            putLong("revision", template.revision)
            if (template.snapshotChars() > TEMPLATE_SNAPSHOT_MAX_CHARS) {
                putBoolean("light", true)
                return@apply
            }
            putString("title", template.title)
            putString("category", template.category)
            putString("system", template.systemInstruction)
            putString("prompt", template.userPrompt)
            val settings = template.settings
            settings.temperature?.let { putDouble("temperature", it) }
            settings.topP?.let { putDouble("topP", it) }
            settings.topK?.let { putInt("topK", it) }
            settings.maxOutputTokens?.let { putInt("maxTokens", it) }
            putStringArrayList("stops", ArrayList(settings.stopSequences))
            settings.thinking?.let { thinking ->
                putBoolean("hasThinking", true)
                putString("level", thinking.level?.name)
                thinking.budgetTokens?.let { putInt("budget", it) }
                putBoolean("includeThoughts", thinking.includeThoughts)
            }
            putString("resolution", settings.mediaResolution.name)
            putString("mime", settings.responseMimeType)
            putString("schema", settings.responseSchemaJson)
            putStringArrayList("safetyCategories", ArrayList(settings.safety.map { it.category }))
            putStringArrayList("safetyThresholds", ArrayList(settings.safety.map { it.threshold }))
        }
}

/** Deserialisasi Bundle baseline (paruh murni yang dapat dites langsung). */
internal fun bundleToTemplate(saved: Bundle): PromptTemplate? =
        // Fail closed if a future/invalid bundle cannot be reconstructed exactly.
        runCatching {
            val id = saved.getString("id") ?: return@runCatching null
            if (saved.getBoolean("light")) {
                if (!saved.containsKey("revision")) return@runCatching null
                return@runCatching PromptTemplate(
                    id, "", "", null, "", RunSettings(), revision = saved.getLong("revision"),
                )
            }
            val categories = requireNotNull(saved.getStringArrayList("safetyCategories"))
            val thresholds = requireNotNull(saved.getStringArrayList("safetyThresholds"))
            require(categories.size == thresholds.size)
            PromptTemplate(
                id, requireNotNull(saved.getString("title")), requireNotNull(saved.getString("category")),
                saved.getString("system"), requireNotNull(saved.getString("prompt")),
                RunSettings(
                    temperature = if (saved.containsKey("temperature")) saved.getDouble("temperature") else null,
                    topP = if (saved.containsKey("topP")) saved.getDouble("topP") else null,
                    topK = if (saved.containsKey("topK")) saved.getInt("topK") else null,
                    maxOutputTokens = if (saved.containsKey("maxTokens")) saved.getInt("maxTokens") else null,
                    stopSequences = requireNotNull(saved.getStringArrayList("stops")),
                    thinking = if (saved.getBoolean("hasThinking")) ThinkingConfig(
                        level = saved.getString("level")?.let(ThinkingLevel::valueOf),
                        budgetTokens = if (saved.containsKey("budget")) saved.getInt("budget") else null,
                        includeThoughts = saved.getBoolean("includeThoughts"),
                    ) else null,
                    mediaResolution = MediaResolution.valueOf(requireNotNull(saved.getString("resolution"))),
                    responseMimeType = saved.getString("mime"), responseSchemaJson = saved.getString("schema"),
                    safety = categories.zip(thresholds) { category, threshold -> SafetySetting(category, threshold) },
                ),
                revision = if (saved.containsKey("revision")) saved.getLong("revision") else 0L,
            )
        }.getOrNull()
