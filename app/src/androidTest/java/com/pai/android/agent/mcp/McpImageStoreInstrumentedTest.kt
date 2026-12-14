package com.pai.android.agent.mcp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class McpImageStoreInstrumentedTest {

    @Test
    fun savesBase64ImageIntoPrivateCache() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = McpImageStore(context)
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/p9sAAAAASUVORK5CYII="

        val files = store.save(listOf(McpImageBlock("image/png", png)))

        assertEquals(1, files.size)
        assertTrue(files.first().exists())
        assertTrue(files.first().readBytes().isNotEmpty())
        assertEquals("png", files.first().extension)
        assertTrue(files.first().absolutePath.startsWith(context.cacheDir.absolutePath))
    }
}
