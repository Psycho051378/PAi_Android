package com.pai.android.agent.automation

import android.content.Context
import android.location.Location
import com.pai.android.data.repository.GeoTaskRepository
import com.pai.android.data.service.LocationService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Проверяет активные гео-задачи и превращает пересечение границы в событие
 * automation с trigger=geofence.
 *
 * Состояние «внутри/снаружи» хранится между запусками, поэтому enter/exit
 * не повторяются при каждом фоновом пробуждении. Первое наблюдение только
 * запоминает состояние: правило, созданное внутри зоны, не срабатывает
 * задним числом.
 */
@Singleton
class GeofenceMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val geoTaskRepository: GeoTaskRepository,
    private val locationService: LocationService,
    private val automationEngine: AutomationEngine
) {

    data class CheckResult(
        val available: Boolean,
        val evaluated: Int = 0,
        val entered: Int = 0,
        val exited: Int = 0,
        val error: String? = null
    )

    private val prefs = context.getSharedPreferences("geofence_state", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    suspend fun checkOnce(): CheckResult = mutex.withLock {
        val location = runCatching {
            locationService.getCachedLocation() ?: locationService.getCurrentLocation()
        }.getOrNull() ?: return CheckResult(available = false)
        if (location.latitude == 0.0 && location.longitude == 0.0) {
            return CheckResult(available = false)
        }

        val tasks = runCatching { geoTaskRepository.getActive() }
            .getOrElse { return CheckResult(available = true, error = it.message) }
        var entered = 0
        var exited = 0
        val activeIds = tasks.map { it.id }.toSet()
        val current = Location("geofence").apply {
            latitude = location.latitude
            longitude = location.longitude
        }

        for (task in tasks) {
            val target = Location("geofence-task").apply {
                latitude = task.latitude
                longitude = task.longitude
            }
            val distance = current.distanceTo(target)
            val inside = distance <= task.radiusMeters.coerceAtLeast(1)
            val key = keyFor(task.id)
            val previous = if (prefs.contains(key)) prefs.getBoolean(key, false) else null
            val transition = GeofenceTransition.transition(previous, inside)
            prefs.edit().putBoolean(key, inside).apply()
            if (transition == null) continue
            if (transition == GeofenceTransition.ENTER) entered++ else exited++
            val address = task.address.orEmpty().ifBlank { task.label }
            automationEngine.onEvent(
                trigger = AutomationRule.TRIGGER_GEOFENCE,
                source = task.label,
                text = "$transition · $address · ${distance.toInt()} м"
            )
        }

        // Удаляем состояние зон, которых больше нет среди активных задач.
        prefs.all.keys
            .filter { it.startsWith(PREFIX) && it.removePrefix(PREFIX) !in activeIds }
            .forEach { prefs.edit().remove(it).apply() }

        return CheckResult(
            available = true,
            evaluated = tasks.size,
            entered = entered,
            exited = exited
        )
    }

    private fun keyFor(taskId: String): String = "$PREFIX$taskId"

    companion object {
        private const val PREFIX = "inside_"
    }
}

/** Чистая логика перехода, покрытая unit-тестами. */
object GeofenceTransition {
    const val ENTER = "enter"
    const val EXIT = "exit"

    fun transition(wasInside: Boolean?, isInside: Boolean): String? = when {
        wasInside == null -> null
        wasInside == isInside -> null
        isInside -> ENTER
        else -> EXIT
    }
}
