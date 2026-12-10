package com.pai.android.agent.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Мост между AccessibilityService и агентом.
 *
 * Навык не хранит ссылки на AccessibilityNodeInfo между вызовами: окно может
 * измениться, поэтому каждый поиск и действие выполняются в одном main-блоке.
 */
object DeviceUiController {

    const val DEFAULT_MAX_NODES = 140

    @Volatile
    private var serviceRef: WeakReference<DeviceUiService>? = null

    @Volatile
    private var lastLaunchedPackage: String? = null

    @Volatile
    private var lastLaunchedAt: Long = 0L

    fun attach(service: DeviceUiService) {
        serviceRef = WeakReference(service)
    }

    fun noteLaunchedPackage(packageName: String) {
        lastLaunchedPackage = packageName
        lastLaunchedAt = System.currentTimeMillis()
    }

    fun detach(service: DeviceUiService) {
        if (serviceRef?.get() === service) serviceRef = null
    }

    fun isConnected(): Boolean = serviceRef?.get() != null

    fun activePackage(): String? {
        return try {
            val service = serviceRef?.get() ?: return null
            activeRoot(service)?.packageName?.toString()
        } catch (_: Exception) {
            null
        }
    }

    data class ActionResult(
        val ok: Boolean,
        val message: String,
        val data: Map<String, Any> = emptyMap()
    )

    data class SnapshotResult(
        val ok: Boolean,
        val message: String,
        val data: Map<String, Any> = emptyMap()
    )

    data class ScreenshotResult(
        val ok: Boolean,
        val message: String,
        val data: Map<String, Any> = emptyMap()
    )

    fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, DeviceUiService::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabled.split(':').any {
            it.equals(expected.flattenToString(), ignoreCase = true) ||
                it.equals(expected.flattenToShortString(), ignoreCase = true)
        }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun status(context: Context): SnapshotResult = withService { service, root ->
        val width = service.resources.displayMetrics.widthPixels
        val height = service.resources.displayMetrics.heightPixels
        val packageName = root?.packageName?.toString().orEmpty()
        val label = appLabel(service, packageName)
        val connected = true
        val enabled = isAccessibilityEnabled(context)
        val message = buildString {
            appendLine("Управление экраном подключено.")
            appendLine("Служба Accessibility: ${if (enabled) "включена" else "выключена"}")
            appendLine("Экран: ${width}x${height}")
            if (packageName.isNotBlank()) {
                appendLine("Активное приложение: ${label.ifBlank { packageName }} ($packageName)")
            } else {
                appendLine("Активное окно недоступно")
            }
        }.trim()
        SnapshotResult(
            ok = true,
            message = message,
            data = mapOf(
                "connected" to connected,
                "accessibility_enabled" to enabled,
                "screen" to "${width}x${height}",
                "package" to packageName,
                "app" to label
            )
        )
    } ?: SnapshotResult(
        ok = false,
        message = "Служба управления экраном выключена. Включите PAI в Настройки → Специальные возможности → Управление экраном.",
        data = mapOf(
            "connected" to false,
            "accessibility_enabled" to isAccessibilityEnabled(context)
        )
    )

