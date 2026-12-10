package com.pai.android.agent.device

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiNavigationGuardTest {

    @Test
    fun blocksContactHeaderWhenMessageInputIsVisible() {
        assertTrue(
            UiNavigationGuard.shouldBlockHeaderClick(
                targetLabel = "Марина Вишнякова",
                nodeTop = 100,
                screenHeight = 2100,
                hasBottomEditable = true
            )
        )
    }

    @Test
    fun roleHeaderAlsoBlocksEvenBelowGeometryThreshold() {
        assertTrue(
            UiNavigationGuard.shouldBlockHeaderClick(
                targetLabel = "Марина Вишнякова",
                nodeTop = 900,
                screenHeight = 2100,
                hasBottomEditable = true,
                role = UiRole.HEADER
            )
        )
    }

    @Test
    fun allowsBackOrSendControls() {
        assertFalse(
            UiNavigationGuard.shouldBlockHeaderClick(
                "Назад", 100, 2100, true
            )
        )
        assertFalse(
            UiNavigationGuard.shouldBlockHeaderClick(
                "Отправить", 100, 2100, true
            )
        )
    }

    @Test
    fun doesNotBlockWithoutBottomInputOrBelowHeader() {
        assertFalse(
            UiNavigationGuard.shouldBlockHeaderClick(
                "Марина Вишнякова", 100, 2100, false
            )
        )
        assertFalse(
            UiNavigationGuard.shouldBlockHeaderClick(
                "Марина Вишнякова", 900, 2100, true
            )
        )
    }
}
