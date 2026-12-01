# AUDIT.md — проверка Pai_Android1 перед работами по TASK.md

Дата: 01.12.2026. Объект: `D:\Claude sandbox\Pai_Android1` (копия; ветка `main`,
HEAD `a8e216a`, `TASK.md` не в git). Оригинал проекта не трогал.

Методика: чтение кода по точкам из TASK.md и вокруг них, git-история/статус,
графовый анализ codegraph (проверка найденных циклов по строкам), сборка
`gradlew :app:assembleDebug`, прогон unit-тестов.

## 0. Итог одной строкой

Все восемь задач TASK.md (B1–B5, O1–O3) в коде подтверждаются. Ни одна ещё не
закрыта: ветка `claude-work` не создана, коммитов нет. Базовая сборка проходит;
unit-тесты в скопированном дереве сначала падали из-за кэшей Gradle с абсолютными
путями `C:\...` (не из-за кода) — после выноса `.gradle` в сторону прогон повторён:
**34 теста, 0 падений**.

Кроме задач TASK.md найдены более серьёзные вещи: API-ключи и пароли попадают в
логи (включая in-app LogTerminal с кнопкой «поделиться»), секреты лежат в открытом
виде в SharedPreferences/Room при `allowBackup=true`, а планировщик живёт в
`lifecycleScope` Activity и умирает вместе с экраном, хотя foreground-сервис
продолжает висеть.

## 1. Базовый прогон

| Проверка | Результат |
|---|---|
| `gradlew :app:assembleDebug` | **BUILD SUCCESSFUL**, 2m50s, 49 tasks (APK ~179 МБ) |
| `gradlew :app:testDebugUnitTest` | первый прогон: FAILED — KSP: `this and base files have different roots: C:\...\IdentityTest.kt and D:\...\app` |
| причина | в копию попал `.gradle/8.11.1/executionHistory/executionHistory.bin` с путями оригинала; `:app:clean` его не чистит |
| повтор | `.gradle`/`.kotlin` вынесены в `.gradle.stale-AUDIT`/`.kotlin.stale-AUDIT`, тесты запущены заново: **BUILD SUCCESSFUL**, 5 наборов, 34 теста, 0 падений |
| тесты в репозитории | 5 файлов: `SkillTrustTest`, `StepVerdictTest`, `WebAssetVerifierTest`, `WorkspacePathsTest`, `IdentityTest`; на ViewModel/корутины тестов нет |

Вывод для процесса: копию для работы нельзя делать вместе с `.gradle`, `build`,
`app/build`, `.kotlin` — иначе сборка/тесты читают состояние оригинала. Копировать
только рабочее дерево (`git clone`/`git archive`) или чистить эти каталоги до старта.

## 2. Задачи TASK.md: подтверждение

