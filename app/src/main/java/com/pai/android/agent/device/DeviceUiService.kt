package com.pai.android.agent.device

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility-служба, через которую агент читает дерево экрана и выполняет
 * базовые действия. Она не содержит сценариев приложений: только примитивы.
 */
class DeviceUiService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        DeviceUiController.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // События не нужны: агент запрашивает снимок экрана по требованию.
    }

    override fun onInterrupt() {
        // Ничего не делаем.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        DeviceUiController.detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        DeviceUiController.detach(this)
        super.onDestroy()
    }
}
