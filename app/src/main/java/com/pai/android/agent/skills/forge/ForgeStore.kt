package com.pai.android.agent.skills.forge

import android.content.Context
import com.pai.android.agent.skills.ExternalSkillRepository
import com.pai.android.agent.skills.SkillManifest
import com.pai.android.agent.skills.SkillManifestCodec
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

/**
 * Запись forge-навыка на диск и в список установленных. Отдельный интерфейс
 * позволяет тестировать SkillForge без Android-файлов.
 */
interface ForgeStore {
    fun uniqueId(preferred: String): String

    /** Возвращает путь манифеста или null при ошибке записи. */
    fun write(manifest: SkillManifest, code: String): String?

    suspend fun remember(manifest: SkillManifest)
}

class FileForgeStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ExternalSkillRepository
) : ForgeStore {

    override fun uniqueId(preferred: String): String {
        val root = skillsRoot()
        val base = preferred.take(35)
        var candidate = preferred
        var suffix = 2
        while (File(root, "$candidate.json").exists() || File(root, "$candidate.py").exists()) {
            candidate = "${base}_${suffix}"
            suffix++
        }
        return candidate
    }

    override fun write(manifest: SkillManifest, code: String): String? {
        return try {
            val root = skillsRoot()
            if (!root.exists() && !root.mkdirs()) return null
            File(root, manifest.mainScript).writeText(code, Charsets.UTF_8)
            val manifestFile = File(root, "${manifest.id}.json")
            manifestFile.writeText(SkillManifestCodec.toJson(manifest), Charsets.UTF_8)
            manifestFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun remember(manifest: SkillManifest) {
        repository.rememberInstalledSkill(manifest)
    }

    private fun skillsRoot(): File = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        "workspace/skills"
    )
}
