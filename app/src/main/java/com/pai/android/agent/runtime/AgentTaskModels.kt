package com.pai.android.agent.runtime

import com.pai.android.data.model.Attachment
import com.pai.android.agent.permissions.PermissionSuggestion

/**
 * Состояния задачи агента. Переходы делает только AgentTaskRunner.
 */
enum class AgentTaskStatus {
    CREATED,
    PLANNING,
    AWAITING_APPROVAL,
    RUNNING,
    VERIFYING,
    COMPLETED,
    FAILED,
    CANCELLED
}

enum class AgentStepStatus {
    PENDING,
    AWAITING_APPROVAL,
    RUNNING,
    COMPLETED,
    FAILED,
    SKIPPED
}

/** Характер побочного эффекта шага: чем правее, тем опаснее. */
enum class StepEffect {
    READ,
    LOCAL_WRITE,
    EXTERNAL,
    IRREVERSIBLE
}

enum class RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}

/**
 * Кто исполняет шаг. AUTO сохраняет прежнее поведение AgentStepExecutor,
 * TOOL — навык/инструмент, LOCAL — LiteRT, CLOUD — сетевая модель,
 * SYNTHESIS — финальная сборка результата управляющей моделью.
 */
enum class StepExecutor {
    AUTO,
    TOOL,
    LOCAL,
    CLOUD,
    SYNTHESIS
}

/**
 * Ожидаемый тип результата шага. Это контракт, а не догадка по тексту:
 * шаг отчёта обязан вернуть TEXT, шаг генерации кода — CODE, файловая
 * запись — FILE. Проверка не даёт коду стать «готовым ответом».
 */
enum class OutputKind {
    ANY,
    TEXT,
    CODE,
    FILE,
    JSON;

    companion object {
        fun from(value: String?): OutputKind = when (value?.trim()?.lowercase()) {
            "text" -> TEXT
            "code", "source", "program" -> CODE
            "file" -> FILE
            "json" -> JSON
            else -> ANY
        }
    }
}

/**
 * Проверка результата шага. Детерминированная: не полагается на слова модели.
 */
data class VerificationSpec(
    val type: String,
    val target: String? = null,
    val description: String = ""
) {
    companion object {
        const val TYPE_NON_EMPTY = "non_empty"
        const val TYPE_FILE_EXISTS = "file_exists"
        const val TYPE_DATA_KEY = "data_key"
        const val TYPE_DOCUMENT = "document"
        const val TYPE_ALWAYS = "always"

        fun nonEmpty(): VerificationSpec =
            VerificationSpec(TYPE_NON_EMPTY, description = "Непустой результат")

        fun fileExists(path: String): VerificationSpec =
            VerificationSpec(TYPE_FILE_EXISTS, target = path, description = "Файл существует: $path")

        /** Путь берётся из data["path"] или data["file"] результата шага. */
        fun fileCreated(): VerificationSpec =
            VerificationSpec(TYPE_FILE_EXISTS, description = "Файл создан")

        /** Документ создан и рендерер подтвердил структуру (data["verified"]). */
        fun document(path: String? = null): VerificationSpec =
            VerificationSpec(
                TYPE_DOCUMENT,
                target = path,
                description = "Документ создан и проверен"
            )

        fun dataKey(key: String): VerificationSpec =
            VerificationSpec(TYPE_DATA_KEY, target = key, description = "Поле $key заполнено")

        fun always(description: String = "Внешнее действие выполнено"): VerificationSpec =
            VerificationSpec(TYPE_ALWAYS, description = description)
    }
}

/** Один шаг типизированного плана. */
data class TaskStepSpec(
    val index: Int,
    val title: String,
    val skill: String,
    val params: Map<String, Any> = emptyMap(),
    val outputVariable: String? = null,
    val effect: StepEffect = StepEffect.READ,
    val risk: RiskLevel = RiskLevel.LOW,
    val verification: VerificationSpec = VerificationSpec.nonEmpty(),
    val expectation: String = "",
    val timeoutMs: Long = 120_000L,
    val maxAttempts: Int = 1,
    val idempotent: Boolean = true,
    val executor: StepExecutor = StepExecutor.AUTO,
    /** id шагов, результаты которых обязан получить этот шаг. */
    val dependsOn: List<String> = emptyList(),
    /** Приватные данные нельзя отправлять в облако даже как fallback. */
    val localOnly: Boolean = false,
    /**
     * Контракт типа результата. Nullable из-за старых planJson в журнале,
     * где поля ещё не было; читать через [outputKind].
     */
    val expectedOutput: OutputKind? = null
) {
    val outputKind: OutputKind
        get() = expectedOutput ?: OutputKind.ANY
}

data class TaskPlan(
    val goal: String,
    val steps: List<TaskStepSpec>,
    val reasoning: String = "",
    val riskLevel: RiskLevel = RiskLevel.LOW
)

/**
 * Группа действий для политики подтверждений. Она шире, чем StepEffect:
 * позволяет отдельно разрешать чтение, локальную запись, внешние действия,
 * удаление и исполнение кода.
 */
enum class ActionGroup {
    READ,
    LOCAL_WRITE,
    EXTERNAL,
    DESTRUCTIVE,
    CODE
}

data class ActionDecision(
    val effect: StepEffect,
    val risk: RiskLevel,
    val requiresApproval: Boolean,
    val reason: String,
    val group: ActionGroup = defaultGroup(effect)
)

