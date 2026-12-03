# PAi Android — отчёт для OpenClaw

Период работ: 01–02.12.2026  
Проект: `D:/Claude sandbox/Pai_Android1`  
Ветка: `feature/memory-p0`  
Последний коммит: `9d75a76`
APK для проверки: `apk/PAI_v0.11.0-debug.apk` (versionCode 12, versionName 0.11.0)

---

## 1. Что это за отчёт

Это сводка изменений относительно исходной версии проекта, которую я получил
в начале работ. Отчёт предназначен для второго агента (OpenClaw), который
должен:

1. независимо проверить изменения;
2. прогнать сборку и тесты;
3. просмотреть миграции и политику подтверждений;
4. сделать коммит/PR и при необходимости запушить ветку на GitHub.

Я не пушил изменения. APK намеренно не коммитится: каталог `apk/` исключён
в `.gitignore`, потому что файл слишком большой для обычного GitHub-репозитория.

---

## 2. Краткое резюме

За два дня проект из «чат-ассистента с набором отдельных навыков» превратился
в supervised-агента с журналом задач, проверкой результата, повторным
планированием и восстановлением после сбоев. Отдельно переработаны:

- долговременная память: факты, кандидаты, граф людей/связей, широкий recall;
- домашняя сеть: Wi-Fi-bound транспорт, NsdManager, быстрый скан, группы
  устройств, подтверждения, Home Assistant REST;
- работа с приложениями Android: поиск, запуск, настройки, удаление, магазин;
- проактивный режим: фоновая доставка, тихие часы, дедупликация, обратная
  связь, адаптивный приоритет и WorkManager;
- UI: экран задач агента, проекты, память, настройки домашней сети через
  магазин навыков.

Финальная проверка: **224 unit-теста, 25 instrumented-тестов**, сборка,
установка и запуск на эмуляторе.

---

## 3. Как проверять

Из корня проекта:

```bash
git status
git log --oneline -30
./gradlew testDebugUnitTest
./gradlew connectedDebugAndroidTest   # нужен запущенный эмулятор/телефон
./gradlew assembleDebug
```

Установка:

```bash
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
```

Важно: на эмуляторе иногда первый запуск `connectedDebugAndroidTest`
падает с `Process crashed` и 0 тестов (нативная ошибка эмулятора). Повторный
запуск обычно проходит все 24 теста. Это не ошибка тестов проекта.

---

## 4. Изменения по направлениям

### 4.1. Агентный runtime и планирование

Было: чат вызывал `DecisionEngine`, план мог быть цепочкой навыков без
журнала, проверки результата и восстановления.

Стало:

- типизированный план: `TaskStepSpec`, `StepExecutor`, `OutputKind`;
- durable-журнал задач в Room: шаги, статусы, попытки, результаты;
- проверка evidence/verification перед принятием шага;
- подтверждения по `AgentActionPolicy` (чтение, запись, внешние действия,
  необратимые операции);
- повторное планирование (`ReplanPlanner`) и точечный ремонт параметров
  (`StepRepairPlanner`) вместо падения всей задачи;
- безопасное возобновление read-only задач после смерти процесса;
- retry intent без жёсткого списка фраз;
- защита от подмены задачи: `AgentPlanQuality`, финальный ответ не может быть
  исходником кода для текстовой задачи;
- `AgentOutputClassifier` и structured JSON envelope для `ai_chat`;
- Smart Router/Hybrid: DAG шагов, локальные/облачные исполнители, сборка
  результата управляющей моделью;
- активный проект привязан к чату; follow-up «исправь игру» не уходит в
  чужой проект.

Ключевые файлы:

- `app/src/main/java/com/pai/android/agent/runtime/`
- `app/src/main/java/com/pai/android/agent/AgentPlanner.kt`
- `app/src/main/java/com/pai/android/agent/DecisionEngine.kt`
- `docs/AGENT_PROCESS.md`

### 4.2. Проекты

- `project_build` создаёт многофайловый проект, а не один HTML-ответ;
- `project_fix` продолжает существующий проект по замечанию;
- `project_test` запускает тесты Python-проекта в Chaquopy (с подтверждением);
- статические проверки HTML/CSS/JS и ссылок между файлами;
- экран проектов: список, фильтры, удаление, переход к активному проекту;
- проектный контекст изолирован по чату.

