package com.pai.android.agent.skills.email

import androidx.room.Room
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EmailIndexDatabaseInstrumentedTest {

    private lateinit var database: EmailIndexDatabase

    private fun envelope(uid: Long, subject: String, seen: Boolean = false) =
        EmailEnvelopeEntity(
            accountId = "a1",
            folder = "INBOX",
            uid = uid,
            messageId = "mid-$uid",
            subject = subject,
            subjectLower = subject.lowercase(),
            fromName = "Иван",
            fromAddress = "ivan@example.com",
            fromLower = "иван ivan@example.com",
            receivedAt = 1_000L + uid,
            sentAt = 1_000L + uid,
            seen = seen,
            flagged = false,
            hasAttachments = false,
            size = 10,
            searchText = (subject + " иван ivan@example.com").lowercase(),
            updatedAt = 1_000L + uid
        )

    @Before
    fun createDb() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            EmailIndexDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun closeDb() {
        database.close()
    }

    @Test
    fun upsertQueryAndFilterByUnread() = runBlocking {
        val dao = database.emailIndexDao()
        dao.upsert(listOf(envelope(1, "Отчёт"), envelope(2, "Новости", seen = true)))

        val spec = EmailIndexQuery.build(
            EmailIndexFilter(accountIds = listOf("a1"), folder = "INBOX", limit = 10)
        )
        val all = dao.query(SimpleSQLiteQuery(spec.sql, spec.args.toTypedArray()))
        assertEquals(2, all.size)
        assertEquals(2L, all.first().uid)

        val unreadSpec = EmailIndexQuery.build(
            EmailIndexFilter(
                accountIds = listOf("a1"),
                folder = "INBOX",
                unreadOnly = true,
                limit = 10
            )
        )
        val unread = dao.query(SimpleSQLiteQuery(unreadSpec.sql, unreadSpec.args.toTypedArray()))
        assertEquals(1, unread.size)
        assertEquals("Отчёт", unread.first().subject)
    }

    @Test
    fun updateSeenMoveAndDeleteRows() = runBlocking {
        val dao = database.emailIndexDao()
        dao.upsert(listOf(envelope(1, "Отчёт"), envelope(2, "Новости")))

        dao.updateSeen("a1", "INBOX", listOf(1L), true, 2_000L)
        assertEquals(1, dao.unreadCount("a1", "INBOX"))

        dao.move("a1", "INBOX", "Archive", listOf(1L), 3_000L)
        assertEquals(1, dao.count("a1", "Archive"))
        assertEquals(1, dao.count("a1", "INBOX"))

        dao.deleteUids("a1", "INBOX", listOf(2L))
        assertEquals(0, dao.count("a1", "INBOX"))
    }

    @Test
    fun syncStateRoundTrips() = runBlocking {
        val dao = database.emailIndexDao()
        dao.saveSyncState(
            EmailSyncStateEntity(
                accountId = "a1",
                folder = "INBOX",
                uidValidity = 7,
                lastUid = 42,
                lastSyncAt = 123,
                messageCount = 9
            )
        )
        val state = dao.syncState("a1", "INBOX")
        assertTrue(state != null)
        assertEquals(7L, state!!.uidValidity)
        assertEquals(42L, state.lastUid)
        assertEquals(9, state.messageCount)
    }
}
