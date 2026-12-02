package com.pai.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMatcherTest {

    @Test
    fun `exact and prefix labels score highest`() {
        assertEquals(100, AppMatcher.score("Chrome", "Chrome", "com.android.chrome"))
        assertEquals(90, AppMatcher.score("Chro", "Chrome", "com.android.chrome"))
        assertTrue(AppMatcher.score("settings", "Settings", "com.android.settings") >= 90)
    }

    @Test
    fun `russian query matches latin label through transliteration`() {
        assertTrue(AppMatcher.score("телеграм", "Telegram", "org.telegram.messenger") > 0)
    }

    @Test
    fun `package name is matched`() {
        assertTrue(AppMatcher.score("com.android.chrome", "Chrome", "com.android.chrome") >= 95)
        assertTrue(AppMatcher.score("android.chrome", "Chrome", "com.android.chrome") > 0)
    }

    @Test
    fun `unrelated app does not match`() {
        assertEquals(0, AppMatcher.score("банк", "Camera", "com.android.camera"))
    }
}
