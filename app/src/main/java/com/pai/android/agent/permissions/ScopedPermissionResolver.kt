package com.pai.android.agent.permissions

import com.pai.android.data.repository.SmartHomeRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScopedPermissionResolver @Inject constructor(
    private val store: ScopedPermissionStore,
    private val smartHomeRepository: SmartHomeRepository
) {

    private data class HomeCache(
        val at: Long,
        val groups: List<String>,
        val devices: List<String>
    )

    @Volatile
    private var homeCache: HomeCache? = null

    suspend fun decide(
        skill: String,
        params: Map<String, Any>,
        scheduledTaskId: String? = null
    ): PermissionDecision? = PermissionEvaluator.evaluate(
        rules = store.activeRules(),
        request = PermissionRequest(skill, enrichHome(skill, params), scheduledTaskId)
    )

    suspend fun suggest(
        skill: String,
        params: Map<String, Any>,
        scheduledTaskId: String? = null
    ): PermissionSuggestion? = PermissionEvaluator.suggest(
        PermissionRequest(skill, enrichHome(skill, params), scheduledTaskId)
    )

    fun rules(): List<PermissionRule> = store.rules()

    /**
     * Планировщик часто передаёт только `query`, а не `group`/`device_name`.
     * Подмешиваем известные комнаты и устройства, чтобы правило `room:living`
     * действительно применялось к фразе «выключи свет в гостиной».
     */
    private suspend fun enrichHome(
        skill: String,
        params: Map<String, Any>
    ): Map<String, Any> {
        if (skill.trim().lowercase().removePrefix("tool_") != "home") return params
        if (params.containsKey("group") || params.containsKey("device_name") ||
            params.containsKey("device") || params.containsKey("room")
        ) {
            return params
        }
        val query = params["query"]?.toString()?.trim().orEmpty()
        if (query.isBlank()) return params
        val cache = loadHomeCache()
        val group = cache.groups.firstOrNull { containsStem(query, it) }
        val device = cache.devices.firstOrNull { containsStem(query, it) }
        if (group == null && device == null) return params
        return params + buildMap {
            group?.let { put("group", it) }
            device?.let { put("device_name", it) }
        }
    }

    private suspend fun loadHomeCache(): HomeCache {
        val cached = homeCache
        val now = System.currentTimeMillis()
        if (cached != null && now - cached.at < 15_000L) return cached
        val groups = mutableSetOf<String>()
        val devices = mutableSetOf<String>()
        runCatching {
            for (network in smartHomeRepository.getAllNetworks()) {
                for (device in smartHomeRepository.getDevices(network.id)) {
                    smartHomeRepository.deviceGroup(device)
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?.let(groups::add)
                    val name = device.displayName.ifBlank { device.hostname }.trim()
                    if (name.isNotBlank()) devices += name
                }
            }
        }
        val next = HomeCache(now, groups.toList(), devices.toList())
        homeCache = next
        return next
    }

    private fun containsStem(query: String, name: String): Boolean {
        val q = query.lowercase()
        val n = name.lowercase()
        if (n.isBlank()) return false
        if (q.contains(n)) return true
        if (n.length < 4) return false
        val stem = n.take((n.length - 2).coerceAtLeast(4))
        return stem.length >= 4 && q.contains(stem)
    }
}
