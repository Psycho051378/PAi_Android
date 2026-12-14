package com.pai.android.agent.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppHelpCatalogTest {

    @Test
    fun articlesAreUniqueAndBilingual() {
        val ids = AppHelpCatalog.articles.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        AppHelpCatalog.articles.forEach { article ->
            assertTrue("empty ru title: ${article.id}", article.titleRu.isNotBlank())
            assertTrue("empty en title: ${article.id}", article.titleEn.isNotBlank())
            assertTrue("empty ru body: ${article.id}", article.bodyRu.isNotBlank())
            assertTrue("empty en body: ${article.id}", article.bodyEn.isNotBlank())
            assertTrue("empty keywords: ${article.id}", article.keywords.isNotEmpty())
        }
    }

    @Test
    fun findsYandexSetupFromRussianQuery() {
        val result = AppHelpCatalog.search("как настроить Yandex Smart Home", "ru", limit = 3)
        assertEquals("yandex", result.firstOrNull()?.id)
        assertTrue(result.first().body("ru").contains("iot:view"))
        assertTrue(result.first().body("ru").contains("iot:control"))
    }

    @Test
    fun findsXiaomiTokenFromRussianQuery() {
        val result = AppHelpCatalog.search("где взять токен для Xiaomi", "ru", limit = 3)
        assertEquals("xiaomi", result.firstOrNull()?.id)
        assertTrue(result.first().body("ru").contains("32"))
    }

    @Test
    fun findsXiaomiTokenFromEnglishQuery() {
        val result = AppHelpCatalog.search("where to get a Xiaomi token", "en", limit = 3)
        assertEquals("xiaomi", result.firstOrNull()?.id)
        assertTrue(result.first().body("en").contains("32"))
    }

    @Test
    fun findsDeepResearchHelp() {
        val result = AppHelpCatalog.search("глубокое исследование и отчёт", "ru", limit = 3)
        assertEquals("research", result.firstOrNull()?.id)
        assertTrue(result.first().body("ru").contains("источник"))
    }

    @Test
    fun findsOfficeDocumentHelp() {
        val result = AppHelpCatalog.search("как создать Excel таблицу", "ru", limit = 3)
        assertEquals("office", result.firstOrNull()?.id)
        assertTrue(result.first().body("ru").contains("строк"))
    }

    @Test
    fun findsMqttSetupFromRussianAndEnglishQueries() {
        val ru = AppHelpCatalog.search("как настроить MQTT брокер", "ru", limit = 3)
        assertEquals("mqtt", ru.firstOrNull()?.id)
        assertTrue(ru.first().body("ru").contains("command topic"))

        val en = AppHelpCatalog.search("how to set up MQTT smart home", "en", limit = 3)
        assertEquals("mqtt", en.firstOrNull()?.id)
        assertTrue(en.first().body("en").contains("state topic"))
    }

    @Test
    fun findsCapabilitiesForWhatCanYouDo() {
        val result = AppHelpCatalog.search("что ты умеешь", "ru", limit = 3)
        assertTrue(result.any { it.id == "quick_start" || it.id == "capabilities" })
    }

    @Test
    fun helpIntentDetectionAcceptsSetupQuestions() {
        assertTrue(AppHelpCatalog.looksLikeHelpQuery("как настроить yandex smart home"))
        assertTrue(AppHelpCatalog.looksLikeHelpQuery("где взять токен xiaomi"))
        assertTrue(AppHelpCatalog.looksLikeHelpQuery("как подключить увлажнитель"))
        assertTrue(AppHelpCatalog.looksLikeHelpQuery("настрой yandex"))
        assertTrue(AppHelpCatalog.looksLikeHelpQuery("что ты умеешь"))
        assertTrue(AppHelpCatalog.looksLikeHelpQuery("how do I set up Yandex Smart Home"))
        assertTrue(AppHelpCatalog.looksLikeHelpQuery("where do I get a Xiaomi token"))
    }

    @Test
    fun helpIntentDetectionIgnoresDeviceCommandsAndGeneralQuestions() {
        assertFalse(AppHelpCatalog.looksLikeHelpQuery("включи свет в кухне"))
        assertFalse(AppHelpCatalog.looksLikeHelpQuery("какой курс доллара"))
        assertFalse(AppHelpCatalog.looksLikeHelpQuery("запусти пылесос"))
        assertFalse(AppHelpCatalog.looksLikeHelpQuery("напомни через 20 минут"))
    }

    @Test
    fun articlesCanBeLookedUpById() {
        assertNotNull(AppHelpCatalog.byId("yandex"))
        assertNotNull(AppHelpCatalog.byId("xiaomi"))
        assertNull(AppHelpCatalog.byId("missing"))
    }
}
