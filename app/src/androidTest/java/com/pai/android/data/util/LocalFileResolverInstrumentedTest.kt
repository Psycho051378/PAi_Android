package com.pai.android.data.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalFileResolverInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = File(
        context.getExternalFilesDir(null),
        "workspace/audio/resolver-test-${System.currentTimeMillis()}.m4a"
    )

    @After
    fun tearDown() {
        runCatching { file.delete() }
    }

    @Test
    fun findsAbsoluteWorkspacePathAndItsSize() {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(52 * 1024))
        val resolved = LocalFileResolver.resolve(context, file.absolutePath)
        assertNotNull(resolved)
        assertEquals("52 КБ", format(resolved!!.length()))
        assertEquals(52L * 1024, LocalFileResolver.size(context, file.absolutePath))
    }

    @Test
    fun findsRelativeWorkspacePath() {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(128))
        val relative = "audio/" + file.name
        val resolved = LocalFileResolver.resolve(context, relative)
        assertNotNull(resolved)
        assertEquals(file.absolutePath, resolved!!.absolutePath)
    }

    @Test
    fun missingPathReturnsNull() {
        assertNull(LocalFileResolver.resolve(context, "audio/does-not-exist.m4a"))
        assertNull(LocalFileResolver.resolve(context, null))
    }

    private fun format(bytes: Long): String = when {
        bytes < 1024 -> "$bytes Б"
        bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
        else -> String.format(java.util.Locale.ROOT, "%.1f МБ", bytes / 1024.0 / 1024.0)
    }
}
