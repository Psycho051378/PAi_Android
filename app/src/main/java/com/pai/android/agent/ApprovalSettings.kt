package com.pai.android.agent

import android.content.Context
import com.pai.android.agent.runtime.ActionDecision
import com.pai.android.agent.runtime.StepEffect
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Пользовательский режим подтверждений.
 *
 * По умолчанию агент спрашивает перед внешними и необратимыми действиями.
 * Для голосового сценария пользователь может разрешить внешние команды
 * (звонки, SMS, письма, умный дом) без диалога. Необратимые действия
 * вынесены в отдельный, более опасный переключатель.
 */
@Singleton
class ApprovalSettings @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        const val PREFS = "approval_prefs"
        const val KEY_EXTERNAL = "auto_approve_external"
        const val KEY_IRREVERSIBLE = "auto_approve_irreversible"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val autoApproveExternal: Boolean
        get() = prefs.getBoolean(KEY_EXTERNAL, false)

    val autoApproveIrreversible: Boolean
        get() = prefs.getBoolean(KEY_IRREVERSIBLE, false)

    fun setAutoApproveExternal(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_EXTERNAL, enabled).apply()
    }

    fun setAutoApproveIrreversible(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_IRREVERSIBLE, enabled).apply()
    }

    /**
     * Можно ли пропустить диалог подтверждения для решения политики.
     * READ/LOCAL_WRITE и так не требуют подтверждения.
     */
    fun canAutoApprove(decision: ActionDecision): Boolean {
        if (!decision.requiresApproval) return true
        return when (decision.effect) {
            StepEffect.EXTERNAL -> autoApproveExternal
            StepEffect.IRREVERSIBLE -> autoApproveIrreversible
            StepEffect.READ, StepEffect.LOCAL_WRITE -> true
        }
    }
}

/** Чистая проверка для тестов и для UI-предпросмотра. */
object ApprovalPolicy {
    fun autoApprove(
        effect: StepEffect,
        externalEnabled: Boolean,
        irreversibleEnabled: Boolean
    ): Boolean = when (effect) {
        StepEffect.READ, StepEffect.LOCAL_WRITE -> true
        StepEffect.EXTERNAL -> externalEnabled
        StepEffect.IRREVERSIBLE -> irreversibleEnabled
    }
}
