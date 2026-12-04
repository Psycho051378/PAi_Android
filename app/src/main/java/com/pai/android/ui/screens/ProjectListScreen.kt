package com.pai.android.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.presentation.project.ProjectGroup
import com.pai.android.presentation.project.ProjectSort
import com.pai.android.presentation.project.ProjectStatusFilter
import com.pai.android.presentation.project.ProjectSummary
import com.pai.android.ui.theme.PaiAmbientBackground
import com.pai.android.ui.theme.PaiCard
import com.pai.android.ui.theme.PaiChipRow
import com.pai.android.ui.theme.PaiFilterChip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectListScreen(
    navController: NavController,
    viewModel: com.pai.android.presentation.project.ProjectListViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    var deleteTarget by remember { mutableStateOf<ProjectSummary?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showGroupMenu by remember { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }

    PaiAmbientBackground {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.projects_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showFilterMenu = true }) {
                            Icon(
                                Icons.Default.FilterList,
                                contentDescription = stringResource(R.string.projects_filter)
                            )
                        }
                        DropdownMenu(
                            expanded = showFilterMenu,
                            onDismissRequest = { showFilterMenu = false }
                        ) {
                            StatusFilterItem(
                                label = stringResource(R.string.projects_filter_all),
                                selected = state.statusFilter == ProjectStatusFilter.ALL
                            ) {
                                viewModel.setStatusFilter(ProjectStatusFilter.ALL)
                                showFilterMenu = false
                            }
                            StatusFilterItem(
                                label = stringResource(R.string.projects_filter_accepted),
                                selected = state.statusFilter == ProjectStatusFilter.ACCEPTED
                            ) {
                                viewModel.setStatusFilter(ProjectStatusFilter.ACCEPTED)
                                showFilterMenu = false
                            }
                            StatusFilterItem(
                                label = stringResource(R.string.projects_filter_review),
                                selected = state.statusFilter == ProjectStatusFilter.REVIEW
                            ) {
                                viewModel.setStatusFilter(ProjectStatusFilter.REVIEW)
                                showFilterMenu = false
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { showSortMenu = true }) {
                            Icon(Icons.Default.Sort, contentDescription = stringResource(R.string.projects_sort))
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            SortItem(stringResource(R.string.projects_sort_updated), state.sort == ProjectSort.UPDATED) {
                                viewModel.setSort(ProjectSort.UPDATED)
                                showSortMenu = false
                            }
                            SortItem(stringResource(R.string.projects_sort_name), state.sort == ProjectSort.NAME) {
                                viewModel.setSort(ProjectSort.NAME)
                                showSortMenu = false
                            }
                            SortItem(stringResource(R.string.projects_sort_stack), state.sort == ProjectSort.STACK) {
                                viewModel.setSort(ProjectSort.STACK)
                                showSortMenu = false
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { showGroupMenu = true }) {
                            Icon(Icons.Default.ViewList, contentDescription = stringResource(R.string.projects_group))
                        }
                        DropdownMenu(
                            expanded = showGroupMenu,
                            onDismissRequest = { showGroupMenu = false }
                        ) {
                            SortItem(stringResource(R.string.projects_group_none), state.group == ProjectGroup.NONE) {
                                viewModel.setGroup(ProjectGroup.NONE)
                                showGroupMenu = false
                            }
                            SortItem(stringResource(R.string.projects_group_stack), state.group == ProjectGroup.STACK) {
                                viewModel.setGroup(ProjectGroup.STACK)
                                showGroupMenu = false
                            }
                            SortItem(stringResource(R.string.projects_group_status), state.group == ProjectGroup.STATUS) {
                                viewModel.setGroup(ProjectGroup.STATUS)
                                showGroupMenu = false
                            }
                        }
                    }
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.projects_refresh))
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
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
                .navigationBarsPadding()
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.projects_search)) }
            )
            PaiChipRow(contentPadding = PaddingValues(horizontal = 16.dp)) {
                PaiFilterChip(
                    selected = state.statusFilter == ProjectStatusFilter.ALL,
                    label = stringResource(R.string.projects_filter_all),
                    onClick = { viewModel.setStatusFilter(ProjectStatusFilter.ALL) }
                )
                PaiFilterChip(
                    selected = state.statusFilter == ProjectStatusFilter.ACCEPTED,
                    label = stringResource(R.string.projects_filter_accepted),
                    onClick = { viewModel.setStatusFilter(ProjectStatusFilter.ACCEPTED) }
                )
                PaiFilterChip(
                    selected = state.statusFilter == ProjectStatusFilter.REVIEW,
                    label = stringResource(R.string.projects_filter_review),
                    onClick = { viewModel.setStatusFilter(ProjectStatusFilter.REVIEW) }
                )
            }

            when {
                state.loading -> Box(modifier = Modifier.fillMaxSize()) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                state.projects.isEmpty() -> EmptyProjects(stringResource(R.string.projects_empty))
                state.visibleProjects.isEmpty() -> EmptyProjects(stringResource(R.string.projects_no_matches))
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for ((title, projects) in state.groupedProjects) {
                        if (title.isNotBlank()) {
                            item(key = "header-$title") {
                                Text(
                                    text = title,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                        items(projects, key = { it.directory }) { project ->
                            ProjectCard(
                                project = project,
                                active = state.activePath == project.directory,
                                onMakeActive = { viewModel.makeActive(project) },
                                onDelete = { deleteTarget = project }
                            )
                        }
                    }
                }
            }
            state.error?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
        }
    }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.projects_delete)) },
            text = { Text(stringResource(R.string.projects_delete_confirm, target.goal)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteProject(target)
                        deleteTarget = null
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun EmptyProjects(text: String) {
    Box(modifier = Modifier.fillMaxSize()) {
        Text(
            text = text,
            modifier = Modifier.align(Alignment.Center),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 18.sp
        )
    }
}

@Composable
private fun ProjectCard(
    project: ProjectSummary,
    active: Boolean,
    onMakeActive: () -> Unit,
    onDelete: () -> Unit
) {
    PaiCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (active) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = project.goal,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                if (active) {
                    AssistChip(
                        onClick = {},
                        label = { Text(stringResource(R.string.projects_active), fontSize = 11.sp) },
                        colors = AssistChipDefaults.assistChipColors(
                            labelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
            val verificationSuffix = if (project.accepted) {
                " · " + stringResource(
                    if (project.runtimeVerified) {
                        R.string.projects_runtime_verified
                    } else {
                        R.string.projects_static_only
                    }
                )
            } else {
                ""
            }
            Text(
                text = buildString {
                    append(project.stack.ifBlank { "stack: auto" })
                    append(" · ")
                    append(project.status)
                    append(if (project.accepted) " · accepted" else " · review")
                    append(verificationSuffix)
                },
                fontSize = 12.sp,
                color = if (project.accepted) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.secondary
                }
            )
            Text(
                text = stringResource(R.string.projects_path) + " " + project.directory,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (project.files.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.projects_files) + " " +
                        project.files.joinToString(", "),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!project.accepted && project.issues.isNotEmpty()) {
                Text(
                    text = project.issues.joinToString("\n"),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onMakeActive, enabled = !active) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                    Text(stringResource(R.string.projects_continue))
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.projects_delete),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterChip(selected: Boolean, label: String, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        colors = if (selected) {
            AssistChipDefaults.assistChipColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            )
        } else {
            AssistChipDefaults.assistChipColors()
        }
    )
}

@Composable
private fun StatusFilterItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(if (selected) "✓ $label" else label) },
        onClick = onClick
    )
}

@Composable
private fun SortItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(if (selected) "✓ $label" else label) },
        onClick = onClick
    )
}
