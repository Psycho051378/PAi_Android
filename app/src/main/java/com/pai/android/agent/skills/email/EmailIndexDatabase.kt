package com.pai.android.agent.skills.email

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Отдельная база для почтового кэша. Не трогаем основную pai_database:
 * индекс можно потерять и пересобрать без миграций пользовательских данных.
 */
@Database(
    entities = [EmailEnvelopeEntity::class, EmailSyncStateEntity::class],
    version = 1,
    exportSchema = false
)
abstract class EmailIndexDatabase : RoomDatabase() {

    abstract fun emailIndexDao(): EmailIndexDao

    companion object {
        private const val NAME = "pai_email_index"

        fun build(context: Context): EmailIndexDatabase =
            Room.databaseBuilder(context.applicationContext, EmailIndexDatabase::class.java, NAME)
                .fallbackToDestructiveMigration()
                .build()
    }
}
