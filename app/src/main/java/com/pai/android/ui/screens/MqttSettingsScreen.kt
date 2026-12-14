package com.pai.android.ui.screens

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.agent.skills.home.mqtt.MqttBrokerConfig
import com.pai.android.agent.skills.home.mqtt.MqttDeviceBinding
import com.pai.android.agent.skills.home.mqtt.MqttStatus
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.presentation.mqtt.MqttSettingsUiState
import com.pai.android.presentation.mqtt.MqttSettingsViewModel
import com.pai.android.ui.theme.PaiAmbientBackground

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MqttSettingsScreen(navController: NavController) {
    val viewModel: MqttSettingsViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var editorBinding by remember { mutableStateOf<MqttDeviceBinding?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<MqttDeviceBinding?>(null) }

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
                    title = { Text(stringResource(R.string.mqtt_title)) },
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
                            onClick = viewModel::connect,
                            enabled = !state.busy && state.broker.enabled
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.mqtt_connect)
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
                            text = stringResource(R.string.mqtt_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                item {
                    MqttBrokerCard(
                        state = state,
                        onSave = viewModel::saveBroker,
                        onConnect = viewModel::connect,
                        onDisconnect = viewModel::disconnect
                    )
                }

                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(
                                R.string.mqtt_bindings_section,
                                state.bindings.size
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                editorBinding = null
                                editorOpen = true
                            }
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.mqtt_add_binding))
                        }
                    }
                }

                if (state.bindings.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.mqtt_bindings_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(state.bindings, key = { it.id }) { binding ->
                        MqttBindingCard(
                            binding = binding,
                            onEdit = {
                                editorBinding = binding
                                editorOpen = true
                            },
                            onDelete = { deleteTarget = binding }
                        )
                    }
                }
            }
        }
    }

    if (editorOpen) {
        MqttBindingEditorDialog(
            binding = editorBinding,
            devices = state.devices,
            onDismiss = { editorOpen = false },
            onSave = { binding ->
                viewModel.saveBinding(binding) { editorOpen = false }
            }
        )
    }

    deleteTarget?.let { binding ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.mqtt_delete_binding_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.mqtt_delete_binding_confirm,
                        binding.deviceName.ifBlank { binding.deviceIp }
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteBinding(binding)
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MqttBrokerCard(
    state: MqttSettingsUiState,
    onSave: (Boolean, String, String, Boolean, String, String, String) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val broker = state.broker
    var enabled by remember(broker) { mutableStateOf(broker.enabled) }
    var host by remember(broker) { mutableStateOf(broker.host) }
    var port by remember(broker) { mutableStateOf(broker.port.toString()) }
    var tls by remember(broker) { mutableStateOf(broker.tls) }
    var username by remember(broker) { mutableStateOf(broker.username) }
    var password by remember(broker) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var clientId by remember(broker) { mutableStateOf(broker.clientId) }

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
                    imageVector = if (state.status.connected) Icons.Default.Cloud
                    else Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = if (state.status.connected) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.mqtt_broker_section),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = mqttStatusText(state.status, enabled = broker.enabled),
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            state.status.connected -> MaterialTheme.colorScheme.tertiary
                            state.status.lastError != null -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(stringResource(R.string.mqtt_host)) },
                    placeholder = { Text("192.168.1.10") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = port,
                    onValueChange = { value ->
                        if (value.length <= 5) port = value.filter(Char::isDigit)
                    },
                    label = { Text(stringResource(R.string.mqtt_port)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(96.dp)
                )
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.mqtt_tls),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = stringResource(R.string.mqtt_tls_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = tls,
                    onCheckedChange = {
                        tls = it
                        if (it && port == "1883") port = "8883"
                        if (!it && port == "8883") port = "1883"
                    }
                )
            }

            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text(stringResource(R.string.mqtt_username)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.mqtt_password)) },
                placeholder = {
                    Text(
                        if (broker.passwordEncrypted.isNotBlank()) {
                            stringResource(R.string.mqtt_password_keep)
                        } else ""
                    )
                },
                singleLine = true,
                visualTransformation = if (passwordVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) {
                                Icons.Default.VisibilityOff
                            } else {
                                Icons.Default.Visibility
                            },
                            contentDescription = null
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = clientId,
                onValueChange = { clientId = it },
                label = { Text(stringResource(R.string.mqtt_client_id)) },
                placeholder = { Text("pai-android") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onSave(enabled, host, port, tls, username, password, clientId)
                    },
                    enabled = !state.busy
                ) {
                    Text(stringResource(R.string.mqtt_save))
                }
                if (state.status.connected) {
                    OutlinedButton(onClick = onDisconnect, enabled = !state.busy) {
                        Text(stringResource(R.string.mqtt_disconnect))
                    }
                } else {
                    OutlinedButton(
                        onClick = onConnect,
                        enabled = !state.busy && broker.enabled && broker.host.isNotBlank()
                    ) {
                        Text(stringResource(R.string.mqtt_connect))
                    }
                }
            }
            if (state.busy) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun mqttStatusText(status: MqttStatus, enabled: Boolean): String {
    if (!enabled) return stringResource(R.string.mqtt_status_disabled)
    if (status.connected) {
        return stringResource(R.string.mqtt_status_connected, status.broker)
    }
    return status.lastError ?: stringResource(R.string.mqtt_status_disconnected)
}

