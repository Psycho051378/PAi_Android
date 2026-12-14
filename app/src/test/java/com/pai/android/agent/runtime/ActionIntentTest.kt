package com.pai.android.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionIntentTest {

    @Test
    fun `short browser command is actionable`() {
        assertTrue(ActionIntent.isActionable("открой rbc.ru"))
        assertTrue(ActionIntent.isActionable("open example.com"))
        assertTrue(ActionIntent.isActionable("rbc.ru"))
        assertFalse(ActionIntent.isActionable("привет"))
        assertFalse(ActionIntent.isActionable("как дела"))
    }

    @Test
    fun `simple open URL is recognized and normalized`() {
        assertEquals("https://rbc.ru", ActionIntent.simpleOpenUrl("открой rbc.ru"))
        assertEquals(
            "https://example.com/page",
            ActionIntent.simpleOpenUrl("открой https://example.com/page в браузере")
        )
        assertEquals("https://rbc.ru", ActionIntent.simpleOpenUrl("rbc.ru"))
    }

    @Test
    fun `a URL with extra instructions goes to the planner`() {
        assertNull(
            ActionIntent.simpleOpenUrl("открой rbc.ru и найди курс доллара")
        )
        assertNull(ActionIntent.simpleOpenUrl("открой телеграм"))
        assertTrue(ActionIntent.isActionable("открой телеграм"))
    }
}
