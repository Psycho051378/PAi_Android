package com.pai.android.agent.skills.home

import java.util.Locale

/**
 * Семантические группы намерений для Home Network.
 *
 * Это не список готовых фраз: решение строится по сочетанию группы
 * «сеть/устройство/действие». Так «что есть в сети?», «что подключено
 * к вайфаю» и «покажи устройства» попадают в один и тот же STATUS,
 * а случайное «on» внутри слова больше не считается командой включения.
 */
object HomeIntentClassifier {

    enum class IntentType { SCAN, STATUS, CONFIGURE_ROUTER, CONTROL, UNKNOWN }

    private val networkWords = listOf(
        "сеть", "сети", "сетку", "сетке", "network", "wifi", "wi-fi", "вайфа"
    )

    private val scanWords = listOf(
        "сканир", "проскан", "скан", "scan", "discover", "поиск устройств",
        "найди устройств", "find devices"
    )

    private val inventoryWords = listOf(
        "что", "какие", "кто", "список", "покажи", "покажите",
        "show", "list", "devices", "устройств", "подключ", "what"
    )

    private val routerWords = listOf(
        "роутер", "router", "маршрутизатор"
    )

    private val routerSetupWords = listOf(
        "настрой", "настроить", "пароль", "логин", "configure",
        "password", "setup", "config"
    )

    private val deviceWords = listOf(
        "ламп", "свет", "light", "lamp", "пылесос", "vacuum", "робот",
        "уборк", "увлажн", "humidifier", "розетк", "plug", "кондиционер",
        "телевизор", " tv", "колонк", "speaker", "вентилятор", "fan"
    )

    fun classify(query: String): IntentType {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е').trim()
        if (lower.isBlank()) return IntentType.UNKNOWN

        if (isRouterSetupQuery(lower)) return IntentType.CONFIGURE_ROUTER
        if (isNetworkScan(lower)) return IntentType.SCAN
        if (isNetworkInventory(lower) || isSmartHomeOverview(lower)) return IntentType.STATUS
        if (isControl(lower)) return IntentType.CONTROL
        return IntentType.UNKNOWN
    }

    /** Явная просьба настроить роутер / ввести пароль. */
    fun isRouterSetupQuery(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        if (routerWords.none { lower.contains(it) }) return false
        return routerSetupWords.any { lower.contains(it) }
    }

    /** В запросе есть домашнее устройство (лампа, пылесос, розетка...). */
    fun mentionsHomeDevice(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        return deviceWords.any { lower.contains(it) }
    }

    /** Запрос именно на активное сканирование сети. */
    fun isNetworkScan(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        val mentionsNetwork = networkWords.any { lower.contains(it) }
        val asksToScan = scanWords.any { lower.contains(it) }
        val asksForDevices = lower.contains("найди устройств") || lower.contains("find devices")
        return (mentionsNetwork && asksToScan) || asksForDevices
    }

    /** Общий обзор умного дома без конкретного устройства. */
    fun isSmartHomeOverview(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        return lower.contains("умный дом") || lower.contains("smart home")
    }

    /** Запрос «что есть/подключено в сети» — инвентаризация без явного скана. */
    fun isNetworkInventory(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT).replace('ё', 'е')
        val mentionsNetwork = networkWords.any { lower.contains(it) }
        if (!mentionsNetwork) return false
        return inventoryWords.any { lower.contains(it) }
    }

    private fun isControl(lower: String): Boolean {
        if (deviceWords.any { lower.contains(it) }) return true
        // Без имени устройства доверяем только однозначно домашним действиям.
        return lower.contains("на базу") || lower.contains("на зарядк") ||
            lower.contains("уборк") || lower.contains("яркост") ||
            lower.contains("переимен")
    }
}
