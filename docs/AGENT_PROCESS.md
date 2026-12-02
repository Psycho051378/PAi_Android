# Agent process — планирование, исполнение, контроль

Ветка: `feature/agent-process` (от `claude-work`). Реализован управляемый
агентный цикл поверх существующих `AgentPlanner` / `DecisionEngine` / навыков.

## 1. Что построено

```
сообщение пользователя
        │
        ▼
AgentTaskRunner.run() ──► AgentTask (Room, status)
        │
        ├─ planning:  AgentPlanner ─► AgentPlanFactory ─► TaskPlan
        │                                      │
        │                             AgentPlanValidator (схема/навыки/лимиты)
        │
        ├─ policy:    AgentActionPolicy (read/local write/external/irreversible)
        │
        ├─ approval:  AgentApprovalBroker ─► диалог в чате
        │
        ├─ execution: AgentStepExecutor (skill / tool / ai_chat / legacy)
        │             AgentVariableResolver ({var}, {var.field})
        │
        ├─ verification: AgentVerifier / AgentVerification (evidence, не слова)
        │
        └─ journal: AgentTaskRepository (agent_tasks + agent_steps)
```

Ключевые файлы:

| Слой | Файл |
|---|---|
| Контракт задачи и плана | `agent/runtime/AgentTaskModels.kt` |
| Политика риска | `agent/runtime/AgentActionPolicy.kt` |
| Валидатор плана | `agent/runtime/AgentPlanValidator.kt` |
| Проверка результата | `agent/runtime/AgentVerification.kt`, `AgentVerifier.kt` |
| Подстановка переменных | `agent/runtime/AgentVariableResolver.kt` |
| Подтверждения | `agent/runtime/AgentApprovalBroker.kt` |
| Исполнитель шага | `agent/runtime/AgentStepExecutor.kt` |
| Планировщик/журнал/цикл | `agent/runtime/AgentPlanFactory.kt`, `AgentTaskRunner.kt` |
| durable-журнал | `data/model/AgentTaskEntity.kt`, `data/local/AgentTaskDao.kt`, `migration 25→26` |
| UI | `ui/components/AgentTaskTimeline.kt`, `ui/screens/AgentTaskHistoryScreen.kt`, диалог в `ChatDetailScreen.kt` |
| Самосоздание навыков | `agent/skills/SkillForge.kt`, `SkillForgeSkill.kt` |

### Статусы задачи

`CREATED → PLANNING → RUNNING → VERIFYING → COMPLETED`
Ветки: `AWAITING_APPROVAL`, `FAILED`, `CANCELLED`.

### Инварианты

1. Каждый шаг пишется в журнал до и после выполнения.
2. Изменяющий шаг не становится `COMPLETED` без `evidence` от проверки.
3. `EXTERNAL`/`IRREVERSIBLE`/`CRITICAL` действия требуют подтверждения в UI
   (таймаут 5 минут = отказ).
4. Read-only шаг можно повторить; изменяющий — нет.
5. При сбое задача становится `FAILED` с причиной, а не «успешной» по ответу модели.
6. После рестарта автоматически продолжаются только read-only задачи; действия
   с побочными эффектами ждут человека.
7. Самосоздание навыка: JSON-манифест → запрещённые конструкции →
   синтаксис Python → smoke-прогон → sha256 → запись → регистрация.
8. Сгенерированный навык при следующем использовании проходит как `ext_*` и
   требует подтверждения (fail-closed).

## 2. Как проверить

### 2.1 Сборка и тесты (без устройства)

```powershell
cd 'D:\Claude sandbox\Pai_Android1'
.\gradlew.bat :app:assembleDebug --console=plain
.\gradlew.bat :app:testDebugUnitTest --console=plain
```

Ожидание:

- `assembleDebug` — `BUILD SUCCESSFUL`;
- unit-тестов **54**, падений 0 (старые 34 + новые `AgentActionPolicyTest`,
  `AgentPlanValidatorTest`, `AgentVerificationTest`, `AgentVariableResolverTest`,
  `AgentPlanSerializationTest`).

