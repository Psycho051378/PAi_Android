package com.pai.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import com.pai.android.presentation.agent.AgentTaskHistoryViewModel
import com.pai.android.ui.theme.PaiAmbientBackground
import com.pai.android.ui.theme.PaiCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Журнал задач агента: можно проверить, что осталось после рестарта,
 * какие шаги были подтверждены и чем именно.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentTaskHistoryScreen(
    navController: NavController? = null,
    viewModel: AgentTaskHistoryViewModel = hiltViewModel()
) {
    val state = viewModel.state.collectAsState().value
    var deleteTarget by remember { mutableStateOf<AgentTaskEntity?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    val finishedCount = state.tasks.count { it.status in FINISHED_STATUSES }

    PaiAmbientBackground {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_agent_tasks), fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                ),
                navigationIcon = {
                    IconButton(onClick = { navController?.navigateUp() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showClearDialog = true },
                        enabled = finishedCount > 0
                    ) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = stringResource(R.string.agent_tasks_clear_finished)
                        )
                    }
                }
            )
        }
    ) { padding ->
        if (state.tasks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Text(
                    text = stringResource(R.string.agent_tasks_empty),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 16.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.tasks, key = { it.id }) { task ->
                    AgentTaskCard(
                        task = task,
                        onClick = { viewModel.select(task) },
                        onDelete = { deleteTarget = task }
                    )
                }
            }
        }
    }

    state.selected?.let { task ->
        AlertDialog(
            onDismissRequest = { viewModel.clearSelection() },
            title = { Text(task.goal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Статус: ${task.status}", fontSize = 12.sp)
                    task.answer?.takeIf { it.isNotBlank() }?.let {
                        Text("Ответ: ${it.take(1200)}", fontSize = 11.sp)
                    }
                    task.error?.takeIf { it.isNotBlank() }?.let {
                        Text("Ошибка: $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    }
                    state.steps.forEach { step ->
                        StepRow(step)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.clearSelection() }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }

    deleteTarget?.let { task ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.agent_tasks_delete)) },
            text = { Text(stringResource(R.string.agent_tasks_delete_confirm, task.goal)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(task)
                        deleteTarget = null
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.agent_tasks_clear_finished)) },
            text = {
                Text(
                    stringResource(R.string.agent_tasks_clear_finished_confirm, finishedCount)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteFinished()
                        showClearDialog = false
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
    }
}

@Composable
private fun AgentTaskCard(
    task: AgentTaskEntity,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    PaiCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(task.goal, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2)
                Text(
                    text = "${task.status} · ${formatTime(task.createdAt)}",
                    fontSize = 11.sp,
                    color = statusColor(task.status)
                )
                task.answer?.takeIf { it.isNotBlank() }?.let {
                    Text(it.take(180), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                task.error?.takeIf { it.isNotBlank() }?.let {
                    Text(it.take(180), fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
                Text("taskId: ${task.id.take(8)}…  нажми для шагов", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.agent_tasks_delete),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun StepRow(step: AgentStepEntity) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "${stepSymbol(step.status)} ${step.title}",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "${step.skill} · ${step.status} · ${step.effect}/${step.risk}",
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        step.observation?.takeIf { it.isNotBlank() }?.let {
            Text("Результат: ${it.take(300)}", fontSize = 10.sp)
        }
        step.error?.takeIf { it.isNotBlank() }?.let {
            Text("Ошибка: ${it.take(300)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

private val FINISHED_STATUSES = setOf("COMPLETED", "FAILED", "CANCELLED")

@Composable
private fun statusColor(status: String): Color = when (status) {
    "COMPLETED" -> MaterialTheme.colorScheme.tertiary
    "FAILED", "CANCELLED" -> MaterialTheme.colorScheme.error
    "AWAITING_APPROVAL" -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.primary
}

private fun stepSymbol(status: String): String = when (status) {
    "COMPLETED" -> "✓"
    "FAILED" -> "✗"
    "RUNNING" -> "▶"
    "AWAITING_APPROVAL" -> "?"
    "SKIPPED" -> "–"
    else -> "·"
}

private fun formatTime(timestamp: Long): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(timestamp))
