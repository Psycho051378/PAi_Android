package com.pai.android.agent.project

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectContextPolicyTest {

    private val tetris = ActiveProject(
        path = "projects/тетрис",
        goal = "Тетрис",
        chatId = "chat-tetris"
    )

    @Test
    fun exposesProjectOnlyInItsChatOrByExplicitName() {
        assertTrue(ProjectContextPolicy.shouldExpose(tetris, "chat-tetris", "попробуй ещё раз"))
        assertTrue(ProjectContextPolicy.shouldExpose(tetris, "other-chat", "исправь тетрис"))
        assertFalse(ProjectContextPolicy.shouldExpose(tetris, "currency-chat", "попробуй ещё раз"))
        assertFalse(ProjectContextPolicy.shouldExpose(tetris, "currency-chat", "курс доллара"))
    }

    @Test
    fun oldProjectWithoutChatIdNeedsExplicitName() {
        val legacy = tetris.copy(chatId = null)
        assertFalse(ProjectContextPolicy.shouldExpose(legacy, "chat-tetris", "попробуй ещё раз"))
        assertTrue(ProjectContextPolicy.shouldExpose(legacy, "chat-tetris", "почини тетрис"))
    }
}
