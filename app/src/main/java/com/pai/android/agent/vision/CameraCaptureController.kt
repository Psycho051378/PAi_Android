package com.pai.android.agent.vision

import kotlinx.coroutines.CompletableDeferred

/**
 * Ожидание одного снимка из CameraCaptureActivity.
 * Навык начинает запрос, Activity завершает его путём к файлу или ошибкой.
 */
object CameraCaptureController {

    data class Outcome(
        val path: String? = null,
        val error: String? = null
    )

    private val lock = Any()
    private var pending: CompletableDeferred<Outcome>? = null

    fun begin(): CompletableDeferred<Outcome> {
        synchronized(lock) {
            pending?.complete(Outcome(error = "Предыдущий запрос камеры отменён"))
            val deferred = CompletableDeferred<Outcome>()
            pending = deferred
            return deferred
        }
    }

    fun complete(path: String) {
        synchronized(lock) {
            pending?.complete(Outcome(path = path))
            pending = null
        }
    }

    fun fail(message: String) {
        synchronized(lock) {
            pending?.complete(Outcome(error = message))
            pending = null
        }
    }

    fun cancelPending(message: String = "Съёмка отменена") {
        fail(message)
    }
}
