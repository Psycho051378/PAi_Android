package com.pai.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.data.local.model.LocalModelInfo
import com.pai.android.data.model.AiProvider
import com.pai.android.data.model.ProviderSettings
import com.pai.android.presentation.settings.ProviderSettingsViewModel
import com.pai.android.ui.navigation.Screen
import com.pai.android.ui.theme.PaiAmbientBackground
import com.pai.android.ui.theme.PaiCard
import com.pai.android.ui.theme.PaiChipRow
import com.pai.android.ui.theme.PaiFilterChip
import com.pai.android.ui.utils.focusAnimation
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProviderSettingsScreen(
    navController: NavController? = null,
    viewModel: ProviderSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let { error ->
            scope.launch {
                snackbarHostState.showSnackbar(error)
                viewModel.clearError()
            }
        }
    }

    PaiAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.provider_settings_title),
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    navigationIcon = {
                        if (navController != null) {
                            IconButton(onClick = { navController.navigateUp() }) {
                                Icon(
                                    Icons.Default.ArrowBack,
                                    contentDescription = stringResource(R.string.back)
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    )
                )
            },
            floatingActionButton = {
                if (state.editingSettings == null) {
                    FloatingActionButton(
                        onClick = {
                            viewModel.startEditingSettings(
                                ProviderSettings(provider = AiProvider.CUSTOM),
                                isCreatingNew = true
                            )
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = stringResource(R.string.provider_add_settings)
                        )
                    }
                }
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                when {
                    state.isLoading -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }

                    state.editingSettings != null -> {
                        EditProviderSettingsScreen(
                            settings = state.editingSettings,
                            isNew = state.isCreatingNew,
                            compatibilityResult = state.compatibilityResult,
                            isCheckingCompatibility = state.isCheckingCompatibility,
                            downloadProgress = state.downloadProgress,
                            isDownloading = state.isDownloading,
                            isDownloaded = state.isDownloaded,
                            downloadError = state.downloadError,
                            onSave = { provider, apiKey, baseUrl, modelName, isDefault, maxTokens, thinkingModeEnabled, contextManagement, modelMaxContext, modelMaxOutput, contextBufferPercent, useCustomParams, temperature, topP, useGpuBackend, autoUnloadSeconds ->
                                viewModel.saveSettings(
                                    provider,
                                    apiKey,
                                    baseUrl,
                                    modelName,
                                    isDefault,
                                    maxTokens,
                                    thinkingModeEnabled,
                                    contextManagement,
                                    modelMaxContext,
                                    modelMaxOutput,
                                    contextBufferPercent,
                                    useCustomParams,
                                    temperature,
                                    topP,
                                    useGpuBackend,
                                    autoUnloadSeconds
                                )
                            },
                            onCancel = { viewModel.cancelEditing() },
                            onCheckCompatibility = { modelId -> viewModel.checkCompatibility(modelId) },
                            onCheckIfDownloaded = { modelId -> viewModel.checkIfModelDownloaded(modelId) },
                            onDownloadModel = { modelId -> viewModel.downloadModel(modelId) },
                            onDeleteModel = { modelId -> viewModel.deleteModel(modelId) }
                        )
                    }

                    state.providers.isEmpty() -> {
                        EmptyProvidersState(
                            onAdd = {
                                viewModel.startEditingSettings(
                                    ProviderSettings(provider = AiProvider.CUSTOM),
                                    isCreatingNew = true
                                )
                            },
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = 96.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(state.providers, key = { it.name }) { provider ->
                                ProviderSection(
                                    provider = provider,
                                    settings = state.settings[provider] ?: emptyList(),
                                    defaultSettings = state.defaultSettings,
                                    onSelect = { viewModel.selectProvider(provider) },
                                    onEdit = { settings -> viewModel.startEditingSettings(settings) },
                                    onDelete = { settingsId -> viewModel.deleteSettings(settingsId) },
                                    onTest = { settings -> viewModel.testConnection(settings) },
                                    onToggleDefault = { settingsId, isDefault ->
                                        viewModel.toggleDefaultSettings(settingsId, isDefault)
                                    }
                                )
                            }
                            item {
                                SmartRouterNavCard(navController = navController)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyProvidersState(
    onAdd: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.SettingsApplications,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.provider_settings_empty),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.provider_empty_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onAdd, shape = RoundedCornerShape(16.dp)) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.provider_add_settings))
        }
    }
}

