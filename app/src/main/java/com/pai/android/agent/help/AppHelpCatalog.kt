package com.pai.android.agent.help

/**
 * Единая база знаний о самом приложении.
 *
 * Её используют:
 *  - навык `app_help` (ответы агента);
 *  - экран «Помощь» в настройках;
 *  - компактная карта приложения для ai_chat.
 *
 * Тексты намеренно хранятся в коде, а не в strings.xml: один и тот же
 * источник нужен и UI, и агенту, и тестам. Секретов здесь быть не должно.
 */

private fun String.isRussian(): Boolean = startsWith("ru", ignoreCase = true)

enum class HelpCategory(
    val titleRu: String,
    val titleEn: String
) {
    START("С чего начать", "Getting started"),
    SMART_HOME("Умный дом", "Smart home"),
    AI("AI и провайдеры", "AI and providers"),
    DATA("Память и задачи", "Memory and tasks"),
    SYSTEM("Система", "System"),
    SECURITY("Безопасность", "Security");

    fun title(lang: String): String = if (lang.isRussian()) titleRu else titleEn
}

data class HelpArticle(
    val id: String,
    val category: HelpCategory,
    val route: String?,
    val keywords: List<String>,
    val titleRu: String,
    val titleEn: String,
    val summaryRu: String,
    val summaryEn: String,
    val bodyRu: String,
    val bodyEn: String
) {
    fun title(lang: String): String = if (lang.isRussian()) titleRu else titleEn
    fun summary(lang: String): String = if (lang.isRussian()) summaryRu else summaryEn
    fun body(lang: String): String = if (lang.isRussian()) bodyRu else bodyEn
}

object AppHelpCatalog {

    private val STOP_WORDS = setOf(
        "как", "где", "для", "что", "это", "мне", "можно", "нужно", "или", "при",
        "the", "how", "where", "what", "for", "with", "and", "you", "your", "can",
        "get", "set", "use", "from", "into", "этот", "эту", "его", "она", "они"
    )

