package com.pai.android.agent

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Обратная связь по проактивным подсказкам.
 *
 * Хранит счётчик полезности по категориям, замьюченные категории и snooze.
 * Сами правила остаются детерминированными; меняется только приоритет и
 * фильтрация, поэтому «полезно» не ломает guardrails.
 */
@Singleton
class ProactiveFeedbackStore @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        private const val PREFS = "proactive_prefs"
        private const val KEY_MUTED = "muted_categories"
        private const val KEY_SNOOZE = "snooze_until"
        private const val KEY_SCORE_PREFIX = "category_score_"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun categoryScore(category: String): Int =
        prefs.getInt(KEY_SCORE_PREFIX + category, 0)

    fun isMuted(category: String): Boolean =
        prefs.getStringSet(KEY_MUTED, emptySet()).orEmpty().contains(category)

    fun mutedCategories(): Set<String> =
        prefs.getStringSet(KEY_MUTED, emptySet()).orEmpty().toSet()

    fun snoozeUntil(): Long = prefs.getLong(KEY_SNOOZE, 0L)

    fun markUseful(category: String) {
        val current = categoryScore(category)
        prefs.edit().putInt(KEY_SCORE_PREFIX + category, (current + 1).coerceAtMost(10)).apply()
    }

    fun snooze(minutes: Int = 60) {
        prefs.edit()
            .putLong(KEY_SNOOZE, System.currentTimeMillis() + minutes.coerceAtLeast(1) * 60_000L)
            .apply()
    }

    fun mute(category: String) {
        val current = mutedCategories().toMutableSet()
        current.add(category)
        prefs.edit().putStringSet(KEY_MUTED, current).apply()
    }

    fun clearAll() {
        prefs.edit()
            .remove(KEY_MUTED)
            .remove(KEY_SNOOZE)
            .apply()
    }
}

/** Чистые правила, которые можно проверить без Android. */
object ProactiveFeedbackPolicy {

    fun adjustedPriority(base: Int, categoryScore: Int): Int =
        (base + categoryScore * 5).coerceIn(0, 100)

    fun isSuppressed(
        category: String,
        mutedCategories: Set<String>,
        snoozeUntil: Long,
        now: Long
    ): Boolean = category in mutedCategories || now < snoozeUntil
}
