# Планировщик, звонки, контакты и SMS — аудит

Дата: 03.12.2026  
Ревизия кода: `9d75a76`  
Проверка: чтение исходников и `:app:testDebugUnitTest`; на реальном телефоне
звонки/SMS не запускались.

## 1. Короткий вывод

**Планировщик** сейчас — это foreground-цикл внутри `MainActivity`, а не
фоновый планировщик. Пока экран приложения жив, простые ежедневные задачи
могут срабатывать. После закрытия/уничтожения Activity цикл останавливается:
`SchedulerService` держит процесс, но не запускает планировщик, а
`SchedulerWorker` нигде не зарегистрирован. Кроме того, логика «пропущенной»
задачи не различает день недели/дату и ломает multi-time cron.

**Звонки, контакты и SMS** в основном контуре работают через
`AgentTaskRunner` и проходят `AgentActionPolicy`: звонок и SMS требуют
подтверждения. Но есть два обходных пути — legacy `agent_query` и фоновые
задачи через `ReActAgent` — где подтверждения не применяются. Также нет
разрешения контакта по имени: «позвони маме» без готового номера не имеет
надёжного пути. SMS не подтверждает фактическую отправку/доставку, а
несколько опасных permissions объявлены, но не используются.

## 2. Как сейчас работает планировщик

### Модель

`ScheduledTask` (`agent/ScheduledTask.kt`) хранит:

- `cronExpression`: `HH:MM`, `DD HH:MM`, `dow HH:MM`,
  `YYYY-MM-DD HH:MM` или несколько значений через запятую;
- `intervalMinutes` — альтернатива cron;
- `lastRunAt` — используется только для interval-задач;
- `enabled`.

Три задачи создаются по умолчанию: новостной дайджест в 09:00, вечернее
резюме в 21:00 и heartbeat каждый час с 08:00 до 22:00
(`ScheduledTask.DEFAULT_TASKS`).

### Хранение и запуск

`TaskScheduler` — singleton (`agent/TaskScheduler.kt`):

- загружает JSON из permanent memory (`scheduler/tasks`);
- при загрузке добавляет недостающие default-задачи;
- запускает корутину, которая проверяет задачи каждые **5 секунд**
  (`delay(5_000L)`), хотя комментарий обещает 60 секунд;
- для interval-задач сравнивает `lastRunAt` с `intervalMinutes`;
- для cron-задач сравнивает `HH:MM`, день недели/месяца/дату;
- при срабатывании вызывает `DecisionEngine.processScheduledTask()`;
- результат пишет в `DecisionEngine.pendingNotificationResult` и в
  `PersistentContext.pendingTaskNotification`.

`MainActivity.startAgentServices()` запускает это через
`taskScheduler.start(lifecycleScope)`. `SchedulerService` — только
foreground-уведомление, сам планировщик в нём не создаётся. `BootReceiver`
запускает сервис, но не `TaskScheduler`.

`SchedulerWorker` (`worker/SchedulerWorker.kt`) существует отдельно:

- должен проверять задачи раз в 15 минут;
- но `SchedulerWorker.schedule(...)` нигде не вызывается;
- даже если бы вызывался, он только показывает уведомление с текстом
  промпта, а не выполняет задачу;
- interval-задачи он не понимает (`cron=""`).

## 3. Дефекты планировщика

### P0 — ломает ожидаемое поведение

1. **Планировщик живёт только вместе с Activity.**
   `MainActivity` передаёт `lifecycleScope`; при уничтожении Activity
   корутина отменяется. `SchedulerService` не запускает `TaskScheduler`,
   поэтому foreground-сервис не спасает. Задачи не работают после закрытия
   приложения.

2. **Фоновый fallback отсутствует.**
   `SchedulerWorker.schedule()` не вызывается ни в `PaiApplication`, ни в
   `BootReceiver`. Даже его вызов не дал бы выполнения: worker показывает
   только уведомление. Комментарий «WorkManager для фоновых задач» не
   соответствует коду.

3. **Multi-time cron срабатывает только один раз в день.**
   Условие `lastExecuted != today` блокирует все последующие времена:
   heartbeat `08:00,09:00,...,22:00` после первого запуска больше не
   выполняется в этот день.