Ключевые файлы:

- `app/src/main/java/com/pai/android/agent/project/`
- `app/src/main/java/com/pai/android/presentation/project/`
- `docs/PROJECT_PROCESS.md`

### 4.3. Память

- статусы фактов: `confirmed`, `candidate`, `rejected`, `superseded`,
  `expired`;
- токен-индекс и очередь фонового извлечения фактов;
- граф сущностей/связей/атрибутов: люди, родственники, адреса, телефоны;
- широкий recall: всегда передаётся компактный `MEMORY_PROFILE` по всем
  scope + `MEMORY_GRAPH`, а `MEMORY_MATCHES` добавляет найденное по запросу;
- кандидаты помечаются и не выдаются за подтверждённые факты;
- агент умеет `save_fact`, `search_facts`, `get_fact`, `update_fact`,
  `delete_fact`; удаление требует подтверждения;
- UI памяти: подтверждение кандидатов, редактирование, удаление.

Ключевые файлы:

- `app/src/main/java/com/pai/android/data/memory/`
- `app/src/main/java/com/pai/android/data/graph/`
- `app/src/main/java/com/pai/android/presentation/memory/`
- `docs/MEMORY_PROCESS.md`, `docs/MEMORY_RECALL_AUDIT.md`

### 4.4. Домашняя сеть

- единый `LocalNetworkTransport`: TCP/UDP/HTTP-сокеты привязаны к Wi-Fi,
  а не к VPN;
- `NsdManager` для mDNS + legacy mDNS/SSDP fallback;
- быстрый/глубокий скан, параллельный HTTP-опрос, ограничение body 64 КБ;
- MQTT-проверка только на известных портах;
- тайминги этапов и объяснение пустого результата;
- имена устройств локальные: mDNS/HTTP/hostname, без облака;
- память устройств: `displayName`, `deviceConfig`, группа/комната;
- команды `home_scan`, `home_status`, `home_control`,
  `home_rename_device`, `home_forget_device`, `home_set_group`,
  `home_clear_group`;
- группа передаётся в prompt управления, поэтому «включи свет на кухне»
  выбирает нужные устройства;
- удаление приложения/устройства требует подтверждения; группа/имя — нет;
- переключатель «Подтверждение команд» для голосового режима: scan/status
  не спрашивают, обычное управление следует переключателю, удаление — всегда;
- Home Assistant REST (`/api/`, `/api/states`, `/api/services`), токен
  шифруется Android Keystore;
- UPnP/SNMP-клиенты роутера привязаны к Wi-Fi; SSH-заглушка убрана из UI;
- capability-проверка до отправки команды.

Ключевые файлы:

- `app/src/main/java/com/pai/android/agent/skills/HomeSkill.kt`
- `app/src/main/java/com/pai/android/agent/skills/home/`
- `app/src/main/java/com/pai/android/ui/screens/RouterSettingsScreen.kt`
- `docs/HOME_NETWORK_AUDIT.md`

Настройки домашней сети находятся только в **Магазин навыков → Home →
Настроить**; отдельный пункт в общем списке настроек удалён как дубль.

### 4.5. Приложения Android

- `AppLaunchSkill`: `launch`, `list`, `search`, `info`, `settings`,
  `uninstall`, `store`;
- исправлен `LaunchAppTool`: раньше он передавал `package_name`, который
  навык не читал, поэтому запуск через ToolRegistry не работал;
- локальный `AppMatcher`: подпись, package name, транслитерация;
- LLM-фолбэк только если локального совпадения нет; жёсткая модель
  `deepseek-chat` убрана;
- неоднозначные совпадения требуют уточнения, а не запускают случайное
  приложение;
- удаление открывает системный диалог и требует подтверждения; force stop и
  очистка данных — только через настройки приложения.

Ключевые файлы:

- `app/src/main/java/com/pai/android/agent/AppLaunchSkill.kt`
- `app/src/main/java/com/pai/android/agent/AppMatcher.kt`
- `app/src/main/java/com/pai/android/agent/tools/LaunchAppTool.kt`
- `docs/APP_INTERACTION_AUDIT.md`

