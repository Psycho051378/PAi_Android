package com.pai.android.agent.skills

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import androidx.core.content.ContextCompat
import com.pai.android.agent.Intent
import com.pai.android.agent.ResponseType
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContactsSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val resolver: ContactResolver
) : Skill {

    companion object {
        @Volatile var enabled: Boolean = true
    }

    override val name: String = "contacts"
    override val description: String = "Search, create, edit and delete contacts"

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        if (!enabled) return false
        if (intent == Intent.TOOL_OPERATION && params["command"]?.toString()?.startsWith("contacts_") == true) return true
        val lower = query.lowercase()
        return lower.contains("контакт") || lower.contains("телефон") || lower.contains("номер") ||
            lower.contains("звони") || lower.contains("найди") && (lower.contains("мам") || lower.contains("пап") || lower.contains("жен") || lower.contains("муж"))
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val command = (params["command"] ?: params["action"] ?: "contacts_search")
            .toString().lowercase()
        return when {
            command.startsWith("contacts_search") || command.startsWith("contacts_list") -> searchContacts(params)
            command.startsWith("contacts_add") || command.startsWith("contacts_create") -> createContact(params)
            command.startsWith("contacts_update") || command.startsWith("contacts_edit") -> updateContact(params)
            command.startsWith("contacts_delete") || command.startsWith("contacts_remove") -> deleteContact(params)
            command.startsWith("contacts_add_form") -> openInsertForm(params)
            else -> SkillResult.Error(message = "Unknown contacts command: $command")
        }
    }

    private fun searchContacts(params: Map<String, Any>): SkillResult {
        val query = stringParam(params, "query", "q", "name") ?: ""
        val limit = (params["limit"]?.toString()?.toIntOrNull() ?: 10).coerceIn(1, 30)

        val found = resolver.search(query, limit)
        if (found.permissionDenied) {
            return SkillResult.Error(
                message = "Нет доступа к контактам. Разрешите READ_CONTACTS в настройках приложения."
            )
        }
        found.error?.let { return SkillResult.Error(message = "Ошибка чтения контактов: $it") }

        if (found.matches.isEmpty()) {
            return SkillResult.Success(
                message = "Контакты по запросу \"$query\" не найдены.",
                responseType = ResponseType.TEXT
            )
        }

        val sb = StringBuilder()
        sb.appendLine("📇 **Контакты**${if (query.isNotBlank()) " по запросу \"$query\"" else ""}:")
        for (contact in found.matches) {
            val numbers = contact.numbers.joinToString(", ") { number ->
                "${number.number}${if (number.typeLabel.isNotBlank()) " (${number.typeLabel})" else ""}"
            }
            sb.append("• ${contact.name}")
            if (numbers.isNotBlank()) sb.append(": $numbers")
            contact.email?.takeIf { it.isNotBlank() }?.let { sb.append(" · $it") }
            sb.append(" · id=${contact.contactId}")
            sb.appendLine()
        }
        if (found.matches.size >= limit) sb.appendLine("\n... показаны первые $limit")

        return SkillResult.Success(
            message = sb.toString(),
            responseType = ResponseType.TEXT,
            data = mapOf(
                "contacts" to found.matches.map { contact ->
                    mapOf(
                        "contact_id" to contact.contactId,
                        "name" to contact.name,
                        "numbers" to contact.numbers.map { it.number },
                        "emails" to listOfNotNull(contact.email)
                    )
                }
            )
        )
    }

    private fun createContact(params: Map<String, Any>): SkillResult {
        val name = stringParam(params, "name", "display_name", "new_name")
            ?: return SkillResult.Error(message = "Укажите имя (name)")
        val phone = stringParam(params, "phone", "number", "new_phone").orEmpty().trim()
        val email = stringParam(params, "email", "new_email").orEmpty().trim()

        if (!hasWritePermission()) {
            return openInsertForm(name, phone, email, permissionMissing = true)
        }

        return try {
            val ops = ArrayList<ContentProviderOperation>()
            ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                .withValue(RawContacts.ACCOUNT_TYPE, null)
                .withValue(RawContacts.ACCOUNT_NAME, null)
                .build()
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                .withValue(StructuredName.DISPLAY_NAME, name)
                .build()
            if (phone.isNotBlank()) {
                ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                    .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                    .withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                    .withValue(Phone.NUMBER, phone)
                    .withValue(Phone.TYPE, Phone.TYPE_MOBILE)
                    .build()
            }
            if (email.isNotBlank()) {
                ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                    .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                    .withValue(Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
                    .withValue(Email.ADDRESS, email)
                    .withValue(Email.TYPE, Email.TYPE_HOME)
                    .build()
            }

            val results = context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            val rawId = results.firstOrNull()?.uri?.lastPathSegment?.toLongOrNull()
            val contactId = rawId?.let { queryContactId(it) }
            SkillResult.Success(
                message = "📇 Контакт создан: $name" +
                    if (phone.isNotBlank()) " · $phone" else "",
                responseType = ResponseType.TEXT,
                data = mapOf(
                    "contact_id" to (contactId ?: 0L),
                    "name" to name,
                    "phone" to phone,
                    "email" to email
                )
            )
        } catch (e: SecurityException) {
            openInsertForm(name, phone, email, permissionMissing = true)
        } catch (e: Exception) {
            SkillResult.Error(message = "Не удалось создать контакт: ${e.message}")
        }
    }

    private fun updateContact(params: Map<String, Any>): SkillResult {
        val target = resolveTarget(params)
        val contact = when (target) {
            is TargetResult.Found -> target.contact
            is TargetResult.Failure -> return SkillResult.Error(message = target.message)
        }
        if (!hasWritePermission()) {
            return SkillResult.Error(message = "Нет доступа WRITE_CONTACTS. Разрешите изменение контактов.")
        }

        val newName = stringParam(params, "new_name", "display_name")
        val newPhone = stringParam(params, "new_phone", "phone", "number")
        val newEmail = stringParam(params, "new_email", "email")
        if (newName.isNullOrBlank() && newPhone.isNullOrBlank() && newEmail.isNullOrBlank()) {
            return SkillResult.Error(
                message = "Укажите new_name, new_phone или new_email для изменения контакта"
            )
        }

        val rawId = queryRawContactIds(contact.contactId).firstOrNull()
            ?: return SkillResult.Error(message = "У контакта нет изменяемой записи")

        return try {
            val ops = ArrayList<ContentProviderOperation>()
            if (!newName.isNullOrBlank()) {
                val dataId = queryDataId(rawId, StructuredName.CONTENT_ITEM_TYPE)
                if (dataId != null) {
                    ops += ContentProviderOperation.newUpdate(Data.CONTENT_URI)
                        .withSelection("${Data._ID} = ?", arrayOf(dataId.toString()))
                        .withValue(StructuredName.DISPLAY_NAME, newName)
                        .build()
                } else {
                    ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                        .withValue(Data.RAW_CONTACT_ID, rawId)
                        .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                        .withValue(StructuredName.DISPLAY_NAME, newName)
                        .build()
                }
            }
            if (!newPhone.isNullOrBlank()) {
                val dataId = queryDataId(rawId, Phone.CONTENT_ITEM_TYPE)
                if (dataId != null) {
                    ops += ContentProviderOperation.newUpdate(Data.CONTENT_URI)
                        .withSelection("${Data._ID} = ?", arrayOf(dataId.toString()))
                        .withValue(Phone.NUMBER, newPhone)
                        .build()
                } else {
                    ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                        .withValue(Data.RAW_CONTACT_ID, rawId)
                        .withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                        .withValue(Phone.NUMBER, newPhone)
                        .withValue(Phone.TYPE, Phone.TYPE_MOBILE)
                        .build()
                }
            }
            if (!newEmail.isNullOrBlank()) {
                val dataId = queryDataId(rawId, Email.CONTENT_ITEM_TYPE)
                if (dataId != null) {
                    ops += ContentProviderOperation.newUpdate(Data.CONTENT_URI)
                        .withSelection("${Data._ID} = ?", arrayOf(dataId.toString()))
                        .withValue(Email.ADDRESS, newEmail)
                        .build()
                } else {
                    ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                        .withValue(Data.RAW_CONTACT_ID, rawId)
                        .withValue(Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
                        .withValue(Email.ADDRESS, newEmail)
                        .withValue(Email.TYPE, Email.TYPE_HOME)
                        .build()
                }
            }
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            SkillResult.Success(
                message = "📇 Контакт обновлён: ${newName ?: contact.name}",
                responseType = ResponseType.TEXT,
                data = mapOf("contact_id" to contact.contactId, "name" to (newName ?: contact.name))
            )
        } catch (e: SecurityException) {
            SkillResult.Error(message = "Нет доступа WRITE_CONTACTS")
        } catch (e: Exception) {
            SkillResult.Error(message = "Не удалось изменить контакт: ${e.message}")
        }
    }

    private fun deleteContact(params: Map<String, Any>): SkillResult {
        val target = resolveTarget(params)
        val contact = when (target) {
            is TargetResult.Found -> target.contact
            is TargetResult.Failure -> return SkillResult.Error(message = target.message)
        }
        if (!hasWritePermission()) {
            return SkillResult.Error(message = "Нет доступа WRITE_CONTACTS. Разрешите изменение контактов.")
        }
        return try {
            val deleted = context.contentResolver.delete(
                RawContacts.CONTENT_URI,
                "${RawContacts.CONTACT_ID} = ?",
                arrayOf(contact.contactId.toString())
            )
            if (deleted > 0) {
                SkillResult.Success(
                    message = "🗑️ Контакт удалён: ${contact.name}",
                    responseType = ResponseType.TEXT,
                    data = mapOf("contact_id" to contact.contactId)
                )
            } else {
                SkillResult.Error(message = "Контакт не найден для удаления")
            }
        } catch (e: SecurityException) {
            SkillResult.Error(message = "Нет доступа WRITE_CONTACTS")
        } catch (e: Exception) {
            SkillResult.Error(message = "Не удалось удалить контакт: ${e.message}")
        }
    }

    private sealed interface TargetResult {
        data class Found(val contact: ContactMatch) : TargetResult
        data class Failure(val message: String) : TargetResult
    }

    private fun resolveTarget(params: Map<String, Any>): TargetResult {
        val id = (params["contact_id"] as? Number)?.toLong()
            ?: params["contact_id"]?.toString()?.toLongOrNull()
        if (id != null) {
            val contact = resolver.findById(id)
                ?: return TargetResult.Failure("Контакт с id=$id не найден")
            return TargetResult.Found(contact)
        }

        val query = stringParam(params, "contact_name", "query", "old_name")
            ?: return TargetResult.Failure("Укажите contact_id или contact_name")

        val found = resolver.search(query, limit = 10)
        if (found.permissionDenied) {
            return TargetResult.Failure("Нет доступа к контактам. Разрешите READ_CONTACTS.")
        }
        found.error?.let { return TargetResult.Failure("Ошибка чтения контактов: $it") }
        if (found.matches.isEmpty()) {
            return TargetResult.Failure("Контакт «$query» не найден")
        }
        val exact = found.matches.filter { it.name.equals(query, ignoreCase = true) }
        return when {
            exact.size == 1 -> TargetResult.Found(exact.first())
            found.matches.size == 1 -> TargetResult.Found(found.matches.first())
            exact.size > 1 -> TargetResult.Failure(
                "Несколько контактов с именем «$query». Уточните через contact_id:\n" +
                    resolver.formatMatches(exact)
            )
            else -> TargetResult.Failure(
                "Найдено несколько контактов. Уточните через contact_id:\n" +
                    resolver.formatMatches(found.matches)
            )
        }
    }

    private fun openInsertForm(params: Map<String, Any>): SkillResult {
        val name = stringParam(params, "name", "display_name", "new_name") ?: ""
        return openInsertForm(
            name,
            stringParam(params, "phone", "number", "new_phone").orEmpty(),
            stringParam(params, "email", "new_email").orEmpty(),
            permissionMissing = !hasWritePermission()
        )
    }

    private fun openInsertForm(
        name: String,
        phone: String,
        email: String,
        permissionMissing: Boolean
    ): SkillResult {
        if (name.isBlank()) return SkillResult.Error(message = "Укажите имя (name)")
        val intent = android.content.Intent(android.content.Intent.ACTION_INSERT).apply {
            type = ContactsContract.Contacts.CONTENT_TYPE
            putExtra(ContactsContract.Intents.Insert.NAME, name)
            if (phone.isNotBlank()) putExtra(ContactsContract.Intents.Insert.PHONE, phone)
            if (email.isNotBlank()) putExtra(ContactsContract.Intents.Insert.EMAIL, email)
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(intent)
            val note = if (permissionMissing) {
                " (нет WRITE_CONTACTS — сохраните вручную)"
            } else ""
            SkillResult.Success(
                message = "📇 Открыта форма добавления контакта \"$name\"$note",
                responseType = ResponseType.TEXT
            )
        } catch (e: Exception) {
            SkillResult.Error(message = "Не удалось открыть форму контакта: ${e.message}")
        }
    }

    private fun stringParam(params: Map<String, Any>, vararg keys: String): String? {
        for (key in keys) {
            val value = params[key]?.toString()?.trim()
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private fun hasWritePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    private fun queryContactId(rawContactId: Long): Long? =
        context.contentResolver.query(
            RawContacts.CONTENT_URI,
            arrayOf(RawContacts.CONTACT_ID),
            "${RawContacts._ID} = ?",
            arrayOf(rawContactId.toString()),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }

    private fun queryRawContactIds(contactId: Long): List<Long> {
        val ids = mutableListOf<Long>()
        context.contentResolver.query(
            RawContacts.CONTENT_URI,
            arrayOf(RawContacts._ID),
            "${RawContacts.CONTACT_ID} = ? AND ${RawContacts.DELETED} = 0",
            arrayOf(contactId.toString()),
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) ids.add(cursor.getLong(0))
        }
        return ids
    }

    private fun queryDataId(rawContactId: Long, mimeType: String): Long? =
        context.contentResolver.query(
            Data.CONTENT_URI,
            arrayOf(Data._ID),
            "${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?",
            arrayOf(rawContactId.toString(), mimeType),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
}
