package com.pai.android.agent.device

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.pai.android.agent.automation.AutomationEngine
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Accessibility-служба, через которую агент читает дерево экрана и выполняет
 * базовые действия. Она не содержит сценариев приложений: только примитивы.
 *
 * Дополнительно отдаёт смену foreground-приложения в AutomationEngine.
 */
@AndroidEntryPoint
class DeviceUiService : AccessibilityService() {

    @Inject
    lateinit var automationEngine: AutomationEngine

    @Inject
    lateinit var deviceUiSession: DeviceUiSession

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastPackage: String = ""
    private var overlay: DeviceUiOverlay? = null
    private var overlayJob: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        DeviceUiController.attach(this)
        val indicator = DeviceUiOverlay(this) { deviceUiSession.requestStop() }
        overlay = indicator
        overlayJob?.cancel()
        overlayJob = scope.launch(Dispatchers.Main) {
            deviceUiSession.active.collect { active ->
                if (active == null) indicator.hide() else indicator.show()
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName.isBlank()) return
        if (packageName == this.packageName) return
        if (packageName in IGNORED_PACKAGES) return
        if (packageName == lastPackage) return
        lastPackage = packageName
        val className = event.className?.toString().orEmpty()
        scope.launch {
            runCatching {
                automationEngine.onEvent(
                    trigger = "app",
                    source = packageName,
                    text = className
                )
            }
        }
    }

    override fun onInterrupt() {
        // Ничего не делаем.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        DeviceUiController.detach(this)
        overlayJob?.cancel()
        overlayJob = null
        overlay?.hide()
        overlay = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        DeviceUiController.detach(this)
        overlayJob?.cancel()
        overlayJob = null
        overlay?.hide()
        overlay = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private val IGNORED_PACKAGES = setOf(
            "com.android.systemui",
            "android"
        )
    }
}