private fun defaultGroup(effect: StepEffect): ActionGroup = when (effect) {
    StepEffect.READ -> ActionGroup.READ
    StepEffect.LOCAL_WRITE -> ActionGroup.LOCAL_WRITE
    StepEffect.EXTERNAL -> ActionGroup.EXTERNAL
    StepEffect.IRREVERSIBLE -> ActionGroup.DESTRUCTIVE
}

/**
 * Политика подтверждений на конкретную задачу.
 *
 * ASK_EVERY — спрашивать перед любым изменяющим действием.
 * BALANCED — чтение и локальная запись автоматически, внешние/удаление/код — с подтверждением.
 * FULL_AUTO — полная автономность в рамках этой задачи (осознанный выбор пользователя).
 */
enum class ApprovalMode {
    ASK_EVERY,
    BALANCED,
    FULL_AUTO
}

data class TaskApprovalPolicy(
    val mode: ApprovalMode = ApprovalMode.BALANCED,
    val allowedGroups: Set<ActionGroup> = setOf(ActionGroup.READ, ActionGroup.LOCAL_WRITE)
) {
    fun requiresApproval(decision: ActionDecision): Boolean {
        if (decision.group == ActionGroup.READ) return false
        return when (mode) {
            ApprovalMode.ASK_EVERY -> true
            ApprovalMode.BALANCED -> decision.group !in allowedGroups
            ApprovalMode.FULL_AUTO -> false
        }
    }

    companion object {
        fun fromStored(value: String?): TaskApprovalPolicy {
            val mode = runCatching {
                ApprovalMode.valueOf(value.orEmpty().uppercase())
            }.getOrDefault(ApprovalMode.BALANCED)
            return TaskApprovalPolicy(mode)
        }
    }
}

/**
 * Итоговое решение о подтверждении шага.
 *
 * [stepExplicitlyApproved] относится только к конкретному шагу: разрешение,
 * выданное в уведомлении, не расширяется на следующие опасные действия.
 */
fun needsUserApproval(
    policy: TaskApprovalPolicy,
    decision: ActionDecision,
    globalAutoApproved: Boolean,
    stepExplicitlyApproved: Boolean
): Boolean {
    if (stepExplicitlyApproved) return false
    if (globalAutoApproved) return false
    return policy.requiresApproval(decision)
}

data class PlanValidation(
    val valid: Boolean,
    val errors: List<String> = emptyList()
)

data class AgentEvidence(
    val verified: Boolean,
    val type: String,
    val detail: String,
    val at: Long = System.currentTimeMillis()
)

data class StepExecution(
    val success: Boolean,
    val output: String,
    val data: Map<String, Any> = emptyMap(),
    val error: String? = null,
    val confirmationRequired: Boolean = false,
    val confirmationQuestion: String? = null
)

data class AgentRunRequest(
    val query: String,
    val context: String,
    val chatId: String,
    val attachments: List<Attachment> = emptyList(),
    /**
     * false для фонового голоса/сервиса: если шаг требует подтверждения,
     * лучше сразу вернуть ошибку, чем держать задачу 5 минут без UI.
     */
    val interactiveApproval: Boolean = true,
    /**
     * true для запуска из планировщика: это уже выполнение задачи,
     * а не новый чат-запрос. Отключает retry-эвристики и «тривиальный» путь.
     */
    val scheduledTask: Boolean = false,
    /** ID задачи планировщика, если запуск пришёл из него. */
    val scheduledTaskId: String? = null,
    /** Человекочитаемое имя задачи планировщика для уведомлений. */
    val scheduledTaskName: String? = null,
    /** Политика подтверждений, выбранная для этой задачи. */
    val approvalPolicy: TaskApprovalPolicy = TaskApprovalPolicy(),
    /**
     * Шаги, которые пользователь уже разрешил в фоновом подтверждении.
     * Действует только на этот запуск и только на точные id шагов:
     * остальные опасные шаги снова проходят через политику.
     */
    val approvedStepIds: Set<String> = emptySet()
)

data class AgentRunResult(
    val taskId: String,
    val success: Boolean,
    val answer: String,
    val error: String? = null,
    val evidence: List<AgentEvidence> = emptyList(),
    /** Задача остановлена на шаге, который ждёт фонового подтверждения. */
    val awaitingApproval: Boolean = false
)

data class AgentStepSnapshot(
    val id: String,
    val stepIndex: Int,
    val title: String,
    val skill: String,
    val status: AgentStepStatus,
    val effect: StepEffect,
    val risk: RiskLevel,
    val observation: String?,
    val evidence: AgentEvidence?,
    val error: String?,
    val executor: StepExecutor = StepExecutor.AUTO,
    val dependsOn: List<String> = emptyList()
)

data class AgentTaskSnapshot(
    val taskId: String,
    val chatId: String,
    val goal: String,
    val status: AgentTaskStatus,
    val steps: List<AgentStepSnapshot>,
    val answer: String? = null,
    val error: String? = null
)

data class ApprovalRequest(
    val id: String,
    val taskId: String,
    val stepId: String,
    val title: String,
    val description: String,
    val risk: RiskLevel,
    val effect: StepEffect,
    /** Навык шага — нужен для предложения «разрешить всегда». */
    val skill: String = "",
    /** Конкретная область, которую можно сохранить как правило. */
    val suggestion: PermissionSuggestion? = null
)
