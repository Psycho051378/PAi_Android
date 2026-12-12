package com.pai.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.pai.android.data.model.NotificationEvent
import com.pai.android.data.model.NotificationProcessingResult
import com.pai.android.data.model.Message
import com.pai.android.data.repository.AiRepository
import com.pai.android.agent.DecisionEngine
import com.pai.android.agent.ContextEngine
import com.pai.android.agent.ProactiveTrigger
import com.pai.android.agent.automation.AutomationEngine
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Слушатель уведомлений Android.
 *
 * Перехватывает все уведомления системы, фильтрует по важности
 * и передаёт значимые в DecisionEngine для анализа и проактивных действий.
 */
@AndroidEntryPoint
class NotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "NotifListener"
        private const val CHANNEL_ID = "notification_listener"
        private const val NOTIFICATION_ID = 1002

        private val IGNORED_PACKAGES = setOf(
            "com.pai.android",
            "com.android.systemui",
            "com.android.phone",
            "android"
        )
    }

    @Inject
    lateinit var contextEngine: ContextEngine

    @Inject
    lateinit var aiRepository: AiRepository

    @Inject
    lateinit var proactiveTrigger: ProactiveTrigger

    @Inject
    lateinit var proactiveNotifier: ProactiveNotifier

    @Inject
    lateinit var automationEngine: AutomationEngine

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var isConnected = false

    /** Флаг предотвращает рекурсию: уведомление → AI → действие → новое уведомление → AI */
    private var isProcessingNotification = false

    /** Минимальный интервал между AI-обработками уведомлений (ms) */
    private var lastNotificationProcessingTime = 0L
    private val notificationCooldownMs = 10_000L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        Log.i(TAG, "NotificationListener created")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        Log.i(TAG, "Connected to notification system")
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
        Log.w(TAG, "Disconnected from notification system")
        requestRebind(ComponentName(this, this@NotificationListener.javaClass))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        super.onNotificationPosted(sbn)
        processNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        super.onNotificationRemoved(sbn)
    }

    private fun processNotification(sbn: StatusBarNotification) {
        val packageName = sbn.packageName
        if (IGNORED_PACKAGES.any { packageName.startsWith(it) }) return

        val notification = sbn.notification
        val extras = notification.extras ?: return

        val title = extras.getString(NotificationCompat.EXTRA_TITLE)
        val text = extras.getString(NotificationCompat.EXTRA_TEXT)
        val category = notification.category
        val priority = notification.priority

        if (title.isNullOrBlank() && text.isNullOrBlank()) return

        val isGroup = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val group = notification.group
        val callKind = NotificationEvent.detectCallKind(
            category = category,
            callType = extras.getInt(
                NotificationEvent.EXTRA_CALL_TYPE,
                Int.MIN_VALUE
            ).takeIf { it != Int.MIN_VALUE },
            hasFullScreenIntent = notification.fullScreenIntent != null
        )

        val event = NotificationEvent(
            id = sbn.id,
            tag = sbn.tag,
            packageName = packageName,
            appName = getAppName(packageName),
            title = title,
            text = text,
            category = category,
            timestamp = sbn.postTime,
            isGroup = isGroup,
            groupKey = group,
            priority = priority,
            callKind = callKind
        )

        val result = processEvent(event)
        if (result.shouldNotifyAgent) notifyAgent(event)
        if (result.shouldStore) storeEvent(event)
        scope.launch {
            runCatching {
                automationEngine.onEvent(
                    trigger = "notification",
                    source = packageName,
                    text = "${title.orEmpty()} ${text.orEmpty()}".trim()
                )
            }
        }

        Log.d(TAG, "📬 $packageName: ${title ?: ""} — ${text?.take(50) ?: ""}")
    }

    private fun processEvent(event: NotificationEvent): NotificationProcessingResult {
        val importance = event.guessImportance()
        val allowed = proactiveTrigger.currentSettings()
            .allowsNotificationPackage(event.packageName)
        val shouldNotifyAgent = allowed &&
            (importance == NotificationEvent.Importance.CRITICAL ||
                importance == NotificationEvent.Importance.HIGH)
        // Заблокированные приложения не попадают и в дайджест.
        val shouldStore = allowed && importance != NotificationEvent.Importance.IGNORE
        return NotificationProcessingResult(event, shouldNotifyAgent, shouldStore)
    }

    private fun notifyAgent(event: NotificationEvent) {
        val proactive = proactiveTrigger.currentSettings()
        if (!proactive.enabled || !proactive.forwardNotifications) return
        if (proactiveTrigger.isQuietNow()) return
        if (!proactive.allowsNotificationPackage(event.packageName)) return

        // Активный звонок уже показан системой. CallStyle не различает
        // исходящий и принятый входящий, поэтому AI-пересказ только путает
        // направление. Уведомление при этом остаётся в буфере контекста.
        if (event.callKind == NotificationEvent.CallKind.ONGOING ||
            event.callKind == NotificationEvent.CallKind.SCREENING
        ) {
            Log.d(TAG, "⏭️ Skip proactive notification for ${event.callKind} call")
            return
        }

        // Защита от рекурсии и спама
        val now = System.currentTimeMillis()
        if (isProcessingNotification || (now - lastNotificationProcessingTime) < notificationCooldownMs) {
            Log.d(TAG, "⏭️ Skipping AI analysis (cooldown or already processing)")
            return
        }

        scope.launch {
            isProcessingNotification = true
            try {
                Log.i(TAG, "🔔 AI-driven analysis: ${event.toContextString()}")

                val prompt = buildProactivePrompt(event)
                Log.d(TAG, "📝 Prompt: ${prompt.take(150)}...")

                // Direct AI call — bypasses processQuery to avoid TaskQueue/project creation
                val response = aiRepository.sendMessage(
                    messages = listOf(Message.createUserMessage("notification", prompt)),
                    systemPrompt = "You analyze notifications. " +
                        "- Payment/charge → check email balance and report to user\n" +
                        "- Meeting/event → remind user with details\n" +
                        "- Message from person → brief summary\n" +
                        "- Code/OTP → confirm silently\n" +
                        "- Call notifications → use only the provided Call type. " +
                        "Never infer incoming/outgoing from a contact name; " +
                        "if the type is unknown, say just 'call' without direction\n" +
                        "If no action needed, reply EXACTLY: 'Everything is fine' (English). " +
                        "Otherwise reply in user's language.",
                    memoryContext = ""
                )

                if (response.isSuccess) {
                    val answer = response.getOrThrow().text.trim()
                    if (answer.isNotBlank() && !answer.startsWith("Everything is fine") &&
                        !answer.startsWith("No action") && !answer.startsWith("Nothing to do")) {
                        Log.i(TAG, "✅ AI-driven response: ${answer.take(100)}...")
                        if (DecisionEngine.proactiveAllowed) {
                            DecisionEngine.pendingNotificationResult = answer
                            proactiveNotifier.postIfBackground(answer, "notification")
                        } else {
                            Log.d(TAG, "⏭️ Notifications forwarding disabled, skipping")
                        }
                    } else {
                        Log.d(TAG, "ℹ️ AI decided not to bother: ${answer.take(80)}")
                    }
                } else {
                    Log.w(TAG, "⚠️ AI-driven error: ${response.exceptionOrNull()?.message}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "❌ notifyAgent error", e)
            } finally {
                isProcessingNotification = false
                lastNotificationProcessingTime = System.currentTimeMillis()
            }
        }
    }

    /**
     * Build proactive prompt for the AI.
     * AI decides what to do: check balance, remind, respond, or stay silent.
     */
    private fun buildProactivePrompt(event: NotificationEvent): String {
        val importance = event.guessImportance()
        val callKind = event.callKind
        val callDetail = when (callKind) {
            NotificationEvent.CallKind.INCOMING ->
                "Call type: INCOMING (from the system). Report it as an incoming call."
            NotificationEvent.CallKind.MISSED ->
                "Call type: MISSED (from the system). Report it as a missed call."
            NotificationEvent.CallKind.ONGOING ->
                "Call type: ONGOING. Direction is unknown; do not say incoming or outgoing."
            NotificationEvent.CallKind.SCREENING ->
                "Call type: SCREENING. Direction is unknown; do not say incoming or outgoing."
            NotificationEvent.CallKind.UNKNOWN ->
                "Call type: UNKNOWN. Do not say incoming or outgoing unless the title/text says so."
            null -> ""
        }
        val criticalDetail = when {
            // Звонок уже покрыт callDetail; не подсказываем модели банковский сценарий.
            callKind != null -> ""
            importance == NotificationEvent.Importance.CRITICAL ->
                "\nThis is CRITICAL (banking, payment, security). Consider checking email for balance."
            importance == NotificationEvent.Importance.HIGH ->
                "\nThis is HIGH priority (message, calendar, reminder)."
            else -> ""
        }
        return buildString {
            appendLine("🔔 Notification from ${event.appName} (${event.packageName}):")
            event.title?.let { appendLine("Title: $it") }
            event.text?.let { appendLine("Text: $it") }
            appendLine("Importance: $importance")
            if (callDetail.isNotEmpty()) appendLine(callDetail)
            appendLine(criticalDetail)
            appendLine()
            appendLine("Analyze this notification and decide:")
            appendLine("- Payment/charge → check email for balance, report to user")
            appendLine("- Meeting/event → remind user with details")
            appendLine("- Message from person → brief summary")
            appendLine("- Code/OTP → confirm receipt silently")
            if (callKind == null) {
                appendLine("- CRITICAL notification → take action (check balance, etc)")
            }
            if (callKind != null) {
                appendLine(
                    "- Call notification → use only the Call type above; " +
                        "never infer direction from a contact name"
                )
            }
            appendLine("If no action needed, reply EXACTLY: \"Everything is fine\" (in English).")
            appendLine()
            appendLine("If action needed, reply in user's language. Your answer will be sent as proactive notification.")
        }
    }

    private fun storeEvent(event: NotificationEvent) {
        contextEngine.pushNotification(event)
        android.util.Log.d(TAG, "💾 Буфер уведомлений: ${contextEngine.getRecentNotifications().size} шт")
    }

    private fun getAppName(packageName: String): String {
        return try {
            val pm = packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (e: Exception) {
            packageName
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Notification Listener",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Сервис прослушивания уведомлений PAI Agent"
                setShowBadge(false)
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("PAI Agent")
            .setContentText("Слушает уведомления")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }
}