| ID | Подтверждено | Где | Что важно исполнителю |
|---|---|---|---|
| B1 | да | `ChatDetailViewModel.kt:1397–1552`, общий `catch (e: Exception)` — 1536 | `sendMessage` уже ловит `CancellationException` (386), но `processWithAgent` перехватывает отмену раньше и уводит в ветку ошибки. В `finally` (1548–1551) безусловный `isSending = false` — гонка с новой отправкой после «стоп». Нужен `catch (e: CancellationException) { throw e }` до общего catch и защита побочных эффектов по идентичности текущего Job |
| B2 | да | `ChatDetailViewModel.kt:177–210`, `runBlocking` — 179, вызов из `init` — 128 | Порядок важен: `observePendingNotifications()` (164–175) подписывается на `pendingNotificationFlow`, который сразу эмитит текущее значение. Если просто обернуть `deliverPendingNotification` в `launch`, возможна двойная доставка. Проверки и доставку делать в одной корутине до подписки либо оставить единственный путь через Flow. Размер чата брать через `chatRepository.getMessageCount(chatId)` (`ChatRepository.kt:103`), а не `getMessages().size` |
| B3 | да | `ChatDetailViewModel.kt:227–265`, вызов — 242; DAO — `AttachmentDao.kt:71` | Превью вложений base64 не использует: `AttachmentRow`/`openAttachment` работают с `localPath` (`ChatDetailScreen.kt:1098–1200`), поэтому `getByMessageIdWithoutContent` UI не сломает. Останется предупреждение Room о неполном маппинге — это ожидаемо. `resendMessage` (628) по-прежнему грузит base64: ему content нужен для повторной отправки, это отдельное решение, а не регрессия B3 |
| B4 | да | `ProviderSettingsViewModel.kt:257–263`, ранний выход — 260 | Нет `try/finally`; флаг остаётся включённым и при `modelInfo == null`, и при исключении. Исключение в `viewModelScope.launch` без catch может уронить приложение. Сброс — в `finally`, ошибка — в состояние |
| B5 | да | `CameraViewModel.kt:41`; экран — `CameraScreen.kt:77, 87–90` | При повороте композиция пересоздаётся (`remember { PreviewView(context) }`), ViewModel выживает, `isInitialized` остаётся `true` — привязки к новому `PreviewView` нет. `CameraService.initializeCamera` (56–93) каждый раз заново берёт `ProcessCameraProvider.getInstance`; провайдер надо кэшировать. Дополнительно: `CameraService.kt:180–184` возвращает селектор первой доступной камеры, а не фактически привязанной — после переключения UI может показывать не ту камеру |
| O1 | да | `ChatDetailViewModel.kt:142–162`, `delay(500)` — 146 | Статусы — обычные `@Volatile`-поля `DecisionEngine` (2748–2762), Flow есть только у `pendingNotificationFlow`. Правильный путь — `StateFlow` (лучше один составной `UiProcessingState`) с сеттерами в `AiRepository` (90, 94), `WakeWordService` (296, 343) и `ChatDetailViewModel` (330–331, 513, 524), затем коллектить без опроса |
| O2 | да | `RoleViewModel.kt:45–60`; `init` — 38; экран — `RoleListScreen.kt:75–77`; `resetSearch` — 193–195 | Каждый `loadRoles()` добавляет ещё один вечный `collect`. Дополнительно `searchRoles` (177–188) перезаписывает `roles`, а живой коллектор затем снова отдаёт полный список — результат поиска «прыгает». Хранить `Job`, отменять предыдущую подписку, убрать вызов из `LaunchedEffect`; отмену не глотать в `catch (Exception)` |
| O3 | да | `ChatDetailViewModel.kt:114`, `327–328`; `onCleared` в файле отсутствует | `sendJobScope` — свой `SupervisorJob` вне `viewModelScope`; `cancelSending` пересоздаёт его, но при уничтожении ViewModel никто не отменяет текущий scope. `onCleared()` должен отменить актуальный `sendJobScope` и вызвать `super.onCleared()` |

## 3. Дополнительные дефекты (вне TASK.md)

### Критично

1. **API-ключи пишутся в логи.**
   `AiRepository.kt:74` печатает `apiKey=${settings?.apiKey}` целиком;
   `ProviderSettings.kt:128` — тоже. `Logger.init()` подменяет `System.out`
   (`Logger.kt:42–51`), поэтому все `println` попадают в in-app буфер LogTerminal,
   а оттуда — в Share Intent (`LogTerminalScreen.kt:95–110`). Ключ оказывается в
   logcat, в приложении и в пересланном тексте. Лечение: никогда не логировать
   `apiKey`/`password`/`token`/`Authorization`; в логгере — маска и фильтр.

2. **Секреты лежат открыто, а бэкап включён.**
   Пароли почты — plain SharedPreferences (`EmailSkill.kt:38–63`,
   `EmailAccount.kt:17`), пароль роутера — plain SharedPreferences
   (`HomeSkill.kt:118–152`), `apiKey` провайдеров — поле Room без шифрования.
   При `android:allowBackup="true"` (`AndroidManifest.xml:68`) всё это может уехать
   в облачный бэкап. Лечение: `EncryptedSharedPreferences`/Android Keystore,
   отключить или ограничить backup, для БД — SQLCipher (потребует согласования
   зависимости по правилу 2 TASK.md).

