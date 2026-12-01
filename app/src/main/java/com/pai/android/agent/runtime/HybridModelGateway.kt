package com.pai.android.agent.runtime

import com.pai.android.agent.LocalAiInteraction
import com.pai.android.data.model.AiProvider
import com.pai.android.data.model.Message
import com.pai.android.data.model.ProviderSettings
import com.pai.android.data.repository.AiRepository
import com.pai.android.data.repository.ProviderSettingsRepository
import com.pai.android.data.repository.SmartRouterRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Единая точка вызова моделей для гибридного runtime.
 *
 * Облачные вызовы идут с явными настройками провайдера, поэтому не попадают
 * в старую ветку AiRepository/handleHybrid и не рекурсируют в SmartRouter.
 */
@Singleton
class HybridModelGateway @Inject constructor(
    private val aiRepository: AiRepository,
    private val settingsRepository: ProviderSettingsRepository,
    private val smartRouterRepository: SmartRouterRepository,
    private val localAiInteraction: LocalAiInteraction
) {

    suspend fun localAvailable(): Boolean = localAiInteraction.isLoaded()

    private suspend fun localSettings(): ProviderSettings? =
        settingsRepository.getSettingsForProvider(AiProvider.LITE_RT)
            .firstOrNull { it.isEnabled && it.isValid() }

    suspend fun localConfigured(): Boolean = localSettings() != null

    /** Загружает выбранную локальную модель, если она настроена, но ещё не в памяти. */
    suspend fun ensureLocalLoaded(): Boolean {
        if (localAiInteraction.isLoaded()) return true
        val settings = localSettings() ?: return false
        val model = settings.localModelName.ifBlank {
            settings.modelName ?: return false
        }
        return localAiInteraction.loadModel(
            modelId = model,
            useGpuBackend = settings.useGpuBackend
        ).isSuccess
    }

    suspend fun cloudSettings(): ProviderSettings? {
        val routerConfig = smartRouterRepository.get()
        if (routerConfig.networkProviderSettingsId.isNotBlank()) {
            settingsRepository.getSettings(routerConfig.networkProviderSettingsId)
                ?.takeIf { it.provider != AiProvider.LITE_RT && it.isValid() }
                ?.let { return it }
        }
        settingsRepository.getDefaultSettings()
            ?.takeIf { it.provider != AiProvider.LITE_RT && it.isValid() }
            ?.let { return it }
        return settingsRepository.getAllSettings()
            .firstOrNull { it.provider != AiProvider.LITE_RT && it.isValid() }
    }

    suspend fun cloudAvailable(): Boolean = cloudSettings() != null

    suspend fun runCloud(
        prompt: String,
        systemPrompt: String,
        maxTokens: Int = 1024,
        thinkingEnabledOverride: Boolean? = null
    ): Result<String> {
        val settings = cloudSettings()
            ?: return Result.failure(IllegalStateException("Нет доступного сетевого AI-провайдера"))
        val result = aiRepository.sendMessage(
            messages = listOf(Message.createUserMessage("hybrid_step", prompt)),
            providerSettings = settings,
            systemPrompt = systemPrompt,
            memoryContext = "",
            planExecuted = true,
            maxTokensOverride = maxTokens,
            thinkingEnabledOverride = thinkingEnabledOverride
        )
        return result.map { it.text }
    }

    suspend fun runLocal(
        prompt: String,
        systemPrompt: String,
        maxTokens: Int = 512
    ): Result<String> {
        if (!localAiInteraction.isLoaded()) {
            return Result.failure(IllegalStateException("Локальная модель не загружена"))
        }
        return localAiInteraction.generate(
            prompt = prompt,
            systemPrompt = systemPrompt,
            maxTokens = maxTokens
        )
    }

    /** Профиль локальной модели для планировщика/политики. */
    suspend fun localProfile(): LocalModelProfile = LocalModelProfile(
        available = localAiInteraction.isLoaded(),
        maxOutputTokens = 512
    )
}

data class LocalModelProfile(
    val available: Boolean,
    val maxOutputTokens: Int
)
