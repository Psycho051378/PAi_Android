package com.pai.android.agent.project

import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectIntegrityCheckerTest {

    private fun spec(vararg paths: String) = ProjectSpec(
        goal = "test",
        stack = "html/css/js",
        files = paths.map { ProjectFileSpec(path = it) }
    )

    @Test
    fun validProjectHasNoIssues() {
        val files = mapOf(
            "index.html" to """
                <!doctype html>
                <html><head><link rel="stylesheet" href="style.css"></head>
                <body><canvas id="game"></canvas><script src="app.js"></script></body></html>
            """.trimIndent(),
            "style.css" to "body { margin: 0; background: url(bg.png); }",
            "app.js" to "const canvas = document.getElementById('game'); canvas.width = 100;"
        )
        val issues = ProjectIntegrityChecker.check(
            spec("index.html", "style.css", "app.js", "bg.png"),
            files + ("bg.png" to "fake-image")
        )
        assertTrue("Не ожидалось замечаний: $issues", issues.isEmpty())
    }

    @Test
    fun missingScriptAndStylesheetAreReported() {
        val files = mapOf(
            "index.html" to """
                <html><head><link rel="stylesheet" href="missing.css"></head>
                <body><div id="app"></div><script src="missing.js"></script></body></html>
            """.trimIndent()
        )
        val issues = ProjectIntegrityChecker.check(spec("index.html"), files)
        assertTrue(issues.any { it.message.contains("missing.css") })
        assertTrue(issues.any { it.message.contains("missing.js") })
    }

    @Test
    fun jsReferenceToMissingDomIdIsReported() {
        val files = mapOf(
            "index.html" to "<html><body><canvas id=\"game\"></canvas><script src=\"app.js\"></script></body></html>",
            "app.js" to "document.getElementById('board').getContext('2d');"
        )
        val issues = ProjectIntegrityChecker.check(spec("index.html", "app.js"), files)
        assertTrue(
            "Ожидалась ошибка про id '#board': $issues",
            issues.any { it.path == "app.js" && it.message.contains("#board") }
        )
    }

    @Test
    fun dynamicallyCreatedIdIsNotReported() {
        val files = mapOf(
            "index.html" to "<html><body><div id=\"root\"></div><script src=\"app.js\"></script></body></html>",
            "app.js" to """
                root.innerHTML = '<div id="dynamic"></div>';
                document.getElementById('dynamic').textContent = 'ok';
            """.trimIndent()
        )
        val issues = ProjectIntegrityChecker.check(spec("index.html", "app.js"), files)
        assertTrue("Не ожидалось замечаний: $issues", issues.isEmpty())
    }

    @Test
    fun emptyBodyAndMissingFileAreReported() {
        val files = mapOf(
            "index.html" to "<html><body>   <script src=\"app.js\"></script></body></html>"
        )
        val issues = ProjectIntegrityChecker.check(spec("index.html", "app.js"), files)
        assertTrue(issues.any { it.message.contains("Body пуст") })
        assertTrue(issues.any { it.path == "app.js" && it.message.contains("отсутствует") })
    }

    @Test
    fun jsIdOnHtmlWithoutIdsIsReported() {
        val files = mapOf(
            "index.html" to "<html><body><div></div><script src=\"app.js\"></script></body></html>",
            "app.js" to "document.getElementById('board');"
        )
        val issues = ProjectIntegrityChecker.check(spec("index.html", "app.js"), files)
        assertTrue(issues.any { it.path == "app.js" && it.message.contains("#board") })
    }

    @Test
    fun mismatchedHtmlAndCssClassesAreReported() {
        val files = mapOf(
            "index.html" to """
                <html><body>
                <div class="app-header"><h1 class="app-title">Game</h1></div>
                <main class="game-layout">
                  <section class="board-section"><div class="board-wrap">
                    <canvas id="board" class="board"></canvas>
                  </div></section>
                  <aside class="hud"><div class="panel-grid">
                    <div class="stat-card"><span class="stat-label">Score</span></div>
                    <div class="stat-card"><span class="stat-label">Level</span></div>
                    <div class="stat-card"><span class="stat-label">Lines</span></div>
                    <div class="stat-card"><span class="stat-label">Best</span></div>
                  </div></aside>
                </main>
                <section class="touch-controls"><div class="touch-row">
                  <button class="touch-btn">Left</button>
                </div></section>
                </body></html>
            """.trimIndent(),
            "style.css" to """
                .game-container { display: flex; }
                .game { display: flex; }
                .playfield { position: relative; }
                .sidebar { width: 160px; }
                .panel { padding: 8px; }
                .stat-label { font-size: 10px; }
                .touch-controls { display: grid; }
                .touch-btn { padding: 8px; }
                .overlay { position: absolute; }
                .hidden { display: none; }
            """.trimIndent()
        )
        val issues = ProjectIntegrityChecker.check(spec("index.html", "style.css"), files)
        assertTrue(
            "Ожидалась жалоба на несоответствие классов: $issues",
            issues.any { it.path == "index.html" && it.message.contains("не согласованы") }
        )
    }

    @Test
    fun missingRelativePythonImportIsReported() {
        val files = mapOf(
            "main.py" to "from .game import Board\nBoard().run()"
        )
        val issues = ProjectIntegrityChecker.check(spec("main.py", "game.py"), files)
        assertTrue(
            "Ожидалась ошибка импорта: $issues",
            issues.any { it.path == "main.py" && it.message.contains("game") }
        )
    }

    @Test
    fun missingJsModuleImportIsReported() {
        val files = mapOf(
            "src/main.js" to "import { start } from './game.js';\nstart();"
        )
        val issues = ProjectIntegrityChecker.check(spec("src/main.js", "src/game.js"), files)
        assertTrue(
            "Ожидалась ошибка импорта: $issues",
            issues.any { it.path == "src/main.js" && it.message.contains("game.js") }
        )
    }

    @Test
    fun javaPublicClassMustMatchFileName() {
        val files = mapOf(
            "com/example/Main.java" to "package com.example;\npublic class Game { }"
        )
        val issues = ProjectIntegrityChecker.check(spec("com/example/Main.java"), files)
        assertTrue(issues.any { it.message.contains("Game.java") })
    }

    @Test
    fun cssUrlMissingAndTraversalAreReported() {
        val files = mapOf(
            "styles/main.css" to """
                body { background: url(../outside.png); }
                .icon { background: url(missing.png); }
            """.trimIndent()
        )
        val issues = ProjectIntegrityChecker.check(spec("styles/main.css"), files)
        assertTrue(issues.any { it.message.contains("выходит за пределы") })
        assertTrue(issues.any { it.message.contains("missing.png") })
    }
}
