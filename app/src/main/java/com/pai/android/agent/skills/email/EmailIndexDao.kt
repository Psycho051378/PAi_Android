package com.pai.android.agent.skills.email

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery

@Dao
interface EmailIndexDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(items: List<EmailEnvelopeEntity>)

    @RawQuery
    suspend fun query(query: SupportSQLiteQuery): List<EmailEnvelopeEntity>

    @Query("SELECT COUNT(*) FROM email_envelopes WHERE accountId = :accountId AND folder = :folder")
    suspend fun count(accountId: String, folder: String): Int

    @Query("SELECT COUNT(*) FROM email_envelopes WHERE accountId = :accountId AND folder = :folder AND seen = 0")
    suspend fun unreadCount(accountId: String, folder: String): Int

    @Query("DELETE FROM email_envelopes WHERE accountId = :accountId AND folder = :folder")
    suspend fun deleteFolder(accountId: String, folder: String)

    @Query("DELETE FROM email_envelopes WHERE accountId = :accountId")
    suspend fun deleteAccount(accountId: String)

    @Query(
        "UPDATE email_envelopes SET seen = :seen, updatedAt = :updatedAt " +
            "WHERE accountId = :accountId AND folder = :folder AND uid IN (:uids)"
    )
    suspend fun updateSeen(
        accountId: String,
        folder: String,
        uids: List<Long>,
        seen: Boolean,
        updatedAt: Long
    )

    @Query(
        "UPDATE email_envelopes SET folder = :toFolder, updatedAt = :updatedAt " +
            "WHERE accountId = :accountId AND folder = :fromFolder AND uid IN (:uids)"
    )
    suspend fun move(
        accountId: String,
        fromFolder: String,
        toFolder: String,
        uids: List<Long>,
        updatedAt: Long
    )

    @Query(
        "DELETE FROM email_envelopes " +
            "WHERE accountId = :accountId AND folder = :folder AND uid IN (:uids)"
    )
    suspend fun deleteUids(accountId: String, folder: String, uids: List<Long>)

    @Query("SELECT * FROM email_sync_state WHERE accountId = :accountId AND folder = :folder")
    suspend fun syncState(accountId: String, folder: String): EmailSyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSyncState(state: EmailSyncStateEntity)
}
