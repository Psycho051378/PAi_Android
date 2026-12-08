package com.pai.android.agent.runtime

import com.pai.android.data.repository.ActionAuditRepository
import com.pai.android.data.repository.AgentTaskRepository
import com.pai.android.data.repository.MemoryRepository
import com.pai.android.data.repository.RagRepository
import com.pai.android.agent.FileManager
import com.pai.android.agent.skills.OfficeSkill
import com.pai.android.agent.rag.RagIndexer
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Точка доступа к агентному рантайму для instrumented-тестов.
 * Живёт только в debug-сборке и не попадает в release APK.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DebugAgentEntryPoint {
    fun agentTaskRunner(): AgentTaskRunner
    fun agentTaskRepository(): AgentTaskRepository
    fun memoryRepository(): MemoryRepository
    fun actionAuditRepository(): ActionAuditRepository
    fun ragRepository(): RagRepository
    fun ragIndexer(): RagIndexer
    fun fileManager(): FileManager
    fun officeSkill(): OfficeSkill
}
