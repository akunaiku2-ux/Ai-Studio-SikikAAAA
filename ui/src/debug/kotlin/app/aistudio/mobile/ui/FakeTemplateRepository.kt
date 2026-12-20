package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.CoreError
import app.aistudio.mobile.contract.PromptTemplate
import app.aistudio.mobile.contract.RunSettings
import app.aistudio.mobile.contract.TemplateRepository
import app.aistudio.mobile.contract.TemplateSaveResult
import app.aistudio.mobile.contract.TemplateDeleteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

/** Offline simulation of per-account built-in overrides and tombstones, not Room integration. */
internal class FakeTemplateRepository(
    private val accountId: StateFlow<String?>,
    private val builtins: List<PromptTemplate>,
) : TemplateRepository {
    private data class Store(
        val user: List<PromptTemplate> = emptyList(),
        val hidden: Set<String> = emptySet(),
        // Keep deletion revisions even for user templates to detect delete/recreate ABA.
        val revisions: Map<String, Long> = emptyMap(),
    )
    private val lock = Any()
    private val stores = MutableStateFlow<Map<String, Store>>(emptyMap())
    private val builtinIds = builtins.map { it.id }.toSet()

    override val templates: Flow<List<PromptTemplate>> = combine(accountId, stores) { owner, data ->
        val store = owner?.let(data::get) ?: Store()
        val overridden = store.user.map { it.id }.toSet()
        builtins.filter { it.id !in overridden && it.id !in store.hidden } + store.user
    }

    private fun current(store: Store, id: String): PromptTemplate? =
        store.user.firstOrNull { it.id == id } ?: builtins.firstOrNull { it.id == id && id !in store.hidden }

    private fun put(owner: String, store: Store, template: PromptTemplate): PromptTemplate {
        val next = (store.revisions[template.id] ?: 0L) + 1L
        val saved = template.copy(revision = next)
        val rows = (store.user + saved).associateBy { it.id }.values.toList()
        stores.value = stores.value + (owner to store.copy(user = rows, hidden = store.hidden - template.id,
            revisions = store.revisions + (template.id to next)))
        return saved
    }

    private fun remove(owner: String, store: Store, id: String) {
        val next = (store.revisions[id] ?: 0L) + 1L
        stores.value = stores.value + (owner to store.copy(user = store.user.filterNot { it.id == id },
            hidden = if (id in builtinIds) store.hidden + id else store.hidden,
            revisions = store.revisions + (id to next)))
    }

    override suspend fun save(t: PromptTemplate) = synchronized(lock) {
        val owner = accountId.value ?: throw CoreError.Unauthorized("No demo account")
        put(owner, stores.value[owner] ?: Store(), t)
        Unit
    }

    override suspend fun delete(id: String) = synchronized(lock) {
        val owner = accountId.value ?: return@synchronized
        val store = stores.value[owner] ?: Store()
        if (current(store, id) != null) remove(owner, store, id)
    }

    override suspend fun saveIfUnchanged(expected: PromptTemplate): TemplateSaveResult = synchronized(lock) {
        val owner = accountId.value ?: throw CoreError.Unauthorized("No demo account")
        val store = stores.value[owner] ?: Store()
        val existing = current(store, expected.id)
        val canCreate = existing == null && expected.revision == 0L && expected.id !in store.revisions
        if ((existing != null && existing.revision == expected.revision) || canCreate) {
            TemplateSaveResult.Saved(put(owner, store, expected))
        } else TemplateSaveResult.Conflict
    }

    override suspend fun deleteIfUnchanged(expected: PromptTemplate): TemplateDeleteResult = synchronized(lock) {
        val owner = accountId.value ?: return@synchronized TemplateDeleteResult.Conflict
        val store = stores.value[owner] ?: Store()
        val existing = current(store, expected.id)
        if (existing == null || existing.revision != expected.revision) TemplateDeleteResult.Conflict
        else {
            remove(owner, store, expected.id)
            TemplateDeleteResult.Deleted
        }
    }

    internal fun clearAccount(account: String) = synchronized(lock) { stores.value = stores.value - account }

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
