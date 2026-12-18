package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update

/** Offline simulation of per-account built-in overrides and tombstones, not Room integration. */
internal class FakeTemplateRepository(
    private val accountId: StateFlow<String?>,
    private val builtins: List<PromptTemplate>,
) : TemplateRepository {
    private data class Store(val user: List<PromptTemplate> = emptyList(), val hidden: Set<String> = emptySet())
    private val stores = MutableStateFlow<Map<String, Store>>(emptyMap())
    private val builtinIds = builtins.map { it.id }.toSet()

    override val templates: Flow<List<PromptTemplate>> = combine(accountId, stores) { owner, data ->
        val store = owner?.let(data::get) ?: Store()
        val overridden = store.user.map { it.id }.toSet()
        builtins.filter { it.id !in overridden && it.id !in store.hidden } + store.user
    }

    override suspend fun save(t: PromptTemplate) {
        val owner = accountId.value ?: throw CoreError.Unauthorized("No demo account")
        stores.update { data ->
            val store = data[owner] ?: Store()
            val user = (store.user + t).associateBy { it.id }.values.toList()
            data + (owner to store.copy(user = user, hidden = store.hidden - t.id))
        }
    }

    override suspend fun delete(id: String) {
        val owner = accountId.value ?: return
        stores.update { data ->
            val store = data[owner] ?: Store()
            val hidden = if (id in builtinIds) store.hidden + id else store.hidden
            data + (owner to store.copy(user = store.user.filterNot { it.id == id }, hidden = hidden))
        }
    }

    internal fun clearAccount(account: String) { stores.update { it - account } }
}

/** Independently maintained demo data; check against the integrated repository when it changes. */
internal fun catalogBuiltinTemplates(): List<PromptTemplate> = listOf(
    PromptTemplate("builtin-ringkas", "Ringkaskan teks", "Produktivitas",
        "Kamu asisten yang meringkas secara padat dan setia pada sumber.",
        "Ringkas teks berikut menjadi poin-poin utama, lalu satu kalimat kesimpulan:\n\n", RunSettings()),
    PromptTemplate("builtin-formal", "Tulis ulang formal", "Menulis",
        "Kamu editor bahasa Indonesia yang menjaga makna dan nada sopan.",
        "Tulis ulang teks berikut dengan bahasa formal yang rapi tanpa mengubah maknanya:\n\n", RunSettings()),
    PromptTemplate("builtin-belajar", "Rencana belajar", "Belajar",
        "Kamu tutor yang menyusun langkah kecil dan terukur.",
        "Buatkan rencana belajar 7 hari untuk topik berikut, lengkap dengan latihan singkat tiap hari. Topik: ", RunSettings()),
    PromptTemplate("builtin-koding", "Bantu koding", "Koding",
        "Kamu insinyur perangkat lunak senior. Jawab ringkas, beri kode utuh.",
        "Bantu selesaikan masalah koding berikut. Jelaskan singkat lalu berikan kode lengkapnya:\n\n", RunSettings()),
)
