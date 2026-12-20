package app.aistudio.mobile.platform.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.aistudio.mobile.contract.Citation
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.ToolsConfig
import app.aistudio.mobile.contract.UsageInfo

@Entity(
    tableName = "accounts",
    indices = [Index(value = ["email"])],
)
data class AccountEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val email: String,
    val avatarUrl: String?,
    val driveLinked: Boolean = false,
    val driveScopeMode: String? = null,
    val isActive: Boolean = false,
    val createdAtMillis: Long = 0L,
)

@Entity(
    tableName = "chat_sessions",
    indices = [
        Index(value = ["accountId"]),
        Index(value = ["accountId", "driveFileId"]),
        Index(value = ["title"]),
    ],
)
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val title: String,
    val model: String,
    val systemInstruction: String?,
    val settings: RunSettings,
    val tools: ToolsConfig,
    val updatedAtMillis: Long,
    val driveFileId: String? = null,
    /** modifiedTime Drive terakhir yang diketahui; kunci deteksi konflik sinkron. */
    val driveModifiedTimeIso: String? = null,
    /** Field tak dikenal JSON AI Studio; wajib dipertahankan saat tulis balik. */
    val extraJson: String = "{}",
    val draft: String = "",
    val interactionId: String? = null,
    val syncPending: Boolean = false,
    @ColumnInfo(defaultValue = "0") val useInteractionsApi: Boolean = false,
)

@Entity(
    tableName = "chat_messages",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["accountId", "sessionId"]),
    ],
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val accountId: String,
    val role: String,
    val parts: List<Part>,
    val usage: UsageInfo?,
    val citations: List<Citation>,
    val createdAtMillis: Long,
    val isStreaming: Boolean = false,
    // Token submisi klien (amandemen 0006/D50): hanya pada pesan pengguna hasil kirim bertoken.
    val clientSubmissionId: String? = null,
)

/**
 * Kunci utama komposit (id, accountId) sejak skema v4 (Issue #147/D33):
 * dua akun boleh memiliki templat ber-id sama tanpa saling menimpa
 * (sebelumnya PK global `id` + REPLACE membuat upsert akun lain
 * menimpa baris akun ini — pelanggaran isolasi C.5.1).
 */
@Entity(
    tableName = "templates",
    primaryKeys = ["id", "accountId"],
    indices = [Index(value = ["accountId"])],
)
data class TemplateEntity(
    val id: String,
    val accountId: String,
    val title: String,
    val category: String,
    val systemInstruction: String?,
    val userPrompt: String,
    val settings: RunSettings,
    // Token revisi CAS (amandemen 0004/D47): +1 tiap mutasi berhasil.
    val revision: Long = 1,
)

/**
 * Penanda revisi penghapusan sebuah id templat per akun.
 * Awalnya untuk templat bawaan (Issue #147/D33: bawaan yang
 * tombstone-nya ada disembunyikan untuk akun itu); sejak D49/#276
 * ditulis untuk SETIAP id yang dihapus agar revisi tidak pernah
 * kembali ke nilai awal saat id dibuat ulang (anti-ABA amandemen
 * 0004). Menyimpan ulang id yang sama menghapus penanda (kebangkitan).
 */
@Entity(
    tableName = "template_tombstones",
    primaryKeys = ["accountId", "templateId"],
    indices = [Index(value = ["accountId"])],
)
data class TemplateTombstoneEntity(
    val accountId: String,
    val templateId: String,
    // Revisi efektif saat tombstone (amandemen 0004/D47): penanda pernah terhapus, bukan absen polos.
    val revision: Long = 1,
)

@Entity(
    tableName = "sync_queue",
    indices = [Index(value = ["accountId", "createdAtMillis"])],
)
data class SyncOpEntity(
    @PrimaryKey(autoGenerate = true) val opId: Long = 0L,
    val accountId: String,
    /** "upsert" | "delete" */
    val kind: String,
    val sessionId: String,
    val driveFileId: String? = null,
    val createdAtMillis: Long = 0L,
)

@Entity(
    tableName = "model_cache",
    indices = [Index(value = ["accountId"])],
)
data class ModelEntity(
    @PrimaryKey val cacheKey: String,
    val accountId: String,
    val modelId: String,
    val displayName: String,
    val description: String?,
    val inputTokenLimit: Int?,
    val outputTokenLimit: Int?,
    val supportsThinking: Boolean,
    val supportsMultimodal: Boolean,
    val isMedia: Boolean,
    val isFast: Boolean,
    @ColumnInfo(defaultValue = "0") val supportsThinkingLevels: Boolean = false,
    @ColumnInfo(defaultValue = "0") val supportsThinkingBudget: Boolean = false,
    @ColumnInfo(defaultValue = "0") val supportsTools: Boolean = false,
    @ColumnInfo(defaultValue = "0") val supportsMediaResolution: Boolean = false,
    @ColumnInfo(defaultValue = "0") val supportsSafetySettings: Boolean = false,
    @ColumnInfo(defaultValue = "0") val supportsLive: Boolean = false,
)

@Entity(
    tableName = "artifacts",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["accountId", "sessionId"]),
    ],
)
data class ArtifactEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val sessionId: String,
    val sourceMessageId: String,
    val path: String,
    val language: String?,
    val content: String,
)
