package app.aistudio.mobile.platform.data

import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.data.db.TemplateEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class TemplateRepositoryImpl(
    private val db: AiStudioDatabase,
    private val authProvider: AuthProvider,
) : TemplateRepository {

    @OptIn(ExperimentalCoroutinesApi::class)
    override val templates: Flow<List<PromptTemplate>> =
        db.accountDao().observeActive().flatMapLatest { account ->
            if (account == null) {
                flowOf(BUILTINS)
            } else {
                db.templateDao().observeForAccount(account.id).map { user ->
                    (BUILTINS + user.map { it.toDomain() }).distinctBy { it.id }
                }
            }
        }

    override suspend fun save(t: PromptTemplate) {
        val accountId = authProvider.activeAccountId()
            ?: throw IllegalStateException("Belum ada akun aktif. Masuk dulu sebelum menyimpan templat.")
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
    }

    override suspend fun delete(id: String) {
        // Templat bawaan tidak ada di Room; delete hanya berdampak pada templat
        // pengguna milik akun aktif (isolasi per akun, C.5.3) — tanpa akun
        // aktif tidak ada yang boleh terhapus.
        val accountId = authProvider.activeAccountId() ?: return
        db.templateDao().deleteForAccountAndId(accountId, id)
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
