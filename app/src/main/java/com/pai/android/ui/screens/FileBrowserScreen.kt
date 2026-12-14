package com.pai.android.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.pai.android.R
import com.pai.android.data.util.LocalFileResolver
import com.pai.android.presentation.files.FileBrowserViewModel
import com.pai.android.ui.theme.PaiAmbientBackground
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Файловый менеджер рабочей папки агента: документы, аудио, заметки встреч,
 * отчёты и всё, что PAI создал в workspace.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileBrowserScreen(navController: NavController) {
    val viewModel: FileBrowserViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var previewFile by remember { mutableStateOf<File?>(null) }

    PaiAmbientBackground {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.files_title)) },
                    navigationIcon = {
                        IconButton(onClick = { navController.navigateUp() }) {
                            Icon(
                                Icons.Default.ArrowBack,
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = androidx.compose.ui.graphics.Color.Transparent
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.path.isNotBlank()) {
                        TextButton(onClick = viewModel::up) {
                            Text("⬆ " + stringResource(R.string.files_parent))
                        }
                    }
                    Text(
                        text = state.path.ifBlank { stringResource(R.string.files_root) },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }

                when {
                    state.loading -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator() }

                    state.entries.isEmpty() -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.files_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp, end = 16.dp, bottom = 24.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(state.entries, key = { it.path }) { entry ->
                            FileEntryCard(
                                entry = entry,
                                onClick = {
                                    if (entry.isDirectory) {
                                        viewModel.open(entry.path)
                                    } else {
                                        val file = LocalFileResolver.resolve(context, entry.path)
                                        if (file == null) {
                                            Toast.makeText(
                                                context,
                                                context.getString(
                                                    R.string.chat_detail_file_not_found,
                                                    entry.name
                                                ),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else if (isTextPreviewable(file)) {
                                            previewFile = file
                                        } else {
                                            openAgentWorkspaceFile(context, entry.path)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    previewFile?.let { file ->
        FilePreviewDialog(file = file, onDismiss = { previewFile = null })
    }
}

@Composable
private fun FileEntryCard(
    entry: FileBrowserViewModel.Entry,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (entry.isDirectory) Icons.Default.Folder else iconFor(entry.name),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!entry.isDirectory) {
                    Text(
                        text = formatSize(entry.size) + " · " +
                            SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                                .format(Date(entry.lastModified)),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun FilePreviewDialog(file: File, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text = remember(file.absolutePath, file.length(), file.lastModified()) {
        runCatching {
            if (file.length() <= MAX_PREVIEW_BYTES) file.readText(Charsets.UTF_8) else null
        }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = file.name,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            if (text != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(
                            text = if (text.length > MAX_PREVIEW_CHARS) {
                                text.take(MAX_PREVIEW_CHARS) + "\n\n…"
                            } else {
                                text
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                Text(stringResource(R.string.files_preview_unavailable))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.files_close))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    openAgentWorkspaceFile(context, file.absolutePath)
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.files_open_external))
            }
        }
    )
}

private fun isTextPreviewable(file: File): Boolean {
    val ext = file.extension.lowercase()
    return ext in TEXT_EXTENSIONS && file.length() <= MAX_PREVIEW_BYTES
}

private fun iconFor(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
    "m4a", "mp3", "wav", "ogg", "aac", "flac", "opus" -> Icons.Default.AudioFile
    "png", "jpg", "jpeg", "gif", "webp" -> Icons.Default.Image
    "md", "txt", "pdf", "docx", "xlsx", "pptx", "csv", "json", "html" -> Icons.Default.Description
    else -> Icons.Default.InsertDriveFile
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
    else -> String.format(Locale.ROOT, "%.1f МБ", bytes / 1024.0 / 1024.0)
}

private const val MAX_PREVIEW_BYTES = 2L * 1024 * 1024
private const val MAX_PREVIEW_CHARS = 120_000

private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "json", "xml", "csv", "log", "py", "js", "ts", "kt", "java",
    "html", "htm", "css", "yml", "yaml", "ini", "toml", "sql"
)
