package com.pai.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.data.model.ActionAuditEntity
import com.pai.android.data.model.AuditDecision
import com.pai.android.presentation.settings.AuditLogViewModel
import com.pai.android.ui.theme.PaiAmbientBackground
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Локальный журнал решений по действиям агента: что выполнено автоматически,
 * что пользователь подтвердил, а что отклонил или пропустил по таймауту.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditLogScreen(navController: NavController) {
    val viewModel: AuditLogViewModel = hiltViewModel()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    var showClearConfirm by remember { mutableStateOf(false) }
    val dateFormat = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }

    PaiAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.audit_title)) },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                Icons.Default.ArrowBack,
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showClearConfirm = true },
                            enabled = entries.isNotEmpty()
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = stringResource(R.string.audit_clear)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    )
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AuditFilterChip(
                        label = stringResource(R.string.audit_filter_all),
                        selected = filter == AuditLogViewModel.Filter.ALL,
                        onClick = { viewModel.setFilter(AuditLogViewModel.Filter.ALL) }
                    )
                    AuditFilterChip(
                        label = stringResource(R.string.audit_filter_approved),
                        selected = filter == AuditLogViewModel.Filter.APPROVED,
                        onClick = { viewModel.setFilter(AuditLogViewModel.Filter.APPROVED) }
                    )
                    AuditFilterChip(
                        label = stringResource(R.string.audit_filter_auto),
                        selected = filter == AuditLogViewModel.Filter.AUTO,
                        onClick = { viewModel.setFilter(AuditLogViewModel.Filter.AUTO) }
                    )
                    AuditFilterChip(
                        label = stringResource(R.string.audit_filter_rejected),
                        selected = filter == AuditLogViewModel.Filter.REJECTED,
                        onClick = { viewModel.setFilter(AuditLogViewModel.Filter.REJECTED) }
                    )
                }

                if (entries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(32.dp)
                        ) {
                            Icon(
                                Icons.Default.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Text(
                                text = stringResource(R.string.audit_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(entries, key = { it.id }) { entry ->
                            AuditEntryCard(
                                entry = entry,
                                date = dateFormat.format(entry.createdAt)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.audit_clear)) },
            text = { Text(stringResource(R.string.audit_clear_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clear()
                        showClearConfirm = false
                    }
                ) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun AuditFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) }
    )
}

@Composable
private fun AuditEntryCard(entry: ActionAuditEntity, date: String) {
    val visual = auditVisual(entry.decision)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                visual.icon,
                contentDescription = null,
                tint = visual.tint
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = decisionLabel(entry.decision),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = visual.tint,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = date,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = entry.stepTitle.ifBlank { entry.skill },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Text(
                    text = listOf(
                        entry.taskName.ifBlank { stringResource(R.string.audit_task_chat) },
                        entry.skill
                    ).filter { it.isNotBlank() }.joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (entry.reason.isNotBlank()) {
                    Text(
                        text = entry.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                Text(
                    text = listOf(entry.effect, entry.risk, entry.group)
                        .filter { it.isNotBlank() }
                        .joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
                if (entry.paramsPreview.isNotBlank()) {
                    Text(
                        text = entry.paramsPreview,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

private data class AuditVisual(val icon: ImageVector, val tint: Color)

@Composable
private fun auditVisual(decision: String): AuditVisual {
    val colors = MaterialTheme.colorScheme
    return when (decision) {
        AuditDecision.AUTO_APPROVED_POLICY.name ->
            AuditVisual(Icons.Default.CheckCircle, colors.tertiary)
        AuditDecision.AUTO_APPROVED_GLOBAL.name ->
            AuditVisual(Icons.Default.Bolt, colors.primary)
        AuditDecision.AUTO_APPROVED_SCOPE.name ->
            AuditVisual(Icons.Default.Security, colors.tertiary)
        AuditDecision.APPROVAL_QUEUED.name ->
            AuditVisual(Icons.Default.HourglassEmpty, colors.secondary)
        AuditDecision.USER_APPROVED.name ->
            AuditVisual(Icons.Default.VerifiedUser, colors.tertiary)
        AuditDecision.USER_REJECTED.name ->
            AuditVisual(Icons.Default.Cancel, colors.error)
        AuditDecision.EXPIRED.name ->
            AuditVisual(Icons.Default.Timer, colors.error)
        AuditDecision.BLOCKED.name ->
            AuditVisual(Icons.Default.Lock, colors.error)
        else ->
            AuditVisual(Icons.Default.History, colors.onSurfaceVariant)
    }
}

@Composable
private fun decisionLabel(decision: String): String = when (decision) {
    AuditDecision.AUTO_APPROVED_POLICY.name -> stringResource(R.string.audit_decision_auto_policy)
    AuditDecision.AUTO_APPROVED_GLOBAL.name -> stringResource(R.string.audit_decision_auto_global)
    AuditDecision.AUTO_APPROVED_SCOPE.name -> stringResource(R.string.audit_decision_auto_scope)
    AuditDecision.APPROVAL_QUEUED.name -> stringResource(R.string.audit_decision_queued)
    AuditDecision.USER_APPROVED.name -> stringResource(R.string.audit_decision_user_approved)
    AuditDecision.USER_REJECTED.name -> stringResource(R.string.audit_decision_user_rejected)
    AuditDecision.EXPIRED.name -> stringResource(R.string.audit_decision_expired)
    AuditDecision.BLOCKED.name -> stringResource(R.string.audit_decision_blocked)
    else -> decision
}
