package com.pai.android.agent.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplanPolicyTest {

    @Test
    fun deviceUiFailureCanReplan() {
        assertTrue(
            ReplanPolicy.canReplan(
                effect = StepEffect.EXTERNAL,
                skill = "device_ui",
                failureText = "Элемент «Message» не найден",
                replanCount = 0,
                maxReplans = 2
            )
        )
    }

    @Test
    fun otherExternalFailureCannotReplan() {
        assertFalse(
            ReplanPolicy.canReplan(
                effect = StepEffect.EXTERNAL,
                skill = "email",
                failureText = "SMTP error",
                replanCount = 0,
                maxReplans = 2
            )
        )
    }

    @Test
    fun irreversibleFailureCannotReplan() {
        assertFalse(
            ReplanPolicy.canReplan(
                effect = StepEffect.IRREVERSIBLE,
                skill = "file_system",
                failureText = "delete failed",
                replanCount = 0,
                maxReplans = 2
            )
        )
    }

    @Test
    fun userRejectionAndLimitBlockReplan() {
        assertFalse(
            ReplanPolicy.canReplan(
                effect = StepEffect.EXTERNAL,
                skill = "device_ui",
                failureText = "Отклонено пользователем",
                replanCount = 0,
                maxReplans = 2
            )
        )
        assertFalse(
            ReplanPolicy.canReplan(
                effect = StepEffect.READ,
                skill = "web_search",
                failureText = "timeout",
                replanCount = 2,
                maxReplans = 2
            )
        )
    }
}
