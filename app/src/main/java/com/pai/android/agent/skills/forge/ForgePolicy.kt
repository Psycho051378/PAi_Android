package com.pai.android.agent.skills.forge

import com.pai.android.agent.skills.PythonSkill
import com.pai.android.agent.skills.PythonVerifier
import javax.inject.Inject

data class ForgePolicyResult(
    val ok: Boolean,
    val findings: List<String> = emptyList()
)

/**
 * Статическая проверка сгенерированного Python-кода. Код не исполняется:
 * ast-аудит смотрит импорты, вызовы и режимы open.
 */
interface ForgePolicy {
    fun check(code: String, capabilities: Set<String>): ForgePolicyResult
}

class PythonForgePolicy @Inject constructor() : ForgePolicy {
    override fun check(code: String, capabilities: Set<String>): ForgePolicyResult {
        if (!PythonSkill.enabled) {
            return ForgePolicyResult(false, listOf("Python выключен в разделе «Навыки»"))
        }
        val result = PythonVerifier.checkPolicy(
            code = code,
            allowNetwork = "network" in capabilities,
            allowFileWrite = "files" in capabilities
        )
        return ForgePolicyResult(
            ok = result.ok,
            findings = result.findings.ifEmpty {
                listOfNotNull(result.error?.takeIf { it.isNotBlank() })
            }
        )
    }
}
