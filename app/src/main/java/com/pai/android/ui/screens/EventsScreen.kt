package com.pai.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.ui.navigation.Screen
import com.pai.android.ui.theme.PaiAmbientBackground

/**
 * Группа информационных разделов: что агент делал, какие задачи и проекты
 * выполнил, какие решения принимал и что писал в технический лог.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventsScreen(navController: NavController) {
    val items = listOf(
        SettingsItem(
            id = "audit_log",
            title = stringResource(R.string.settings_audit_log),
            description = stringResource(R.string.settings_audit_log_desc),
            icon = Icons.Default.History,
            route = Screen.AuditLog.route,
            color = Color(0xFF90A4AE)
        ),
        SettingsItem(
            id = "agent_tasks",
            title = stringResource(R.string.settings_agent_tasks),
            description = stringResource(R.string.settings_agent_tasks_desc),
            icon = Icons.Default.List,
            route = Screen.AgentTasks.route,
            color = Color(0xFF7C8CFF)
        ),
        SettingsItem(
            id = "projects",
            title = stringResource(R.string.settings_projects),
            description = stringResource(R.string.settings_projects_desc),
            icon = Icons.Default.Code,
            route = Screen.Projects.route,
            color = Color(0xFF26C6B8)
        ),
        SettingsItem(
            id = "log_terminal",
            title = stringResource(R.string.settings_log_terminal),
            description = stringResource(R.string.settings_log_terminal_desc),
            icon = Icons.Default.Storage,
            route = Screen.LogTerminal.route,
            color = Color(0xFF90A4AE)
        )
    )

    PaiAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.events_title)) },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                Icons.Default.ArrowBack,
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    )
                )
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item {
                    Text(
                        text = stringResource(R.string.events_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
                items(items, key = { it.id }) { item ->
                    SettingsItemCard(
                        item = item,
                        onClick = { navController.navigate(item.route) }
                    )
                }
            }
        }
    }
}
