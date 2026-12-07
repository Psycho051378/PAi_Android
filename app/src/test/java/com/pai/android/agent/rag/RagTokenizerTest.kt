package com.pai.android.agent.rag

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RagTokenizerTest {

    @Test
    fun matchesRussianMorphologyByCommonPrefix() {
        assertTrue(RagTokenizer.matches("установить", "установка"))
        assertTrue(RagTokenizer.matches("документ", "документация"))
        assertTrue(RagTokenizer.matches("лампа", "лампада"))
        assertFalse(RagTokenizer.matches("кабель", "кабинет"))
    }

    @Test
    fun transliterationExpandsRussianQueryTerms() {
        val terms = RagTokenizer.queryTerms("как установить на линукс")

        assertTrue("установить" in terms)
        assertTrue("линукс" in terms)
        assertTrue("linux" in terms)
    }

    @Test
    fun transliterationWorksInBothDirections() {
        val terms = RagTokenizer.queryTerms("docker and telegram")

        assertTrue("docker" in terms)
        assertTrue("докер" in terms)
        assertTrue("телеграм" in terms)
    }

    @Test
    fun shortTokensDoNotMatchByPrefix() {
        assertFalse(RagTokenizer.matches("дом", "домашний"))
        assertFalse(RagTokenizer.matches("linux", "linus"))
    }
}
