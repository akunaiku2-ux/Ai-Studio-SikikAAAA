package app.aistudio.mobile.platform.data

import androidx.room.withTransaction
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateDeleteResult
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.data.db.TemplateEntity
import app.aistudio.mobile.platform.data.codec.PartCodec
import app.aistudio.mobile.platform.data.db.TemplateTombstoneEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

class TemplateRepositoryImpl(
    private val db: AiStudioDatabase,
    private val authProvider: AuthProvider,
) : TemplateRepository {

    // Semantik bawaan vs pengguna (Issue #147/D33) bersifat override per akun:
    // baris pengguna ber-id sama dengan bawaan MENIMPA versi bawaan di daftar
    // akun tersebut (edit bawaan terlihat), dan bawaan yang tombstone-nya ada
    // disembunyikan (hapus bawaan bertahan). Tanpa akun aktif: bawaan utuh.
    @OptIn(ExperimentalCoroutinesApi::class)
    override val templates: Flow<List<PromptTemplate>> =
        db.accountDao().observeActive().flatMapLatest { account ->
            if (account == null) {
                flowOf(BUILTINS)
            } else {
                db.templateDao().observeForAccount(account.id)
                    .combine(db.templateDao().observeTombstoneIds(account.id)) { user, tombstonedIds ->
                        val userTemplates = user.map { it.toDomain() }
                        val userIds = userTemplates.map { it.id }.toSet()
                        val tombstoned = tombstonedIds.toSet()
                        BUILTINS.filter { it.id !in userIds && it.id !in tombstoned } + userTemplates
                    }
            }
        }

    override suspend fun save(t: PromptTemplate) {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif. Masuk dulu sebelum menyimpan templat.")
        // Atomik (Issue #182/D38): upsert override + hapus tombstone dalam satu
        // transaksi; ensureActive di dalamnya membuat batal/gagal di tengah
        // menggugurkan keduanya (rollback) — tidak ada keadaan setengah yang
        // terlihat pengamat Flow (override tampil tetapi tombstone masih
        // menekan id yang sama, atau sebaliknya).
        db.withTransaction {
            // Revisi naik monoton (amandemen 0004/D47): jalur lama tanpa CAS
            // berikutnya mewarisi revisi efektif + 1 agar perubahan intervening
            // apa pun selalu terdeteksi pemanggil CAS yang memegang revisi basi.
            val nextRevision = (effectiveRevision(accountId, t.id) ?: 0L) + 1L
            db.templateDao().upsert(
                TemplateEntity(
                    id = t.id,
                    accountId = accountId,
                    title = t.title,
                    category = t.category,
                    systemInstruction = t.systemInstruction,
                    userPrompt = t.userPrompt,
                    settings = t.settings,
                    revision = nextRevision,
                ),
            )
            // Menyimpan id yang sebelumnya dihapus (termasuk bawaan) membangkitkan
            // templat itu sebagai override pengguna akun ini.
            db.templateDao().deleteTombstone(accountId, t.id)
            currentCoroutineContext().ensureActive()
        }
    }

    override suspend fun delete(id: String) {
        // Isolasi per akun (C.5.3): tanpa akun aktif tidak ada yang terhapus.
        // Baris pengguna (termasuk override atas bawaan) dihapus dan tombstone
        // SELALU dicatat (D49/#276): untuk bawaan agar versinya tersembunyi
        // untuk akun ini (#147), dan untuk semua id agar revisi penghapusan
        // dipertahankan — pembuatan ulang id yang sama tidak boleh
        // mengembalikan revisi ke nilai lama (ABA, amandemen 0004).
        val accountId = authProvider.activeAccountId() ?: return
        // Atomik (Issue #182/D38): hapus override + tulis tombstone dalam satu
        // transaksi — batal/gagal di antara keduanya menggugurkan seluruhnya,
        // sehingga bawaan yang sudah diedit pengguna tidak pernah "muncul
        // kembali" sebagai versi asli di mata UI yang menerima error.
        db.withTransaction {
            val currentRevision = effectiveRevision(accountId, id)
            db.templateDao().deleteForAccountAndId(accountId, id)
            // Tombstone selalu menulis revisi baru di atas revisi efektif
            // apa pun (bila tombstone lama ada, revisinya tetap naik).
            db.templateDao().upsertTombstone(
                TemplateTombstoneEntity(accountId = accountId, templateId = id, revision = (currentRevision ?: 0L) + 1L),
            )
            currentCoroutineContext().ensureActive()
        }
    }


    // Amandemen 0004/D47: simpan kondisional atomik. Baris yang ada diubah
    // lewat SQL CAS (UPDATE ... WHERE revision = expected); tanpa baris,
    // INSERT hanya bila revisi efektif (tombstone, atau 0 bila absen penuh)
    // masih sama dengan harapan — pembuatan baru (harapan 0) maupun
    // kebangkitan id tertombstone yang revisinya teramati. Di luar itu
    // Conflict: balapan observasi→simpan tidak pernah menimpa diam-diam,
    // termasuk pembuatan-ulang id yang sama setelah penghapusan.
    override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif. Masuk dulu sebelum menyimpan templat.")
        return db.withTransaction {
            val dao = db.templateDao()
            val hasRow = dao.revisionOf(accountId, expected.id) != null
            val updated = if (hasRow) {
                dao.updateIfRevision(
                    accountId = accountId,
                    id = expected.id,
                    expectedRevision = expected.revision,
                    newRevision = expected.revision + 1L,
                    title = expected.title,
                    category = expected.category,
                    sys = expected.systemInstruction,
                    prompt = expected.userPrompt,
                    settingsJson = PartCodec.encodeSettings(expected.settings),
                )
            } else {
                0
            }
            val result: TemplateSaveResult = when {
                updated == 1 -> TemplateSaveResult.Saved(expected.copy(revision = expected.revision + 1L))
                !hasRow && (dao.tombstoneRevisionOf(accountId, expected.id) ?: 0L) == expected.revision -> {
                    dao.upsert(
                        TemplateEntity(
                            id = expected.id,
                            accountId = accountId,
                            title = expected.title,
                            category = expected.category,
                            systemInstruction = expected.systemInstruction,
                            userPrompt = expected.userPrompt,
                            settings = expected.settings,
                            revision = expected.revision + 1L,
                        ),
                    )
                    dao.deleteTombstone(accountId, expected.id)
                    TemplateSaveResult.Saved(expected.copy(revision = expected.revision + 1L))
                }
                else -> TemplateSaveResult.Conflict
            }
            currentCoroutineContext().ensureActive()
            result
        }
    }

    // Amandemen 0004/D47: hapus kondisional atomik. Override menuntut CAS
    // SQL; bawaan polos (revisi 0) ditombstone tepat bila harapan 0;
    // id yang sudah tertombstone atau sudah hilang dengan revisi teramati
    // adalah Conflict (versi yang diharapkan bukan lagi versi efektif);
    // id yang tidak pernah ada juga Conflict (D49/#276) — tidak ada
    // penghapusan yang terjadi, jadi Deleted tidak boleh diklaim.
    // Tanpa akun aktif tidak ada yang terhapus — Conflict, bukan Deleted
    // yang tidak terjadi apa-apa (jalur lama delete() tetap no-op senyap).
    override suspend fun deleteIfUnchanged(expected: PromptTemplate): TemplateDeleteResult {
        val accountId = authProvider.activeAccountId() ?: return TemplateDeleteResult.Conflict
        return db.withTransaction {
            val dao = db.templateDao()
            val hasRow = dao.revisionOf(accountId, expected.id) != null
            val hasTombstone = dao.tombstoneRevisionOf(accountId, expected.id) != null
            val isBuiltin = BUILTINS.any { it.id == expected.id }
            val result: TemplateDeleteResult = when {
                hasRow -> {
                    val deleted = dao.deleteIfRevision(accountId, expected.id, expected.revision) == 1
                    if (!deleted) {
                        TemplateDeleteResult.Conflict
                    } else {
                        // Tombstone untuk semua id (D49/#276): revisi
                        // penghapusan dipertahankan agar pembuatan ulang
                        // id yang sama tidak menghidupkan kembali revisi
                        // lama (anti-ABA).
                        dao.upsertTombstone(
                            TemplateTombstoneEntity(
                                accountId = accountId,
                                templateId = expected.id,
                                revision = expected.revision + 1L,
                            ),
                        )
                        TemplateDeleteResult.Deleted
                    }
                }
                hasTombstone -> TemplateDeleteResult.Conflict
                isBuiltin && expected.revision == 0L -> {
                    dao.upsertTombstone(TemplateTombstoneEntity(accountId, expected.id, revision = 1L))
                    TemplateDeleteResult.Deleted
                }
                else -> TemplateDeleteResult.Conflict
            }
            currentCoroutineContext().ensureActive()
            result
        }
    }

    /** Revisi efektif per akun: baris override, lalu tombstone; null bila keduanya absen. */
    private suspend fun effectiveRevision(accountId: String, id: String): Long? {
        val dao = db.templateDao()
        return dao.revisionOf(accountId, id) ?: dao.tombstoneRevisionOf(accountId, id)
    }

    private fun TemplateEntity.toDomain(): PromptTemplate = PromptTemplate(
        id = id,
        title = title,
        category = category,
        systemInstruction = systemInstruction,
        userPrompt = userPrompt,
        settings = settings,
        revision = revision,
    )

    companion object {
        /** Starter prompts bawaan (C.5.7), digabung dengan templat pengguna di daftar yang sama. */
        val BUILTINS: List<PromptTemplate> = listOf(
            PromptTemplate(
                id = "builtin-ringkas",
                title = "Ringkaskan teks",
                category = "Produktivitas",
                systemInstruction = "Kamu asisten yang meringkas secara padat dan setia pada sumber.",
                userPrompt = "Ringkas teks berikut menjadi poin-poin utama, lalu satu kalimat kesimpulan:\n\n",
                settings = RunSettings(),
            ),
            PromptTemplate(
                id = "builtin-formal",
                title = "Tulis ulang formal",
                category = "Menulis",
                systemInstruction = "Kamu editor bahasa Indonesia yang menjaga makna dan nada sopan.",
                userPrompt = "Tulis ulang teks berikut dengan bahasa formal yang rapi tanpa mengubah maknanya:\n\n",
                settings = RunSettings(),
            ),
            PromptTemplate(
                id = "builtin-belajar",
                title = "Rencana belajar",
                category = "Belajar",
                systemInstruction = "Kamu tutor yang menyusun langkah kecil dan terukur.",
                userPrompt = "Buatkan rencana belajar 7 hari untuk topik berikut, lengkap dengan latihan singkat tiap hari. Topik: ",
                settings = RunSettings(),
            ),
            PromptTemplate(
                id = "builtin-koding",
                title = "Bantu koding",
                category = "Koding",
                systemInstruction = "Kamu insinyur perangkat lunak senior. Jawab ringkas, beri kode utuh.",
                userPrompt = "Bantu selesaikan masalah koding berikut. Jelaskan singkat lalu berikan kode lengkapnya:\n\n",
                settings = RunSettings(),
            ),
        )
    }
}
