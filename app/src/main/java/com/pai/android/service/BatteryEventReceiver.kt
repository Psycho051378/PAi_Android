package com.pai.android.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pai.android.agent.automation.AutomationEngine
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** События питания и батареи как источник автоматизаций. */
@AndroidEntryPoint
class BatteryEventReceiver : BroadcastReceiver() {

    @Inject
    lateinit var automationEngine: AutomationEngine

    override fun onReceive(context: Context, intent: Intent) {
        val state = when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> "charging"
            Intent.ACTION_POWER_DISCONNECTED -> "discharging"
            Intent.ACTION_BATTERY_LOW -> "low"
            Intent.ACTION_BATTERY_OKAY -> "okay"
            else -> return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                automationEngine.onEvent("battery", state, state)
            } finally {
                pending.finish()
            }
        }
    }
}