    suspend fun snapshot(
        maxNodes: Int = DEFAULT_MAX_NODES,
        expectedPackage: String? = null,
        roleFilter: String? = null
    ): SnapshotResult =
        withContext(Dispatchers.Main) {
            val service = serviceRef?.get()
                ?: return@withContext SnapshotResult(false, "Служба управления экраном выключена")
            val root = activeRoot(service)
                ?: return@withContext SnapshotResult(false, "Не удалось прочитать активное окно")
            val packageName = root.packageName?.toString().orEmpty()
            if (!expectedPackage.isNullOrBlank() &&
                !packageName.equals(expectedPackage.trim(), ignoreCase = true)
            ) {
                val activeLabel = appLabel(service, packageName)
                return@withContext SnapshotResult(
                    ok = false,
                    message = "Активно другое приложение: ${activeLabel.ifBlank { packageName }} " +
                        "($packageName), а ожидалось $expectedPackage. Сначала откройте нужное приложение.",
                    data = mapOf(
                        "package" to packageName,
                        "expected_package" to expectedPackage,
                        "active_app" to activeLabel
                    )
                )
            }
            val collected = collectRelevantNodes(root, maxNodes)
            val width = service.resources.displayMetrics.widthPixels
            val height = service.resources.displayMetrics.heightPixels
            val nodes = if (roleFilter.isNullOrBlank()) {
                collected
            } else {
                collected.filter {
                    roleOf(it, height).equals(roleFilter.trim(), ignoreCase = true)
                }
            }
            val label = appLabel(service, packageName)
            val array = JSONArray()
            nodes.forEachIndexed { index, node ->
                array.put(nodeJson(node, index, height))
            }
            val json = JSONObject().apply {
                put("app", label)
                put("package", packageName)
                put("screen", "${width}x${height}")
                put("nodes", array)
                put("truncated", nodes.size >= maxNodes)
            }.toString()
            val lines = nodes.mapIndexed { index, node -> nodeLine(node, index, height) }
            val visible = lines.take(60)
            val launchHint = lastLaunchedPackage?.let { expected ->
                if (expectedPackage.isNullOrBlank() &&
                    !packageName.equals(expected, ignoreCase = true) &&
                    System.currentTimeMillis() - lastLaunchedAt < 120_000L
                ) {
                    "⚠️ Недавно запускали $expected, но активно $packageName. " +
                        "Если это не то приложение, откройте $expected заново.\n"
                } else {
                    ""
                }
            }.orEmpty()
            val message = buildString {
                if (launchHint.isNotBlank()) appendLine(launchHint.trimEnd())
                appendLine("Экран ${label.ifBlank { packageName }} (${width}x${height}), узлов: ${nodes.size}")
                if (visible.isEmpty()) {
                    appendLine("(нет текстовых или интерактивных элементов)")
                } else {
                    visible.forEach { appendLine(it) }
                }
                if (lines.size > visible.size) {
                    append("… ещё ${lines.size - visible.size} элементов; уточните запрос или используйте index из данных")
                }
            }.trim()
            SnapshotResult(
                ok = true,
                message = message,
                data = mapOf(
                    "package" to packageName,
                    "app" to label,
                    "nodes" to nodes.size,
                    "truncated" to (nodes.size >= maxNodes),
                    "role_filter" to (roleFilter ?: ""),
                    "snapshot" to json
                )
            )
        }

