package com.pai.android.agent.runtime

/**
 * Когда после провалившегося шага разрешён replan.
 *
 * READ/LOCAL_WRITE безопасны. Внешние действия обычно не перепланируются,
 * но UI-автоматизация (device_ui/browser) — особый случай: «элемент не найден»
 * почти всегда означает, что нужно сделать новый snapshot и другой клик, а не
 * опасное намерение. Новые шаги всё равно проходят approval-политику.
 */
object ReplanPolicy {

    fun canReplan(
        effect: StepEffect,
        skill: String,
        failureText: String,
        replanCount: Int,
        maxReplans: Int
    ): Boolean {
        if (replanCount >= maxReplans) return false
        if (failureText.contains("Отклонено пользователем", ignoreCase = true)) return false
        if (failureText.contains("отмен", ignoreCase = true) &&
            failureText.contains("пользовател", ignoreCase = true)
        ) {
            return false
        }
        return when (effect) {
            StepEffect.READ, StepEffect.LOCAL_WRITE -> true
            StepEffect.EXTERNAL -> skill in RECOVERABLE_UI_SKILLS
            StepEffect.IRREVERSIBLE -> false
        }
    }

    private val RECOVERABLE_UI_SKILLS = setOf("device_ui", "browser")
}
