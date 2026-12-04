package com.pai.android.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DevicesOther
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.data.model.DeviceProtocol
import com.pai.android.data.model.DeviceType
import com.pai.android.presentation.home.HomeDashboardUiState
import com.pai.android.presentation.home.HomeDashboardViewModel
import com.pai.android.presentation.home.HomeDeviceUi
import com.pai.android.presentation.home.HomeSource
import com.pai.android.ui.navigation.Screen
import com.pai.android.ui.theme.PaiAmbientBackground
import com.pai.android.ui.theme.PaiCard
import com.pai.android.ui.theme.PaiChipRow
import com.pai.android.ui.theme.PaiFilterChip
import com.pai.android.ui.theme.paiPill
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * «Дом» как пространство: текущая сеть, радиальная карта устройств,
 * комнаты и список устройств. В отличие от настроек роутера, здесь
 * пользователь сразу видит, что происходит в сети.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeDashboardScreen(
    navController: NavController,
    viewModel: HomeDashboardViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<HomeDeviceUi?>(null) }

    LaunchedEffect(state.actionMessage) {
        state.actionMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.clearActionMessage()
        }
    }

    PaiAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.home_dashboard_title),
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { navController.navigateUp() }) {
                            Icon(
                                Icons.Default.ArrowBack,
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::refresh) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.home_dashboard_refresh)
                            )
                        }
                        IconButton(
                            onClick = { navController.navigate(Screen.RouterSettings.route) }
                        ) {
                            Icon(
                                Icons.Default.Settings,
                                contentDescription = stringResource(R.string.home_dashboard_settings)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    )
                )
            }
        ) { paddingValues ->
            if (state.loading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else {
                val fixtureGroups = state.visibleDevices
                    .filter { it.type == DeviceType.LIGHT && !it.fixture.isNullOrBlank() }
                    .groupBy { it.fixture!! }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 28.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        HomeNetworkCard(
                            state = state,
                            onScan = viewModel::scan
                        )
                    }

                    item {
                        PaiCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = stringResource(R.string.home_dashboard_space_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.home_dashboard_space_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.size(12.dp))
                                HomeRadar(
                                    devices = state.visibleDevices.take(8),
                                    modifier = Modifier
                                        .fillMaxWidth(0.84f)
                                        .aspectRatio(1f)
                                        .align(Alignment.CenterHorizontally)
                                )
                            }
                        }
                    }

                    if (state.devices.isNotEmpty() && state.rooms.isEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.home_dashboard_no_rooms),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }

                    if (state.showSourceFilter) {
                        item {
                            PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                                PaiFilterChip(
                                    selected = state.selectedSource == null,
                                    label = stringResource(R.string.home_dashboard_source_all),
                                    onClick = { viewModel.selectSource(null) }
                                )
                                state.sources.forEach { source ->
                                    PaiFilterChip(
                                        selected = state.selectedSource == source,
                                        label = when (source) {
                                            HomeSource.LOCAL -> stringResource(R.string.home_dashboard_source_local)
                                            HomeSource.YANDEX -> stringResource(R.string.home_dashboard_source_yandex)
                                        },
                                        onClick = { viewModel.selectSource(source) }
                                    )
                                }
                            }
                        }
                    }

                    if (state.visibleRooms.isNotEmpty()) {
                        item {
                            PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                                PaiFilterChip(
                                    selected = state.selectedRoom == null,
                                    label = stringResource(R.string.home_dashboard_all_rooms),
                                    onClick = { viewModel.selectRoom(null) }
                                )
                                state.visibleRooms.forEach { room ->
                                    PaiFilterChip(
                                        selected = state.selectedRoom == room,
                                        label = room,
                                        onClick = { viewModel.selectRoom(room) }
                                    )
                                }
                            }
                        }
                    }

                    if (fixtureGroups.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.home_dashboard_lamp_groups),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                        items(
                            fixtureGroups.entries.toList(),
                            key = { "fixture-${it.key}" }
                        ) { entry ->
                            FixtureCard(
                                name = entry.key,
                                lamps = entry.value,
                                onControl = { action, params ->
                                    viewModel.controlFixture(entry.key, action, params)
                                }
                            )
                        }
                    }

                    state.error?.let { error ->
                        item {
                            PaiCard(
                                modifier = Modifier.fillMaxWidth(),
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }

                    state.lastScanCount?.let { count ->
                        item {
                            PaiCard(
                                modifier = Modifier.fillMaxWidth(),
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = if (count == 0) {
                                            stringResource(R.string.home_dashboard_scan_empty)
                                        } else {
                                            stringResource(R.string.home_dashboard_scan_done, count)
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }

                    if (state.devices.isEmpty()) {
                        item {
                            EmptyHomeCard(
                                state = state,
                                onScan = viewModel::scan,
                                onSettings = {
                                    navController.navigate(Screen.RouterSettings.route)
                                }
                            )
                        }
                    } else if (state.visibleDevices.isEmpty() && state.visibleScenarios.isEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.home_dashboard_room_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 20.dp)
                            )
                        }
                    } else {
                        if (state.visibleDevices.isNotEmpty()) {
                            if (state.visibleScenarios.isNotEmpty()) {
                                item {
                                    HomeSectionTitle(
                                        stringResource(R.string.home_dashboard_devices_section)
                                    )
                                }
                            }
                            items(state.visibleDevices, key = { it.device.id }) { device ->
                                HomeDeviceCard(
                                    device = device,
                                    onClick = { selectedDeviceId = device.device.id }
                                )
                            }
                        }
                        if (state.visibleScenarios.isNotEmpty()) {
                            item {
                                HomeSectionTitle(
                                    stringResource(R.string.home_dashboard_scenarios_section)
                                )
                            }
                            items(state.visibleScenarios, key = { it.device.id }) { device ->
                                HomeDeviceCard(
                                    device = device,
                                    onClick = { selectedDeviceId = device.device.id }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val selectedDevice = selectedDeviceId?.let { id ->
        state.devices.firstOrNull { it.device.id == id }
    }
    selectedDevice?.let { device ->
        val existingFixtures = state.devices
            .filter { it.type == DeviceType.LIGHT }
            .mapNotNull { it.fixture }
            .distinct()
            .sortedWith(String.CASE_INSENSITIVE_ORDER)

        DeviceDetailSheet(
            device = device,
            rooms = state.visibleRooms,
            fixtures = existingFixtures,
            onDismiss = { selectedDeviceId = null },
            onControl = { action, params ->
                viewModel.control(device, action, params)
                selectedDeviceId = null
            },
            onRename = { name ->
                viewModel.rename(device, name)
                selectedDeviceId = null
            },
            onAssignRoom = { room ->
                viewModel.assignRoom(device, room)
                selectedDeviceId = null
            },
            onAssignFixture = { fixture ->
                viewModel.assignFixture(device, fixture)
                selectedDeviceId = null
            },
            onDelete = {
                selectedDeviceId = null
                deleteTarget = device
            }
        )
    }

    deleteTarget?.let { device ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.home_device_delete_title)) },
            text = { Text(stringResource(R.string.home_device_delete_message, device.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(device)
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

@Composable
private fun HomeNetworkCard(
    state: HomeDashboardUiState,
    onScan: () -> Unit
) {
    val lastScan = remember(state.lastScan) {
        state.lastScan?.takeIf { it > 0 }?.let {
            SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(it))
        }
    }

    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Home,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.ssid ?: stringResource(R.string.home_dashboard_network),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (state.ssid == null) {
                            stringResource(R.string.home_dashboard_no_wifi)
                        } else {
                            stringResource(
                                R.string.home_dashboard_network_summary,
                                state.deviceCount,
                                state.roomCount
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Box(
                    modifier = Modifier.paiPill(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (state.ssid != null) {
                            stringResource(R.string.home_dashboard_local)
                        } else {
                            stringResource(R.string.home_dashboard_offline)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.ssid != null) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = lastScan?.let {
                        stringResource(R.string.home_dashboard_last_scan, it)
                    } ?: stringResource(R.string.home_dashboard_never_scanned),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = onScan,
                    enabled = !state.scanning && state.ssid != null,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    if (state.scanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (state.scanning) {
                            stringResource(R.string.home_dashboard_scanning)
                        } else {
                            stringResource(R.string.home_dashboard_scan)
                        }
                    )
                }
            }

            if (state.devices.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.home_dashboard_tap_device),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HomeRadar(
    devices: List<HomeDeviceUi>,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "home_radar")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing)
        ),
        label = "home_radar_sweep"
    )
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline

    BoxWithConstraints(modifier = modifier) {
        val dotSize = 38.dp
        val radiusX = maxWidth * 0.36f
        val radiusY = maxHeight * 0.36f

        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.12f), Color.Transparent),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )
            listOf(0.34f, 0.62f, 0.9f).forEach { fraction ->
                drawCircle(
                    color = outline.copy(alpha = 0.22f),
                    radius = radius * fraction,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
            }
            rotate(degrees = sweep, pivot = center) {
                drawLine(
                    brush = Brush.linearGradient(
                        colors = listOf(primary.copy(alpha = 0.55f), Color.Transparent),
                        start = center,
                        end = Offset(center.x + radius, center.y)
                    ),
                    start = center,
                    end = Offset(center.x + radius, center.y),
                    strokeWidth = 1.2.dp.toPx()
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(46.dp)
                .paiPill(fill = MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "PAi",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        devices.forEachIndexed { index, device ->
            val angle = (2.0 * PI * index / devices.size) - PI / 2.0
            val x = maxWidth * 0.5f + radiusX * cos(angle).toFloat()
            val y = maxHeight * 0.5f + radiusY * sin(angle).toFloat()
            val present = device.device.present
            val tileColor = if (present) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            }
            Box(
                modifier = Modifier
                    .offset(x = x - dotSize / 2, y = y - dotSize / 2)
                    .size(dotSize)
                    .clip(RoundedCornerShape(12.dp))
                    .background(tileColor)
                    .border(
                        width = 1.dp,
                        color = if (present) primary.copy(alpha = 0.35f)
                        else outline.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = deviceIcon(device.type),
                    contentDescription = device.name,
                    tint = if (present) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun EmptyHomeCard(
    state: HomeDashboardUiState,
    onScan: () -> Unit,
    onSettings: () -> Unit
) {
    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.ssid == null) Icons.Default.WifiOff else Icons.Default.Home,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.size(14.dp))
            Text(
                text = if (state.ssid == null) {
                    stringResource(R.string.home_dashboard_no_wifi_title)
                } else {
                    stringResource(R.string.home_dashboard_empty_title)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.size(4.dp))
            Text(
                text = if (state.ssid == null) {
                    stringResource(R.string.home_dashboard_no_wifi_desc)
                } else {
                    stringResource(R.string.home_dashboard_empty_desc)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.size(16.dp))
            Button(
                onClick = onScan,
                enabled = !state.scanning && state.ssid != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (state.scanning) {
                        stringResource(R.string.home_dashboard_scanning)
                    } else {
                        stringResource(R.string.home_dashboard_scan)
                    }
                )
            }
            TextButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.home_dashboard_settings))
            }
        }
    }
}

@Composable
private fun FixtureCard(
    name: String,
    lamps: List<HomeDeviceUi>,
    onControl: (String, Map<String, Any>) -> Unit
) {
    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Lightbulb,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.home_fixture_lamp_count, lamps.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onControl("turn_on", emptyMap()) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.home_device_turn_on))
                }
                OutlinedButton(
                    onClick = { onControl("turn_off", emptyMap()) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.home_device_turn_off))
                }
            }

            Text(
                text = stringResource(R.string.home_device_brightness),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                listOf(25, 50, 75, 100).forEach { level ->
                    PaiFilterChip(
                        selected = false,
                        label = "$level%",
                        onClick = { onControl("set_brightness", mapOf("level" to level)) }
                    )
                }
            }

            Text(
                text = stringResource(R.string.home_device_color),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                listOf(
                    "red" to R.string.home_device_color_red,
                    "green" to R.string.home_device_color_green,
                    "blue" to R.string.home_device_color_blue,
                    "warm" to R.string.home_device_color_warm
                ).forEach { (color, labelRes) ->
                    PaiFilterChip(
                        selected = false,
                        label = stringResource(labelRes),
                        onClick = { onControl("set_rgb", mapOf("color" to color)) }
                    )
                }
            }
        }
    }
}

