package com.pai.android.agent.skills

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Единый формат локального манифеста и списка установленных навыков.
 *
 * Раньше разные места читали и писали манифест вручную через org.json, из-за
 * чего терялись подпись, тесты и capabilities, а id могли перепутать с name.
 */
object SkillManifestCodec {

    private val gson = GsonBuilder().setPrettyPrinting().create()

    fun toJson(manifest: SkillManifest): String = gson.toJson(toJsonObject(manifest))

    fun toJsonObject(manifest: SkillManifest): JsonObject = JsonObject().apply {
        addProperty("id", manifest.id)
        addProperty("name", manifest.name)
        addProperty("version", manifest.version)
        addProperty("description", manifest.description)
        addProperty("author", manifest.author)
        addProperty("instructions", manifest.instructions)
        addProperty("endpoint", manifest.endpoint)
        addProperty("type", manifest.type)
        addProperty("mainScript", manifest.mainScript)
        add("triggers", JsonArray().apply { manifest.triggers.forEach { add(it) } })
        add("skip_words", JsonArray().apply { manifest.skip_words.forEach { add(it) } })
        add("params", JsonObject().apply {
            manifest.params.forEach { (key, value) -> addProperty(key, value) }
        })
        addProperty("timeout", manifest.timeout)
        addProperty("enabled", manifest.enabled)
        addProperty("sha256", manifest.sha256)
        if (manifest.parametersSchema.isNotBlank()) {
            runCatching {
                JsonParser.parseString(manifest.parametersSchema).asJsonObject
            }.getOrNull()?.let { add("parameters", it) }
        }
        add("tests", JsonArray().apply {
            manifest.tests.forEach { test ->
                add(JsonObject().apply {
                    addProperty("input", test.input)
                    addProperty("expected_contains", test.expectedContains)
                    if (test.paramsJson.isNotBlank()) {
                        runCatching {
                            JsonParser.parseString(test.paramsJson).asJsonObject
                        }.getOrNull()?.let { add("params", it) }
                    }
                })
            }
        })
        add("capabilities", JsonArray().apply { manifest.capabilities.forEach { add(it) } })
        addProperty("signature", manifest.signature)
    }

    fun fromJson(text: String, fallbackId: String = ""): SkillManifest? =
        runCatching {
            fromJsonObject(JsonParser.parseString(text).asJsonObject, fallbackId)
        }.getOrNull()

    fun fromJsonObject(obj: JsonObject, fallbackId: String): SkillManifest? {
        val id = SkillManifestFields.resolveId(obj.string("id"), fallbackId)
        if (id.isBlank()) return null
        val tests = obj.get("tests")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { element ->
                val test = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val input = test.string("input").trim()
                val expected = test.string("expected_contains")
                    .ifBlank { test.string("expectedContains") }
                    .trim()
                val params = test.get("params")
                    ?.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?.toString()
                    .orEmpty()
                if (input.isBlank() || expected.isBlank()) {
                    null
                } else {
                    SkillTestCase(input, expected, params)
                }
            }
            ?: emptyList()
        return SkillManifest(
            id = id,
            name = SkillManifestFields.resolveName(obj.string("name"), id),
            version = obj.string("version").ifBlank { "1.0" },
            description = obj.string("description"),
            author = obj.string("author"),
            instructions = obj.string("instructions"),
            endpoint = obj.string("endpoint"),
            type = obj.string("type").ifBlank { "php" },
            mainScript = obj.string("mainScript"),
            triggers = obj.stringList("triggers"),
            skip_words = obj.stringList("skip_words"),
            timeout = obj.int("timeout", 30),
            params = obj.stringMap("params"),
            enabled = obj.bool("enabled", true),
            sha256 = obj.string("sha256"),
            parametersSchema = obj.get("parameters")
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.toString()
                .orEmpty(),
            tests = tests,
            capabilities = obj.stringList("capabilities"),
            signature = obj.string("signature")
        )
    }

    private fun JsonObject.string(key: String): String =
        get(key)?.takeIf { !it.isJsonNull }?.asString ?: ""

    private fun JsonObject.bool(key: String, default: Boolean): Boolean =
        get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: default

    private fun JsonObject.int(key: String, default: Int): Int =
        get(key)?.takeIf { !it.isJsonNull }?.asInt ?: default

    private fun JsonObject.stringList(key: String): List<String> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { element ->
                element.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotBlank() }
            }
            ?: emptyList()

    private fun JsonObject.stringMap(key: String): Map<String, String> {
        val json = get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        return json.entrySet().mapNotNull { (name, value) ->
            value.takeIf { !it.isJsonNull }?.asString?.let { name to it }
        }.toMap()
    }
}
