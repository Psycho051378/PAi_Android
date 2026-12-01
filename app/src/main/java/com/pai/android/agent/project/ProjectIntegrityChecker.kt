package com.pai.android.agent.project

/**
 * Межфайловые проверки проекта: ссылки HTML/CSS на локальные ресурсы, DOM-id,
 * к которым обращается JS, и наличие всех файлов спецификации.
 *
 * Это не запуск кода, а детерминированный контроль связности результата.
 * Он ловит типовые поломки сгенерированного проекта: script src на
 * несуществующий файл, `getElementById` на отсутствующий id, пустой body.
 */
object ProjectIntegrityChecker {

    data class Issue(val path: String, val message: String)

    private val schemeRegex = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val idAttrRegex = Regex("""(?i)\bid\s*=\s*["']([^"']+)["']""")
    private val resourceTagRegex = Regex(
        """(?is)<(script|link|img|audio|video|source|iframe|a)\b[^>]*>"""
    )
    private val srcOrHrefRegex = Regex("""(?i)\b(?:src|href)\s*=\s*["']([^"']+)["']""")
    private val jsIdRegex = Regex(
        """getElementById\s*\(\s*["']([^"']+)["']|querySelector(?:All)?\s*\(\s*["']#([^"'\s>+~:.\[]+)"""
    )
    private val jsAssetRegex = Regex(
        """(?:fetch|new\s+Audio|new\s+Image)\s*\(\s*["']([^"']+)["']|\.src\s*=\s*["']([^"']+)["']"""
    )
    private val cssUrlRegex = Regex("""url\(\s*["']?([^"')]+)["']?\s*\)""")

    fun check(spec: ProjectSpec, contents: Map<String, String>): List<Issue> {
        val issues = mutableListOf<Issue>()

        for (file in spec.files) {
            if (contents[file.path].isNullOrBlank()) {
                issues += Issue(file.path, "Файл отсутствует или пуст")
            }
        }

        val htmlFiles = contents.filterKeys { it.extension() in setOf("html", "htm") }
        val jsFiles = contents.filterKeys { it.extension() in setOf("js", "mjs") }
        val cssFiles = contents.filterKeys { it.extension() == "css" }
        val knownPaths = contents.keys

        val idsByHtml = mutableMapOf<String, Set<String>>()
        for ((path, content) in htmlFiles) {
            val ids = idAttrRegex.findAll(content).map { it.groupValues[1] }.toList()
            ids.groupBy { it }.filterValues { it.size > 1 }.keys.forEach { duplicate ->
                issues += Issue(path, "Повторяющийся id '$duplicate'")
            }
            val idSet = ids.toSet()
            idsByHtml[path] = idSet
            checkHtml(path, content, knownPaths, issues)
        }
        val allIds = idsByHtml.values.flatten().toSet() +
            jsFiles.values.flatMap { content ->
                idAttrRegex.findAll(content).map { it.groupValues[1] }.toList() +
                    Regex("""\.id\s*=\s*["']([^"']+)["']""")
                        .findAll(content).map { it.groupValues[1] }.toList()
            }

        for ((path, content) in jsFiles) {
            checkJs(path, content, knownPaths, allIds, htmlFiles.isNotEmpty(), issues)
        }
        for ((path, content) in cssFiles) {
            checkCss(path, content, knownPaths, issues)
        }

        return issues.distinctBy { it.path to it.message }
    }

    private fun checkHtml(
        path: String,
        content: String,
        knownPaths: Set<String>,
        issues: MutableList<Issue>
    ) {
        val lower = content.lowercase()
        if (!lower.contains("<body")) {
            issues += Issue(path, "В HTML нет <body>")
        }
        if (!lower.contains("</body>")) {
            issues += Issue(path, "В HTML нет закрывающего </body>")
        }
        val body = Regex("(?is)<body[^>]*>(.*?)</body>").find(content)?.groupValues?.get(1)
        if (body != null) {
            val withoutCode = body
                .replace(Regex("(?is)<script\\b.*?</script>"), "")
                .replace(Regex("(?is)<style\\b.*?</style>"), "")
            val hasMarkup = Regex("(?is)<[a-zA-Z][^>]*>").containsMatchIn(withoutCode)
            val visibleText = withoutCode.replace(Regex("<[^>]+>"), "").trim()
            if (!hasMarkup && visibleText.isEmpty()) {
                issues += Issue(path, "Body пуст: на странице нечего отображать")
            }
        }

        for (tagMatch in resourceTagRegex.findAll(content)) {
            val reference = srcOrHrefRegex.find(tagMatch.value)?.groupValues?.get(1) ?: continue
            checkLocalReference(path, reference, knownPaths, issues, "HTML")
        }
    }

    private fun checkJs(
        path: String,
        content: String,
        knownPaths: Set<String>,
        allIds: Set<String>,
        hasHtml: Boolean,
        issues: MutableList<Issue>
    ) {
        for (match in jsIdRegex.findAll(content)) {
            val id = match.groupValues[1].ifBlank { match.groupValues[2] }
            if (id.isNotBlank() && hasHtml && id !in allIds) {
                issues += Issue(path, "JS обращается к отсутствующему id '#$id'")
            }
        }
        for (match in jsAssetRegex.findAll(content)) {
            val reference = match.groupValues[1].ifBlank { match.groupValues[2] }
            if (reference.endsWith(".js", true) || reference.endsWith(".css", true)) continue
            checkLocalReference(path, reference, knownPaths, issues, "JS")
        }
    }

    private fun checkCss(
        path: String,
        content: String,
        knownPaths: Set<String>,
        issues: MutableList<Issue>
    ) {
        for (match in cssUrlRegex.findAll(content)) {
            checkLocalReference(path, match.groupValues[1], knownPaths, issues, "CSS")
        }
    }

    private fun checkLocalReference(
        ownerPath: String,
        rawReference: String,
        knownPaths: Set<String>,
        issues: MutableList<Issue>,
        source: String
    ) {
        val reference = rawReference.trim()
        if (reference.isBlank() ||
            reference.startsWith("#") ||
            reference.startsWith("//") ||
            schemeRegex.containsMatchIn(reference)
        ) {
            return
        }
        if (reference.contains("..")) {
            issues += Issue(ownerPath, "$source-ссылка выходит за пределы проекта: $reference")
            return
        }
        val resolved = resolve(ownerPath, reference) ?: return
        if (resolved !in knownPaths) {
            issues += Issue(ownerPath, "$source ссылается на отсутствующий файл: $reference")
        }
    }

    private fun resolve(ownerPath: String, reference: String): String? {
        val clean = reference.substringBefore('?').substringBefore('#').replace('\\', '/')
        if (clean.isBlank()) return null
        val baseDir = ownerPath.substringBeforeLast('/', "")
        val combined = when {
            clean.startsWith("/") -> clean.removePrefix("/")
            baseDir.isBlank() -> clean
            else -> "$baseDir/$clean"
        }
        val parts = mutableListOf<String>()
        for (segment in combined.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex) else return null
                else -> parts += segment
            }
        }
        return parts.joinToString("/").ifBlank { null }
    }

    private fun String.extension(): String = substringAfterLast('.', "").lowercase()
}
