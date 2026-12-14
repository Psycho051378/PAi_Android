package com.pai.android.agent.device

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTextMatcherTest {

    @Test
    fun normalizesCasePunctuationAndEmoji() {
        assertTrue(
            UiTextMatcher.matches(
                listOf("Марина Вишнякова 👩"),
                "марина вишнякова",
                exact = true
            )
        )
        assertTrue(
            UiTextMatcher.matches(
                listOf("Марина   Вишнякова"),
                "Марина Вишнякова",
                exact = true
            )
        )
    }

    @Test
    fun matchesSplitFirstNameAndLastName() {
        val values = listOf("Марина", "Вишнякова", "был(а) недавно")
        assertTrue(UiTextMatcher.allTokensIn(values, "Марина Вишнякова"))
        assertFalse(UiTextMatcher.allTokensIn(values, "Марина Петрова"))
    }

    @Test
    fun containsMatchingStillWorksForLongDescriptions() {
        assertTrue(
            UiTextMatcher.matches(
                listOf("Марина Вишнякова, Что-то не грузит с телефона, 10:56"),
                "Марина Вишнякова",
                exact = false
            )
        )
    }

    @Test
    fun doesNotMatchAnotherSimilarName() {
        assertFalse(
            UiTextMatcher.matches(
                listOf("Милана Вершинина"),
                "Марина Вишнякова",
                exact = false
            )
        )
    }
}
