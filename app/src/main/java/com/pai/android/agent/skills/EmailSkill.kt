package com.pai.android.agent.skills

import android.content.Context
import com.pai.android.agent.Intent
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ResponseType
import com.pai.android.agent.skills.home.security.SecretCipher
import com.pai.android.agent.skills.email.EmailActions
import com.pai.android.agent.skills.email.EmailContent
import com.pai.android.agent.skills.email.EmailDigestBuilder
import com.pai.android.agent.skills.email.EmailEnvelopeEntity
import com.pai.android.agent.skills.email.EmailIndexFilter
import com.pai.android.agent.skills.email.EmailIndexStore
import com.pai.android.agent.skills.email.EmailQueryParser
import com.pai.android.agent.skills.email.EmailSyncPlanner
import com.pai.android.agent.skills.email.EmailSyncStateEntity
import com.sun.mail.imap.IMAPFolder
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Properties
import java.util.Date
import java.util.Locale
import java.text.SimpleDateFormat
import javax.inject.Inject
import javax.inject.Singleton
import javax.mail.*
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMultipart
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeUtility
import javax.mail.search.*
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Singleton
class EmailSkill @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secretCipher: SecretCipher = SecretCipher()
) : Skill {

    companion object {
        @Volatile var enabled: Boolean = true
        const val MAX_EMAILS = 10
        private const val ENCRYPTED_PREFIX = "v1:"
    }

    override val name: String = "email"
    override val description: String =
        "Check, search, read, send and organize email via IMAP/SMTP. email_list uses a local " +
            "envelope index with incremental IMAP sync and accepts structured filters: " +
            "date_from/date_to (YYYY-MM-DD), sender, subject, unread_only, folder, account_id, " +
            "all_accounts=true, offline=true, plus natural-language periods. email_digest " +
            "summarizes today's mail across accounts. email_folders lists mailbox folders. " +
            "email_mark_read/email_mark_unread change the seen flag by uid. " +
            "email_archive/email_move/email_delete move selected uids to Archive, a named folder " +
            "or Trash. email_read returns plain text, attachment metadata and a safe local HTML " +
            "preview path; use email_attachment with uid and attachment=<number> to save a file " +
            "into the workspace. When account_id is omitted the default account is used. " +
            "Headers are MIME-decoded."

    // Account JSON is encrypted with the Android Keystore before it reaches SharedPreferences.
    // Legacy plaintext values are migrated on first read.
    private val prefs by lazy {
        context.getSharedPreferences("email_accounts", Context.MODE_PRIVATE)
    }

    private val indexStore by lazy { EmailIndexStore.get(context) }

    override fun canHandle(intent: Intent, query: String, params: Map<String, Any>): Boolean {
        if (!enabled) return false
        if (intent == Intent.TOOL_OPERATION && params["command"]?.toString()?.startsWith("email_") == true) return true
        val lower = query.lowercase()
        return lower.contains("почт") || lower.contains("email") || lower.contains("mail") ||
               lower.contains("письм") || lower.contains("ящик")
    }

    private fun getAccounts(): List<EmailAccount> {
        val count = prefs.getInt("account_count", 0)
        var hasLegacyPlaintext = false
        val accounts = (0 until count).mapNotNull { i ->
            val stored = prefs.getString("account_$i", null) ?: return@mapNotNull null
            if (!stored.startsWith(ENCRYPTED_PREFIX)) hasLegacyPlaintext = true
            EmailAccount.fromJson(secretCipher.decrypt(stored))
        }
        if (hasLegacyPlaintext) {
            // Upgrade old plaintext records once, then remove the plaintext copy.
            saveAccounts(accounts)
        }
        return accounts
    }

    private fun saveAccounts(accounts: List<EmailAccount>) {
        val previousCount = prefs.getInt("account_count", 0)
        val editor = prefs.edit()
        editor.putInt("account_count", accounts.size)
        accounts.forEachIndexed { i, account ->
            val encrypted = secretCipher.encrypt(account.toJson())
            if (encrypted == null) {
                println("EmailSkill: encryption failed, refusing to store credentials in plaintext")
                return
            }
            editor.putString("account_$i", encrypted)
        }
        for (i in accounts.size until previousCount) {
            editor.remove("account_$i")
        }
        editor.apply()
    }

    fun addAccount(account: EmailAccount) {
        val accounts = getAccounts().toMutableList()
        val wasEmpty = accounts.isEmpty()
        accounts.removeAll { it.id == account.id }
        accounts.add(account)
        saveAccounts(accounts)
        if (wasEmpty || defaultAccountId().isBlank()) {
            setDefaultAccount(account.id)
        }
    }

    fun removeAccount(id: String) {
        val accounts = getAccounts().toMutableList()
        accounts.removeAll { it.id == id }
        saveAccounts(accounts)
        if (defaultAccountId() == id) {
            setDefaultAccount(accounts.firstOrNull()?.id.orEmpty())
        }
    }

    fun getAccount(id: String): EmailAccount? = getAccounts().find { it.id == id }

    fun listAccounts(): List<EmailAccount> = getAccounts()

    /** Аккаунт по умолчанию; при отсутствии выбора — первый добавленный. */
    fun defaultAccountId(): String =
        prefs.getString("default_account_id", null).orEmpty()

    fun setDefaultAccount(id: String) {
        prefs.edit().putString("default_account_id", id).apply()
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult = withContext(Dispatchers.IO) {
        try {
            val command = EmailCommands.from(params)
            val allAccounts = getAccounts()
            val accountSelector = (params["account_id"] ?: params["account"])
                ?.toString()?.trim().orEmpty()
            val allRequested = accountSelector.equals("all", ignoreCase = true) ||
                boolParam(params, "all_accounts")
            val defaultAccount = allAccounts.firstOrNull { it.id == defaultAccountId() }
                ?: allAccounts.firstOrNull()
            val account = when {
                accountSelector.isBlank() || allRequested -> defaultAccount
                else -> allAccounts.firstOrNull {
                    it.id.equals(accountSelector, ignoreCase = true) ||
                        it.displayName.equals(accountSelector, ignoreCase = true) ||
                        it.username.equals(accountSelector, ignoreCase = true)
                }
            }

            if (allAccounts.isEmpty()) {
                return@withContext SkillResult.Error(
                    message = "Email not configured. Add an account: Skills > Email Client > Settings."
                )
            }
            if (account == null) {
                val available = allAccounts.joinToString(", ") {
                    "${it.displayName} (${it.id})"
                }
                return@withContext SkillResult.Error(
                    "Аккаунт «$accountSelector» не найден. Доступны: $available"
                )
            }

            when (command) {
                EmailCommands.CHECK -> checkEmail(account!!, params)
                EmailCommands.LIST -> listEmails(
                    account = account!!,
                    params = params,
                    allAccounts = allAccounts,
                    allRequested = allRequested
                )
                EmailCommands.DIGEST -> digestEmails(
                    allAccounts = allAccounts,
                    account = account,
                    params = params,
                    allRequested = allRequested,
                    explicitAccount = accountSelector.isNotBlank() && !allRequested
                )
                EmailCommands.READ -> readEmail(account!!, params)
                EmailCommands.ATTACHMENT -> saveAttachment(account!!, params)
                EmailCommands.SEND -> sendEmail(account!!, params)
                EmailCommands.FOLDERS -> listFolders(account!!, params)
                EmailCommands.MARK_READ, EmailCommands.MARK_UNREAD,
                EmailCommands.ARCHIVE, EmailCommands.MOVE, EmailCommands.DELETE ->
                    mutateMailbox(account!!, params, command)
                else -> SkillResult.Error(message = "Unknown email command: $command")
            }
        } catch (e: Exception) {
            SkillResult.Error(message = "Email error: ${e.message ?: "Unknown error"}")
        }
    }

    private fun connectStore(account: EmailAccount): Store {
        val props = Properties().apply {
            put("mail.imap.host", account.imapServer)
            put("mail.imap.port", account.imapPort.toString())
            put("mail.imap.ssl.enable", account.useSSL.toString())
            put("mail.imap.connectiontimeout", "15000")
            put("mail.imap.timeout", "15000")
        }
        val session = Session.getInstance(props, null)
        val store = session.getStore("imaps")
        store.connect(account.imapServer, account.username, account.password)
        return store
    }

    private fun collectFolders(store: Store): List<Folder> {
        val result = LinkedHashMap<String, Folder>()
        val root = store.defaultFolder
        val listed = runCatching { root.list("*") }.getOrNull()?.toList().orEmpty()
        if (listed.isNotEmpty()) {
            listed.forEach { folder -> result.putIfAbsent(folder.fullName, folder) }
        } else {
            fun walk(folder: Folder, depth: Int) {
                if (depth > 6) return
                val children = runCatching { folder.list() }.getOrNull() ?: return
                for (child in children) {
                    if (child.name.endsWith(folder.separator)) continue
                    if (result.putIfAbsent(child.fullName, child) == null) {
                        walk(child, depth + 1)
                    }
                }
            }
            walk(root, 0)
        }
        if (result.values.none { it.fullName.equals("INBOX", ignoreCase = true) }) {
            runCatching { store.getFolder("INBOX") }.getOrNull()?.let { inbox ->
                result.putIfAbsent(inbox.fullName, inbox)
            }
        }
        return result.values.toList()
    }

    private fun folderHint(folders: List<Folder>): String =
        "Доступные папки: " +
            folders.map { it.fullName }
                .sorted()
                .take(15)
                .joinToString(", ")

    private fun findFolder(
        folders: List<Folder>,
        requested: String?,
        candidates: List<String>
    ): Folder? {
        val names = folders.map { it.fullName }
        val resolved = if (!requested.isNullOrBlank()) {
            EmailActions.resolveFolder(names, listOf(requested))
        } else {
            EmailActions.resolveFolder(names, candidates)
        } ?: return null
        return folders.firstOrNull { it.fullName.equals(resolved, ignoreCase = true) }
    }

    private fun listFolders(account: EmailAccount, params: Map<String, Any>): SkillResult {
        val store = connectStore(account)
        try {
            val folders = collectFolders(store)
            if (folders.isEmpty()) {
                return SkillResult.Error(
                    message = "Не удалось получить список папок для ${account.displayName}"
                )
            }
            val ordered = folders.sortedWith(
                compareBy<Folder>(
                    { if (it.fullName.equals("INBOX", ignoreCase = true)) 0 else 1 },
                    { it.fullName.lowercase() }
                )
            )
            val sb = StringBuilder()
            sb.appendLine("📁 **${account.displayName}** — папки почты")
            sb.appendLine()
            // Открытие каждой папки — сетевой запрос. По умолчанию считаем только
            // первые 12; counts=true включает подсчёт для всех показанных папок.
            val countLimit = if (boolParam(params, "counts")) 60 else 12
            for ((index, folder) in ordered.take(60).withIndex()) {
                var suffix = ""
                if (index < countLimit) {
                    val openedHere = runCatching {
                        if (!folder.isOpen) {
                            folder.open(Folder.READ_ONLY)
                            true
                        } else false
                    }.getOrDefault(false)
                    val total = runCatching { folder.messageCount }.getOrNull()
                    val unread = runCatching { folder.unreadMessageCount }.getOrNull()
                    if (openedHere) runCatching { folder.close(false) }
                    if (total != null) {
                        suffix = buildString {
                            append(" — $total")
                            if ((unread ?: 0) > 0) append(", непрочитано: $unread")
                        }
                    }
                }
                sb.appendLine("• ${folder.fullName}$suffix")
            }
            if (ordered.size > 60) {
                sb.appendLine("… ещё ${ordered.size - 60}")
            }
            return SkillResult.Success(
                message = sb.toString().trimEnd(),
                data = mapOf(
                    "count" to ordered.size,
                    "folders" to ordered.map { it.fullName }
                ),
                responseType = ResponseType.TEXT
            )
        } finally {
            try { store.close() } catch (_: Exception) { }
        }
    }

    private suspend fun mutateMailbox(
        account: EmailAccount,
        params: Map<String, Any>,
        command: String
    ): SkillResult {
        val uids = EmailActions.parseUids(params)
        if (uids.isEmpty()) {
            return SkillResult.Error(
                "Укажите uid письма (или uids через запятую). Возьмите uid из вывода email_list.",
                details = "Например: command=email_mark_read, uid=123"
            )
        }
        val sourceName = params["folder"]?.toString()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "INBOX"
        val store = connectStore(account)
        try {
            val folders = collectFolders(store)
            val source = findFolder(folders, sourceName, emptyList())
                ?: return SkillResult.Error(
                    "Папка не найдена: $sourceName",
                    details = folderHint(folders)
                )
            source.open(Folder.READ_WRITE)
            try {
                val uidFolder = source as? UIDFolder
                    ?: return SkillResult.Error("Папка ${source.fullName} не поддерживает UID")
                val resolved = mutableListOf<Pair<Long, Message>>()
                val missing = mutableListOf<Long>()
                for (uid in uids) {
                    val msg = runCatching { uidFolder.getMessageByUID(uid) }.getOrNull()
                    if (msg == null) missing.add(uid) else resolved.add(uid to msg)
                }
                if (resolved.isEmpty()) {
                    return SkillResult.Error(
                        "Письма не найдены в ${source.fullName}",
                        details = "Не найдены uid: ${missing.joinToString(", ")}"
                    )
                }
                val subjects = resolved.associate { (uid, msg) ->
                    uid to runCatching { decodeHeader(msg.subject) }.getOrDefault("")
                }

                var destination: Folder? = null
                var done = 0
                val failures = mutableListOf<String>()

                if (command == EmailCommands.MARK_READ || command == EmailCommands.MARK_UNREAD) {
                    val seen = command == EmailCommands.MARK_READ
                    for ((uid, msg) in resolved) {
                        try {
                            msg.setFlag(Flags.Flag.SEEN, seen)
                            done++
                        } catch (e: Exception) {
                            failures.add("uid=$uid: ${e.message ?: "ошибка"}")
                        }
                    }
                } else {
                    val requested = listOf("folder_to", "to_folder", "destination", "target_folder")
                        .firstNotNullOfOrNull { key ->
                            params[key]?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        }
                    destination = when (command) {
                        EmailCommands.ARCHIVE ->
                            findFolder(folders, requested, EmailActions.ARCHIVE_CANDIDATES)
                        EmailCommands.DELETE ->
                            findFolder(folders, requested, EmailActions.TRASH_CANDIDATES)
                        else -> findFolder(folders, requested, emptyList())
                    }
                    if (command == EmailCommands.MOVE && requested.isNullOrBlank()) {
                        return SkillResult.Error(
                            "Укажите folder_to — папку назначения",
                            details = folderHint(folders)
                        )
                    }
                    if (command != EmailCommands.DELETE && destination == null) {
                        return SkillResult.Error(
                            if (command == EmailCommands.ARCHIVE) {
                                "В почте не нашлась папка архива. Укажите folder_to явно."
                            } else {
                                "Папка назначения не найдена: ${requested ?: "?"}"
                            },
                            details = folderHint(folders)
                        )
                    }
                    if (destination != null && destination.fullName.equals(source.fullName, true)) {
                        return SkillResult.Error("Письма уже находятся в папке ${source.fullName}")
                    }
                    if (destination == null && command == EmailCommands.DELETE &&
                        !boolParam(params, "force")
                    ) {
                        return SkillResult.Error(
                            "Корзина не найдена. Повторите с force=true для окончательного удаления.",
                            details = folderHint(folders)
                        )
                    }

                    val messages = resolved.map { it.second }
                    if (destination == null) {
                        // Окончательное удаление: помечаем и вычищаем только эти письма.
                        for (msg in messages) msg.setFlag(Flags.Flag.DELETED, true)
                        expungeSelected(source, messages)
                        done = messages.size
                    } else {
                        moveMessages(source, destination, messages)
                        done = messages.size
                    }
                }

                if (done > 0) {
                    val resolvedUids = resolved.map { it.first }
                    runCatching {
                        when (command) {
                            EmailCommands.MARK_READ -> indexStore.dao.updateSeen(
                                account.id, source.fullName, resolvedUids, true,
                                System.currentTimeMillis()
                            )
                            EmailCommands.MARK_UNREAD -> indexStore.dao.updateSeen(
                                account.id, source.fullName, resolvedUids, false,
                                System.currentTimeMillis()
                            )
                            else -> {
                                val target = destination
                                if (target == null) {
                                    indexStore.dao.deleteUids(
                                        account.id, source.fullName, resolvedUids
                                    )
                                } else {
                                    indexStore.dao.move(
                                        account.id,
                                        source.fullName,
                                        target.fullName,
                                        resolvedUids,
                                        System.currentTimeMillis()
                                    )
                                }
                            }
                        }
                    }
                }

                val sb = StringBuilder()
                val verb = when (command) {
                    EmailCommands.MARK_READ -> "Отмечено прочитанными"
                    EmailCommands.MARK_UNREAD -> "Отмечено непрочитанными"
                    EmailCommands.ARCHIVE -> "Убрано в архив"
                    EmailCommands.MOVE -> "Перемещено"
                    else -> if (destination == null) "Удалено окончательно" else "Перемещено в корзину"
                }
                sb.appendLine("✅ $verb: $done из ${uids.size}")
                if (destination != null) {
                    sb.appendLine("📁 Папка: ${destination.fullName}")
                }
                if (missing.isNotEmpty()) {
                    sb.appendLine("Не найдено: ${missing.joinToString(", ") { "uid=$it" }}")
                }
                failures.take(5).forEach { sb.appendLine("⚠️ $it") }
                val preview = resolved.take(8)
                if (preview.isNotEmpty()) {
                    sb.appendLine()
                    for ((uid, _) in preview) {
                        val subject = subjects[uid].orEmpty().ifBlank { "(без темы)" }
                        sb.appendLine("• uid=$uid — «$subject»")
                    }
                    if (resolved.size > preview.size) {
                        sb.appendLine("… и ещё ${resolved.size - preview.size}")
                    }
                }
                return SkillResult.Success(
                    message = sb.toString().trimEnd(),
                    data = mapOf(
                        "command" to command,
                        "folder" to source.fullName,
                        "uids" to uids,
                        "done" to done,
                        "missing" to missing,
                        "failed" to failures.size,
                        "destination" to (destination?.fullName ?: "")
                    ),
                    responseType = ResponseType.TEXT
                )
            } finally {
                runCatching { if (source.isOpen) source.close(false) }
            }
        } finally {
            try { store.close() } catch (_: Exception) { }
        }
    }

    private fun moveMessages(source: Folder, target: Folder, messages: List<Message>) {
        val array = messages.toTypedArray()
        val targetWasOpen = runCatching { target.isOpen }.getOrDefault(false)
        if (!targetWasOpen) target.open(Folder.READ_WRITE)
        try {
            val imap = source as? IMAPFolder
            if (imap != null) {
                imap.moveMessages(array, target)
            } else {
                source.copyMessages(array, target)
                for (msg in messages) msg.setFlag(Flags.Flag.DELETED, true)
                expungeSelected(source, messages)
            }
        } finally {
            if (!targetWasOpen) runCatching { target.close(false) }
        }
    }

    private fun expungeSelected(folder: Folder, messages: List<Message>) {
        val imap = folder as? IMAPFolder
        if (imap != null) {
            imap.expunge(messages.toTypedArray())
        } else {
            folder.expunge()
        }
    }

    private fun boolParam(params: Map<String, Any>, key: String): Boolean = when (val value = params[key]) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        else -> value?.toString()?.trim()?.lowercase() in setOf("true", "1", "yes", "on")
    }

    private suspend fun checkEmail(account: EmailAccount, params: Map<String, Any>): SkillResult {
        val query = params["query"]?.toString().orEmpty()
        if (EmailQueryParser.parsePeriod(query, Date()) != null) {
            return listEmails(account, params, listOf(account), allRequested = false)
        }
        val store = connectStore(account)
        try {
            val inbox = store.getFolder("INBOX")
            inbox.open(Folder.READ_ONLY)

            // Get unread messages
            val unseen = FlagTerm(Flags(Flags.Flag.SEEN), false)
            val unreadMessages = inbox.search(unseen)
            val totalCount = inbox.messageCount
            val unreadCount = unreadMessages.size

            // Get recent messages (last 5)
            val recentStart = maxOf(1, totalCount - 49)
            val recentMessages = inbox.getMessages(recentStart, totalCount)

            val sb = StringBuilder()
            sb.appendLine("📬 **${account.displayName}** — проверка почты")
            sb.appendLine("┌────────────────────────────")
            sb.appendLine("│ Всего писем: $totalCount")
            sb.appendLine("│ Непрочитано: $unreadCount")
            sb.appendLine("└────────────────────────────")
            sb.appendLine()

            if (unreadCount > 0) {
                sb.appendLine("**📩 Непрочитанные письма:**")
                unreadMessages
                    .sortedByDescending { it.receivedDate ?: it.sentDate ?: Date(0) }
                    .take(10)
                    .forEachIndexed { idx, msg ->
                    try {
                        val from = formatFrom(msg)
                        val subject = decodeHeader(msg.subject).ifBlank { "(без темы)" }
                        sb.appendLine("${idx + 1}. ✉️ [UID=" + (try { (inbox as? javax.mail.UIDFolder)?.getUID(msg) ?: msg.messageNumber } catch(_:Exception) { msg.messageNumber }) + "] [$from] $subject")
                    } catch (_: Exception) { }
                }
                sb.appendLine()
            }

            sb.appendLine("**📋 Последние письма:**")
            recentMessages
                .takeLast(20)
                .sortedByDescending { it.receivedDate ?: it.sentDate ?: Date(0) }
                .forEachIndexed { idx, msg ->
                try {
                    val from = formatFrom(msg)
                    val subject = decodeHeader(msg.subject).ifBlank { "(без темы)" }
                    val date = msg.receivedDate ?: msg.sentDate
                    val dateStr = if (date != null) {
                        SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(date)
                    } else {
                        "--:--"
                    }
                    sb.appendLine("${idx + 1}. 📧 [UID=" + (try { (inbox as? javax.mail.UIDFolder)?.getUID(msg) ?: msg.messageNumber } catch(_:Exception) { msg.messageNumber }) + "] [$from] «$subject» ($dateStr)")
                } catch (_: Exception) { }
            }

            inbox.close(false)
            return SkillResult.Success(message = sb.toString(), responseType = ResponseType.TEXT)
        } finally {
            try { store.close() } catch (_: Exception) { }
        }
    }

    private data class ListQuery(
        val folder: String,
        val period: EmailQueryParser.Period?,
        val sender: String,
        val subject: String,
        val textQuery: String,
        val textTerms: List<String>,
        val unreadOnly: Boolean,
        val limit: Int
    )

    private data class SyncReport(
        val accountId: String,
        val folder: String,
        val synced: Int,
        val fullSync: Boolean,
        val syncedAt: Long,
        val error: String? = null
    )

    private fun parseListQuery(params: Map<String, Any>): ListQuery {
        val now = Date()
        val searchQuery = params["query"]?.toString()?.trim() ?: ""
        val fromParam = EmailQueryParser.parseDate(params["date_from"]?.toString(), now)
        val toParam = EmailQueryParser.parseDate(params["date_to"]?.toString(), now)
        val paramPeriod = if (fromParam != null || toParam != null) {
            EmailQueryParser.Period(
                start = fromParam?.let { EmailQueryParser.startOfDay(it) } ?: Date(0),
                end = toParam?.let { EmailQueryParser.endOfDay(it) } ?: now,
                label = buildString {
                    append("с ")
                    append(
                        fromParam?.let {
                            SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(it)
                        } ?: "начала"
                    )
                    append(" по ")
                    append(
                        toParam?.let {
                            SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(it)
                        } ?: "сегодня"
                    )
                },
                matched = ""
            )
        } else null
        val period = paramPeriod ?: EmailQueryParser.parsePeriod(searchQuery, now)
        val sender = params["sender"]?.toString()?.trim().orEmpty()
        val subject = params["subject"]?.toString()?.trim().orEmpty()
        val textQuery = buildList {
            if (sender.isNotBlank()) add(sender)
            if (subject.isNotBlank()) add(subject)
            val parsed = EmailQueryParser.textQuery(searchQuery, now)
            if (parsed.isNotBlank()) add(parsed)
        }.joinToString(" ").trim()
        val unreadOnly = boolParam(params, "unread_only")
        val defaultLimit = when {
            period != null -> 40
            textQuery.isNotBlank() -> 30
            else -> MAX_EMAILS
        }
        val limit = (params["limit"]?.toString()?.toIntOrNull() ?: defaultLimit)
            .coerceIn(1, 100)
        return ListQuery(
            folder = params["folder"]?.toString()?.trim()?.ifBlank { null } ?: "INBOX",
            period = period,
            sender = sender,
            subject = subject,
            textQuery = textQuery,
            textTerms = EmailQueryParser.searchTerms(searchQuery, now),
            unreadOnly = unreadOnly,
            limit = limit
        )
    }

    private suspend fun listEmails(
        account: EmailAccount,
        params: Map<String, Any>,
        allAccounts: List<EmailAccount>,
        allRequested: Boolean
    ): SkillResult {
        val query = parseListQuery(params)
        val now = Date()
        val offline = boolParam(params, "offline")
        // Старые явные даты ищем на сервере: в локальном окне их может не быть.
        if (!offline && query.period != null &&
            query.period.start.before(Date(now.time - 45L * 24 * 3_600_000L))
        ) {
            return listEmailsFromImap(account, params)
        }
        val accounts = if (allRequested) allAccounts else listOf(account)
        val reports: List<Pair<EmailAccount, SyncReport>> = if (offline) {
            emptyList()
        } else {
            accounts.map { acc ->
                acc to runCatching {
                    syncFolder(acc, query.folder, maxOf(200, query.limit * 2))
                }.getOrElse { error ->
                    SyncReport(
                        accountId = acc.id,
                        folder = query.folder,
                        synced = 0,
                        fullSync = false,
                        syncedAt = 0,
                        error = error.message ?: "sync failed"
                    )
                }
            }
        }
        val indexed = runCatching {
            accounts.flatMap { acc ->
                indexStore.query(
                    EmailIndexFilter(
                        accountIds = listOf(acc.id),
                        folder = query.folder,
                        fromMs = query.period?.start?.time,
                        toMs = query.period?.end?.time,
                        sender = query.sender,
                        subject = query.subject,
                        unreadOnly = query.unreadOnly,
                        textTerms = query.textTerms,
                        limit = query.limit
                    )
                )
            }
        }.getOrElse { emptyList() }

        val seenKeys = mutableSetOf<String>()
        val unique = indexed
            .sortedByDescending { maxOf(it.receivedAt, it.sentAt) }
            .filter { seenKeys.add(EmailDigestBuilder.dedupeKey(it)) }
            .take(query.limit)

        if (unique.isEmpty()) {
            if (offline) {
                return SkillResult.Success(
                    message = "📧 Офлайн: в локальном индексе писем не найдено.",
                    data = mapOf(
                        "count" to 0,
                        "source" to "index",
                        "cached" to true
                    ),
                    responseType = ResponseType.TEXT
                )
            }
            // Индекс мог не успеть наполниться — отдаём старый проверенный путь.
            return listEmailsFromImap(account, params)
        }

        val accountNames = accounts.associate { it.id to it.displayName }
        val sb = StringBuilder()
        val headerName = if (accounts.size > 1) "Все аккаунты" else account.displayName
        sb.appendLine(
            "📧 **$headerName**" +
                if (query.folder != "INBOX") " · ${query.folder}" else "" +
                " — " +
                when {
                    query.period?.label != null -> "письма: ${query.period.label}"
                    query.textQuery.isNotBlank() -> "поиск: ${query.textQuery}"
                    query.unreadOnly -> "непрочитанные"
                    else -> "последние письма"
                }
        )
        val unread = unique.count { !it.seen }
        sb.appendLine(
            "Найдено: ${unique.size}" +
                (if (unread > 0) " · непрочитанных: $unread" else "") +
                if (offline) " · кэш" else ""
        )
        sb.appendLine()
        val multipleDays = unique
            .mapNotNull { envelopeDate(it) }
            .map { dayLabel(it) }
            .distinct()
            .size > 1
        var lastDay = ""
        for (envelope in unique) {
            val date = envelopeDate(envelope)
            if (date != null && multipleDays) {
                val day = dayLabel(date)
                if (day != lastDay) {
                    if (lastDay.isNotBlank()) sb.appendLine()
                    sb.appendLine("**$day**")
                    lastDay = day
                }
            }
            val from = envelope.fromName.ifBlank { envelope.fromAddress }.ifBlank { "?" }
            val subject = envelope.subject.ifBlank { "(без темы)" }
            val time = date?.let {
                SimpleDateFormat("HH:mm", Locale.getDefault()).format(it)
            } ?: "--:--"
            val accountSuffix = if (accounts.size > 1) {
                " · " + (accountNames[envelope.accountId] ?: envelope.accountId)
            } else ""
            sb.appendLine(
                "${if (envelope.seen) "📧" else "📩"} $time · $from — «$subject» · " +
                    "uid=${envelope.uid}$accountSuffix"
            )
        }
        val errors = reports.mapNotNull { it.second.error }
        if (errors.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("⚠️ Не удалось обновить индекс: ${errors.first().take(200)}")
        }
        return SkillResult.Success(
            message = sb.toString().trimEnd(),
            data = mapOf(
                "count" to unique.size,
                "unread" to unread,
                "source" to "index",
                "cached" to offline,
                "accounts" to accounts.size,
                "sync_errors" to errors.size
            )
        )
    }

    private suspend fun digestEmails(
        allAccounts: List<EmailAccount>,
        account: EmailAccount?,
        params: Map<String, Any>,
        allRequested: Boolean,
        explicitAccount: Boolean
    ): SkillResult {
        val now = Date()
        val requestedDay = EmailQueryParser.parseDate(params["date"]?.toString(), now) ?: now
        val start = EmailQueryParser.startOfDay(requestedDay)
        val sameDay = EmailQueryParser.startOfDay(now).time == start.time
        val end = if (sameDay) now else EmailQueryParser.endOfDay(requestedDay)
        val accounts = if (allRequested || !explicitAccount) {
            allAccounts
        } else {
            listOfNotNull(account)
        }
        val reports = accounts.map { acc ->
            acc to runCatching { syncFolder(acc, "INBOX", 200) }
                .getOrElse { error ->
                    SyncReport(
                        accountId = acc.id,
                        folder = "INBOX",
                        synced = 0,
                        fullSync = false,
                        syncedAt = 0,
                        error = error.message ?: "sync failed"
                    )
                }
        }
        val groups = accounts.map { acc ->
            val items = runCatching {
                indexStore.query(
                    EmailIndexFilter(
                        accountIds = listOf(acc.id),
                        folder = "INBOX",
                        fromMs = start.time,
                        toMs = end.time,
                        limit = 100
                    )
                )
            }.getOrElse { emptyList() }
            EmailDigestBuilder.DigestGroup(
                name = acc.displayName,
                accountId = acc.id,
                emails = items
            )
        }
        val errors = reports.mapNotNull { it.second.error }
        if (groups.all { it.emails.isEmpty() } && errors.isNotEmpty()) {
            return SkillResult.Error(
                message = "Не удалось прочитать почту: ${errors.first().take(200)}",
                details = "Локальный индекс пуст, синхронизация не удалась."
            )
        }
        val title = if (sameDay) {
            "Почта за сегодня"
        } else {
            "Почта за " + SimpleDateFormat("dd.MM", Locale.getDefault()).format(requestedDay)
        }
        var message = EmailDigestBuilder.build(groups, title)
        if (errors.isNotEmpty()) {
            message += "\n\n⚠️ Не удалось обновить: ${errors.first().take(200)}"
        }
        val all = groups.flatMap { it.emails }
        return SkillResult.Success(
            message = message,
            data = mapOf(
                "count" to all.size,
                "unread" to all.count { !it.seen },
                "accounts" to accounts.size,
                "source" to "index",
                "sync_errors" to errors.size
            )
        )
    }

    private suspend fun syncFolder(account: EmailAccount, folderName: String, limit: Int): SyncReport {
        val store = connectStore(account)
        var openedFolder: Folder? = null
        try {
            val folder = store.getFolder(folderName)
            openedFolder = folder
            folder.open(Folder.READ_ONLY)
            val uidFolder = folder as? UIDFolder
                ?: return SyncReport(account.id, folderName, 0, false, 0, "папка не поддерживает UID")
            val uidValidity = runCatching { uidFolder.uidValidity }.getOrDefault(0L)
            val messageCount = folder.messageCount
            val uidNext = runCatching { uidFolder.uidNext }.getOrDefault(0L)
            val state = indexStore.dao.syncState(account.id, folderName)
            val plan = EmailSyncPlanner.plan(
                state = state,
                uidValidity = uidValidity,
                messageCount = messageCount,
                uidNext = uidNext,
                limit = limit
            )
            val now = System.currentTimeMillis()
            val messages = if (plan.fullSync) {
                if (messageCount <= 0 || plan.sequenceEnd < plan.sequenceStart) {
                    emptyList()
                } else {
                    folder.getMessages(plan.sequenceStart, plan.sequenceEnd).toList()
                }
            } else {
                uidFolder.getMessagesByUID(plan.startUid, UIDFolder.LASTUID).toList()
            }
            val items = fetchEnvelopes(account.id, folderName, folder, uidFolder, messages, now)
            if (plan.fullSync) {
                indexStore.dao.deleteFolder(account.id, folderName)
            }
            if (items.isNotEmpty()) {
                indexStore.dao.upsert(items)
            }
            var maxUid = maxOf(state?.lastUid ?: 0L, items.maxOfOrNull { it.uid } ?: 0L)

            // Флаги прочтения меняются вне приложения. Освежаем последние
            // письма, чтобы счётчик непрочитанных не врал.
            if (!plan.fullSync && messageCount > 0 &&
                (state == null || now - state.lastSyncAt > 30_000L)
            ) {
                val recentStart = maxOf(1, messageCount - minOf(100, messageCount) + 1)
                val recent = folder.getMessages(recentStart, messageCount).toList()
                val recentItems = fetchEnvelopes(
                    account.id,
                    folderName,
                    folder,
                    uidFolder,
                    recent,
                    now
                )
                if (recentItems.isNotEmpty()) {
                    indexStore.dao.upsert(recentItems)
                    maxUid = maxOf(maxUid, recentItems.maxOfOrNull { it.uid } ?: 0L)
                }
            }
            indexStore.dao.saveSyncState(
                EmailSyncStateEntity(
                    accountId = account.id,
                    folder = folderName,
                    uidValidity = uidValidity,
                    lastUid = maxUid,
                    lastSyncAt = now,
                    messageCount = messageCount
                )
            )
            return SyncReport(
                accountId = account.id,
                folder = folderName,
                synced = items.size,
                fullSync = plan.fullSync,
                syncedAt = now
            )
        } catch (e: Exception) {
            return SyncReport(
                accountId = account.id,
                folder = folderName,
                synced = 0,
                fullSync = false,
                syncedAt = 0,
                error = e.message ?: e.javaClass.simpleName
            )
        } finally {
            runCatching { openedFolder?.takeIf { it.isOpen }?.close(false) }
            runCatching { store.close() }
        }
    }

    private fun fetchEnvelopes(
        accountId: String,
        folderName: String,
        folder: Folder,
        uidFolder: UIDFolder,
        messages: List<Message>,
        now: Long
    ): List<EmailEnvelopeEntity> {
        if (messages.isEmpty()) return emptyList()
        val profile = FetchProfile().apply {
            add(FetchProfile.Item.ENVELOPE)
            add(FetchProfile.Item.FLAGS)
            add(FetchProfile.Item.SIZE)
            add(UIDFolder.FetchProfileItem.UID)
        }
        runCatching { folder.fetch(messages.toTypedArray(), profile) }
        return messages.mapNotNull { msg ->
            runCatching {
                val uid = uidFolder.getUID(msg)
                val subject = decodeHeader(msg.subject)
                val from = msg.from?.firstOrNull()
                val internet = from as? InternetAddress
                val fromName = decodeHeader(internet?.personal)
                val fromAddress = internet?.address ?: from?.toString().orEmpty()
                val flags = runCatching { msg.flags }.getOrNull()
                val received = runCatching { msg.receivedDate }.getOrNull()
                    ?: runCatching { msg.sentDate }.getOrNull()
                val sent = runCatching { msg.sentDate }.getOrNull() ?: received
                val subjectLower = subject.lowercase().replace('ё', 'е')
                val fromLower = "$fromName $fromAddress".lowercase().replace('ё', 'е')
                EmailEnvelopeEntity(
                    accountId = accountId,
                    folder = folderName,
                    uid = uid,
                    messageId = runCatching { (msg as? MimeMessage)?.messageID }
                        .getOrNull().orEmpty(),
                    subject = subject,
                    subjectLower = subjectLower,
                    fromName = fromName,
                    fromAddress = fromAddress,
                    fromLower = fromLower,
                    receivedAt = received?.time ?: 0L,
                    sentAt = sent?.time ?: 0L,
                    seen = flags?.contains(Flags.Flag.SEEN) == true,
                    flagged = flags?.contains(Flags.Flag.FLAGGED) == true,
                    hasAttachments = false,
                    size = runCatching { msg.size.toLong() }.getOrDefault(0L),
                    searchText = "$subjectLower $fromLower".trim(),
                    updatedAt = now
                )
            }.getOrNull()
        }
    }

    private fun envelopeDate(envelope: EmailEnvelopeEntity): Date? =
        when {
            envelope.receivedAt > 0 -> Date(envelope.receivedAt)
            envelope.sentAt > 0 -> Date(envelope.sentAt)
            else -> null
        }

    private fun listEmailsFromImap(account: EmailAccount, params: Map<String, Any>): SkillResult {
        val store = connectStore(account)
        try {
            val folderName = params["folder"]?.toString()?.trim()?.ifBlank { null } ?: "INBOX"
            val inbox = store.getFolder(folderName)
            inbox.open(Folder.READ_ONLY)

            val searchQuery = params["query"]?.toString()?.trim() ?: ""
            val now = Date()
            val fromParam = EmailQueryParser.parseDate(params["date_from"]?.toString(), now)
            val toParam = EmailQueryParser.parseDate(params["date_to"]?.toString(), now)
            val paramPeriod = if (fromParam != null || toParam != null) {
                EmailQueryParser.Period(
                    start = fromParam?.let { EmailQueryParser.startOfDay(it) } ?: Date(0),
                    end = toParam?.let { EmailQueryParser.endOfDay(it) } ?: now,
                    label = buildString {
                        append("с ")
                        append(fromParam?.let { SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(it) } ?: "начала")
                        append(" по ")
                        append(toParam?.let { SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(it) } ?: "сегодня")
                    },
                    matched = ""
                )
            } else null
            val period = paramPeriod ?: EmailQueryParser.parsePeriod(searchQuery, now)
            val senderFilter = params["sender"]?.toString()?.trim().orEmpty()
            val subjectFilter = params["subject"]?.toString()?.trim().orEmpty()
            val textQuery = buildList {
                if (senderFilter.isNotBlank()) add(senderFilter)
                if (subjectFilter.isNotBlank()) add(subjectFilter)
                val parsed = EmailQueryParser.textQuery(searchQuery, now)
                if (parsed.isNotBlank()) add(parsed)
            }.joinToString(" ").trim()
            val unreadOnly = when (val value = params["unread_only"]) {
                is Boolean -> value
                is Number -> value.toInt() != 0
                else -> value?.toString()?.trim()?.lowercase()
                    ?.let { it in setOf("true", "1", "yes", "on") } == true
            }
            val defaultLimit = when {
                period != null -> 40
                textQuery.isNotBlank() -> 30
                else -> MAX_EMAILS
            }
            val rawLimit = params["limit"]?.toString()?.toIntOrNull() ?: defaultLimit
            val limit = rawLimit.coerceIn(1, 100)

            val total = inbox.messageCount
            val windowLimit = if (period != null || textQuery.isNotBlank() || unreadOnly) 500 else 300
            val candidates: List<Message> = if (period != null &&
                period.start.before(Date(now.time - 45L * 24 * 3_600_000L))
            ) {
                // Для давних явных дат используем серверный диапазон, затем
                // всё равно фильтруем локально по receivedDate.
                runCatching {
                    inbox.search(
                        AndTerm(
                            ReceivedDateTerm(ComparisonTerm.GE, period.start),
                            ReceivedDateTerm(ComparisonTerm.LE, period.end)
                        )
                    ).toList()
                }.getOrElse {
                    val window = minOf(total, windowLimit)
                    val start = maxOf(1, total - window + 1)
                    inbox.getMessages(start, total).toList()
                }
            } else {
                val window = minOf(total, windowLimit)
                val start = maxOf(1, total - window + 1)
                inbox.getMessages(start, total).toList()
            }

            val matched = candidates
                .filter { msg ->
                    val date = msg.receivedDate ?: msg.sentDate
                    val periodOk = period == null || (date != null &&
                        !date.before(period.start) && !date.after(period.end))
                    if (!periodOk) return@filter false
                    if (unreadOnly && msg.flags.contains(Flags.Flag.SEEN)) return@filter false
                    if (textQuery.isBlank()) return@filter true
                    matchesEmailQuery(textQuery, msg)
                }
                .sortedByDescending { it.receivedDate ?: it.sentDate ?: Date(0) }

            val resultMessages = matched.take(limit)
            val sb = StringBuilder()
            val rangeLabel = period?.label
            sb.appendLine(
                "📧 **${account.displayName}**" +
                    if (folderName != "INBOX") " · $folderName" else "" +
                    " — " +
                    when {
                        rangeLabel != null -> "письма: $rangeLabel"
                        textQuery.isNotBlank() -> "поиск: $textQuery"
                        unreadOnly -> "непрочитанные"
                        else -> "последние письма"
                    }
            )
            val unread = matched.count { !it.flags.contains(Flags.Flag.SEEN) }
            sb.appendLine(
                "Найдено: ${matched.size}" +
                    if (resultMessages.size < matched.size) " · показано: ${resultMessages.size}" else "" +
                        if (unread > 0) " · непрочитанных: $unread" else ""
            )
            sb.appendLine()

            var lastDay = ""
            val multipleDays = resultMessages
                .mapNotNull { it.receivedDate ?: it.sentDate }
                .map { dayLabel(it) }
                .distinct()
                .size > 1
            for (msg in resultMessages) {
                try {
                    val date = msg.receivedDate ?: msg.sentDate
                    if (date != null && multipleDays) {
                        val day = dayLabel(date)
                        if (day != lastDay) {
                            if (lastDay.isNotBlank()) sb.appendLine()
                            sb.appendLine("**$day**")
                            lastDay = day
                        }
                    }
                    val from = formatFrom(msg)
                    val subject = decodeHeader(msg.subject).ifBlank { "(без темы)" }
                    val isUnread = !msg.flags.contains(Flags.Flag.SEEN)
                    val uid = try {
                        (inbox as? javax.mail.UIDFolder)?.getUID(msg) ?: msg.messageNumber.toLong()
                    } catch (_: Exception) {
                        msg.messageNumber.toLong()
                    }
                    val time = if (date != null) {
                        SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
                    } else {
                        "--:--"
                    }
                    sb.appendLine(
                        "${if (isUnread) "📩" else "📧"} $time · $from — «$subject» · uid=$uid"
                    )
                } catch (_: Exception) { }
            }

            if (resultMessages.isEmpty()) {
                sb.appendLine(
                    if (period != null) "За этот период писем не найдено."
                    else if (textQuery.isNotBlank()) "Писем по запросу не найдено."
                    else "В почте нет писем."
                )
            }

            inbox.close(false)
            return SkillResult.Success(
                message = sb.toString().trimEnd(),
                data = mapOf(
                    "count" to matched.size,
                    "returned" to resultMessages.size,
                    "unread" to unread,
                    "period" to (period?.label ?: ""),
                    "query" to textQuery,
                    "folder" to folderName,
                    "unread_only" to unreadOnly
                )
            )
        } finally {
            try { store.close() } catch (_: Exception) { }
        }
    }

    private fun matchesEmailQuery(query: String, msg: Message): Boolean {
        val haystack = buildString {
            append(formatFrom(msg))
            append(' ')
            append(decodeHeader(msg.subject))
        }
        return EmailQueryParser.matchesTokens(query, haystack)
    }

    private fun formatFrom(msg: Message): String {
        val addresses = msg.from.orEmpty()
        if (addresses.isEmpty()) return "?"
        return addresses.joinToString(", ") { address ->
            val internet = address as? InternetAddress
            val personal = decodeHeader(internet?.personal)
            val email = internet?.address ?: address.toString()
            if (personal.isBlank()) email else "$personal <$email>"
        }
    }

    private fun decodeHeader(value: String?): String {
        if (value.isNullOrBlank()) return ""
        return try {
            MimeUtility.decodeText(value).trim()
        } catch (_: Exception) {
            value.trim()
        }
    }

    private fun dayLabel(date: Date): String =
        SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(date)

    private fun readEmail(account: EmailAccount, params: Map<String, Any>): SkillResult {
        val uid = params["uid"]?.toString()?.toLongOrNull()
            ?: params["id"]?.toString()?.toLongOrNull()
            ?: return SkillResult.Error(message = "Укажите номер письма (uid)")

        val store = connectStore(account)
        try {
            val folder = resolveReadFolder(store, params["folder"]?.toString())
                ?: return SkillResult.Error(
                    message = "Папка не найдена: ${params["folder"]}",
                    details = folderHint(collectFolders(store))
                )
            folder.open(Folder.READ_ONLY)
            val msg = messageByUid(folder, uid)
                ?: return SkillResult.Error(message = "Письмо #$uid не найдено")
            val from = formatFrom(msg)
            val to = msg.allRecipients?.joinToString(", ") { address ->
                val internet = address as? InternetAddress
                val personal = decodeHeader(internet?.personal)
                val email = internet?.address ?: address.toString()
                if (personal.isBlank()) email else "$personal <$email>"
            } ?: "?"
            val subject = decodeHeader(msg.subject).ifBlank { "(без темы)" }
            val date = msg.receivedDate ?: msg.sentDate
            val dateStr = if (date != null) {
                SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(date)
            } else {
                "неизвестно"
            }

            val inspection = EmailContent.inspect(msg)
            val content = inspection.plain
                .ifBlank { EmailContent.htmlToText(inspection.html) }
                .ifBlank { "(пустое письмо)" }
            val htmlPath = runCatching {
                saveHtmlPreview(account, uid, inspection.html)
            }.getOrNull()
            val attachments = inspection.attachmentInfo

            val sb = StringBuilder()
            sb.appendLine("📄 **Письмо [UID=$uid]**")
            sb.appendLine("📅 $dateStr")
            sb.appendLine("📤 От: $from")
            sb.appendLine("📥 Кому: $to")
            sb.appendLine("📌 Тема: $subject")
            if (attachments.isNotEmpty()) {
                sb.appendLine("📎 Вложения: ${attachments.size}")
                attachments.forEach { attachment ->
                    sb.appendLine(
                        "  ${attachment.index}. ${attachment.fileName} · " +
                            "${attachment.mimeType} · ${EmailContent.formatSize(attachment.size)}" +
                            if (attachment.inline) " · inline" else ""
                    )
                }
                sb.appendLine(
                    "Сохранить: command=email_attachment, uid=$uid, " +
                        "attachment=<номер>"
                )
            } else {
                sb.appendLine("📎 Вложений нет")
            }
            if (htmlPath != null) {
                sb.appendLine("🌐 HTML-превью: $htmlPath")
            }
            sb.appendLine()
            sb.appendLine("```")
            sb.appendLine(content.take(5000))
            sb.appendLine("```")

            folder.close(false)
            return SkillResult.Success(
                message = sb.toString(),
                data = mapOf(
                    "uid" to uid,
                    "subject" to subject,
                    "from" to from,
                    "to" to to,
                    "date" to dateStr,
                    "html_path" to htmlPath.orEmpty(),
                    "attachments" to attachments.size,
                    "attachment_names" to attachments.joinToString(", ") { it.fileName }
                ),
                responseType = ResponseType.TEXT
            )
        } finally {
            try { store.close() } catch (_: Exception) { }
        }
    }

    /**
     * Сохраняет выбранное вложение в workspace, чтобы агент мог его прочитать
     * или приложить к следующему письму. Выбор — номер из email_read.
     */
    private fun saveAttachment(account: EmailAccount, params: Map<String, Any>): SkillResult {
        val uid = params["uid"]?.toString()?.toLongOrNull()
            ?: params["id"]?.toString()?.toLongOrNull()
            ?: return SkillResult.Error(message = "Укажите номер письма (uid)")
        val store = connectStore(account)
        try {
            val folder = resolveReadFolder(store, params["folder"]?.toString())
                ?: return SkillResult.Error(
                    message = "Папка не найдена: ${params["folder"]}",
                    details = folderHint(collectFolders(store))
                )
            folder.open(Folder.READ_ONLY)
            val msg = messageByUid(folder, uid)
                ?: return SkillResult.Error(message = "Письмо #$uid не найдено")
            val attachments = EmailContent.inspect(msg).attachments
            if (attachments.isEmpty()) {
                return SkillResult.Success(
                    message = "В письме #$uid нет вложений",
                    data = mapOf("count" to 0)
                )
            }
            val selector = (params["attachment"]
                ?: params["attachment_index"]
                ?: params["part"]
                ?: params["filename"])
                ?.toString()?.trim()
            val chosen = when {
                selector.isNullOrBlank() && attachments.size == 1 -> attachments.first()
                selector.isNullOrBlank() -> return SkillResult.Error(
                    message = "В письме несколько вложений — выберите номер",
                    details = attachmentList(attachments.map { it.attachment })
                )
                selector.toIntOrNull() != null -> attachments.getOrNull(selector.toInt())
                else -> attachments.firstOrNull {
                    it.attachment.fileName.equals(selector, ignoreCase = true)
                }
            } ?: return SkillResult.Error(
                message = "Вложение не найдено: $selector",
                details = attachmentList(attachments.map { it.attachment })
            )

            val dir = java.io.File(emailWorkspaceRoot(), "attachments/$uid")
                .apply { mkdirs() }
            val target = uniqueFile(
                dir,
                EmailContent.safeFileName(chosen.attachment.fileName)
            )
            chosen.part.inputStream.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            return SkillResult.Success(
                message = "📎 Вложение сохранено: ${target.absolutePath}\n" +
                    "📦 ${chosen.attachment.fileName} · " +
                    "${EmailContent.formatSize(target.length())} · " +
                    chosen.attachment.mimeType,
                data = mapOf(
                    "path" to target.absolutePath,
                    "file_name" to chosen.attachment.fileName,
                    "mime_type" to chosen.attachment.mimeType,
                    "size" to target.length()
                ),
                responseType = ResponseType.TEXT
            )
        } finally {
            try { store.close() } catch (_: Exception) { }
        }
    }

    private fun resolveReadFolder(store: Store, requested: String?): Folder? {
        if (requested.isNullOrBlank() || requested.equals("INBOX", ignoreCase = true)) {
            return store.getFolder("INBOX")
        }
        return findFolder(collectFolders(store), requested, listOf("INBOX"))
    }

    private fun messageByUid(folder: Folder, uid: Long): Message? {
        val byUid = try {
            (folder as? javax.mail.UIDFolder)?.getMessageByUID(uid)
        } catch (_: Exception) {
            null
        }
        if (byUid != null) return byUid
        val position = uid.toInt()
        if (position < 1 || position > folder.messageCount) return null
        return runCatching { folder.getMessage(position) }.getOrNull()
    }

    private fun saveHtmlPreview(account: EmailAccount, uid: Long, html: String): String? {
        if (html.isBlank()) return null
        val dir = java.io.File(emailWorkspaceRoot(), "previews").apply { mkdirs() }
        val file = java.io.File(
            dir,
            EmailContent.safeFileName("${account.id}-$uid.html")
        )
        file.writeText(EmailContent.sanitizeHtml(html), Charsets.UTF_8)
        // Превью — производные файлы; держим последние 50, чтобы не растим кэш.
        runCatching {
            dir.listFiles()
                ?.filter { it.isFile }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(50)
                ?.forEach { it.delete() }
        }
        return file.absolutePath
    }

    private fun emailWorkspaceRoot(): java.io.File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return java.io.File(base, "workspace/email")
    }

    private fun uniqueFile(dir: java.io.File, name: String): java.io.File {
        var candidate = java.io.File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "")
        var index = 1
        while (candidate.exists()) {
            val next = if (extension.isBlank()) "$base-$index" else "$base-$index.$extension"
            candidate = java.io.File(dir, next)
            index++
        }
        return candidate
    }

    private fun attachmentList(attachments: List<EmailContent.Attachment>): String =
        attachments.joinToString("\n") {
            "${it.index}. ${it.fileName} · ${it.mimeType} · " +
                EmailContent.formatSize(it.size)
        }

    private fun sendEmail(account: EmailAccount, params: Map<String, Any>): SkillResult {
        val to = params["to"]?.toString() ?: return SkillResult.Error(message = "Укажите получателя (to)")
        val subject = params["subject"]?.toString() ?: ""
        val body = params["body"]?.toString() ?: params["content"]?.toString() ?: ""
        
        // If forward_uid is specified, read the original email and use its content as body
        val forwardUid = params["forward_uid"]?.toString()?.toLongOrNull() ?: params["fwd_uid"]?.toString()?.toLongOrNull()
        val finalBody = if (forwardUid != null && body.isBlank()) {
            try {
                val fwdStore = connectStore(account)
                try {
                    val fwdInbox = fwdStore.getFolder("INBOX")
                    fwdInbox.open(Folder.READ_ONLY)
                    val originalMsg = (fwdInbox as? javax.mail.UIDFolder)?.getMessageByUID(forwardUid)
                    if (originalMsg != null) {
                        val fwdContent = getTextContent(originalMsg)
                        val fwdFrom = InternetAddress.toString(originalMsg.from)
                        val fwdSubject = originalMsg.subject ?: "(без темы)"
                        val fwdDate = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()).format(originalMsg.receivedDate ?: originalMsg.sentDate)
                        "---------- Forwarded message ----------\nFrom: $fwdFrom\nDate: $fwdDate\nSubject: $fwdSubject\n\n$fwdContent"
                    } else body
                } finally { try { fwdStore.close() } catch (_: Exception) { } }
            } catch (_: Exception) { body }
        } else body

        // Вложения проверяем ДО отправки: письмо без обещанного файла хуже ошибки.
        val attachmentPaths = params["file_path"]?.toString()
            ?: params["attachment_paths"]?.toString()
            ?: params["attachments"]?.toString()
            ?: ""
        val requestedAttachments = attachmentPaths
            .split(",", ";", "\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val resolvedAttachments = requestedAttachments.map { path ->
            resolveFilePath(path)
                ?: return SkillResult.Error(
                    message = "Вложение не найдено: $path",
                    details = "Письмо не отправлено, чтобы не отправить его без файла."
                )
        }

        val props = Properties().apply {
            put("mail.smtp.host", account.smtpServer)
            put("mail.smtp.port", account.smtpPort.toString())
            put("mail.smtp.auth", "true")
            put("mail.smtp.ssl.enable", account.useSSL.toString())
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "15000")
            put("mail.smtp.socketFactory.port", account.smtpPort.toString())
            put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory")
            put("mail.smtp.ssl.checkserveridentity", "false")
            put("mail.smtp.ssl.trust", "*")
        }

        val session = Session.getInstance(props, object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication {
                return PasswordAuthentication(account.username, account.password)
            }
        })

        val msg = MimeMessage(session).apply {
            setFrom(InternetAddress(account.username))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(to))
            setSubject(subject, "UTF-8")
            sentDate = java.util.Date()
            
            if (resolvedAttachments.isEmpty()) {
                // Без вложений — простой текст
                setText(body, "UTF-8")
            } else {
                // С вложениями — multipart/mixed
                val multipart = MimeMultipart("mixed")

                val bodyPart = MimeBodyPart()
                bodyPart.setText(body, "UTF-8")
                multipart.addBodyPart(bodyPart)

                for (resolved in resolvedAttachments) {
                    try {
                        val attachPart = MimeBodyPart()
                        attachPart.attachFile(resolved)
                        attachPart.fileName = resolved.name
                        multipart.addBodyPart(attachPart)
                        Log.d("EMAIL_ATTACH", "Attached: ${resolved.absolutePath}")
                    } catch (e: Exception) {
                        Log.e("EMAIL_ATTACH", "Failed to attach ${resolved.absolutePath}: ${e.message}")
                        return SkillResult.Error(
                            message = "Не удалось прикрепить файл: ${resolved.name}",
                            details = e.message
                        )
                    }
                }

                setContent(multipart)
            }
        }

        try {
            Transport.send(msg)
            Log.d("EMAIL_SEND", "Success: to=$to subject=$subject")
        } catch (e: Exception) {
            val errMsg = "SMTP error: ${e.message ?: "Unknown"} (${e.javaClass.simpleName})"
            Log.e("EMAIL_SEND", errMsg)
            return SkillResult.Error(message = errMsg)
        }

        val attachMsg = if (resolvedAttachments.isEmpty()) {
            ""
        } else {
            "\n📎 Вложений: ${resolvedAttachments.size} — " +
                resolvedAttachments.joinToString(", ") { it.name }
        }
        return SkillResult.Success(
            message = "✅ Письмо отправлено на $to\n📌 Тема: $subject$attachMsg",
            data = mapOf(
                "sent" to true,
                "to" to to,
                "subject" to subject,
                "attachments" to resolvedAttachments.joinToString(",") { it.absolutePath }
            ),
            responseType = ResponseType.TEXT
        )
    }

    /**
     * Ищет файл в нескольких возможных расположениях.
     * 1. Прямой путь (абсолютный или относительный)
     * 2. filesDir/filePath
     * 3. externalFilesDir/workspace/filePath
     * 4. filesDir/workspace/filePath
     * 5. Рекурсивный поиск по имени в workspace
     */
    private fun resolveFilePath(filePath: String): java.io.File? {
        // 1. Как есть
        var f = java.io.File(filePath)
        if (f.exists() && f.isFile) return f
        
        // 2. filesDir + filePath
        f = java.io.File(context.filesDir, filePath)
        if (f.exists() && f.isFile) return f
        
        // 3. externalFilesDir + /workspace/ + filePath
        val extDir = context.getExternalFilesDir(null)
        if (extDir != null) {
            f = java.io.File(extDir, "workspace/$filePath")
            if (f.exists() && f.isFile) return f
            
            // 4. externalFilesDir + filePath
            f = java.io.File(extDir, filePath)
            if (f.exists() && f.isFile) return f
        }
        
        // 5. filesDir + /workspace/ + filePath
        f = java.io.File(context.filesDir, "workspace/$filePath")
        if (f.exists() && f.isFile) return f
        
        // 6. Рекурсивный поиск по имени файла в workspace
        val workspaceDirs = listOfNotNull(
            java.io.File(context.filesDir, "workspace"),
            extDir?.let { java.io.File(it, "workspace") }
        )
        for (dir in workspaceDirs) {
            if (dir.exists() && dir.isDirectory) {
                val found = dir.walkTopDown().find { it.isFile && it.name == filePath }
                if (found != null) return found
            }
        }
        
        return null
    }

    private fun getTextContent(msg: Message): String {
        return try {
            val raw = getRawContent(msg)
            // Strip HTML tags for readability
            val noHtml = raw.replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
                .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
                .replace(Regex("<[^>]+>"), "")
                .replace(Regex("&[a-z]+;"), " ")
                .replace(Regex("&amp;"), "&")
                .replace(Regex("&lt;"), "<")
                .replace(Regex("&gt;"), ">")
                .replace(Regex("\\s+"), " ")
                .replace(Regex("&#(\\d+);")) { match -> match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value }
            .replace(Regex("&#x([0-9a-fA-F]+);")) { match -> match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value }
            .replace(Regex("[\u200B-\u200F\u2028-\u202F\u2800\u00A0\u2000-\u200A\u205F\u3000]")) { " " }
            .trim()
            noHtml.ifBlank { "(содержимое только в формате HTML)" }
        } catch (_: Exception) { "(не удалось прочитать содержимое)" }
    }

    private fun getRawContent(msg: Message): String {
        val content = msg.content
        return when (content) {
            is String -> content
            is Multipart -> {
                val sb = StringBuilder()
                for (i in 0 until content.count) {
                    val part = content.getBodyPart(i)
                    try {
                        sb.append(part.content.toString())
                    } catch (_: Exception) { }
                }
                sb.toString()
            }
            else -> content.toString()
        }
    }
}