@Composable
fun ProviderSection(
    provider: AiProvider,
    settings: List<ProviderSettings>,
    defaultSettings: ProviderSettings?,
    onSelect: () -> Unit,
    onEdit: (ProviderSettings) -> Unit,
    onDelete: (String) -> Unit,
    onTest: (ProviderSettings) -> Unit,
    onToggleDefault: (String, Boolean) -> Unit
) {
    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.SettingsApplications,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = provider.localizedName(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = provider.defaultModel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (settings.isNotEmpty()) {
                    Text(
                        text = settings.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = "${provider.defaultBaseUrl} · ${
                    if (provider.requiresApiKey) {
                        stringResource(R.string.provider_requires_key_yes)
                    } else {
                        stringResource(R.string.provider_requires_key_no)
                    }
                }",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            if (settings.isEmpty()) {
                Text(
                    text = stringResource(R.string.provider_no_settings),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    settings.forEach { setting ->
                        ProviderSettingItem(
                            setting = setting,
                            isDefault = defaultSettings?.id == setting.id,
                            onEdit = { onEdit(setting) },
                            onDelete = { onDelete(setting.id) },
                            onTest = { onTest(setting) },
                            onToggleDefault = { isDefault ->
                                onToggleDefault(setting.id, isDefault)
                            }
                        )
                    }
                }
            }

            TextButton(
                onClick = onSelect,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.provider_add_settings))
            }
        }
    }
}