    suspend fun click(target: String?, index: Int?, role: String? = null): ActionResult =
        withContext(Dispatchers.Main) {
            val service = serviceRef?.get()
                ?: return@withContext ActionResult(false, "Служба управления экраном выключена")
            val found = findNodeWithRetry(service, target, index, role)
                ?: return@withContext ActionResult(
                    false,
                    notFoundMessage(target, index, service)
                )
            val clickable = clickableAncestor(found) ?: found
            val label = describeNode(clickable)
            val rect = Rect()
            clickable.getBoundsInScreen(rect)
            val screenHeight = service.resources.displayMetrics.heightPixels
            if (UiNavigationGuard.shouldBlockHeaderClick(
                    targetLabel = label,
                    nodeTop = rect.top,
                    screenHeight = screenHeight,
                    hasBottomEditable = hasBottomEditable(service, screenHeight),
                    role = roleOf(clickable, screenHeight)
                )
            ) {
                return@withContext ActionResult(
                    false,
                    "Похоже, это заголовок уже открытого чата: клик по нему откроет профиль. " +
                        "Чат уже открыт — используйте type без target или element_id поля ввода."
                )
            }
            if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return@withContext ActionResult(true, "Нажал: $label")
            }
            if (rect.width() <= 0 || rect.height() <= 0) {
                return@withContext ActionResult(false, "Элемент найден, но не поддерживает нажатие: $label")
            }
            val ok = dispatchTap(service, rect.exactCenterX(), rect.exactCenterY())
            ActionResult(
                ok,
                if (ok) "Нажал по координатам: $label" else "Не удалось нажать: $label"
            )
        }

    suspend fun type(
        target: String?,
        text: String,
        index: Int?,
        submit: Boolean,
        role: String? = null
    ): ActionResult = withContext(Dispatchers.Main) {
        val service = serviceRef?.get()
            ?: return@withContext ActionResult(false, "Служба управления экраном выключена")
        val found = editableNodeWithRetry(service, target, index, role)
            ?: return@withContext ActionResult(
                false,
                notFoundMessage(target, index, service)
            )
        if (found.isPassword) {
            return@withContext ActionResult(
                false,
                "Поле помечено как пароль. Ввод паролей через агента запрещён."
            )
        }
        found.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val arguments = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                text
            )
        }
        val ok = found.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        if (!ok) {
            return@withContext ActionResult(false, "Не удалось ввести текст в поле")
        }
        if (submit) {
            val submitted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                found.performAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                )
            } else {
                false
            }
            return@withContext ActionResult(
                true,
                if (submitted) "Текст введён и отправлен" else "Текст введён (кнопка отправки не нажата)"
            )
        }
        ActionResult(true, "Текст введён: ${describeNode(found)}")
    }

    suspend fun scroll(direction: String, target: String?): ActionResult =
        withContext(Dispatchers.Main) {
            val service = serviceRef?.get()
                ?: return@withContext ActionResult(false, "Служба управления экраном выключена")
            val root = activeRoot(service)
                ?: return@withContext ActionResult(false, "Активное окно недоступно")
            val scrollable = if (target.isNullOrBlank()) {
                findScrollable(root)
            } else {
                findNode(root, target, null)?.let { findScrollable(it) ?: scrollableAncestor(it) }
            }
            val backward = direction.lowercase() in setOf("up", "left", "вверх", "влево")
            val action = if (backward) {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            if (scrollable?.performAction(action) == true) {
                return@withContext ActionResult(true, "Прокрутил ${if (backward) "назад" else "вперёд"}")
            }
            val width = service.resources.displayMetrics.widthPixels.toFloat()
            val height = service.resources.displayMetrics.heightPixels.toFloat()
            val (x1, y1, x2, y2) = when (direction.lowercase()) {
                "up", "вверх" -> listOf(width / 2, height * 0.3f, width / 2, height * 0.75f)
                "left", "влево" -> listOf(width * 0.3f, height / 2, width * 0.75f, height / 2)
                "right", "вправо" -> listOf(width * 0.75f, height / 2, width * 0.3f, height / 2)
                else -> listOf(width / 2, height * 0.75f, width / 2, height * 0.3f)
            }
            val ok = dispatchSwipe(service, x1, y1, x2, y2, 320)
            ActionResult(ok, if (ok) "Прокрутил жестом" else "Прокрутка недоступна")
        }

    suspend fun tap(x: Float, y: Float): ActionResult = withContext(Dispatchers.Main) {
        val service = serviceRef?.get()
            ?: return@withContext ActionResult(false, "Служба управления экраном выключена")
        val width = service.resources.displayMetrics.widthPixels.toFloat()
        val height = service.resources.displayMetrics.heightPixels.toFloat()
        val px = if (x in 0f..1f) x * width else x
        val py = if (y in 0f..1f) y * height else y
        if (px !in 0f..width || py !in 0f..height) {
            return@withContext ActionResult(false, "Координаты вне экрана")
        }
        val ok = dispatchTap(service, px, py)
        ActionResult(ok, if (ok) "Нажал (${px.toInt()}, ${py.toInt()})" else "Не удалось нажать")
    }

    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long
    ): ActionResult = withContext(Dispatchers.Main) {
        val service = serviceRef?.get()
            ?: return@withContext ActionResult(false, "Служба управления экраном выключена")
        val width = service.resources.displayMetrics.widthPixels.toFloat()
        val height = service.resources.displayMetrics.heightPixels.toFloat()
        val px1 = if (x1 in 0f..1f) x1 * width else x1
        val py1 = if (y1 in 0f..1f) y1 * height else y1
        val px2 = if (x2 in 0f..1f) x2 * width else x2
        val py2 = if (y2 in 0f..1f) y2 * height else y2
        if (px1 !in 0f..width || py1 !in 0f..height || px2 !in 0f..width || py2 !in 0f..height) {
            return@withContext ActionResult(false, "Координаты вне экрана")
        }
        val ok = dispatchSwipe(service, px1, py1, px2, py2, durationMs)
        ActionResult(ok, if (ok) "Свайп выполнен" else "Не удалось выполнить свайп")
    }

    suspend fun global(action: String): ActionResult = withContext(Dispatchers.Main) {
        val service = serviceRef?.get()
            ?: return@withContext ActionResult(false, "Служба управления экраном выключена")
        val globalAction = when (action.lowercase()) {
            "back", "назад" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home", "домой" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents", "недавние" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications", "уведомления" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "шторка" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            else -> return@withContext ActionResult(false, "Неизвестное действие: $action")
        }
        val ok = service.performGlobalAction(globalAction)
        ActionResult(ok, if (ok) "Выполнено: $action" else "Система отклонила действие: $action")
    }

    suspend fun waitFor(target: String, timeoutMs: Long): ActionResult {
        if (target.isBlank()) return ActionResult(false, "Не указан текст для ожидания")
        val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(500L, 60_000L)
        while (System.currentTimeMillis() < deadline) {
            val found = withContext(Dispatchers.Main) {
                val service = serviceRef?.get() ?: return@withContext false
                val root = activeRoot(service) ?: return@withContext false
                findNode(root, target, null) != null
            }
            if (found) return ActionResult(true, "Появилось: $target")
            delay(400)
        }
        return ActionResult(false, "Не дождался: $target")
    }

    suspend fun screenshot(context: Context): ScreenshotResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ScreenshotResult(false, "Скриншот экрана требует Android 11 или новее")
        }
        return withContext(Dispatchers.Main) {
            val service = serviceRef?.get()
                ?: return@withContext ScreenshotResult(false, "Служба управления экраном выключена")
            takeScreenshot(service, context)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun takeScreenshot(
        service: AccessibilityService,
        context: Context
    ): ScreenshotResult = suspendCancellableCoroutine { continuation ->
        service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            service.mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    try {
                        val hardware = screenshot.hardwareBuffer
                        val bitmap = Bitmap.wrapHardwareBuffer(hardware, screenshot.colorSpace)
                        val copy = bitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        hardware.close()
                        if (copy == null) {
                            if (continuation.isActive) {
                                continuation.resume(
                                    ScreenshotResult(false, "Не удалось декодировать скриншот")
                                )
                            }
                            return
                        }
                        val dir = File(
                            context.getExternalFilesDir(null) ?: context.filesDir,
                            "workspace/screenshots"
                        ).apply { mkdirs() }
                        val file = File(dir, "ui-${System.currentTimeMillis()}.png")
                        FileOutputStream(file).use { stream ->
                            copy.compress(Bitmap.CompressFormat.PNG, 100, stream)
                        }
                        val width = copy.width
                        val height = copy.height
                        copy.recycle()
                        if (continuation.isActive) {
                            continuation.resume(
                                ScreenshotResult(
                                    true,
                                    "Скриншот сохранён: ${file.absolutePath}",
                                    mapOf(
                                        "path" to file.absolutePath,
                                        "width" to width,
                                        "height" to height
                                    )
                                )
                            )
                        }
                    } catch (e: Exception) {
                        if (continuation.isActive) {
                            continuation.resume(
                                ScreenshotResult(false, "Ошибка скриншота: ${e.message}")
                            )
                        }
                    }
                }

                override fun onFailure(errorCode: Int) {
                    if (continuation.isActive) {
                        continuation.resume(
                            ScreenshotResult(false, "Система не отдала скриншот (код $errorCode)")
                        )
                    }
                }
            }
        )
    }

    private fun <T> withService(block: (DeviceUiService, AccessibilityNodeInfo?) -> T): T? {
        val service = serviceRef?.get() ?: return null
        val root = activeRoot(service)
        return block(service, root)
    }

    private fun activeRoot(service: AccessibilityService): AccessibilityNodeInfo? {
        service.rootInActiveWindow?.let { return it }
        return try {
            service.windows.firstOrNull { it.isActive }?.root
        } catch (_: Exception) {
            null
        }
    }

    private fun collectRelevantNodes(
        root: AccessibilityNodeInfo,
        maxNodes: Int
    ): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        val maxVisited = maxNodes * 12
        while (queue.isNotEmpty() && result.size < maxNodes && visited < maxVisited) {
            val (node, depth) = queue.removeFirst()
            visited++
            if (!node.isVisibleToUser) continue
            if (isRelevant(node)) result.add(node)
            if (depth >= 30) continue
            for (i in 0 until node.childCount) {
                val child = try {
                    node.getChild(i)
                } catch (_: Exception) {
                    null
                }
                if (child != null) queue.add(child to depth + 1)
            }
        }
        return result
    }

    private fun isRelevant(node: AccessibilityNodeInfo): Boolean {
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = hintText(node)
        return text.isNotEmpty() || desc.isNotEmpty() || hint.isNotEmpty() ||
            node.isClickable || node.isEditable || node.isScrollable ||
            node.isCheckable || node.isPassword || node.isFocused
    }

    private fun hintText(node: AccessibilityNodeInfo): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.trim().orEmpty()
        } else {
            ""
        }

    private fun roleOf(node: AccessibilityNodeInfo, screenHeight: Int): String =
        UiRoleClassifier.classify(nodeFacts(node, screenHeight))

    private fun nodeFacts(node: AccessibilityNodeInfo, screenHeight: Int): UiNodeFacts {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val viewId = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        return UiNodeFacts(
            className = node.className?.toString()?.substringAfterLast('.').orEmpty(),
            parentClass = node.parent?.className?.toString()?.substringAfterLast('.').orEmpty(),
            text = node.text?.toString()?.trim().orEmpty(),
            description = node.contentDescription?.toString()?.trim().orEmpty(),
            hint = hintText(node),
            viewId = viewId,
            clickable = node.isClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            checkable = node.isCheckable,
            enabled = node.isEnabled,
            top = rect.top,
            height = rect.height(),
            screenHeight = screenHeight
        )
    }

    private fun nodeLine(node: AccessibilityNodeInfo, index: Int, screenHeight: Int): String {
        val role = roleOf(node, screenHeight)
        val rawText = if (node.isPassword) {
            "••••••••"
        } else {
            node.text?.toString()?.trim().orEmpty()
        }
        val text = rawText.take(90)
        val desc = node.contentDescription?.toString()?.trim().orEmpty().take(70)
        val hint = hintText(node).take(60)
        val label = listOf(text, desc, hint)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" / ")
            .ifBlank { "—" }
        val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        val cls = node.className?.toString()?.substringAfterLast('.').orEmpty().ifBlank { "View" }
        val flags = buildList {
            if (node.isClickable) add("click")
            if (node.isEditable) add("edit")
            if (node.isScrollable) add("scroll")
            if (node.isPassword) add("password")
            if (!node.isEnabled) add("disabled")
        }.joinToString(",")
        return buildString {
            append("[$index] $role $cls")
            if (id.isNotBlank()) append("#$id")
            append(": $label")
            if (flags.isNotBlank()) append(" ($flags)")
        }
    }

    private fun nodeJson(
        node: AccessibilityNodeInfo,
        index: Int,
        screenHeight: Int
    ): JSONObject {
        val text = when {
            node.isPassword -> "••••••••"
            else -> node.text?.toString()?.trim().orEmpty().take(160)
        }
        val desc = node.contentDescription?.toString()?.trim().orEmpty().take(100)
        val hint = hintText(node).take(100)
        val rect = Rect().also { node.getBoundsInScreen(it) }
        return JSONObject().apply {
            put("i", index)
            if (text.isNotEmpty()) put("text", text)
            if (desc.isNotEmpty()) put("desc", desc)
            if (hint.isNotEmpty()) put("hint", hint)
            put("role", roleOf(node, screenHeight))
            put("class", node.className?.toString()?.substringAfterLast('.') ?: "")
            node.viewIdResourceName?.substringAfterLast('/')?.let {
                if (it.isNotBlank()) put("id", it)
            }
            put("bounds", "${rect.left},${rect.top},${rect.right},${rect.bottom}")
            if (node.isClickable) put("clickable", true)
            if (node.isEditable) put("editable", true)
            if (node.isScrollable) put("scrollable", true)
            if (node.isCheckable) put("checkable", true)
            if (node.isChecked) put("checked", true)
            if (node.isPassword) put("password", true)
            if (node.isFocused) put("focused", true)
            if (!node.isEnabled) put("enabled", false)
        }
    }

    private suspend fun findNodeWithRetry(
        service: AccessibilityService,
        target: String?,
        index: Int?,
        role: String? = null
    ): AccessibilityNodeInfo? {
        val screenHeight = service.resources.displayMetrics.heightPixels
        var found: AccessibilityNodeInfo? = null
        var attempt = 0
        while (found == null && attempt < 3) {
            val root = activeRoot(service) ?: break
            found = findNode(root, target, index, role, screenHeight)
            if (found == null) {
                delay(400)
                attempt++
            }
        }
        return found
    }

    private suspend fun editableNodeWithRetry(
        service: AccessibilityService,
        target: String?,
        index: Int?,
        role: String? = null
    ): AccessibilityNodeInfo? {
        val screenHeight = service.resources.displayMetrics.heightPixels
        var found: AccessibilityNodeInfo? = null
        var attempt = 0
        while (found == null && attempt < 3) {
            val root = activeRoot(service) ?: break
            found = editableNode(root, target, index, role, screenHeight)
            if (found == null) {
                delay(400)
                attempt++
            }
        }
        return found
    }

    private fun findNode(
        root: AccessibilityNodeInfo,
        target: String?,
        index: Int?,
        role: String? = null,
        screenHeight: Int = 0
    ): AccessibilityNodeInfo? {
        val allNodes = collectRelevantNodes(root, DEFAULT_MAX_NODES * 2)
        if (index != null) {
            return allNodes.getOrNull(index)
        }
        val nodes = if (role.isNullOrBlank()) {
            allNodes
        } else {
            allNodes.filter {
                roleOf(it, screenHeight).equals(role.trim(), ignoreCase = true)
            }
        }
        val query = UiTextMatcher.normalize(target.orEmpty())
        if (query.isBlank()) {
            return if (role.isNullOrBlank()) null else nodes.firstOrNull()
        }
        nodes.firstOrNull { matches(it, query, exact = true) }?.let { return it }
        nodes.firstOrNull { matches(it, query, exact = false) }?.let { return it }
        val tokens = UiTextMatcher.tokens(query)
        if (tokens.size > 1) {
            nodes.firstOrNull { node ->
                UiTextMatcher.allTokensIn(nodeValues(node), query)
            }?.let { return it }
            findInClickableSubtree(nodes, tokens)?.let { return it }
        }
        return null
    }

    private fun findInClickableSubtree(
        nodes: List<AccessibilityNodeInfo>,
        tokens: List<String>
    ): AccessibilityNodeInfo? {
        for (node in nodes) {
            if (!node.isClickable) continue
            val text = subtreeText(node)
            if (text.isNotBlank() && tokens.all { text.contains(it) }) return node
        }
        return null
    }

    private fun subtreeText(node: AccessibilityNodeInfo): String {
        val builder = StringBuilder()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(node)
        var visited = 0
        while (queue.isNotEmpty() && visited < 40) {
            val current = queue.removeFirst()
            visited++
            current.text?.toString()?.let { builder.append(' ').append(it) }
            current.contentDescription?.toString()?.let { builder.append(' ').append(it) }
            for (i in 0 until current.childCount) {
                current.getChild(i)?.let { queue.add(it) }
            }
        }
        return UiTextMatcher.normalize(builder.toString())
    }

    private fun editableNode(
        root: AccessibilityNodeInfo,
        target: String?,
        index: Int?,
        role: String? = null,
        screenHeight: Int = 0
    ): AccessibilityNodeInfo? {
        val direct = findNode(root, target, index, role, screenHeight)
        if (direct != null) {
            if (direct.isEditable) return direct
            findEditableDescendant(direct)?.let { return it }
            editableAncestor(direct)?.let { return it }
        }
        if (!target.isNullOrBlank() || index != null) return null
        val nodes = collectRelevantNodes(root, DEFAULT_MAX_NODES * 2)
        if (!role.isNullOrBlank()) {
            return nodes.firstOrNull {
                roleOf(it, screenHeight).equals(role.trim(), ignoreCase = true) && it.isEditable
            }
        }
        return nodes.firstOrNull { it.isEditable }
    }

    private fun findEditableDescendant(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(node)
        var visited = 0
        while (queue.isNotEmpty() && visited < 200) {
            val current = queue.removeFirst()
            visited++
            if (current.isEditable) return current
            for (i in 0 until current.childCount) {
                current.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun editableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 8) {
            if (current.isEditable) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 8) {
            if (current.isClickable) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun scrollableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 8) {
            if (current.isScrollable) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable) return node
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(node)
        var visited = 0
        while (queue.isNotEmpty() && visited < 300) {
            val current = queue.removeFirst()
            visited++
            if (current.isScrollable) return current
            for (i in 0 until current.childCount) {
                current.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun nodeValues(node: AccessibilityNodeInfo): List<String> = buildList {
        node.text?.toString()?.let { add(it) }
        node.contentDescription?.toString()?.let { add(it) }
        hintText(node).takeIf { it.isNotBlank() }?.let { add(it) }
        node.viewIdResourceName?.substringAfterLast('/')?.let { add(it) }
        node.className?.toString()?.substringAfterLast('.')?.let { add(it) }
    }

    private fun matches(node: AccessibilityNodeInfo, query: String, exact: Boolean): Boolean =
        UiTextMatcher.matches(nodeValues(node), query, exact)

    private fun describeNode(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = hintText(node)
        val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
        return listOf(text, desc, hint, id, cls).firstOrNull { it.isNotBlank() } ?: "элемент"
    }

    private fun notFoundMessage(
        target: String?,
        index: Int?,
        service: AccessibilityService
    ): String {
        val active = appLabel(service, activeRoot(service)?.packageName?.toString().orEmpty())
        val activePackage = activeRoot(service)?.packageName?.toString().orEmpty()
        val activeText = if (activePackage.isBlank()) {
            "Активное окно недоступно."
        } else {
            "Активное окно: ${active.ifBlank { activePackage }} ($activePackage)."
        }
        val hints = candidateHints(service, target)
        val hintText = if (hints.isNotBlank()) "\n$hints" else ""
        return if (index != null) {
            "Элемент с индексом $index не найден. $activeText " +
                "Сделайте новый snapshot; если это не целевое приложение — откройте его. $hintText"
        } else {
            "Элемент «${target.orEmpty()}» не найден. $activeText " +
                "Сделайте новый snapshot; если список длинный — используйте поиск или прокрутку. $hintText"
        }
    }

    private fun hasBottomEditable(
        service: AccessibilityService,
        screenHeight: Int
    ): Boolean {
        val root = activeRoot(service) ?: return false
        val threshold = screenHeight * 0.55f
        return collectRelevantNodes(root, 200).any { node ->
            if (!node.isEditable) return@any false
            val rect = Rect()
            node.getBoundsInScreen(rect)
            rect.exactCenterY() > threshold
        }
    }

    private fun candidateHints(service: AccessibilityService, target: String?): String {
        val root = activeRoot(service) ?: return ""
        val nodes = collectRelevantNodes(root, 160)
        if (nodes.isEmpty()) return ""
        val screenHeight = service.resources.displayMetrics.heightPixels
        val tokens = UiTextMatcher.tokens(target.orEmpty())
        val hints = mutableListOf<AccessibilityNodeInfo>()

        // Поля ввода важнее всего: в мессенджере это поле сообщения.
        nodes.filter {
            it.isEditable || roleOf(it, screenHeight) == UiRole.TEXT_INPUT
        }.take(4).forEach { hints.add(it) }

        // Кнопка отправки — второй по важности элемент.
        nodes.filter { roleOf(it, screenHeight) == UiRole.SEND_BUTTON }
            .take(2)
            .forEach { hints.add(it) }

        nodes.filter { node ->
            if (!node.isClickable) return@filter false
            val values = nodeValues(node).map { UiTextMatcher.normalize(it) }
            values.any { value ->
                tokens.any { token -> token.length >= 3 && value.contains(token) } ||
                    value.contains("send") || value.contains("отправ") ||
                    value.contains("сообщ") || value.contains("message") ||
                    value.contains("reply") || value.contains("ответ") ||
                    value.contains("chat") || value.contains("чат") ||
                    value.contains("написать")
            }
        }.take(6).forEach { hints.add(it) }

        if (hints.isEmpty()) {
            nodes.filter { it.isClickable }.take(6).forEach { hints.add(it) }
        }
        if (hints.isEmpty()) return ""

        val unique = hints.distinctBy { System.identityHashCode(it) }.take(8)
        return buildString {
            appendLine("Похожие элементы (можно использовать как target/index):")
            unique.forEach { node ->
                val index = nodes.indexOfFirst { it === node }
                appendLine(
                    if (index >= 0) nodeLine(node, index, screenHeight)
                    else nodeLine(node, 0, screenHeight)
                )
            }
        }.trimEnd()
    }

    private fun appLabel(service: AccessibilityService, packageName: String): String = try {
        if (packageName.isBlank()) {
            ""
        } else {
            val info = service.packageManager.getApplicationInfo(packageName, 0)
            service.packageManager.getApplicationLabel(info).toString()
        }
    } catch (_: Exception) {
        packageName
    }

    private suspend fun dispatchTap(
        service: AccessibilityService,
        x: Float,
        y: Float
    ): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(service, gesture)
    }

    private suspend fun dispatchSwipe(
        service: AccessibilityService,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long
    ): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0,
                    durationMs.coerceIn(80L, 2_000L)
                )
            )
            .build()
        return dispatchGesture(service, gesture)
    }

    private suspend fun dispatchGesture(
        service: AccessibilityService,
        gesture: GestureDescription
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val accepted = try {
            service.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                },
                null
            )
        } catch (_: Exception) {
            false
        }
        if (!accepted && continuation.isActive) continuation.resume(false)
    }
}
