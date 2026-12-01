package com.pai.android.agent.project

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Запуск сгенерированного теста Python внутри Chaquopy.
 *
 * Это не безопасная песочница: код выполняется в процессе приложения и имеет
 * его права. Поэтому шаг project_test требует явного подтверждения
 * пользователя (политика CRITICAL). Тест пишется manager-моделью и получает
 * project-каталог в sys.path.
 */
@Singleton
class PythonProjectRunner @Inject constructor(
    @ApplicationContext private val context: Context
) {

    data class Outcome(
        val verified: Boolean,
        val output: String,
        val error: String?
    )

    suspend fun run(projectDir: File, testFile: File): Outcome = withContext(Dispatchers.IO) {
        val resultFile = File(
            context.cacheDir,
            "pai_project_test_${System.currentTimeMillis()}.json"
        )
        try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(context))
            }
            val script = buildString {
                appendLine("import json, sys, io, traceback")
                appendLine("project_dir = ${pyString(projectDir.absolutePath)}")
                appendLine("test_path = ${pyString(testFile.absolutePath)}")
                appendLine("result_path = ${pyString(resultFile.absolutePath)}")
                appendLine("sys.path.insert(0, project_dir)")
                appendLine("buf = io.StringIO()")
                appendLine("old_out, old_err = sys.stdout, sys.stderr")
                appendLine("sys.stdout = buf")
                appendLine("sys.stderr = buf")
                appendLine("ok = False")
                appendLine("try:")
                appendLine("    source = open(test_path, 'r', encoding='utf-8').read()")
                appendLine("    ns = {'__name__': '__main__', '__file__': test_path}")
                appendLine("    exec(compile(source, test_path, 'exec'), ns)")
                appendLine("    ok = True")
                appendLine("except BaseException:")
                appendLine("    traceback.print_exc()")
                appendLine("finally:")
                appendLine("    sys.stdout = old_out")
                appendLine("    sys.stderr = old_err")
                appendLine("    try:")
                appendLine("        with open(result_path, 'w', encoding='utf-8') as f:")
                appendLine("            json.dump({'ok': ok, 'output': buf.getvalue()[-20000:]}, f, ensure_ascii=False)")
                appendLine("    except Exception:")
                appendLine("        pass")
            }
            val py = Python.getInstance()
            val builtins = py.getModule("builtins")
            val mainDict = py.getModule("__main__").get("__dict__")
            builtins.callAttr("exec", script, mainDict)

            if (!resultFile.isFile) {
                return@withContext Outcome(
                    verified = false,
                    output = "",
                    error = "Python-тест не вернул результат"
                )
            }
            val json = runCatching { JSONObject(resultFile.readText()) }.getOrNull()
                ?: return@withContext Outcome(false, "", "Некорректный результат Python-теста")
            val output = json.optString("output").take(20_000)
            val ok = json.optBoolean("ok", false)
            Outcome(
                verified = ok,
                output = output,
                error = if (ok) null else output.take(500).ifBlank { "Python-тест завершился с ошибкой" }
            )
        } catch (e: Throwable) {
            Outcome(false, "", "Python: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { resultFile.delete() }
        }
    }

    private fun pyString(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(ch)
            }
        }
        append('"')
    }
}
