package com.pai.android.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.res.stringResource
import com.pai.android.R
import com.pai.android.ui.components.HintText
import com.pai.android.ui.theme.PaiAmbientBackground
import com.pai.android.ui.theme.PaiCard
import com.pai.android.presentation.voice.VoiceSettingsViewModel
import com.pai.android.presentation.voice.VoiceSettingsState

private fun getStatusText(state: VoiceSettingsState): String {
    return when {
        state.isServiceRunning -> "🎤 Сервис активен"
        // TODO: заменить на stringResource
        state.enabled && state.statusMessage.contains("ошибка", ignoreCase = true) -> "❌ Ошибка"
        state.enabled -> "⏳ Запуск..."
        else -> "Выключен"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceSettingsScreen(
    onNavigateBack: () -> Unit,
    viewModel: VoiceSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val previewSample = stringResource(R.string.voice_preview_sample)
    var wakeWordInput by remember { mutableStateOf(state.wakeWord) }
    LaunchedEffect(state.wakeWord) { wakeWordInput = state.wakeWord }

    PaiAmbientBackground {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    HintText(text = stringResource(R.string.voice_settings_title), hintResId = R.string.hint_settings_voice)
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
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
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
        ) {
            // Включение/выключение
            PaiCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Mic,
                            contentDescription = null,
                            tint = if (state.enabled) MaterialTheme.colorScheme.primary
                                   else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.voice_assistant_title),
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                if (state.isServiceRunning) stringResource(R.string.voice_status_active)
                                else if (state.enabled) stringResource(R.string.voice_status_starting)
                                else stringResource(R.string.voice_status_disabled),
                                fontSize = 12.sp,
                                color = if (state.isServiceRunning) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.enabled,
                            onCheckedChange = { viewModel.toggleEnabled() }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Ключевое слово
            PaiCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        stringResource(R.string.voice_wake_word_section),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        stringResource(R.string.voice_wake_word_hint),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                    )

                    OutlinedTextField(
                        value = wakeWordInput,
                        onValueChange = { wakeWordInput = it },
                        label = { Text(stringResource(R.string.voice_wake_word_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.testWakeWord() },
                            enabled = !state.isTesting && state.wakeWord.isNotBlank()
                        ) {
                            if (state.isTesting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.voice_test_wake_word))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { viewModel.setWakeWord(wakeWordInput) },
                            enabled = wakeWordInput.isNotBlank() && wakeWordInput != state.wakeWord
                        ) {
                            Text(stringResource(R.string.save))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Язык распознавания и TTS
            PaiCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        stringResource(R.string.voice_language_section),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        stringResource(R.string.voice_language_hint),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = state.language.isBlank(),
                            onClick = { viewModel.setLanguage("") },
                            label = { Text(stringResource(R.string.voice_language_auto)) }
                        )
                        FilterChip(
                            selected = state.language.startsWith("ru"),
                            onClick = { viewModel.setLanguage("ru-RU") },
                            label = { Text(stringResource(R.string.voice_language_ru)) }
                        )
                        FilterChip(
                            selected = state.language.startsWith("en"),
                            onClick = { viewModel.setLanguage("en-US") },
                            label = { Text(stringResource(R.string.voice_language_en)) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // TTS вкл/выкл
            PaiCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.voice_tts_section),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            if (state.ttsEnabled) stringResource(R.string.voice_tts_enabled)
                            else stringResource(R.string.voice_tts_disabled),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.ttsEnabled,
                        onCheckedChange = { viewModel.toggleTts() }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Голос озвучки
            if (state.ttsEnabled) {
                PaiCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            stringResource(R.string.voice_tts_voice_section),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            stringResource(R.string.voice_tts_voice_hint),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                        )
                        var voiceMenuExpanded by remember { mutableStateOf(false) }
                        val selectedVoiceLabel = state.ttsVoices
                            .firstOrNull { it.name == state.ttsVoice }
                            ?.label
                            ?: if (state.ttsVoice.isBlank()) {
                                stringResource(R.string.voice_tts_voice_default)
                            } else {
                                state.ttsVoice
                            }
                        ExposedDropdownMenuBox(
                            expanded = voiceMenuExpanded,
                            onExpandedChange = { voiceMenuExpanded = !voiceMenuExpanded }
                        ) {
                            OutlinedTextField(
                                value = selectedVoiceLabel,
                                onValueChange = {},
                                readOnly = true,
                                singleLine = true,
                                label = { Text(stringResource(R.string.voice_tts_voice_label)) },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(
                                        expanded = voiceMenuExpanded
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor()
                            )
                            ExposedDropdownMenu(
                                expanded = voiceMenuExpanded,
                                onDismissRequest = { voiceMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.voice_tts_voice_default))
                                    },
                                    onClick = {
                                        viewModel.setTtsVoice("")
                                        voiceMenuExpanded = false
                                    }
                                )
                                state.ttsVoices.forEach { voice ->
                                    DropdownMenuItem(
                                        text = { Text(voice.label) },
                                        onClick = {
                                            viewModel.setTtsVoice(voice.name)
                                            voiceMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        TextButton(
                            onClick = { viewModel.previewVoice(state.ttsVoice, previewSample) }
                        ) {
                            Text(stringResource(R.string.voice_tts_voice_preview))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }

            PaiCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.voice_follow_up_section),
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            stringResource(R.string.voice_follow_up_hint),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.followUpEnabled,
                        onCheckedChange = { viewModel.toggleFollowUp() }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Статус
            if (state.statusMessage.isNotBlank()) {
                PaiCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            state.statusMessage,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.clearStatus() }) {
                            Text(stringResource(R.string.ok), fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Информация
            PaiCard(
                modifier = Modifier.fillMaxWidth(),
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.voice_info_text),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        }
    }
    }
}
