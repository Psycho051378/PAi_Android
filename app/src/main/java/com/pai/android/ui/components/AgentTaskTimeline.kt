package com.pai.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pai.android.agent.runtime.AgentStepStatus
import com.pai.android.agent.runtime.AgentTaskSnapshot
import com.pai.android.agent.runtime.AgentTaskStatus

/**
 * Живой таймлайн задачи агента: что спланировали, что выполнили,
 * чем подтвердили. Это и есть экран контроля, а не «ответ модели».
 */
@Composable
fun AgentTaskTimeline(
    task: AgentTaskSnapshot,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    onStop: (() -> Unit)? = null
) {
    val statusColor = when (task.status) {
        AgentTaskStatus.COMPLETED -> MaterialTheme.colorScheme.tertiary
        AgentTaskStatus.FAILED, AgentTaskStatus.CANCELLED -> MaterialTheme.colorScheme.error
        AgentTaskStatus.AWAITING_APPROVAL -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.primary
    }
    val canStop = onStop != null && task.status in setOf(
        AgentTaskStatus.CREATED,
        AgentTaskStatus.PLANNING,
        AgentTaskStatus.RUNNING,
        AgentTaskStatus.AWAITING_APPROVAL,
        AgentTaskStatus.VERIFYING
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.30f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Задача агента",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = taskStatusLabel(task.status),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = statusColor
                )
                if (canStop) {
                    IconButton(onClick = onStop!!, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = "Остановить задачу",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (onClose != null) {
                    IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Закрыть задачу",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Text(
                text = task.goal,
                fontSize = 11.sp,
                maxLines = 2,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            task.steps.forEach { step ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stepSymbol(step.status),
                        fontSize = 12.sp,
                        color = stepColor(step.status),
                        modifier = Modifier.width(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = step.title, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        val executorText = if (
                            step.executor == com.pai.android.agent.runtime.StepExecutor.TOOL &&
                            step.skill.isNotBlank()
                        ) {
                            "tool: ${step.skill}"
                        } else {
                            executorLabel(step.executor)
                        }
                        Text(
                            text = "$executorText · ${stepStatusLabel(step.status)}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        step.evidence?.let { evidence ->
                            Text(
                                text = "${if (evidence.verified) "✓" else "✗"} ${evidence.detail}",
                                fontSize = 10.sp,
                                color = if (evidence.verified) MaterialTheme.colorScheme.tertiary
                                else MaterialTheme.colorScheme.error,
                                maxLines = 2
                            )
                        }
                        step.error?.takeIf { it.isNotBlank() }?.let { error ->
                            Text(
                                text = "Ошибка: $error",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2
                            )
                        }
                    }
                }
            }
            task.error?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    text = error,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun stepSymbol(status: AgentStepStatus): String = when (status) {
    AgentStepStatus.COMPLETED -> "✓"
    AgentStepStatus.FAILED -> "✗"
    AgentStepStatus.RUNNING -> "▶"
    AgentStepStatus.AWAITING_APPROVAL -> "?"
    AgentStepStatus.SKIPPED -> "–"
    AgentStepStatus.PENDING -> "·"
}

@Composable
private fun stepColor(status: AgentStepStatus): Color = when (status) {
    AgentStepStatus.COMPLETED -> MaterialTheme.colorScheme.tertiary
    AgentStepStatus.FAILED -> MaterialTheme.colorScheme.error
    AgentStepStatus.RUNNING -> MaterialTheme.colorScheme.primary
    AgentStepStatus.AWAITING_APPROVAL -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun taskStatusLabel(status: AgentTaskStatus): String = when (status) {
    AgentTaskStatus.CREATED -> "Создана"
    AgentTaskStatus.PLANNING -> "Планирование"
    AgentTaskStatus.AWAITING_APPROVAL -> "Ждёт подтверждения"
    AgentTaskStatus.RUNNING -> "Выполняется"
    AgentTaskStatus.VERIFYING -> "Проверка"
    AgentTaskStatus.COMPLETED -> "Подтверждена"
    AgentTaskStatus.FAILED -> "Ошибка"
    AgentTaskStatus.CANCELLED -> "Отменена"
}

private fun executorLabel(executor: com.pai.android.agent.runtime.StepExecutor): String =
    when (executor) {
        com.pai.android.agent.runtime.StepExecutor.LOCAL -> "local"
        com.pai.android.agent.runtime.StepExecutor.CLOUD -> "cloud"
        com.pai.android.agent.runtime.StepExecutor.SYNTHESIS -> "synthesis"
        com.pai.android.agent.runtime.StepExecutor.TOOL -> "tool"
        com.pai.android.agent.runtime.StepExecutor.AUTO -> "auto"
    }

private fun stepStatusLabel(status: AgentStepStatus): String = when (status) {
    AgentStepStatus.PENDING -> "ожидает"
    AgentStepStatus.AWAITING_APPROVAL -> "ждёт подтверждения"
    AgentStepStatus.RUNNING -> "выполняется"
    AgentStepStatus.COMPLETED -> "подтверждён"
    AgentStepStatus.FAILED -> "ошибка"
    AgentStepStatus.SKIPPED -> "пропущен"
}
