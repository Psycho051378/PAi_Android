package com.pai.android.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.agent.mcp.McpServerConfig
import com.pai.android.agent.mcp.McpServerView
import com.pai.android.agent.mcp.McpToolInfo
import com.pai.android.presentation.mcp.McpServersViewModel
import com.pai.android.presentation.mcp.McpToolTestUi
import com.pai.android.presentation.mcp.PhoneMcpServerUi
import com.pai.android.ui.theme.PaiAmbientBackground
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpServersScreen(navController: NavController) {
    val viewModel: McpServersViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toolTest by viewModel.toolTest.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var editorConfig by remember { mutableStateOf<McpServerConfig?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<McpServerView?>(null) }
    var lanConfirm by remember { mutableStateOf(false) }
    var phoneToken by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }

    LaunchedEffect(Unit) {
        while (isActive) {
            viewModel.refreshPhoneServerStatus()
            delay(2_000)
        }
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.error ?: state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(text)
        viewModel.consumeNotice()
    }

    PaiAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.mcp_title)) },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                Icons.Default.ArrowBack,
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = viewModel::refreshAll,
                            enabled = state.servers.isNotEmpty() && !state.busy
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.mcp_refresh_all)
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
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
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
                            text = stringResource(R.string.mcp_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                item {
                    PhoneMcpServerCard(
                        server = state.phoneServer,
                        tokenVisible = phoneToken != null,
                        token = phoneToken,
                        onToggleToken = {
                            phoneToken = if (phoneToken == null) {
                                viewModel.currentPhoneServerToken()
                            } else {
                                null
                            }
                        },
                        onCopyToken = {
                            val token = viewModel.currentPhoneServerToken()
                            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            clipboard.setPrimaryClip(
                                android.content.ClipData.newPlainText("PAI MCP token", token)
                            )
                            Toast.makeText(
                                context,
                                context.getString(R.string.mcp_phone_token_copied),
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        onStart = { viewModel.startPhoneServer(bindLan = false) },
                        onStartLan = { lanConfirm = true },
                        onStop = viewModel::stopPhoneServer,
                        onRefresh = viewModel::refreshPhoneServerStatus
                    )
                }

                item {
                    Column {
                        if (state.busy) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(10.dp))
                        }
                        Button(
                            onClick = {
                                editorConfig = null
                                editorOpen = true
                            },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.mcp_add))
                        }
                    }
                }

                if (state.servers.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.mcp_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(state.servers, key = { it.config.id }) { server ->
                        McpServerCard(
                            server = server,
                            busy = state.busy,
                            dateFormat = dateFormat,
                            onEnabledChange = { viewModel.setEnabled(server.config.id, it) },
                            onRefresh = { viewModel.refresh(server.config.id) },
                            onEdit = {
                                editorConfig = server.config
                                editorOpen = true
                            },
                            onTestTool = viewModel::openToolTest,
                            onToolEnabledChange = viewModel::setToolEnabled,
                            onOAuth = { viewModel.startOAuth(server.config.id) },
                            onDisconnectOAuth = { viewModel.disconnectOAuth(server.config.id) },
                            onDelete = { deleteTarget = server }
                        )
                    }
                }
            }
        }
    }

    if (editorOpen) {
        McpServerEditorDialog(
            config = editorConfig,
            busy = state.busy,
            onDismiss = { if (!state.busy) editorOpen = false },
            onSave = { name, url, header, token, enabled, oauthEnabled, scopes ->
                viewModel.save(
                    id = editorConfig?.id,
                    name = name,
                    url = url,
                    authHeader = header,
                    authValue = token,
                    enabled = enabled,
                    oauthEnabled = oauthEnabled,
                    oauthScopes = scopes,
                    onSuccess = { editorOpen = false }
                )
            }
        )
    }

    deleteTarget?.let { server ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.mcp_delete_title)) },
            text = {
                Text(
                    stringResource(R.string.mcp_delete_confirm, server.config.name)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(server.config.id)
                        deleteTarget = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (lanConfirm) {
        AlertDialog(
            onDismissRequest = { lanConfirm = false },
            title = { Text(stringResource(R.string.mcp_phone_lan_confirm_title)) },
            text = { Text(stringResource(R.string.mcp_phone_lan_confirm_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        lanConfirm = false
                        viewModel.startPhoneServer(bindLan = true)
                    }
                ) {
                    Text(stringResource(R.string.mcp_phone_lan_start))
                }
            },
            dismissButton = {
                TextButton(onClick = { lanConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    toolTest?.let { test ->
        McpToolTestDialog(
            test = test,
            onDismiss = viewModel::closeToolTest,
            onRun = { arguments -> viewModel.runToolTest(test.tool, arguments) }
        )
    }
}

@Composable
private fun PhoneMcpServerCard(
    server: PhoneMcpServerUi,
    tokenVisible: Boolean,
    token: String?,
    onToggleToken: () -> Unit,
    onCopyToken: () -> Unit,
    onStart: () -> Unit,
    onStartLan: () -> Unit,
    onStop: () -> Unit,
    onRefresh: () -> Unit
) {
    val statusColor = if (server.running) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.32f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.mcp_phone_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = "● " + stringResource(
                    if (server.running) R.string.mcp_phone_running
                    else R.string.mcp_phone_stopped
                ) + if (server.running) {
                    " · ${server.requests} " +
                        stringResource(R.string.mcp_phone_requests).lowercase()
                } else {
                    ""
                },
                style = MaterialTheme.typography.labelLarge,
                color = statusColor
            )
            Text(
                text = stringResource(R.string.mcp_phone_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (server.running) {
                Text(
                    text = stringResource(R.string.mcp_phone_endpoint) + ": " +
                        (server.endpoints.firstOrNull()
                            ?: "IP не определён · порт ${server.port}"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                if (server.bindLan && server.endpoints.size > 1) {
                    Text(
                        text = server.endpoints.drop(1).joinToString("\n"),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = stringResource(R.string.mcp_phone_token) + ": " +
                        if (tokenVisible) {
                            token.orEmpty()
                        } else {
                            server.tokenMasked
                        },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onToggleToken) {
                        Icon(
                            if (tokenVisible) Icons.Default.VisibilityOff
                            else Icons.Default.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(
                                if (tokenVisible) R.string.mcp_phone_hide_token
                                else R.string.mcp_phone_show_token
                            )
                        )
                    }
                    TextButton(onClick = onCopyToken) {
                        Text(stringResource(R.string.mcp_phone_copy_token))
                    }
                }
                OutlinedButton(
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.mcp_phone_stop))
                }
            } else {
                Button(
                    onClick = onStart,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.mcp_phone_start))
                }
                OutlinedButton(
                    onClick = onStartLan,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.mcp_phone_lan_start))
                }
            }
            Text(
                text = stringResource(R.string.mcp_phone_lifetime),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.mcp_phone_tools),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun McpServerCard(
    server: McpServerView,
    busy: Boolean,
    dateFormat: SimpleDateFormat,
    onEnabledChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onTestTool: (McpToolInfo) -> Unit,
    onToolEnabledChange: (McpToolInfo, Boolean) -> Unit,
    onOAuth: () -> Unit,
    onDisconnectOAuth: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Extension,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.config.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = server.config.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = server.config.enabled,
                    onCheckedChange = onEnabledChange,
                    enabled = !busy
                )
            }

            Spacer(Modifier.height(8.dp))
            val syncText = if (server.config.lastSyncAt > 0) {
                stringResource(
                    R.string.mcp_last_sync,
                    dateFormat.format(Date(server.config.lastSyncAt))
                )
            } else {
                stringResource(R.string.mcp_never_synced)
            }
            Text(
                text = stringResource(R.string.mcp_tools_count, server.tools.size) +
                    " · " + syncText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            server.config.lastError?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    text = stringResource(R.string.mcp_error, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (server.config.oauthEnabled) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(
                        if (server.config.hasOAuthSession) {
                            R.string.mcp_oauth_connected
                        } else {
                            R.string.mcp_oauth_not_connected
                        }
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (server.config.hasOAuthSession) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = onOAuth, enabled = !busy) {
                        Text(
                            stringResource(
                                if (server.config.hasOAuthSession) {
                                    R.string.mcp_oauth_reconnect
                                } else {
                                    R.string.mcp_oauth_connect
                                }
                            )
                        )
                    }
                    if (server.config.hasOAuthSession) {
                        TextButton(onClick = onDisconnectOAuth, enabled = !busy) {
                            Text(stringResource(R.string.mcp_oauth_disconnect))
                        }
                    }
                }
            }

            if (server.tools.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                server.tools.take(4).forEach { tool ->
                    McpToolLine(
                        tool = tool,
                        onTest = { onTestTool(tool) },
                        onEnabledChange = { onToolEnabledChange(tool, it) }
                    )
                }
                if (server.tools.size > 4) {
                    Text(
                        text = "+${server.tools.size - 4}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !busy && server.config.enabled
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.height(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.mcp_refresh))
                }
                TextButton(onClick = onEdit, enabled = !busy) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = null,
                        modifier = Modifier.height(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.mcp_edit))
                }
                TextButton(onClick = onDelete, enabled = !busy) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.height(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun McpToolLine(
    tool: McpToolInfo,
    onTest: () -> Unit,
    onEnabledChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "• ${tool.name}" +
                if (tool.description.isNotBlank()) " — ${tool.description.take(80)}" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                alpha = if (tool.disabled) 0.45f else 1f
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onTest, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = stringResource(R.string.mcp_test_tool_desc),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(17.dp)
            )
        }
        IconButton(
            onClick = { onEnabledChange(tool.disabled) },
            modifier = Modifier.size(30.dp)
        ) {
            Icon(
                imageVector = if (tool.disabled) {
                    Icons.Default.VisibilityOff
                } else {
                    Icons.Default.Visibility
                },
                contentDescription = stringResource(
                    if (tool.disabled) R.string.mcp_tool_disabled
                    else R.string.mcp_tool_enabled
                ),
                tint = if (tool.disabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
private fun McpToolTestDialog(
    test: McpToolTestUi,
    onDismiss: () -> Unit,
    onRun: (String) -> Unit
) {
    var arguments by remember(test.tool.name) { mutableStateOf("{}") }
    AlertDialog(
        onDismissRequest = { if (!test.running) onDismiss() },
        title = { Text(stringResource(R.string.mcp_test_tool)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = test.tool.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${test.tool.serverName} · ${test.tool.remoteName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.mcp_test_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = arguments,
                    onValueChange = { arguments = it },
                    label = { Text(stringResource(R.string.mcp_test_arguments)) },
                    minLines = 3,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (test.running) {
                    Spacer(Modifier.height(10.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
                test.error?.let { error ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                test.result?.let { result ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.mcp_test_result),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = result,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onRun(arguments) },
                enabled = !test.running
            ) {
                Text(stringResource(R.string.mcp_test_run))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !test.running) {
                Text(stringResource(R.string.mcp_test_close))
            }
        }
    )
}

@Composable
private fun McpServerEditorDialog(
    config: McpServerConfig?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, header: String, token: String?, enabled: Boolean, oauthEnabled: Boolean, oauthScopes: String) -> Unit
) {
    var name by remember(config?.id) { mutableStateOf(config?.name.orEmpty()) }
    var url by remember(config?.id) { mutableStateOf(config?.url.orEmpty()) }
    var header by remember(config?.id) {
        mutableStateOf(config?.authHeader?.ifBlank { "Authorization" } ?: "Authorization")
    }
    var token by remember(config?.id) { mutableStateOf("") }
    var scopes by remember(config?.id) { mutableStateOf(config?.oauthScopes.orEmpty()) }
    var enabled by remember(config?.id) { mutableStateOf(config?.enabled ?: true) }
    var oauthEnabled by remember(config?.id) { mutableStateOf(config?.oauthEnabled ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (config == null) stringResource(R.string.mcp_add)
                else stringResource(R.string.mcp_edit)
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.mcp_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.mcp_url)) },
                    placeholder = { Text(stringResource(R.string.mcp_url_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = header,
                    onValueChange = { header = it },
                    label = { Text(stringResource(R.string.mcp_auth_header)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text(stringResource(R.string.mcp_auth_value)) },
                    placeholder = { Text(stringResource(R.string.mcp_auth_value_hint)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (config != null) {
                    Text(
                        text = stringResource(R.string.mcp_auth_keep),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.mcp_oauth_enabled),
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = oauthEnabled,
                        onCheckedChange = { oauthEnabled = it }
                    )
                }
                if (oauthEnabled) {
                    Text(
                        text = stringResource(R.string.mcp_oauth_editor_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = scopes,
                        onValueChange = { scopes = it },
                        label = { Text(stringResource(R.string.mcp_oauth_scopes)) },
                        placeholder = { Text("openid profile read-mcp") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.mcp_enabled),
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val targetToken = if (config != null && token.isBlank()) null else token
                    onSave(name, url, header, targetToken, enabled, oauthEnabled, scopes)
                },
                enabled = !busy && name.isNotBlank() &&
                    (url.startsWith("https://") || url.startsWith("http://"))
            ) {
                Text(stringResource(R.string.mcp_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
