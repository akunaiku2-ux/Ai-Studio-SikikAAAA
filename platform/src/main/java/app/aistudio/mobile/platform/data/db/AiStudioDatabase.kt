package app.aistudio.mobile.platform.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import app.aistudio.mobile.contract.Citation
import app.aistudio.mobile.contract.Part
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.ToolsConfig
import app.aistudio.mobile.contract.UsageInfo
import app.aistudio.mobile.platform.data.codec.PartCodec

class Converters {
    @TypeConverter fun partsToString(parts: List<Part>): String = PartCodec.encodeParts(parts)
    @TypeConverter fun stringToParts(value: String?): List<Part> = PartCodec.decodeParts(value)

    @TypeConverter fun settingsToString(settings: RunSettings): String = PartCodec.encodeSettings(settings)
    @TypeConverter fun stringToSettings(value: String?): RunSettings = PartCodec.decodeSettings(value)

    @TypeConverter fun toolsToString(tools: ToolsConfig): String = PartCodec.encodeTools(tools)
    @TypeConverter fun stringToTools(value: String?): ToolsConfig = PartCodec.decodeTools(value)

    @TypeConverter fun usageToString(usage: UsageInfo?): String = PartCodec.encodeUsage(usage)
    @TypeConverter fun stringToUsage(value: String?): UsageInfo? = PartCodec.decodeUsage(value)

    @TypeConverter fun citationsToString(citations: List<Citation>): String = PartCodec.encodeCitations(citations)
    @TypeConverter fun stringToCitations(value: String?): List<Citation> = PartCodec.decodeCitations(value)
}

/**
 * Migrasi tersimpan mulai v1: skema diekspor ke `platform/schemas/` lewat
 * `room.schemaLocation` (KSP). Migrasi berikutnya wajib ditambahkan di sini
 * sebelum menaikkan `version` dan wajib menyertakan berkas skema barunya.
 */
object Migrations {
    val ALL: Array<Migration> = emptyArray()
}

@Database(
    entities = [
        AccountEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        TemplateEntity::class,
        SyncOpEntity::class,
        ModelEntity::class,
        ArtifactEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AiStudioDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun sessionDao(): ChatSessionDao
    abstract fun messageDao(): ChatMessageDao
    abstract fun templateDao(): TemplateDao
    abstract fun syncDao(): SyncDao
    abstract fun modelDao(): ModelCacheDao
    abstract fun artifactDao(): ArtifactDao
}
