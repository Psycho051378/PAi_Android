package com.pai.android.agent.runtime

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Проверяет результат шага по факту: файл на диске, непустой ответ, поле данных.
 * Слова модели сами по себе доказательством не считаются.
 */
@Singleton
class AgentVerifier @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val workspaceRoots: List<File> by lazy {
        buildList {
            add(context.filesDir)
            add(File(context.filesDir, "workspace"))
            context.getExternalFilesDir(null)?.let {
                add(it)
                add(File(it, "workspace"))
                add(File(it, "workspace/skills"))
            }
        }
    }

    fun verify(
        spec: VerificationSpec,
        execution: StepExecution,
        expectedOutput: OutputKind = OutputKind.ANY
    ): AgentEvidence {
        return AgentVerification.evaluate(spec, execution, expectedOutput) { path ->
            val direct = File(path)
            if (direct.isFile) {
                true
            } else {
                workspaceRoots.any { root -> File(root, path).isFile }
            }
        }
    }
}
