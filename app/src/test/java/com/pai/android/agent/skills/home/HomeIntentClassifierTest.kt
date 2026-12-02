package com.pai.android.agent.skills.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeIntentClassifierTest {

    @Test
    fun `network inventory is status`() {
        listOf(
            "что есть в сети?",
            "что в сети",
            "что подключено к вайфаю",
            "покажи устройства в сети",
            "какие устройства в сети",
            "what devices are on the network"
        ).forEach { query ->
            assertEquals(query, HomeIntentClassifier.IntentType.STATUS, HomeIntentClassifier.classify(query))
        }
    }

    @Test
    fun `explicit scan is scan`() {
        listOf(
            "просканируй сеть",
            "сканируй сеть",
            "найди устройства",
            "scan the network",
            "scan wifi"
        ).forEach { query ->
            assertEquals(query, HomeIntentClassifier.IntentType.SCAN, HomeIntentClassifier.classify(query))
        }
        assertTrue(HomeIntentClassifier.isNetworkScan("глубокий скан сети"))
        assertFalse(HomeIntentClassifier.isNetworkScan("покажи настройки"))
    }

    @Test
    fun `control queries mention a home device`() {
        assertTrue(HomeIntentClassifier.mentionsHomeDevice("включи лампу в зале"))
        assertTrue(HomeIntentClassifier.mentionsHomeDevice("выключи пылесос"))
        assertFalse(HomeIntentClassifier.mentionsHomeDevice("запусти браузер"))
        assertFalse(HomeIntentClassifier.mentionsHomeDevice("напиши функцию on/off"))
    }

    @Test
    fun `router setup is separate`() {
        assertEquals(
            HomeIntentClassifier.IntentType.CONFIGURE_ROUTER,
            HomeIntentClassifier.classify("настрой роутер пароль admin")
        )
        assertFalse(HomeIntentClassifier.isRouterSetupQuery("сканируй сеть"))
    }

    @Test
    fun `smart home overview is status`() {
        assertEquals(
            HomeIntentClassifier.IntentType.STATUS,
            HomeIntentClassifier.classify("умный дом")
        )
        assertEquals(
            HomeIntentClassifier.IntentType.STATUS,
            HomeIntentClassifier.classify("smart home status")
        )
    }

    @Test
    fun `unrelated queries do not become home control`() {
        listOf(
            "запусти браузер",
            "включи музыку",
            "статус задачи",
            "what is python",
            "configuration file"
        ).forEach { query ->
            assertEquals(query, HomeIntentClassifier.IntentType.UNKNOWN, HomeIntentClassifier.classify(query))
        }
    }
}