4. **`isMissed` игнорирует день недели/дату.**
   Проверяется только «время задачи меньше текущего» и «сегодня ещё не
   запускалась». Поэтому weekly/monthly/one-time задача после первого
   запуска повторяется каждый следующий день после указанного времени.

5. **Первый пропущенный запуск не выполняется.**
   `isMissed` требует `lastExecuted != null`; у только что добавленной
   задачи `lastExecuted` пуст, поэтому пропуск не компенсируется.

6. **Задачи выполняются через legacy-движок без policy.**
   `TaskScheduler` вызывает `DecisionEngine.processScheduledTask()`, а тот
   уходит в старый ReAct/навыки. `ReActAgent` вызывает
   `tool.execute(...)` напрямую и не проверяет
   `AgentTool.requiresConfirmation`. В результате фоновая задача может,
   например, отправить SMS или изменить расписание через
   `TaskSchedulerTool` без подтверждения.

### P1 — портит UX и данные

7. **История запусков не durable.**
   `_lastRun` — обычная `MutableStateFlow` в памяти; после перезапуска
   приложения она пуста. `lastRunAt` у interval-задач сохраняется, у cron —
   нет.

8. **Результат живёт в одном слоте.**
   `pendingNotificationResult` и `pendingTaskNotification` — одиночные
   значения. Две задачи, завершившиеся подряд, перетирают результат друг
   друга. Если чат не открыт, результат может потеряться.

9. **Неправильный ключ доставки.**
   `ChatDetailViewModel.deliverPendingNotification()` читает
   `agent_state/agent_state`, а `PersistentContext` пишет
   `persistent_context/agent_state`. Fallback-доставка при открытии чата не
   находит сохранённое уведомление.

10. **`onTaskResult` не используется.**
    Колбэк передаётся в `TaskScheduler.start(...)`, но
    `executeScheduledTask()` его не вызывает. Основная доставка идёт через
    статический StateFlow, что делает поведение зависящим от открытого
    экрана.

11. **Редактирование multi-time cron в UI схлопывает расписание.**
    Диалог читает только первое значение (`firstCron`) и при сохранении
    создаёт один `HH:MM`. Так heartbeat из 15 времён можно случайно
    превратить в одну задачу на 08:00.

12. **Planner и инструмент говорят на разных языках.**
    `AgentPlanner` предлагает `command=create|list|delete|schedule`, а
    `TaskSchedulerTool` понимает `list|add|remove|run_now`. Запрос
    «создай задачу» может привести к `Неизвестная команда: create`.

13. **Interval-задачи плохо отображаются.**
    `executeList()` печатает `cronExpression` (у interval он пустой) и не
    показывает `lastRunAt`; UI показывает только первое время и
    «(N times)» без нормального описания.

14. **Default-задачи всегда включены и не удаляются.**
    Три задачи, включая дорогой heartbeat каждый час, добавляются
    автоматически. В UI системные задачи нельзя удалить, можно только
    выключить.

15. **`runBlocking` в UI/инициализации.**
    `persistTasks()` и `saveNotification()` используют `runBlocking` поверх
    Room; `addTask()` вызывается из Compose UI и пишет в БД на главном
    потоке. Это риск ANR и лишних задержек.

### P2 — развитие

- нет часового пояса/DST и явной политики «что делать при переводе часов»;
- нет точного `AlarmManager`-пробуждения для ближайшей задачи, хотя
  `SCHEDULE_EXACT_ALARM` уже объявлен;
- нет статуса «следующий запуск», «последний результат», «выполняется»;
- нет кнопки `run now` в UI (только через инструмент);
- нет дедупликации и идемпотентного ключа запуска;
- нет ограничения на количество/частоту LLM-вызовов из задач;
- нет тестов на cron/interval/перезапуск/доставку.

## 4. Как сейчас работают звонки, контакты и SMS

### Основной контур

`AgentPlanner` выбирает навык по смыслу:

- `contacts` — поиск/добавление;
- `call` — `call_call`/`call_dial`;
- `sms` — `sms_send`.

`AgentTaskRunner` перед выполнением вызывает `AgentActionPolicy`:

