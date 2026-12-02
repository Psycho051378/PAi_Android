package com.pai.android.agent.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentVerificationTest {

    @Test
    fun `non empty output is evidence`() {
        val evidence = AgentVerification.evaluate(
            VerificationSpec.nonEmpty(),
            StepExecution(success = true, output = "ok")
        )
        assertTrue(evidence.verified)
    }

    @Test
    fun `empty output is not evidence`() {
        val evidence = AgentVerification.evaluate(
            VerificationSpec.nonEmpty(),
            StepExecution(success = true, output = " ")
        )
        assertFalse(evidence.verified)
    }

    @Test
    fun `failed execution is never evidence`() {
        val evidence = AgentVerification.evaluate(
            VerificationSpec.always(),
            StepExecution(success = false, output = "", error = "boom")
        )
        assertFalse(evidence.verified)
    }

    @Test
    fun `file check uses the provided filesystem predicate`() {
        val spec = VerificationSpec.fileExists("out.txt")
        val exists = AgentVerification.evaluate(
            spec,
            StepExecution(success = true, output = "written"),
            fileExists = { it == "out.txt" }
        )
        val missing = AgentVerification.evaluate(
            spec,
            StepExecution(success = true, output = "written"),
            fileExists = { false }
        )
        assertTrue(exists.verified)
        assertFalse(missing.verified)
    }

    @Test
    fun `declared output kind must match the contract`() {
        val wrong = AgentVerification.evaluate(
            VerificationSpec.nonEmpty(),
            StepExecution(
                success = true,
                output = "from pathlib import Path",
                data = mapOf("output_kind" to OutputKind.CODE.name)
            ),
            expectedOutput = OutputKind.TEXT
        )
        assertFalse(wrong.verified)

        val right = AgentVerification.evaluate(
            VerificationSpec.nonEmpty(),
            StepExecution(
                success = true,
                output = "2 + 3 = 5",
                data = mapOf("output_kind" to OutputKind.TEXT.name)
            ),
            expectedOutput = OutputKind.TEXT
        )
        assertTrue(right.verified)
    }

    @Test
    fun `data key check uses skill data`() {
        val evidence = AgentVerification.evaluate(
            VerificationSpec.dataKey("path"),
            StepExecution(success = true, output = "ok", data = mapOf("path" to "a.txt"))
        )
        assertTrue(evidence.verified)
    }
}
