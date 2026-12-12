package com.pai.android.presentation.voice

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.data.repository.VoiceSettingsRepository
import com.pai.android.data.service.VoskModelStore
import com.pai.android.data.service.WakeWordDetector
import com.pai.android.service.WakeWordService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

data class VoiceSettingsState(
    val enabled: Boolean = false,
    val wakeWord: String = "компьютер",
    val ttsEnabled: Boolean = true,
    val language: String = "",
    val followUpEnabled: Boolean = true,
    val isServiceRunning: Boolean = false,
    val isDownloading: Boolean = false,
    val isTesting: Boolean = false,
    val statusMessage: String = ""
)

@HiltViewModel
class VoiceSettingsViewModel @Inject constructor(
    private val application: Application,
    private val settingsRepository: VoiceSettingsRepository,
    private val wakeWordDetector: WakeWordDetector,
    private val modelStore: VoskModelStore
) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(VoiceSettingsState())
    val state: StateFlow<VoiceSettingsState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                val wasEnabled = _state.value.enabled
                _state.update {
                    it.copy(
                        enabled = settings.enabled,
                        wakeWord = settings.wakeWord,
                        ttsEnabled = settings.ttsEnabled,
                        language = settings.language,
                        followUpEnabled = settings.followUpEnabled
                    )
                }
                // Автостарт при загрузке настроек (после рестарта приложения)
                if (settings.enabled && !wasEnabled && !_state.value.isServiceRunning) {
                    startService()
                }
            }
        }

        // Периодическая проверка состояния детектора
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(3000)
                val detectorActive = wakeWordDetector.isActive()
                _state.update { it.copy(isServiceRunning = detectorActive) }
            }
        }
    }

    /** Включить/выключить голосовое управление */
    fun toggleEnabled() {
        val newEnabled = !_state.value.enabled
        viewModelScope.launch {
            settingsRepository.setEnabled(newEnabled)
            if (newEnabled) {
                startService()
            } else {
                stopService()
            }
        }
    }

    /** Включить/выключить TTS */
    fun toggleTts() {
        val newValue = !_state.value.ttsEnabled
        viewModelScope.launch {
            settingsRepository.setTtsEnabled(newValue)
            _state.update { it.copy(
                ttsEnabled = newValue,
                statusMessage = if (newValue) "🔊 TTS включён" else "🔇 TTS выключен"
            ) }
        }
    }

    /** Изменить ключевое слово */
    fun setWakeWord(word: String) {
        if (word.isBlank()) return
        viewModelScope.launch {
            settingsRepository.setWakeWord(word.lowercase())
            // Перезапускаем Vosk с новым словом (меняет грамматику в Recognizer)
            wakeWordDetector.restartWithWakeWord(word.lowercase())
            _state.update { it.copy(statusMessage = "Ключевое слово: \"$word\"") }
        }
    }

    /**
     * Проверка ключевого слова: на 8 секунд запускаем отдельный детектор.
     * Сервис на это время останавливается, чтобы микрофон не делили,
     * а после проверки запускается снова, если был включён.
     */
    fun testWakeWord() {
        if (_state.value.isTesting) return
        val app = getApplication<Application>()
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            _state.update { it.copy(statusMessage = "❌ Нет разрешения на микрофон") }
            return
        }
        val serviceWasEnabled = _state.value.enabled
        testJob?.cancel()
        testJob = viewModelScope.launch {
            if (serviceWasEnabled) sendServiceAction(WakeWordService.ACTION_STOP)
            _state.update {
                it.copy(isTesting = true, statusMessage = "⏳ Готовлю модель…")
            }
            val detector = WakeWordDetector(app, modelStore)
            try {
                kotlinx.coroutines.delay(400)
                val settings = settingsRepository.get()
                detector.wakeWord = settings.wakeWord
                val heard = CompletableDeferred<Unit>()
                detector.onWakeWordDetected = { heard.complete(Unit) }
                if (!detector.initialize(settings.effectiveLanguage())) {
                    _state.update {
                        it.copy(statusMessage = "❌ Модель распознавания недоступна")
                    }
                    return@launch
                }
                _state.update {
                    it.copy(statusMessage = "🎧 Скажите «${settings.wakeWord}» (8 секунд)…")
                }
                detector.start()
                val detected = withTimeoutOrNull(8_000) { heard.await() }
                _state.update {
                    it.copy(
                        statusMessage = if (detected != null) {
                            "✅ Ключевое слово услышано"
                        } else {
                            "❌ Не услышал. Попробуйте ближе к микрофону."
                        }
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(statusMessage = "❌ Ошибка проверки: ${e.message}")
                }
            } finally {
                detector.stop()
                detector.onWakeWordDetected = null
                if (serviceWasEnabled) sendServiceAction(WakeWordService.ACTION_START)
                _state.update { it.copy(isTesting = false) }
            }
        }
    }

    private fun sendServiceAction(action: String) {
        runCatching {
            application.startService(
                Intent(application, WakeWordService::class.java).apply { this.action = action }
            )
        }
    }

    private var testJob: Job? = null

    /** Продолжать слушать после ответа без повторного wake word. */
    fun toggleFollowUp() {
        val newValue = !_state.value.followUpEnabled
        viewModelScope.launch {
            settingsRepository.setFollowUpEnabled(newValue)
            _state.update { it.copy(followUpEnabled = newValue) }
        }
    }

    /** Язык распознавания и TTS: "" — как в приложении, иначе BCP-47. */
    fun setLanguage(language: String) {
        viewModelScope.launch {
            settingsRepository.setLanguage(language)
            _state.update { it.copy(language = language) }
            // Перезапуск сервиса подхватит другую модель/распознавание.
            if (_state.value.enabled) {
                stopService()
                kotlinx.coroutines.delay(300)
                startService()
            }
        }
    }

    /** Очистить статус */
    fun clearStatus() {
        _state.update { it.copy(statusMessage = "") }
    }

    private fun startService() {
        val intent = Intent(application, WakeWordService::class.java).apply {
            action = WakeWordService.ACTION_START
        }
        try {
            application.startForegroundService(intent)
            _state.update { it.copy(
                isServiceRunning = true,
                statusMessage = "🎤 Сервис запущен"
            ) }
        } catch (e: Exception) {
            _state.update { it.copy(
                statusMessage = "❌ Ошибка: ${e.message}"
            ) }
        }
    }

    private fun stopService() {
        val intent = Intent(application, WakeWordService::class.java).apply {
            action = WakeWordService.ACTION_STOP
        }
        application.startService(intent)
        _state.update { it.copy(
            isServiceRunning = false,
            statusMessage = "⏹ Сервис остановлен"
        ) }
    }

    override fun onCleared() {
        super.onCleared()
        // Не останавливаем сервис при закрытии экрана
    }
}
