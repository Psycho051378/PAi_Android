package com.pai.android.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FileTrashInstrumentedTest {

    private lateinit var manager: FileManager
    private lateinit var path: String

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        manager = FileManager(context).apply { initWorkspace() }
        path = "trash-test-${System.currentTimeMillis()}.txt"
        manager.writeFile(path, "original")
    }

    @After
    fun tearDown() {
        manager.delete(path, recursive = false)
        manager.emptyTrash()
    }

    @Test
    fun deletedFileCanBeRestored() {
        val entry = manager.trash(path, recursive = false)
        assertNotNull(entry)
        assertFalse(File(manager.workspaceRoot, path).exists())
        assertTrue(manager.trashEntries().any { it.id == entry!!.id })

        assertTrue(manager.restoreFromTrash(entry!!.id))
        val restored = File(manager.workspaceRoot, path)
        assertTrue(restored.isFile)
        assertEquals("original", restored.readText())
    }

    @Test
    fun overwrittenFileKeepsThePreviousVersionForUndo() {
        manager.writeFile(path, "new version")
        assertEquals("new version", File(manager.workspaceRoot, path).readText())

        val overwrite = manager.trashEntries()
            .firstOrNull { it.originalPath == path && it.kind == "overwrite" }
        assertNotNull(overwrite)
        assertTrue(manager.restoreFromTrash(overwrite!!.id))
        assertEquals("original", File(manager.workspaceRoot, path).readText())
    }

    @Test
    fun emptyTrashRemovesRestorableCopies() {
        manager.trash(path, recursive = false)
        assertTrue(manager.trashEntries().isNotEmpty())
        manager.emptyTrash()
        assertTrue(manager.trashEntries().isEmpty())
    }
}
