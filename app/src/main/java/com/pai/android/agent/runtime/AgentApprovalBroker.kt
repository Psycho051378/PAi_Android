package com.pai.android.agent.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Мост между рантаймом и UI для подтверждения опасных шагов.
 * Рантайм suspends до ответа пользователя; таймаут = отказ.
 */
@Singleton
class AgentApprovalBroker @Inject constructor() {

    private val _pending = MutableStateFlow<ApprovalRequest?>(null)
    val pending: StateFlow<ApprovalRequest?> = _pending

    private val gates = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    suspend fun awaitApproval(
        request: ApprovalRequest,
        timeoutMs: Long = 5 * 60_000L
    ): Boolean {
        val gate = CompletableDeferred<Boolean>()
        gates[request.id] = gate
        _pending.value = request
        return try {
            withTimeoutOrNull(timeoutMs) { gate.await() } ?: false
        } finally {
            gates.remove(request.id)
            if (_pending.value?.id == request.id) {
                _pending.value = null
            }
        }
    }

    fun approve(requestId: String): Boolean {
        val gate = gates[requestId] ?: return false
        gate.complete(true)
        return true
    }

    fun reject(requestId: String): Boolean {
        val gate = gates[requestId] ?: return false
        gate.complete(false)
        return true
    }

    fun cancelAll() {
        gates.values.forEach { it.complete(false) }
        gates.clear()
        _pending.value = null
    }
}
