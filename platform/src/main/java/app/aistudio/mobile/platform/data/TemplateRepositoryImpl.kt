package app.aistudio.mobile.platform.data

import androidx.room.withTransaction
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.data.db.TemplateEntity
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
            db.templateDao().upsert(
                TemplateEntity(
                    id = t.id,
                    accountId = accountId,
                    title = t.title,
                    category = t.category,
                    systemInstruction = t.systemInstruction,
                    userPrompt = t.userPrompt,
                    settings = t.settings,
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
        // Baris pengguna (termasuk override atas bawaan) dihapus; bila id itu
        // bawaan, tombstone dicatat agar versi bawaannya ikut tersembunyi
        // untuk akun ini — bukan muncul kembali seperti sebelumnya (#147).
        val accountId = authProvider.activeAccountId() ?: return
        // Atomik (Issue #182/D38): hapus override + tulis tombstone dalam satu
        // transaksi — batal/gagal di antara keduanya menggugurkan seluruhnya,
        // sehingga bawaan yang sudah diedit pengguna tidak pernah "muncul
        // kembali" sebagai versi asli di mata UI yang menerima error.
        db.withTransaction {
            db.templateDao().deleteForAccountAndId(accountId, id)
            if (BUILTINS.any { it.id == id }) {
                db.templateDao().upsertTombstone(TemplateTombstoneEntity(accountId = accountId, templateId = id))
            }
            currentCoroutineContext().ensureActive()
        }
    }

    private fun TemplateEntity.toDomain(): PromptTemplate = PromptTemplate(
        id = id,
        title = title,
        category = category,
        systemInstruction = systemInstruction,
        userPrompt = userPrompt,
        settings = settings,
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
