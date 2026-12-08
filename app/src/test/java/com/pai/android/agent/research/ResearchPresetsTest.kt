package com.pai.android.agent.research

import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchPresetsTest {

    @Test
    fun `deeper presets spend more budget`() {
        val quick = ResearchPresets.forDepth("quick")
        val standard = ResearchPresets.forDepth("standard")
        val deep = ResearchPresets.forDepth("deep")

        assertTrue(quick.maxSources < standard.maxSources)
        assertTrue(standard.maxSources < deep.maxSources)
        assertTrue(quick.maxRounds < deep.maxRounds)
        assertTrue(quick.deadlineMinutes < deep.deadlineMinutes)
    }

    @Test
    fun `deadline override is applied`() {
        val preset = ResearchPresets.forDepth("standard", deadlineOverride = 7)
        assertTrue(preset.deadlineMinutes == 7)
    }
}