3. **Внешние навыки без обязательной подписи.**
   `ExternalSkillRepository.kt:293–303`: если в манифесте нет `sha256`, навык
   регистрируется без проверки. `PythonSkill` исполняет присланный код
   (`PythonSkill.kt:39+`). Компрометация skill-хранилища = выполнение кода.
   Сделать `sha256`/подпись обязательными, а исполнение — с ограничениями.

### Высокий приоритет

4. **Планировщик принадлежит Activity.**
   `MainActivity.kt:124–128` запускает `TaskScheduler.start(lifecycleScope)`;
   `SchedulerService` только держит foreground-уведомление
   (`SchedulerService.kt:21–26`), а `BootReceiver` стартует сервис, но не
   планировщик (`BootReceiver.kt:9–12`). После смерти Activity или перезагрузки
   задачи не выполняются, хотя сервис «висит». Вынести владение в
   `Application`/`SchedulerService`, а периодику — в WorkManager (зависимость
   уже есть, `build.gradle.kts:125`).

5. **Логика пропущенных задач и перезапусков сломана.**
   `TaskScheduler.kt:185–191`: `isMissed` сравнивает только время (`time < now`)
   и `lastExecuted != today`, но игнорирует день недели/число/дату из cron.
   После наступления времени weekly/monthly/one-time задача будет срабатывать
   каждый день. Вдобавок `_lastRun` — только in-memory
   (`TaskScheduler.kt:36`), в `persistTasks()` сохраняется лишь `lastRunAt` для
   интервальных задач (`81–106`), поэтому после перезапуска процесса дневные
   задачи могут сработать повторно в тот же день. Считать следующее occurrence
   по полному cron и сохранять дату последнего выполнения.

6. **`runBlocking` — системная привычка, не только B2.**
   `MainActivity.kt:132` (внутри `lifecycleScope`, т.е. Main), `TaskScheduler.kt:49`
   (конструктор Hilt — создаётся на главном потоке), `97`, `332`, `TaskQueue.kt:279`
   (внутри `runBlocking` — сетевой вызов LLM!), `ContextEngine.kt:296`,
   `ProactiveTrigger.kt:183, 285, 308`, `BlindDispatcher.kt:473–490`.
   B2 закрывает только `presentation`; остальное — отдельный технический долг,
   кандидат в отчёт и в план после задач.

### Средний приоритет

7. **Гонка «стоп → новая отправка».** `cancelSending()` отменяет старый Job, но
   старый `finally` (`ChatDetailViewModel.kt:1548–1551`) и `catch`
   (`386–396`) могут выставить `isSending=false`/`processingWorkStatus=null` уже
   после старта новой отправки. Сбрасывать состояние только если это всё ещё
   текущий Job.

8. **Повторная отправка «перевешивает» вложения.** `resendMessage`
   (`ChatDetailViewModel.kt:621–631`) читает вложения с base64 и передаёт в
   `sendMessage`, а `saveAttachmentsForMessage` копирует с тем же `id` и
   `OnConflictStrategy.REPLACE` (`AttachmentRepository.kt:152–156`) — строки
   переезжают на новое сообщение, у исходного вложения исчезают. Нужно либо
   копировать с новыми `id`, либо явно документировать семантику.

9. **Лишняя работа в `processWithAgent`.** `chatHistory` на 1400 не используется;
   `fetchAiResponse` (403) — мёртвый код; контекст строится рядом дважды.
   Убрать отдельным коммитом после B1/B2/B3 (не входит в их scope).

10. **Цикл планировщика каждые 5 секунд.** `TaskScheduler.kt:217` — `delay(5_000L)`
    при комментарии «Пауза 60 секунд» и минутной гранулярности cron. Плюс строка
    `Scheduler check` в лог каждые 5 секунд. Перейти на 30–60 с или сон до
    следующего события.

