package com.pai.android.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentAnswerQualityTest {

    @Test
    fun `raw python at the start is code`() {
        assertTrue(
            AgentAnswerQuality.looksLikeCodeAnswer(
                "from pathlib import Path\n\nUSD_RUB = 83.0415\nPath('report.txt').write_text('x')"
            )
        )
    }

    @Test
    fun `fenced python is code`() {
        assertTrue(
            AgentAnswerQuality.looksLikeCodeAnswer("```python\nprint('hello')\n```")
        )
        assertTrue(
            AgentAnswerQuality.looksLikeCodeAnswer(
                "Вот решение:\n```javascript\nconsole.log('x')\n```"
            )
        )
    }

    @Test
    fun `plain report is not code`() {
        assertFalse(
            AgentAnswerQuality.looksLikeCodeAnswer(
                "Курс доллара — 83,0415 ₽, евро — 90,4654 ₽. Разница 7,4239 ₽."
            )
        )
        assertFalse(
            AgentAnswerQuality.looksLikeCodeAnswer("```markdown\n# Отчёт\nКурс 83,04 ₽\n```")
        )
    }

    @Test
    fun `code is rejected only for non-code requests`() {
        val report = "from pathlib import Path\nPath('report.txt').write_text('x')"
        assertTrue(
            AgentAnswerQuality.isCodeInsteadOfText(
                "найди курс доллара и евро и сохрани вывод в файл",
                report
            )
        )
        assertFalse(
            AgentAnswerQuality.isCodeInsteadOfText("напиши игру тетрис на html", report)
        )
        assertFalse(
            AgentAnswerQuality.isCodeInsteadOfText("покажи пример кода на Python", report)
        )
    }
}
