package com.pai.android.agent.device

import org.junit.Assert.assertEquals
import org.junit.Test

class UiRoleClassifierTest {

    private fun facts(
        className: String = "android.widget.TextView",
        parentClass: String = "android.widget.FrameLayout",
        text: String = "",
        description: String = "",
        hint: String = "",
        viewId: String = "",
        clickable: Boolean = false,
        editable: Boolean = false,
        checkable: Boolean = false,
        scrollable: Boolean = false,
        top: Int = 900,
        height: Int = 100,
        screenHeight: Int = 2100
    ) = UiNodeFacts(
        className = className,
        parentClass = parentClass,
        text = text,
        description = description,
        hint = hint,
        viewId = viewId,
        clickable = clickable,
        editable = editable,
        checkable = checkable,
        scrollable = scrollable,
        top = top,
        height = height,
        screenHeight = screenHeight
    )

    @Test
    fun classifiesMessageInputByEditableFlagAndHint() {
        assertEquals(
            UiRole.TEXT_INPUT,
            UiRoleClassifier.classify(
                facts(className = "android.widget.EditText", hint = "Сообщение", editable = true)
            )
        )
        assertEquals(
            UiRole.TEXT_INPUT,
            UiRoleClassifier.classify(
                facts(className = "android.widget.EditText", description = "Message", editable = true)
            )
        )
    }

    @Test
    fun classifiesSendButtonByDescription() {
        assertEquals(
            UiRole.SEND_BUTTON,
            UiRoleClassifier.classify(
                facts(
                    className = "android.widget.ImageButton",
                    description = "Отправить",
                    clickable = true
                )
            )
        )
    }

    @Test
    fun classifiesContactHeaderAtTop() {
        assertEquals(
            UiRole.HEADER,
            UiRoleClassifier.classify(
                facts(
                    className = "android.widget.TextView",
                    text = "Марина Вишнякова",
                    clickable = true,
                    top = 100
                )
            )
        )
    }

    @Test
    fun classifiesRecyclerRowAsListItemBeforeHeader() {
        assertEquals(
            UiRole.LIST_ITEM,
            UiRoleClassifier.classify(
                facts(
                    className = "android.widget.FrameLayout",
                    parentClass = "androidx.recyclerview.widget.RecyclerView",
                    text = "Марина Вишнякова",
                    clickable = true,
                    top = 100
                )
            )
        )
    }

    @Test
    fun classifiesDialogCheckboxAndPlainText() {
        assertEquals(
            UiRole.DIALOG,
            UiRoleClassifier.classify(facts(className = "android.app.AlertDialog"))
        )
        assertEquals(
            UiRole.CHECKBOX,
            UiRoleClassifier.classify(facts(checkable = true))
        )
        assertEquals(
            UiRole.TEXT,
            UiRoleClassifier.classify(facts(text = "Просто текст"))
        )
    }
}
