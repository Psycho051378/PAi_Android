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
    private val classAttrRegex = Regex("""(?i)\bclass\s*=\s*["']([^"']*)["']""")
    private val tagRegex = Regex("""(?is)<([a-zA-Z][\w-]*)\b([^>]*)>""")
    private val cssClassRegex = Regex("""(?<![\w-])\.([_a-zA-Z][\w-]*)""")
    private val cssIdRegex = Regex("""(?<![\w-])#([_a-zA-Z][\w-]*)""")
    private val jsClassListRegex = Regex(
        """classList\.(?:add|remove|toggle)\(\s*["']([^"']+)["']"""
    )
    private val jsClassNameRegex = Regex(
        """\.className\s*=\s*["']([^"']+)["']"""
    )
    private val jsIdRegex = Regex(
        """getElementById\s*\(\s*["']([^"']+)["']|querySelector(?:All)?\s*\(\s*["']#([^"'\s>+~:.\[]+)"""
    )
    private val jsAssetRegex = Regex(
        """(?:fetch|new\s+Audio|new\s+Image)\s*\(\s*["']([^"']+)["']|\.src\s*=\s*["']([^"']+)["']"""
    )
    private val cssUrlRegex = Regex("""url\(\s*["']?([^"')]+)["']?\s*\)""")
    private val pyImportRegex = Regex(
        """(?m)^\s*(?:from\s+([.\w]+)\s+import|import\s+([.\w]+))"""
    )
    private val jsImportRegex = Regex(
        """(?:import\s+[^'"]*from\s*|require\s*\(\s*|import\s*\(\s*)["'](\.[^"']+)["']"""
    )
    private val javaPublicTypeRegex = Regex(
        """(?m)^\s*public\s+(?:final\s+|abstract\s+)?(?:class|interface|enum)\s+(\w+)"""
    )

    fun check(spec: ProjectSpec, contents: Map<String, String>): List<Issue> {
        val issues = mutableListOf<Issue>()

        for (file in spec.files) {
            if (contents[file.path].isNullOrBlank()) {
                issues += Issue(file.path, "Файл отсутствует или пуст")
            }
        }

        val htmlFiles = contents.filterKeys { it.extension() in setOf("html", "htm") }
        val jsFiles = contents.filterKeys { it.extension() in setOf("js", "mjs", "ts", "tsx") }
        val cssFiles = contents.filterKeys { it.extension() == "css" }
        val pyFiles = contents.filterKeys { it.extension() == "py" }
        val javaFiles = contents.filterKeys { it.extension() == "java" }
        val knownPaths = contents.keys

        val idsByHtml = mutableMapOf<String, Set<String>>()
        val htmlClassCounts = mutableMapOf<String, Int>()
        val htmlElements = mutableListOf<HtmlElement>()
        for ((path, content) in htmlFiles) {
            val ids = idAttrRegex.findAll(content).map { it.groupValues[1] }.toList()
            ids.groupBy { it }.filterValues { it.size > 1 }.keys.forEach { duplicate ->
                issues += Issue(path, "Повторяющийся id '$duplicate'")
            }
            val idSet = ids.toSet()
            idsByHtml[path] = idSet
            val parsedElements = parseHtmlElements(content)
            htmlElements += parsedElements
            parsedElements.flatMap { it.classes }.forEach { className ->
                htmlClassCounts[className] = (htmlClassCounts[className] ?: 0) + 1
            }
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
            checkJsImports(path, content, knownPaths, issues)
        }
        for ((path, content) in cssFiles) {
            checkCss(path, content, knownPaths, issues)
        }
        for ((path, content) in pyFiles) {
            checkPythonImports(path, content, knownPaths, issues)
        }
        for ((path, content) in javaFiles) {
            checkJavaStructure(path, content, issues)
        }

        if (htmlFiles.isNotEmpty() && cssFiles.isNotEmpty()) {
            val cssClasses = cssFiles.values.flatMap { extractCssClasses(it) }.toSet()
            val cssIds = cssFiles.values.flatMap { extractCssIds(it) }.toSet()
            val jsClasses = jsFiles.values.flatMap { content ->
                jsClassListRegex.findAll(content).map { it.groupValues[1] }.toList() +
                    jsClassNameRegex.findAll(content)
                        .flatMap { it.groupValues[1].split(Regex("\\s+")) }
                        .toList()
            }.filter { it.isNotBlank() }.toSet()
            for ((path, _) in htmlFiles) {
                checkHtmlCssConsistency(
                    path,
                    cssFiles.keys.firstOrNull(),
                    htmlElements,
                    cssClasses,
                    cssIds,
                    htmlClassCounts.keys + jsClasses,
                    issues
                )
            }
        }

        return issues.distinctBy { it.path to it.message }
    }

    private data class HtmlElement(val classes: List<String>, val id: String?)

    private fun parseHtmlElements(html: String): List<HtmlElement> {
        val markup = html
            .replace(Regex("(?is)<script\\b.*?</script>"), " ")
            .replace(Regex("(?is)<style\\b.*?</style>"), " ")
        val result = mutableListOf<HtmlElement>()
        for (tag in tagRegex.findAll(markup)) {
            val attrs = tag.groupValues[2]
            val classes = classAttrRegex.find(attrs)?.groupValues?.get(1)
                ?.split(Regex("\\s+"))
                ?.filter { it.isNotBlank() }
                .orEmpty()
            if (classes.isEmpty()) continue
            val id = idAttrRegex.find(attrs)?.groupValues?.get(1)
            result += HtmlElement(classes, id)
        }
        return result
    }

    private fun extractCssClasses(css: String): List<String> =
        cssClassRegex.findAll(stripCssNoise(css)).map { it.groupValues[1] }.toList()

    private fun extractCssIds(css: String): List<String> =
        cssIdRegex.findAll(stripCssNoise(css))
            .map { it.groupValues[1] }
            .filterNot { it.matches(Regex("[0-9a-fA-F]{3,8}")) }
            .toList()

    private fun stripCssNoise(css: String): String = css
        .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("\"[^\"]*\""), " ")
        .replace(Regex("'[^']*'"), " ")

    private fun checkHtmlCssConsistency(
        htmlPath: String,
        cssPath: String?,
        elements: List<HtmlElement>,
        cssClasses: Set<String>,
        cssIds: Set<String>,
        usedClasses: Set<String>,
        issues: MutableList<Issue>
    ) {
        val classElements = elements.filter { it.classes.isNotEmpty() }
        if (classElements.size < 5) return

        val unstyled = mutableListOf<String>()
        for (element in classElements) {
            if (element.classes.all { isDynamicClass(it) }) continue
            val styledByClass = element.classes.any { it in cssClasses }
            val styledById = element.id != null && element.id in cssIds
            if (!styledByClass && !styledById) {
                unstyled += element.classes.filterNot { isDynamicClass(it) }.take(3)
            }
        }
        val unusedCss = cssClasses
            .filterNot { it in usedClasses || isDynamicClass(it) }
            .sorted()

        if (unstyled.isEmpty() && unusedCss.size < 6) return

        val message = buildString {
            append("Разметка и CSS не согласованы.")
            if (unstyled.isNotEmpty()) {
                append(" Элементы без CSS-правил: ")
                append(unstyled.distinct().take(8).joinToString(", "))
                append('.')
            }
            if (unusedCss.isNotEmpty()) {
                append(" CSS-классы без элементов в разметке: ")
                append(unusedCss.take(8).joinToString(", "))
                append('.')
            }
        }
        issues += Issue(htmlPath, message)
        if (cssPath != null) {
            issues += Issue(
                cssPath,
                "CSS не соответствует HTML. " +
                    message.removePrefix("Разметка и CSS не согласованы. ")
            )
        }
    }

    private fun isDynamicClass(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("is-") ||
            lower.startsWith("has-") ||
            lower.startsWith("js-") ||
            lower in setOf(
                "active", "visible", "show", "open", "hidden", "hide", "inactive",
                "selected", "disabled", "loading", "error", "success", "fade", "bump"
            )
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

    private fun checkJsImports(
        path: String,
        content: String,
        knownPaths: Set<String>,
        issues: MutableList<Issue>
    ) {
        for (match in jsImportRegex.findAll(content)) {
            val reference = match.groupValues[1]
            val resolved = resolve(path, reference) ?: continue
            val candidates = listOf(
                resolved,
                "$resolved.js",
                "$resolved.ts",
                "$resolved.jsx",
                "$resolved.tsx",
                "$resolved.json",
                "$resolved/index.js",
                "$resolved/index.ts"
            )
            if (candidates.none { it in knownPaths }) {
                issues += Issue(path, "JS-импорт указывает на отсутствующий файл: $reference")
            }
        }
    }

    private fun checkPythonImports(
        path: String,
        content: String,
        knownPaths: Set<String>,
        issues: MutableList<Issue>
    ) {
        val localRoots = knownPaths.mapNotNull { candidate ->
            candidate.substringAfterLast('/')
                .substringBeforeLast('.')
                .takeIf { it.isNotBlank() && candidate.endsWith(".py") }
        }.toSet()
        val baseDir = path.substringBeforeLast('/', "")
        for (match in pyImportRegex.findAll(content)) {
            val module = match.groupValues[1].ifBlank { match.groupValues[2] }
            if (module.isBlank() || module == ".") continue
            val relative = module.startsWith(".")
            val clean = module.trimStart('.')
            if (clean.isBlank()) continue
            val root = clean.substringBefore('.')
            if (!relative && root !in localRoots) continue // внешняя библиотека
            val modulePath = clean.replace('.', '/')
            val dir = if (relative) baseDir else ""
            val candidates = listOf(
                "$dir/$modulePath.py".trimStart('/'),
                "$dir/$modulePath/__init__.py".trimStart('/'),
                "$modulePath.py",
                "$modulePath/__init__.py"
            )
            if (candidates.none { it in knownPaths }) {
                issues += Issue(path, "Python-импорт указывает на отсутствующий модуль: $module")
            }
        }
    }

    private fun checkJavaStructure(
        path: String,
        content: String,
        issues: MutableList<Issue>
    ) {
        val baseName = path.substringAfterLast('/').substringBeforeLast('.')
        val publicType = javaPublicTypeRegex.find(content)?.groupValues?.get(1)
        if (publicType != null && publicType != baseName) {
            issues += Issue(
                path,
                "Public-класс '$publicType' должен лежать в файле $publicType.java"
            )
        }
        val packageName = Regex("""(?m)^\s*package\s+([\w.]+)\s*;""")
            .find(content)?.groupValues?.get(1)
        if (packageName != null) {
            val expectedSuffix = packageName.replace('.', '/') + "/$baseName.java"
            if (!path.replace('\\', '/').endsWith(expectedSuffix)) {
                issues += Issue(
                    path,
                    "package $packageName не соответствует пути файла (ожидается .../$expectedSuffix)"
                )
            }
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
