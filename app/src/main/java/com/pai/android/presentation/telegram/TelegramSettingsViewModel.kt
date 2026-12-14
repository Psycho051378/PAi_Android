package com.pai.android.presentation.telegram

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.agent.telegram.TelegramApi
import com.pai.android.agent.telegram.TelegramBotService
import com.pai.android.agent.telegram.TelegramSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class TelegramSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: TelegramSettings,
    private val api: TelegramApi
) : ViewModel() {

    data class UiState(
        val token: String = "",
        val allowedChats: String = "",
        val botUsername: String = "",
        val enabled: Boolean = false,
        val running: Boolean = false,
        val loading: Boolean = false,
        val error: String? = null,
        val message: String? = null
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.value = UiState(
            token = settings.token(),
            allowedChats = settings.allowedChats().joinToString("\n"),
            botUsername = settings.botUsername(),
            enabled = settings.enabled(),
            running = TelegramBotService.isRunning
        )
    }

    fun updateToken(value: String) {
        _state.value = _state.value.copy(token = value, error = null)
    }

    fun updateAllowedChats(value: String) {
        _state.value = _state.value.copy(allowedChats = value, error = null)
    }

    fun saveAndEnable() {
        val token = _state.value.token.trim()
        if (token.isBlank()) {
            _state.value = _state.value.copy(error = "Укажите токен бота")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null, message = null)
            val info = withContext(Dispatchers.IO) { api.getMe(token) }
            if (info.isFailure) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = "Токен не принят Telegram: ${info.exceptionOrNull()?.message}"
                )
                return@launch
            }
            val chats = parseChats(_state.value.allowedChats)
            settings.saveToken(token)
            settings.saveBotUsername(info.getOrThrow().username)
            settings.saveAllowedChats(chats)
            settings.setEnabled(true)
            runCatching { TelegramBotService.start(context) }
                .onFailure {
                    settings.setEnabled(false)
                    _state.value = _state.value.copy(
                        loading = false,
                        error = "Не удалось запустить сервис: ${it.message}"
                    )
                    return@launch
                }
            delay(500)
            _state.value = _state.value.copy(
                loading = false,
                enabled = true,
                running = TelegramBotService.isRunning,
                botUsername = info.getOrThrow().username,
                message = if (chats.isEmpty()) {
                    "Бот запущен. Напишите ему в Telegram — он покажет ваш chat_id; добавьте его сюда."
                } else {
                    "Бот запущен."
                }
            )
        }
    }

    fun disable() {
        settings.setEnabled(false)
        TelegramBotService.stop(context)
        _state.value = _state.value.copy(
            enabled = false,
            running = false,
            loading = false,
            message = "Бот остановлен"
        )
    }

    fun saveChats() {
        settings.saveAllowedChats(parseChats(_state.value.allowedChats))
        _state.value = _state.value.copy(message = "Allowlist сохранён")
    }

    private fun parseChats(raw: String): Set<Long> =
        raw.split('\n', ',', ';', ' ')
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { it != 0L }
            .toSet()
}