private data class YandexUiMode(
    val value: String,
    val label: String
)

private data class YandexUiCapability(
    val type: String,
    val instance: String,
    val modes: List<YandexUiMode> = emptyList()
)

private fun parseYandexCapabilities(metadata: String): List<YandexUiCapability> {
    val root = runCatching { org.json.JSONObject(metadata) }.getOrNull() ?: return emptyList()
    val caps = root.optJSONArray("capabilities") ?: return emptyList()
    val result = mutableListOf<YandexUiCapability>()
    for (i in 0 until caps.length()) {
        val cap = caps.optJSONObject(i) ?: continue
        val type = cap.optString("type").removePrefix("devices.capabilities.")
        val params = cap.optJSONObject("parameters")
        val instance = cap.optJSONObject("state")?.optString("instance").orEmpty()
            .ifBlank { params?.optString("instance").orEmpty() }
        val modes = params?.optJSONArray("modes")?.let { arr ->
            (0 until arr.length()).mapNotNull { index ->
                val obj = arr.optJSONObject(index)
                if (obj != null) {
                    val value = obj.optString("value").ifBlank { obj.optString("name") }
                    if (value.isBlank()) return@mapNotNull null
                    YandexUiMode(
                        value = value,
                        label = obj.optString("name").ifBlank { value }
                    )
                } else {
                    arr.optString(index).takeIf { it.isNotBlank() }?.let { value ->
                        YandexUiMode(value, value)
                    }
                }
            }
        }.orEmpty()
        result.add(YandexUiCapability(type, instance, modes))
    }
    return result
}

