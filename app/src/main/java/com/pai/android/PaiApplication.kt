package com.pai.android

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.pai.android.agent.tools.LocaleManager
import com.pai.android.data.repository.VoiceSettingsRepository
import com.pai.android.service.WakeWordService
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class PaiApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var voiceSettingsRepository: VoiceSettingsRepository

    /** Лениво: не строим весь граф агента на главном потоке при старте. */
    @Inject
    lateinit var agentTaskRunner: dagger.Lazy<com.pai.android.agent.runtime.AgentTaskRunner>

    @Inject
    lateinit var factExtractionService: dagger.Lazy<com.pai.android.data.memory.FactExtractionService>

    @Inject
    lateinit var memoryRepository: dagger.Lazy<com.pai.android.data.repository.MemoryRepository>

    @Inject
    lateinit var memoryGraphRepository: dagger.Lazy<com.pai.android.data.graph.MemoryGraphRepository>

    @Inject
    lateinit var miioTokenMigration: dagger.Lazy<com.pai.android.agent.skills.home.security.MiioTokenMigration>

    @Inject
    lateinit var delegateSkill: dagger.Lazy<com.pai.android.agent.delegate.DelegateSkill>


    private var startedActivities = 0

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()
    
    companion object {
        lateinit var instance: PaiApplication

        /** true, пока хотя бы одна Activity на переднем плане. */
        @Volatile
        var isForeground: Boolean = false
            private set
    }

    private lateinit var localeManager: LocaleManager

    override fun onCreate() {
        super.onCreate()
        instance = this

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                isForeground = true
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                isForeground = startedActivities > 0
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })

        // Флаги политики не должны ждать первого evaluate().
        val proactivePrefs = getSharedPreferences("proactive_prefs", MODE_PRIVATE)
        com.pai.android.agent.DecisionEngine.proactiveAllowed =
            proactivePrefs.getBoolean("enabled", true) &&
                proactivePrefs.getBoolean("forward_notifications", true)

        // Инициализация Chaquopy Python runtime (должен быть до Python.getInstance())
        try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(this))
                android.util.Log.i("PaiApp", "Chaquopy Python started successfully")
            }
        } catch (e: Exception) {
            android.util.Log.e("PaiApp", "Chaquopy Python start failed", e)
        }

        // Инициализируем верификатор Python-кода (Chaquopy уже стартовал)
        com.pai.android.agent.skills.PythonVerifier.init(this)

        localeManager = LocaleManager(this)
        localeManager.applyLocale(this)
        com.pai.android.agent.skills.home.HomeApprovalSettings.load(this)
        // Init Logger to capture println() into ring buffer
        com.pai.android.agent.Logger.init()

        // Старые MiIO-токены лежали в JSON открытым текстом. Шифруем их
        // в фоне; новые токены шифруются при сохранении.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { miioTokenMigration.get().migrate() }
                .onSuccess { if (it > 0) android.util.Log.i("PaiApp", "MiIO tokens encrypted: $it") }
                .onFailure { android.util.Log.w("PaiApp", "MiIO token migration failed", it) }
        }

        // Ночная консолидация памяти: очередь фактов, TTL, очистка.
        try {
            com.pai.android.worker.MemoryConsolidationWorker.schedule(this)
        } catch (e: Throwable) {
            android.util.Log.e("PaiApp", "Memory consolidation scheduling failed", e)
        }
        try {
            com.pai.android.worker.ProactiveCheckWorker.schedule(this)
        } catch (e: Throwable) {
            android.util.Log.e("PaiApp", "Proactive check scheduling failed", e)
        }
        try {
            com.pai.android.worker.SchedulerWorker.schedule(this)
        } catch (e: Throwable) {
            android.util.Log.e("PaiApp", "Scheduler fallback scheduling failed", e)
        }
        // Незавершённые фоновые делегирования продолжаются через WorkManager.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { delegateSkill.get().resumePendingJobs() }
                .onFailure { android.util.Log.w("PaiApp", "Delegate resume failed", it) }
        }

        // Автостарт голосового сервиса, если включён в настройках
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val settings = voiceSettingsRepository.settings.first()
                if (settings.enabled) {
                    android.util.Log.i("PaiApp", "Auto-starting WakeWordService (enabled in settings)")
                    val intent = Intent(this@PaiApplication, WakeWordService::class.java).apply {
                        action = WakeWordService.ACTION_START
                    }
                    startForegroundService(intent)
                }
            } catch (e: Exception) {
                android.util.Log.e("PaiApp", "Auto-start WakeWordService error", e)
            }
        }

        // Durable resume: продолжаем только безопасные (read-only) задачи,
        // которые остались незавершёнными после смерти процесса.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val resumed = agentTaskRunner.get().resumePendingTasks()
                if (resumed > 0) {
                    android.util.Log.i("PaiApp", "Agent runtime resumed $resumed read-only task(s)")
                }
            } catch (e: Throwable) {
                // Авторезюм необязателен: любая его ошибка не должна мешать
                // приложению открыться.
                android.util.Log.e("PaiApp", "Agent runtime resume error", e)
            }
        }

        // Индексация старой памяти и обработка очереди фактов после рестарта.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                memoryRepository.get().ensureSearchIndex()
            } catch (e: Throwable) {
                android.util.Log.e("PaiApp", "Memory index error", e)
            }
            try {
                // wife_name/wife_address и старые факты → сущности и связи графа.
                memoryGraphRepository.get().backfillFromFacts()
            } catch (e: Throwable) {
                android.util.Log.e("PaiApp", "Memory graph backfill error", e)
            }
            try {
                factExtractionService.get().processPending()
            } catch (e: Throwable) {
                android.util.Log.e("PaiApp", "Fact extraction resume error", e)
            }
        }
    }
}