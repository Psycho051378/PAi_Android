package com.pai.android.agent.delegate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DelegateArtifactsTest {

    @Test
    fun `extracts explicit artifact lines`() {
        val answer = """
            Research finished.
            ARTIFACT: /data/user/0/com.pai.android/files/workspace/report.md
            📄 workspace/chart.png
            This sentence mentions /tmp/not-an-artifact without a marker.
        """.trimIndent()
        val artifacts = DelegateArtifacts.extract(answer)
        assertEquals(2, artifacts.size)
        assertTrue(artifacts[0].endsWith("report.md"))
        assertEquals("workspace/chart.png", artifacts[1])
    }

    @Test
    fun `ignores prose and duplicates`() {
        val answer = """
            The file /home/user/report.pdf is discussed here.
            ARTIFACT: `workspace/report.pdf`
            ARTIFACT: workspace/report.pdf
        """.trimIndent()
        assertEquals(listOf("workspace/report.pdf"), DelegateArtifacts.extract(answer))
    }

    @Test
    fun `blank answers have no artifacts`() {
        assertEquals(emptyList<String>(), DelegateArtifacts.extract(""))
    }
}
