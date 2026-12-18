package app.aistudio.mobile.platform.data

import androidx.room.withTransaction
import app.aistudio.mobile.contract.CoreGateway
import app.aistudio.mobile.contract.ModelInfo
import app.aistudio.mobile.contract.ModelRepository
import app.aistudio.mobile.platform.data.db.AiStudioDatabase
import app.aistudio.mobile.platform.data.db.ModelEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class ModelRepositoryImpl(
    private val db: AiStudioDatabase,
    private val core: CoreGateway,
    private val authProvider: AuthProvider,
) : ModelRepository {

    @OptIn(ExperimentalCoroutinesApi::class)
    override val models: Flow<List<ModelInfo>> =
        db.accountDao().observeActive().flatMapLatest { account ->
            if (account == null) {
                flowOf(emptyList())
            } else {
                db.modelDao().observeForAccount(account.id).map { list -> list.map { it.toDomain() } }
            }
        }

    override suspend fun refresh() {
        val accountId = authProvider.activeAccountId() ?: return
        val auth = authProvider.authFor(accountId)
        val remote = core.listModels(auth)
        val entities = remote.map { model ->
            ModelEntity(
                cacheKey = "$accountId:${model.id}",
                accountId = accountId,
                modelId = model.id,
                displayName = model.displayName,
                description = model.description,
                inputTokenLimit = model.inputTokenLimit,
                outputTokenLimit = model.outputTokenLimit,
                supportsThinking = model.supportsThinking,
                supportsMultimodal = model.supportsMultimodal,
                isMedia = model.isMedia,
                isFast = model.isFast,
                supportsThinkingLevels = model.supportsThinkingLevels,
                supportsThinkingBudget = model.supportsThinkingBudget,
                supportsTools = model.supportsTools,
                supportsMediaResolution = model.supportsMediaResolution,
                supportsSafetySettings = model.supportsSafetySettings,
                supportsLive = model.supportsLive,
            )
        }
        db.withTransaction {
            db.modelDao().clearForAccount(accountId)
            if (entities.isNotEmpty()) db.modelDao().insertAll(entities)
        }
    }

    private fun ModelEntity.toDomain(): ModelInfo = ModelInfo(
        id = modelId,
        displayName = displayName,
        description = description,
        inputTokenLimit = inputTokenLimit,
        outputTokenLimit = outputTokenLimit,
        supportsThinking = supportsThinking,
        supportsMultimodal = supportsMultimodal,
        isMedia = isMedia,
        isFast = isFast,
        supportsThinkingLevels = supportsThinkingLevels,
        supportsThinkingBudget = supportsThinkingBudget,
        supportsTools = supportsTools,
        supportsMediaResolution = supportsMediaResolution,
        supportsSafetySettings = supportsSafetySettings,
        supportsLive = supportsLive,
    )
}
