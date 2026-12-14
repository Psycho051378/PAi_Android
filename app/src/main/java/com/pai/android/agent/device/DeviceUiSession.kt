package com.pai.android.agent.device

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Одна активная сессия управления экраном.
 *
 * Пользователь подтверждает первое действие на экране; в рамках той же задачи
 * следующие действия не спрашивают подтверждение повторно. Пока сессия жива,
 * поверх экрана виден индикатор с кнопкой «Стоп», а задача может быть
 * остановлена из любого приложения.
 *
 * Сессия живёт только в памяти процесса: после перезапуска приложения
 * подтверждение не восстанавливается.
 */
@Singleton
class DeviceUiSession @Inject constructor() {

    data class Active(
        val taskId: String,
        val startedAt: Long
    )

    private val _active = MutableStateFlow<Active?>(null)
    val active: StateFlow<Active?> = _active.asStateFlow()

    @Volatile
    private var stopHandler: (() -> Unit)? = null

    /**
     * Начинает сессию для задачи. Возвращает false, если экраном уже
     * управляет другая задача: два агента не должны драться за один экран.
     */
    @Synchronized
    fun start(taskId: String, onStop: () -> Unit): Boolean {
        val current = _active.value
        if (current != null && current.taskId != taskId) return false
        stopHandler = onStop
        if (current == null) {
            _active.value = Active(
                taskId = taskId,
                startedAt = System.currentTimeMillis()
            )
        }
        return true
    }

    fun isActiveFor(taskId: String): Boolean = _active.value?.taskId == taskId

    /** Свободен ли экран для этой задачи (или уже принадлежит ей). */
    fun canStart(taskId: String): Boolean {
        val current = _active.value ?: return true
        return current.taskId == taskId
    }

    /** Завершает сессию, только если она принадлежит этой задаче. */
    @Synchronized
    fun end(taskId: String) {
        if (_active.value?.taskId != taskId) return
        _active.value = null
        stopHandler = null
    }

    /** Кнопка «Стоп» в индикаторе. Возвращает false, если останавливать нечего. */
    fun requestStop(): Boolean {
        val handler = stopHandler ?: return false
        handler()
        return true
    }
}
