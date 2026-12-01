package com.pai.android.presentation.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectListStateTest {

    private fun project(
        goal: String,
        stack: String,
        accepted: Boolean,
        updatedAt: Long
    ) = ProjectSummary(
        directory = "projects/$goal",
        goal = goal,
        stack = stack,
        status = if (accepted) "COMPLETED" else "REVIEW",
        accepted = accepted,
        files = if (stack == "kotlin") listOf("main.kt") else listOf("index.html"),
        updatedAt = updatedAt
    )

    private val projects = listOf(
        project("Тетрис", "html/css/js", accepted = false, updatedAt = 30),
        project("Калькулятор", "kotlin", accepted = true, updatedAt = 10),
        project("Сайт", "html/css/js", accepted = true, updatedAt = 20)
    )

    @Test
    fun filtersByStatusAndQuery() {
        val accepted = ProjectListState.filterAndSort(
            projects, "", ProjectStatusFilter.ACCEPTED, ProjectSort.UPDATED
        )
        assertEquals(listOf("Сайт", "Калькулятор"), accepted.map { it.goal })

        val html = ProjectListState.filterAndSort(
            projects, "html", ProjectStatusFilter.ALL, ProjectSort.UPDATED
        )
        assertEquals(listOf("Тетрис", "Сайт"), html.map { it.goal })
    }

    @Test
    fun sortsByUpdatedNameAndStack() {
        assertEquals(
            listOf("Тетрис", "Сайт", "Калькулятор"),
            ProjectListState.filterAndSort(projects, "", ProjectStatusFilter.ALL, ProjectSort.UPDATED)
                .map { it.goal }
        )
        assertEquals(
            listOf("Калькулятор", "Сайт", "Тетрис"),
            ProjectListState.filterAndSort(projects, "", ProjectStatusFilter.ALL, ProjectSort.NAME)
                .map { it.goal }
        )
        assertEquals(
            listOf("Сайт", "Тетрис", "Калькулятор"),
            ProjectListState.filterAndSort(projects, "", ProjectStatusFilter.ALL, ProjectSort.STACK)
                .map { it.goal }
        )
    }

    @Test
    fun groupsByStackAndStatus() {
        val byStack = ProjectListState(projects = projects, group = ProjectGroup.STACK)
        assertEquals(listOf("html/css/js", "kotlin"), byStack.groupedProjects.map { it.first })
        assertEquals(2, byStack.groupedProjects.first().second.size)

        val byStatus = ProjectListState(projects = projects, group = ProjectGroup.STATUS)
        assertEquals(listOf("accepted", "review"), byStatus.groupedProjects.map { it.first })
        assertTrue(byStatus.groupedProjects.all { it.second.isNotEmpty() })
    }
}
