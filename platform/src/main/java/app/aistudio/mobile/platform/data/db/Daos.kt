package app.aistudio.mobile.platform.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY createdAtMillis ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<AccountEntity?>

    @Query("SELECT * FROM accounts WHERE isActive = 1 LIMIT 1")
    suspend fun getActive(): AccountEntity?

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Query("UPDATE accounts SET isActive = 0")
    suspend fun clearActive()

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT id FROM accounts ORDER BY createdAtMillis ASC LIMIT 1")
    suspend fun firstId(): String?
}

@Dao
interface ChatSessionDao {
    @Query(
        "SELECT * FROM chat_sessions WHERE accountId = :accountId AND " +
            "(:query IS NULL OR :query = '' OR title LIKE '%' || :query || '%') " +
            "ORDER BY updatedAtMillis DESC",
    )
    fun observeForAccount(accountId: String, query: String?): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :id")
    suspend fun getById(id: String): ChatSessionEntity?

    @Query("SELECT * FROM chat_sessions WHERE accountId = :accountId AND driveFileId = :driveFileId LIMIT 1")
    suspend fun getByDriveFileId(accountId: String, driveFileId: String): ChatSessionEntity?

    @Query("SELECT * FROM chat_sessions WHERE accountId = :accountId")
    suspend fun listForAccount(accountId: String): List<ChatSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: ChatSessionEntity)

    // Update kolom parsial (Issue #204/D44): menulis satu-dua kolom tanpa
    // membaca snapshot entitas — tidak menimpa perubahan bersamaan pada
    // kolom lain dan tidak menghidupkan baris yang sudah terhapus.
    @Query("UPDATE chat_sessions SET draft = :draft WHERE id = :sessionId AND accountId = :accountId")
    suspend fun updateDraft(accountId: String, sessionId: String, draft: String): Int

    @Query("UPDATE chat_sessions SET interactionId = NULL WHERE id = :sessionId")
    suspend fun clearInteractionId(sessionId: String): Int

    @Query(
        "UPDATE chat_sessions SET title = :title, updatedAtMillis = :updatedAtMillis, " +
            "interactionId = :interactionId, syncPending = :syncPending WHERE id = :sessionId",
    )
    suspend fun updateAfterGeneration(
        sessionId: String,
        title: String,
        updatedAtMillis: Long,
        interactionId: String?,
        syncPending: Boolean,
    ): Int

    @Query("DELETE FROM chat_sessions WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM chat_sessions WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)
}

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAtMillis ASC, id ASC")
    fun observeForSession(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAtMillis ASC, id ASC")
    suspend fun listForSession(sessionId: String): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE id = :id")
    suspend fun getById(id: String): ChatMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteForSession(sessionId: String)

    @Query("DELETE FROM chat_messages WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM templates WHERE accountId = :accountId ORDER BY title ASC")
    fun observeForAccount(accountId: String): Flow<List<TemplateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(template: TemplateEntity)

    @Query("SELECT revision FROM templates WHERE id = :id AND accountId = :accountId")
    suspend fun revisionOf(accountId: String, id: String): Long?

    /** CAS update (amandemen 0004/D47): 0 baris = revisi tak cocok / baris hilang. */
    @Query(
        "UPDATE templates SET title = :title, category = :category, systemInstruction = :sys, " +
            "userPrompt = :prompt, settings = :settingsJson, revision = :newRevision " +
            "WHERE id = :id AND accountId = :accountId AND revision = :expectedRevision",
    )
    suspend fun updateIfRevision(
        accountId: String, id: String, expectedRevision: Long, newRevision: Long, title: String,
        category: String, sys: String?, prompt: String, settingsJson: String,
    ): Int

    /** CAS delete (amandemen 0004/D47): 0 baris = revisi tak cocok / baris hilang. */
    @Query("DELETE FROM templates WHERE id = :id AND accountId = :accountId AND revision = :expectedRevision")
    suspend fun deleteIfRevision(accountId: String, id: String, expectedRevision: Long): Int

    @Query("DELETE FROM templates WHERE id = :id AND accountId = :accountId")
    suspend fun deleteForAccountAndId(accountId: String, id: String)

    @Query("DELETE FROM templates WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)

    @Query("SELECT templateId FROM template_tombstones WHERE accountId = :accountId")
    fun observeTombstoneIds(accountId: String): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTombstone(tombstone: TemplateTombstoneEntity)

    @Query("SELECT revision FROM template_tombstones WHERE accountId = :accountId AND templateId = :templateId")
    suspend fun tombstoneRevisionOf(accountId: String, templateId: String): Long?

    @Query("DELETE FROM template_tombstones WHERE accountId = :accountId AND templateId = :templateId")
    suspend fun deleteTombstone(accountId: String, templateId: String)

    @Query("DELETE FROM template_tombstones WHERE accountId = :accountId")
    suspend fun deleteTombstonesForAccount(accountId: String)
}

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_queue WHERE accountId = :accountId ORDER BY createdAtMillis ASC, opId ASC")
    suspend fun pendingForAccount(accountId: String): List<SyncOpEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(op: SyncOpEntity)

    @Query("DELETE FROM sync_queue WHERE opId = :opId")
    suspend fun deleteById(opId: Long)

    @Query("DELETE FROM sync_queue WHERE accountId = :accountId AND sessionId = :sessionId AND kind = 'upsert'")
    suspend fun clearUpsertsForSession(accountId: String, sessionId: String)

    @Query("DELETE FROM sync_queue WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)
}

@Dao
interface ModelCacheDao {
    @Query("SELECT * FROM model_cache WHERE accountId = :accountId ORDER BY displayName ASC")
    fun observeForAccount(accountId: String): Flow<List<ModelEntity>>

    @Query("DELETE FROM model_cache WHERE accountId = :accountId")
    suspend fun clearForAccount(accountId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(models: List<ModelEntity>)

    @Query("DELETE FROM model_cache WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)
}

@Dao
interface ArtifactDao {
    // Ter-scope akun aktif (Issue #165/D34): sessionId saja tidak cukup —
    // repository wajib memfilter accountId agar artefak akun lain tak terbaca.
    @Query("SELECT * FROM artifacts WHERE sessionId = :sessionId AND accountId = :accountId ORDER BY path ASC")
    fun observeForSessionAndAccount(sessionId: String, accountId: String): Flow<List<ArtifactEntity>>

    @Query("SELECT * FROM artifacts WHERE sessionId = :sessionId AND accountId = :accountId")
    suspend fun listForSessionAndAccount(sessionId: String, accountId: String): List<ArtifactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<ArtifactEntity>)

    @Query("DELETE FROM artifacts WHERE sessionId = :sessionId")
    suspend fun deleteForSession(sessionId: String)

    @Query("DELETE FROM artifacts WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)
}
