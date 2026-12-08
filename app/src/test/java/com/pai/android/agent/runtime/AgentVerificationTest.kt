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

    @Test
    fun `file created uses the path returned by the skill`() {
        val evidence = AgentVerification.evaluate(
            VerificationSpec.fileCreated(),
            StepExecution(
                success = true,
                output = "готово",
                data = mapOf("path" to "/workspace/report.xlsx")
            ),
            fileExists = { it == "/workspace/report.xlsx" }
        )
        assertTrue(evidence.verified)
    }

    @Test
    fun `document verification needs a file and a verified flag`() {
        val base = StepExecution(
            success = true,
            output = "готово",
            data = mapOf("path" to "/workspace/report.xlsx", "verified" to true)
        )
        assertTrue(
            AgentVerification.evaluate(
                VerificationSpec.document(),
                base,
                fileExists = { it == "/workspace/report.xlsx" }
            ).verified
        )
        assertFalse(
            AgentVerification.evaluate(
                VerificationSpec.document(),
                base.copy(data = mapOf("path" to "/workspace/report.xlsx", "verified" to false)),
                fileExists = { true }
            ).verified
        )
        assertFalse(
            AgentVerification.evaluate(
                VerificationSpec.document(),
                base,
                fileExists = { false }
            ).verified
        )
    }

    @Test
    fun `email send requires the sent flag`() {
        val inboxListing = StepExecution(
            success = true,
            output = "последние письма: ...",
            data = mapOf("path" to "inbox")
        )
        assertFalse(
            AgentVerification.evaluate(
                VerificationSpec.dataKey("sent"),
                inboxListing
            ).verified
        )
        assertTrue(
            AgentVerification.evaluate(
                VerificationSpec.dataKey("sent"),
                StepExecution(success = true, output = "ok", data = mapOf("sent" to true))
            ).verified
        )
    }
}
