package com.pai.android.agent.skills

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PythonVerifierInstrumentedTest {

    @Before
    fun setUp() {
        PythonVerifier.init(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun runawayLoopIsStoppedByDeadlineAndRuntimeRecovers() {
        val started = System.currentTimeMillis()
        val runaway = PythonVerifier.runWithOutput(
            "while True:\n    pass\n",
            timeoutSeconds = 2
        )
        val elapsed = System.currentTimeMillis() - started
        assertFalse(runaway.ok)
        assertTrue("timeout took ${elapsed}ms", elapsed < 15_000)

        val next = PythonVerifier.runWithOutput("print('after-timeout')", timeoutSeconds = 5)
        assertTrue(next.error, next.ok)
        assertTrue(next.output, next.output.contains("after-timeout"))
    }

    @Test
    fun syntaxCheckAcceptsValidCodeAndRejectsBrokenCode() {
        assertTrue(PythonVerifier.checkSyntax("print('ok')").ok)
        assertFalse(PythonVerifier.checkSyntax("print(").ok)
    }

    @Test
    fun policyAllowsPlainComputation() {
        val result = PythonVerifier.checkPolicy(
            "print(2 + 2)",
            allowNetwork = false,
            allowFileWrite = false
        )
        assertTrue(result.findings.joinToString(), result.ok)
    }

    @Test
    fun policyRejectsBrokenSyntax() {
        assertFalse(
            PythonVerifier.checkPolicy("print(", allowNetwork = false, allowFileWrite = false).ok
        )
    }

    @Test
    fun policyBlocksSubprocessAndEval() {
        val subprocess = PythonVerifier.checkPolicy(
            "import subprocess\nsubprocess.run(['ls'])",
            allowNetwork = false,
            allowFileWrite = false
        )
        assertFalse(subprocess.ok)

        val eval = PythonVerifier.checkPolicy(
            "print(eval('2+2'))",
            allowNetwork = false,
            allowFileWrite = false
        )
        assertFalse(eval.ok)
    }

    @Test
    fun policyAllowsReadingQueryButBlocksBuiltins() {
        assertTrue(
            PythonVerifier.checkPolicy(
                "print(globals().get('query', ''))",
                allowNetwork = false,
                allowFileWrite = false
            ).findings.joinToString(), PythonVerifier.checkPolicy(
                "print(globals().get('query', ''))",
                allowNetwork = false,
                allowFileWrite = false
            ).ok
        )
        assertFalse(
            PythonVerifier.checkPolicy(
                "print(globals()['__builtins__'])",
                allowNetwork = false,
                allowFileWrite = false
            ).ok
        )
    }

    @Test
    fun networkRequiresCapability() {
        val code = "import requests\nprint(requests.get('https://example.com').text)"
        assertFalse(
            PythonVerifier.checkPolicy(code, allowNetwork = false, allowFileWrite = false).ok
        )
        assertTrue(
            PythonVerifier.checkPolicy(code, allowNetwork = true, allowFileWrite = false).ok
        )
    }

    @Test
    fun fileWriteRequiresCapability() {
        val code = "open('/tmp/pai-test.txt', 'w').write('x')"
        assertFalse(
            PythonVerifier.checkPolicy(code, allowNetwork = false, allowFileWrite = false).ok
        )
        assertTrue(
            PythonVerifier.checkPolicy(code, allowNetwork = false, allowFileWrite = true).ok
        )
    }

    @Test
    fun runCapturesStdoutAndExecutesMainGuard() {
        val run = PythonVerifier.runWithOutput(
            "if __name__ == '__main__':\n    print('main-' + query)",
            input = "x"
        )
        assertTrue(run.error, run.ok)
        assertTrue(run.output, run.output.contains("main-x"))
    }

    @Test
    fun inputReadsTheProvidedQueryInsteadOfEof() {
        val run = PythonVerifier.runWithOutput("print(input())", input = "hello")
        assertTrue(run.error, run.ok)
        assertTrue(run.output, run.output.contains("hello"))
    }

    @Test
    fun runReturnsErrorForException() {
        val run = PythonVerifier.runWithOutput("raise RuntimeError('boom')")
        assertFalse(run.ok)
        assertTrue(run.error.contains("boom"))
    }
}
