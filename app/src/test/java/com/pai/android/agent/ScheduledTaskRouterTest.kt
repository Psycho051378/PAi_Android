package com.pai.android.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledTaskRouterTest {

    @Test
    fun homeCommandsStayOnTheDirectPath() {
        assertTrue(ScheduledTaskRouter.isHomeAction("выключи свет в комнате"))
        assertTrue(ScheduledTaskRouter.isHomeAction("turn off the kitchen light"))
        assertFalse(ScheduledTaskRouter.shouldUseAgentRuntime("выключи свет в комнате"))
    }

    @Test
    fun summariesAndRemindersStayTextOnly() {
        assertTrue(ScheduledTaskRouter.isTextOnly("Составь краткое резюме дня: ключевые события, выводы"))
        assertTrue(ScheduledTaskRouter.isTextOnly("напомни через 20 минут выключить плиту"))
        assertFalse(ScheduledTaskRouter.shouldUseAgentRuntime("вечернее резюме"))
    }

    @Test
    fun mailFilesAndOtherActionsUseTheAgentRuntime() {
        assertTrue(ScheduledTaskRouter.shouldUseAgentRuntime("проверь почту и покажи новые письма"))
        assertTrue(ScheduledTaskRouter.shouldUseAgentRuntime("создай файл todo.txt с планом на день"))
        assertTrue(ScheduledTaskRouter.shouldUseAgentRuntime("отправь письмо маме"))
        assertTrue(ScheduledTaskRouter.shouldUseAgentRuntime("запусти приложение календарь"))
        assertTrue(ScheduledTaskRouter.shouldUseAgentRuntime("проверь календарь на завтра"))
    }

    @Test
    fun internetSearchAndReportsUseToolsEvenIfTheyLookLikeSummaries() {
        assertTrue(
            ScheduledTaskRouter.shouldUseAgentRuntime(
                "найди в интернете курс доллара и составь отчёт"
            )
        )
        assertTrue(
            ScheduledTaskRouter.shouldUseAgentRuntime(
                "составь отчёт по продажам за неделю"
            )
        )
        assertTrue(
            ScheduledTaskRouter.shouldUseAgentRuntime(
                "сделай сводку новостей за день"
            )
        )
        assertTrue(
            ScheduledTaskRouter.shouldUseAgentRuntime(
                "подготовь обзор цен на рынке"
            )
        )
    }
}
