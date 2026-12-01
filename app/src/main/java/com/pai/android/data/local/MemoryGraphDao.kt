package com.pai.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.pai.android.data.model.GraphAlias
import com.pai.android.data.model.GraphAttribute
import com.pai.android.data.model.GraphEntity
import com.pai.android.data.model.GraphQueryPlanCache
import com.pai.android.data.model.GraphRelation
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoryGraphDao {

    // ==================== ENTITIES ====================

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntity(entity: GraphEntity)

    @Update
    suspend fun updateEntity(entity: GraphEntity)

    @Query("SELECT * FROM memory_entities WHERE id = :id")
    suspend fun getEntity(id: String): GraphEntity?

    @Query("SELECT * FROM memory_entities WHERE id IN (:ids)")
    suspend fun getEntities(ids: List<String>): List<GraphEntity>

    @Query("""
        SELECT * FROM memory_entities
        WHERE type = :type AND normalizedName = :normalizedName
          AND status IN ('confirmed', 'candidate')
        ORDER BY confidence DESC, updatedAt DESC
        LIMIT 1
    """)
    suspend fun findEntityByName(type: String, normalizedName: String): GraphEntity?

    @Query("""
        SELECT e.* FROM memory_entities e
        INNER JOIN memory_aliases a ON a.entityId = e.id
        WHERE a.normalizedAlias = :normalizedAlias
          AND e.status IN ('confirmed', 'candidate')
        ORDER BY e.confidence DESC, e.updatedAt DESC
        LIMIT 1
    """)
    suspend fun findEntityByAlias(normalizedAlias: String): GraphEntity?

    @Query("""
        SELECT * FROM memory_entities
        WHERE status != 'merged' AND status != 'rejected'
        ORDER BY status ASC, canonicalName ASC
    """)
    fun observeEntities(): Flow<List<GraphEntity>>

    @Query("""
        SELECT * FROM memory_entities
        WHERE status != 'merged' AND status != 'rejected'
        ORDER BY status ASC, canonicalName ASC
        LIMIT :limit
    """)
    suspend fun getEntities(limit: Int = 200): List<GraphEntity>

    @Query("UPDATE memory_entities SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setEntityStatus(id: String, status: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM memory_entities WHERE id = :id")
    suspend fun deleteEntity(id: String)

    // ==================== ALIASES ====================

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlias(alias: GraphAlias)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAliases(aliases: List<GraphAlias>)

    @Query("SELECT * FROM memory_aliases WHERE entityId = :entityId ORDER BY alias ASC")
    suspend fun getAliases(entityId: String): List<GraphAlias>

    @Query("DELETE FROM memory_aliases WHERE entityId = :entityId")
    suspend fun deleteAliases(entityId: String)

    // ==================== RELATIONS ====================

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRelation(relation: GraphRelation)

    @Update
    suspend fun updateRelation(relation: GraphRelation)

    @Query("""
        SELECT * FROM memory_relations
        WHERE fromEntityId IN (:fromIds) AND relationType IN (:types)
          AND status IN ('confirmed', 'candidate')
        ORDER BY confidence DESC, updatedAt DESC
    """)
    suspend fun relationsFrom(fromIds: List<String>, types: List<String>): List<GraphRelation>

    @Query("""
        SELECT * FROM memory_relations
        WHERE toEntityId IN (:toIds) AND relationType IN (:types)
          AND status IN ('confirmed', 'candidate')
        ORDER BY confidence DESC, updatedAt DESC
    """)
    suspend fun relationsTo(toIds: List<String>, types: List<String>): List<GraphRelation>

    @Query("""
        SELECT * FROM memory_relations
        WHERE fromEntityId = :from AND relationType = :type AND toEntityId = :to
          AND status IN ('confirmed', 'candidate')
        LIMIT 1
    """)
    suspend fun findRelation(from: String, type: String, to: String): GraphRelation?

    @Query("SELECT * FROM memory_relations WHERE fromEntityId = :entityId OR toEntityId = :entityId")
    suspend fun relationsForEntity(entityId: String): List<GraphRelation>

    @Query("SELECT * FROM memory_relations WHERE sourceFactId = :factId")
    suspend fun relationsBySourceFact(factId: String): List<GraphRelation>

    @Query("DELETE FROM memory_relations WHERE sourceFactId = :factId")
    suspend fun deleteRelationsBySourceFact(factId: String)

    @Query("SELECT * FROM memory_relations WHERE fromEntityId IN (:ids) OR toEntityId IN (:ids)")
    suspend fun relationsForEntities(ids: List<String>): List<GraphRelation>

    @Query("UPDATE memory_relations SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setRelationStatus(id: String, status: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE memory_relations SET fromEntityId = :targetId WHERE fromEntityId = :sourceId")
    suspend fun moveRelationsFrom(sourceId: String, targetId: String)

    @Query("UPDATE memory_relations SET toEntityId = :targetId WHERE toEntityId = :sourceId")
    suspend fun moveRelationsTo(sourceId: String, targetId: String)

    @Query("DELETE FROM memory_relations WHERE id = :id")
    suspend fun deleteRelation(id: String)

    @Query("DELETE FROM memory_relations WHERE fromEntityId = :entityId OR toEntityId = :entityId")
    suspend fun deleteRelationsForEntity(entityId: String)

    // ==================== ATTRIBUTES ====================

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttribute(attribute: GraphAttribute)

    @Update
    suspend fun updateAttribute(attribute: GraphAttribute)

    @Query("SELECT * FROM memory_attributes WHERE id = :id")
    suspend fun getAttribute(id: String): GraphAttribute?

    @Query("""
        SELECT * FROM memory_attributes
        WHERE entityId = :entityId AND status IN ('confirmed', 'candidate')
        ORDER BY confidence DESC, updatedAt DESC
    """)
    suspend fun attributesFor(entityId: String): List<GraphAttribute>

    @Query("""
        SELECT * FROM memory_attributes
        WHERE entityId = :entityId AND key = :key
          AND status IN ('confirmed', 'candidate')
        ORDER BY confidence DESC, updatedAt DESC
        LIMIT 1
    """)
    suspend fun currentAttribute(entityId: String, key: String): GraphAttribute?

    @Query("SELECT * FROM memory_attributes WHERE sourceFactId = :factId")
    suspend fun attributesBySourceFact(factId: String): List<GraphAttribute>

    @Query("SELECT * FROM memory_attributes WHERE entityId IN (:entityIds)")
    suspend fun attributesForEntities(entityIds: List<String>): List<GraphAttribute>

    @Query("UPDATE memory_attributes SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setAttributeStatus(id: String, status: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE memory_attributes SET entityId = :targetId WHERE entityId = :sourceId")
    suspend fun moveAttributes(sourceId: String, targetId: String)

    @Query("DELETE FROM memory_attributes WHERE id = :id")
    suspend fun deleteAttribute(id: String)

    @Query("DELETE FROM memory_attributes WHERE entityId = :entityId")
    suspend fun deleteAttributesForEntity(entityId: String)

    @Query("DELETE FROM memory_attributes WHERE sourceFactId = :factId")
    suspend fun deleteAttributesBySourceFact(factId: String)

    @Query("""
        UPDATE memory_attributes
        SET status = 'expired', updatedAt = :now
        WHERE status = 'confirmed' AND validUntil IS NOT NULL AND validUntil <= :now
    """)
    suspend fun expireAttributes(now: Long): Int

    @Query("""
        UPDATE memory_attributes
        SET status = 'rejected', updatedAt = :now
        WHERE status = 'candidate' AND confidence < 0.9 AND updatedAt < :cutoff
    """)
    suspend fun rejectStaleAttributes(cutoff: Long, now: Long): Int

    @Query("""
        UPDATE memory_relations
        SET status = 'rejected', updatedAt = :now
        WHERE status = 'candidate' AND confidence < 0.9 AND updatedAt < :cutoff
    """)
    suspend fun rejectStaleRelations(cutoff: Long, now: Long): Int

    @Query("""
        UPDATE memory_entities
        SET status = 'rejected', updatedAt = :now
        WHERE status = 'candidate' AND confidence < 0.9 AND updatedAt < :cutoff
    """)
    suspend fun rejectStaleEntities(cutoff: Long, now: Long): Int

    // ==================== QUERY PLAN CACHE ====================

    @Query("SELECT * FROM memory_query_plans WHERE query = :query")
    suspend fun getQueryPlan(query: String): GraphQueryPlanCache?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveQueryPlan(plan: GraphQueryPlanCache)

    @Query("UPDATE memory_query_plans SET lastUsedAt = :lastUsedAt WHERE query = :query")
    suspend fun touchQueryPlan(query: String, lastUsedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM memory_query_plans WHERE lastUsedAt < :cutoff")
    suspend fun deleteStaleQueryPlans(cutoff: Long)
}