### 4.6. Проактивный режим

- `ProactiveNotifier` — единая доставка в системный трей;
- `PaiApplication` отслеживает foreground/background;
- battery receiver и `NotificationListener` доставляют в фон, соблюдают
  настройки и тихие часы;
- `TaskScheduler` использует полный `ContextEngine.refreshContext()`, а не
  пустой snapshot;
- дедупликация по стабильному ключу сущности и тексту;
- кнопки в push: «Полезно», «Не сейчас», «Больше не предлагать»;
- `ProactiveFeedbackStore`: приоритет категории, snooze, mute, сброс обучения
  в настройках;
- `ProactiveRelevanceAdvisor`: LLM-фильтр релевантности для необязательного
  включения; критичные подсказки не фильтруются, решения кэшируются;
- `ProactiveDigestBuffer`: низкоприоритетные подсказки собираются в одно
  сообщение раз в N минут;
- allowlist/blocklist приложений для уведомлений (все / только выбранные /
  кроме выбранных);
- `ProactiveCheckWorker` через WorkManager раз в 15 минут как резерв, если
  foreground-процесс убит;
- календарь читается структурированно через `CalendarTool.upcomingEvents()`,
  без разбора форматированного текста.

Ключевые файлы:

- `app/src/main/java/com/pai/android/agent/ProactiveTrigger.kt`
- `app/src/main/java/com/pai/android/agent/ContextEngine.kt`
- `app/src/main/java/com/pai/android/service/ProactiveNotifier.kt`
- `app/src/main/java/com/pai/android/service/ProactiveActionReceiver.kt`
- `app/src/main/java/com/pai/android/worker/ProactiveCheckWorker.kt`
- `docs/PROACTIVE_AUDIT.md`

### 4.7. UI/UX

- чат: выдвижная панель задачи агента слева, живые статусы шагов;
- журнал задач агента в настройках;
- экран проектов с фильтрами/удалением;
- экран памяти с кандидатами и правкой;
- настройки домашней сети через магазин навыков;
- настройки проактивного режима: категории, тихие часы, порог, гео-задачи,
  сброс обратной связи.

### 4.8. Безопасность и приватность

- пароль роутера и токен Home Assistant шифруются Android Keystore;
- удаление фактов/устройств/приложений требует подтверждения;
- секреты не отправляются в облачный hybrid-планировщик;
- `MemorySafety` не сохраняет пароли/карты/паспортные данные;
- Home Network не отправляет метаданные устройств в облако при именовании.

### 4.9. Планировщик, подтверждения и коммуникации (03.12.2026)

- `TaskScheduler` запускается из `SchedulerService`, а не из Activity;
  добавлены `ScheduleCalculator`, durable `lastRunAt`/`lastStatus`/
  `lastResult`/`createdAt`, исправлены multi-time, weekly/monthly/one-time
  и catch-up после перезапуска.
- `SchedulerWorker` зарегистрирован в `PaiApplication` и выполняет
  созревшие задачи при неработающем сервисе; `SchedulerAlarmScheduler`
  использует exact alarm с fallback.
- Результаты идут в `SchedulerResultStore` (durable очередь) и
  `SchedulerNotifier`; открытый чат забирает очередь, несколько результатов
  больше не перетирают друг друга.
- `ReActAgent` блокирует инструменты с `requiresConfirmationFor`; фоновый
  путь не может молча отправить SMS, удалить файл/память/календарь или
  изменить расписание.
- Новый экран «Подтверждения»: отдельно отключаются подтверждения внешних
  и необратимых действий; оба выключателя = голосовой режим без диалогов.
- Home-переключатель «Спрашивать подтверждение для управления домом»
  является локальным override и блокируется, когда глобальное
  автоподтверждение внешних команд включено.
- `WakeWordService` переведён на `AgentTaskRunner`; голос использует ту же
  policy/журнал, что текст, а в фоне не ждёт approval 5 минут.
- `ContactResolver` разрешает имя контакта локально; `CallSkill`/`SmsSkill`
  принимают `contact_name`, нормализуют номер, уточняют неоднозначность.
