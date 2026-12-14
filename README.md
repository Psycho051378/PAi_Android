# PAi Android — AI Agent for Android

[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0+-purple.svg)](https://kotlinlang.org)
[![Platform](https://img.shields.io/badge/Android-7.0%2B-green.svg)](https://developer.android.com)

**PAi Android** is a full-featured AI agent running natively on Android. Unlike cloud chatbots or simplified wrappers, PAi is a complete autonomous agent with its own decision engine, tool system, skill store, memory, scheduler, and proactive capabilities.

> ⚠️ **Status:** Active development. Core features are stable, UI is being polished. Contributions welcome!

---

## ✨ Features

### 🧠 Agent Core
- **ReAct decision loop** — Gather context → Execute tools → Respond, all driven by LLM
- **Multi-provider AI** — DeepSeek, OpenAI, OpenRouter, Ollama, Custom endpoints
- **Smart Router** - Routes queries between cloud and local AI based on complexity threshold; hybrid mode (cloud plans + local executes sub-steps) runs independent branches as a DAG
- **Local AI providers** — Ollama (on-device/network), Gemma and Qwen on-device models via LocalAiInteraction for fast, free inference on short tasks
- **Deterministic router** — Fast command routing without LLM for common intents
- **Task queue** — Sequential async execution with auto-approval for long tasks
- **Approval modes** — Ask by default; optional no-confirm mode for external and irreversible actions in voice use
- **Code generation** - Generate and execute Python code from plain text queries
- **Supervised task runtime** - `AgentTaskRunner` builds a typed plan, runs the steps, checks evidence and keeps a task journal in Room; active task with a Stop button lives in the chat drawer
- **Resume, replan and repair** - safe (read-only) tasks resume after a process restart, dangerous steps ask for a fresh approval; a failed step goes through `ReplanPlanner` / `StepRepairParser` instead of a silent success
- **Multi-file projects** - a project workspace builds and continues multi-file projects, checks HTML/CSS class usage and runs approved Python runtime tests
- **Skill forge** - create a skill with review, tests, a Python policy and an HMAC signature; unsigned legacy skills are disabled until reviewed

### 📡 Communication & Skills
- **Email** — Read, search, send, forward via IMAP/SMTP; structured filters (date range, sender, subject, unread-only, folder, account), natural-language date fallback, newest-first compact lists and MIME-decoded sender names and subjects
- **SMS** — Send messages with multipart, SIM subscription and sent/delivery status
- **Phone calls** — Call or open the dialer by number or contact name, with runtime permission prompts
- **Contacts** — Local structured search, create/edit/delete with WRITE_CONTACTS, contact-name resolution for calls/SMS
- **App launch** — Launch any installed app by name via AI
- **Alarms and timers** — Set system alarms and timers through Android AlarmClock intents
- **Python skills** — Create, edit, and run Python scripts via LLM generation
- **News Digest** — RSS aggregation from major feeds
- **YouTube Watcher** — Video transcript analysis
- **Web search** — Google Custom Search, Tavily, built-in DuckDuckGo
- **Skill Store** — External skill marketplace with auto-install

### 📍 Location & Weather
- **GPS location** — Active and passive location via Google Play Services + fallback
- **IP geolocation** — No-permission fallback via ip-api.com
- **Reverse geocoding** — Coordinates → Address with caching
- **Weather** — Get weather by current location or city name

### 📅 Scheduler & Proactivity
- **Task scheduler** — Durable scheduled tasks (service + WorkManager + exact alarm), results, run-now and multi-time cron
- **Approval policies** — Per-task Ask / Balanced / Autonomous modes; dangerous background steps wait for an Allow / Decline notification
- **Exact resume** — After approval the agent continues from the pending step with earlier observations intact, instead of re-running the task
- **Retry & history** — Backoff retries for failed runs and a durable run history in the scheduler UI
- **Background service** — Foreground scheduler service for Android 14+ with WorkManager fallback
- **Proactive mode** — Battery monitoring, calendar reminders, smart notification analysis
- **Notification listener** — Real-time notification processing with importance scoring
- **Context engine** — Circular buffer of recent events fed to AI for contextual awareness
- **Notification system status** — Always included in AI context: listener active, proactive mode, forward-to-chat, buffer size
- **Screen control** — Accessibility-based `device_ui`: read a compact tree of the active window, click/type/scroll/swipe/tap by visible text, global navigation, wait, screenshots; password fields are blocked and mutating actions require approval
- **Interactive browser** — two modes: `dom_*` uses a visible embedded WebView with DOM snapshots, element ids, clicks, typing and CSS extraction; the accessibility mode drives the installed browser and remains the background fallback. Static pages stay on `web_fetch`; passwords are blocked and irreversible form submissions require approval
- **Vision** — `vision` opens a visible camera capture screen, analyzes workspace images, extracts text (OCR), translates visible text and screenshots the current screen for analysis; images go only to the configured AI provider
- **Event automations** — rules that run an agent prompt or notification when a notification, SMS, battery, Wi-Fi or app-foreground event matches a package/sender/SSID/text filter, with cooldowns; managed from the lightning icon on the Tasks screen or through the automation skill
- **Parallel sub-agents** — up to four isolated ReAct workers with a shared goal/context, a tool allowlist and an optional skill allowlist through CapabilityScope; read-only branches run without approval, write/external capabilities stop for approval

### 🔐 Security & privacy
- **Encrypted secrets** — Email account passwords, Xiaomi MiIO and Yandex IoT tokens, MCP OAuth tokens, MCP auth headers, router and MQTT passwords are encrypted with Android Keystore; legacy plaintext Xiaomi tokens and email accounts are migrated on read
- **Scoped approvals** — Ask / Balanced / Autonomous policies per task, with Allow / Decline notifications for background work; scope rules cover rooms, devices, folders, MCP servers/tools and scheduled tasks, with expiry and an audit reason
- **Action audit log** - Local log of auto-approved, confirmed, rejected and expired dangerous steps; secrets and message content are redacted
- **SecretVault** - Telegram, MCP and OAuth tokens, email/MiIO/router/MQTT passwords are encrypted with Android Keystore and never logged; legacy plaintext records are migrated
- **Taint after external data** - once the agent has read a web page, email, notification or document, an external action needs a separate confirmation (a failed external read still sets taint)
- **Trash, undo and dry-run** - file operations can be previewed (`dry_run`), deleted items go to the in-app trash and can be restored before the agent reports success
- **Network kill switch** - turning off "Network skills" blocks web/browser/email/maps/weather/MCP/external skills while local tools keep working
- **Local data** — Memory, chats and the audit log stay on the device; cloud requests go only to the configured AI provider

### 💾 Memory System
- **Long-term memory** — Persistent storage of facts with confidence scoring
- **Daily memory** — Automatic daily notes and summaries
- **Memory management UI** — Browse, edit, search, export, and import memory
- **Fact extraction** - Automatic extraction of personal info, preferences, events from chat
- **Memory 2.0** - fact statuses, token index, extraction queue and nightly consolidation; people and relations are stored as an entity graph (Relations tab in Memory)
- **Provenance and versions** - every fact keeps its source, version history and an explicit restore of a previous version; retrieval-driven search finds family facts by Russian aliases
- **Nightly consolidation** - memory is deduplicated and summarised after the day ends
- **Local RAG** — Index text files (txt, md, csv, json, xml, yml, html; up to 2 MB), PDF/DOCX/XLSX (up to 15 MB, extracted with the embedded Python runtime), workspace folders and memory; BM25 retrieval with document titles, page/sheet markers and passages, no external embeddings; automatic context injection when a query matches indexed terms (toggle on the RAG screen)
- **Office documents** — typed `DocumentSpec` for Excel, Word and PowerPoint: create, read, append and edit; content is planned separately from rendering; the renderer re-opens every file and verifies sheets, row counts, paragraphs, tables or slides before reporting success
- **Deep research** — multi-round web research with source fetching, an evidence ledger, numbered citations, contradictions/limitations sections, resumable background execution, four report layouts (editorial, dashboard, brief, academic), and export to Markdown, self-contained HTML, DOCX, PPTX, PDF and XLSX appendices

### 🏠 Smart Home
- **Local network** — Wi-Fi scanning, device identification and direct control (WiZ, Yeelight, Shelly, Tasmota, MiIO, TP-Link Kasa)
- **Yandex Smart Home** — official IoT API: Stations, lights, sockets, appliances, groups and scenarios; OAuth token is stored encrypted and devices appear as a separate cloud source in the Home screen
- **MQTT** — connect to a broker over TCP or TLS with optional username/password; bind command, state and brightness topics to device IPs, choose QoS/retain and payloads; state topics are used for verification and status, and an explicit binding overrides the scanner-detected protocol
- **Offline fallback** — local devices and the deterministic command parser keep working without internet; Yandex cloud devices require a connection

### 🔌 Integrations
- **MCP client** — Connect remote MCP servers over Streamable HTTP (JSON or SSE responses); tools are discovered and exposed to the agent, auth tokens are encrypted, and calls follow the approval policy
- **MCP OAuth 2.1** — discovery through 401/`WWW-Authenticate` and protected-resource metadata, authorization-server metadata, PKCE S256, dynamic client registration, refresh tokens and encrypted storage; one-tap connect from the server card
- **No stdio servers** — Android cannot launch local stdio MCP processes; use a remote HTTP/SSE endpoint

### 🛠 Extras
- **Voice control** - offline speech recognition with Vosk plus streaming TTS; choose and preview the TTS voice in settings, wake-word mode runs hands-free, follow-up phrases continue the dialogue and stop-words interrupt playback
- **Audio capture and meetings** - M4A recording, one-shot dictation, live meeting transcript in Markdown and a meeting protocol (summary, decisions, action items) with a foreground service and Stop button; saved files are transcribed by the system recogniser or offline Vosk
- **Telegram bot** - long-polling bot in a foreground service with encrypted token and allowlist; voice messages are transcribed, tasks run through the same agent runtime, dangerous actions are not confirmed there and the bot asks to open the app
- **Appearance customization** — Material You dynamic colors, light/dark/system themes
- **Multi-language UI** — Russian and English interface with instant switching
- **Permissions onboarding** — First-launch wizard for 12 key permissions with "Grant All" button and system settings redirect for Notification Listener
- **Permissions in settings** — Full permissions management accessible from Settings menu for re-granting or revoking permissions after first launch
- **Scheduler tasks UI** — Browse, manage, and delete scheduled tasks from settings
- **Log Terminal** — In-app ring buffer log viewer for debugging
- **Built-in hint system** — Contextual tooltips explaining settings and features
- **In-app Help** — searchable setup guide shared with the agent (`app_help`): Yandex/Xiaomi tokens, AI providers, memory, scheduler, permissions, Home, router, voice and troubleshooting

---

## 📸 Screenshots

<div align="center">
  <img src="screenshots/1_Permission_Screen.png" width="200" alt="Permission Onboarding" />
  <img src="screenshots/2_Settings_Screen.png" width="200" alt="Settings — Main" />
  <img src="screenshots/3_Settings_Screen.png" width="200" alt="Settings — Scroll" />
  <img src="screenshots/4_Provider_Settings.png" width="200" alt="AI Provider Settings" />
  <img src="screenshots/5_Local_Provider_Settings.png" width="200" alt="Local Model Settings" />
  <img src="screenshots/6_Smart_Router_Settings.png" width="200" alt="Smart Router — Top" />
  <img src="screenshots/7_Smart_Router_Settings.png" width="200" alt="Smart Router — Bottom" />
  <img src="screenshots/8_Proactive_Mode_Settings.png" width="200" alt="Proactive Mode Settings" />
  <img src="screenshots/9_Chats_Screen.png" width="200" alt="Chats List" />
  <img src="screenshots/10_Chat.png" width="200" alt="Chat Detail" />
</div>

---

## 📥 Download

You can download the latest debug APK directly:

| File | Size | Android | Build |
|------|------|---------|-------|
| [`PAi_Android-0.12.2-debug.apk`](https://github.com/Psycho051378/PAi_Android/releases/download/v0.12.2/PAi_Android-0.12.2-debug.apk) | ~207 MB | 7.0+ (API 24) | Debug |

All versions: [releases](https://github.com/Psycho051378/PAi_Android/releases) · Latest release: [v0.12.2](https://github.com/Psycho051378/PAi_Android/releases/latest).

### What's new in 0.12.2
- Supervised agent runtime: typed plans, task journal, resume after restart, replan and step repair, multi-file projects, skill forge
- Memory 2.0: entity graph of people and relations, fact versions and provenance, retrieval-driven search
- Trust layer: `SecretVault`, taint confirmations after external data, trash/undo, dry-run, audit log, network kill switch
- Device UI by roles, event automations and geofences, Home Assistant, MiIO/Yandex groups, MQTT bindings
- Documents and research: typed `DocumentSpec` for Word/Excel/PowerPoint, PDF toolkit, CSV profiling, deep research reports with citations
- Voice: TTS voice choice and preview, hands-free wake-word mode, meeting transcript and protocol, audio file transcription
- Dark theme fixes: readable chat text and theme-aware code highlighting and diagrams

> ⚠️ This is a **debug build** — requires `Install from unknown apps` permission.
> For a release build, clone the repo and run `./gradlew assembleRelease`.

---

## 🚀 Getting Started

### Prerequisites

- **JDK 21+** — Download from [Eclipse Adoptium](https://adoptium.net/temurin/releases/?version=21)
- Android Studio Hedgehog (2023.1.1+) or later
- Android SDK 35+
- A physical device or emulator running Android 7.0+ (API 24)

### Build & Install

```bash
# Clone the repository
git clone https://github.com/Psycho051378/PAi_Android.git
cd pai-android

# Build debug APK (Windows: use gradlew.bat or .\gradlew)
./gradlew assembleDebug

# Or build and install directly
./gradlew installDebug
```

### First Run
1. **Permissions Onboarding** — On first launch, you'll see a permissions wizard listing all required permissions with icons and descriptions:
   - Notifications, Location, Microphone, Camera, Phone
   - SMS, Contacts, Calendar, Images (Android 13+), Notification Listener
   - Tap **"Grant All"** to request all runtime permissions at once, or grant individually
   - For **Notification Listener**, you'll be redirected to system settings
   - A **language switch** (RU/EN) is available in the top bar
   - Once all permissions are granted, tap **"Continue"** to enter the app
   - You can **skip** the wizard — agent features requiring those permissions will be limited
2. Go to **Settings → AI Providers** to configure your API key
3. Start chatting! The AI agent will use your configured provider

---

## 🔧 Configuration

### AI Providers
The app supports multiple AI backends. API keys are stored locally and never sent anywhere:

| Provider | Default Model | API Key Required | URL |
|----------|--------------|-----------------|-----|
| DeepSeek | `deepseek-v4-flash` | ✅ | [platform.deepseek.com](https://platform.deepseek.com) |
| OpenAI | `gpt-3.5-turbo` | ✅ | [platform.openai.com](https://platform.openai.com) |
| OpenRouter | `openrouter/free` | ✅ | [openrouter.ai](https://openrouter.ai) |
| Ollama | `llama2` | ❌ | Runs locally on device/network |
| Local AI | `gemma-4-e2b`, `qwen3` | ❌ | On-device inference via local exec |

Smart Router can be configured in **Settings → Smart Router**:
- Toggle routing on/off
- Set complexity threshold for cloud vs local routing
- Configure fallback to local model on network errors
- Hybrid mode (cloud plans + local executes sub-steps) — in development

### Yandex Smart Home
1. Obtain a Yandex OAuth token with `iot:view` and `iot:control` scopes (OAuth app or a debug token for personal use).
2. Open **Settings → Manufacturer authorization → Yandex Smart Home**, paste the token and tap **Save and sync**.
3. Devices, groups and scenarios are synchronized into the dedicated **Yandex Smart Home** source in the Home screen.
   The token is stored encrypted with Android Keystore and is never logged.
   Yandex devices are cloud-only and require internet; local Wi-Fi devices continue to work offline.

### Skills
External skills can be installed from the built-in Skill Store. Skills are fetched from a remote manifest and executed on-device.

---

## 🏗 Architecture

```
com.pai.android/
├── MainActivity.kt, PaiApplication.kt
├── agent/                      # Core agent logic
│   ├── DecisionEngine.kt       # ReAct decision loop
│   ├── ReActAgent.kt, LocalReActAgent.kt
│   ├── AgentPlanner.kt, PlanningAgent.kt, StepVerdict.kt
│   ├── SmartRouter.kt          # cloud vs local routing (hybrid DAG)
│   ├── LocalAiInteraction.kt   # on-device model inference
│   ├── ContextEngine.kt        # device context (battery, notifications, location)
│   ├── TaskScheduler.kt, ProactiveTrigger.kt, TaskQueue.kt
│   ├── ToolRegistry.kt, ToolManifest.kt, Skill.kt, SkillTrust.kt
│   ├── runtime/                # AgentTaskRunner, task journal, approvals, resume, replan
│   ├── security/               # SecretVault, egress settings
│   ├── policy/                 # outbound message guard
│   ├── permissions/, capability/
│   ├── skills/                 # built-in skills (email, sms, call, weather, home...)
│   ├── tools/                  # core tools (web_fetch, codegen, ...)
│   ├── device/                 # device_ui: Accessibility service, overlay, session
│   ├── automation/             # event rules and geofences
│   ├── browser/                # WebView DOM mode, downloads
│   ├── vision/                 # camera capture activity, OCR
│   ├── mcp/                    # MCP client, OAuth, tool mapping
│   ├── rag/                    # local document index and context
│   ├── research/               # deep research coordinator and report renderer
│   ├── audio/                  # recording, meetings, transcription
│   ├── telegram/               # Telegram bot service
│   ├── project/, help/, eval/, delegate/, data/
├── data/
│   ├── local/                  # Room database, DAOs
│   │   └── model/              # Local model management (ModelManager, LiteRT)
│   ├── model/                  # Data models (ProviderSettings, Chat, Message...)
│   ├── network/                # API clients, request/response models
│   │   └── model/              # Network model classes
│   ├── repository/             # Data access layer
│   ├── memory/                 # Memory 2.0: fact extraction, context, indexer, policy
│   ├── graph/                  # Entity graph of people and relations
│   ├── detector/               # Intent & fact detection
│   ├── export/                 # Data export/import utilities
│   ├── processor/              # Data processing logic
│   ├── service/                # Repository-level services
│   ├── summarizer/             # Chat summarization
│   └── util/                   # Shared data utilities
├── presentation/               # ViewModels organized by feature
│   ├── chat/, settings/, memory/, permissions/, camera/, voice/
│   ├── agent/, files/, home/, mcp/, mqtt/, project/, rag/, research/, telegram/
├── ui/                         # Jetpack Compose UI
│   ├── screens/                # Screen composables
│   ├── components/             # Reusable composable components
│   ├── navigation/             # Navigation graph + routes
│   ├── theme/                  # Material3 theme (colors, typography)
│   ├── diagrams/               # Custom diagram composables
│   ├── utils/                  # UI utilities (animations, hints)
│   └── viewmodel/              # Shared ViewModel bases
├── di/                         # Hilt DI modules
├── service/                    # Android background services and receivers
│   ├── NotificationListener.kt # Real-time notification interception
│   ├── SchedulerService.kt     # Scheduled task foreground service
│   ├── WakeWordService.kt      # Wake-word listening service
│   ├── BootReceiver.kt, SchedulerAlarmReceiver.kt, ProactiveActionReceiver.kt
│   ├── BatteryEventReceiver.kt, SmsReceivedReceiver.kt, SmsStatusReceiver.kt
│   └── ProactiveNotifier.kt
└── worker/                     # WorkManager tasks (scheduler, approvals, proactive, research, meetings, memory)
```

---

### 📐 Diagrams

Self-contained interactive diagrams — open the HTML in any browser and switch RU/EN in the top-right toolbar.

| Diagram | RU | EN |
|---------|----|----|
| Agent architecture | [RU](https://psycho051378.github.io/PAi_Android/pai-agent-architecture.ru.html) | [EN](https://psycho051378.github.io/PAi_Android/pai-agent-architecture.en.html) |
| Agent request path | [RU](https://psycho051378.github.io/PAi_Android/pai-agent-workflow.ru.html) | [EN](https://psycho051378.github.io/PAi_Android/pai-agent-workflow.en.html) |

[![Agent architecture — open the interactive diagram](docs/pai-agent-architecture.en.png)](https://psycho051378.github.io/PAi_Android/pai-agent-architecture.en.html)

[![Agent request path — open the interactive diagram](docs/pai-agent-workflow.en.png)](https://psycho051378.github.io/PAi_Android/pai-agent-workflow.en.html)

## 🧪 Testing MCP locally

A dependency-free mock MCP server is included:

```bash
python scripts/mock_mcp_server.py --port 8765
```

1. Open **Settings → MCP servers → Add server**.
2. On the Android emulator use `http://10.0.2.2:8765/mcp`; on a physical device use the
   computer's LAN IP (same Wi-Fi), for example `http://192.168.1.50:8765/mcp`.
3. Save. The card should show `Tools: 1` and `mcp_mock_…_echo`.
4. Tap the ▶ icon next to the tool, enter `{"text":"hello"}` and press **Run** — the dialog
   should show `Echo: hello`.
5. To test the full agent path, ask in chat: «вызови echo с текстом hello». The planner should
   select the MCP skill, ask for approval (external action), and return the echo result.

## 🧪 Tech Stack

| Layer | Technology |
|-------|-----------|
| Language | Kotlin 2.0+ |
| UI | Jetpack Compose, Material3 |
| DI | Hilt |
| Database | Room |
| Architecture | MVVM + Unidirectional data flow |
| AI | OpenAI-compatible API (DeepSeek, OpenAI, OpenRouter, Ollama, custom endpoints) and on-device models |
| Speech | Vosk (offline recognition) and Android TextToSpeech (voice choice and preview) |
| Background | Foreground services (`SchedulerService`, `WakeWordService`, `AudioSessionService`, `TelegramBotService`, `DeviceUiService`) + WorkManager |

---

## 📄 License

```
Copyright 2026 PAi Android

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```

---

## 🤝 Contributing

Contributions are welcome! This is a personal project in active development.

- **Bug reports / feature requests** — Open an issue
- **Pull requests** — Please ensure brace balance and existing tests pass
- **Questions** — Reach out via the project's GitHub Discussions

---

## 🙏 Acknowledgements

- [DeepSeek](https://deepseek.com) for their excellent API
- [Vosk](https://alphacephei.com/vosk/) for offline speech recognition
- All open-source libraries used in this project
