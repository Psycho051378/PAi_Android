package com.pai.android.agent

import java.util.Locale

/**
 * Сопоставление названия приложения без списка готовых фраз.
 *
 * Сравнивает нормализованные подписи, пакеты и транслитерацию. Это локальный
 * предфильтр: если совпадения нет, навык может один раз спросить модель, как
 * называется приложение, и повторить поиск.
 */
object AppMatcher {

    private val nonWord = Regex("[^\\p{L}\\p{N}.]+")

    fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace('ё', 'е')
        .replace(nonWord, " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun transliterate(text: String): String {
        val map = mapOf(
            'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d",
            'е' to "e", 'ё' to "e", 'ж' to "zh", 'з' to "z", 'и' to "i",
            'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n",
            'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t",
            'у' to "u", 'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch",
            'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "",
            'э' to "e", 'ю' to "yu", 'я' to "ya"
        )
        return buildString {
            text.lowercase(Locale.ROOT).forEach { char ->
                append(map[char] ?: char)
            }
        }
    }

    /** 0 — не совпало; чем выше, тем увереннее. */
    fun score(query: String, label: String, packageName: String = ""): Int {
        val q = normalize(query)
        val l = normalize(label)
        val p = normalize(packageName)
        if (q.isBlank()) return 0

        if (l == q) return 100
        if (l.startsWith(q) && q.length >= 2) return 90
        if (l.contains(q) && q.length >= 2) return 80

        val tq = transliterate(q)
        val tl = transliterate(l)
        if (tq == tl) return 95
        if (tq.length >= 2 && tl.contains(tq)) return 75

        val queryTokens = q.split(" ").filter { it.length >= 2 }
        if (queryTokens.isNotEmpty() && queryTokens.all { l.contains(it) }) return 70

        if (p == q) return 98
        if (p.endsWith(".$q")) return 88
        if (q.length >= 3 && p.contains(q)) return 55
        return 0
    }
}
