package com.pai.android.agent.skills.email

import android.content.Context
import androidx.sqlite.db.SimpleSQLiteQuery

/**
 * Ленивый синглтон индекса: EmailSkill создаётся и из Hilt, и вручную из UI,
 * поэтому держим одно подключение на процесс.
 */
class EmailIndexStore private constructor(context: Context) {

    private val database = EmailIndexDatabase.build(context)
    val dao: EmailIndexDao = database.emailIndexDao()

    suspend fun query(filter: EmailIndexFilter): List<EmailEnvelopeEntity> {
        val spec = EmailIndexQuery.build(filter)
        return dao.query(SimpleSQLiteQuery(spec.sql, spec.args.toTypedArray()))
    }

    companion object {
        @Volatile
        private var instance: EmailIndexStore? = null

        fun get(context: Context): EmailIndexStore =
            instance ?: synchronized(this) {
                instance ?: EmailIndexStore(context.applicationContext).also { instance = it }
            }
    }
}
