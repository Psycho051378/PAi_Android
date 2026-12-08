package com.pai.android.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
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
 * Один раздел настроек, который собирает всё, что связано с правами
 * и подтверждениями агента.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RightsSettingsScreen(navController: NavController) {
    val items = listOf(
        SettingsItem(
            id = "permissions",
            title = stringResource(R.string.settings_permissions),
            description = stringResource(R.string.settings_permissions_desc),
            icon = Icons.Default.Security,
            route = Screen.PermissionsSettings.route,
            color = Color(0xFFFF6B9A)
        ),
        SettingsItem(
            id = "approval_settings",
            title = stringResource(R.string.settings_approvals),
            description = stringResource(R.string.settings_approvals_desc),
            icon = Icons.Default.CheckCircle,
            route = Screen.ApprovalSettings.route,
            color = Color(0xFFFF7A7A)
        ),
        SettingsItem(
            id = "agent_permissions",
            title = stringResource(R.string.settings_agent_permissions),
            description = stringResource(R.string.settings_agent_permissions_desc),
            icon = Icons.Default.Security,
            route = Screen.AgentPermissions.route,
            color = Color(0xFFB388FF)
        ),
        SettingsItem(
            id = "agent_eval",
            title = stringResource(R.string.settings_agent_eval),
            description = stringResource(R.string.settings_agent_eval_desc),
            icon = Icons.Default.PlayArrow,
            route = Screen.AgentEval.route,
            color = Color(0xFF4DD0E1)
        )
    )

    PaiAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.rights_title)) },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.back))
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
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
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