@Composable
fun ProviderSettingItem(
    setting: ProviderSettings,
    isDefault: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit,
    onToggleDefault: (Boolean) -> Unit
) {
    PaiCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = if (isDefault) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.62f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = setting.modelName ?: stringResource(R.string.provider_model_unnamed),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(
                            if (setting.isEnabled && setting.isDefault) {
                                R.string.provider_status_enabled_default
                            } else {
                                R.string.provider_status_disabled_normal
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isDefault) {
                            MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                if (isDefault) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = stringResource(R.string.provider_default),
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (!setting.apiKey.isNullOrBlank()) {
                Text(
                    text = "${stringResource(R.string.provider_api_key_label)}: ••••${setting.apiKey.takeLast(4)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (!setting.baseUrl.isNullOrBlank() && setting.baseUrl != setting.provider.defaultBaseUrl) {
                Text(
                    text = setting.baseUrl,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onEdit, modifier = Modifier.size(38.dp)) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource(R.string.provider_edit),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onTest, modifier = Modifier.size(38.dp)) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.provider_test),
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = { onToggleDefault(!isDefault) }, modifier = Modifier.size(38.dp)) {
                    Icon(
                        if (isDefault) Icons.Default.Close else Icons.Default.Check,
                        contentDescription = if (isDefault) {
                            stringResource(R.string.provider_unset_default)
                        } else {
                            stringResource(R.string.provider_set_default)
                        },
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(38.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditProviderSettingsScreen(
    settings: ProviderSettings?,
    isNew: Boolean = false,
    compatibilityResult: com.pai.android.data.local.model.CompatibilityResult? = null,
    isCheckingCompatibility: Boolean = false,
    downloadProgress: Float = 0f,
    isDownloading: Boolean = false,
    isDownloaded: Boolean = false,
    downloadError: String? = null,
    onSave: (
        provider: AiProvider,
        apiKey: String?,
        baseUrl: String?,
        modelName: String?,
        isDefault: Boolean,
        maxTokens: Int?,
        thinkingModeEnabled: Boolean,
        contextManagement: String,
        modelMaxContext: Int?,
        modelMaxOutput: Int?,
        contextBufferPercent: Int,
        useCustomParams: Boolean,
        temperature: Double?,
        topP: Double?,
        useGpuBackend: Boolean,
        autoUnloadSeconds: Int
    ) -> Unit,
    onCancel: () -> Unit,
    onCheckCompatibility: (String) -> Unit = {},
    onCheckIfDownloaded: (String) -> Unit = {},
    onDownloadModel: (String) -> Unit = {},
    onDeleteModel: (String) -> Unit = {}
) {
    var selectedProvider by remember {
        mutableStateOf(if (isNew) AiProvider.OPENROUTER else settings?.provider ?: AiProvider.OPENROUTER)
    }
    var apiKey by remember { mutableStateOf(if (isNew) "" else settings?.apiKey ?: "") }
    var baseUrl by remember {
        mutableStateOf(if (isNew) selectedProvider.defaultBaseUrl else settings?.baseUrl ?: selectedProvider.defaultBaseUrl)
    }
    var modelName by remember {
        mutableStateOf(if (isNew) selectedProvider.defaultModel else settings?.modelName ?: selectedProvider.defaultModel)
    }
    var isDefault by remember { mutableStateOf(settings?.isDefault ?: false) }
    var showApiKey by remember { mutableStateOf(false) }

    var maxTokensText by remember { mutableStateOf(settings?.maxTokens?.toString() ?: "") }
    var thinkingEnabled by remember { mutableStateOf(settings?.thinkingModeEnabled ?: false) }
    var contextMgmt by remember { mutableStateOf(settings?.contextManagement ?: "truncate") }
    var modelMaxContextText by remember { mutableStateOf(settings?.modelMaxContext?.toString() ?: "") }
    var modelMaxOutputText by remember { mutableStateOf(settings?.modelMaxOutput?.toString() ?: "") }
    var contextBufferText by remember { mutableStateOf(settings?.contextBufferPercent?.toString() ?: "90") }
    var useCustomParams by remember { mutableStateOf(settings?.useCustomParams ?: false) }
    var temperatureValue by remember { mutableStateOf(settings?.temperature?.toFloat() ?: 0.7f) }
    var topPValue by remember { mutableStateOf(settings?.topP?.toFloat() ?: 1.0f) }
    var useGpuBackend by remember { mutableStateOf(settings?.useGpuBackend ?: true) }
    var autoUnloadSeconds by remember { mutableStateOf(settings?.autoUnloadSeconds ?: 0) }

    val scrollState = rememberScrollState()
    val isLiteRt = selectedProvider == AiProvider.LITE_RT

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = stringResource(
                if (isNew) R.string.provider_add_title else R.string.provider_edit_title
            ),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(R.string.provider_form_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (isNew) {
            FormSection(title = stringResource(R.string.provider_section_provider)) {
                AiProvider.values().forEach { provider ->
                    val selected = selectedProvider == provider
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable {
                                val previous = selectedProvider
                                selectedProvider = provider
                                if (baseUrl.isBlank() || baseUrl == previous.defaultBaseUrl) {
                                    baseUrl = provider.defaultBaseUrl
                                }
                                if (modelName.isBlank() || modelName == previous.defaultModel) {
                                    modelName = provider.defaultModel
                                }
                            }
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    Color.Transparent
                                }
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = {
                                val previous = selectedProvider
                                selectedProvider = provider
                                if (baseUrl.isBlank() || baseUrl == previous.defaultBaseUrl) {
                                    baseUrl = provider.defaultBaseUrl
                                }
                                if (modelName.isBlank() || modelName == previous.defaultModel) {
                                    modelName = provider.defaultModel
                                }
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = provider.localizedName(),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = provider.defaultBaseUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (!isLiteRt) {
            FormSection(title = stringResource(R.string.provider_section_connection)) {
                val apiKeyInteractionSource = remember { MutableInteractionSource() }
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusAnimation(apiKeyInteractionSource),
                    label = { Text(stringResource(R.string.provider_api_key_label)) },
                    interactionSource = apiKeyInteractionSource,
                    visualTransformation = if (showApiKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showApiKey) {
                                    stringResource(R.string.provider_hide_key)
                                } else {
                                    stringResource(R.string.provider_show_key)
                                }
                            )
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )

                val baseUrlInteractionSource = remember { MutableInteractionSource() }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusAnimation(baseUrlInteractionSource),
                    label = { Text(stringResource(R.string.provider_base_url_label)) },
                    interactionSource = baseUrlInteractionSource,
                    placeholder = { Text(selectedProvider.defaultBaseUrl) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
            }
        }

        FormSection(title = stringResource(R.string.provider_section_model)) {
            if (isLiteRt) {
                Text(
                    text = stringResource(R.string.provider_local_model_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = stringResource(R.string.provider_local_model_select),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LocalModelInfo.AVAILABLE_MODELS.forEach { model ->
                    val selected = modelName == model.id
                    PaiCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        onClick = {
                            modelName = model.id
                            onCheckIfDownloaded(model.id)
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    modelName = model.id
                                    onCheckIfDownloaded(model.id)
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${stringResource(R.string.provider_local_model_size, model.sizeMb)} · ${
                                        stringResource(R.string.provider_local_model_ram, model.minRamMb)
                                    }",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (selected && isDownloaded) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                                IconButton(onClick = { onDeleteModel(model.id) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.provider_local_model_delete),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            if (selected && !isDownloaded && !isDownloading) {
                                IconButton(onClick = { onDownloadModel(model.id) }) {
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = stringResource(R.string.provider_download_model),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = { onCheckCompatibility(modelName) },
                    enabled = !isCheckingCompatibility && modelName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (isCheckingCompatibility) {
                            stringResource(R.string.provider_local_model_checking)
                        } else {
                            stringResource(R.string.provider_local_model_check)
                        }
                    )
                }

                compatibilityResult?.let { result ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = if (result.compatible) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                        border = BorderStroke(
                            1.dp,
                            if (result.compatible) {
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
                            } else {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                            }
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = if (result.compatible) {
                                    stringResource(R.string.provider_local_model_compatible)
                                } else {
                                    stringResource(R.string.provider_local_model_incompatible)
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (result.compatible) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                }
                            )
                            Text(
                                text = result.details,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (result.compatible) {
                                    MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                                },
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.provider_use_gpu),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = if (useGpuBackend) {
                                stringResource(R.string.provider_gpu_desc)
                            } else {
                                stringResource(R.string.provider_cpu_desc)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = useGpuBackend,
                        onCheckedChange = { useGpuBackend = it }
                    )
                }

                Text(
                    text = stringResource(R.string.provider_auto_unload_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                    listOf(
                        R.string.provider_auto_unload_never to 0,
                        R.string.provider_auto_unload_30s to 30,
                        R.string.provider_auto_unload_5m to 300
                    ).forEach { (labelRes, value) ->
                        PaiFilterChip(
                            selected = autoUnloadSeconds == value,
                            label = stringResource(labelRes),
                            onClick = { autoUnloadSeconds = value }
                        )
                    }
                }
                Text(
                    text = when (autoUnloadSeconds) {
                        0 -> stringResource(R.string.provider_auto_unload_desc_always)
                        30 -> stringResource(R.string.provider_auto_unload_desc_30s)
                        300 -> stringResource(R.string.provider_auto_unload_desc_5m)
                        else -> stringResource(
                            R.string.provider_auto_unload_desc_custom,
                            autoUnloadSeconds
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (isDownloaded) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = stringResource(R.string.provider_local_model_downloaded),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            OutlinedButton(
                                onClick = { onDeleteModel(modelName) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.provider_local_model_delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                } else if (isDownloading) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.30f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = stringResource(R.string.provider_local_model_downloading),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            LinearProgressIndicator(
                                progress = { downloadProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                            )
                            Text(
                                text = "${(downloadProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                } else if (compatibilityResult?.compatible == true) {
                    OutlinedButton(
                        onClick = { onDownloadModel(modelName) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.provider_download_model))
                    }
                }

                downloadError?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            val modelNameInteractionSource = remember { MutableInteractionSource() }
            OutlinedTextField(
                value = modelName,
                onValueChange = { modelName = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusAnimation(modelNameInteractionSource),
                label = { Text(stringResource(R.string.provider_model_label)) },
                interactionSource = modelNameInteractionSource,
                placeholder = { Text(selectedProvider.defaultModel) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
        }

        FormSection(title = stringResource(R.string.provider_model_params_title)) {
            val maxTokensInteractionSource = remember { MutableInteractionSource() }
            OutlinedTextField(
                value = maxTokensText,
                onValueChange = { maxTokensText = it.filter { c -> c.isDigit() } },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusAnimation(maxTokensInteractionSource),
                label = { Text(stringResource(R.string.provider_max_tokens_label)) },
                interactionSource = maxTokensInteractionSource,
                placeholder = { Text("2000") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                shape = MaterialTheme.shapes.medium
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.provider_thinking_label),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = if (thinkingEnabled) {
                            stringResource(R.string.provider_thinking_on)
                        } else {
                            stringResource(R.string.provider_thinking_off)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = thinkingEnabled,
                    onCheckedChange = { thinkingEnabled = it }
                )
            }

            Text(
                text = stringResource(R.string.provider_context_mgmt_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            PaiChipRow(contentPadding = PaddingValues(0.dp)) {
                PaiFilterChip(
                    selected = contextMgmt == "truncate",
                    label = stringResource(R.string.provider_context_truncate),
                    onClick = { contextMgmt = "truncate" }
                )
                PaiFilterChip(
                    selected = contextMgmt == "summarize",
                    label = stringResource(R.string.provider_context_summarize),
                    onClick = { contextMgmt = "summarize" }
                )
            }

            val modelMaxCtxInteractionSource = remember { MutableInteractionSource() }
            OutlinedTextField(
                value = modelMaxContextText,
                onValueChange = { modelMaxContextText = it.filter { c -> c.isDigit() } },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusAnimation(modelMaxCtxInteractionSource),
                label = { Text(stringResource(R.string.provider_context_window_label)) },
                interactionSource = modelMaxCtxInteractionSource,
                placeholder = { Text(stringResource(R.string.provider_model_max_context_placeholder)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                shape = MaterialTheme.shapes.medium
            )

            val modelMaxOutInteractionSource = remember { MutableInteractionSource() }
            OutlinedTextField(
                value = modelMaxOutputText,
                onValueChange = { modelMaxOutputText = it.filter { c -> c.isDigit() } },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusAnimation(modelMaxOutInteractionSource),
                label = { Text(stringResource(R.string.provider_max_output_label)) },
                interactionSource = modelMaxOutInteractionSource,
                placeholder = { Text(stringResource(R.string.provider_model_max_output_placeholder)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                shape = MaterialTheme.shapes.medium
            )

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.provider_context_buffer_label),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "$contextBufferText%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = contextBufferText.toFloatOrNull()?.coerceIn(0f, 100f) ?: 90f,
                    onValueChange = { contextBufferText = it.toInt().toString() },
                    valueRange = 0f..100f,
                    steps = 9,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        FormSection(title = stringResource(R.string.provider_gen_params_title)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.provider_use_custom_params),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = if (useCustomParams) {
                            stringResource(R.string.provider_custom_params_desc)
                        } else {
                            stringResource(R.string.provider_default_params_desc)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = useCustomParams,
                    onCheckedChange = { useCustomParams = it }
                )
            }

            if (useCustomParams) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.provider_temperature_label),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "%.1f".format(temperatureValue),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = temperatureValue,
                        onValueChange = { temperatureValue = it },
                        valueRange = 0.0f..2.0f,
                        steps = 19,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.provider_top_p_label),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "%.2f".format(topPValue),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = topPValue,
                        onValueChange = { topPValue = it },
                        valueRange = 0.0f..1.0f,
                        steps = 19,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        PaiCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.provider_use_as_default),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = isDefault,
                    onCheckedChange = { isDefault = it }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text(stringResource(R.string.cancel))
            }
            Button(
                onClick = {
                    onSave(
                        selectedProvider,
                        apiKey,
                        baseUrl,
                        modelName,
                        isDefault,
                        maxTokensText.toIntOrNull(),
                        thinkingEnabled,
                        contextMgmt,
                        modelMaxContextText.toIntOrNull(),
                        modelMaxOutputText.toIntOrNull(),
                        contextBufferText.toIntOrNull() ?: 90,
                        useCustomParams,
                        temperatureValue.toDouble(),
                        topPValue.toDouble(),
                        useGpuBackend,
                        autoUnloadSeconds
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text(stringResource(R.string.save))
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun FormSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

/**
 * Карточка Smart Router в списке провайдеров.
 */
@Composable
private fun SmartRouterNavCard(navController: NavController?) {
    PaiCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.62f),
        onClick = navController?.let { controller ->
            { controller.navigate(Screen.SmartRouterSettings.route) }
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.SmartToy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_smart_router),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = stringResource(R.string.settings_smart_router_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

/** Локализованное название провайдера. */
@Composable
fun AiProvider.localizedName(): String = when (this) {
    AiProvider.LITE_RT -> stringResource(R.string.provider_name_lite_rt)
    AiProvider.CUSTOM -> stringResource(R.string.provider_name_custom)
    AiProvider.OPENROUTER -> stringResource(R.string.provider_name_openrouter)
    AiProvider.DEEPSEEK -> stringResource(R.string.provider_name_deepseek)
    AiProvider.OPENAI -> stringResource(R.string.provider_name_openai)
    AiProvider.OLLAMA -> stringResource(R.string.provider_name_ollama)
}

@Preview(showBackground = true)
@Composable
fun ProviderSettingsScreenPreview() {
    MaterialTheme {
        ProviderSettingsScreen()
    }
}