- `ContactsSkill` умеет создавать, изменять и удалять контакты при
  `WRITE_CONTACTS`; delete проходит через approval, без разрешения
  добавление откатывается в системную форму.
  SMS: multipart, sent/delivery PendingIntent, subscription_id, честный
  статус и `SmsStatusReceiver`.
- Удалены `READ_CALL_LOG`/`READ_SMS`; `WRITE_CONTACTS` добавлен для CRUD контактов.
- UI планировщика: next/last run, Run now, сохранение multi-time cron,
  валидация; default heartbeat выключен по умолчанию.

### 4.10. Визуальный редизайн (03.12.2026)

- Новая палитра и типографика: Sora/Manrope, обсидиановый фон, ion-cyan,
  memory-violet, verified-green; светлая тема «фарфоровая».
- `PaiAmbientBackground` + `paiGlass`: мягкий градиент, стеклянные карточки,
  тонкие border’ы, увеличенные радиусы.
- Edge-to-edge и прозрачные top bar; composer поднимается над клавиатурой
  через `imePadding`.
- Переработаны чат-лист, чат (bubbles/composer), настройки, экран
  подтверждений и планировщик; agent timeline получил glass-карточку.
- Концепт: `docs/pai-interface-concept.html` и `.png`.
- Проверено на эмуляторе в light/dark; 224 unit + 25 instrumented.

### 4.11. Полировка контраста и вторичных экранов (03.12.2026)

- Все Scaffold-экраны, кроме камеры, переведены на общий ambient-фон и
  прозрачные top bar; вторичные разделы настроек используют `PaiCard`.
- Усилен контраст dark/light: `onSurfaceVariant`, `outline` и границы
  glass-карточек; удалены `Color.Gray`/`LightGray` и светлые terminal-цвета.
- Форма провайдера разбита на секции, FAB скрыт в редактировании, убран
  двойной прямоугольный border у `OutlinedTextField`.
- Фильтры памяти и планировщика переведены на `PaiChipRow`/`PaiFilterChip`
  с однострочными подписями; добавлен `navigationBarsPadding()`.
- Системные иконки статус-бара/навигации следуют выбранной теме приложения.
- `MarkdownRenderer` получает цвета ссылок/кода/разделителя из темы.
- Проверены скриншоты и обход меню без FATAL; 224 unit + 25 instrumented.

### 4.12. Home radar (03.12.2026)

- Новый экран `HomeDashboardScreen` + `HomeDashboardViewModel`:
  текущий SSID, сохранённые устройства, комнаты из `deviceConfig.group`.
- Радиальная карта с анимированным sweep, иконками типов, online/offline
  и списком устройств; empty state и переход в настройки сети.
- Сканирование запускается кнопкой через существующий `home_scan` HomeSkill,
  после чего UI перечитывает сеть и подписывается на `observeDevices`.
- Пункт «Дом» добавлен в настройки, маршрут `home_dashboard`.
- По нажатию на устройство открывается sheet:
  - свет: вкл/выкл, яркость, цвета, тёплый свет, статус;
  - пылесос: начать/стоп, на базу, статус;
  - остальные управляемые: вкл/выкл, статус;
  - переименование, комната (`deviceConfig.group`), удаление с подтверждением.
- Устройства дедуплицируются по IP (online > известный протокол > свежесть),
  группа подхватывается из дубликата; rename/group/delete применяются ко
  всем записям одного IP/MAC.
- Группы ламп: `deviceConfig.fixture`; карточка «Люстра» управляет всеми
  лампами группы (вкл/выкл, яркость, цвет).
- Авторизация производителя показывает все MIIO/Roborock и пылесосы/
  увлажнители; токен задаётся отдельно каждому устройству, при сохранении
  для unknown-протокола выставляется MIIO.
- `HomeSkill.enabled` сохраняется в prefs; пункт «Дом» скрыт при выключенном
  навыке, в магазине навыков у Home Network нет кнопки настройки.
- Агент умеет `home_rename_device`/`home_set_group`; planner содержит
  примеры, voice/text идут через общий AgentTaskRunner.

### 4.14. Роутеры и локальная сеть (03.12.2026)

