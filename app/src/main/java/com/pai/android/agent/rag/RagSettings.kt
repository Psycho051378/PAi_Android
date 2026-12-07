package com.pai.android.agent.rag

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Настройки локального RAG. Автопоиск включён по умолчанию: если запрос
 * содержит термины из проиндексированных документов, найденные фрагменты
 * добавляются в контекст ответа.
 */
@Singleton
class RagSettings @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        private const val PREFS = "rag_prefs"
        private const val KEY_AUTO_CONTEXT = "auto_context"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var autoContextEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CONTEXT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_CONTEXT, value).apply()
        }
}