- `contacts` — чтение или локальная запись, без подтверждения;
- `call` — `EXTERNAL/HIGH`, подтверждение обязательно;
- `sms` — `EXTERNAL/HIGH`, подтверждение обязательно.

После подтверждения `AgentStepExecutor` вызывает соответствующий skill.

### `CallSkill`

- Если приложение на foreground и есть `CALL_PHONE` — сразу
  `Intent.ACTION_CALL` на `tel:<number>`.
- Иначе — уведомление с `ACTION_CALL`/`ACTION_DIAL`; пользователь нажимает
  и уже система выполняет действие.
- Номер берётся из `number`/`phone`; имени контакта skill не знает.
- Отдельного `CallTool` нет, поэтому legacy ReAct/WorkManager до звонка не
  добираются.

### `ContactsSkill`

- Ищет только по `ContactsContract.CommonDataKinds.Phone`:
  имя, номер, contactId, тип.
- Умеет `contacts_search/list` и `contacts_add`.
- Добавление не пишет в базу напрямую, а открывает системную форму
  `ACTION_INSERT` — это безопасно, но результат не подтверждается.
- Возвращает только форматированный текст, без структурированных данных.

### `SmsSkill`

- При наличии `SEND_SMS` вызывает
  `SmsManager.getDefault().sendTextMessage(number, null, text, null, null)`.
- При отсутствии разрешения/ошибке открывает `ACTION_SENDTO` с
  `smsto:<number>` и текстом.
- Не запрашивает sent/delivery PendingIntent, не разбивает длинные
  сообщения через `divideMessage`, не выбирает SIM.
- `SmsTool.requiresConfirmation = true`, но legacy `ReActAgent` это поле не
  проверяет; новый рантайм проверяет через policy.

## 5. Дефекты и риски communications

### P0

1. **Нет разрешения контакта по имени.**
   «Позвони маме»/«напиши жене» требуют, чтобы planner заранее получил
   номер. `ContactsSkill` не отдаёт структурированный номер, а
   `CallSkill`/`SmsSkill` не умеют `contact_name`. В итоге в `tel:` может
   уйти «мама» или задача завершится ошибкой.

2. **Legacy/фоновый обход подтверждений.**
   `agent_query` в policy помечен как `READ` без approval, хотя внутри
   может выполниться legacy DecisionEngine. Фоновые задачи идут через
   `ReActAgent`, который исполняет `SmsTool`/`TaskSchedulerTool` напрямую.
   Это позволяет отправить SMS или изменить расписание из задачи без
   человека.

3. **SMS не подтверждает отправку.**
   `sendTextMessage` с `null` sent/delivery intent возвращает управление
   сразу; приложение говорит «SMS отправлено», даже если сообщение не
   ушло. `SmsTool` дополнительно ставит `sms_sent=true`.

4. **Лишние опасные permissions.** (Исправлено: `READ_CALL_LOG` и
   `READ_SMS` удалены; `WRITE_CONTACTS` теперь используется для CRUD
   контактов.)

### P1

5. **Поиск контактов ограничен.**
   Нет email/адреса, нет группировки дублей (один контакт с несколькими
   номерами даёт несколько строк), нет ранжирования, пагинации и
   структурированного результата.

6. **`ContactsTool` требует `query` даже для добавления.**
   Схема инструмента объявляет `required:["query"]`, хотя для
   `contacts_add` нужны `name`/`phone`. Это ломает native tool calling в
   legacy-контуре.

7. **Звонок не проверяет номер.**
   Нет нормализации/валидации, нет выбора SIM, нет проверки
   `POST_NOTIFICATIONS` перед fallback-уведомлением. `isAppForeground()`
   использует `ActivityManager`, хотя в `PaiApplication` уже есть
   надёжный флаг.

8. **SMS не умеет длинные сообщения и dual-SIM.**
   Нет `divideMessage`/multi-part, нет выбора subscription, пустой текст
   не отклоняется, нет статуса доставки.

9. **Нет истории звонков и SMS.**
   `READ_CALL_LOG`/`READ_SMS` объявлены, но сценариев «кто звонил»,
   «пропущенные», «последнее SMS» нет. Пользователь видит только
   отправку.

