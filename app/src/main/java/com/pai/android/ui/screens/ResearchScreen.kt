package com.pai.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.agent.research.ResearchSession
import com.pai.android.agent.research.ResearchStatus
import com.pai.android.agent.research.ResearchSummary
import com.pai.android.agent.research.ResearchReportStyle
import com.pai.android.presentation.research.ResearchUiState
import com.pai.android.presentation.research.ResearchViewModel
import com.pai.android.ui.theme.PaiAmbientBackground
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResearchScreen(navController: NavController) {
    val viewModel: ResearchViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val details by viewModel.details.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var startOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ResearchSummary?>(null) }
    var reviseId by remember { mutableStateOf<String?>(null) }
    val dateFormat = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }

    LaunchedEffect(state.error) {
        state.error?.let { snackbarHostState.showSnackbar(it) }
    }

    PaiAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.research_title)) },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                Icons.Default.ArrowBack,
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::refresh) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.mcp_refresh)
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.research_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
                item {
                    Button(
                        onClick = { startOpen = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.research_new))
                    }
                }
                if (state.sessions.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.research_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(state.sessions, key = { it.id }) { session ->
                        ResearchSessionCard(
                            session = session,
                            dateFormat = dateFormat,
                            onOpenDetails = { viewModel.openDetails(session.id) },
                            onOpenReport = { path -> openAgentWorkspaceFile(context, path) },
                            onCancel = { viewModel.cancel(session.id) },
                            onRetry = { viewModel.retry(session.id) },
                            onRevise = { reviseId = session.id },
                            onDelete = { deleteTarget = session }
                        )
                    }
                }
            }
        }
    }

    if (startOpen) {
        StartResearchDialog(
            onDismiss = { startOpen = false },
            onStart = { question, depth, formats, includeLocalRag, style ->
                viewModel.start(question, depth, formats, includeLocalRag, style)
                startOpen = false
            }
        )
    }

    deleteTarget?.let { session ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.research_delete_title)) },
            text = {
                Text(
                    stringResource(R.string.research_delete_confirm) + "\n\n" +
                        session.question.take(300)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(session.id)
                        deleteTarget = null
                    }
                ) {
                    Text(
                        stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    details?.let { session ->
        ResearchDetailsDialog(
            session = session,
            onDismiss = viewModel::closeDetails,
            onOpenReport = { path -> openAgentWorkspaceFile(context, path) },
            onRevise = { reviseId = session.id },
            onRestyle = { style -> viewModel.restyle(session.id, style) },
            onExportZip = {
                viewModel.exportZip(session.id) { path ->
                    openAgentWorkspaceFile(context, path)
                }
            }
        )
    }

    reviseId?.let { id ->
        ReviseResearchDialog(
            onDismiss = { reviseId = null },
            onStart = { instructions ->
                viewModel.revise(id, instructions)
                viewModel.closeDetails()
                reviseId = null
            }
        )
    }
}

@Composable
private fun ResearchSessionCard(
    session: ResearchSummary,
    dateFormat: SimpleDateFormat,
    onOpenDetails: () -> Unit,
    onOpenReport: (String) -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRevise: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetails),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Science,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = session.question,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${statusLabel(session.status)} · " +
                            "${dateFormat.format(Date(session.updatedAt))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = stringResource(R.string.research_delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (session.status == ResearchStatus.RUNNING ||
                session.status == ResearchStatus.QUEUED
            ) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { session.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.research_stage_label, session.stage) +
                        if (session.message.isNotBlank()) " · ${session.message}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "${stringResource(R.string.research_sources)}: ${session.sourceCount} · " +
                    "${stringResource(R.string.research_evidence)}: ${session.evidenceCount}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            session.error?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (session.reports.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    session.reports.entries.sortedBy { it.key }.take(4).forEach { (format, path) ->
                        OutlinedButton(onClick = { onOpenReport(path) }) {
                            Text(format.uppercase())
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (session.status == ResearchStatus.RUNNING ||
                    session.status == ResearchStatus.QUEUED
                ) {
                    TextButton(onClick = onCancel) {
                        Text(stringResource(R.string.research_cancel))
                    }
                }
                if (session.status == ResearchStatus.FAILED ||
                    session.status == ResearchStatus.CANCELLED
                ) {
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.research_retry))
                    }
                }
                if (session.status == ResearchStatus.COMPLETED) {
                    TextButton(onClick = onRevise) {
                        Text(stringResource(R.string.research_revise))
                    }
                }
                TextButton(onClick = onOpenDetails) {
                    Text(stringResource(R.string.research_open_report))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartResearchDialog(
    onDismiss: () -> Unit,
    onStart: (String, String, List<String>, Boolean, String) -> Unit
) {
    var question by remember { mutableStateOf("") }
    var depth by remember { mutableStateOf("standard") }
    var formats by remember { mutableStateOf(setOf("md", "html", "docx")) }
    var includeLocalRag by remember { mutableStateOf(false) }
    var style by remember { mutableStateOf(ResearchReportStyle.EDITORIAL) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.research_new)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    label = { Text(stringResource(R.string.research_question)) },
                    placeholder = { Text(stringResource(R.string.research_question_hint)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.research_depth),
                    style = MaterialTheme.typography.labelLarge
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    listOf(
                        "quick" to R.string.research_depth_quick,
                        "standard" to R.string.research_depth_standard,
                        "deep" to R.string.research_depth_deep
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = depth == value,
                            onClick = { depth = value },
                            label = { Text(stringResource(label)) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.research_formats),
                    style = MaterialTheme.typography.labelLarge
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    listOf("md", "html", "docx", "pptx", "pdf", "xlsx").forEach { format ->
                        FilterChip(
                            selected = format in formats,
                            onClick = {
                                formats = if (format in formats) formats - format
                                else formats + format
                            },
                            label = { Text(format.uppercase()) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.research_style),
                    style = MaterialTheme.typography.labelLarge
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    listOf(
                        ResearchReportStyle.EDITORIAL to R.string.research_style_editorial,
                        ResearchReportStyle.DASHBOARD to R.string.research_style_dashboard,
                        ResearchReportStyle.BRIEF to R.string.research_style_brief,
                        ResearchReportStyle.ACADEMIC to R.string.research_style_academic
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = style == value,
                            onClick = { style = value },
                            label = { Text(stringResource(label)) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = includeLocalRag,
                        onCheckedChange = { includeLocalRag = it }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.research_include_local),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = stringResource(R.string.research_include_local_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onStart(question, depth, formats.toList(), includeLocalRag, style)
                },
                enabled = question.isNotBlank() && formats.isNotEmpty()
            ) {
                Text(stringResource(R.string.research_start))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviseResearchDialog(
    onDismiss: () -> Unit,
    onStart: (String) -> Unit
) {
    var instructions by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.research_revise_title)) },
        text = {
            OutlinedTextField(
                value = instructions,
                onValueChange = { instructions = it },
                label = { Text(stringResource(R.string.research_revise_label)) },
                placeholder = { Text(stringResource(R.string.research_revise_hint)) },
                minLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onStart(instructions) },
                enabled = instructions.isNotBlank()
            ) {
                Text(stringResource(R.string.research_revise_start))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResearchDetailsDialog(
    session: ResearchSession,
    onDismiss: () -> Unit,
    onOpenReport: (String) -> Unit,
    onRevise: () -> Unit,
    onRestyle: (String) -> Unit,
    onExportZip: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.research_details_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                val historyDateFormat = remember {
                    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                }
                Text(
                    text = session.brief.question,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${statusLabel(session.status)} · " +
                        depthLabel(session.brief.depth) + " · " + session.stage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (session.status == ResearchStatus.RUNNING) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { session.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                session.error?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        text = "${stringResource(R.string.research_sources)}: ${session.sources.size}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${stringResource(R.string.research_evidence)}: ${session.evidence.size}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (session.report != null && session.status == ResearchStatus.COMPLETED) {
                    val currentStyle = ResearchReportStyle.normalize(session.brief.reportStyle)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.research_style),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        listOf(
                            ResearchReportStyle.EDITORIAL to R.string.research_style_editorial,
                            ResearchReportStyle.DASHBOARD to R.string.research_style_dashboard,
                            ResearchReportStyle.BRIEF to R.string.research_style_brief,
                            ResearchReportStyle.ACADEMIC to R.string.research_style_academic
                        ).forEach { (value, label) ->
                            FilterChip(
                                selected = currentStyle == value,
                                onClick = { onRestyle(value) },
                                label = { Text(stringResource(label)) }
                            )
                        }
                    }
                }

                if (session.sources.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.research_sources),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    val sourceDateFormat = remember {
                        SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
                    }
                    session.sources.take(12).forEachIndexed { index, source ->
                        Row(modifier = Modifier.padding(top = 10.dp)) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = source.title.ifBlank { source.site },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = source.site.ifBlank { stringResource(R.string.research_source_fallback) } + " · " +
                                        sourceDateFormat.format(Date(source.fetchedAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (source.url.startsWith("http")) {
                                    Text(
                                        text = source.url,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    if (session.sources.size > 12) {
                        Text(
                            text = "+${session.sources.size - 12}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                if (session.reports.isEmpty()) {
                    Text(
                        text = stringResource(R.string.research_no_reports),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = stringResource(R.string.research_reports),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    session.reports.entries.sortedBy { it.key }.forEach { (format, path) ->
                        OutlinedButton(
                            onClick = { onOpenReport(path) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                        ) {
                            Text(
                                text = "${format.uppercase()} · " +
                                    path.substringAfterLast('/'),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                if (session.reports.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onExportZip,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.research_export_zip),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                val revisions = session.revisions.orEmpty()
                    .sortedByDescending { it.version }
                if (revisions.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.research_revisions),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    revisions.take(4).forEach { revision ->
                        val path = revision.reports["html"]
                            ?: revision.reports["md"]
                            ?: revision.reports.values.firstOrNull()
                        Column(modifier = Modifier.padding(top = 10.dp)) {
                            Text(
                                text = stringResource(
                                    R.string.research_revision_version,
                                    revision.version
                                ) + " · " +
                                    historyDateFormat.format(Date(revision.createdAt)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (revision.instructions.isNotBlank()) {
                                Text(
                                    text = revision.instructions,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (path != null) {
                                val format = revision.reports.entries
                                    .firstOrNull { it.value == path }
                                    ?.key
                                    ?.uppercase()
                                    .orEmpty()
                                OutlinedButton(
                                    onClick = { onOpenReport(path) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp)
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.research_revision_version,
                                            revision.version
                                        ) + if (format.isBlank()) "" else " · $format",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (session.status == ResearchStatus.COMPLETED) {
                    TextButton(onClick = onRevise) {
                        Text(stringResource(R.string.research_revise))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.research_close))
                }
            }
        }
    )
}

@Composable
private fun depthLabel(depth: String): String = when (depth.lowercase()) {
    "quick" -> stringResource(R.string.research_depth_quick)
    "deep" -> stringResource(R.string.research_depth_deep)
    else -> stringResource(R.string.research_depth_standard)
}

@Composable
private fun statusLabel(status: String): String = when (status) {
    ResearchStatus.QUEUED -> stringResource(R.string.research_status_queued)
    ResearchStatus.RUNNING -> stringResource(R.string.research_status_running)
    ResearchStatus.COMPLETED -> stringResource(R.string.research_status_completed)
    ResearchStatus.FAILED -> stringResource(R.string.research_status_failed)
    ResearchStatus.CANCELLED -> stringResource(R.string.research_status_cancelled)
    else -> status
}
