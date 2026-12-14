package com.pai.android.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import com.pai.android.R
import com.pai.android.ui.navigation.Screen
import com.pai.android.ui.theme.PaiAmbientBackground
import com.pai.android.ui.theme.PaiCard
import com.pai.android.ui.theme.PaiChipRow
import com.pai.android.ui.theme.PaiFilterChip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.pai.android.agent.skills.home.router.ProtocolType
import com.pai.android.agent.skills.home.router.RouterVendor
import com.pai.android.agent.skills.home.router.TestResult

/**
 * Экран настройки роутера для сканирования сети.
 *
 * Позволяет:
 * - Включить/отключить использование роутера
 * - Выбрать протокол (HTTP, SSH, SNMP)
 * - Ввести учётные данные
 * - Проверить соединение
 * - Сохранить настройки
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterSettingsScreen(
    navController: NavController,
    viewModel: RouterSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val scrollState = rememberScrollState()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Пользователь мог изменить глобальный режим в другом экране.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshGlobalApproval()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    PaiAmbientBackground {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.router_settings_title),
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(scrollState)
                .padding(16.dp)
                .navigationBarsPadding()
        ) {
            // Текущая сеть
            if (state.currentSsid != null) {
                Text(
                    text = "📶 ${state.currentSsid}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
            }

            // Подтверждение команд: для голосового управления неудобно
            // подтверждать каждое включение/выключение.
            PaiCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.home_confirm_title),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (state.globalAutoApproveExternal) {
                                stringResource(R.string.home_confirm_global_locked)
                            } else {
                                stringResource(R.string.home_confirm_desc)
                            },
                            fontSize = 12.sp,
                            color = if (state.globalAutoApproveExternal) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Switch(
                        checked = state.requireConfirmation && !state.globalAutoApproveExternal,
                        onCheckedChange = { viewModel.toggleCommandConfirmation() },
                        enabled = !state.globalAutoApproveExternal
                    )
                }
            }

            // Чекбокс включения
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Checkbox(
                    checked = state.enabled,
                    onCheckedChange = { viewModel.toggleEnabled() }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Использовать роутер для сканирования сети",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Основные поля — отключены, если роутер выключен
            val fieldsEnabled = state.enabled

            // IP роутера
            OutlinedTextField(
                value = state.ip,
                onValueChange = { viewModel.updateIp(it) },
                label = { Text("IP роутера") },
                leadingIcon = {
                    Icon(Icons.Default.Cloud, contentDescription = null)
                },
                enabled = fieldsEnabled,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Порт
            OutlinedTextField(
                value = state.port,
                onValueChange = { viewModel.updatePort(it) },
                label = { Text("Порт") },
                enabled = fieldsEnabled,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Селектор протокола
            Text(
                text = "Протокол:",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(bottom = 4.dp)
            )

            PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                ProtocolType.entries
                    .filter { it != ProtocolType.SSH }
                    .forEach { protocol ->
                        PaiFilterChip(
                            selected = state.protocol == protocol,
                            label = protocol.name,
                            onClick = { if (fieldsEnabled) viewModel.updateProtocol(protocol) },
                            enabled = fieldsEnabled
                        )
                    }
            }

            if (state.protocol == ProtocolType.HTTP) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.router_vendor_title),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                Text(
                    text = stringResource(R.string.router_vendor_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                    RouterVendor.entries.forEach { vendor ->
                        PaiFilterChip(
                            selected = state.vendor == vendor,
                            label = vendorLabel(vendor),
                            onClick = { viewModel.updateVendor(vendor) },
                            enabled = fieldsEnabled
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Логин/пароль для HTTP и SSH
            AnimatedVisibility(visible = state.protocol != ProtocolType.SNMP && fieldsEnabled) {
                Column {
                    OutlinedTextField(
                        value = state.username,
                        onValueChange = { viewModel.updateUsername(it) },
                        label = { Text("Имя пользователя") },
                        enabled = fieldsEnabled,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = state.password,
                        onValueChange = { viewModel.updatePassword(it) },
                        label = { Text("Пароль") },
                        enabled = fieldsEnabled,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            }

            // Community для SNMP
            AnimatedVisibility(visible = state.protocol == ProtocolType.SNMP && fieldsEnabled) {
                OutlinedTextField(
                    value = state.community,
                    onValueChange = { viewModel.updateCommunity(it) },
                    label = { Text("SNMP Community") },
                    enabled = fieldsEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Результат теста
            if (state.testResult != null) {
                TestResultCard(state.testResult!!)
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Ошибка
            if (state.error != null) {
                PaiCard(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = state.error ?: "",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Сохранено уведомление
            if (state.saved) {
                PaiCard(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "✅ Настройки сохранены",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Кнопка проверки соединения
            Button(
                onClick = { viewModel.testConnection() },
                enabled = fieldsEnabled && !state.loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                if (state.loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Проверка...")
                } else {
                    Icon(Icons.Default.NetworkCheck, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Проверить соединение")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Кнопка сохранения
            Button(
                onClick = { viewModel.save() },
                // Сохранять можно всегда: иначе выключенный роутер (fieldsEnabled = false)
                // невозможно сохранить — кнопка блокировалась
                enabled = !state.loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary
                )
            ) {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.save))
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Home Assistant как шлюз: REST + долгоживущий токен.
            PaiCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Cloud,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Home Assistant", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                    Text(
                        "URL и долгоживущий токен. Локальный HA запрашивается через Wi-Fi, внешний — через обычную сеть.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                    )
                    OutlinedTextField(
                        value = state.haUrl,
                        onValueChange = { viewModel.updateHaUrl(it) },
                        label = { Text("URL, например http://192.168.0.10:8123") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = state.haToken,
                        onValueChange = { viewModel.updateHaToken(it) },
                        label = { Text("Долгоживущий токен") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.testHomeAssistant() },
                            enabled = !state.haTesting,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (state.haTesting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("Проверить")
                            }
                        }
                        Button(
                            onClick = { viewModel.saveHomeAssistant() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Сохранить")
                        }
                    }
                    state.haResult?.let { result ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            result,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // MQTT section
            PaiCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.SettingsEthernet,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.settings_mqtt),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    }
                    Text(
                        stringResource(R.string.settings_mqtt_desc),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                    )
                    OutlinedButton(
                        onClick = { navController.navigate(Screen.MqttSettings.route) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.SettingsEthernet,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.mqtt_configure))
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(16.dp))

            // Manufacturer auth section
            PaiCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Cloud,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.manufacturer_auth_title),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    }
                    Text(
                        stringResource(R.string.manufacturer_auth_description),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                    )
                    OutlinedButton(
                        onClick = { navController.navigate(Screen.ManufacturerSettings.route) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.Cloud,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.manufacturer_auth_configure))
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun vendorLabel(vendor: RouterVendor): String = when (vendor) {
    RouterVendor.AUTO -> stringResource(R.string.router_vendor_auto)
    RouterVendor.TP_LINK -> "TP-Link"
    RouterVendor.KEENETIC -> "Keenetic"
    RouterVendor.ASUS -> "ASUS"
    RouterVendor.D_LINK -> "D-Link"
    RouterVendor.OPENWRT -> "OpenWrt"
    RouterVendor.MIKROTIK -> "MikroTik"
    RouterVendor.FRITZBOX -> "FRITZ!Box"
    RouterVendor.UNIFI -> "UniFi"
}

/**
 * Карточка с результатом проверки соединения.
 */
@Composable
private fun TestResultCard(result: TestResult) {
    PaiCard(
        containerColor = if (result.success) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.errorContainer
        },
        contentColor = if (result.success) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onErrorContainer
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (result.success) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.NetworkCheck,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "✅ Соединение успешно",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Протокол: ${result.protocol?.name ?: "?"}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Устройств в сети: ${result.deviceCount}",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "❌ Ошибка соединения",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                if (result.error != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = result.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }
}
