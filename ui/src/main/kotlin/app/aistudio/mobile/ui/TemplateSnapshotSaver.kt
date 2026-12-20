package app.aistudio.mobile.ui

import android.os.Bundle
import androidx.compose.runtime.saveable.Saver
import app.aistudio.mobile.contract.MediaResolution
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.SafetySetting
import app.aistudio.mobile.contract.ThinkingConfig
import app.aistudio.mobile.contract.ThinkingLevel

/** Preserve the observed editor baseline across recreation, not just the editable text. */
internal val TemplateSnapshotSaver = Saver<PromptTemplate?, Bundle>(
    save = { template -> Bundle().apply {
        if (template != null) {
            putString("id", template.id)
            putLong("revision", template.revision)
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
    } },
    restore = { saved ->
        // Fail closed if a future/invalid bundle cannot be reconstructed exactly.
        runCatching {
            val id = saved.getString("id") ?: return@runCatching null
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
    },
)
