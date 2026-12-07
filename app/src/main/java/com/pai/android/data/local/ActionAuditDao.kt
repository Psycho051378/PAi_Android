package com.pai.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.pai.android.data.model.ActionAuditEntity
import kotlinx.coroutines.flow.Flow

/**
 * Журнал решений по действиям агента. Append-only, с ограничением размера.
 */
@Dao
interface ActionAuditDao {

    @Insert
    suspend fun insert(entry: ActionAuditEntity): Long

    @Query("SELECT * FROM action_audit ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ActionAuditEntity>>

    @Query("SELECT * FROM action_audit ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ActionAuditEntity>

    @Query(
        "DELETE FROM action_audit WHERE id NOT IN (" +
            "SELECT id FROM action_audit ORDER BY createdAt DESC, id DESC LIMIT :keep" +
            ")"
    )
    suspend fun prune(keep: Int)

    @Query("DELETE FROM action_audit")
    suspend fun clear()
}
