package com.pai.android.agent.runtime

import java.util.concurrent.atomic.AtomicInteger

/**
 * Простые счётчики рантайма. Не заменяют журнал, но дают быструю картину.
 */
object AgentMetrics {
    private val tasksStarted = AtomicInteger()
    private val tasksCompleted = AtomicInteger()
    private val tasksFailed = AtomicInteger()
    private val stepsVerified = AtomicInteger()
    private val approvalsRequested = AtomicInteger()

    fun taskStarted() { tasksStarted.incrementAndGet() }
    fun taskCompleted() { tasksCompleted.incrementAndGet() }
    fun taskFailed() { tasksFailed.incrementAndGet() }
    fun stepVerified() { stepsVerified.incrementAndGet() }
    fun approvalRequested() { approvalsRequested.incrementAndGet() }

    fun snapshot(): String =
        "started=${tasksStarted.get()}, completed=${tasksCompleted.get()}, " +
            "failed=${tasksFailed.get()}, verifiedSteps=${stepsVerified.get()}, " +
            "approvals=${approvalsRequested.get()}"
}
