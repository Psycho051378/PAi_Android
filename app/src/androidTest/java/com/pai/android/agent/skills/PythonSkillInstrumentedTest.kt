package com.pai.android.agent.skills

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pai.android.agent.SkillResult
import com.pai.android.ui.screens.SkillStoreEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PythonSkillInstrumentedTest {

    private val code = """
        import re
        from decimal import Decimal, ROUND_HALF_UP, InvalidOperation


        def convert(query):
            num_match = re.search(r'[-+]?\d+(?:[.,]\d+)?', query)
            if not num_match:
                return "Error: No number found in query."
            num_str = num_match.group(0).replace(',', '.')
            value = Decimal(num_str)
            q_lower = query.lower()
            has_mile = 'mile' in q_lower or 'мил' in q_lower
            has_km = 'km' in q_lower or 'kilometer' in q_lower or 'км' in q_lower or 'километр' in q_lower
            if has_mile and has_km:
                mile_idx = min([q_lower.find(w) for w in ['mile', 'мил'] if q_lower.find(w) != -1] or [9999])
                km_idx = min([q_lower.find(w) for w in ['km', 'kilometer', 'км', 'километр'] if q_lower.find(w) != -1] or [9999])
                direction = 'km_to_miles' if km_idx < mile_idx else 'miles_to_km'
            else:
                direction = 'miles_to_km'
            factor = Decimal('1.609344') if direction == 'miles_to_km' else Decimal('0.621371192')
            unit_from = 'miles' if direction == 'miles_to_km' else 'kilometers'
            unit_to = 'kilometers' if direction == 'miles_to_km' else 'miles'
            result = (value * factor).quantize(Decimal(10) ** -6, rounding=ROUND_HALF_UP)
            result_str = format(result, 'f').rstrip('0').rstrip('.')
            return f"{value} {unit_from} = {result_str} {unit_to}"


        print(convert(query))
    """.trimIndent()

    @Test
    fun exactMilesCodeRunsThroughPythonSkill() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val py = EntryPointAccessors.fromApplication(
            context,
            SkillStoreEntryPoint::class.java
        ).pythonSkill
        val result = py.execute(
            mapOf(
                "code" to code,
                "query" to "переведи 215 миль в километры",
                "raw_output" to "true"
            )
        )
        assertTrue("result=$result", result is SkillResult.Success)
        val message = (result as SkillResult.Success).message
        assertTrue(message, message.contains("215"))
        assertTrue(message, message.contains("346"))
    }

    @Test
    fun typedParamsAreAvailableAsPythonDict() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val py = EntryPointAccessors.fromApplication(
            context,
            SkillStoreEntryPoint::class.java
        ).pythonSkill
        val result = py.execute(
            mapOf(
                "code" to "print(params['value'] + 1)",
                "params_json" to """{"value":41}""",
                "raw_output" to "true"
            )
        )
        assertTrue("result=$result", result is SkillResult.Success)
        assertTrue((result as SkillResult.Success).message.contains("42"))
    }

    @Test
    fun inputReadsQueryInsteadOfEof() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val py = EntryPointAccessors.fromApplication(
            context,
            SkillStoreEntryPoint::class.java
        ).pythonSkill
        val result = py.execute(
            mapOf(
                "code" to "print(input())",
                "query" to "hello",
                "raw_output" to "true"
            )
        )
        assertTrue("result=$result", result is SkillResult.Success)
        val message = (result as SkillResult.Success).message
        assertTrue(message, message.contains("hello"))
    }
}
