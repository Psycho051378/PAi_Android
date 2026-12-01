package com.pai.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import com.pai.android.presentation.agent.AgentTaskHistoryViewModel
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Задачи агента", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = { navController?.navigateUp() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.tasks, key = { it.id }) { task ->
                AgentTaskCard(task = task, onClick = { viewModel.select(task) })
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
                        Text("Ошибка: $it", fontSize = 11.sp, color = Color(0xFFE53935))
                    }
                    state.steps.forEach { step ->
                        StepRow(step)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.clearSelection() }) {
                    Text("Закрыть")
                }
            }
        )
    }
}

@Composable
private fun AgentTaskCard(task: AgentTaskEntity, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                Text(it.take(180), fontSize = 11.sp, color = Color(0xFFE53935))
            }
            Text("taskId: ${task.id.take(8)}…  нажми для шагов", fontSize = 10.sp, color = Color.Gray)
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
            color = Color.Gray
        )
        step.observation?.takeIf { it.isNotBlank() }?.let {
            Text("Результат: ${it.take(300)}", fontSize = 10.sp)
        }
        step.error?.takeIf { it.isNotBlank() }?.let {
            Text("Ошибка: ${it.take(300)}", fontSize = 10.sp, color = Color(0xFFE53935))
        }
    }
}

private fun statusColor(status: String): Color = when (status) {
    "COMPLETED" -> Color(0xFF43A047)
    "FAILED", "CANCELLED" -> Color(0xFFE53935)
    "AWAITING_APPROVAL" -> Color(0xFFFB8C00)
    else -> Color(0xFF1E88E5)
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