- `RouterVendor` + `VendorRouterDrivers`: Keenetic, ASUSWRT, D-Link,
  OpenWrt (ubus), MikroTik REST, FRITZ!Box TR-064, UniFi; TP-Link —
  прежний `HttpRouterClient`; UPnP/SNMP — fallback.
- Профиль роутера хранится на SSID; старый глобальный конфиг мигрирует.
  В UI добавлен выбор драйвера.
- `NEARBY_WIFI_DEVICES` вынесен в отдельную карточку разрешений
  «Wi-Fi и устройства поблизости»; normal-разрешения Wi-Fi/multicast
  не показываются, потому что не требуют runtime-диалога.
- SSH/бинарный RouterOS/SNMP v3 не добавлены: нужны новые зависимости.

---

## 5. Тесты и проверка

Актуальный прогон:

- **224 unit-теста**, 0 падений;
- **25 instrumented-тестов**, 0 падений;
- `:app:assembleDebug` — успешно;
- установка и запуск на эмуляторе — без FATAL EXCEPTION.

Ключевые новые тесты:

- `SmartHomeRepositoryInstrumentedTest` — имя/группа переживают скан;
- `AppLaunchSkillInstrumentedTest` — список, info, запуск по package, tool
  wrapper;
- `HomeAssistantClientTest` — URL/локальность;
- `ProactiveQuietHoursTest`, `ProactiveFeedbackPolicyTest`,
  `ProactiveRelevanceAdvisorTest`, `ProactiveDigestBufferTest`,
  `ProactiveSettingsTest`, `ProactiveActionReceiverInstrumentedTest`;
- `AgentActionPolicyTest` — home/app/call/SMS/scheduler/agent_query;
- `ScheduleCalculatorTest` — multi-time, weekly, monthly, one-time, interval;
- `SchedulerTaskCodecTest` — durable-поля и старый JSON;
- `ApprovalPolicyTest` — внешние/необратимые переключатели;
- `ContactsSkillInstrumentedTest` — create/update/search/delete контакта;
- `MemoryProfileFormatterTest`, `MemoryDaoInstrumentedTest`.

---

## 6. Известные ограничения и риски

1. **MQTT не реализован.** Home Assistant REST работает, Paho/MQTT не
   добавлен. Для MQTT нужны библиотека и UI брокера.
2. **Нет полноценного экрана «Дом».** Управление устройствами идёт через
   агента; настройки — в настройках навыка. Список устройств/кнопки
   rename/delete/group в UI пока отсутствуют.
3. **Устройства без стабильного ID** (нет MAC/протокольного id) видны в
   отчёте скана, но не сохраняются в БД.
4. **Удалённое устройство может снова появиться** при следующем скане: это
   удаление из памяти, а не blocklist.
5. **Home Assistant с самоподписанным HTTPS** может не подключиться;
   локальный `http://` работает.
6. **Проактивный режим** требует `POST_NOTIFICATIONS`; WorkManager не чаще
   ~15 минут; при убитом процессе гарантий доставки нет. LLM-relevance
   по умолчанию выключен; дайджест включается в настройках.
7. **LLM-relevance слой** реализован, но по умолчанию выключен: он отправляет
   текст кандидатов выбранному провайдеру. Включается в настройках
   проактивного режима. Дайджест и WorkManager — резерв, а не realtime.
8. **Приложения:** force stop и clear data нельзя выполнить молча; удаление
   только через системный диалог; package visibility зависит от
   `QUERY_ALL_PACKAGES`.
9. **Реальный домашний Wi-Fi не тестировался** в этой среде; сканирование
   проверено на эмуляторе и unit/instrumented-тестами. Для проверки на
   телефоне нужны разрешения и реальная сеть.
10. **APK не в Git.** Каталог `apk/` игнорируется; для GitHub нужен Release
    или внешнее хранилище.
11. **Database version 28.** Новых миграций в последних изменениях нет:
    группы устройств хранятся в `deviceConfig`, настройки — в prefs.
12. **Планировщик всё ещё исполняет prompt через legacy
    `DecisionEngine.processScheduledTask`**, а не через новый
    `AgentTaskRunner`. Внешние инструменты в этом пути блокируются
    `requiresConfirmationFor`, но полного journal/verification у
    запланированной задачи пока нет.