Отдельно есть Android-регрессия для ICU-регулярок (JVM-тест её не ловит):

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest `
  "-Pandroid.testInstrumentationRunnerArguments.class=com.pai.android.agent.runtime.AgentVariableResolverAndroidTest"
```

Ожидание: 1 тест, 0 падений. Именно этот тест ловит `PatternSyntaxException`
на Android, из-за которой ранее падал первый запрос (`AgentVariableResolver`).

### 2.2 Установка на устройство

```powershell
.\gradlew.bat :app:installDebug
# или взять app/build/outputs/apk/debug/app-debug.apk
```

Нужны: Android 7+ (API 24), настроенный AI-провайдер (Settings → Providers),
разрешения по онбордингу. Для skill forge нужен рабочий Python (Chaquopy уже в APK).

### 2.3 Ручные сценарии

| # | Запрос | Что должно быть видно | Что это доказывает |
|---|---|---|---|
| 1 | «Какая погода в Петергофе?» | В чате карточка «Задача агента»: шаг `weather`, статус `подтверждён`, evidence «Получен непустой результат»; ответ в чате | планирование, выполнение, evidence |
| 2 | «Найди курс доллара и сохрани в файл usd.txt» | Несколько шагов (`web_search` → `file_system` → `ai_chat`); у файлового шага evidence «Файл найден: …»; в ответе путь | multi-step, переменные между шагами, проверка файла |
| 3 | «Отправь письмо на …» | Диалог «Требуется подтверждение» с названием шага, риском `HIGH` и эффектом `EXTERNAL` | risk policy и approval gate |
| 3a | В диалоге «Отклонить» | Задача `FAILED`, шаг `ошибка: Отклонено пользователем`, письмо не отправлено | запрет без подтверждения |
| 3b | Повторить и «Разрешить» | Письмо отправлено, шаг `подтверждён` | разрешённое действие + evidence |
| 4 | Запустить read-only задачу, убить приложение из recents, открыть снова | Settings → «Задачи агента»: задача и шаги на месте; в logcat `Agent runtime resumed 1 read-only task(s)` при наличии незавершённой read-only задачи | durable journal и resume |
| 5 | Settings → «Задачи агента» → любая задача | Список шагов, эффект/риск, observation, evidence, ошибки | журнал как источник правды |
| 6 | «Создай навык, который переводит температуру из C в F» | Диалог подтверждения (риск `CRITICAL`), затем сообщение с путём `.../workspace/skills/<id>.json`; манифест содержит `sha256`, скрипт `<id>.py` проходит smoke | skill forge pipeline |
| 7 | После сценария 6: «Переведи 25 C в F» | Планировщик видит новый `ext_*` навык; перед исполнением снова спрашивает подтверждение | динамические навыки + fail-closed |
| 8 | Включить Smart Router + Hybrid, задать задачу из 2–3 частей | В таймлайне видны `local`/`cloud`/`tool` шаги и финальный `synthesis`; ответ — цельный текст, а не склейка шагов | гибридный DAG и manager-сборка |
| 9 | «Сделай игру тетрис на HTML с градиентной графикой» | Шаг `project_build`; в `workspace/projects/тетрис` есть HTML/CSS/JS и `project.json`; Settings → Проекты показывает пользовательское название, файлы и статус | универсальный проектный цикл, проверки и repair |
| 10 | После сценария 9: «Игра не работает, исправь управление» | В контексте есть `[АКТИВНЫЙ ПРОЕКТ]`, шаг `project_fix`; файлы меняются, статус пересчитывается | продолжение существующего проекта |
| 11 | Settings → Проекты: поиск, фильтр, сортировка, группировка, «Удалить» | Список фильтруется и группируется; удаление спрашивает подтверждение и убирает каталог | управление проектами |
| 12 | Python-проект: после `project_build` появляется `project_test` | Диалог подтверждения запуска сгенерированного кода; после разрешения — вывод теста, `runtimeVerified`, статус в карточке проекта | runtime-проверка Python |
| 13 | Hybrid-план с падающим tool-шагом | В журнале: `FAILED` шаг, затем evidence `replan`, `SKIPPED` старые незапущенные шаги и новые шаги; задача продолжается и завершается synthesis | replan без потери уже полученных результатов |

