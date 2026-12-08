package com.pai.android.agent.runtime

/**
 * Идентификаторы шагов replan. Модель уже получает инструкцию начинать id
 * с rN_, поэтому повторный префикс давал r1_r1_1 и ломал ссылки {r1_1.path}.
 */
object ReplanIds {

    fun ensurePrefixed(id: String, replanNumber: Int): String {
        val prefix = "r${replanNumber}_"
        return if (id.startsWith(prefix)) id else prefix + id
    }
}
