package com.pai.android.agent.skills

import android.content.Context
import com.pai.android.agent.Intent
import com.pai.android.agent.Skill
import com.pai.android.agent.SkillResult
import com.pai.android.agent.ResponseType
import com.pai.android.agent.skills.home.security.SecretCipher
import com.pai.android.agent.skills.email.EmailQueryParser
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
        "Check, search, read and send email via IMAP/SMTP. email_list accepts structured " +
            "filters: date_from/date_to (YYYY-MM-DD), sender, subject, unread_only, folder, " +
            "account_id, plus natural-language periods. Headers are MIME-decoded."

    // Account JSON is encrypted with the Android Keystore before it reaches SharedPreferences.
    // Legacy plaintext values are migrated on first read.
    private val prefs by lazy {
        context.getSharedPreferences("email_accounts", Context.MODE_PRIVATE)
    }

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
        accounts.removeAll { it.id == account.id }
        accounts.add(account)
        saveAccounts(accounts)
    }

    fun removeAccount(id: String) {
        val accounts = getAccounts().toMutableList()
        accounts.removeAll { it.id == id }
        saveAccounts(accounts)
    }

    fun getAccount(id: String): EmailAccount? = getAccounts().find { it.id == id }

    fun listAccounts(): List<EmailAccount> = getAccounts()

    override suspend fun execute(params: Map<String, Any>): SkillResult = withContext(Dispatchers.IO) {
        try {
            val command = EmailCommands.from(params)
            val allAccounts = getAccounts()
            val accountSelector = (params["account_id"] ?: params["account"])
                ?.toString()?.trim().orEmpty()
            val account = if (accountSelector.isBlank()) {
                allAccounts.firstOrNull()
            } else {
                allAccounts.firstOrNull {
                    it.id.equals(accountSelector, ignoreCase = true) ||
                        it.displayName.equals(accountSelector, ignoreCase = true) ||
                        it.username.equals(accountSelector, ignoreCase = true)
                } ?: allAccounts.firstOrNull()
            }

            if (account == null) {
                return@withContext SkillResult.Error(
                    message = "Email not configured. Add an account: Skills > Email Client > Settings."
                )
            }

            when (command) {
                EmailCommands.CHECK -> checkEmail(account, params)
                EmailCommands.LIST -> listEmails(account, params)
                EmailCommands.READ -> readEmail(account, params)
                EmailCommands.SEND -> sendEmail(account, params)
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

    private fun checkEmail(account: EmailAccount, params: Map<String, Any>): SkillResult {
        val query = params["query"]?.toString().orEmpty()
        if (EmailQueryParser.parsePeriod(query, Date()) != null) {
            return listEmails(account, params)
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

    private fun listEmails(account: EmailAccount, params: Map<String, Any>): SkillResult {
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
            val inbox = store.getFolder("INBOX")
            inbox.open(Folder.READ_ONLY)

            val msg: javax.mail.Message = try {
                (inbox as? javax.mail.UIDFolder)?.getMessageByUID(uid)
            } catch (_: Exception) { null } ?: run {
                val pos = uid.toInt()
                if (pos < 1 || pos > inbox.messageCount) {
                    return@readEmail SkillResult.Error(message = "Письмо #$uid не найдено")
                }
                inbox.getMessage(pos)
            }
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

            // Get content
            val content = getTextContent(msg)

            val sb = StringBuilder()
            sb.appendLine("📄 **Письмо [UID=$uid]**")
            sb.appendLine("📅 $dateStr")
            sb.appendLine("📤 От: $from")
            sb.appendLine("📥 Кому: $to")
            sb.appendLine("📌 Тема: $subject")
            sb.appendLine()
            sb.appendLine("```")
            sb.appendLine(content.take(5000))
            sb.appendLine("```")

            inbox.close(false)
            return SkillResult.Success(message = sb.toString(), responseType = ResponseType.TEXT)
        } finally {
            try { store.close() } catch (_: Exception) { }
        }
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