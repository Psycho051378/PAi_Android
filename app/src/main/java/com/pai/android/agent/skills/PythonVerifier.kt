package com.pai.android.agent.skills

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.google.gson.JsonParser

/**
 * Проверка сгенерированного Python-кода:
 *  - синтаксис через ast.parse (без выполнения);
 *  - статическая политика через ast-аудит (без выполнения);
 *  - явный запуск с захватом stdout — только после просмотра кода пользователем.
 * init() вызывается из PaiApplication, где Python уже стартует.
 */
object PythonVerifier {

    @Volatile private var ctx: Context? = null

    fun init(context: Context) { ctx = context.applicationContext }

    data class Result(val ok: Boolean, val stage: String, val message: String)

    data class PolicyResult(
        val ok: Boolean,
        val findings: List<String> = emptyList(),
        val error: String? = null
    )

    data class RunResult(
        val ok: Boolean,
        val output: String,
        val error: String
    )

    private fun ensureStarted(): Boolean {
        return try {
            if (!Python.isStarted()) {
                val c = ctx ?: return false
                Python.start(AndroidPlatform(c))
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Синтаксическая проверка: ast.parse бросает исключение на битом коде. */
    fun checkSyntax(code: String): Result {
        if (code.isBlank()) return Result(false, "syntax", "пустой код")
        if (!ensureStarted()) return Result(false, "syntax", "Python runtime недоступен")
        return try {
            Python.getInstance().getModule("ast").callAttr("parse", code)
            Result(true, "syntax", "OK")
        } catch (e: Exception) {
            Result(false, "syntax", e.message ?: "syntax error")
        }
    }

    /**
     * Статический аудит: какие модули импортируются, какие опасные вызовы
     * и режимы open используются. Код не исполняется.
     */
    fun checkPolicy(
        code: String,
        allowNetwork: Boolean,
        allowFileWrite: Boolean
    ): PolicyResult {
        if (code.isBlank()) return PolicyResult(false, error = "пустой код")
        if (!ensureStarted()) {
            return PolicyResult(false, error = "Python runtime недоступен")
        }
        return try {
            val raw = Python.getInstance()
                .getModule("pai_skill_policy")
                .callAttr("audit", code, allowNetwork, allowFileWrite)
                .toString()
            val json = JsonParser.parseString(raw).asJsonObject
            val ok = json.get("ok")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
            val findings = json.get("findings")
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.mapNotNull { element ->
                    element.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
                }
                ?: emptyList()
            val error = json.get("error")?.takeIf { !it.isJsonNull }?.asString
            PolicyResult(ok = ok, findings = findings, error = error)
        } catch (e: Exception) {
            PolicyResult(false, error = e.message ?: "policy error")
        }
    }

    /**
     * Выполняет код с подставленным query и захватом stdout. Вызывать только
     * после явного согласия пользователя: код уже не проверяется, а исполняется.
     */
    fun runWithOutput(
        code: String,
        input: String = "",
        paramsJson: String = "",
        timeoutSeconds: Int = 20
    ): RunResult {
        if (!ensureStarted()) return RunResult(false, "", "Python runtime недоступен")
        val py = Python.getInstance()
        val sys = py.getModule("sys")
        val io = py.getModule("io")
        val builtins = py.getModule("builtins")
        val oldStdout = runCatching { sys.get("stdout") }.getOrNull()
        val oldStdin = runCatching { sys.get("stdin") }.getOrNull()
        val buffer = io.callAttr("StringIO")
        // Скрипты неинтерактивны: если код ошибочно вызывает input(),
        // он получит query, а не EOFError.
        val stdinBuffer = io.callAttr("StringIO", input + "\n")
        return try {
            sys.callAttr("__setattr__", "stdout", buffer)
            sys.callAttr("__setattr__", "stdin", stdinBuffer)
            val globals = builtins.callAttr("dict")
            // __main__, а не __smoke__: иначе скрипт с конструкцией
            // if __name__ == "__main__": main() не выполнял свою логику.
            globals.callAttr("__setitem__", "__name__", "__main__")
            globals.callAttr("__setitem__", "query", input)
            val pyParams = if (paramsJson.isNotBlank()) {
                py.getModule("json").callAttr("loads", paramsJson)
            } else {
                builtins.callAttr("dict")
            }
            globals.callAttr("__setitem__", "params", pyParams)
            py.getModule("pai_runner").callAttr(
                "exec_with_deadline",
                code,
                globals,
                timeoutSeconds.coerceIn(1, 120).toDouble()
            )
            val output = runCatching { buffer.callAttr("getvalue").toString() }.getOrDefault("")
            RunResult(true, output.take(20_000), "")
        } catch (e: Exception) {
            RunResult(false, "", e.message ?: "runtime error")
        } finally {
            if (oldStdout != null) {
                runCatching { sys.callAttr("__setattr__", "stdout", oldStdout) }
            }
            if (oldStdin != null) {
                runCatching { sys.callAttr("__setattr__", "stdin", oldStdin) }
            }
        }
    }

    /** Совместимый smoke-прогон без возврата stdout. */
    fun smokeRun(code: String, input: String = ""): Result {
        val run = runWithOutput(code, input)
        return if (run.ok) {
            Result(true, "run", "OK")
        } else {
            Result(false, "run", run.error)
        }
    }

    fun describe(r: Result): String = if (r.ok) r.stage + ": OK" else r.stage + ": " + r.message.take(200)
}
