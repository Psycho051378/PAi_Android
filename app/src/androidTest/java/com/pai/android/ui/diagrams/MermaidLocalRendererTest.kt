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
class MermaidLocalRendererTest {

    @Test
    fun rendersMermaidWithoutNetwork() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val svg = MermaidLocalRenderer(context).render(
            "flowchart TD\n  A[User] --> B[Agent]",
            dark = false
        )

        assertNotNull(svg)
        assertTrue(svg!!.contains("<svg"))
    }
}
