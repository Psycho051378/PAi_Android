package com.pai.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DeveloperMode
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.DevicesOther
import androidx.compose.material.icons.filled.Notifications

import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pai.android.R
import com.pai.android.agent.skills.HomeSkill
import com.pai.android.presentation.settings.LanguageSettingsViewModel
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.pai.android.ui.navigation.Screen
import com.pai.android.ui.theme.PaiAmbientBackground
import kotlinx.coroutines.launch

/**
 * Модель пункта настроек.
 */
data class SettingsItem(
    val id: String,
    val title: String,
    val description: String,
    val icon: ImageVector,
    val route: String,
    val color: Color
)

/**
 * Главный экран настроек приложения.
 * Содержит список всех разделов настроек для удобной навигации.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    navController: NavController
) {
    var homeEnabled by remember { mutableStateOf(HomeSkill.enabled) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                homeEnabled = HomeSkill.enabled
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Список всех разделов настроек
    val homeItem = if (homeEnabled) {
        SettingsItem(
            id = "home_dashboard",
            title = stringResource(R.string.home_dashboard_title),
            description = stringResource(R.string.home_dashboard_settings_desc),
            icon = Icons.Default.Home,
            route = Screen.HomeDashboard.route,
            color = Color(0xFF4DD0E1)
        )
    } else null

    val settingsItems = listOfNotNull(
        homeItem,
        SettingsItem(
            id = "rights",
            title = stringResource(R.string.settings_rights),
            description = stringResource(R.string.settings_rights_desc),
            icon = Icons.Default.Security,
            route = Screen.RightsSettings.route,
            color = Color(0xFFFF6B9A)
        ),
        SettingsItem(
            id = "help",
            title = stringResource(R.string.settings_help),
            description = stringResource(R.string.settings_help_desc),
            icon = Icons.Default.Help,
            route = Screen.Help.route,
            color = Color(0xFF4DD0E1)
        ),
        SettingsItem(
            id = "events",
            title = stringResource(R.string.settings_events),
            description = stringResource(R.string.settings_events_desc),
            icon = Icons.Default.History,
            route = Screen.Events.route,
            color = Color(0xFF7C8CFF)
        ),
        SettingsItem(
            id = "files",
            title = stringResource(R.string.settings_files),
            description = stringResource(R.string.settings_files_desc),
            icon = Icons.Default.Folder,
            route = Screen.Files.route,
            color = Color(0xFFFFC107)
        ),
        SettingsItem(
            id = "rag_documents",
            title = stringResource(R.string.settings_rag),
            description = stringResource(R.string.settings_rag_desc),
            icon = Icons.Default.Description,
            route = Screen.RagDocuments.route,
            color = Color(0xFFAED581)
        ),
        SettingsItem(
            id = "ai_providers",
            title = stringResource(R.string.settings_ai_providers),
            description = stringResource(R.string.settings_ai_providers_desc),
            icon = Icons.Default.SettingsApplications,
            route = Screen.ProviderSettings.route,
            color = Color(0xFF9B7BFF) // Material Purple 700
        ),
        SettingsItem(
            id = "mcp_servers",
            title = stringResource(R.string.settings_mcp),
            description = stringResource(R.string.settings_mcp_desc),
            icon = Icons.Default.Hub,
            route = Screen.McpServers.route,
            color = Color(0xFF6FCF97)
        ),
        SettingsItem(
            id = "telegram",
            title = stringResource(R.string.settings_telegram),
            description = stringResource(R.string.settings_telegram_desc),
            icon = Icons.Default.Send,
            route = Screen.TelegramSettings.route,
            color = Color(0xFF4FC3F7)
        ),
        SettingsItem(
            id = "ai_roles",
            title = stringResource(R.string.settings_ai_roles),
            description = stringResource(R.string.settings_ai_roles_desc),
            icon = Icons.Default.Person,
            route = Screen.RoleList.route,
            color = Color(0xFF2EE6D6) // Material Teal 200
        ),
        SettingsItem(
            id = "web_search",
            title = stringResource(R.string.settings_web_search),
            description = stringResource(R.string.settings_web_search_desc),
            icon = Icons.Default.Search,
            route = Screen.WebSearchSettings.route,
            color = Color(0xFF6FCF97)
        ),
        SettingsItem(
            id = "appearance",
            title = stringResource(R.string.settings_appearance),
            description = stringResource(R.string.settings_appearance_desc),
            icon = Icons.Default.Palette,
            route = Screen.AppearanceSettings.route,
            color = Color(0xFFC77DFF)
        ),
        SettingsItem(
            id = "proactive",
            title = stringResource(R.string.settings_proactive),
            description = stringResource(R.string.settings_proactive_desc),
            icon = Icons.Default.Notifications,
            route = Screen.ProactiveSettings.route,
            color = Color(0xFFFFB74D)
        ),
        // TODO: В будущем добавить эти разделы
        /*
        SettingsItem(
            id = "network",
            title = "Сеть и подключение",
            description = "Прокси, таймауты, сетевые настройки",
            icon = Icons.Default.Wifi,
            route = "network_settings",
            color = Color(0xFF2196F3)
        ),
        SettingsItem(
            id = "storage",
            title = "Хранилище",
            description = "Кэш, история, управление данными",
            icon = Icons.Default.Storage,
            route = "storage_settings",
            color = Color(0xFF795548)
        ),
        SettingsItem(
            id = "security",
            title = "Безопасность",
            description = "Шифрование, приватность",
            icon = Icons.Default.Security,
            route = "security_settings",
            color = Color(0xFFF44336)
        ),
        SettingsItem(
            id = "developer",
            title = "Для разработчиков",
            description = "Отладка, логи, экспериментальные функции",
            icon = Icons.Default.DeveloperMode,
            route = "developer_settings",
            color = Color(0xFF90A4AE)
        ),
        */
        SettingsItem(
            id = "memory_management",
            title = stringResource(R.string.settings_memory_management),
            description = stringResource(R.string.settings_memory_management_desc),
            icon = Icons.Default.Memory,
            route = Screen.MemoryManagement.route,
            color = Color(0xFFAED581)
        ),
        SettingsItem(
            id = "scheduler_tasks",
            title = stringResource(R.string.settings_scheduler_tasks),
            description = stringResource(R.string.settings_scheduler_tasks_desc),
            icon = Icons.Default.DateRange,
            route = Screen.SchedulerTasks.route,
            color = Color(0xFFFFB74D)
        ),
        SettingsItem(
            id = "skill_store",
            title = stringResource(R.string.settings_skill_store),
            description = stringResource(R.string.settings_skill_store_desc),
            icon = Icons.Default.Extension,
            route = Screen.SkillStore.route,
            color = Color(0xFFC77DFF)
        ),
        SettingsItem(
            id = "voice_settings",
            title = stringResource(R.string.settings_voice),
            description = stringResource(R.string.settings_voice_desc),
            icon = Icons.Default.Mic,
            route = Screen.VoiceSettings.route,
            color = Color(0xFF4DD0E1)
        ),
        SettingsItem(
            id = "about",
            title = stringResource(R.string.settings_about),
            description = stringResource(R.string.settings_about_desc),
            icon = Icons.Default.Info,
            route = Screen.About.route,
            color = Color(0xFF4DD0E1)
        )
    )
    
    PaiAmbientBackground {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            CenterAlignedTopAppBar(
                title = { 
                    Text(
                        stringResource(R.string.settings_title), 
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
                )
            )
        }
    ) { paddingValues ->
        val context = LocalContext.current
        val languageViewModel: LanguageSettingsViewModel = hiltViewModel()
        val currentLang = languageViewModel.getCurrentLang()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
            ) {

                // Основные настройки
                items(settingsItems) { item ->
                    SettingsItemCard(
                        item = item,
                        onClick = {
                            when (item.route) {
                                Screen.RightsSettings.route,
                                Screen.HomeDashboard.route,
                                Screen.ProviderSettings.route,
                                Screen.McpServers.route,
                                Screen.TelegramSettings.route,
                                Screen.RoleList.route,
                                Screen.WebSearchSettings.route,
                                Screen.AppearanceSettings.route,
                                Screen.PermissionsSettings.route,
                                Screen.ApprovalSettings.route,
                                Screen.AgentPermissions.route,
                                Screen.AgentEval.route,
                                Screen.Events.route,
                                Screen.Files.route,
                                Screen.RagDocuments.route,
                                Screen.ProactiveSettings.route,
                                Screen.MemoryManagement.route,
                                Screen.SchedulerTasks.route,
                                Screen.SkillStore.route,
                                Screen.VoiceSettings.route,
                                Screen.About.route,
                                Screen.Help.route -> {
                                    navController.navigate(item.route)
                                }
                            }
                        }
                    )
                }

                // Language switch section
                item {
                    LanguageToggleCard(
                        currentLang = currentLang,
                        onLanguageSelected = { lang ->
                            if (lang != currentLang) {
                                languageViewModel.setLanguage(lang, context as android.app.Activity)
                            }
                        }
                    )
                }

            }
        }
    }
    }
}

