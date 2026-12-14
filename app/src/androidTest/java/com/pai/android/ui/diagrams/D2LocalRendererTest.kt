package com.pai.android.ui.diagrams

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class D2LocalRendererTest {

    @Test
    fun rendersD2WithoutNetwork() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val svg = D2LocalRenderer(context).render(
            "user -> agent: question\nagent -> mcp: tool call",
            dark = false
        )

        assertNotNull(svg)
        assertTrue(svg!!.contains("<svg"))
    }
}