@Composable
private fun YandexExtraControls(
    device: HomeDeviceUi,
    onControl: (String, Map<String, Any>) -> Unit
) {
    val caps = remember(device.device.id) { parseYandexCapabilities(device.device.metadata) }

    if (caps.any { it.type == "on_off" }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onControl("turn_on", emptyMap()) },
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.home_device_turn_on))
            }
            OutlinedButton(
                onClick = { onControl("turn_off", emptyMap()) },
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.home_device_turn_off))
            }
        }
    }

    @Composable
    fun rangeChips(instance: String, values: List<Int>, label: String, action: String) {
        if (caps.none { it.type == "range" && it.instance == instance }) return
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        PaiChipRow(contentPadding = PaddingValues(0.dp)) {
            values.forEach { value ->
                PaiFilterChip(
                    selected = false,
                    label = value.toString(),
                    onClick = {
                        onControl(action, mapOf("level" to value))
                    }
                )
            }
        }
    }

    rangeChips("volume", listOf(20, 50, 80), stringResource(R.string.home_device_yandex_volume), "set_volume")
    rangeChips("temperature", listOf(18, 22, 26), stringResource(R.string.home_device_yandex_temperature), "set_temperature")
    rangeChips("humidity", listOf(40, 50, 60), stringResource(R.string.home_device_humidity), "set_humidity")
    rangeChips("brightness", listOf(25, 50, 75, 100), stringResource(R.string.home_device_brightness), "set_brightness")

    caps.filter { it.type == "mode" && it.modes.isNotEmpty() }.forEach { cap ->
        Text(
            text = stringResource(
                R.string.home_device_yandex_mode,
                cap.instance.ifBlank { "mode" }
            ),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        PaiChipRow(contentPadding = PaddingValues(0.dp)) {
            cap.modes.take(8).forEach { mode ->
                PaiFilterChip(
                    selected = false,
                    label = mode.label,
                    onClick = {
                        onControl(
                            "set_mode",
                            mapOf("mode" to mode.value, "instance" to cap.instance)
                        )
                    }
                )
            }
        }
    }

    caps.filter { it.type == "toggle" && it.instance.isNotBlank() }.forEach { cap ->
        OutlinedButton(
            onClick = {
                onControl(
                    "toggle",
                    mapOf("instance" to cap.instance, "value" to true)
                )
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                stringResource(
                    R.string.home_device_yandex_toggle,
                    when (cap.instance) {
                        "mute" -> stringResource(R.string.home_device_yandex_toggle_mute)
                        "pause" -> stringResource(R.string.home_device_yandex_toggle_pause)
                        "backlight" -> stringResource(R.string.home_device_yandex_toggle_backlight)
                        "controls_locked" -> stringResource(R.string.home_device_yandex_toggle_lock)
                        else -> cap.instance
                    }
                )
            )
        }
    }

    OutlinedButton(
        onClick = { onControl("get_status", emptyMap()) },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(stringResource(R.string.home_device_status))
    }
}

