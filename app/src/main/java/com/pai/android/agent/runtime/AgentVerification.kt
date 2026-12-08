package com.pai.android.agent.runtime

/**
 * Чистая логика проверки evidence: без Android, легко тестируется.
 */
object AgentVerification {

    fun evaluate(
        spec: VerificationSpec,
        execution: StepExecution,
        expectedOutput: OutputKind = OutputKind.ANY,
        fileExists: (String) -> Boolean = { false }
    ): AgentEvidence {
        if (!execution.success) {
            return AgentEvidence(
                verified = false,
                type = spec.type,
                detail = "Шаг завершился ошибкой: ${execution.error ?: "неизвестная ошибка"}"
            )
        }

        val declared = execution.data["output_kind"]?.toString()
        if (expectedOutput != OutputKind.ANY &&
            declared != null &&
            declared != expectedOutput.name
        ) {
            return AgentEvidence(
                verified = false,
                type = "output_kind",
                detail = "Ожидался $expectedOutput, модель вернула $declared"
            )
        }

        return when (spec.type) {
            VerificationSpec.TYPE_ALWAYS -> AgentEvidence(
                verified = true,
                type = spec.type,
                detail = spec.description.ifBlank { "Действие выполнено" }
            )

            VerificationSpec.TYPE_FILE_EXISTS -> {
                val path = spec.target?.takeIf { it.isNotBlank() }
                    ?: execution.data["path"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: execution.data["file"]?.toString()?.takeIf { it.isNotBlank() }
                val exists = path != null && fileExists(path)
                AgentEvidence(
                    verified = exists,
                    type = spec.type,
                    detail = if (exists) "Файл найден: $path" else "Файл не найден: ${path ?: "путь не указан"}"
                )
            }

            VerificationSpec.TYPE_DOCUMENT -> {
                val path = spec.target?.takeIf { it.isNotBlank() }
                    ?: execution.data["path"]?.toString()?.takeIf { it.isNotBlank() }
                val verifiedFlag = when (val flag = execution.data["verified"]) {
                    is Boolean -> flag
                    else -> flag?.toString()?.toBooleanStrictOrNull() == true
                }
                val exists = path != null && fileExists(path)
                AgentEvidence(
                    verified = verifiedFlag && exists,
                    type = spec.type,
                    detail = when {
                        !exists -> "Файл не найден: ${path ?: "путь не указан"}"
                        !verifiedFlag -> "Рендерер не подтвердил структуру документа"
                        else -> "Документ проверен: $path"
                    }
                )
            }

            VerificationSpec.TYPE_DATA_KEY -> {
                val key = spec.target
                val value = key?.let { execution.data[it] }?.toString()
                val verified = !value.isNullOrBlank()
                AgentEvidence(
                    verified = verified,
                    type = spec.type,
                    detail = if (verified) "Поле '$key' заполнено" else "Поле '$key' пустое"
                )
            }

            VerificationSpec.TYPE_NON_EMPTY -> AgentEvidence(
                verified = execution.output.isNotBlank(),
                type = spec.type,
                detail = if (execution.output.isNotBlank()) {
                    "Получен непустой результат (${execution.output.length} символов)"
                } else {
                    "Пустой результат"
                }
            )

            else -> AgentEvidence(
                verified = false,
                type = spec.type,
                detail = "Неизвестный тип проверки: ${spec.type}"
            )
        }
    }
}
