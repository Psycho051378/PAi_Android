package com.pai.android.data.repository

import com.pai.android.data.service.VoskModelStore
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class VoiceSettingsTest {

    private lateinit var previousLocale: Locale

    @Before
    fun saveLocale() {
        previousLocale = Locale.getDefault()
    }

    @After
    fun restoreLocale() {
        Locale.setDefault(previousLocale)
    }

    @Test
    fun `explicit language wins over system locale`() {
        Locale.setDefault(Locale.US)
        assertEquals("ru-RU", VoiceSettings(language = "ru-RU").effectiveLanguage())
    }

    @Test
    fun `blank language falls back to system locale`() {
        Locale.setDefault(Locale.forLanguageTag("de-DE"))
        assertEquals("de-DE", VoiceSettings(language = "  ").effectiveLanguage())
    }

    @Test
    fun `offline model exists only for ru and en`() {
        assertEquals(VoskModelStore.MODEL_RU, VoskModelStore.modelName("ru-RU"))
        assertEquals(VoskModelStore.MODEL_RU, VoskModelStore.modelName(""))
        assertEquals(VoskModelStore.MODEL_EN, VoskModelStore.modelName("en-US"))
        assertNull(VoskModelStore.modelName("de-DE"))
    }
}
