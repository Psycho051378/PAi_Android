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
    private val localSteps = AtomicInteger()
    private val cloudSteps = AtomicInteger()
    private val synthesisSteps = AtomicInteger()
    private val localToCloudFallbacks = AtomicInteger()
    private val cloudToLocalFallbacks = AtomicInteger()
    private val stepsRepaired = AtomicInteger()
    private val replans = AtomicInteger()

    fun taskStarted() { tasksStarted.incrementAndGet() }
    fun taskCompleted() { tasksCompleted.incrementAndGet() }
    fun taskFailed() { tasksFailed.incrementAndGet() }
    fun stepVerified() { stepsVerified.incrementAndGet() }
    fun approvalRequested() { approvalsRequested.incrementAndGet() }
    fun localStep() { localSteps.incrementAndGet() }
    fun cloudStep() { cloudSteps.incrementAndGet() }
    fun synthesisStep() { synthesisSteps.incrementAndGet() }
    fun localToCloudFallback() { localToCloudFallbacks.incrementAndGet() }
    fun cloudToLocalFallback() { cloudToLocalFallbacks.incrementAndGet() }
    fun stepRepaired() { stepsRepaired.incrementAndGet() }
    fun replan() { replans.incrementAndGet() }

    fun snapshot(): String =
        "started=${tasksStarted.get()}, completed=${tasksCompleted.get()}, " +
            "failed=${tasksFailed.get()}, verifiedSteps=${stepsVerified.get()}, " +
            "approvals=${approvalsRequested.get()}, localSteps=${localSteps.get()}, " +
            "cloudSteps=${cloudSteps.get()}, synthesis=${synthesisSteps.get()}, " +
            "local→cloud=${localToCloudFallbacks.get()}, " +
            "cloud→local=${cloudToLocalFallbacks.get()}, " +
            "repairedSteps=${stepsRepaired.get()}, " +
            "replans=${replans.get()}"
}
