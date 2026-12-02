package com.pai.android.agent.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectionIntentTest {

    @Test
    fun `wrong task complaint is a correction`() {
        assertTrue(CorrectionIntent.matches("зачем ты мне код прислал? задача другая была"))
        assertTrue(CorrectionIntent.matches("я просил не это"))
        assertTrue(CorrectionIntent.matches("ты сделал не то"))
        assertTrue(CorrectionIntent.matches("код не нужен, нужен отчёт"))
        assertTrue(CorrectionIntent.matches("ты неправильно понял задачу"))
    }

    @Test
    fun `english wrong task complaint is a correction`() {
        assertTrue(CorrectionIntent.matches("why did you send code? the task was different"))
        assertTrue(CorrectionIntent.matches("this is not what I asked"))
        assertTrue(CorrectionIntent.matches("I asked for a report, not code"))
    }

    @Test
    fun `plain question is not a correction`() {
        assertFalse(CorrectionIntent.matches("зачем ты мне код прислал?"))
        assertFalse(CorrectionIntent.matches("попробуй ещё раз"))
        assertFalse(CorrectionIntent.matches("как сохранить файл?"))
        assertFalse(CorrectionIntent.matches("что такое курс доллара?"))
    }

    @Test
    fun `too long message is ignored`() {
        assertFalse(CorrectionIntent.matches("не то " + "x".repeat(400)))
    }
}