11. **Деструктивный fallback БД.** `AppModule.kt:594–595` —
    `.fallbackToDestructiveMigration()` и пропущенная миграция 23; версия 25,
    `exportSchema = false` (`AppDatabase.kt:43–44`). При несовпадении схемы
    пользователь молча теряет чаты, память и настройки. Добавить миграции,
    убрать fallback, включить экспорт схемы.

12. **Python стартует на главном потоке.** `PaiApplication.kt:46–56` —
    `Python.start(AndroidPlatform(this))` и `PythonVerifier.init(this)` в
    `onCreate`. Тяжёлый холодный старт/риск ANR. Инициализировать лениво и не на
    Main.

13. **Ошибка выбора камеры.** `CameraService.kt:180–184` берёт
    `availableCameraInfos.firstOrNull()?.cameraSelector` — это не обязательно
    привязанная камера. Хранить фактически выбранный селектор в сервисе/VM.

### Низкий приоритет / гигиена

14. **Логирование**: ~939 `println` по проекту; буфер логгера синхронизирован и
    на каждую строку дёргает слушателей (`Logger.kt:83–101`); в лог пишутся
    целые промпты/контекст (`ChatDetailViewModel.kt:1385–1387`,
    `AiRepository.kt:74, 264, 500`). Это и приватность, и лишняя нагрузка.
15. **Долги в коде**: 64 `TODO/FIXME`, заглушка `MessageProcessor.updateMessageMetadata`
    (`MessageProcessor.kt:85–89`), битая строка лога
    `TaskScheduler.kt:77` (`"҉{e.message}"` — потерян `$`), мёртвый
    `fetchAiResponse` (403), KSP-предупреждение `AttachmentDao.kt:71`.
16. **Сборка/воспроизводимость**: `buildPython("C:/Users/Arthomas/...")`
    (`app/build.gradle.kts:73`) — путь только этой машины; большинство Python-
    пакетов без версий (76–98) — сборка зависит от даты; `targetSdk = 34` при
    `compileSdk = 35` (12, 17) — для Google Play нужен 35+; `isMinifyEnabled = false`
    (41) и ~179 МБ debug APK. Менять только с согласованием: правило 2 TASK.md
    запрещает трогать версии зависимостей. Ещё: `.kotlin/` создаётся сборкой, но
    не указан в `.gitignore` — вечно untracked.
17. **Тесты**: на B1–B5/O1–O3 нет ни одного теста; существующие пять покрывают
    утилиты. Для проверки отмены/порядка/флагов нужны корутинные тесты, но
    `kotlinx-coroutines-test` — новая зависимость, т.е. требует разрешения
    (правило 2).

## 4. Предлагаемый процесс работ по TASK.md

### 4.1 Подготовка (до первой задачи)

1. `git switch -c claude-work a8e216a` — от baseline, как требует TASK.md.
2. Удалить/вынести из копии `.gradle`, `build`, `app/build`, `.kotlin` (сейчас
   они содержат пути `C:\Users\Arthomas\...` и ломают KSP unit-тестов). Проверить:
   `gradlew :app:assembleDebug` — зелёный, `git status` — только ожидаемое.
3. Зафиксировать baseline в `REPORT.md` (коммит, время сборки, результат тестов).
4. Не коммитить `TASK.md` и `AUDIT.md` в `claude-work` без решения заказчика —
   это не код задачи.

### 4.2 Порядок (одна задача = один коммит = одна сборка)

Волна A (независимые файлы):
1. **B4** — `ProviderSettingsViewModel.kt`, ~15 мин.
2. **B5** — `CameraViewModel.kt` (+ при необходимости `CameraScreen.kt`,
   `CameraService.kt`), ~30 мин; проверить поворотом экрана.
3. **O2** — `RoleViewModel.kt` + `RoleListScreen.kt`, ~20 мин.

