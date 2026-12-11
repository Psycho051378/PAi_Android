package com.pai.android.data.util

import android.content.Context
import java.io.File

/**
 * Находит локальный файл по абсолютному или workspace-относительному пути.
 *
 * Ответы навыков часто содержат абсолютный путь
 * (/storage/emulated/0/Android/data/.../workspace/audio/x.m4a), а старый
 * код искал только filesDir/workspace/<path> и получал null → размер 0.
 */
object LocalFileResolver {

    fun resolve(context: Context, path: String?): File? {
        if (path.isNullOrBlank()) return null
        val raw = path.removePrefix("file://").trim()
        if (raw.isBlank()) return null
        val candidates = buildList {
            val direct = File(raw)
            if (direct.isAbsolute) add(direct)
            val roots = buildList {
                add(context.filesDir)
                context.cacheDir?.let { add(it) }
                context.getExternalFilesDir(null)?.let { add(it) }
            }.filterNotNull()
            roots.forEach { root ->
                add(File(root, raw))
                add(File(File(root, "workspace"), raw))
            }
        }
        return candidates.firstOrNull { it.isFile }
    }

    fun size(context: Context, path: String?, fallback: Long = 0L): Long =
        resolve(context, path)?.length() ?: fallback
}