@Composable
fun LanguageToggleCard(
    currentLang: String,
    onLanguageSelected: (String) -> Unit
) {
    Card(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_language),
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
            Spacer(modifier = Modifier.size(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = { onLanguageSelected("ru") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "🇷🇺 ${stringResource(R.string.language_russian)}",
                        fontWeight = if (currentLang == "ru") FontWeight.Bold else FontWeight.Normal,
                        color = if (currentLang == "ru")
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.onSurface
                    )
                }
                TextButton(
                    onClick = { onLanguageSelected("en") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "🇬🇧 ${stringResource(R.string.language_english)}",
                        fontWeight = if (currentLang == "en") FontWeight.Bold else FontWeight.Normal,
                        color = if (currentLang == "en")
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

/**
 * Карточка пункта настроек.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsItemCard(
    item: SettingsItem,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .fillMaxWidth(),
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.70f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
        ),
        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(item.color.copy(alpha = 0.13f)),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.title,
                    tint = item.color,
                    modifier = Modifier.size(21.dp)
                )
            }
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.width(13.dp))
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = item.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = stringResource(R.string.settings_navigate),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Вспомогательная функция для превью.
 */
@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
fun SettingsScreenPreview() {
    MaterialTheme {
        // Preview без навигации
        Box(modifier = Modifier.fillMaxSize()) {
            Text("SettingsScreen Preview")
        }
    }
}
