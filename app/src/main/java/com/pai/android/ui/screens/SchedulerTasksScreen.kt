package com.pai.android.ui.screens

import android.app.Activity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.compose.ui.res.stringResource
import com.pai.android.R
import com.pai.android.agent.ScheduleCalculator
import com.pai.android.agent.ScheduledTask
import com.pai.android.agent.TaskScheduler
import com.pai.android.ui.theme.PaiAmbientBackground
import com.pai.android.ui.theme.PaiCard
import com.pai.android.ui.theme.PaiChipRow
import com.pai.android.ui.theme.PaiFilterChip
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchedulerTasksScreen(navController: NavHostController) {
    val context = LocalContext.current
    val activity = context as? Activity
    val schedulerEntry = remember(activity) {
        if (activity != null) {
            try {
                EntryPointAccessors.fromApplication(
                    activity.applicationContext,
                    SchedulerEntryPoint::class.java
                )
            } catch (e: Exception) {
                println("SchedulerScreen: injection failed: ${e.message}")
                null
            }
        } else null
    }
    val taskScheduler = schedulerEntry?.taskScheduler
    val runHistory = schedulerEntry?.runHistory

    var tasks by remember { mutableStateOf<List<ScheduledTask>>(emptyList()) }
    var showEditDialog by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<ScheduledTask?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deletingTask by remember { mutableStateOf<ScheduledTask?>(null) }
    var runningTaskId by remember { mutableStateOf<String?>(null) }
    var runResult by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(taskScheduler) {
        taskScheduler?.let { scheduler ->
            tasks = scheduler.tasks.value
            scheduler.tasks.collect { updated -> tasks = updated }
        }
    }

    PaiAmbientBackground {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scheduler_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { showHistory = true }) {
                        Icon(
                            Icons.Default.History,
                            contentDescription = stringResource(R.string.scheduler_history)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingTask = null
                    showEditDialog = true
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.scheduler_add_task))
            }
        }
    ) { padding ->
        val templates = listOf(
            ScheduledTask(
                id = "template_morning",
                name = stringResource(R.string.scheduler_template_morning_name),
                prompt = stringResource(R.string.scheduler_template_morning_prompt),
                cronExpression = "08:00",
                approvalMode = "BALANCED"
            ),
            ScheduledTask(
                id = "template_mail",
                name = stringResource(R.string.scheduler_template_mail_name),
                prompt = stringResource(R.string.scheduler_template_mail_prompt),
                intervalMinutes = 30,
                approvalMode = "BALANCED"
            ),
            ScheduledTask(
                id = "template_weekly_report",
                name = stringResource(R.string.scheduler_template_weekly_name),
                prompt = stringResource(R.string.scheduler_template_weekly_prompt),
                cronExpression = "Sun 19:00",
                approvalMode = "BALANCED"
            )
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            item(key = "templates") {
                Text(
                    text = stringResource(R.string.scheduler_templates),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                    templates.forEach { template ->
                        PaiFilterChip(
                            selected = false,
                            label = template.name,
                            onClick = {
                                val scheduler = taskScheduler ?: return@PaiFilterChip
                                if (scheduler.tasks.value.any { it.id == template.id }) {
                                    runResult = "Этот шаблон уже добавлен."
                                } else {
                                    scheduler.addTask(template)
                                    runResult = "Шаблон добавлен: ${template.name}"
                                }
                            }
                        )
                    }
                }
            }

            if (tasks.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.scheduler_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                }
            } else {
                items(tasks, key = { it.id }) { task ->
                    val isSystemTask = task.id == "heartbeat" || task.id == "daily_monitoring" || task.id == "daily_summary"
                    TaskCard(
                        task = task,
                        canDelete = !isSystemTask,
                        onEdit = { editingTask = task; showEditDialog = true },
                        onToggle = { enabled ->
                            taskScheduler?.setEnabled(task.id, enabled)
                            tasks = taskScheduler?.tasks?.value ?: emptyList()
                        },
                        onRun = {
                            if (runningTaskId == null) {
                                runningTaskId = task.id
                                scope.launch {
                                    runResult = taskScheduler?.runNow(task.id)
                                        ?: "Не удалось выполнить задачу"
                                    runningTaskId = null
                                }
                            }
                        },
                        running = runningTaskId == task.id,
                        onDelete = { deletingTask = task; showDeleteConfirm = true }
                    )
                }
            }
        }
    }
    }

    if (showDeleteConfirm && deletingTask != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false; deletingTask = null },
            title = { Text(stringResource(R.string.scheduler_delete_title)) },
            text = { Text(stringResource(R.string.scheduler_delete_message, deletingTask!!.name)) },
            confirmButton = {
                TextButton(onClick = {
                    taskScheduler?.removeTask(deletingTask!!.id)
                    tasks = taskScheduler?.tasks?.value ?: emptyList()
                    showDeleteConfirm = false
                    deletingTask = null
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false; deletingTask = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (runResult != null) {
        AlertDialog(
            onDismissRequest = { runResult = null },
            title = { Text(stringResource(R.string.scheduler_run_result)) },
            text = { Text(runResult!!) },
            confirmButton = {
                TextButton(onClick = { runResult = null }) { Text(stringResource(R.string.ok)) }
            }
        )
    }

    if (showHistory) {
        val records = remember(showHistory) { runHistory?.recent(50).orEmpty() }
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text(stringResource(R.string.scheduler_history)) },
            text = {
                if (records.isEmpty()) {
                    Text(stringResource(R.string.scheduler_history_empty))
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        items(records, key = { "${it.taskId}-${it.finishedAt}" }) { record ->
                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                Text(
                                    text = runHistory?.format(record).orEmpty(),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                if (record.result.isNotBlank()) {
                                    Text(
                                        text = record.result.take(300),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistory = false }) {
                    Text(stringResource(R.string.ok))
                }
            }
        )
    }

    if (showEditDialog) {
        TaskEditDialog(
            task = editingTask,
            onSave = { name, prompt, cron, interval, approvalMode ->
                val scheduler = taskScheduler ?: return@TaskEditDialog
                val existing = editingTask
                val id = existing?.id
                    ?: "task_${System.currentTimeMillis()}_${name.filter { it.isLetterOrDigit() }.take(20)}"
                val newTask = (existing ?: ScheduledTask(
                    id = id,
                    name = name,
                    prompt = prompt
                )).copy(
                    id = id,
                    name = name,
                    prompt = prompt,
                    cronExpression = if (interval > 0) "" else cron,
                    intervalMinutes = interval,
                    enabled = existing?.enabled ?: true,
                    approvalMode = approvalMode
                )
                scheduler.addTask(newTask)
                showEditDialog = false
                editingTask = null
            },
            onDismiss = { showEditDialog = false; editingTask = null }
        )
    }
}

@Composable
private fun TaskCard(
    task: ScheduledTask,
    canDelete: Boolean = true,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRun: () -> Unit,
    running: Boolean,
    onDelete: () -> Unit
) {
    val cron = task.cronExpression
    val parts = cron.split(",").map { it.trim() }
    val first = parts.firstOrNull()?.split(" ")?.filter { it.isNotBlank() } ?: listOf(cron)
    val label = if (task.isInterval) {
        stringResource(R.string.scheduler_every_n_min, task.intervalMinutes)
    } else {
        when {
            first.size == 1 -> stringResource(R.string.scheduler_daily_at, first[0])
            first[0].contains("-") -> stringResource(R.string.scheduler_on_s, first[0])
            first[0].length == 3 && first[0][0].isUpperCase() -> stringResource(R.string.scheduler_weekly_s_at, first[0], first.last())
            else -> stringResource(R.string.scheduler_monthly_s_th, first[0])
        }
    }
    // TODO: заменить на stringResource
    val times = if (parts.size > 1) " (${parts.size} times)" else ""
    val now = System.currentTimeMillis()
    val nextRun = ScheduleCalculator.nextRunAt(task, now)
    val fmt = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }
    val nextLabel = when {
        !task.enabled -> "выключена"
        nextRun == null -> "нет следующего запуска"
        nextRun <= now -> "просрочено: ${fmt.format(Date(nextRun))}"
        else -> "следующий: ${fmt.format(Date(nextRun))}"
    }
    val lastLabel = if (task.lastRunAt > 0) {
        "последний: ${fmt.format(Date(task.lastRunAt))} · ${task.lastStatus}"
    } else {
        "ещё не запускалась"
    }

    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                // TODO: заменить на stringResource
                Text(text = task.name.ifBlank { "Unnamed" }, style = MaterialTheme.typography.titleSmall,
                    color = if (task.enabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = task.prompt.take(80), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = label + times, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary)
                Text(
                    text = "$nextLabel · $lastLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (task.lastResult.isNotBlank() && task.lastStatus == "FAILED") {
                    Text(
                        text = task.lastResult.take(120),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Switch(
                checked = task.enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.padding(end = 4.dp)
            )
            IconButton(onClick = onRun, enabled = !running) {
                Icon(
                    if (running) Icons.Default.HourglassEmpty else Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.scheduler_run_now),
                    tint = MaterialTheme.colorScheme.tertiary
                )
            }
            // TODO: заменить на stringResource
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit", tint = MaterialTheme.colorScheme.primary) }
            if (canDelete) {
                // TODO: заменить на stringResource
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskEditDialog(
    task: ScheduledTask?,
    onSave: (name: String, prompt: String, cron: String, interval: Int, approvalMode: String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(task) { mutableStateOf(task?.name ?: "") }
    var prompt by remember(task) { mutableStateOf(task?.prompt ?: "") }
    var intervalMinutes by remember(task) { mutableStateOf(task?.intervalMinutes?.takeIf { it > 0 } ?: 5) }
    var useInterval by remember(task) { mutableStateOf(task?.isInterval ?: false) }
    var scheduleDirty by remember(task) { mutableStateOf(false) }
    var approvalMode by remember(task) {
        mutableStateOf(
            task?.approvalMode
                ?.uppercase()
                ?.takeIf { it in setOf("ASK_EVERY", "BALANCED", "FULL_AUTO") }
                ?: "BALANCED"
        )
    }

    val originalCron = task?.cronExpression.orEmpty()
    val cron = task?.cronExpression ?: "09:00"
    val cronParts = cron.split(",").map { it.trim() }
    val firstCron = cronParts.firstOrNull() ?: "09:00"
    val firstParts = firstCron.split(" ").filter { it.isNotBlank() }

    var recurrence by remember { mutableStateOf(
        if (task?.isInterval == true) 0 else when {
            firstParts.size == 1 -> 0 // daily
            firstParts[0].contains("-") -> 3 // one-time date
            firstParts[0].length == 3 && firstParts[0][0].isUpperCase() -> 1 // weekly
            else -> 2 // monthly
        }
    )}

    val baseTime = if (firstParts.size >= 1) firstParts.last() else "09:00"
    val baseHour = baseTime.split(":").getOrNull(0)?.toIntOrNull() ?: 9
    val baseMin = baseTime.split(":").getOrNull(1)?.toIntOrNull() ?: 0
    var selectedHour by remember { mutableStateOf(baseHour) }
    var selectedMin by remember { mutableStateOf(baseMin) }

    val weekDays = listOf("Mon","Tue","Wed","Thu","Fri","Sat","Sun")
    var selectedWeekDay by remember { mutableStateOf(
        if (recurrence == 1 && firstParts.size >= 2) firstParts[0] else "Mon"
    )}
    var monthDay by remember { mutableStateOf(
        if (recurrence == 2 && firstParts.size >= 2) firstParts[0].toIntOrNull()?.toString() ?: "1" else "1"
    )}
    var oneTimeDate by remember { mutableStateOf(
        if (recurrence == 3 && firstParts.size >= 2) firstParts[0]
        else java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
    )}

    var showTimePicker by remember { mutableStateOf(false) }

    fun buildCron(): String {
        val time = "%02d:%02d".format(selectedHour, selectedMin)
        return when (recurrence) {
            0 -> time
            1 -> "$selectedWeekDay $time"
            2 -> "$monthDay $time"
            3 -> "$oneTimeDate $time"
            else -> time
        }
    }

    // Не схлопываем multi-time cron, если пользователь менял только имя/промпт.
    fun effectiveCron(): String =
        if (!scheduleDirty && !useInterval && originalCron.isNotBlank()) originalCron
        else buildCron()

    val effective = effectiveCron()
    val scheduleValid = if (useInterval) {
        intervalMinutes in 1..10_080
    } else {
        ScheduleCalculator.parse(effective).isNotEmpty()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (task == null) stringResource(R.string.scheduler_new_task) else stringResource(R.string.scheduler_edit_task)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it },
                    label = { Text(stringResource(R.string.scheduler_name_label)) }, singleLine = true)
                OutlinedTextField(value = prompt, onValueChange = { prompt = it },
                    label = { Text(stringResource(R.string.scheduler_prompt_label)) }, maxLines = 3)

                // Интервальный режим (каждые N минут)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = useInterval, onCheckedChange = {
                        useInterval = it
                        scheduleDirty = true
                    })
                    Text(stringResource(R.string.scheduler_interval_label), style = MaterialTheme.typography.labelLarge)
                }

                if (useInterval) {
                    Text(stringResource(R.string.scheduler_interval_minutes_label), style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = intervalMinutes.toFloat(),
                        onValueChange = { intervalMinutes = it.toInt() },
                        valueRange = 1f..120f,
                        steps = 119
                    )
                    Text(stringResource(R.string.scheduler_every_n_min, intervalMinutes), style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(stringResource(R.string.scheduler_recurrence_label), style = MaterialTheme.typography.labelLarge)
                    PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                        listOf(
                            stringResource(R.string.scheduler_daily) to 0,
                            stringResource(R.string.scheduler_weekly) to 1,
                            stringResource(R.string.scheduler_monthly) to 2,
                            stringResource(R.string.scheduler_once) to 3
                        ).forEach { (label, idx) ->
                            PaiFilterChip(
                                selected = recurrence == idx,
                                label = label,
                                onClick = {
                                    recurrence = idx
                                    scheduleDirty = true
                                }
                            )
                        }
                    }
                }

                Text(
                    stringResource(R.string.scheduler_approval_label),
                    style = MaterialTheme.typography.labelLarge
                )
                PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                    listOf(
                        "ASK_EVERY" to stringResource(R.string.scheduler_approval_ask),
                        "BALANCED" to stringResource(R.string.scheduler_approval_balanced),
                        "FULL_AUTO" to stringResource(R.string.scheduler_approval_full)
                    ).forEach { (mode, label) ->
                        PaiFilterChip(
                            selected = approvalMode == mode,
                            label = label,
                            onClick = { approvalMode = mode }
                        )
                    }
                }
                Text(
                    text = when (approvalMode) {
                        "ASK_EVERY" -> stringResource(R.string.scheduler_approval_ask_desc)
                        "FULL_AUTO" -> stringResource(R.string.scheduler_approval_full_desc)
                        else -> stringResource(R.string.scheduler_approval_balanced_desc)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.scheduler_at), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { showTimePicker = true }) {
                        Text("%02d:%02d".format(selectedHour, selectedMin))
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }

                if (recurrence == 1) {
                    Text(stringResource(R.string.scheduler_on_label), style = MaterialTheme.typography.labelMedium)
                    PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                        weekDays.forEach { day ->
                            PaiFilterChip(
                                selected = selectedWeekDay == day,
                                label = day,
                                onClick = {
                                    selectedWeekDay = day
                                    scheduleDirty = true
                                }
                            )
                        }
                    }
                }

                if (recurrence == 2) {
                    OutlinedTextField(value = monthDay, onValueChange = {
                        monthDay = it
                        scheduleDirty = true
                    }, label = { Text(stringResource(R.string.scheduler_day_of_month)) }, singleLine = true)
                }

                if (recurrence == 3) {
                    OutlinedTextField(value = oneTimeDate, onValueChange = {
                        oneTimeDate = it
                        scheduleDirty = true
                    }, label = { Text(stringResource(R.string.scheduler_date_format)) }, singleLine = true)
                }

                if (!scheduleValid) {
                    Text(
                        text = stringResource(R.string.scheduler_invalid_schedule),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && scheduleValid,
                onClick = {
                    if (name.isNotBlank() && scheduleValid) {
                        onSave(
                            name,
                            prompt,
                            effective,
                            if (useInterval) intervalMinutes else 0,
                            approvalMode
                        )
                    }
                }
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )

    if (showTimePicker) {
        TimePickerDialog(
            initialHour = selectedHour, initialMinute = selectedMin,
            onConfirm = { h, m ->
                selectedHour = h
                selectedMin = m
                scheduleDirty = true
                showTimePicker = false
            },
            onDismiss = { showTimePicker = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerDialog(
    initialHour: Int, initialMinute: Int,
    onConfirm: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val state = rememberTimePickerState(initialHour = initialHour, initialMinute = initialMinute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.scheduler_select_time)) },
        text = { TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onConfirm(state.hour, state.minute); onDismiss() }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface SchedulerEntryPoint {
    val taskScheduler: TaskScheduler
    val runHistory: com.pai.android.agent.SchedulerRunHistory
}