Волна B (один файл `ChatDetailViewModel.kt`, строго последовательно):
4. **O3** — `onCleared`, ~5 мин.
5. **B2** — `init`/доставка уведомления, ~30 мин (см. ловушку ниже).
6. **B1** — отмена в `processWithAgent`, ~20 мин.
7. **B3** — `loadChat` на `getByMessageIdWithoutContent`, ~20 мин.
8. **O1** — `StateFlow` статусов, `DecisionEngine` + `AiRepository` +
   `WakeWordService` + VM, ~1.5–2 ч; последним, потому что он меняет сквозную
   передачу статуса и затронет больше файлов.

Параллелить не стоит: общий рабочий каталог, общий `REPORT.md`, один Gradle-
daemon; выигрыш не окупает конфликты. Если очень нужно — отдельные worktree на
B4/B5/O2, но merge всё равно последовательный.

### 4.3 Гейт после каждой задачи

```powershell
.\gradlew.bat :app:assembleDebug --console=plain   # правило 4, обязательно
git diff --check                                   # пробелы/маркеры конфликтов
git diff --stat                                    # только файлы задачи (+ минимум соседних)
git diff a8e216a -- build.gradle.kts app/build.gradle.kts gradle gradle.properties  # пусто (правило 2)
```

Проверки по критериям (пример; выполнять до коммита):

```text
B1: в processWithAgent есть catch (CancellationException) { throw e } до общего catch
B2: rg "runBlocking" app/src/main/java/com/pai/android/presentation -> пусто
B3: в loadChat нет getByMessageId( (только ...WithoutContent)
B4: у checkCompatibility есть finally, сбрасывающий isCheckingCompatibility
B5: нет раннего return по isInitialized без перепривязки previewView
O1: нет delay(500) в ChatDetailViewModel; статус приходит из StateFlow
O2: loadRoles хранит Job и отменяет предыдущий; в RoleListScreen нет лишнего вызова
O3: onCleared отменяет sendJobScope
```

Финально: `gradlew :app:testDebugUnitTest` (после чистой подготовки кэшей) и
прогон всех grep-проверок. Коммит: `fix(B1): ...`, `perf(O1): ...` и т.д.

### 4.4 Ловушки, которые надо проговорить исполнителю

- **B1.** Ловить именно `kotlinx.coroutines.CancellationException` и пробрасывать;
  не писать сообщение об ошибке при отмене. `finally` не должен сбрасывать статус
  новой отправки — сверять Job.
- **B2.** Не получить дубль уведомления: `pendingNotificationFlow` эмитит
  текущее значение сразу при подписке. Либо все проверки + доставка в одной
  корутине до старта наблюдателя, либо один путь через Flow без чтения
  companion-переменной. `existingCount` заменить на `getMessageCount`.
- **B3.** UI использует `localPath`; не «оптимизировать» `resendMessage` заодно —
  ему base64 нужен. Room-warning про `contentBase64` останется, это нормально.
- **O1.** Сначала ввести совместимые свойства-обёртки над `StateFlow`, чтобы не
  править все точки записи; затем удалить опрос. Проверить голосовой флаг из
  `WakeWordService` и имя модели из `AiRepository`.
- **O2.** После отмены Job коллектор может бросить `CancellationException` —
  не превращать это в `errorMessage`.
- **B5.** Перепривязывать на новый `PreviewView`/`LifecycleOwner`, провайдер
  кэшировать; отдельно проверить, что индикатор front/back не врёт.

## 5. Что оптимизировать в самом приложении (после задач)

Приоритеты:

- **P0 — безопасность.** Убрать секреты из логов (маска в `Logger`, чистка
  `AiRepository.kt:74`, `ProviderSettings.kt:128`), перевести почту/роутер/ключи
  на Keystore/EncryptedSharedPreferences, ограничить `allowBackup`, сделать
  `sha256` внешних навыков обязательным.
- **P1 — надёжность.** Владелец планировщика — `Application`/`SchedulerService` +
  WorkManager; исправить `isMissed`; убрать `runBlocking` с Main; закрыть B1/B2/O3;
  убрать `fallbackToDestructiveMigration`, добавить миграции.
- **P2 — производительность и батарея.** O1 (`StateFlow` вместо 2 Гц), пакетный
  запрос вложений (`getByMessageIds`) вместо N+1 в `loadChat`, сон планировщика
  30–60 с, удаление неиспользуемого `chatHistory`, снижение объёма логов,
  ленивый старт Python.
