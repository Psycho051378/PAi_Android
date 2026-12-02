package com.pai.android.data.memory

import com.pai.android.data.model.Message
import com.pai.android.data.model.MessageRole
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentDialogueFormatterTest {

    @Test
    fun `previous task survives into agent context`() {
        val task = Message.createUserMessage("chat", "найди курс доллара и евро, сохрани в файл")
        val answer = Message.createAssistantMessage("chat", "```python\nprint('hello')\n```")
        val complaint = Message.createUserMessage("chat", "зачем ты мне код прислал? задача другая была")

        val text = RecentDialogueFormatter.format(
            listOf(task, answer, complaint),
            excludeMessageId = complaint.id
        )

        assertTrue(text.contains("[ПОСЛЕДНИЙ ДИАЛОГ]"))
        assertTrue(text.contains("найди курс доллара и евро"))
        assertTrue(text.contains("Ассистент:"))
        assertTrue(text.contains("Не утверждай, что задачи не было"))
        assertFalse(text.contains("зачем ты мне код прислал"))
    }

    @Test
    fun `system messages are ignored`() {
        val system = Message.createSystemMessage("chat", "system prompt")
        val user = Message.createUserMessage("chat", "привет")
        val text = RecentDialogueFormatter.format(listOf(system, user))
        assertTrue(text.contains("Пользователь: привет"))
        assertFalse(text.contains("system prompt"))
    }

    @Test
    fun `empty dialogue returns empty string`() {
        assertTrue(RecentDialogueFormatter.format(emptyList()).isEmpty())
        val onlyCurrent = Message(
            chatId = "chat",
            role = MessageRole.USER,
            content = "текущий запрос"
        )
        assertTrue(
            RecentDialogueFormatter.format(listOf(onlyCurrent), excludeMessageId = onlyCurrent.id).isEmpty()
        )
    }
}
