package com.pai.android.agent.device

/**
 * Универсальные роли элементов Accessibility-дерева.
 *
 * Роли не зависят от приложения и пакета: они описывают назначение элемента
 * (поле ввода, кнопка отправки, заголовок, строка списка), чтобы планировщик
 * мог действовать по роли, а не угадывать английские/русские подписи.
 */
object UiRole {
    const val TEXT_INPUT = "text_input"
    const val SEND_BUTTON = "send_button"
    const val HEADER = "header"
    const val LIST_ITEM = "list_item"
    const val DIALOG = "dialog"
    const val BUTTON = "button"
    const val ICON = "icon"
    const val CHECKBOX = "checkbox"
    const val TAB = "tab"
    const val SCROLL = "scroll"
    const val TEXT = "text"
    const val OTHER = "other"

    val all = listOf(
        TEXT_INPUT, SEND_BUTTON, HEADER, LIST_ITEM, DIALOG,
        BUTTON, ICON, CHECKBOX, TAB, SCROLL, TEXT, OTHER
    )
}

data class UiNodeFacts(
    val className: String = "",
    val parentClass: String = "",
    val text: String = "",
    val description: String = "",
    val hint: String = "",
    val viewId: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val enabled: Boolean = true,
    val top: Int = 0,
    val height: Int = 0,
    val screenHeight: Int = 0
)

object UiRoleClassifier {

    fun classify(facts: UiNodeFacts): String {
        val className = facts.className.lowercase()
        val parentClass = facts.parentClass.lowercase()
        val label = listOf(facts.text, facts.description, facts.hint, facts.viewId)
            .joinToString(" ")
            .lowercase()

        if (facts.editable ||
            className.contains("edittext") ||
            className.contains("textfield") ||
            className.contains("autocompletetextview") ||
            className.contains("searchview") ||
            label.contains("сообщение") ||
            label.contains("введите") ||
            label.contains("написать") ||
            label.contains("message") ||
            label.contains("search")
        ) {
            return UiRole.TEXT_INPUT
        }
        if (facts.clickable && (
                label.contains("send") || label.contains("отправ") ||
                    label.contains("submit")
                )
        ) {
            return UiRole.SEND_BUTTON
        }
        if (facts.checkable) return UiRole.CHECKBOX
        if (className.contains("tab") || label.contains("tab")) return UiRole.TAB
        if (className.contains("dialog") || className.contains("alertdialog")) {
            return UiRole.DIALOG
        }
        if (parentClass.contains("recyclerview") ||
            parentClass.contains("listview") ||
            parentClass.contains("adapterview") ||
            parentClass.contains("gridview")
        ) {
            return UiRole.LIST_ITEM
        }
        val isTop = facts.screenHeight > 0 && facts.top <= facts.screenHeight * 0.22f
        if (isTop && (facts.clickable || facts.text.isNotBlank() || facts.description.isNotBlank())) {
            return UiRole.HEADER
        }
        if (facts.clickable) {
            return when {
                className.contains("button") -> UiRole.BUTTON
                className.contains("image") && facts.description.isNotBlank() -> UiRole.ICON
                else -> UiRole.BUTTON
            }
        }
        if (className.contains("image") && facts.description.isNotBlank()) return UiRole.ICON
        if (facts.scrollable) return UiRole.SCROLL
        if (facts.text.isNotBlank() || facts.description.isNotBlank()) return UiRole.TEXT
        return UiRole.OTHER
    }
}
