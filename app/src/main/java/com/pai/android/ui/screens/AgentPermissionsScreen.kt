package com.pai.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.pai.android.agent.FileManager
import com.pai.android.agent.ScheduledTask
import com.pai.android.agent.TaskScheduler
import com.pai.android.agent.mcp.McpConfigStore
import com.pai.android.agent.mcp.McpProtocol
import com.pai.android.agent.permissions.PermissionEffect
import com.pai.android.agent.permissions.PermissionPreset
import com.pai.android.agent.permissions.PermissionRule
import com.pai.android.agent.permissions.ScopedPermissionStore
import com.pai.android.data.repository.SmartHomeRepository
import com.pai.android.ui.theme.PaiAmbientBackground
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private data class RuleDraft(
    val id: String? = null,
    val domain: String = "home",
    val resource: String = "*",
    val actions: Set<String> = setOf("control"),
    val effect: PermissionEffect = PermissionEffect.ALLOW,
    val label: String = "",
    val expiresAt: Long? = null,
    val taskId: String? = null
)

private data class QuickScope(
    val title: String,
    val subtitle: String = "",
    val draft: RuleDraft
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentPermissionsScreen(navController: NavHostController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entry = remember {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            AgentPermissionsEntryPoint::class.java
        )
    }
    val store = entry.permissionStore
    val mcpStore = entry.mcpConfigStore
    val fileManager = entry.fileManager
    val smartHome = entry.smartHomeRepository
    val scheduler = entry.taskScheduler

    var rules by remember { mutableStateOf(store.rules()) }
    var preset by remember { mutableStateOf(store.preset()) }
    var rooms by remember { mutableStateOf<List<String>>(emptyList()) }
    var devices by remember { mutableStateOf<List<String>>(emptyList()) }
    var folders by remember { mutableStateOf<List<String>>(emptyList()) }
    var mcpServers by remember { mutableStateOf<List<String>>(emptyList()) }
    var mcpTools by remember { mutableStateOf<List<String>>(emptyList()) }
    var tasks by remember { mutableStateOf<List<ScheduledTask>>(emptyList()) }
    var editor by remember { mutableStateOf<RuleDraft?>(null) }

    fun reload() {
        rules = store.rules()
        preset = store.preset()
    }

    LaunchedEffect(Unit) {
        scope.launch {
            rooms = runCatching {
                smartHome.getAllNetworks()
                    .flatMap { smartHome.getDevices(it.id) }
                    .mapNotNull { smartHome.deviceGroup(it)?.trim()?.takeIf { g -> g.isNotBlank() } }
                    .distinct()
                    .sorted()
            }.getOrDefault(emptyList())
            devices = runCatching {
                smartHome.getAllNetworks()
                    .flatMap { smartHome.getDevices(it.id) }
                    .map { it.displayName.ifBlank { it.hostname }.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sorted()
            }.getOrDefault(emptyList())
            folders = runCatching {
                fileManager.listFiles("", recursive = false)
                    .filter { it.isDirectory }
                    .map { it.path }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sorted()
            }.getOrDefault(emptyList())
            mcpServers = runCatching {
                mcpStore.servers().map { it.name }.distinct().sorted()
            }.getOrDefault(emptyList())
            mcpTools = runCatching {
                mcpStore.allTools().map { it.name }.distinct().sorted()
            }.getOrDefault(emptyList())
            tasks = scheduler.tasks.value
        }
    }

    val quickScopes = buildList {
        rooms.take(12).forEach { room ->
            add(
                QuickScope(
                    title = "Комната: $room",
                    subtitle = "Разрешить управление устройствами комнаты",
                    draft = RuleDraft(
                        domain = "home",
                        resource = "room:${slug(room)}",
                        actions = setOf("control", "read"),
                        effect = PermissionEffect.ALLOW,
                        label = "Комната $room"
                    )
                )
            )
        }
        devices.take(12).forEach { device ->
            add(
                QuickScope(
                    title = "Устройство: $device",
                    subtitle = "Разрешить команды этому устройству",
                    draft = RuleDraft(
                        domain = "home",
                        resource = "device:${slug(device)}",
                        actions = setOf("control", "read"),
                        effect = PermissionEffect.ALLOW,
                        label = "Устройство $device"
                    )
                )
            )
        }
        folders.take(8).forEach { folder ->
            add(
                QuickScope(
                    title = "Папка: $folder",
                    subtitle = "Чтение и запись внутри папки",
                    draft = RuleDraft(
                        domain = "files",
                        resource = "$folder/**",
                        actions = setOf("read", "write"),
                        effect = PermissionEffect.ASK,
                        label = "Папка $folder"
                    )
                )
            )
        }
        mcpServers.take(8).forEach { server ->
            val prefix = mcpServerPrefix(mcpStore, server)
            add(
                QuickScope(
                    title = "MCP: $server",
                    subtitle = "Правило для инструментов сервера",
                    draft = RuleDraft(
                        domain = "mcp",
                        resource = if (prefix.isNotBlank()) "${prefix}_*" else "*",
                        actions = setOf("call"),
                        effect = PermissionEffect.ASK,
                        label = "MCP $server"
                    )
                )
            )
        }
        mcpTools.take(8).forEach { tool ->
            add(
                QuickScope(
                    title = "MCP tool: $tool",
                    subtitle = "Точное правило для инструмента",
                    draft = RuleDraft(
                        domain = "mcp",
                        resource = tool,
                        actions = setOf("call"),
                        effect = PermissionEffect.ASK,
                        label = "MCP $tool"
                    )
                )
            )
        }
        tasks.take(8).forEach { task ->
            add(
                QuickScope(
                    title = "Задача: ${task.name}",
                    subtitle = "Права только для этой scheduled-задачи",
                    draft = RuleDraft(
                        domain = "home",
                        resource = "*",
                        actions = setOf("control"),
                        effect = PermissionEffect.ALLOW,
                        label = "Задача ${task.name}",
                        taskId = task.id
                    )
                )
            )
        }
    }

    PaiAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text("Права агента") },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Назад")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    )
                )
            },
            floatingActionButton = {
                Button(onClick = { editor = RuleDraft() }) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Правило")
                }
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    ) {
                        Text(
                            text = "Правила уточняют подтверждения. DENY сильнее всех, ASK спрашивает " +
                                "даже при глобальном автоподтверждении, ALLOW пропускает без диалога.",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                item {
                    Text("Пресет", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PermissionPreset.entries.forEach { option ->
                            FilterChip(
                                selected = preset == option,
                                onClick = {
                                    store.applyPreset(option)
                                    reload()
                                },
                                label = { Text(option.title) }
                            )
                        }
                    }
                    Text(
                        "Пресет заменяет только правила источника preset; ваши правила сохраняются.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                if (quickScopes.isNotEmpty()) {
                    item {
                        Text(
                            "Быстрые области",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    items(quickScopes) { quick ->
                        QuickScopeCard(quick) { editor = quick.draft }
                    }
                }

                item {
                    Text(
                        "Правила (${rules.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (rules.isEmpty()) {
                    item {
                        Text(
                            "Пока нет правил. Выберите пресет или добавьте область.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(rules, key = { it.id }) { rule ->
                        RuleCard(
                            rule = rule,
                            onEdit = {
                                editor = RuleDraft(
                                    id = rule.id,
                                    domain = rule.domain,
                                    resource = rule.resourcePattern,
                                    actions = rule.actions,
                                    effect = rule.effect,
                                    label = rule.label,
                                    expiresAt = rule.expiresAt,
                                    taskId = rule.taskId
                                )
                            },
                            onDelete = {
                                store.delete(rule.id)
                                reload()
                            }
                        )
                    }
                }
            }
        }
    }

    editor?.let { draft ->
        RuleEditorDialog(
            initial = draft,
            tasks = tasks,
            onDismiss = { editor = null },
            onSave = { updated ->
                store.save(
                    PermissionRule(
                        id = updated.id ?: UUID.randomUUID().toString(),
                        domain = updated.domain.trim().ifBlank { "skill" },
                        resourcePattern = updated.resource.trim().ifBlank { "*" },
                        actions = updated.actions.map { it.lowercase() }.toSet(),
                        effect = updated.effect,
                        label = updated.label.trim(),
                        source = "user",
                        priority = 10,
                        expiresAt = updated.expiresAt,
                        taskId = updated.taskId
                    )
                )
                editor = null
                reload()
            }
        )
    }
}

@Composable
private fun QuickScopeCard(quick: QuickScope, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Security,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(quick.title, style = MaterialTheme.typography.titleSmall)
                if (quick.subtitle.isNotBlank()) {
                    Text(
                        quick.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TextButton(onClick = onClick) { Text("Настроить") }
        }
    }
}

@Composable
private fun RuleCard(rule: PermissionRule, onEdit: () -> Unit, onDelete: () -> Unit) {
    val expiry = remember(rule.expiresAt) {
        rule.expiresAt?.let {
            "до " + SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(it))
        } ?: "бессрочно"
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = effectLabel(rule.effect),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = effectColor(rule.effect),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Изменить")
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "Удалить",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
            Text(
                rule.label.ifBlank { "${rule.domain}/${rule.resourcePattern}" },
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "${rule.domain}/${rule.resourcePattern} · " +
                    (if (rule.actions.isEmpty()) "любые действия" else rule.actions.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                buildString {
                    append("Источник: ${rule.source} · $expiry")
                    rule.taskId?.let { append(" · задача: $it") }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun RuleEditorDialog(
    initial: RuleDraft,
    tasks: List<ScheduledTask>,
    onDismiss: () -> Unit,
    onSave: (RuleDraft) -> Unit
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    val domains = listOf("home", "files", "mcp", "email", "sms", "phone", "skill")
    val actionOptions = listOf("read", "control", "write", "delete", "send", "execute", "call")
    val expiryOptions = listOf(
        "Бессрочно" to null,
        "1 день" to 24L * 60 * 60 * 1000,
        "7 дней" to 7L * 24 * 60 * 60 * 1000,
        "30 дней" to 30L * 24 * 60 * 60 * 1000
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == null) "Новое правило" else "Правило") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Домен", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    domains.forEach { domain ->
                        FilterChip(
                            selected = draft.domain == domain,
                            onClick = { draft = draft.copy(domain = domain) },
                            label = { Text(domain) }
                        )
                    }
                }
                OutlinedTextField(
                    value = draft.resource,
                    onValueChange = { draft = draft.copy(resource = it) },
                    label = { Text("Ресурс (glob)") },
                    placeholder = { Text("room:living, projects/**, mcp_tool_*") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (draft.domain == "home") {
                    Text(
                        "Подсказка: room:living или device:lamp_1",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = draft.label,
                    onValueChange = { draft = draft.copy(label = it) },
                    label = { Text("Название правила") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Действия", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    actionOptions.forEach { action ->
                        FilterChip(
                            selected = action in draft.actions,
                            onClick = {
                                draft = draft.copy(
                                    actions = if (action in draft.actions) {
                                        draft.actions - action
                                    } else {
                                        draft.actions + action
                                    }
                                )
                            },
                            label = { Text(action) }
                        )
                    }
                }
                Text("Эффект", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PermissionEffect.entries.forEach { effect ->
                        FilterChip(
                            selected = draft.effect == effect,
                            onClick = { draft = draft.copy(effect = effect) },
                            label = { Text(effect.name) }
                        )
                    }
                }
                Text("Срок", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    expiryOptions.forEach { (label, duration) ->
                        val remaining = draft.expiresAt?.minus(System.currentTimeMillis())
                        val selected = if (duration == null) {
                            draft.expiresAt == null
                        } else {
                            remaining != null && kotlin.math.abs(remaining - duration) < 120_000L
                        }
                        FilterChip(
                            selected = selected,
                            onClick = {
                                draft = draft.copy(
                                    expiresAt = duration?.let { System.currentTimeMillis() + it }
                                )
                            },
                            label = { Text(label) }
                        )
                    }
                }
                if (tasks.isNotEmpty()) {
                    Text("Только для задачи", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = draft.taskId == null,
                            onClick = { draft = draft.copy(taskId = null) },
                            label = { Text("Все задачи") }
                        )
                        tasks.take(8).forEach { task ->
                            FilterChip(
                                selected = draft.taskId == task.id,
                                onClick = { draft = draft.copy(taskId = task.id) },
                                label = { Text(task.name) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(draft) },
                enabled = draft.resource.isNotBlank()
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

private fun slug(value: String): String =
    value.trim().lowercase().replace(Regex("[^a-zа-я0-9]+"), "_").trim('_')

private fun effectLabel(effect: PermissionEffect): String = when (effect) {
    PermissionEffect.ALLOW -> "РАЗРЕШИТЬ"
    PermissionEffect.ASK -> "СПРАШИВАТЬ"
    PermissionEffect.DENY -> "ЗАПРЕТИТЬ"
}

@Composable
private fun effectColor(effect: PermissionEffect): Color = when (effect) {
    PermissionEffect.ALLOW -> MaterialTheme.colorScheme.tertiary
    PermissionEffect.ASK -> MaterialTheme.colorScheme.primary
    PermissionEffect.DENY -> MaterialTheme.colorScheme.error
}

private fun mcpServerPrefix(store: McpConfigStore, serverName: String): String {
    val config = store.servers().firstOrNull { it.name == serverName } ?: return ""
    val sample = McpProtocol.sanitizeToolName(
        config.name,
        "tool",
        mutableSetOf(),
        serverKey = config.id
    )
    return sample.removeSuffix("_tool")
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AgentPermissionsEntryPoint {
    val permissionStore: ScopedPermissionStore
    val mcpConfigStore: McpConfigStore
    val fileManager: FileManager
    val smartHomeRepository: SmartHomeRepository
    val taskScheduler: TaskScheduler
}
