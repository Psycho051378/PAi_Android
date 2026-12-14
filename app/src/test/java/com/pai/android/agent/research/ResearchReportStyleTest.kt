package com.pai.android.agent.research

import org.junit.Assert.assertEquals
import org.junit.Test

class ResearchReportStyleTest {

    @Test
    fun normalizesKnownAliases() {
        assertEquals(ResearchReportStyle.DASHBOARD, ResearchReportStyle.normalize("Дашборд"))
        assertEquals(ResearchReportStyle.DASHBOARD, ResearchReportStyle.normalize("dashboard"))
        assertEquals(ResearchReportStyle.BRIEF, ResearchReportStyle.normalize("executive summary"))
        assertEquals(ResearchReportStyle.ACADEMIC, ResearchReportStyle.normalize("научная статья"))
        assertEquals(ResearchReportStyle.EDITORIAL, ResearchReportStyle.normalize("лонгрид"))
    }

    @Test
    fun unknownOrMissingStyleFallsBackToEditorial() {
        assertEquals(ResearchReportStyle.EDITORIAL, ResearchReportStyle.normalize(null))
        assertEquals(ResearchReportStyle.EDITORIAL, ResearchReportStyle.normalize(""))
        assertEquals(ResearchReportStyle.EDITORIAL, ResearchReportStyle.normalize("неизвестно"))
    }
}
