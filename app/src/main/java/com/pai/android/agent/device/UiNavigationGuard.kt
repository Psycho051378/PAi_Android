package com.pai.android.agent.device

/**
 * Защита от случайного открытия профиля в уже открытом чате.
 *
 * В Telegram/WhatsApp заголовок чата кликабелен и ведёт в профиль. Если внизу
 * экрана уже есть поле ввода сообщения, клик по верхнему заголовку почти
 * наверняка ошибочен: агент хотел писать, а не открывать профиль.
 */
object UiNavigationGuard {

    private val ALLOWED_TOP_ACTIONS = setOf(
        "назад", "back", "меню", "menu", "поиск", "search", "отправить", "send",
        "видео", "video", "звонок", "call", "звук", "sound", "камера", "camera",
        "прикрепить", "attach", "чат", "chat", "закрыть", "close", "ещё", "more",
        "дополнительные параметры", "settings", "настройки", "информация", "info"
    )

    fun shouldBlockHeaderClick(
        targetLabel: String,
        nodeTop: Int,
        screenHeight: Int,
        hasBottomEditable: Boolean,
        role: String = ""
    ): Boolean {
        if (!hasBottomEditable || screenHeight <= 0) return false
        val isHeader = role == UiRole.HEADER || nodeTop <= screenHeight * 0.22f
        if (!isHeader) return false
        val label = targetLabel.lowercase().trim()
        if (label.isBlank()) return false
        return ALLOWED_TOP_ACTIONS.none { allowed ->
            label == allowed || label.contains(allowed)
        }
    }
}
