package com.pai.android.agent.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectPathPolicyTest {

    @Test
    fun acceptsSafeNestedPaths() {
        assertEquals("src/main.py", ProjectPathPolicy.safeRelativePath("./src\\main.py"))
        assertEquals("index.html", ProjectPathPolicy.safeRelativePath("index.html"))
    }

    @Test
    fun rejectsEscapesAndAbsolutePaths() {
        assertNull(ProjectPathPolicy.safeRelativePath("../secret"))
        assertNull(ProjectPathPolicy.safeRelativePath("/etc/passwd"))
        assertNull(ProjectPathPolicy.safeRelativePath("C:\\secret.txt"))
        assertNull(ProjectPathPolicy.safeRelativePath("a/../../b"))
    }

    @Test
    fun slugIsStableAndSafe() {
        assertEquals("tetris-game", ProjectPathPolicy.projectSlug("Tetris game"))
        assertEquals("тетрис", ProjectPathPolicy.projectSlug("Тетрис"))
        assertEquals("project", ProjectPathPolicy.projectSlug("!!! ***"))
    }
}
