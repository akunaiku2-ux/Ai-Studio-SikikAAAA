package app.aistudio.mobile.platform.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
 * Migrasi tersimpan: skema diekspor ke `platform/schemas/` lewat
 * `room.schemaLocation` (KSP). Migrasi berikutnya wajib ditambahkan di sini
 * sebelum menaikkan `version` dan wajib menyertakan berkas skema barunya.
 */
object Migrations {
    /** v1 -> v2 (amandemen aditif 0001): toggle Interactions per sesi + kapabilitas ModelInfo. */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE chat_sessions ADD COLUMN useInteractionsApi INTEGER NOT NULL DEFAULT 0",
            )
            // Sesi yang sudah memakai Interactions mempertahankan modenya.
            db.execSQL("UPDATE chat_sessions SET useInteractionsApi = 1 WHERE interactionId IS NOT NULL")
            db.execSQL("ALTER TABLE model_cache ADD COLUMN supportsThinkingLevels INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE model_cache ADD COLUMN supportsThinkingBudget INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE model_cache ADD COLUMN supportsTools INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE model_cache ADD COLUMN supportsMediaResolution INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE model_cache ADD COLUMN supportsSafetySettings INTEGER NOT NULL DEFAULT 0")
        }
    }

    /** v2 -> v3 (amandemen treaty 0002): kapabilitas Live API per model. */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE model_cache ADD COLUMN supportsLive INTEGER NOT NULL DEFAULT 0")
        }
    }

    /**
     * v3 -> v4 (Issue #147/D33): PK templat dari global `id` menjadi komposit
     * (id, accountId) agar upsert antar-akun tidak saling menimpa, plus tabel
     * tombstone untuk penghapusan templat bawaan per akun. SQLite tidak bisa
     * mengubah PK in-place — tabel dibuat ulang dengan salinan baris utuh.
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `templates_new` (`id` TEXT NOT NULL, `accountId` TEXT NOT NULL, " +
                    "`title` TEXT NOT NULL, `category` TEXT NOT NULL, `systemInstruction` TEXT, " +
                    "`userPrompt` TEXT NOT NULL, `settings` TEXT NOT NULL, PRIMARY KEY(`id`, `accountId`))",
            )
            db.execSQL(
                "INSERT INTO `templates_new` (`id`, `accountId`, `title`, `category`, `systemInstruction`, " +
                    "`userPrompt`, `settings`) SELECT `id`, `accountId`, `title`, `category`, " +
                    "`systemInstruction`, `userPrompt`, `settings` FROM `templates`",
            )
            db.execSQL("DROP TABLE `templates`")
            db.execSQL("ALTER TABLE `templates_new` RENAME TO `templates`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_templates_accountId` ON `templates` (`accountId`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `template_tombstones` (`accountId` TEXT NOT NULL, " +
                    "`templateId` TEXT NOT NULL, PRIMARY KEY(`accountId`, `templateId`))",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_template_tombstones_accountId` " +
                    "ON `template_tombstones` (`accountId`)",
            )
        }
    }

    /**
     * v4 -> v5 (Issue #245/D47, amandemen 0004): kolom revisi CAS pada
     * templates dan template_tombstones. Baris lama mulai di revisi 1
     * (satu mutasi historis tak tercatat); tombstone lama = revisi 1.
     */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE templates ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE template_tombstones ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
        }
    }

    /**
     * v5 -> v6 (Issue #283/D50, amandemen 0006): kolom token submisi klien
     * pada chat_messages (null untuk pesan model/legacy/impor).
     */
    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE chat_messages ADD COLUMN clientSubmissionId TEXT")
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
}

@Database(
    entities = [
        AccountEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        TemplateEntity::class,
        TemplateTombstoneEntity::class,
        SyncOpEntity::class,
        ModelEntity::class,
        ArtifactEntity::class,
    ],
    version = 6,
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
