package com.pai.android.agent.skills

/**
 * Результат одной сгенерированной проверки навыка.
 */
data class SkillTestResult(
    val input: String,
    val expectedContains: String,
    val output: String,
    val error: String?,
    val passed: Boolean
)

/**
 * Проверка «вывод содержит ожидаемый фрагмент». Сравнение нечувствительно
 * к регистру и лишним пробелам, но требует непустой вывод.
 */
object SkillTestEvaluator {

    fun evaluate(
        test: SkillTestCase,
        runOk: Boolean,
        output: String,
        error: String?
    ): SkillTestResult {
        val expected = test.expectedContains.trim()
        val actual = output.trim()
        val passed = runOk &&
            actual.isNotEmpty() &&
            expected.isNotEmpty() &&
            normalize(actual).contains(normalize(expected), ignoreCase = true)
        return SkillTestResult(
            input = test.input,
            expectedContains = expected,
            output = actual.take(2_000),
            error = error?.takeIf { !runOk },
            passed = passed
        )
    }

    private fun normalize(value: String): String =
        value.replace(Regex("\\s+"), " ").trim()
}