@Composable
private fun HomeSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
    )
}

@Composable
private fun HomeDeviceCard(
    device: HomeDeviceUi,
    onClick: () -> Unit
) {
    val online = device.device.present
    val scenario = device.isScenario
    PaiCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (online) MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)
                        else MaterialTheme.colorScheme.surfaceVariant
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (scenario) Icons.Default.PlayArrow else deviceIcon(device.type),
                    contentDescription = null,
                    tint = if (online) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (scenario) {
                        "${stringResource(R.string.home_dashboard_scenario_type)} · ${device.protocol.displayName}"
                    } else {
                        "${device.type.displayName} · ${device.protocol.displayName}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                device.group?.let { group ->
                    Text(
                        text = group,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                if (!scenario) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(
                                    color = if (online) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.outline
                                    },
                                    shape = CircleShape
                                )
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (online) {
                                stringResource(R.string.home_dashboard_online)
                            } else {
                                stringResource(R.string.home_dashboard_offline)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (online) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
                Text(
                    text = if (device.protocol == DeviceProtocol.YANDEX) {
                        stringResource(R.string.home_dashboard_source_yandex)
                    } else {
                        device.device.ip
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private val supportedControlProtocols = setOf(
    DeviceProtocol.WIZ,
    DeviceProtocol.YEELIGHT,
    DeviceProtocol.MIIO,
    DeviceProtocol.ROBOROCK,
    DeviceProtocol.SHELLY,
    DeviceProtocol.TASMOTA,
    DeviceProtocol.GENERIC_HTTP,
    DeviceProtocol.WLED,
    DeviceProtocol.TPLINK_KASA,
    DeviceProtocol.YANDEX
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceDetailSheet(
    device: HomeDeviceUi,
    rooms: List<String>,
    fixtures: List<String>,
    onDismiss: () -> Unit,
    onControl: (String, Map<String, Any>) -> Unit,
    onRename: (String) -> Unit,
    onAssignRoom: (String) -> Unit,
    onAssignFixture: (String) -> Unit,
    onDelete: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val canControl = device.protocol in supportedControlProtocols
    val isYandexScenario = device.protocol == DeviceProtocol.YANDEX && runCatching {
        org.json.JSONObject(device.device.metadata).optString("yandex_kind") == "scenario"
    }.getOrDefault(false)
    var name by remember(device.device.id) { mutableStateOf(device.name) }
    var room by remember(device.device.id) { mutableStateOf(device.group.orEmpty()) }
    var fixture by remember(device.device.id) { mutableStateOf(device.fixture.orEmpty()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = deviceIcon(device.type),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(device.type.displayName)
                            append(" · ")
                            append(device.protocol.displayName)
                            if (device.protocol == DeviceProtocol.YANDEX) {
                                append(" · Yandex Smart Home")
                            } else {
                                append(" · ")
                                append(device.device.ip)
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.close)
                    )
                }
            }

            if (canControl) {
                Text(
                    text = stringResource(R.string.home_device_actions),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )

                when (device.type) {
                    DeviceType.LIGHT -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onControl("turn_on", emptyMap()) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.PowerSettingsNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.home_device_turn_on))
                            }
                            OutlinedButton(
                                onClick = { onControl("turn_off", emptyMap()) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.PowerSettingsNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.home_device_turn_off))
                            }
                        }

                        Text(
                            text = stringResource(R.string.home_device_brightness),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                            listOf(25, 50, 75, 100).forEach { level ->
                                PaiFilterChip(
                                    selected = false,
                                    label = "$level%",
                                    onClick = {
                                        onControl("set_brightness", mapOf("level" to level))
                                    }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.home_device_color),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                            listOf(
                                "red" to R.string.home_device_color_red,
                                "green" to R.string.home_device_color_green,
                                "blue" to R.string.home_device_color_blue,
                                "warm" to R.string.home_device_color_warm
                            ).forEach { (color, labelRes) ->
                                PaiFilterChip(
                                    selected = false,
                                    label = stringResource(labelRes),
                                    onClick = {
                                        onControl("set_rgb", mapOf("color" to color))
                                    }
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                onControl("set_color_temp", mapOf("temp" to 3500))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.home_device_warm_light))
                        }
                        OutlinedButton(
                            onClick = { onControl("get_status", emptyMap()) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.home_device_status))
                        }
                    }

                    DeviceType.VACUUM -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onControl("start", emptyMap()) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.home_device_vacuum_start))
                            }
                            OutlinedButton(
                                onClick = { onControl("stop", emptyMap()) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.home_device_vacuum_stop))
                            }
                        }
                        OutlinedButton(
                            onClick = { onControl("charge", emptyMap()) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.home_device_vacuum_dock))
                        }
                        OutlinedButton(
                            onClick = { onControl("get_status", emptyMap()) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.home_device_status))
                        }
                    }

                    DeviceType.HUMIDIFIER -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onControl("turn_on", emptyMap()) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.home_device_turn_on))
                            }
                            OutlinedButton(
                                onClick = { onControl("turn_off", emptyMap()) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.home_device_turn_off))
                            }
                        }

                        Text(
                            text = stringResource(R.string.home_device_humidifier_mode),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                            listOf(
                                "auto" to R.string.home_device_mode_auto,
                                "sleep" to R.string.home_device_mode_sleep,
                                "favorite" to R.string.home_device_mode_favorite
                            ).forEach { (mode, labelRes) ->
                                PaiFilterChip(
                                    selected = false,
                                    label = stringResource(labelRes),
                                    onClick = {
                                        onControl("set_mode", mapOf("mode" to mode))
                                    }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.home_device_humidity),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                            listOf(30, 40, 50, 60).forEach { level ->
                                PaiFilterChip(
                                    selected = false,
                                    label = stringResource(R.string.home_device_humidity_value, level),
                                    onClick = {
                                        onControl("set_humidity", mapOf("level" to level))
                                    }
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { onControl("get_status", emptyMap()) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.home_device_status))
                        }
                    }

                    else -> {
                        if (isYandexScenario) {
                            OutlinedButton(
                                onClick = { onControl("run_scenario", emptyMap()) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.home_device_run_scenario))
                            }
                            OutlinedButton(
                                onClick = { onControl("get_status", emptyMap()) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.home_device_status))
                            }
                        } else if (device.protocol == DeviceProtocol.YANDEX) {
                            YandexExtraControls(device = device, onControl = onControl)
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onControl("turn_on", emptyMap()) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.home_device_turn_on))
                                }
                                OutlinedButton(
                                    onClick = { onControl("turn_off", emptyMap()) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.home_device_turn_off))
                                }
                            }
                            OutlinedButton(
                                onClick = { onControl("get_status", emptyMap()) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.home_device_status))
                            }
                        }
                    }
                }
            } else {
                PaiCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = stringResource(R.string.home_device_no_control),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text(
                text = stringResource(R.string.home_device_name_section),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.home_device_name_label)) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
            Button(
                onClick = { onRename(name) },
                enabled = name.isNotBlank() && name.trim() != device.name,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.home_device_save_name))
            }

            Text(
                text = stringResource(R.string.home_device_room_section),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedTextField(
                value = room,
                onValueChange = { room = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.home_device_room_label)) },
                placeholder = { Text(stringResource(R.string.home_device_room_hint)) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
            if (rooms.isNotEmpty()) {
                PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                    rooms.forEach { existingRoom ->
                        PaiFilterChip(
                            selected = room == existingRoom,
                            label = existingRoom,
                            onClick = { room = existingRoom }
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onAssignRoom(room) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.save))
                }
                if (device.group != null) {
                    OutlinedButton(
                        onClick = { onAssignRoom("") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.home_device_remove_room_short))
                    }
                }
            }

            if (device.type == DeviceType.LIGHT) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = stringResource(R.string.home_device_fixture_section),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = fixture,
                    onValueChange = { fixture = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.home_device_fixture_label)) },
                    placeholder = { Text(stringResource(R.string.home_device_fixture_hint)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
                if (fixtures.isNotEmpty()) {
                    PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                        fixtures.forEach { existingFixture ->
                            PaiFilterChip(
                                selected = fixture == existingFixture,
                                label = existingFixture,
                                onClick = { fixture = existingFixture }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onAssignFixture(fixture) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.save))
                    }
                    if (device.fixture != null) {
                        OutlinedButton(
                            onClick = { onAssignFixture("") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.home_device_remove_room_short))
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.home_device_delete),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun deviceIcon(type: DeviceType): ImageVector = when (type) {
    DeviceType.LIGHT -> Icons.Default.Lightbulb
    DeviceType.VACUUM -> Icons.Default.CleaningServices
    DeviceType.HUMIDIFIER -> Icons.Default.WaterDrop
    DeviceType.SPEAKER -> Icons.Default.Speaker
    DeviceType.TV -> Icons.Default.Tv
    DeviceType.ESP_DEVICE -> Icons.Default.Memory
    DeviceType.ROUTER -> Icons.Default.Router
    DeviceType.COMPUTER -> Icons.Default.Computer
    DeviceType.PHONE -> Icons.Default.PhoneAndroid
    DeviceType.WEARABLE -> Icons.Default.Watch
    DeviceType.OTHER -> Icons.Default.DevicesOther
}
