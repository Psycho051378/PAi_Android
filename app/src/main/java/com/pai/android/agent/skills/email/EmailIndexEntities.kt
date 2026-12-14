package com.pai.android.agent.skills.email

import androidx.room.Entity
import androidx.room.Index

/**
 * Заголовок письма в локальном индексе. Тело не храним: для чтения всё равно
 * нужен IMAP, а для списков и дайджеста достаточно конверта.
 */
@Entity(
    tableName = "email_envelopes",
    primaryKeys = ["accountId", "folder", "uid"],
    indices = [
        Index(value = ["accountId", "folder"]),
        Index(value = ["receivedAt"]),
        Index(value = ["searchText"])
    ]
)
data class EmailEnvelopeEntity(
    val accountId: String,
    val folder: String,
    val uid: Long,
    val messageId: String = "",
    val subject: String = "",
    val subjectLower: String = "",
    val fromName: String = "",
    val fromAddress: String = "",
    val fromLower: String = "",
    val receivedAt: Long = 0L,
    val sentAt: Long = 0L,
    val seen: Boolean = false,
    val flagged: Boolean = false,
    val hasAttachments: Boolean = false,
    val size: Long = 0L,
    val searchText: String = "",
    val updatedAt: Long = 0L
)

@Entity(
    tableName = "email_sync_state",
    primaryKeys = ["accountId", "folder"]
)
data class EmailSyncStateEntity(
    val accountId: String,
    val folder: String,
    val uidValidity: Long = 0L,
    val lastUid: Long = 0L,
    val lastSyncAt: Long = 0L,
    val messageCount: Int = 0
)