- **P3 — сборка/размер.** R8 + shrink в release, закрепление Python-зависимостей,
  перенос `buildPython` из абсолютного пути в конфиг/переменную, `targetSdk 35`,
  при необходимости — App Bundle/сплиты. Это отдельные решения: правило 2
  TASK.md запрещает менять зависимости в рамках текущих задач.
- **P4 — тесты.** Корутинные тесты на B1 (отмена не попадает в error), B2
  (порядок/одна доставка), B4 (`finally`), O2 (одна подписка). Добавление
  `kotlinx-coroutines-test` — только после согласования (новая зависимость).

## 6. F1 — три предложения по развитию (не реализовывать без выбора)

| Предложение | Что даёт | Точка входа | Оценка |
|---|---|---|---|
| **1. Надёжный фоновый планировщик** — владелец `SchedulerService`/`Application`, WorkManager для периодики, корректный расчёт следующего запуска | Задачи и проактивные сценарии выживают после смерти Activity, перезагрузки, Doze; меньше ложных/пропущенных запусков | `MainActivity.kt:124–128`, `TaskScheduler.kt:117–224`, `SchedulerService.kt`, `BootReceiver.kt`; WorkManager уже подключён (`build.gradle.kts:125`) | 1–2 дня, средний риск |
| **2. Стриминг ответов и честная отмена** — SSE/потоковый вывод, отмена реального сетевого запроса, без 2 Гц-опроса | Первый токен сразу, «стоп» действительно останавливает генерацию, меньше батареи и подвисаний | `AiRepository.sendMessage` (сетевой путь), `ChatDetailViewModel.processWithAgent`/`sendMessage`, `DecisionEngine.processQuery` | 2–3 дня, средне-высокий риск |
| **3. Хранилище секретов и безопасные логи** — Keystore/EncryptedSharedPreferences, маска секретов в логгере, запрет `allowBackup` для чувствительных данных | Ключи и пароли не утекают через logcat/LogTerminal/Share и бэкап; резко меньше последствий утери телефона | `ProviderSettingsRepository`, `EmailSkill`/`EmailAccount`, `HomeSkill`/`RouterConfig`, `Logger.kt`, `AndroidManifest.xml:68`, `AiRepository.kt:74` | ~1 день, низкий риск |

## 7. Что не делал и почему

- **Не менял код** и не создавал ветку `claude-work`: запрос был на проверку и
  предложения, а не на исправления; правила 5–6 TASK.md (один коммит на задачу,
  только названные файлы) относятся к исполнению задач.
- **Не трогал версии** Gradle/AGP/Kotlin/Hilt/зависимостей (правило 2) и
  `local.properties`/ключи/подписи (правило 3).
- **Не трогал оригинал** в `C:\Users\Arthomas\.openclaw\workspace\projects\Pai_Android1`.
- **Не создавал `REPORT.md`** — это отчёт исполнителя после закрытия задач; этот
  файл (`AUDIT.md`) — входной аудит и список предложений. F1-предложения выше
  можно перенести в `REPORT.md` при старте работ.
- **Не проверял на устройстве/эмуляторе** поворот камеры, «стоп» и планировщик —
  только код, сборка и unit-тесты; для B5 и B1 ручная проверка обязательна.
- **Чистил только кэши** `.gradle`/`.kotlin` (перенесены, не удалены), чтобы
  получить достоверный прогон тестов; исходники не затронуты.

## 8. Результат unit-тестов после очистки кэшей

`:app:testDebugUnitTest` — **BUILD SUCCESSFUL** (2m12s). 5 наборов (`SkillTrustTest`,
`StepVerdictTest`, `WebAssetVerifierTest`, `WorkspacePathsTest`, `IdentityTest`),
**34 теста, 0 падений, 0 пропусков**. Это подтверждает, что код baseline рабочий;
падали именно кэши, перенесённые из `C:\...`.