    val articles: List<HelpArticle> = listOf(
        HelpArticle(
            id = "quick_start",
            category = HelpCategory.START,
            route = null,
            keywords = listOf(
                "начать", "старт", "помощь", "help", "умеешь", "возможности", "функции",
                "features", "capabilities", "what can you do", "пользоваться", "guide"
            ),
            titleRu = "С чего начать",
            titleEn = "Getting started",
            summaryRu = "Короткая карта приложения и первых шагов.",
            summaryEn = "A short map of the app and the first steps.",
            bodyRu = """
                PAI — агент, который работает на телефоне. С ним можно общаться обычным языком,
                а он сам выбирает инструменты: интернет, файлы, память, календарь, звонки,
                сообщения и умный дом.

                Первые шаги:
                1. Настройки → AI провайдеры: выбери облачного провайдера и вставь API-ключ
                   либо скачай локальную модель LiteRT.
                2. Настройки → Разрешения: выдай нужные доступы. Для уведомлений нужно
                   отдельное специальное разрешение Android.
                3. Настройки → Дом: включи навык «Дом», если его нет в списке (Магазин навыков),
                   затем просканируй Wi-Fi.
                4. Для Yandex и Xiaomi открой Дом → шестерёнка «Настройки сети» →
                   «Авторизация производителей».

                Что умеет агент:
                • отвечать на вопросы и искать в интернете;
                • читать и создавать файлы, запускать Python;
                • запоминать факты и вести дневную память;
                • ставить напоминания и регулярные задачи;
                • звонить, писать SMS, работать с контактами и календарём;
                • управлять умным домом: Wi-Fi-устройства, Yandex Smart Home, Home Assistant;
                • запускать приложения и помогать с проектами;
                • работать голосом через Vosk и TTS.

                Если не знаешь, где находится настройка, спроси: «как настроить Yandex Smart Home»,
                «где взять токен Xiaomi», «как работает память». Агент ответит из этой справки.
            """.trimIndent(),
            bodyEn = """
                PAI is an agent that runs on your phone. Talk to it naturally; it chooses the
                tools itself: web, files, memory, calendar, calls, messages and smart home.

                First steps:
                1. Settings → AI providers: choose a cloud provider and paste an API key,
                   or download a local LiteRT model.
                2. Settings → Permissions: grant the required access. Notifications need a
                   separate Android special permission.
                3. Settings → Home: enable the Home skill if it is not listed (Skill Store),
                   then scan your Wi-Fi.
                4. For Yandex and Xiaomi open Home → gear "Network settings" →
                   "Manufacturer authorization".

                What the agent can do:
                • answer questions and search the web;
                • read and create files, run Python;
                • remember facts and keep daily memory;
                • create reminders and recurring tasks;
                • call, send SMS, work with contacts and calendar;
                • control smart home devices: local Wi-Fi, Yandex Smart Home, Home Assistant;
                • launch apps and help with projects;
                • work by voice with Vosk and TTS.

                If you cannot find a setting, ask: "how do I set up Yandex Smart Home",
                "where do I get a Xiaomi token", "how does memory work". The agent answers
                from this same guide.
            """.trimIndent()
        ),
        HelpArticle(
            id = "capabilities",
            category = HelpCategory.START,
            route = null,
            keywords = listOf(
                "умеешь", "можешь", "возможности", "функции", "features", "capabilities",
                "what can you do", "что ты умеешь", "список", "list"
            ),
            titleRu = "Что умеет агент",
            titleEn = "What the agent can do",
            summaryRu = "Полный список основных навыков и инструментов.",
            summaryEn = "The full list of core skills and tools.",
            bodyRu = """
                Основные навыки PAI:
                • Web: поиск и чтение страниц.
                • Файлы: создание, чтение, поиск, редактирование, перемещение.
                • Python: вычисления и небольшие скрипты на устройстве.
                • Память: факты, дневные записи, связи между людьми и событиями.
                • Планировщик: напоминания, повторяющиеся задачи, cron.
                • Связь: звонки, SMS, email, контакты.
                • Календарь: просмотр, поиск и создание событий.
                • Геолокация: текущее место, гео-напоминания, маршруты.
                • Приложения: поиск, запуск, информация, настройки, страница в магазине.
                • Умный дом: сканирование Wi-Fi, комнаты, группы ламп, Yandex, Home Assistant.
                • Голос: офлайн-распознавание Vosk, озвучка TTS, wake word.
                • Проекты: генерация и проверка многофайловых проектов.
                • Навыки: установка внешних Python-навыков из Магазина.

                Локальная модель LiteRT работает без интернета, но знает меньше
                инструментов. Для сложных задач лучше облачный провайдер.
            """.trimIndent(),
            bodyEn = """
                Core PAI skills:
                • Web: search and page reading.
                • Files: create, read, search, edit, move.
                • Python: on-device calculations and small scripts.
                • Memory: facts, daily notes, people/event links.
                • Scheduler: reminders, recurring tasks, cron.
                • Communication: calls, SMS, email, contacts.
                • Calendar: view, search and create events.
                • Location: current place, geofence reminders, routes.
                • Apps: search, launch, info, settings, store page.
                • Smart home: Wi-Fi scan, rooms, lamp groups, Yandex, Home Assistant.
                • Voice: offline Vosk recognition, TTS, wake word.
                • Projects: generate and verify multi-file projects.
                • Skills: install external Python skills from the Store.

                The local LiteRT model works offline but knows fewer tools. Use a cloud
                provider for complex tasks.
            """.trimIndent()
        ),
        HelpArticle(
            id = "yandex",
            category = HelpCategory.SMART_HOME,
            route = "manufacturer_settings",
            keywords = listOf(
                "yandex", "яндекс", "яндекса", "алиса", "станция", "станции", "iot", "oauth",
                "токен", "token", "smart home", "умный дом", "сценарий", "сценарии",
                "устройство", "устройства", "настро", "настройк", "подключ"
            ),
            titleRu = "Yandex Smart Home",
            titleEn = "Yandex Smart Home",
            summaryRu = "Как получить токен, подключить Yandex и синхронизировать устройства.",
            summaryEn = "How to get a token, connect Yandex and sync devices.",
            bodyRu = """
                Что нужно: OAuth access token с правами iot:view и iot:control.
                Client ID и client secret приложению не нужны — не вставляй secret в PAI.

                Где взять токен:
                • Его выдаёт OAuth-приложение или сервис авторизации Яндекса с доступом
                  к умному дому. Для личной проверки можно использовать debug-токен.
                • Убедись, что в токене включены оба scope: iot:view (чтение) и
                  iot:control (управление). Без них API вернёт 403.
                • Токен — секрет. Не отправляй его в чат, скриншоты или GitHub.

                Подключение:
                1. Настройки → Дом (если пункта нет — включи навык «Дом» в Магазине навыков).
                2. Шестерёнка «Настройки сети» в правом верхнем углу.
                3. Прокрути вниз до «Авторизация производителей» → Yandex Smart Home.
                4. Вставь OAuth-токен и нажми «Сохранить и синхронизировать».
                5. После синхронизации открой Дом. В фильтре источников появятся
                   «Все источники / Wi-Fi / Yandex».

                Что синхронизируется:
                • устройства: лампы, розетки, станции, телевизоры, климат, датчики;
                • сценарии — отдельной секцией «Сценарии»;
                • группы — best-effort, если они есть в аккаунте.

                Важно:
                • Yandex-устройства облачные: без интернета они недоступны.
                • Токен хранится зашифрованным через Android Keystore.
                • Если API вернул 401 — это не access token или он истёк.
                • Если 403 — не хватает scope iot:view/iot:control; перевыпусти токен.
                • Для сценариев и комнат нажми «Синхронизировать» после изменений в Яндексе.
            """.trimIndent(),
            bodyEn = """
                You need an OAuth access token with iot:view and iot:control scopes.
                PAI does not need a client ID or client secret — never paste the secret here.

                Where to get the token:
                • A Yandex OAuth app or authorization service with smart-home access issues it.
                  A debug token is fine for personal testing.
                • Make sure both scopes are enabled: iot:view (read) and iot:control (control).
                  Without them the API returns 403.
                • The token is a secret. Do not send it to chat, screenshots or GitHub.

                Connect:
                1. Settings → Home (if missing, enable the Home skill in the Skill Store).
                2. Gear "Network settings" in the top-right corner.
                3. Scroll down to "Manufacturer authorization" → Yandex Smart Home.
                4. Paste the OAuth token and tap "Save and sync".
                5. Open Home. The source filter will show "All sources / Wi-Fi / Yandex".

                What syncs:
                • devices: lights, sockets, speakers, TVs, climate, sensors;
                • scenarios in a separate "Scenarios" section;
                • groups as best-effort if your account has them.

                Important:
                • Yandex devices are cloud-only; they do not work without internet.
                • The token is encrypted with Android Keystore.
                • 401 means the value is not an access token or it expired.
                • 403 means iot:view/iot:control is missing; reissue the token.
                • Tap "Sync" after changing rooms or scenarios in Yandex.
            """.trimIndent()
        ),
        HelpArticle(
            id = "xiaomi",
            category = HelpCategory.SMART_HOME,
            route = "manufacturer_settings",
            keywords = listOf(
                "xiaomi", "сяоми", "ксиоми", "miio", "mi home", "токен", "token",
                "увлажн", "увлажнитель", "пылес", "пылесос", "робот", "roborock",
                "humidifier", "vacuum", "настро", "подключ"
            ),
            titleRu = "Xiaomi и MiIO-токены",
            titleEn = "Xiaomi and MiIO tokens",
            summaryRu = "Где взять 32-символьный токен и как подключить увлажнитель или пылесос.",
            summaryEn = "Where to get the 32-character token and connect a humidifier or vacuum.",
            bodyRu = """
                Xiaomi-устройствам нужен локальный MiIO-токен — 32 шестнадцатеричных символа.
                PAI не просит пароль от аккаунта Xiaomi и не отправляет токен в облако.

                Где взять токен:
                • Через открытый инструмент Xiaomi Cloud Tokens Extractor по своему аккаунту
                  Xiaomi (он показывает токены устройств).
                • Либо из Mi Home на устройстве с root, если ты понимаешь риски.
                • Токен — секрет. Не отправляй его в чат и не коммить в Git.

                Подключение:
                1. Подключи телефон к той же Wi-Fi-сети, что и устройство.
                2. Настройки → Дом → просканируй сеть, чтобы PAI увидел устройство.
                3. Дом → шестерёнка «Настройки сети» → вниз до
                   «Авторизация производителей» → карточка Xiaomi.
                4. Для каждого устройства вставь свой токен и нажми «Сохранить».
                5. Вернись в Дом и проверь статус устройства.

                Если устройств несколько:
                • токен хранится отдельно для каждого устройства;
                • можно ввести токены для увлажнителя и пылесоса независимо.

                Если устройство недоступно:
                • проверь IP и токен (чужой токен даёт timeout);
                • устройство должно быть в той же подсети, без изоляции клиентов;
                • увлажнители Xiaomi бывают MIoT-only — PAI поддерживает ca7/ca6/ca4
                  и legacy-модели, для неизвестной модели доступны только чтение и питание;
                • перезапусти сканирование, если IP изменился.

                Важно: токен Xiaomi хранится локально в конфигурации устройства.
                Относись к нему как к паролю и не делай бэкапы в недоверенные места.
            """.trimIndent(),
            bodyEn = """
                Xiaomi devices need a local MiIO token — 32 hexadecimal characters.
                PAI never asks for your Xiaomi account password and does not send the token
                to the cloud.

                Where to get the token:
                • Use the open-source Xiaomi Cloud Tokens Extractor with your own Xiaomi account
                  (it lists device tokens).
                • Or read it from Mi Home on a rooted device if you understand the risks.
                • The token is a secret. Do not send it to chat or commit it to Git.

                Connect:
                1. Put the phone on the same Wi-Fi network as the device.
                2. Settings → Home → scan the network so PAI discovers the device.
                3. Home → gear "Network settings" → scroll to
                   "Manufacturer authorization" → Xiaomi card.
                4. Paste each device's token and tap "Save".
                5. Return to Home and check the device status.

                Multiple devices:
                • the token is stored per device;
                • humidifier and vacuum tokens are independent.

                If the device is unavailable:
                • check the IP and token (a wrong token times out);
                • keep the device on the same subnet without client isolation;
                • some Xiaomi humidifiers are MIoT-only — PAI supports ca7/ca6/ca4 and
                  legacy models; unknown models are read-only with power control;
                • rescan if the device IP changed.

                Important: the Xiaomi token is stored locally in the device config.
                Treat it like a password and do not back it up to untrusted places.
            """.trimIndent()
        ),
        HelpArticle(
            id = "home_screen",
            category = HelpCategory.SMART_HOME,
            route = "home_dashboard",
            keywords = listOf(
                "дом", "home", "комнат", "room", "сканир", "scan", "радар", "radar",
                "ламп", "люстр", "свет", "light", "устройств", "device", "источник", "source",
                "yandex", "wi-fi", "wifi"
            ),
            titleRu = "Экран «Дом»",
            titleEn = "Home screen",
            summaryRu = "Сканирование, комнаты, группы ламп и источники устройств.",
            summaryEn = "Scanning, rooms, lamp groups and device sources.",
            bodyRu = """
                Экран «Дом» показывает устройства текущей Wi-Fi-сети и облачные источники.
                Если пункта «Дом» нет в настройках, включи навык «Дом» в Магазине навыков.

                Основное:
                • «Сканировать» — ищет устройства в локальной сети. Обычный скан быстрый;
                  глубокий скан включает дополнительные порты.
                • Радар показывает найденные устройства и их состояние.
                • Фильтр комнат появляется, когда у устройств есть комнаты.
                • Нажми на устройство, чтобы включить/выключить, изменить яркость или цвет,
                  переименовать, назначить комнату или удалить из памяти.
                • «Группы ламп» объединяют несколько ламп в люстру/светильник и управляют
                  ими одной командой.

                Источники:
                • «Все источники» — локальные и облачные устройства вместе.
                • «Wi-Fi» — только устройства локальной сети.
                • «Yandex» — устройства и сценарии Yandex Smart Home.

                Полезно знать:
                • два устройства с одинаковым именем — не обязательно дубликат: это могут быть
                  разные устройства с разными ID;
                • удаление убирает устройство из памяти PAI, но не из сети;
                • после повторного скана удалённое устройство может появиться снова;
                • локальные устройства работают без интернета, Yandex — только онлайн.
            """.trimIndent(),
            bodyEn = """
                The Home screen shows devices on the current Wi-Fi network and cloud sources.
                If Settings has no Home item, enable the Home skill in the Skill Store.

                Basics:
                • "Scan" discovers local devices. A normal scan is fast; a deep scan checks
                  extra ports.
                • The radar shows discovered devices and their state.
                • Room filters appear when devices have rooms.
                • Tap a device to power it, change brightness or color, rename it, assign a
                  room, or remove it from memory.
                • "Lamp groups" combine several lamps into one chandelier/fixture and control
                  them together.

                Sources:
                • "All sources" — local and cloud devices together.
                • "Wi-Fi" — local network devices only.
                • "Yandex" — Yandex Smart Home devices and scenarios.

                Good to know:
                • two devices with the same name are not necessarily duplicates; they may be
                  different devices with different IDs;
                • deleting removes the device from PAI memory, not from the network;
                • a deleted device may reappear after a new scan;
                • local devices work offline; Yandex requires internet.
            """.trimIndent()
        ),
        HelpArticle(
            id = "router",
            category = HelpCategory.SMART_HOME,
            route = "router_settings",
            keywords = listOf(
                "роутер", "router", "keenetic", "asus", "openwrt", "mikrotik", "tp-link",
                "d-link", "fritz", "unifi", "пароль", "password", "сеть", "network",
                "arp", "vendor", "вендор"
            ),
            titleRu = "Роутер и настройки сети",
            titleEn = "Router and network settings",
            summaryRu = "Зачем нужен пароль роутера и как выбрать производителя.",
            summaryEn = "Why a router password is needed and how to pick a vendor.",
            bodyRu = """
                Пароль роутера нужен только для чтения ARP-таблицы — так PAI быстрее
                находит устройства и их MAC-адреса. Без него сканирование тоже работает,
                но медленнее и менее точно.

                Где настроить:
                1. Дом → шестерёнка «Настройки сети».
                2. Выбери производителя: Auto, TP-Link, Keenetic, ASUS, D-Link, OpenWrt,
                   MikroTik, FRITZ!Box, UniFi.
                3. Укажи IP, логин и пароль роутера, сохрани и проверь подключение.

                Что важно:
                • профиль хранится отдельно для каждой Wi-Fi-сети (SSID);
                • Auto определяет вендора по ответу роутера;
                • если роутер не поддерживается, остаются UPnP/SNMP и обычное сканирование;
                • пароль хранится локально; не отправляй его в чат;
                • SSH, бинарный RouterOS API и SNMP v3 не поддерживаются.

                На этом же экране внизу находится «Авторизация производителей»
                для Yandex и Xiaomi.
            """.trimIndent(),
            bodyEn = """
                The router password is only used to read the ARP table, so PAI can find
                devices and MAC addresses faster. Scanning still works without it, but it is
                slower and less precise.

                Where to configure:
                1. Home → gear "Network settings".
                2. Pick a vendor: Auto, TP-Link, Keenetic, ASUS, D-Link, OpenWrt, MikroTik,
                   FRITZ!Box, UniFi.
                3. Enter the router IP, username and password, save and test.

                Important:
                • the profile is stored per Wi-Fi network (SSID);
                • Auto detects the vendor from the router response;
                • unsupported routers still have UPnP/SNMP and normal scanning;
                • the password stays local; do not send it to chat;
                • SSH, binary RouterOS API and SNMP v3 are not supported.

                The "Manufacturer authorization" section for Yandex and Xiaomi is at the
                bottom of the same screen.
            """.trimIndent()
        ),
        HelpArticle(
            id = "home_assistant",
            category = HelpCategory.SMART_HOME,
            route = "router_settings",
            keywords = listOf(
                "home assistant", "homeassistant", "ha", "url", "токен", "token",
                "долгоживущий", "long-lived", "сущност", "entity", "шлюз", "gateway"
            ),
            titleRu = "Home Assistant",
            titleEn = "Home Assistant",
            summaryRu = "Подключение локального или внешнего Home Assistant.",
            summaryEn = "Connecting a local or remote Home Assistant.",
            bodyRu = """
                Home Assistant — необязательный шлюз. Он нужен, если устройство уже
                подключено к HA и ты хочешь управлять им через PAI.

                Подключение:
                1. Дом → шестерёнка «Настройки сети».
                2. Найди карточку Home Assistant.
                3. Укажи URL (например, http://192.168.1.10:8123) и долгоживущий токен.
                4. Сохрани и проверь подключение.

                Важно:
                • локальный HA должен быть доступен по Wi-Fi;
                • самоподписанный HTTPS может не подключиться — локальный HTTP надёжнее;
                • токен — секрет, не отправляй его в чат;
                • сначала используй локальное управление Home, HA — для устройств,
                  которых нет в локальном списке.
            """.trimIndent(),
            bodyEn = """
                Home Assistant is an optional gateway. Use it when a device is already
                connected to HA and you want to control it through PAI.

                Connect:
                1. Home → gear "Network settings".
                2. Find the Home Assistant card.
                3. Enter the URL (for example http://192.168.1.10:8123) and a long-lived token.
                4. Save and test the connection.

                Important:
                • a local HA must be reachable over Wi-Fi;
                • self-signed HTTPS may fail — local HTTP is more reliable;
                • the token is a secret; do not send it to chat;
                • use local Home control first; HA is for devices that exist only there.
            """.trimIndent()
        ),
        HelpArticle(
            id = "ai_providers",
            category = HelpCategory.AI,
            route = "provider_settings",
            keywords = listOf(
                "провайдер", "provider", "api", "ключ", "key", "deepseek", "openai",
                "openrouter", "ollama", "litert", "модель", "model", "smart router",
                "роутер", "router", "настро", "подключ"
            ),
            titleRu = "AI-провайдеры и модели",
            titleEn = "AI providers and models",
            summaryRu = "Ключи API, локальные модели, Smart Router и роли.",
            summaryEn = "API keys, local models, Smart Router and roles.",
            bodyRu = """
                Где настроить: Настройки → AI провайдеры.

                Облачные провайдеры:
                • DeepSeek, OpenAI, OpenRouter или совместимый endpoint;
                • нужен API-ключ, модель и иногда base URL;
                • ключ хранится локально — не отправляй его в чат и не коммить в Git.

                Локальные модели:
                • Ollama — на компьютере в той же сети;
                • LiteRT — модель скачивается на телефон и работает без интернета;
                • локальная модель знает меньше инструментов и хуже справляется
                  со сложными задачами.

                Smart Router:
                • Настройки → Smart Router;
                • решает, отправить запрос в облако или локально;
                • можно указать порог сложности и fallback при ошибке сети.

                Роли:
                • Настройки → AI роли;
                • разные системные роли для чата и задач.

                Если провайдер не отвечает, проверь ключ, баланс, base URL и интернет.
            """.trimIndent(),
            bodyEn = """
                Where: Settings → AI providers.

                Cloud providers:
                • DeepSeek, OpenAI, OpenRouter or a compatible endpoint;
                • you need an API key, model and sometimes a base URL;
                • the key is stored locally — do not send it to chat or commit it to Git.

                Local models:
                • Ollama — runs on a computer on the same network;
                • LiteRT — downloaded to the phone and works offline;
                • a local model knows fewer tools and handles complex tasks worse.

                Smart Router:
                • Settings → Smart Router;
                • decides whether to use cloud or local inference;
                • supports a complexity threshold and network-error fallback.

                Roles:
                • Settings → AI roles;
                • separate system roles for chat and tasks.

                If a provider does not respond, check the key, balance, base URL and internet.
            """.trimIndent()
        ),
        HelpArticle(
            id = "mqtt",
            category = HelpCategory.SMART_HOME,
            route = "mqtt_settings",
            keywords = listOf(
                "mqtt", "брокер", "broker", "топик", "topic", "mosquitto", "zigbee2mqtt",
                "tasmota mqtt", "home assistant mqtt", "tls", "qos", "retain",
                "умный дом", "smart home", "лампа", "light"
            ),
            titleRu = "MQTT умный дом",
            titleEn = "MQTT smart home",
            summaryRu = "Брокер, топики команд и состояния, яркость и привязки устройств.",
            summaryEn = "Broker, command/state topics, brightness and device bindings.",
            bodyRu = """
                MQTT позволяет управлять устройствами через брокер, даже если сканер
                не определил их протокол.

                Подключение брокера:
                1. Дом → шестерёнка «Настройки сети» → карточка «MQTT умный дом».
                2. Укажите хост и порт: 1883 для tcp:// или 8883 для TLS.
                3. Включите TLS, если брокер использует ssl://.
                4. При необходимости заполните логин, пароль и Client ID.
                5. Нажмите «Сохранить», затем «Подключиться». Статус появится в карточке.

                Привязка устройства:
                • «Добавить» → выберите устройство из умного дома или введите его IP;
                • command topic — куда публиковать команды, например home/lamp/set;
                • state topic — откуда читать состояние для проверки и статуса;
                • payload «вкл»/«выкл» — обычно ON и OFF;
                • brightness topic и шаблон, где {value} заменяется на яркость 0–100;
                • QoS 0–2 и retain включайте, если так настроено у устройства.

                Как это работает:
                • явная MQTT-привязка имеет приоритет над протоколом, который определил сканер;
                • агент публикует команду и, если задан state topic, проверяет результат;
                • яркость и статус читаются из state-топика; поддерживаются ON/OFF,
                  true/false, 1/0 и JSON с полями state и brightness.

                Безопасность:
                • пароль хранится зашифрованным через Android Keystore;
                • не используйте публичные брокеры без TLS и пароля;
                • не вставляйте пароль в название устройства или топик.

                Если подключение не удалось, проверьте хост/порт, TLS, логин и пароль.
                Ошибка появится в карточке брокера.
            """.trimIndent(),
            bodyEn = """
                MQTT lets you control devices through a broker even when the scanner
                could not identify their protocol.

                Connect a broker:
                1. Home → gear "Network settings" → "MQTT smart home" card.
                2. Enter host and port: 1883 for tcp:// or 8883 for TLS.
                3. Enable TLS if the broker uses ssl://.
                4. Fill in username, password and Client ID if required.
                5. Tap "Save", then "Connect". The status appears in the card.

                Bind a device:
                • "Add" → pick a smart-home device or enter its IP;
                • command topic — where commands are published, e.g. home/lamp/set;
                • state topic — where state is read for verification and status;
                • on/off payloads — usually ON and OFF;
                • brightness topic and template where {value} becomes brightness 0–100;
                • set QoS 0–2 and retain to match your device configuration.

                How it works:
                • an explicit MQTT binding takes precedence over the scanner-detected protocol;
                • the agent publishes the command and verifies the result when a state topic is set;
                • brightness and status are read from the state topic; ON/OFF, true/false,
                  1/0 and JSON with state and brightness fields are supported.

                Security:
                • the password is encrypted with Android Keystore;
                • do not use public brokers without TLS and a password;
                • never put the password into a device name or topic.

                If connection fails, check host/port, TLS, username and password.
                The error is shown in the broker card.
            """.trimIndent()
        ),
        HelpArticle(
            id = "mcp",
            category = HelpCategory.AI,
            route = "mcp_servers",
            keywords = listOf(
                "mcp", "model context protocol", "сервер инструмент", "tools server",
                "внешние инструменты", "external tools", "streamable http"
            ),
            titleRu = "MCP-серверы",
            titleEn = "MCP servers",
            summaryRu = "Подключение внешних инструментов по Model Context Protocol.",
            summaryEn = "Connect external tools via the Model Context Protocol.",
            bodyRu = """
                MCP — протокол, по которому агент получает инструменты с внешнего сервера.

                Как подключить:
                • Настройки → MCP-серверы → «Добавить сервер»;
                • укажите название, URL вида https://example.com/mcp;
                • при необходимости задайте заголовок авторизации (обычно Authorization)
                  и значение (например, Bearer … или API-ключ);
                • если сервер использует OAuth (например, HuggingFace), включите OAuth
                  в редакторе и нажмите «Подключить»: приложение найдёт метаданные,
                  зарегистрирует клиент, выполнит PKCE и сохранит токены зашифрованно;
                • сохраните — приложение подключится, вызовет tools/list и покажет инструменты;
                • кнопка «Обновить» перечитывает список инструментов.

                Поддерживается Streamable HTTP: JSON-ответы и text/event-stream.
                Локальные stdio-серверы на Android не запускаются.

                Безопасность:
                • токен хранится зашифрованным через Android Keystore;
                • не вставляйте токен в URL — используйте заголовок авторизации;
                • используйте HTTPS; HTTP допустим только в доверенной локальной сети;
                • MCP-инструменты считаются внешними действиями и требуют подтверждения,
                  если политика задачи или глобальные настройки не разрешают их автоматически.

                Ограничения:
                • сервер должен поддерживать Streamable HTTP;
                • текстовые результаты показываются агенту; изображения сохраняются и отображаются в чате;
                • при ошибке 401/403 проверьте заголовок и токен или переподключите OAuth.
            """.trimIndent(),
            bodyEn = """
                MCP is a protocol that gives the agent tools from an external server.

                How to connect:
                • Settings → MCP servers → "Add server";
                • enter a name and a URL such as https://example.com/mcp;
                • optionally set the authorization header (usually Authorization) and its value
                  (for example, Bearer … or an API key);
                • if the server uses OAuth (HuggingFace, for example), enable OAuth in the
                  editor and tap "Connect": the app discovers metadata, registers a client,
                  performs PKCE and stores the tokens encrypted;
                • save — the app connects, calls tools/list and shows the discovered tools;
                • "Refresh" reloads the tool list.

                Streamable HTTP is supported: JSON responses and text/event-stream.
                Local stdio servers cannot be launched on Android.

                Security:
                • the token is stored encrypted with Android Keystore;
                • do not put the token in the URL — use an authorization header;
                • use HTTPS; plain HTTP only on a trusted local network;
                • MCP tools are treated as external actions and require approval unless the
                  task policy or global settings allow them automatically.

                Limits:
                • the server must support Streamable HTTP;
                • text results are shown to the agent; images are saved and displayed in chat;
                • on 401/403 check the header and token or reconnect OAuth.
            """.trimIndent()
        ),
        HelpArticle(
            id = "telegram",
            category = HelpCategory.AI,
            route = "telegram_settings",
            keywords = listOf(
                "telegram", "телеграм", "бот", "bot", "botfather", "chat_id",
                "удалённое управление", "remote control"
            ),
            titleRu = "Telegram-бот",
            titleEn = "Telegram bot",
            summaryRu = "Управление PAI из Telegram с allowlist чатов.",
            summaryEn = "Control PAI from Telegram with a chat allowlist.",
            bodyRu = """
                Настройки → Telegram-бот.
                1. Создайте бота у @BotFather и скопируйте токен.
                2. Вставьте токен, добавьте chat_id в allowlist и нажмите «Сохранить и запустить».
                3. Если написать боту без allowlist, он ответит вашим chat_id — добавьте его.

                Безопасность:
                • токен хранится зашифрованным и не пишется в логи;
                • отвечает только чатам из allowlist;
                • опасные действия не подтверждаются из Telegram — откройте приложение PAI;
                • голосовые сообщения скачиваются и распознаются локально/через STT.

                Остановить: кнопка в уведомлении или «Остановить» в настройках.
            """.trimIndent(),
            bodyEn = """
                Settings → Telegram bot.
                1. Create a bot via @BotFather and copy the token.
                2. Paste the token, add chat_ids to the allowlist and tap "Save and start".
                3. If you message the bot without an allowlist entry, it replies with your chat_id.

                Security:
                • the token is stored encrypted and never logged;
                • only allowlisted chats are served;
                • dangerous actions are not approved from Telegram — open the PAI app;
                • voice messages are downloaded and transcribed locally or via STT.

                Stop: the notification action or "Stop" in settings.
            """.trimIndent()
        ),
        HelpArticle(
            id = "agent_files",
            category = HelpCategory.SYSTEM,
            route = "files",
            keywords = listOf(
                "файлы", "файлы агента", "workspace", "рабочая папка", "file manager",
                "agent files", "папка", "folder", "аудио", "audio", "заметки встречи",
                "meeting notes", "транскрипт", "transcript"
            ),
            titleRu = "Файлы агента",
            titleEn = "Agent files",
            summaryRu = "Просмотр рабочей папки, аудио, заметок и отчётов.",
            summaryEn = "Browse the workspace, audio, notes and reports.",
            bodyRu = """
                Настройки → Файлы агента открывают рабочую папку workspace.
                В ней лежат всё, что создал агент:
                • documents/ — документы;
                • reports/ — отчёты;
                • audio/ — записи .m4a;
                • audio/meetings/ — заметки встреч .md;
                • audio/transcripts/ — транскрипты сохранённых записей;
                • projects/ — проекты;
                • incoming/ — файлы, приложенные к сообщениям.

                Как пользоваться:
                • нажмите на папку, чтобы войти; «Наверх» возвращает к родителю;
                • текст, Markdown, JSON и CSV открываются во встроенном просмотре;
                • аудио, PDF и документы открываются во внешнем приложении;
                • размер и дата файла видны в списке.

                Агент использует тот же workspace через file_system:
                «покажи структуру папок» → tree, «найди файл …» → list_files.
                Удаление и перезапись идут через корзину .pai_trash и обратимы,
                пока вы не очистите её.
            """.trimIndent(),
            bodyEn = """
                Settings → Agent files opens the workspace folder.
                It contains everything the agent creates:
                • documents/ — documents;
                • reports/ — reports;
                • audio/ — .m4a recordings;
                • audio/meetings/ — meeting notes (.md);
                • audio/transcripts/ — transcripts of saved recordings;
                • projects/ — projects;
                • incoming/ — files attached to messages.

                How to use:
                • tap a folder to enter; "Up" returns to the parent;
                • text, Markdown, JSON and CSV open in the built-in preview;
                • audio, PDF and documents open in another app;
                • size and modification date are shown in the list.

                The agent uses the same workspace through file_system:
                "show the folder tree" → tree, "find the file …" → list_files.
                Deletes and overwrites go through .pai_trash and remain reversible
                until you empty it.
            """.trimIndent()
        ),
        HelpArticle(
            id = "research",
            category = HelpCategory.AI,
            route = "research",
            keywords = listOf(
                "research", "исследование", "исследуй", "глубокое исследование",
                "deep research", "отчёт", "report", "обзор рынка", "market research",
                "источники", "sources", "цитаты", "citations", "аналитика"
            ),
            titleRu = "Глубокие исследования",
            titleEn = "Deep research",
            summaryRu = "Многораундовый поиск, доказательства, цитаты и отчёт в MD/HTML/DOCX/PPTX/PDF/XLSX.",
            summaryEn = "Multi-round search, evidence, citations and MD/HTML/DOCX/PPTX/PDF/XLSX reports.",
            bodyRu = """
                Глубокое исследование — отдельный фоновый процесс, а не один ответ модели.

                Как запустить:
                • Чаты → «+» → «Исследование» → «Новое исследование»;
                • или попросите агента: «исследуй рынок … и подготовь отчёт»;
                • выберите глубину: Быстро, Стандарт или Глубоко;
                • отметьте форматы: MD, HTML, DOCX, PPTX, PDF, XLSX.

                Что происходит:
                1. Запрос разбивается на подвопросы.
                2. Агент выполняет несколько раундов веб-поиска.
                3. Страницы загружаются и сохраняются как источники.
                4. Из источников извлекаются цитаты и утверждения.
                5. Проверяется покрытие вопросов; при нехватке данных выполняются новые запросы.
                6. Строится структура отчёта и черновик с номерами источников.
                7. Файл перечитывается и экспортируется в выбранные форматы.

                Во время работы можно закрыть экран: исследование продолжится в фоне.
                На карточке видны этап, прогресс, число источников и доказательств.
                Готовые отчёты открываются кнопками форматов.

                Ограничения:
                • качество зависит от доступных открытых источников и веб-поиска;
                • платные и закрытые страницы могут не загрузиться;
                • итоговый аналитический проход выполняется AI; без провайдера доступен резервный отчёт по цитатам.
            """.trimIndent(),
            bodyEn = """
                Deep research is a separate background process, not a single model answer.

                Start it:
                • Chats → "+" → "Research" → "New research";
                • or ask the agent: "research the market for … and prepare a report";
                • choose depth: Quick, Standard or Deep;
                • select formats: MD, HTML, DOCX, PPTX, PDF, XLSX.

                What happens:
                1. The request is split into subquestions.
                2. The agent runs several web search rounds.
                3. Pages are fetched and saved as sources.
                4. Quotes and claims are extracted from the sources.
                5. Coverage is checked; more queries run when data is missing.
                6. An outline and a cited draft report are built.
                7. The file is re-opened and exported to the selected formats.

                You can close the screen: research continues in the background.
                The card shows the stage, progress, source and evidence counts.
                Finished reports open with the format buttons.

                Limits:
                • quality depends on available open sources and web search;
                • paywalled/private pages may not load;
                • the final analytical pass uses AI; without a provider a fallback cited report is generated.
            """.trimIndent()
        ),
        HelpArticle(
            id = "office",
            category = HelpCategory.DATA,
            route = null,
            keywords = listOf(
                "office", "excel", "xlsx", "word", "docx", "powerpoint", "pptx",
                "таблиц", "таблица", "документ", "презентац", "слайд", "отчёт", "report",
                "create spreadsheet", "presentation", "document"
            ),
            titleRu = "Office-документы",
            titleEn = "Office documents",
            summaryRu = "Excel, Word и PowerPoint: создание, чтение, дополнение и проверка.",
            summaryEn = "Excel, Word and PowerPoint: create, read, append and verify.",
            bodyRu = """
                Агент создаёт документы через навык office по типизированной спецификации.

                Что поддерживается:
                • Excel — листы, колонки, строки, точное количество строк, чтение листа/диапазона;
                • Word — разделы, абзацы, списки и таблицы;
                • PowerPoint — слайды с заголовком, подзаголовком и тезисами;
                • операции create / read / append / edit.

                Примеры запросов:
                • «создай Excel с 10 вымышленными организациями и годами их создания»;
                • «прочитай лист Продажи из отчёта.xlsx»;
                • «добавь в документ раздел с выводами»;
                • «сделай презентацию на 5 слайдов по проекту».

                Как это работает:
                • формат и структура определяются по смыслу запроса;
                • если указано точное число строк или слайдов, оно проверяется после записи;
                • файл сохраняется в workspace или Documents/Office;
                • после создания агент перечитывает файл и проверяет строки, разделы, таблицы или слайды.

                Ограничение: PPTX собирается по встроенному шаблону; произвольные темы и анимации не поддерживаются.
            """.trimIndent(),
            bodyEn = """
                The agent creates documents through the office skill using a typed specification.

                Supported:
                • Excel — sheets, columns, rows, exact row count, reading a sheet/range;
                • Word — sections, paragraphs, lists and tables;
                • PowerPoint — slides with title, subtitle and bullets;
                • operations create / read / append / edit.

                Example requests:
                • "create an Excel file with 10 fictional organizations and their founding years";
                • "read the Sales sheet from report.xlsx";
                • "add a conclusions section to the document";
                • "make a 5-slide presentation about the project".

                How it works:
                • format and structure are chosen from the meaning of the request;
                • an explicit row or slide count is verified after writing;
                • the file is saved in the workspace or Documents/Office;
                • after creation the agent re-opens the file and checks rows, sections, tables or slides.

                Limit: PPTX is built from the bundled template; arbitrary themes and animations are not supported.
            """.trimIndent()
        ),
        HelpArticle(
            id = "memory",
            category = HelpCategory.DATA,
            route = "memory_management",
            keywords = listOf(
                "память", "memory", "факт", "fact", "запомн", "remember", "экспорт",
                "export", "импорт", "import", "граф", "graph", "дневн", "daily",
                "профиль", "profile"
            ),
            titleRu = "Память",
            titleEn = "Memory",
            summaryRu = "Факты, дневные записи, граф связей и экспорт/импорт.",
            summaryEn = "Facts, daily notes, relationship graph and export/import.",
            bodyRu = """
                PAI хранит долговременную память и дневные записи.

                Как пользоваться:
                • скажи «запомни, что…» — агент сохранит факт;
                • спроси «что ты знаешь обо мне» — агент найдёт профиль и связи;
                • Настройки → Управление памятью — список фактов, поиск, редактирование,
                  удаление, дневные записи и граф людей/событий;
                • там же есть экспорт и импорт в Markdown.

                Категории:
                • личная информация, контакты, предпочтения, места, события;
                • у фактов есть область видимости и уверенность.

                Важно:
                • память хранится на телефоне;
                • перед экспортом проверь, нет ли в тексте секретов;
                • удаление факта необратимо;
                • дневные записи создаются автоматически, их можно просматривать.
            """.trimIndent(),
            bodyEn = """
                PAI keeps long-term memory and daily notes.

                How to use:
                • say "remember that…" — the agent saves a fact;
                • ask "what do you know about me" — the agent searches the profile and links;
                • Settings → Memory management — facts, search, edit, delete, daily notes and
                  the people/event graph;
                • export and import are available there in Markdown.

                Categories:
                • personal info, contacts, preferences, places, events;
                • facts have scope and confidence.

                Important:
                • memory is stored on the phone;
                • check for secrets before exporting;
                • deleting a fact is irreversible;
                • daily notes are created automatically and can be browsed.
            """.trimIndent()
        ),
        HelpArticle(
            id = "rag",
            category = HelpCategory.DATA,
            route = "rag_documents",
            keywords = listOf(
                "rag", "документ", "document", "заметк", "note", "файл", "file",
                "индекс", "index", "поиск по документ", "search documents", "цитат", "quote"
            ),
            titleRu = "Документы и заметки (RAG)",
            titleEn = "Documents and notes (RAG)",
            summaryRu = "Локальный поиск по текстовым файлам и памяти.",
            summaryEn = "Local search over text files and memory.",
            bodyRu = """
                RAG — локальный индекс документов и заметок.

                Как пользоваться:
                • Настройки → Документы и заметки;
                • «Добавить файл» — выбрать текстовый файл;
                • «Индексировать память» — добавить факты и дневные записи;
                • «Индексировать папку» — папка внутри workspace: documents, projects,
                  reports или data;
                • спроси агента «найди в документах…» или «что сказано про…» — он вызовет
                  навык rag и ответит по найденным фрагментам;
                • автопоиск включён по умолчанию: если запрос содержит слова из
                  проиндексированных файлов, лучшие фрагменты добавляются в контекст
                  ответа; переключатель «Искать в документах автоматически» находится
                  на экране RAG;
                • follow-up вроде «а как его установить?» ищется вместе с предыдущим
                  диалогом, чтобы понять, о чём речь;
                • если локальные документы уже содержат ответ, агент отвечает по ним,
                  а не уходит в веб-поиск.

                Форматы: txt, md, markdown, csv, json, xml, log, yml, yaml, html,
                pdf, docx, xlsx. Текстовые файлы — до 2 МБ, PDF/DOCX/XLSX — до 15 МБ.
                Во фрагментах PDF сохраняется номер страницы («стр. N»), у XLSX —
                название листа.

                Приватность:
                • индекс и ранжирование работают на телефоне;
                • найденные фрагменты отправляются выбранному AI-провайдеру только
                  когда модель готовит ответ;
                • при локальной модели фрагменты остаются на устройстве;
                • удаление документа из индекса не удаляет исходный файл.
            """.trimIndent(),
            bodyEn = """
                RAG is a local index of documents and notes.

                How to use:
                • Settings → Documents and notes;
                • "Add file" — pick a text file;
                • "Index memory" — add facts and daily notes;
                • "Index folder" — a folder inside the workspace: documents, projects,
                  reports or data;
                • ask the agent "find in my documents…" or "what is said about…" — it calls
                  the rag skill and answers from the retrieved fragments;
                • automatic retrieval is on by default: when a query mentions words from
                  indexed files, the best fragments are added to the answer context;
                  the "Search documents automatically" switch is on the RAG screen;
                • follow-ups like "how do I install it?" are searched together with the
                  previous dialogue so the subject is clear;
                • when local documents already contain the answer, the agent answers
                  from them instead of going to web search.

                Formats: txt, md, markdown, csv, json, xml, log, yml, yaml, html,
                pdf, docx, xlsx. Text files up to 2 MB, PDF/DOCX/XLSX up to 15 MB.
                PDF fragments keep the page number ("page N"), XLSX keeps the sheet name.

                Privacy:
                • indexing and ranking run on the phone;
                • retrieved fragments go to the selected AI provider only when the model
                  prepares an answer;
                • with a local model the fragments stay on the device;
                • removing a document from the index does not delete the source file.
            """.trimIndent()
        ),
        HelpArticle(
            id = "scheduler",
            category = HelpCategory.DATA,
            route = "scheduler_tasks",
            keywords = listOf(
                "планировщик", "scheduler", "напомн", "напоминан", "reminder", "задач",
                "task", "cron", "таймер", "timer", "кажд", "every", "расписан"
            ),
            titleRu = "Напоминания и задачи",
            titleEn = "Reminders and tasks",
            summaryRu = "Разовые напоминания, повторы и cron-задачи.",
            summaryEn = "One-time reminders, repeating tasks and cron jobs.",
            bodyRu = """
                Планировщик запускает задачи по времени и умеет повторять их.

                Примеры:
                • «напомни через 20 минут выключить плиту»;
                • «каждое утро в 8:00 присылай погоду»;
                • «каждые 30 минут проверяй почту».

                Где смотреть:
                • Настройки → Запланированные задачи — список, запуск, удаление;
                • в чате агент подтвердит создание задачи.

                Важно:
                • точные будильники зависят от разрешения Android и оптимизации батареи;
                • при убитом процессе доставка может задержаться;
                • WorkManager не гарантирует секундную точность;
                • повторяющиеся задачи могут создать несколько записей — проверяй список;
                • у задачи есть режим подтверждений: «Спрашивать», «Баланс» или «Автономно»;
                • если действие требует подтверждения, приходит уведомление «Разрешить / Отклонить»;
                • после «Разрешить» задача продолжается с ожидавшего шага, а не начинается заново.
            """.trimIndent(),
            bodyEn = """
                The scheduler runs tasks by time and can repeat them.

                Examples:
                • "remind me in 20 minutes to turn off the stove";
                • "every morning at 8:00 send me the weather";
                • "check email every 30 minutes".

                Where to look:
                • Settings → Scheduled tasks — list, run now, delete;
                • the agent confirms task creation in chat.

                Important:
                • exact alarms depend on Android permission and battery optimization;
                • delivery may be delayed if the process is killed;
                • WorkManager does not guarantee second-level precision;
                • repeating tasks can create multiple entries — check the list;
                • each task has an approval mode: Ask, Balanced or Autonomous;
                • if an action needs approval, a notification with Allow / Decline appears;
                • after Allow the task resumes from the pending step instead of starting over.
            """.trimIndent()
        ),
        HelpArticle(
            id = "proactive",
            category = HelpCategory.SYSTEM,
            route = "proactive_settings",
            keywords = listOf(
                "проактив", "proactive", "уведомлен", "notification", "батаре", "battery",
                "тихие часы", "quiet", "дайджест", "digest", "подсказк", "suggestion"
            ),
            titleRu = "Проактивный режим",
            titleEn = "Proactive mode",
            summaryRu = "Подсказки о батарее, календаре и уведомлениях.",
            summaryEn = "Battery, calendar and notification suggestions.",
            bodyRu = """
                Проактивный режим сам предлагает полезные действия.

                Где настроить: Настройки → Проактивный режим.

                Что можно включить:
                • предупреждения о низкой батарее;
                • напоминания о событиях календаря;
                • анализ уведомлений и пересылку важных в чат;
                • тихие часы;
                • дайджест низкоприоритетных подсказок;
                • LLM-фильтр релевантности (отправляет текст подсказок провайдеру).

                Для уведомлений нужно специальное разрешение Android:
                Настройки → Специальные возможности → Слушать уведомления → PAI.
                Также нужно разрешение на уведомления Android 13+.

                Если подсказки не приходят, проверь доступ к уведомлениям, тихие часы
                и оптимизацию батареи.
            """.trimIndent(),
            bodyEn = """
                Proactive mode suggests useful actions on its own.

                Where: Settings → Proactive mode.

                What you can enable:
                • low battery alerts;
                • calendar event reminders;
                • notification analysis and forwarding important ones to chat;
                • quiet hours;
                • a digest of low-priority suggestions;
                • LLM relevance filter (sends suggestion text to the provider).

                Notifications need a special Android permission:
                Settings → Accessibility → Notification access → PAI.
                Android 13+ also needs the notification runtime permission.

                If suggestions do not arrive, check notification access, quiet hours and
                battery optimization.
            """.trimIndent()
        ),
        HelpArticle(
            id = "permissions",
            category = HelpCategory.SYSTEM,
            route = "permissions_settings",
            keywords = listOf(
                "разрешен", "permission", "доступ", "access", "уведомлен", "notification",
                "камер", "camera", "микрофон", "microphone", "контакт", "contact",
                "sms", "звонк", "call", "геолокац", "location", "wi-fi", "wifi", "рядом",
                "nearby", "батаре"
            ),
            titleRu = "Разрешения",
            titleEn = "Permissions",
            summaryRu = "Какие доступы нужны и где их выдать.",
            summaryEn = "Which permissions are needed and where to grant them.",
            bodyRu = """
                Где управлять: Настройки → Разрешения. При первом запуске есть мастер
                разрешений с кнопкой «Выдать все».

                Основные группы:
                • Уведомления — Android 13+.
                • Микрофон — голосовой ввод.
                • Камера — фото и зрение.
                • Контакты — поиск и звонки по имени.
                • Телефон — прямые звонки.
                • SMS — отправка сообщений.
                • Календарь — события.
                • Геолокация — погода, гео-напоминания, маршруты.
                • Wi-Fi и устройства рядом — сканирование локальной сети.
                • Специальный доступ «Слушать уведомления» — проактивный режим.

                Если функция не работает:
                1. Проверь разрешение в Настройках → Разрешения.
                2. Для уведомлений открой системные настройки специального доступа.
                3. Отключи жёсткую оптимизацию батареи для PAI.
                4. Перезапусти приложение после выдачи доступа.
            """.trimIndent(),
            bodyEn = """
                Where: Settings → Permissions. The first launch also has a permission wizard
                with a "Grant all" button.

                Main groups:
                • Notifications — Android 13+.
                • Microphone — voice input.
                • Camera — photos and vision.
                • Contacts — search and calling by name.
                • Phone — direct calls.
                • SMS — sending messages.
                • Calendar — events.
                • Location — weather, geofence reminders, routes.
                • Wi-Fi and nearby devices — local network scanning.
                • Special "Notification access" — proactive mode.

                If a feature does not work:
                1. Check the permission in Settings → Permissions.
                2. For notifications, open the system special-access settings.
                3. Disable aggressive battery optimization for PAI.
                4. Restart the app after granting access.
            """.trimIndent()
        ),
        HelpArticle(
            id = "voice",
            category = HelpCategory.SYSTEM,
            route = "voice_settings",
            keywords = listOf(
                "голос", "voice", "vosk", "tts", "озвуч", "wake word", "микрофон",
                "microphone", "распозна", "speech", "язык", "language"
            ),
            titleRu = "Голосовое управление",
            titleEn = "Voice control",
            summaryRu = "Офлайн-распознавание, озвучка и wake word.",
            summaryEn = "Offline recognition, speech output and wake word.",
            bodyRu = """
                PAI умеет слушать и говорить.

                Где настроить: Настройки → Голосовое управление.

                Что есть:
                • Vosk — офлайн-распознавание речи;
                • TTS — озвучка ответов;
                • wake word — активация по слову;
                • выбор языка и голоса.

                Запись и транскрипция:
                • «запиши аудио» — файл .m4a в workspace/audio;
                • «начни заметки встречи» — живой транскрипт в workspace/audio/meetings;
                • «транскрибируй эту запись» — обработка уже сохранённого файла;
                  результат в workspace/audio/transcripts. Системный распознаватель
                  может не принимать файл — тогда используется офлайн Vosk
                  (модель ~40 МБ скачивается один раз).

                Что нужно:
                • разрешение на микрофон;
                • скачанная модель Vosk для выбранного языка;
                • для wake word — работающий foreground service.

                Если распознавание не работает, проверь микрофон, модель и язык.
                Локальное распознавание не отправляет звук в облако.
            """.trimIndent(),
            bodyEn = """
                PAI can listen and speak.

                Where: Settings → Voice control.

                What is available:
                • Vosk — offline speech recognition;
                • TTS — spoken answers;
                • wake word activation;
                • language and voice selection.

                Recording and transcription:
                • "record audio" — an .m4a file in workspace/audio;
                • "start meeting notes" — a live transcript in workspace/audio/meetings;
                • "transcribe this recording" — process an existing file;
                  the result goes to workspace/audio/transcripts. If the system
                  recognizer rejects the file, offline Vosk is used
                  (the ~40 MB model is downloaded once).

                Requirements:
                • microphone permission;
                • the Vosk model for the selected language downloaded;
                • a running foreground service for wake word.

                If recognition fails, check the microphone, model and language.
                Local recognition does not send audio to the cloud.
            """.trimIndent()
        ),
        HelpArticle(
            id = "alarms",
            category = HelpCategory.SYSTEM,
            route = null,
            keywords = listOf(
                "будильник", "будильника", "alarm", "таймер", "timer", "часы", "clock",
                "напомн", "reminder", "утро", "morning"
            ),
            titleRu = "Будильники и таймеры",
            titleEn = "Alarms and timers",
            summaryRu = "Системный будильник, таймер и открытие часов.",
            summaryEn = "System alarm, timer and opening the clock.",
            bodyRu = """
                PAI умеет ставить системные будильники и таймеры через Android.

                Примеры:
                • «поставь будильник на 7:30»;
                • «разбуди меня в 6:45 с подписью зарядка»;
                • «поставь таймер на 10 минут»;
                • «открой будильники».

                Ограничения Android:
                • удалить или изменить чужой будильник молча нельзя — откроется
                  приложение часов;
                • на некоторых прошивках будильник тоже откроется в часах для подтверждения;
                • для silently-режима нужен `skip_ui`, но не все часы его поддерживают.

                Это системный будильник, а не задача планировщика PAI. Для
                повторяющихся действий используй «Запланированные задачи».
            """.trimIndent(),
            bodyEn = """
                PAI can set system alarms and timers through Android.

                Examples:
                • "set an alarm for 7:30";
                • "wake me at 6:45 with the label gym";
                • "set a timer for 10 minutes";
                • "open alarms".

                Android limitations:
                • you cannot silently delete or edit an existing alarm — the clock app opens;
                • on some ROMs even a new alarm opens the clock for confirmation;
                • `skip_ui` asks the clock to skip its UI, but not every clock supports it.

                This is a system alarm, not a PAI scheduler task. For repeating
                actions use "Scheduled tasks".
            """.trimIndent()
        ),
        HelpArticle(
            id = "skills",
            category = HelpCategory.SYSTEM,
            route = "skill_store",
            keywords = listOf(
                "навык", "skill", "магазин", "store", "внешн", "external", "python",
                "установ", "install", "включ", "enable", "отключ", "disable"
            ),
            titleRu = "Навыки и Магазин",
            titleEn = "Skills and the Store",
            summaryRu = "Встроенные и внешние навыки, включение и безопасность.",
            summaryEn = "Built-in and external skills, enabling and safety.",
            bodyRu = """
                Навыки дают агенту новые возможности.

                Где управлять: Настройки → Магазин навыков.

                Что важно:
                • встроенные навыки можно включать и выключать;
                • если выключить «Дом», пункт «Дом» исчезнет из настроек;
                • внешние навыки — это Python-скрипты; устанавливай только из доверенных
                  источников и проверяй код;
                • новый навык, созданный агентом, сохраняется выключенным до проверки;
                • некоторые внешние навыки могут требовать интернет или разрешения.

                Если навык не появляется, обнови список и проверь, что он включён.
            """.trimIndent(),
            bodyEn = """
                Skills add new abilities to the agent.

                Where: Settings → Skill Store.

                Important:
                • built-in skills can be enabled or disabled;
                • disabling Home hides the Home item from Settings;
                • external skills are Python scripts; install only from trusted sources and
                  review the code;
                • a skill created by the agent is saved disabled until you review it;
                • some external skills need internet or permissions.

                If a skill is missing, refresh the list and make sure it is enabled.
            """.trimIndent()
        ),
        HelpArticle(
            id = "appearance",
            category = HelpCategory.SYSTEM,
            route = "appearance_settings",
            keywords = listOf(
                "внешний вид", "appearance", "тема", "theme", "цвет", "color",
                "material you", "тёмн", "dark", "светл", "light", "язык", "language",
                "шрифт", "font"
            ),
            titleRu = "Внешний вид и язык",
            titleEn = "Appearance and language",
            summaryRu = "Тема, динамические цвета, контраст и язык интерфейса.",
            summaryEn = "Theme, dynamic colors, contrast and UI language.",
            bodyRu = """
                Где настроить:
                • Настройки → Внешний вид — тема, цвета, шрифт;
                • Настройки → Язык — русский или английский (в нижней части экрана настроек).

                Доступно:
                • светлая, тёмная и системная тема;
                • Material You / динамические цвета;
                • выбор акцентного цвета;
                • переключение языка с перезапуском экрана.

                Если текст плохо читается, переключи тему или контраст в настройках внешнего
                вида. Тёмная тема использует отдельные цвета для границ и подписей.
            """.trimIndent(),
            bodyEn = """
                Where:
                • Settings → Appearance — theme, colors, font;
                • Settings → Language — Russian or English (near the bottom of Settings).

                Available:
                • light, dark and system theme;
                • Material You / dynamic colors;
                • accent color selection;
                • UI language switch with screen recreation.

                If text is hard to read, switch the theme or contrast in Appearance.
                The dark theme has separate border and label colors.
            """.trimIndent()
        ),
        HelpArticle(
            id = "troubleshooting",
            category = HelpCategory.SECURITY,
            route = "log_terminal",
            keywords = listOf(
                "не работает", "ошибка", "error", "проблем", "problem", "401", "403",
                "недоступ", "offline", "timeout", "не найд", "не подключа", "сброс",
                "reset", "лог", "log", "диагност", "diagnostic"
            ),
            titleRu = "Если что-то не работает",
            titleEn = "Troubleshooting",
            summaryRu = "Быстрая диагностика Yandex, Xiaomi, Home и сети.",
            summaryEn = "Quick diagnosis for Yandex, Xiaomi, Home and network issues.",
            bodyRu = """
                Начни с простого:
                1. Проверь интернет и Wi-Fi.
                2. Открой Настройки → Разрешения и убедись, что доступ выдан.
                3. Перезапусти приложение.
                4. Посмотри Настройки → Лог-терминал.

                Yandex:
                • 401 — вставлен не access token или он истёк;
                • 403 — нет scope iot:view/iot:control;
                • устройства не появились — нажми «Синхронизировать» и проверь фильтр источника;
                • комнаты/сценарии с кодами — обнови синхронизацию.

                Xiaomi:
                • timeout — неверный токен, IP или устройство в другой подсети;
                • «недоступно» — проверь модель: неизвестные MIoT-модели только read-only;
                • несколько устройств — у каждого свой токен.

                Home:
                • пусто — просканируй сеть и проверь разрешение «Wi-Fi и устройства рядом»;
                • устройства офлайн — проверь питание и сеть;
                • дубликаты имён — это могут быть разные устройства.

                Не отправляй токены и пароли в чат. Для диагностики достаточно текста ошибки.
            """.trimIndent(),
            bodyEn = """
                Start simple:
                1. Check internet and Wi-Fi.
                2. Open Settings → Permissions and make sure access is granted.
                3. Restart the app.
                4. Check Settings → Log terminal.

                Yandex:
                • 401 — the value is not an access token or it expired;
                • 403 — iot:view/iot:control scope is missing;
                • devices missing — tap "Sync" and check the source filter;
                • rooms/scenarios show codes — refresh synchronization.

                Xiaomi:
                • timeout — wrong token/IP or the device is on another subnet;
                • "unavailable" — check the model; unknown MIoT models are read-only;
                • multiple devices — each has its own token.

                Home:
                • empty — scan the network and check "Wi-Fi and nearby devices" permission;
                • devices offline — check power and network;
                • duplicate names — they may be different devices.

                Do not send tokens or passwords to chat. The error text is enough for diagnosis.
            """.trimIndent()
        ),
        HelpArticle(
            id = "security",
            category = HelpCategory.SECURITY,
            route = "audit_log",
            keywords = listOf(
                "безопасн", "security", "приватн", "privacy", "токен", "token", "пароль",
                "password", "шифр", "encrypt", "keystore", "секрет", "secret", "данн",
                "data", "бэкап", "backup", "журнал", "audit", "подтвержд", "approval"
            ),
            titleRu = "Безопасность и приватность",
            titleEn = "Security and privacy",
            summaryRu = "Как хранятся токены, ключи и память.",
            summaryEn = "How tokens, keys and memory are stored.",
            bodyRu = """
                Правила:
                • никогда не отправляй токены, пароли и API-ключи в чат, скриншоты или GitHub;
                • для Yandex нужен только access token, client secret приложению не нужен;
                • Yandex-токен хранится зашифрованным через Android Keystore;
                • Xiaomi-токен шифруется через Android Keystore и расшифровывается только
                  в момент команды;
                • API-ключи провайдеров хранятся локально;
                • память и история хранятся на телефоне;
                • облачные запросы уходят только выбранному AI-провайдеру;
                • RAG-индекс документов локален; найденные фрагменты уходят провайдеру
                  только когда модель готовит по ним ответ;
                • локальная модель LiteRT работает без отправки запроса в облако;
                • журнал действий хранит решения по опасным шагам (авто, подтверждено,
                  отклонено, истекло), но не значения токенов и не текст сообщений.

                Перед экспортом памяти или логов проверь, нет ли в них секретов.
                При потере телефона смени пароли и перевыпусти токены.
                Где смотреть журнал: Настройки → События → Журнал действий.
            """.trimIndent(),
            bodyEn = """
                Rules:
                • never send tokens, passwords or API keys to chat, screenshots or GitHub;
                • Yandex needs only an access token; the app does not need a client secret;
                • the Yandex token is encrypted with Android Keystore;
                • the Xiaomi token is encrypted with Android Keystore and decrypted only
                  when a command is sent;
                • provider API keys are stored locally;
                • memory and history are stored on the phone;
                • cloud requests go only to the selected AI provider;
                • the RAG document index is local; retrieved fragments go to the provider
                  only when the model prepares an answer from them;
                • the local LiteRT model works without sending the request to the cloud;
                • the action log stores decisions on dangerous steps (auto, approved,
                  rejected, expired) but not token values or message text.

                Before exporting memory or logs, check for secrets.
                If the phone is lost, change passwords and reissue tokens.
                Where to find the log: Settings → Activity → Action log.
            """.trimIndent()
        ),
        HelpArticle(
            id = "screen_control",
            category = HelpCategory.SYSTEM,
            route = null,
            keywords = listOf(
                "управление экраном", "экран", "accessibility", "специальные возможности",
                "нажать", "клик", "ввод", "браузер", "screen control", "tap", "click",
                "browser", "device_ui", "автоматизация приложений"
            ),
            titleRu = "Управление экраном и браузер",
            titleEn = "Screen control and browser",
            summaryRu = "Как агент читает экран, нажимает элементы и работает в браузере.",
            summaryEn = "How the agent reads the screen, taps elements and works in the browser.",
            bodyRu = """
                PAI может работать с любым приложением через системную службу
                «Управление экраном» (Accessibility). Это не сценарии под конкретные
                приложения, а примитивы: снимок экрана, нажатие, ввод, прокрутка,
                свайп, системные кнопки, ожидание текста и скриншот.

                Как включить:
                1. Настройки → Специальные возможности (Accessibility).
                2. Найдите PAI → «Управление экраном».
                3. Включите службу и подтвердите системный запрос.

                Как это использует агент:
                • сначала делает snapshot — компактное дерево активного окна;
                • затем нажимает по видимому тексту/описанию/id, а не по координатам;
                • после действия снова читает экран и проверяет результат;
                • для сайтов использует навык browser: DOM-режим (dom_open → dom_snapshot →
                  dom_click/dom_type по element_id) в видимом WebView или Accessibility-режим
                  в установленном браузере;
                • для статей и справки остаются web_search и web_fetch.

                Безопасность:
                • поля паролей не читаются и не заполняются;
                • нажатия и ввод требуют подтверждения, пока в настройках
                  подтверждений не разрешены внешние действия;
                • перед покупкой, оплатой, удалением или отправкой сообщения
                  агент обязан спросить пользователя.

                Если служба выключена, команда device_ui может открыть настройки
                Accessibility и объяснить, что включить.
            """.trimIndent(),
            bodyEn = """
                PAI can operate any app through Android Accessibility. This is not a set
                of app-specific scripts, but primitives: screen snapshot, tap, type,
                scroll, swipe, global navigation, wait for text and screenshot.

                How to enable:
                1. Settings → Accessibility.
                2. Find PAI → "Screen control".
                3. Enable the service and confirm the system prompt.

                How the agent uses it:
                • first takes a snapshot — a compact tree of the active window;
                • then taps by visible text/description/id instead of coordinates;
                • reads the screen again after an action to verify the result;
                • for websites uses the browser skill: DOM mode (dom_open → dom_snapshot →
                  dom_click/dom_type by element_id) in a visible WebView, or Accessibility
                  mode in the installed browser;
                • static articles still use web_search and web_fetch.

                Safety:
                • password fields are never read or filled;
                • taps and typing require approval unless external actions are
                  auto-approved in settings;
                • before a purchase, payment, deletion or sending a message the
                  agent must ask the user.

                If the service is off, device_ui can open Accessibility settings
                and explain what to enable.
            """.trimIndent()
        ),
        HelpArticle(
            id = "vision",
            category = HelpCategory.AI,
            route = null,
            keywords = listOf(
                "камера", "сфотографировать", "фото", "изображение", "зрение", "ocr",
                "распознать текст", "перевести", "скан", "чек", "скриншот", "vision",
                "camera", "photo", "image", "screenshot", "translate"
            ),
            titleRu = "Зрение, камера и OCR",
            titleEn = "Vision, camera and OCR",
            summaryRu = "Снимок, анализ изображения, распознавание и перевод текста, скриншот экрана.",
            summaryEn = "Capture, image analysis, text recognition and translation, screen screenshots.",
            bodyRu = """
                Навык vision даёт агенту зрение:
                • capture — открывает видимый экран камеры; пользователь сам делает снимок;
                • analyze — анализирует изображение из рабочей папки по prompt;
                • ocr — извлекает весь видимый текст;
                • translate — извлекает текст и переводит на указанный язык;
                • screenshot — делает скриншот текущего экрана через «Управление экраном»
                  и анализирует его.

                Примеры:
                • «сфотографируй чек и выпиши сумму и дату»;
                • «что написано на этой вывеске?»;
                • «распознай текст с картинки и переведи на русский»;
                • «посмотри на экран и объясни, что здесь происходит».

                Приватность:
                • скрытой фоновой съёмки нет: камера всегда открывается видимым экраном;
                • изображение отправляется только выбранному AI-провайдеру;
                • локальная модель без vision не сможет проанализировать картинку;
                • скриншот требует включённого «Управления экраном».

                Если провайдер не поддерживает изображения, агент честно сообщит об ошибке,
                а не придумает содержимое.
            """.trimIndent(),
            bodyEn = """
                The vision skill gives the agent eyes:
                • capture — opens a visible camera screen; the user takes the photo;
                • analyze — analyzes an image from the workspace with a prompt;
                • ocr — extracts all visible text;
                • translate — extracts text and translates it to the requested language;
                • screenshot — captures the current screen through Screen control and analyzes it.

                Examples:
                • "photograph the receipt and extract the total and date";
                • "what does this sign say?";
                • "read the text in this image and translate it into English";
                • "look at the screen and explain what is happening".

                Privacy:
                • there is no silent background capture: the camera always opens visibly;
                • the image is sent only to the configured AI provider;
                • a local model without vision cannot analyze an image;
                • screenshots require Screen control.

                If the provider does not support images, the agent reports the error instead of
                inventing the content.
            """.trimIndent()
        ),
        HelpArticle(
            id = "automation",
            category = HelpCategory.DATA,
            route = null,
            keywords = listOf(
                "автоматизация", "automation", "когда", "событие", "уведомление",
                "sms", "батарея", "зарядка", "правило", "trigger", "notification"
            ),
            titleRu = "Событийные автоматизации",
            titleEn = "Event automations",
            summaryRu = "Правила «когда X — сделай Y» для уведомлений, SMS и батареи.",
            summaryEn = "When-X-then-Y rules for notifications, SMS and battery.",
            bodyRu = """
                Автоматизации запускают агента или уведомление по событию, а не по
                расписанию. Расписание и cron остаются в «Задачах» (task_scheduler).

                Поддерживаемые события:
                • notification — входящее уведомление; фильтр по пакету и тексту;
                • sms — входящее SMS; фильтр по отправителю и тексту;
                • battery — charging, discharging, low, okay;
                • wifi — подключение/отключение; фильтр по SSID или слову disconnected
                  (для SSID нужно разрешение на геолокацию);
                • app — выход приложения на передний план; работает, когда включено
                  «Управление экраном», фильтр — имя пакета.

                Примеры:
                • «когда придёт SMS от банка со словом перевод — уведоми меня»;
                • «когда Telegram пришлёт сообщение со словом срочно — запусти агента»;
                • «когда подключусь к HomeWiFi — напомни проверить задачи»;
                • «когда откроется приложение банка — не делай ничего, просто уведоми».

                Создание: попросите агента «создай автоматизацию…» либо откройте
                Задачи → иконка молнии: список правил, переключатели, запуск,
                удаление и форма добавления. В навыке automation: command=add,
                trigger, filter, contains и prompt или notification_text.
                cooldown_minutes защищает от повторов.

                Правила хранятся локально. Запуск агента идёт через тот же
                supervised-рантайм, что и фоновые задачи, поэтому опасные действия
                по-прежнему требуют подтверждения.
            """.trimIndent(),
            bodyEn = """
                Automations run the agent or post a notification on an event, not on a
                schedule. Schedules and cron stay in Tasks (task_scheduler).

                Supported events:
                • notification — incoming notification; filter by package and text;
                • sms — incoming SMS; filter by sender and text;
                • battery — charging, discharging, low, okay;
                • wifi — connect/disconnect; filter by SSID or the word disconnected
                  (SSID requires location permission);
                • app — an app comes to the foreground; works while Screen control is
                  enabled, filter is the package name.

                Examples:
                • "when a bank SMS contains transfer — notify me";
                • "when Telegram receives a message containing urgent — run the agent";
                • "when I connect to HomeWiFi — remind me to review tasks";
                • "when the banking app opens — just notify me".

                Create with natural language ("create an automation…") or open
                Tasks → lightning icon: rule list, toggles, run, delete and an add
                form. In the automation skill: command=add, trigger, filter, contains
                and either prompt or notification_text. cooldown_minutes prevents repeats.

                Rules are local. Agent runs use the same supervised runtime as
                background tasks, so dangerous actions still require approval.
            """.trimIndent()
        )
    )

