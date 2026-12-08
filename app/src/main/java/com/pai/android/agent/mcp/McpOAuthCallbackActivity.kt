package com.pai.android.agent.mcp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * Принимает redirect `pai://mcp-oauth?code=...&state=...`.
 * Токены обмениваются в McpOAuthManager; UI получает событие через StateFlow.
 */
@AndroidEntryPoint
class McpOAuthCallbackActivity : ComponentActivity() {

    @Inject
    lateinit var oauth: McpOAuthManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        lifecycleScope.launch {
            if (uri != null) {
                oauth.complete(uri)
            }
            finish()
        }
    }
}
