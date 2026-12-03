package com.pai.android.agent.skills

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.pai.android.agent.SkillResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContactsSkillInstrumentedTest {

    private lateinit var context: Context
    private lateinit var skill: ContactsSkill

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.READ_CONTACTS
            )
        }
        runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.WRITE_CONTACTS
            )
        }
        assumeTrue(
            "READ_CONTACTS/WRITE_CONTACTS are required for the contact CRUD test",
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) ==
                PackageManager.PERMISSION_GRANTED
        )
        skill = ContactsSkill(context, ContactResolver(context))
    }

    @Test
    fun createsUpdatesFindsAndDeletesContact() = runBlocking {
        val name = "PAI Test ${System.currentTimeMillis()}"
        var contactId: Long? = null
        try {
            val created = skill.execute(
                mapOf(
                    "command" to "contacts_add",
                    "name" to name,
                    "phone" to "+79990001122",
                    "email" to "pai-test@example.com"
                )
            )
            assertTrue("create failed: $created", created is SkillResult.Success)
            contactId = ((created as SkillResult.Success).data?.get("contact_id") as? Number)?.toLong()
            assertTrue("contact id missing", contactId != null && contactId!! > 0)

            val found = skill.execute(mapOf("command" to "contacts_search", "query" to name))
            assertTrue("search failed: $found", found is SkillResult.Success)
            assertTrue((found as SkillResult.Success).message.contains(name))

            val updated = skill.execute(
                mapOf(
                    "command" to "contacts_update",
                    "contact_name" to name,
                    "new_name" to "$name Updated",
                    "new_phone" to "+79990003344"
                )
            )
            assertTrue("update failed: $updated", updated is SkillResult.Success)

            val foundUpdated = skill.execute(
                mapOf("command" to "contacts_search", "query" to "$name Updated")
            )
            assertTrue("updated search failed: $foundUpdated", foundUpdated is SkillResult.Success)
            assertTrue((foundUpdated as SkillResult.Success).message.contains("+79990003344"))

            val deleted = skill.execute(
                mapOf("command" to "contacts_delete", "contact_name" to "$name Updated")
            )
            assertTrue("delete failed: $deleted", deleted is SkillResult.Success)
            contactId = null
        } finally {
            contactId?.let {
                runCatching {
                    skill.execute(
                        mapOf("command" to "contacts_delete", "contact_id" to it.toString())
                    )
                }
            }
        }
    }
}