@Composable
private fun MqttBindingCard(
    binding: MqttDeviceBinding,
    onEdit: () -> Unit,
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
                    Icons.Default.SettingsEthernet,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = binding.deviceName.ifBlank { binding.deviceIp },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = binding.deviceIp,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource(R.string.mcp_edit),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            MqttTopicLine(
                label = stringResource(R.string.mqtt_command_topic),
                value = binding.commandTopic
            )
            if (binding.stateTopic.isNotBlank()) {
                MqttTopicLine(
                    label = stringResource(R.string.mqtt_state_topic),
                    value = binding.stateTopic
                )
            }
            if (binding.brightnessTopic.isNotBlank()) {
                MqttTopicLine(
                    label = stringResource(R.string.mqtt_brightness_topic),
                    value = binding.brightnessTopic
                )
            }
            Text(
                text = stringResource(
                    R.string.mqtt_binding_meta,
                    binding.qos,
                    if (binding.retain) stringResource(R.string.mqtt_retain_yes)
                    else stringResource(R.string.mqtt_retain_no)
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun MqttTopicLine(label: String, value: String) {
    Text(
        text = "$label: $value",
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MqttBindingEditorDialog(
    binding: MqttDeviceBinding?,
    devices: List<SmartHomeDevice>,
    onDismiss: () -> Unit,
    onSave: (MqttDeviceBinding) -> Unit
) {
    var deviceIp by remember(binding?.id) { mutableStateOf(binding?.deviceIp.orEmpty()) }
    var deviceName by remember(binding?.id) { mutableStateOf(binding?.deviceName.orEmpty()) }
    var commandTopic by remember(binding?.id) { mutableStateOf(binding?.commandTopic.orEmpty()) }
    var stateTopic by remember(binding?.id) { mutableStateOf(binding?.stateTopic.orEmpty()) }
    var onPayload by remember(binding?.id) { mutableStateOf(binding?.onPayload ?: "ON") }
    var offPayload by remember(binding?.id) { mutableStateOf(binding?.offPayload ?: "OFF") }
    var brightnessTopic by remember(binding?.id) {
        mutableStateOf(binding?.brightnessTopic.orEmpty())
    }
    var brightnessPayload by remember(binding?.id) {
        mutableStateOf(binding?.brightnessPayload ?: """{"brightness":{value}}""")
    }
    var qos by remember(binding?.id) { mutableStateOf(binding?.qos ?: 0) }
    var retain by remember(binding?.id) { mutableStateOf(binding?.retain ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (binding == null) R.string.mqtt_add_binding
                    else R.string.mqtt_edit_binding
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                if (devices.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.mqtt_known_devices),
                        style = MaterialTheme.typography.labelLarge
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(devices) { device ->
                            AssistChip(
                                onClick = {
                                    deviceIp = device.ip
                                    if (deviceName.isBlank()) deviceName = device.displayName
                                },
                                label = {
                                    Text(
                                        text = device.displayName.ifBlank { device.ip },
                                        maxLines = 1
                                    )
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = deviceIp,
                    onValueChange = { deviceIp = it },
                    label = { Text(stringResource(R.string.mqtt_device_ip)) },
                    placeholder = { Text("192.168.1.42") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text(stringResource(R.string.mqtt_device_name)) },
                    placeholder = { Text("Лампа в спальне") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = commandTopic,
                    onValueChange = { commandTopic = it },
                    label = { Text(stringResource(R.string.mqtt_command_topic)) },
                    placeholder = { Text("home/bedroom/light/set") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = stateTopic,
                    onValueChange = { stateTopic = it },
                    label = { Text(stringResource(R.string.mqtt_state_topic)) },
                    placeholder = { Text("home/bedroom/light/state") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row {
                    OutlinedTextField(
                        value = onPayload,
                        onValueChange = { onPayload = it },
                        label = { Text(stringResource(R.string.mqtt_on_payload)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = offPayload,
                        onValueChange = { offPayload = it },
                        label = { Text(stringResource(R.string.mqtt_off_payload)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = brightnessTopic,
                    onValueChange = { brightnessTopic = it },
                    label = { Text(stringResource(R.string.mqtt_brightness_topic)) },
                    placeholder = { Text("home/bedroom/light/brightness") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = brightnessPayload,
                    onValueChange = { brightnessPayload = it },
                    label = { Text(stringResource(R.string.mqtt_brightness_payload)) },
                    placeholder = { Text("""{"brightness":{value}}""") },
                    minLines = 2,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.mqtt_qos),
                    style = MaterialTheme.typography.labelLarge
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 1, 2).forEach { value ->
                        FilterChip(
                            selected = qos == value,
                            onClick = { qos = value },
                            label = { Text("QoS $value") }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.mqtt_retain),
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = retain, onCheckedChange = { retain = it })
                }
                Text(
                    text = stringResource(R.string.mqtt_binding_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        MqttDeviceBinding(
                            id = binding?.id ?: java.util.UUID.randomUUID().toString(),
                            deviceIp = deviceIp,
                            deviceName = deviceName,
                            commandTopic = commandTopic,
                            stateTopic = stateTopic,
                            onPayload = onPayload.ifBlank { "ON" },
                            offPayload = offPayload.ifBlank { "OFF" },
                            brightnessTopic = brightnessTopic,
                            brightnessPayload = brightnessPayload,
                            qos = qos,
                            retain = retain
                        )
                    )
                },
                enabled = deviceIp.isNotBlank() && commandTopic.isNotBlank()
            ) {
                Text(stringResource(R.string.mqtt_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
