package com.pai.android.agent.research

import java.util.Locale

/** Варианты оформления отчёта. Содержание одно, подача разная. */
object ResearchReportStyle {
    const val EDITORIAL = "editorial"
    const val DASHBOARD = "dashboard"
    const val BRIEF = "brief"
    const val ACADEMIC = "academic"

    val all = listOf(EDITORIAL, DASHBOARD, BRIEF, ACADEMIC)

    fun normalize(raw: String?): String {
        val value = raw?.trim()?.lowercase(Locale.getDefault()).orEmpty()
        if (value.isEmpty()) return EDITORIAL
        return when {
            value in setOf("dashboard", "дашборд", "панель", "dashboard-style") -> DASHBOARD
            value in setOf("brief", "кратко", "краткий", "summary", "executive") -> BRIEF
            value in setOf("academic", "академический", "научный", "paper", "статья") -> ACADEMIC
            value in setOf("editorial", "редакционный", "журнал", "longread", "лонгрид") -> EDITORIAL
            value.contains("дашборд") || value.contains("dashboard") -> DASHBOARD
            value.contains("кратк") || value.contains("brief") ||
                value.contains("summary") || value.contains("executive") -> BRIEF
            value.contains("академ") || value.contains("научн") ||
                value.contains("academic") || value.contains("paper") ||
                value.contains("статья") || value.contains("статье") -> ACADEMIC
            value.contains("редакц") || value.contains("editorial") ||
                value.contains("лонгрид") || value.contains("longread") ||
                value.contains("журнал") -> EDITORIAL
            else -> EDITORIAL
        }
    }
}
