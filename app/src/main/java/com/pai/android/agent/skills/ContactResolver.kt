package com.pai.android.agent.skills

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class ContactNumber(
    val number: String,
    val typeCode: Int
) {
    val typeLabel: String
        get() = when (typeCode) {
            ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "моб."
            ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "дом."
            ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "раб."
            ContactsContract.CommonDataKinds.Phone.TYPE_FAX_WORK -> "факс"
            ContactsContract.CommonDataKinds.Phone.TYPE_OTHER -> "др."
            else -> ""
        }
}

data class ContactMatch(
    val contactId: Long,
    val name: String,
    val numbers: List<ContactNumber>,
    val email: String? = null
) {
    /** Для звонка/обычного SMS выбираем мобильный, иначе первый. */
    fun preferredNumber(): ContactNumber? =
        numbers.firstOrNull {
            it.typeCode == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
        } ?: numbers.firstOrNull()
}

sealed interface ContactResolution {
    data class Single(val contact: ContactMatch, val number: ContactNumber) : ContactResolution
    data class Multiple(val contacts: List<ContactMatch>) : ContactResolution
    data object None : ContactResolution
    data object PermissionDenied : ContactResolution
    data class Error(val message: String) : ContactResolution
}

data class ContactSearchResult(
    val matches: List<ContactMatch> = emptyList(),
    val permissionDenied: Boolean = false,
    val error: String? = null
)

/**
 * Локальный поиск контактов и разрешение имени в номер.
 *
 * Номер никогда не уходит в облако: при "позвони маме" LLM передаёт только
 * имя, а номер находится здесь, на устройстве.
 */
@Singleton
class ContactResolver @Inject constructor(
    @ApplicationContext private val context: Context
) {

    fun search(query: String, limit: Int = 10): ContactSearchResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return ContactSearchResult(permissionDenied = true)
        }

        val safeLimit = limit.coerceIn(1, 30)
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE
        )
        val selection = if (query.isNotBlank()) {
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR " +
                "${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
        } else null
        val args = if (query.isNotBlank()) arrayOf("%$query%", "%$query%") else null

        val grouped = LinkedHashMap<Long, ContactMatch>()
        try {
            context.contentResolver.query(
                uri,
                projection,
                selection,
                args,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val contactId = cursor.getLong(0)
                    val name = cursor.getString(1)?.trim().orEmpty()
                    val number = cursor.getString(2)?.trim().orEmpty()
                    if (name.isBlank() || number.isBlank()) continue
                    val old = grouped[contactId]
                    val entry = old ?: ContactMatch(
                        contactId = contactId,
                        name = name,
                        numbers = emptyList()
                    )
                    grouped[contactId] = entry.copy(
                        numbers = entry.numbers + ContactNumber(
                            number = number,
                            typeCode = cursor.getInt(3)
                        )
                    )
                }
            }
        } catch (e: SecurityException) {
            return ContactSearchResult(permissionDenied = true)
        } catch (e: Exception) {
            return ContactSearchResult(error = e.message)
        }

        val lower = query.trim().lowercase()
        val sorted = grouped.values.sortedWith(
            compareBy<ContactMatch> {
                when {
                    lower.isBlank() -> 1
                    it.name.equals(lower, ignoreCase = true) -> 0
                    it.name.lowercase().startsWith(lower) -> 1
                    else -> 2
                }
            }.thenBy { it.name.lowercase() }
        ).take(safeLimit).map { contact ->
            // Email не обязателен для звонка, но полезен для карточки.
            if (contact.email != null) contact else contact.copy(email = firstEmail(contact.contactId))
        }

        return ContactSearchResult(matches = sorted)
    }

    /**
     * Разрешает "мама", "Иван Петров" или номер в один конкретный номер.
     */
    fun resolve(query: String): ContactResolution {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return ContactResolution.None

        val digits = trimmed.count { it.isDigit() }
        val hasLetters = trimmed.any { it.isLetter() }
        if (!hasLetters && digits >= 3) {
            return ContactResolution.Single(
                contact = ContactMatch(contactId = 0L, name = trimmed, numbers = emptyList()),
                number = ContactNumber(trimmed, ContactsContract.CommonDataKinds.Phone.TYPE_OTHER)
            )
        }

        val result = search(trimmed, limit = 10)
        if (result.permissionDenied) return ContactResolution.PermissionDenied
        result.error?.let { return ContactResolution.Error(it) }
        if (result.matches.isEmpty()) return ContactResolution.None

        val exact = result.matches.filter { it.name.equals(trimmed, ignoreCase = true) }
        if (exact.size > 1) return ContactResolution.Multiple(exact)
        if (exact.size == 1) {
            val match = exact.first()
            val number = match.preferredNumber() ?: return ContactResolution.None
            return ContactResolution.Single(match, number)
        }

        val first = result.matches.first()
        // Если запрос — начало имени и такое имя одно, разрешаем без вопроса.
        if (result.matches.size == 1) {
            val number = first.preferredNumber() ?: return ContactResolution.None
            return ContactResolution.Single(first, number)
        }
        return ContactResolution.Multiple(result.matches)
    }

    /** Карточка по contactId — нужна для update/delete по стабильному id. */
    fun findById(contactId: Long): ContactMatch? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) return null

        val name = runCatching {
            context.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts.DISPLAY_NAME),
                "${ContactsContract.Contacts._ID} = ?",
                arrayOf(contactId.toString()),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.trim() else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null

        val numbers = mutableListOf<ContactNumber>()
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE
                ),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                arrayOf(contactId.toString()),
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val number = cursor.getString(0)?.trim().orEmpty()
                    if (number.isNotBlank()) {
                        numbers.add(ContactNumber(number, cursor.getInt(1)))
                    }
                }
            }
        }
        return ContactMatch(
            contactId = contactId,
            name = name,
            numbers = numbers,
            email = firstEmail(contactId)
        )
    }

    private fun firstEmail(contactId: Long): String? {
        return runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?",
                arrayOf(contactId.toString()),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()
    }

    fun formatMatches(contacts: List<ContactMatch>): String =
        contacts.take(8).joinToString("\n") { contact ->
            val nums = contact.numbers.joinToString(", ") { "${it.number} (${it.typeLabel})" }
            "• ${contact.name}: $nums"
        }

    fun normalizePhone(raw: String): String =
        PhoneNumberUtils.normalizeNumber(raw.trim())
}
