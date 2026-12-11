package com.pai.android.agent.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserSessionInstrumentedTest {

    @Test
    fun snapshotReadClickAndType() = runBlocking {
        val html = """
            <html><body>
              <h1>Hello PAI</h1>
              <button id="b" onclick="this.textContent='Clicked'">Press</button>
              <input id="i" type="text" />
              <input id="p" type="password" />
            </body></html>
        """.trimIndent()
        val url = "data:text/html;charset=utf-8," + Uri.encode(html)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, BrowserSessionActivity::class.java)
            .putExtra(BrowserSessionActivity.EXTRA_URL, url)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        ActivityScenario.launch<BrowserSessionActivity>(intent).use {
            assertTrue("DOM session did not become ready", BrowserSessionController.awaitReady(10_000))

            val first = BrowserSessionController.snapshot(50)
            assertTrue(first.message, first.ok)
            val elements = JSONArray(first.data["elements"] as String)
            val button = findElement(elements, "button", "Press")
            val input = findElement(elements, "input", "")
            val password = findElement(elements, "input", "", type = "password")
            assertTrue("button must be present", button != null)
            assertTrue("text input must be present", input != null)
            assertTrue("password input must be present", password != null)

            val click = BrowserSessionController.click(button!!.optString("id"))
            assertTrue(click.message, click.ok)
            delay(500)
            val read = BrowserSessionController.read()
            assertTrue(read.message, read.ok)
            assertTrue(read.message.contains("Clicked"))

            val typed = BrowserSessionController.type(input!!.optString("id"), "hello", false)
            assertTrue(typed.message, typed.ok)
            delay(300)
            val second = BrowserSessionController.snapshot(50)
            val updated = JSONArray(second.data["elements"] as String)
            val currentInput = findElement(updated, "input", "")
            assertTrue(currentInput?.optString("value") == "hello")

            val blocked = BrowserSessionController.type(password!!.optString("id"), "secret", false)
            assertFalse(blocked.ok)
            assertTrue(blocked.message.contains("парол", ignoreCase = true))
        }
    }

    @Test
    fun tabsCanBeCreatedSwitchedAndClosed() = runBlocking {
        val html = "<html><body><h1>Tab one</h1></body></html>"
        val url = "data:text/html;charset=utf-8," + Uri.encode(html)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, BrowserSessionActivity::class.java)
            .putExtra(BrowserSessionActivity.EXTRA_URL, url)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        ActivityScenario.launch<BrowserSessionActivity>(intent).use { scenario ->
            assertTrue(BrowserSessionController.awaitReady(10_000))
            scenario.onActivity { activity -> activity.addTab(null, activate = true) }

            val tabs = BrowserSessionController.tabs()
            assertTrue(tabs.message, tabs.ok)
            assertTrue(tabs.message, tabs.message.contains("Tab one"))
            assertEquals(2, tabs.data["count"])

            val switched = BrowserSessionController.switchTab(0)
            assertTrue(switched.message, switched.ok)
            val read = BrowserSessionController.read()
            assertTrue(read.message, read.ok)
            assertTrue(read.message.contains("Tab one"))

            val closed = BrowserSessionController.closeTab(1)
            assertTrue(closed.message, closed.ok)
            assertEquals(1, BrowserSessionController.tabs().data["count"])
        }
    }

    private fun findElement(
        elements: JSONArray,
        tag: String,
        text: String,
        type: String = ""
    ): org.json.JSONObject? {
        for (i in 0 until elements.length()) {
            val element = elements.optJSONObject(i) ?: continue
            if (element.optString("tag") != tag) continue
            if (type.isNotEmpty() && element.optString("type") != type) continue
            if (text.isNotEmpty() && element.optString("text") != text) continue
            return element
        }
        return null
    }
}