    fun byId(id: String): HelpArticle? = articles.firstOrNull { it.id == id }

    /**
     * Ищет статьи по запросу. Возвращает лучшие совпадения, а не всё подряд.
     */
    fun search(query: String, lang: String = "ru", limit: Int = 3): List<HelpArticle> {
        val tokens = tokenize(query)
        if (tokens.isEmpty()) return emptyList()
        return articles
            .map { article -> article to score(article, tokens) }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<HelpArticle, Int>> { it.second }
                    .thenBy { articles.indexOf(it.first) }
            )
            .take(limit)
            .map { it.first }
    }

    fun format(article: HelpArticle, lang: String): String = buildString {
        appendLine("📖 ${article.title(lang)}")
        appendLine()
        append(article.body(lang).trim())
    }

    fun listText(lang: String): String = buildString {
        appendLine(if (lang.isRussian()) "📚 Помощь PAI" else "📚 PAI help")
        appendLine()
        var category: HelpCategory? = null
        for (article in articles) {
            val current = article.category
            if (current != category) {
                category = current
                appendLine("${current.title(lang)}:")
            }
            appendLine("• ${article.title(lang)} — ${article.summary(lang)}")
        }
        appendLine()
        appendLine(
            if (lang.isRussian()) {
                "Спроси: «как настроить Yandex Smart Home», «где взять токен Xiaomi», «как подключить MQTT» или «как работает память»."
            } else {
                "Ask: \"how do I set up Yandex Smart Home\", \"where do I get a Xiaomi token\", \"how do I connect MQTT\" or \"how does memory work\"."
            }
        )
    }

    fun notFoundText(query: String, lang: String): String = buildString {
        appendLine(
            if (lang.isRussian()) {
                "Точной статьи по запросу «$query» нет. Вот что есть:"
            } else {
                "No exact article for \"$query\". Here is what is available:"
            }
        )
        appendLine()
        append(listText(lang))
    }

    /** Компактная карта приложения для системного промпта ai_chat. */
    fun compactPrompt(lang: String): String = if (lang.isRussian()) {
        """
        КАРТА ПРИЛОЖЕНИЯ PAI (используй для вопросов о настройке; точные шаги — app_help):
        • AI: Настройки → AI провайдеры; локальные модели, Smart Router, роли.
        • MCP: Настройки → MCP-серверы; внешние инструменты по Streamable HTTP.
        • Дом: Настройки → Дом → сканирование, комнаты, группы ламп, источники.
        • MQTT: Дом → шестерёнка «Настройки сети» → MQTT; брокер, топики, привязки по IP.
        • Office: Excel/Word/PPTX через навык office; количество строк и слайдов проверяется после записи.
        • Исследования: Чаты → «+» → Исследование; глубокий поиск, цитаты и отчёты MD/HTML/DOCX/PPTX/PDF/XLSX.
        • Авторизация производителей: Дом → шестерёнка «Настройки сети» → вниз.
        • Yandex Smart Home: OAuth-токен со scopes iot:view и iot:control.
        • Xiaomi: 32-символьный MiIO-токен на каждое устройство.
        • Память: Настройки → Управление памятью; факты, дневник, экспорт/импорт.
        • Документы: Настройки → Документы и заметки; локальный RAG по файлам и памяти.
        • События: Настройки → События → Журнал действий, Задачи агента, Проекты, Лог.
        • Задачи: Настройки → Запланированные задачи; напоминания и cron.
        • Разрешения: Настройки → Разрешения; уведомления — отдельный спецдоступ.
        • Голос: Настройки → Голосовое управление; Vosk, TTS, wake word.
        • Навыки: Настройки → Магазин навыков; «Дом» скрывается при выключении.
        Не выдумывай пути меню; если сомневаешься — вызови app_help.
        """.trimIndent()
    } else {
        """
        PAI APP MAP (use for setup questions; exact steps live in app_help):
        • AI: Settings → AI providers; local models, Smart Router, roles.
        • MCP: Settings → MCP servers; external tools over Streamable HTTP.
        • Home: Settings → Home → scan, rooms, lamp groups, sources.
        • MQTT: Home → gear "Network settings" → MQTT; broker, topics, IP bindings.
        • Office: Excel/Word/PPTX through the office skill; row and slide counts are verified after writing.
        • Research: Chats → "+" → Research; deep search, citations and MD/HTML/DOCX/PPTX/PDF/XLSX reports.
        • Manufacturer auth: Home → gear "Network settings" → scroll down.
        • Yandex Smart Home: OAuth token with iot:view and iot:control scopes.
        • Xiaomi: 32-character MiIO token per device.
        • Memory: Settings → Memory management; facts, daily notes, export/import.
        • Documents: Settings → Documents and notes; local RAG over files and memory.
        • Activity: Settings → Activity → Action log, Agent tasks, Projects, Log.
        • Tasks: Settings → Scheduled tasks; reminders and cron.
        • Permissions: Settings → Permissions; notifications need a special access.
        • Voice: Settings → Voice control; Vosk, TTS, wake word.
        • Skills: Settings → Skill Store; Home hides when disabled.
        Do not invent menu paths; when unsure, call app_help.
        """.trimIndent()
    }

    /**
     * Определяет, что вопрос относится к справке по приложению, а не к
     * управлению устройством или общим знаниям.
     */
    fun looksLikeHelpQuery(query: String): Boolean {
        val q = normalize(query)
        if (q.isBlank()) return false

        val direct = listOf(
            "помощь", "помоги", "help", "что ты умеешь", "что умеет", "твои возможности",
            "твои функции", "what can you do", "your capabilities", "как пользоваться",
            "how to use", "инструкция", "manual", "guide", "справка"
        )
        if (direct.any { q.contains(it) }) return true

        val howTo = listOf(
            "как настро", "как включ", "как добав", "как получ", "как подключ",
            "как мне", "где взять", "где найти", "где настро", "где мне",
            "настро", "подключ",
            "how to", "how do i", "how can i", "where to get", "where do i",
            "where can i", "set up", "setup", "configure"
        )
        val appTopic = listOf(
            "pai", "приложен", "yandex", "яндекс", "xiaomi", "сяоми", "ксиоми",
            "токен", "token", "навык", "skill", "провайдер", "provider", "памят",
            "memory", "планировщик", "scheduler", "разрешен", "permission",
            "роутер", "router", "умный дом", "smart home", "home assistant",
            "увлажн", "пылес", "камер", "голос", "voice", "тема", "theme", "язык",
            "language", "архитектур", "проект"
        )
        return howTo.any { q.contains(it) } && appTopic.any { q.contains(it) }
    }

    private fun score(article: HelpArticle, tokens: List<String>): Int {
        val title = normalize("${article.titleRu} ${article.titleEn}")
        val summary = normalize("${article.summaryRu} ${article.summaryEn}")
        val body = normalize("${article.bodyRu} ${article.bodyEn}")
        var score = 0
        for (token in tokens) {
            if (article.keywords.any { matches(token, normalize(it)) }) score += 6
            if (containsStem(title, token)) score += 4
            if (containsStem(summary, token)) score += 2
            if (containsStem(body, token)) score += 1
        }
        return score
    }

    private fun tokenize(query: String): List<String> =
        normalize(query)
            .split(' ')
            .map { it.trim() }
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .distinct()

    private fun normalize(value: String): String =
        value.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[^a-zа-я0-9]+"), " ")
            .trim()

    private fun matches(token: String, keyword: String): Boolean {
        if (token.length < 3 || keyword.length < 3) return false
        return keyword.contains(token) || token.startsWith(keyword) || keyword.startsWith(token)
    }

    private fun containsStem(text: String, token: String): Boolean {
        if (text.contains(token)) return true
        val stem = token.take(4)
        return stem.length >= 4 && text.contains(stem)
    }
}
