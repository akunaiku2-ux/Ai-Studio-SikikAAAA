package app.aistudio.mobile.platform

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import app.aistudio.mobile.platform.data.db.Migrations
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Migrasi Room v1 -> v2 (amandemen aditif 0001, Issue #32): baris lama utuh,
 * sesi yang sudah berinteraksi mempertahankan toggle Interactions-nya,
 * kapabilitas model baru default 0 (belum terkonfirmasi).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomMigrationTest {

    private fun queryInt(db: SupportSQLiteDatabase, sql: String): Int =
        db.query(sql).use { cursor ->
            check(cursor.moveToFirst()) { "baris tidak ditemukan: $sql" }
            cursor.getInt(0)
        }

    private fun queryString(db: SupportSQLiteDatabase, sql: String): String =
        db.query(sql).use { cursor ->
            check(cursor.moveToFirst()) { "baris tidak ditemukan: $sql" }
            cursor.getString(0)
        }

    @Test
    fun migration1to2_preservesRowsSetsToggleAndDefaultsCapabilities() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(DB_NAME)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DB_NAME)
                .callback(object : SupportSQLiteOpenHelper.Callback(SCHEMA_V1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V1_CHAT_SESSIONS)
                        db.execSQL(V1_MODEL_CACHE)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO chat_sessions (id, accountId, title, model, settings, tools, " +
                    "updatedAtMillis, extraJson, draft, interactionId, syncPending) " +
                    "VALUES ('s1','a1','T','m','{}','{}',1,'{}','','ix-1',0)",
            )
            db.execSQL(
                "INSERT INTO chat_sessions (id, accountId, title, model, settings, tools, " +
                    "updatedAtMillis, extraJson, draft, interactionId, syncPending) " +
                    "VALUES ('s2','a1','T2','m','{}','{}',2,'{}','',NULL,0)",
            )
            db.execSQL(
                "INSERT INTO model_cache (cacheKey, accountId, modelId, displayName, " +
                    "supportsThinking, supportsMultimodal, isMedia, isFast) " +
                    "VALUES ('a1:m1','a1','m1','Model Satu',1,0,0,0)",
            )

            Migrations.MIGRATION_1_2.migrate(db)

            assertEquals(1, queryInt(db, "SELECT useInteractionsApi FROM chat_sessions WHERE id='s1'"))
            assertEquals(0, queryInt(db, "SELECT useInteractionsApi FROM chat_sessions WHERE id='s2'"))
            assertEquals(2, queryInt(db, "SELECT COUNT(*) FROM chat_sessions"))
            assertEquals(0, queryInt(db, "SELECT supportsTools FROM model_cache WHERE modelId='m1'"))
            assertEquals(0, queryInt(db, "SELECT supportsThinkingLevels FROM model_cache WHERE modelId='m1'"))
            assertEquals(0, queryInt(db, "SELECT supportsSafetySettings FROM model_cache WHERE modelId='m1'"))
        } finally {
            helper.close()
            context.deleteDatabase(DB_NAME)
        }
    }

    /**
     * Migrasi Room v2 -> v3 (amandemen treaty 0002): kolom supportsLive baru
     * default 0 (belum terkonfirmasi), baris & kapabilitas lama utuh.
     */
    @Test
    fun migration2to3_preservesRowsAndDefaultsSupportsLive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(DB_NAME)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DB_NAME)
                .callback(object : SupportSQLiteOpenHelper.Callback(SCHEMA_V2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V2_MODEL_CACHE)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO model_cache (cacheKey, accountId, modelId, displayName, " +
                    "supportsThinking, supportsMultimodal, isMedia, isFast, " +
                    "supportsThinkingLevels, supportsTools) " +
                    "VALUES ('a1:m1','a1','m1','Model Satu',1,0,1,0,1,1)",
            )

            Migrations.MIGRATION_2_3.migrate(db)

            assertEquals(0, queryInt(db, "SELECT supportsLive FROM model_cache WHERE modelId='m1'"))
            assertEquals(1, queryInt(db, "SELECT supportsTools FROM model_cache WHERE modelId='m1'"))
            assertEquals(1, queryInt(db, "SELECT supportsThinkingLevels FROM model_cache WHERE modelId='m1'"))
            assertEquals(1, queryInt(db, "SELECT COUNT(*) FROM model_cache"))
        } finally {
            helper.close()
            context.deleteDatabase(DB_NAME)
        }
    }

    /**
     * Migrasi Room v3 -> v4 (Issue #147/D33): PK templat menjadi komposit
     * (id, accountId) — baris lama utuh, id yang sama kini boleh ada di akun
     * berbeda tetapi tetap unik per akun; tabel tombstone untuk hapus
     * templat bawaan per akun ikut dibuat.
     */
    @Test
    fun migration3to4_compositePkPreservesRowsAndAllowsSameIdAcrossAccounts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(DB_NAME)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DB_NAME)
                .callback(object : SupportSQLiteOpenHelper.Callback(SCHEMA_V3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V3_TEMPLATES)
                        db.execSQL(V3_TEMPLATES_INDEX)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO templates (id, accountId, title, category, systemInstruction, userPrompt, settings) " +
                    "VALUES ('t1','a1','Judul Satu','Umum',NULL,'Prompt satu','{}')",
            )

            Migrations.MIGRATION_3_4.migrate(db)

            // Baris lama utuh setelah tabel dibuat ulang.
            assertEquals(
                "Judul Satu",
                queryString(db, "SELECT title FROM templates WHERE id='t1' AND accountId='a1'"),
            )
            // Id yang sama di akun lain kini sah (sebelumnya PK global menolak).
            db.execSQL(
                "INSERT INTO templates (id, accountId, title, category, systemInstruction, userPrompt, settings) " +
                    "VALUES ('t1','a2','Judul Dua','Umum',NULL,'Prompt dua','{}')",
            )
            assertEquals(2, queryInt(db, "SELECT COUNT(*) FROM templates WHERE id='t1'"))
            // Duplikat (id, accountId) tetap ditolak PK komposit.
            var duplicateRejected = false
            try {
                db.execSQL(
                    "INSERT INTO templates (id, accountId, title, category, systemInstruction, userPrompt, settings) " +
                        "VALUES ('t1','a1','Duplikat','Umum',NULL,'X','{}')",
                )
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                duplicateRejected = true
            }
            assertEquals(true, duplicateRejected)
            // Tabel tombstone tersedia untuk penanda hapus bawaan per akun.
            db.execSQL("INSERT INTO template_tombstones (accountId, templateId) VALUES ('a1','builtin-ringkas')")
            assertEquals(1, queryInt(db, "SELECT COUNT(*) FROM template_tombstones WHERE accountId='a1'"))
        } finally {
            helper.close()
            context.deleteDatabase(DB_NAME)
        }
    }

    private companion object {
        const val DB_NAME = "migration-test.db"
        const val SCHEMA_V1 = 1
        const val SCHEMA_V2 = 2
        const val SCHEMA_V3 = 3

        // DDL v1 persis dari skema terekspor 1.json.
        const val V1_CHAT_SESSIONS =
            "CREATE TABLE IF NOT EXISTS `chat_sessions` (`id` TEXT NOT NULL, `accountId` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `model` TEXT NOT NULL, `systemInstruction` TEXT, " +
                "`settings` TEXT NOT NULL, `tools` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, " +
                "`driveFileId` TEXT, `driveModifiedTimeIso` TEXT, `extraJson` TEXT NOT NULL, " +
                "`draft` TEXT NOT NULL, `interactionId` TEXT, `syncPending` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))"
        const val V1_MODEL_CACHE =
            "CREATE TABLE IF NOT EXISTS `model_cache` (`cacheKey` TEXT NOT NULL, `accountId` TEXT NOT NULL, " +
                "`modelId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `description` TEXT, " +
                "`inputTokenLimit` INTEGER, `outputTokenLimit` INTEGER, `supportsThinking` INTEGER NOT NULL, " +
                "`supportsMultimodal` INTEGER NOT NULL, `isMedia` INTEGER NOT NULL, `isFast` INTEGER NOT NULL, " +
                "PRIMARY KEY(`cacheKey`))"

        // DDL v3 persis dari skema terekspor 3.json (createSql, ${TABLE_NAME}=templates).
        const val V3_TEMPLATES =
            "CREATE TABLE IF NOT EXISTS `templates` (`id` TEXT NOT NULL, `accountId` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `category` TEXT NOT NULL, `systemInstruction` TEXT, " +
                "`userPrompt` TEXT NOT NULL, `settings` TEXT NOT NULL, PRIMARY KEY(`id`))"
        const val V3_TEMPLATES_INDEX =
            "CREATE INDEX IF NOT EXISTS `index_templates_accountId` ON `templates` (`accountId`)"

        // DDL v2 persis dari skema terekspor 2.json (createSql, ${TABLE_NAME}=model_cache).
        const val V2_MODEL_CACHE =
            "CREATE TABLE IF NOT EXISTS `model_cache` (`cacheKey` TEXT NOT NULL, `accountId` TEXT NOT NULL, " +
                "`modelId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `description` TEXT, " +
                "`inputTokenLimit` INTEGER, `outputTokenLimit` INTEGER, `supportsThinking` INTEGER NOT NULL, " +
                "`supportsMultimodal` INTEGER NOT NULL, `isMedia` INTEGER NOT NULL, `isFast` INTEGER NOT NULL, " +
                "`supportsThinkingLevels` INTEGER NOT NULL DEFAULT 0, " +
                "`supportsThinkingBudget` INTEGER NOT NULL DEFAULT 0, " +
                "`supportsTools` INTEGER NOT NULL DEFAULT 0, " +
                "`supportsMediaResolution` INTEGER NOT NULL DEFAULT 0, " +
                "`supportsSafetySettings` INTEGER NOT NULL DEFAULT 0, " +
                "PRIMARY KEY(`cacheKey`))"

        // DDL v4 persis dari skema terekspor 4.json (templates + template_tombstones).
        const val SCHEMA_V4 = 4
        const val V4_TEMPLATES =
            "CREATE TABLE IF NOT EXISTS `templates` (`id` TEXT NOT NULL, `accountId` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `category` TEXT NOT NULL, `systemInstruction` TEXT, " +
                "`userPrompt` TEXT NOT NULL, `settings` TEXT NOT NULL, PRIMARY KEY(`id`, `accountId`))"
        const val V4_TOMBSTONES =
            "CREATE TABLE IF NOT EXISTS `template_tombstones` (`accountId` TEXT NOT NULL, " +
                "`templateId` TEXT NOT NULL, PRIMARY KEY(`accountId`, `templateId`))"

        // DDL v5 persis dari skema terekspor 5.json (createSql chat_messages).
        const val SCHEMA_V5 = 5
        const val V5_CHAT_MESSAGES =
            "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
                "`accountId` TEXT NOT NULL, `role` TEXT NOT NULL, `parts` TEXT NOT NULL, `usage` TEXT, " +
                "`citations` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `isStreaming` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))"
    }

    /**
     * Migrasi Room v4 -> v5 (Issue #245/D47, amandemen 0004): kolom revisi
     * CAS ditambahkan ke templates dan template_tombstones — baris lama
     * mulai di revisi 1 dan data lain utuh.
     */
    @Test
    fun migration4to5_addsRevisionColumnsDefaultingToOne() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(DB_NAME)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DB_NAME)
                .callback(object : SupportSQLiteOpenHelper.Callback(SCHEMA_V4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V4_TEMPLATES)
                        db.execSQL(V4_TOMBSTONES)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO templates (id, accountId, title, category, systemInstruction, userPrompt, settings) " +
                    "VALUES ('t1','a1','Judul Satu','Umum',NULL,'Prompt satu','{}')",
            )
            db.execSQL("INSERT INTO template_tombstones (accountId, templateId) VALUES ('a1','builtin-ringkas')")

            Migrations.MIGRATION_4_5.migrate(db)

            assertEquals(1, queryInt(db, "SELECT revision FROM templates WHERE id='t1' AND accountId='a1'"))
            assertEquals("Judul Satu", queryString(db, "SELECT title FROM templates WHERE id='t1' AND accountId='a1'"))
            assertEquals(
                1,
                queryInt(db, "SELECT revision FROM template_tombstones WHERE accountId='a1' AND templateId='builtin-ringkas'"),
            )
            db.execSQL("UPDATE templates SET revision = 7 WHERE id='t1' AND accountId='a1'")
            assertEquals(7, queryInt(db, "SELECT revision FROM templates WHERE id='t1' AND accountId='a1'"))
        } finally {
            helper.close()
            context.deleteDatabase(DB_NAME)
        }

    }
    /**
     * Migrasi Room v5 -> v6 (Issue #283/D50, amandemen 0006): kolom token
     * submisi klien ditambahkan ke chat_messages — baris lama null dan utuh.
     */
    @Test
    fun migration5to6_addsClientSubmissionIdColumn() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(DB_NAME)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DB_NAME)
                .callback(object : SupportSQLiteOpenHelper.Callback(SCHEMA_V5) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V5_CHAT_MESSAGES)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "INSERT INTO chat_messages (id, sessionId, accountId, role, parts, usage, citations, " +
                    "createdAtMillis, isStreaming) VALUES ('m1','s1','a1','user','[]',NULL,'[]',1,0)",
            )

            Migrations.MIGRATION_5_6.migrate(db)

            // Baris lama utuh dengan token null; kolom baru dapat ditulis.
            assertEquals("user", queryString(db, "SELECT role FROM chat_messages WHERE id='m1'"))
            assertEquals(1, queryInt(db, "SELECT clientSubmissionId IS NULL FROM chat_messages WHERE id='m1'"))
            db.execSQL("UPDATE chat_messages SET clientSubmissionId = 'tok-9' WHERE id='m1'")
            assertEquals("tok-9", queryString(db, "SELECT clientSubmissionId FROM chat_messages WHERE id='m1'"))
        } finally {
            helper.close()
            context.deleteDatabase(DB_NAME)
        }
    }

}