13. **Exact alarm может быть запрещён Android 12+.** Тогда используется
    inexact `setAndAllowWhileIdle`, а WorkManager остаётся страховкой;
    гарантированной секунды запуска нет.
14. **SMS-статус зависит от оператора/сети:** sent/delivery PendingIntent
    показывает фактический результат, но не гарантирует доставку, если
    оператор не присылает отчёт. Выбор SIM поддержан параметром
    `subscription_id`, отдельного UI выбора SIM пока нет.
15. **Контакты проверены instrumented-тестом** (create/update/search/delete).
    Реальные звонки и SMS в эмуляторе не выполнялись: нет SIM. `READ_CALL_LOG`/
    `READ_SMS` удалены — истории звонков/SMS нет.

---

## 7. Что проверить OpenClaw в первую очередь

1. `git status` — рабочее дерево должно быть чистым.
2. `./gradlew testDebugUnitTest` — 224 теста.
3. `./gradlew connectedDebugAndroidTest` — 25 тестов (при 0 тестах повторить
   запуск: известный сбой эмулятора).
4. `./gradlew assembleDebug`.
5. Проверить миграции `AppDatabase` (версия 28) и отсутствие случайных
   секретов/ключей в репозитории.
6. Просмотреть `AgentActionPolicy`: удаление памяти/устройства/приложения
   должно требовать подтверждения.
7. Проверить `HomeSkill` schema/команды и `HomeAssistantClient`.
8. Проверить `ProactiveNotifier`/`ProactiveActionReceiver` и манифест:
   receiver `exported=false`.
9. Просмотреть `.gitignore`: `apk/`, `local.properties`, `*.jks`, `.env`
   не должны попасть в коммит.
10. Проверить `ApprovalSettings`/`AgentTaskRunner`: при выключенных
    переключателях внешние и необратимые шаги должны ждать подтверждения.
11. Проверить `ReActAgent`: `requiresConfirmationFor` должен блокировать
    SMS/удаления в фоновом и legacy-пути.
12. Проверить манифест: `SchedulerAlarmReceiver` и `SmsStatusReceiver`
    `exported=false`; `READ_CALL_LOG`/`READ_SMS` отсутствуют, а
    `WRITE_CONTACTS` присутствует для CRUD контактов.

---

## 8. Git / GitHub

Текущая ветка: `feature/memory-p0`. Изменения не отправлены на remote.

Рекомендуемые команды:

```bash
git status
git log --oneline --decorate -10
./gradlew testDebugUnitTest
./gradlew assembleDebug
git push -u origin feature/memory-p0
```

Предлагаемое название PR:

> Agent runtime, durable memory, Home Network and proactive hardening

В описании PR стоит указать:

- typed agent runtime + journal/verification/replan;
- memory graph and retrieval;
- Wi-Fi-bound Home Network + Home Assistant REST;
- app search/launch/manage;
- proactive delivery/feedback/WorkManager;
- tests 224 unit / 25 instrumented;
- limitations from section 6.

---

## 9. Ключевые документы проекта

- `REPORT.md` — полный журнал итераций;
- `docs/AGENT_PROCESS.md` — агентный runtime;
- `docs/MEMORY_PROCESS.md`, `docs/MEMORY_RECALL_AUDIT.md` — память;
- `docs/HOME_NETWORK_AUDIT.md` — домашняя сеть;
- `docs/APP_INTERACTION_AUDIT.md` — приложения;
- `docs/PROACTIVE_AUDIT.md` — проактивный режим;
- `docs/PROJECT_PROCESS.md` — проекты;
- `docs/AGENT_SMART_ROUTER_OFF_FIX.md` — разбор ответа кодом при выключенном
  Smart Router.

---

## 10. Итог

Проект собирается и запускается, ключевые сценарии покрыты тестами.
Основные оставшиеся направления — MQTT, полноценный экран «Дом» с управлением
устройствами, on-device анализ уведомлений и пользовательские правила
проактивности. LLM-relevance, дайджест и фильтры уведомлений уже реализованы.