Где смотреть:

- **В чате** — выдвижной слева таймлайн задачи и её шагов; диалог подтверждения.
  Уход из чата или переключение чата не отменяет уже запущенную задачу:
  выполнение живёт в `sendJobScope` вьюмодели, а не в `viewModelScope`; ответ
  пишется в Room и появится при возврате в чат.
- **Гибридный режим** — при включённом Smart Router + Hybrid задача получает
  типизированный DAG: `tool`/`local`/`cloud` шаги с `depends_on`, затем
  обязательный `synthesis` на управляющей модели. Результаты зависимых шагов
  передаются в промпт следующего шага; локальный шаг при ошибке уходит в
  облако (кроме `local_only`), финальный ответ собирает manager-модель, а не
  склейка строк. Старая ветка `AiRepository.handleHybrid` больше не
  запускается из чата.
- **Settings → Задачи агента** — история из Room (переживает рестарт).
  Завершённые задачи можно удалить по одной или очистить все сразу; активные
  (`PLANNING`, `RUNNING`, `AWAITING_APPROVAL`, `VERIFYING`) при очистке остаются
  в журнале для resume. Удаление записи удаляет и её шаги.
- **Активный проект** привязан к чату: `[АКТИВНЫЙ ПРОЕКТ]` не попадает в
  несвязанные чаты. В другом чате проект виден только при явном упоминании
  названия/слага. Короткие «попробуй ещё раз» относятся к последней
  FAILED/CANCELLED задаче этого чата.
- **Logcat** — `adb logcat -s SYSOUT | findstr agent:` (на Windows) или
  `adb logcat -s SYSOUT | grep agent:`; записи вида `[agent:<id>] ...`.
- **Файлы навыков** — `adb shell ls /storage/emulated/0/Android/data/com.pai.android/files/workspace/skills`
  (или `run-as com.pai.android ls files/workspace/skills`, если внешний каталог недоступен).

### 2.4 Проверка failure-пути

Запрос, где планировщик указывает несуществующий файл/битый шаг, должен дать
`FAILED` с evidence «Файл не найден» и **не** выдавать «готово». Это главный
критерий: агент не подтверждает успех словами.

## 3. Что сознательно ограничено

- **Repair/replan**: параметры безопасного tool-шага сначала исправляет
  `StepRepairPlanner`; если это не помогло, `ReplanPlanner` строит новый план
  на оставшуюся работу (до 2 replan'ов), сохраняя завершённые результаты.
  Внешние и необратимые шаги автоматически не перепланируются.
- **Resume** продолжает только read-only шаги. Внешние/необратимые действия
  после рестарта не повторяются автоматически — это защита от двойного письма/SMS.
- **Skill forge** версионирует через новый id и не имеет отката/golden-набора;
  это следующий шаг (`rollback`, `evaluation harness`).
- **Метрики** — счётчики в `AgentMetrics` и logcat; отдельного дашборда нет.
- **Фоновый планировщик** (F1 #1) не входит в эту ветку: задачи по расписанию
  всё ещё живут в `lifecycleScope` Activity. Следующая отдельная ветка.
- **Безопасность секретов/логов** (F1 #3) не входит в эту ветку; apiKey всё ещё
  логируется. Следующая отдельная ветка.
- Проверка на живом устройстве в этой сессии не выполнялась: только компиляция,
  unit-тесты и code review. Поэтому сценарии 1–7 — обязательный приёмочный прогон.

## 4. Ближайшие шаги

1. Прогнать сценарии 1–7 на устройстве, зафиксировать результаты в отчёте.
2. Добавить LLM-replan с ограничением 1 попытки и перестройкой шагов.
3. Versioned skills: `version`, rollback, golden-тесты перед регистрацией.
4. F1 #3 (секреты/логи) и F1 #1 (планировщик) отдельными ветками.
5. Метрики в UI истории задач (success rate, доля evidence, overrides).
