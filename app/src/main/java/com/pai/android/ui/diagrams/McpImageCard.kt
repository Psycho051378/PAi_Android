package com.pai.android.ui.diagrams

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import java.io.File

/**
 * Показывает изображение, которое MCP-инструмент вернул как content type=image.
 * Путь принимается только из приватного cache приложения.
 */
@Composable
fun McpImageCard(path: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val file = remember(path) { File(path) }
    if (!isSafeMcpImage(context, file)) return
    val imageLoader = remember {
        ImageLoader.Builder(context)
            .components { add(SvgDecoder.Factory()) }
            .build()
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(file)
                .crossfade(true)
                .build(),
            contentDescription = "MCP image",
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
            contentScale = ContentScale.Fit,
            imageLoader = imageLoader
        )
    }
}

private fun isSafeMcpImage(context: android.content.Context, file: File): Boolean {
    if (!file.isFile) return false
    val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
    val roots = listOfNotNull(
        context.cacheDir,
        context.getExternalFilesDir(null)?.resolve("workspace")
    )
    return roots.any { root ->
        val rootPath = runCatching { root.canonicalPath }.getOrNull() ?: return@any false
        canonical.path.startsWith(rootPath + File.separator)
    }
}
