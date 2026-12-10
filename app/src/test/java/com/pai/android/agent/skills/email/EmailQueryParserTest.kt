package com.pai.android.agent.skills.email

import java.util.Calendar
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailQueryParserTest {

    private val now: Date = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 10, 15, 30, 0)
        set(Calendar.MILLISECOND, 0)
    }.time

    @Test
    fun todayBecomesADayPeriodAndClearsGenericWords() {
        val query = "какие письма в почте за сегодня?"
        val period = EmailQueryParser.parsePeriod(query, now)
        assertNotNull(period)
        assertEquals("сегодня", period!!.label)
        assertSameDay(now, period.start)
        assertEquals(0, period.start.hours)
        assertTrue(!period.end.before(period.start))
        assertEquals("", EmailQueryParser.textQuery(query, now))
    }

    @Test
    fun yesterdayIsThePreviousDay() {
        val period = EmailQueryParser.parsePeriod("что пришло вчера", now)!!
        assertEquals("вчера", period.label)
        val expected = Calendar.getInstance().apply {
            time = now
            add(Calendar.DAY_OF_YEAR, -1)
        }
        assertSameDay(expected.time, period.start)
        assertSameDay(expected.time, period.end)
        assertEquals("", EmailQueryParser.textQuery("что пришло вчера", now))
    }

    @Test
    fun explicitDateIsSupported() {
        val period = EmailQueryParser.parsePeriod("письма за 05.12.2026", now)!!
        val cal = Calendar.getInstance().apply { time = period.start }
        assertEquals(2026, cal.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, cal.get(Calendar.MONTH))
        assertEquals(5, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals("", EmailQueryParser.textQuery("письма за 05.12.2026", now))
    }

    @Test
    fun lastNDaysIsSupported() {
        val period = EmailQueryParser.parsePeriod("письма за последние 7 дней", now)!!
        assertTrue(period.start.before(now))
        assertEquals("", EmailQueryParser.textQuery("письма за последние 7 дней", now))
    }

    @Test
    fun shortDateUsesCurrentOrPreviousYear() {
        val period = EmailQueryParser.parsePeriod("письма за 05.12", now)!!
        val cal = Calendar.getInstance().apply { time = period.start }
        assertEquals(2026, cal.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, cal.get(Calendar.MONTH))
        assertEquals(5, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals("", EmailQueryParser.textQuery("письма за 05.12", now))
    }

    @Test
    fun thisWeekIsRecognized() {
        val period = EmailQueryParser.parsePeriod("письма за эту неделю", now)!!
        assertEquals("за 7 дней", period.label)
        assertEquals("", EmailQueryParser.textQuery("письма за эту неделю", now))
    }

    @Test
    fun senderWordSurvivesPeriodCleanup() {
        val query = "письма от банка за сегодня"
        assertEquals("банка", EmailQueryParser.textQuery(query, now))
    }

    @Test
    fun searchTermsKeepMeaningfulNormalizedTokens() {
        val terms = EmailQueryParser.searchTerms("письма от банка за сегодня", now)
        assertEquals(listOf("банка"), terms)
    }

    @Test
    fun emailAddressSurvivesCleanup() {
        val query = "письма от yookassa@yoomoney.ru"
        assertEquals("yookassa@yoomoney.ru", EmailQueryParser.textQuery(query, now))
    }

    @Test
    fun matchesSenderStemAndEmail() {
        assertTrue(
            EmailQueryParser.matchesTokens(
                "банка",
                "Т-Банк <noreply@tbank.ru>"
            )
        )
        assertTrue(
            EmailQueryParser.matchesTokens(
                "yookassa@yoomoney.ru",
                "YooKassa <yookassa_doc@yoomoney.ru>"
            )
        )
        assertTrue(
            EmailQueryParser.matchesTokens(
                "счета",
                "ООО Пром Импульс <noreply@promimpuls.ru> Счет за август"
            )
        )
    }

    private fun assertSameDay(expected: Date, actual: Date) {
        val a = Calendar.getInstance().apply { time = expected }
        val b = Calendar.getInstance().apply { time = actual }
        assertEquals(a.get(Calendar.YEAR), b.get(Calendar.YEAR))
        assertEquals(a.get(Calendar.DAY_OF_YEAR), b.get(Calendar.DAY_OF_YEAR))
    }
}