10. **Нет тестов.**
    Ни `TaskScheduler`, ни `CallSkill`, ни `ContactsSkill`, ни `SmsSkill`
    не покрыты unit/instrumented-тестами. Текущие 207 unit-тестов эти
    модули не проверяют.

## 6. Что предлагаю

### P0 — сначала безопасность и предсказуемость

1. **Сделать планировщик сервисным, а не Activity-зависимым.**
   Запускать `TaskScheduler` в `SchedulerService.onCreate()` с
   собственным `CoroutineScope`, останавливать в `onDestroy()`.
   `BootReceiver` уже запускает сервис; после этого задачи переживут
   закрытие UI и перезагрузку (в пределах разрешений ОС).

2. **Ввести единый `ScheduleCalculator` без Android-зависимостей:**
   `nextRunAt(task, from)`, `isDue(task, now, lastRun)`, `isTerminal`.
   Хранить `lastRunAt` и `lastResult` для всех типов задач, а не только
   interval. Тесты: daily/multi-time/weekly/monthly/one-time/DST/перезапуск.

3. **Починить multi-time и one-time:**
   `lastRun` должен быть timestamp/ключ запуска, а не только дата;
   one-time после успеха выключать; weekly/monthly проверять день/дату в
   `isMissed`, а не только время.

4. **Разделить scheduler и исполнение.**
   Запускать задачу через `AgentTaskRunner` (или отдельный restricted
   executor) с `ScheduledTask` как источником. В фоне разрешать только
   read-only шаги; `EXTERNAL`/`IRREVERSIBLE` — не выполнять, а присылать
   уведомление «требуется подтверждение». Записать это в политику, а не
   в промпт.

5. **Починить ReAct-обход.**
   В `ReActAgent` перед `tool.execute()` проверять
   `tool.requiresConfirmation`; для фонового контекста возвращать
   `ConfirmationRequired`, а не выполнять. Это закроет `SmsTool` и
   мутирующий `TaskSchedulerTool`.

