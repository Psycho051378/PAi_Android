package com.pai.android.agent.mcp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Кнопка «Остановить» в уведомлении MCP-сервера. */
@AndroidEntryPoint
class McpServerStopReceiver : BroadcastReceiver() {

    @Inject
    lateinit var controller: McpServerController

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == ACTION_STOP) {
            controller.stop()
        }
    }

    companion object {
        const val ACTION_STOP = "com.pai.android.action.MCP_SERVER_STOP"
    }
}
