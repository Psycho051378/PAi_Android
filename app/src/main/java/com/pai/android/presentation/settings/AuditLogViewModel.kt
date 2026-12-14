package com.pai.android.presentation.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pai.android.data.model.ActionAuditEntity
import com.pai.android.data.model.AuditDecision
import com.pai.android.data.repository.ActionAuditRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AuditLogViewModel @Inject constructor(
    private val repository: ActionAuditRepository
) : ViewModel() {

    enum class Filter { ALL, AUTO, APPROVED, REJECTED }

    private val _filter = MutableStateFlow(Filter.ALL)
    val filter: StateFlow<Filter> = _filter.asStateFlow()

    val entries: StateFlow<List<ActionAuditEntity>> =
        combine(repository.observeRecent(300), _filter) { items, filter ->
            when (filter) {
                Filter.ALL -> items
                Filter.AUTO -> items.filter {
                    it.decision == AuditDecision.AUTO_APPROVED_POLICY.name ||
                        it.decision == AuditDecision.AUTO_APPROVED_GLOBAL.name ||
                        it.decision == AuditDecision.AUTO_APPROVED_SCOPE.name
                }
                Filter.APPROVED -> items.filter {
                    it.decision == AuditDecision.USER_APPROVED.name
                }
                Filter.REJECTED -> items.filter {
                    it.decision in setOf(
                        AuditDecision.USER_REJECTED.name,
                        AuditDecision.EXPIRED.name,
                        AuditDecision.BLOCKED.name
                    )
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    fun setFilter(filter: Filter) {
        _filter.value = filter
    }

    fun clear() {
        viewModelScope.launch { repository.clear() }
    }
}
