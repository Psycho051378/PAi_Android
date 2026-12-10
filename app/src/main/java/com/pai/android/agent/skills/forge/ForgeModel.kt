package com.pai.android.agent.skills.forge

import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import javax.inject.Inject

/**
 * Абстракция над моделью, чтобы конвейер forge можно было тестировать
 * с фейковыми ответами без сети и без Android.
 */
interface ForgeModel {
    suspend fun complete(systemPrompt: String, userPrompt: String): Result<String>
}

class AiForgeModel @Inject constructor(
    private val aiRepository: AiRepository
) : ForgeModel {
    override suspend fun complete(systemPrompt: String, userPrompt: String): Result<String> =
        aiRepository.sendMessage(
            messages = listOf(Message.createUserMessage("skill_forge", userPrompt)),
            systemPrompt = systemPrompt,
            memoryContext = ""
        ).map { it.text }
}
