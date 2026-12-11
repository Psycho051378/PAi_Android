package com.pai.android.agent.runtime

import com.pai.android.agent.skills.home.HomeApprovalSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentActionPolicyTest {

    private val policy = AgentActionPolicy()

    @After
    fun resetHomeApproval() {
        HomeApprovalSettings.setForTest(true)
    }

    @Test
    fun `mcp server on loopback is local but lan needs approval`() {
        val local = policy.classify("mcp_server", mapOf("command" to "start"))
        assertEquals(StepEffect.LOCAL_WRITE, local.effect)
        assertFalse(local.requiresApproval)

        val lan = policy.classify(
            "mcp_server",
            mapOf("command" to "start", "bind_lan" to true)
        )
        assertEquals(StepEffect.EXTERNAL, lan.effect)
        assertTrue(lan.requiresApproval)

        val token = policy.classify("mcp_server", mapOf("command" to "token"))
        assertEquals(StepEffect.READ, token.effect)
    }

    @Test
    fun `data reads are local and writes stay local`() {
        val read = policy.classify("data", mapOf("command" to "csv_query"))
        assertEquals(StepEffect.READ, read.effect)
        assertFalse(read.requiresApproval)

        val write = policy.classify("data", mapOf("command" to "csv_write"))
        assertEquals(StepEffect.LOCAL_WRITE, write.effect)
    }

    @Test
    fun `microphone access requires approval but stopping does not`() {
        val start = policy.classify("audio", mapOf("command" to "record_start"))
        assertEquals(StepEffect.EXTERNAL, start.effect)
        assertTrue(start.requiresApproval)

        val stop = policy.classify("audio", mapOf("command" to "record_stop"))
        assertFalse(stop.requiresApproval)
    }

    @Test
    fun `file dry run is read only even for delete`() {
        val preview = policy.classify(
            "file_system",
            mapOf("command" to "delete", "path" to "a.txt", "dry_run" to true)
        )
        assertEquals(StepEffect.READ, preview.effect)
        assertFalse(preview.requiresApproval)

        val real = policy.classify(
            "file_system",
            mapOf("command" to "delete", "path" to "a.txt")
        )
        assertEquals(StepEffect.IRREVERSIBLE, real.effect)
        assertTrue(real.requiresApproval)
    }

    @Test
    fun `reading a file needs no approval`() {
        val decision = policy.classify("file_system", mapOf("command" to "read_file", "path" to "a.txt"))
        assertEquals(StepEffect.READ, decision.effect)
        assertFalse(decision.requiresApproval)
    }

    @Test
    fun `sending email requires approval`() {
        val decision = policy.classify("email", mapOf("command" to "email_send"))
        assertEquals(StepEffect.EXTERNAL, decision.effect)
        assertEquals(RiskLevel.HIGH, decision.risk)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `deep research is a read-only research action`() {
        val decision = policy.classify(
            "deep_research",
            mapOf("action" to "start", "question" to "рынок")
        )
        assertEquals(StepEffect.READ, decision.effect)
        assertFalse(decision.requiresApproval)
    }

    @Test
    fun `office document operation controls approval class`() {
        val read = policy.classify(
            "office",
            mapOf("document" to mapOf("operation" to "read", "format" to "xlsx", "path" to "a.xlsx"))
        )
        assertEquals(StepEffect.READ, read.effect)
        assertFalse(read.requiresApproval)

        val create = policy.classify(
            "office",
            mapOf("document" to mapOf("operation" to "create", "format" to "xlsx"))
        )
        assertEquals(StepEffect.LOCAL_WRITE, create.effect)
    }

    @Test
    fun `email action alias and recipient imply sending`() {
        val byAction = policy.classify("email", mapOf("action" to "email_send"))
        assertEquals(StepEffect.EXTERNAL, byAction.effect)
        assertTrue(byAction.requiresApproval)

        val byRecipient = policy.classify(
            "email",
            mapOf("to" to "user@example.com", "subject" to "Report")
        )
        assertEquals(StepEffect.EXTERNAL, byRecipient.effect)
        assertTrue(byRecipient.requiresApproval)

        val check = policy.classify("email", mapOf("action" to "email_check"))
        assertEquals(StepEffect.READ, check.effect)
        assertFalse(check.requiresApproval)
    }

    @Test
    fun `email folders and seen flags are not treated as reading`() {
        val folders = policy.classify("email", mapOf("command" to "email_folders"))
        assertEquals(StepEffect.READ, folders.effect)
        assertFalse(folders.requiresApproval)

        val markRead = policy.classify(
            "email",
            mapOf("command" to "email_mark_read", "uid" to "12")
        )
        assertEquals(StepEffect.EXTERNAL, markRead.effect)
        assertEquals(RiskLevel.MEDIUM, markRead.risk)
        assertFalse(markRead.requiresApproval)

        val digest = policy.classify("email", mapOf("command" to "email_digest"))
        assertEquals(StepEffect.READ, digest.effect)
        assertFalse(digest.requiresApproval)
    }

    @Test
    fun `email archive move and delete require approval`() {
        for (command in listOf("email_archive", "email_move", "email_delete")) {
            val decision = policy.classify(
                "email",
                mapOf("command" to command, "uid" to "12", "folder_to" to "Archive")
            )
            assertEquals(StepEffect.EXTERNAL, decision.effect)
            assertEquals(RiskLevel.HIGH, decision.risk)
            assertTrue("$command must require approval", decision.requiresApproval)
        }
    }

    @Test
    fun `python scratch list is read but run and promote need approval`() {
        val list = policy.classify("python_scratch", mapOf("command" to "list"))
        assertEquals(StepEffect.READ, list.effect)
        assertFalse(list.requiresApproval)

        val run = policy.classify(
            "python_scratch",
            mapOf("command" to "run", "id" to "x")
        )
        assertEquals(StepEffect.EXTERNAL, run.effect)
        assertTrue(run.requiresApproval)

        val promote = policy.classify(
            "python_scratch",
            mapOf("command" to "promote", "id" to "x")
        )
        assertEquals(StepEffect.IRREVERSIBLE, promote.effect)
        assertTrue(promote.requiresApproval)
    }

    @Test
    fun `deleting a file is irreversible and requires approval`() {
        val decision = policy.classify("file_system", mapOf("command" to "delete", "path" to "a.txt"))
        assertEquals(StepEffect.IRREVERSIBLE, decision.effect)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `unknown skill fails closed`() {
        val decision = policy.classify("mystery_skill", emptyMap())
        assertEquals(StepEffect.EXTERNAL, decision.effect)
        assertEquals(RiskLevel.HIGH, decision.risk)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `memory update is a local write`() {
        val decision = policy.classify(
            "memory",
            mapOf("command" to "update_fact", "category" to "personal_info", "key" to "name")
        )
        assertEquals(StepEffect.LOCAL_WRITE, decision.effect)
        assertFalse(decision.requiresApproval)
    }

    @Test
    fun `memory delete requires approval`() {
        val decision = policy.classify(
            "memory",
            mapOf("command" to "delete_fact", "category" to "personal_info", "key" to "name")
        )
        assertEquals(StepEffect.IRREVERSIBLE, decision.effect)
        assertEquals(RiskLevel.HIGH, decision.risk)
        assertTrue(decision.requiresApproval)

        // Planner может написать алиас «delete»; он тоже должен требовать подтверждения.
        val alias = policy.classify("memory", mapOf("command" to "delete"))
        assertEquals(StepEffect.IRREVERSIBLE, alias.effect)
        assertTrue(alias.requiresApproval)
    }

    @Test
    fun `home scan and status need no approval`() {
        HomeApprovalSettings.setForTest(true)
        assertFalse(policy.classify("home", mapOf("command" to "home_scan")).requiresApproval)
        assertFalse(policy.classify("home", mapOf("command" to "home_status")).requiresApproval)
    }

    @Test
    fun `home control follows the confirmation setting`() {
        HomeApprovalSettings.setForTest(true)
        assertTrue(policy.classify("home", mapOf("command" to "home_control")).requiresApproval)

        HomeApprovalSettings.setForTest(false)
        assertFalse(policy.classify("home", mapOf("command" to "home_control")).requiresApproval)
        // Удаление остаётся подтверждаемым даже при выключенном переключателе.
        assertTrue(policy.classify("home", mapOf("command" to "home_forget_device")).requiresApproval)
        // Имя и группа — локальная правка памяти, без подтверждения.
        assertFalse(policy.classify("home", mapOf("command" to "home_rename_device")).requiresApproval)
        assertFalse(policy.classify("home", mapOf("command" to "home_set_group")).requiresApproval)
        HomeApprovalSettings.setForTest(true)
    }

    @Test
    fun `app launch is read but uninstall needs approval`() {
        assertFalse(policy.classify("app_launch", mapOf("command" to "launch", "app_name" to "Chrome")).requiresApproval)
        assertFalse(policy.classify("app_launch", mapOf("command" to "list")).requiresApproval)
        val uninstall = policy.classify("app_launch", mapOf("command" to "uninstall", "app_name" to "Chrome"))
        assertEquals(StepEffect.IRREVERSIBLE, uninstall.effect)
        assertTrue(uninstall.requiresApproval)
    }

    @Test
    fun `skill forge is critical`() {
        val decision = policy.classify("skill_forge", mapOf("goal" to "do something"))
        assertEquals(StepEffect.IRREVERSIBLE, decision.effect)
        assertEquals(RiskLevel.CRITICAL, decision.risk)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `ai chat is read only`() {
        val decision = policy.classify("ai_chat", mapOf("query" to "hello"))
        assertEquals(StepEffect.READ, decision.effect)
        assertFalse(decision.requiresApproval)
    }

    @Test
    fun `call and sms require approval but dialer does not`() {
        val call = policy.classify("call", mapOf("command" to "call_call", "number" to "123"))
        assertEquals(StepEffect.EXTERNAL, call.effect)
        assertTrue(call.requiresApproval)

        val dial = policy.classify("call", mapOf("command" to "call_dial", "number" to "123"))
        assertEquals(StepEffect.READ, dial.effect)
        assertFalse(dial.requiresApproval)

        val sms = policy.classify("sms", mapOf("command" to "sms_send", "text" to "hi"))
        assertEquals(StepEffect.EXTERNAL, sms.effect)
        assertTrue(sms.requiresApproval)
    }

    @Test
    fun `contact create is local write and delete needs approval`() {
        val create = policy.classify("contacts", mapOf("command" to "contacts_add", "name" to "Test"))
        assertEquals(StepEffect.LOCAL_WRITE, create.effect)
        assertFalse(create.requiresApproval)

        val update = policy.classify(
            "contacts",
            mapOf("command" to "contacts_update", "contact_name" to "Test", "new_phone" to "123")
        )
        assertEquals(StepEffect.LOCAL_WRITE, update.effect)
        assertFalse(update.requiresApproval)

        val delete = policy.classify(
            "contacts",
            mapOf("command" to "contacts_delete", "contact_name" to "Test")
        )
        assertEquals(StepEffect.IRREVERSIBLE, delete.effect)
        assertTrue(delete.requiresApproval)
    }

    @Test
    fun `legacy agent query is not silently read only`() {
        val decision = policy.classify("agent_query", mapOf("query" to "do something"))
        assertEquals(StepEffect.EXTERNAL, decision.effect)
        assertTrue(decision.requiresApproval)
    }

    @Test
    fun `device ui reads are free but actions require approval`() {
        assertFalse(policy.classify("device_ui", mapOf("command" to "snapshot")).requiresApproval)
        assertFalse(policy.classify("device_ui", mapOf("command" to "wait")).requiresApproval)
        assertFalse(policy.classify("device_ui", mapOf("command" to "screenshot")).requiresApproval)

        val click = policy.classify("device_ui", mapOf("command" to "click", "target" to "OK"))
        assertEquals(StepEffect.EXTERNAL, click.effect)
        assertEquals(RiskLevel.HIGH, click.risk)
        assertTrue(click.requiresApproval)

        val type = policy.classify("device_ui", mapOf("command" to "type", "value" to "hi"))
        assertTrue(type.requiresApproval)
    }

    @Test
    fun `vision is a read-only image analysis`() {
        assertFalse(policy.classify("vision", mapOf("command" to "capture")).requiresApproval)
        assertFalse(policy.classify("vision", mapOf("command" to "analyze")).requiresApproval)
        assertFalse(policy.classify("vision", mapOf("command" to "screenshot")).requiresApproval)
    }

    @Test
    fun `browser reading is free but form actions require approval`() {
        assertFalse(policy.classify("browser", mapOf("command" to "open", "url" to "https://example.com")).requiresApproval)
        assertFalse(policy.classify("browser", mapOf("command" to "read")).requiresApproval)
        assertFalse(policy.classify("browser", mapOf("command" to "dom_snapshot")).requiresApproval)
        assertFalse(policy.classify("browser", mapOf("command" to "dom_read")).requiresApproval)
        assertTrue(policy.classify("browser", mapOf("command" to "click", "target" to "Buy")).requiresApproval)
        assertTrue(policy.classify("browser", mapOf("command" to "type", "value" to "hi")).requiresApproval)
        assertTrue(policy.classify("browser", mapOf("command" to "dom_click", "element_id" to "pai-1")).requiresApproval)
        assertTrue(policy.classify("browser", mapOf("command" to "dom_type", "value" to "hi")).requiresApproval)
    }

    @Test
    fun `delegate is safe only with read-only tools`() {
        assertFalse(
            policy.classify("delegate", mapOf("tasks" to listOf("a", "b"))).requiresApproval
        )
        assertFalse(
            policy.classify(
                "delegate",
                mapOf("tasks" to listOf("a"), "allowed_tools" to listOf("web_search", "web_fetch"))
            ).requiresApproval
        )
        assertTrue(
            policy.classify(
                "delegate",
                mapOf("tasks" to listOf("a"), "allowed_tools" to listOf("file_system"))
            ).requiresApproval
        )
        assertFalse(
            policy.classify(
                "delegate",
                mapOf("tasks" to listOf("a"), "allowed_skills" to listOf("web_fetch"))
            ).requiresApproval
        )
        assertTrue(
            policy.classify(
                "delegate",
                mapOf("tasks" to listOf("a"), "allowed_skills" to listOf("browser"))
            ).requiresApproval
        )
    }

    @Test
    fun `automation editing is local but running it needs approval`() {
        assertFalse(policy.classify("automation", mapOf("command" to "list")).requiresApproval)
        assertFalse(policy.classify("automation", mapOf("command" to "add")).requiresApproval)
        assertFalse(policy.classify("automation", mapOf("command" to "disable")).requiresApproval)
        assertTrue(policy.classify("automation", mapOf("command" to "run")).requiresApproval)
    }

    @Test
    fun `scheduler list is safe but mutations require approval`() {
        assertFalse(
            policy.classify("task_scheduler", mapOf("command" to "list")).requiresApproval
        )
        assertTrue(
            policy.classify("task_scheduler", mapOf("command" to "add")).requiresApproval
        )
        assertTrue(
            policy.classify("task_scheduler", mapOf("command" to "remove")).requiresApproval
        )
    }
}