6. **Убрать лишние permissions** или реализовать сценарии. (Сделано:
   `READ_CALL_LOG`/`READ_SMS` удалены, `WRITE_CONTACTS` используется для
   CRUD контактов; остаются `CALL_PHONE`, `SEND_SMS`, `READ_CONTACTS`.

### P1 — удобство и надёжность

7. **`ContactResolver` + структурированный результат.**
   `ContactsSkill.search` возвращает `data` со списком
   `{contactId, name, number, type}`; `CallSkill`/`SmsSkill` принимают
   `contact_name` и локально разрешают его. Если совпадений несколько —
   вернуть уточняющий вопрос, а не звонить/писать наугад.

8. **SMS через `SmsManager` правильно:**
   `divideMessage` + `sendMultipartTextMessage`, `sentIntent` и
   `deliveryIntent`, `SubscriptionManager` для выбора SIM, статус
   `SENDING/SENT/DELIVERED/FAILED`. Пока статуса нет — не писать
   «отправлено», писать «передано в SMS-приложение/на отправку».

9. **Звонки:**
   нормализовать номер, использовать `PaiApplication.isForeground`,
   проверять `POST_NOTIFICATIONS`, поддержать выбор SIM через
   `TelecomManager`/`PhoneAccountHandle`, добавить историю звонков только
   если реально нужна (иначе убрать permission).

10. **Delivery scheduler:**
    отдельная очередь `scheduled_runs` в Room, уведомление через
    `ProactiveNotifier`/отдельный канал, корректный `chatId`, дедуп,
    `PendingIntent` на открытие чата, приватный текст на lock screen.

11. **UI планировщика:**
    показывать next run/last run/status/result, кнопку Run now, не
    схлопывать multi-time cron, валидировать дату/день, отдельно
    обрабатывать interval, разрешить отключать/удалять defaults.

### P2 — развитие

12. **AlarmManager + WorkManager.**
    Точное пробуждение для ближайшей задачи (`setExactAndAllowWhileIdle`,
    с проверкой `canScheduleExactAlarms`), WorkManager — страховка раз в
    15 минут. WorkManager не должен притворяться, что выполнил LLM-задачу.
13. **Ограничения стоимости:** лимит LLM-вызовов на задачу, запрет
    бесконечных interval-задач, отключение heartbeat по умолчанию.
14. **Локальные/приватные задачи:** возможность выполнять контакты/SMS
    без облака, явная маркировка «данные уйдут провайдеру».
15. **Тесты:** JVM-тесты для schedule calculator, contact resolver,
    нормализации номера, SMS-статусов; instrumented — с fake
    ContentResolver/Telephony.

## 7. Что проверено и что нет

- `:app:testDebugUnitTest` — 207 тестов, 0 падений (текущий набор).
- Отдельных тестов планировщика/звонков/контактов/SMS нет.
- Реальный звонок и отправка SMS не выполнялись: для этого нужен телефон,
  SIM и разрешения; в текущей среде `adb` недоступен.
- Выводы по поведению сделаны по коду; самые важные места помечены выше.

## 8. Что реализовано 03.12.2026

- Планировщик запускается из `SchedulerService`, а не из `lifecycleScope`
  Activity. Сервис инициализирует провайдеров/роли и держит собственный scope.
- Добавлены `ScheduleCalculator` (чистый расчёт daily/multi-time/weekly/
  monthly/one-time с catch-up) и durable-поля `createdAt`, `lastRunAt`,
  `lastStatus`, `lastResult` в `ScheduledTask`.
- Исправлены multi-time cron, повтор weekly/monthly/one-time, первый
  пропущенный запуск и одноразовые задачи; последние отключаются после
  выполнения.
- `SchedulerWorker` реально зарегистрирован и выполняет созревшие задачи,
  если сервис не работает; `SchedulerAlarmScheduler` будит сервис точным
  alarm (с fallback на inexact).
- Результаты идут в durable-очередь `SchedulerResultStore`; фоновые
  результаты показываются через `SchedulerNotifier`, а открытый чат
  забирает очередь без потери нескольких результатов.
- `ReActAgent` больше не выполняет инструменты с confirmation contract;
  `SmsTool`, `TaskSchedulerTool`, удаление памяти/файлов/календаря и
  uninstall заблокированы в legacy/фоновом пути.
- Добавлен экран «Подтверждения»: внешние команды и необратимые действия
  можно выполнять без диалога (оба переключателя отключают все
  подтверждения). Настройка применяется в `AgentTaskRunner`.
- Голосовой путь `WakeWordService` переведён с legacy `processQuery`
  на `AgentTaskRunner`: та же политика и тот же журнал, что у текста.
  В фоне при выключенном автоподтверждении внешняя команда быстро
  возвращает ошибку, а не ждёт 5 минут без UI.
- `ContactResolver` разрешает имя контакта локально; `CallSkill`/`SmsSkill`
  принимают `contact_name`, нормализуют номер и не звонят наугад при
  неоднозначности. Поиск контактов группирует дубли и возвращает email.
- `ContactsSkill` теперь умеет полноценный CRUD: `contacts_add` создаёт
  контакт напрямую при `WRITE_CONTACTS`, `contacts_update` меняет имя/
  телефон/email, `contacts_delete` удаляет. Удаление требует approval
  (или включённого автоподтверждения необратимых действий). Без
  `WRITE_CONTACTS` добавление откатывается в системную форму.
- SMS: multipart, sent/delivery PendingIntent, выбор subscription_id,
  честный статус «передано на отправку», `SmsStatusReceiver` с уведомлением
  о фактической отправке/доставке.
- Удалены неиспользуемые `READ_CALL_LOG`/`READ_SMS`; `WRITE_CONTACTS`
  используется для CRUD контактов. Звонок в фоне проверяет notification
  permission, dialer отделён от прямого звонка.
- UI планировщика: next/last run, статус, run now, сохранение multi-time
  cron при редактировании, валидация даты/времени.
- Тесты: **224 unit**, 0 падений; **25 instrumented**, 0 падений. Новые
  JVM-тесты: `ScheduleCalculatorTest`, `SchedulerTaskCodecTest`,
  `ApprovalPolicyTest`; policy-тесты дополнены call/SMS/scheduler.
