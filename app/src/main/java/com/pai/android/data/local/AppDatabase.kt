package com.pai.android.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.pai.android.data.model.ActionAuditEntity
import com.pai.android.data.model.AgentStepEntity
import com.pai.android.data.model.AgentTaskEntity
import com.pai.android.data.model.Attachment
import com.pai.android.data.model.Chat
import com.pai.android.data.model.DailyMemory
import com.pai.android.data.model.DailyMemoryTermEntity
import com.pai.android.data.model.FactExtractionJobEntity
import com.pai.android.data.model.GraphAlias
import com.pai.android.data.model.GraphAttribute
import com.pai.android.data.model.GraphEntity
import com.pai.android.data.model.GraphQueryPlanCache
import com.pai.android.data.model.GraphRelation
import com.pai.android.data.model.MemoryTermEntity
import com.pai.android.data.model.Message
import com.pai.android.data.model.PermanentMemory
import com.pai.android.data.model.ProviderSettings
import com.pai.android.data.model.QueryAnalysisResult
import com.pai.android.data.model.RagChunkEntity
import com.pai.android.data.model.RagDocumentEntity
import com.pai.android.data.model.Role
import com.pai.android.data.model.Summary
import com.pai.android.data.model.WebSearchSettings
import com.pai.android.data.model.GeoTask
import com.pai.android.data.model.ManufacturerAuth
import com.pai.android.data.model.SmartHomeDevice
import com.pai.android.data.model.SmartHomeNetwork

/**
 * Основная база данных приложения.
 */
@Database(
    entities = [
        Chat::class,
        Message::class,
        ProviderSettings::class,
        Role::class,
        Attachment::class,
        WebSearchSettings::class,
        DailyMemory::class,
        PermanentMemory::class,
        Summary::class,
        QueryAnalysisResult::class,
        GeoTask::class,
        SmartHomeNetwork::class,
        SmartHomeDevice::class,
        ManufacturerAuth::class,
        AgentTaskEntity::class,
        AgentStepEntity::class,
        MemoryTermEntity::class,
        DailyMemoryTermEntity::class,
        FactExtractionJobEntity::class,
        GraphEntity::class,
        GraphAlias::class,
        GraphRelation::class,
        GraphAttribute::class,
        GraphQueryPlanCache::class,
        ActionAuditEntity::class,
        RagDocumentEntity::class,
        RagChunkEntity::class
    ],
    version = 30,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    
    abstract fun chatDao(): ChatDao
    
    abstract fun messageDao(): MessageDao
    
    abstract fun providerSettingsDao(): ProviderSettingsDao
    
    abstract fun roleDao(): RoleDao
    
    abstract fun attachmentDao(): AttachmentDao
    
    abstract fun webSearchSettingsDao(): WebSearchSettingsDao
    
    abstract fun memoryDao(): MemoryDao
    
    abstract fun summaryDao(): SummaryDao

    abstract fun geoTaskDao(): GeoTaskDao

    abstract fun smartHomeDao(): SmartHomeDao

    abstract fun manufacturerAuthDao(): ManufacturerAuthDao

    abstract fun agentTaskDao(): AgentTaskDao

    abstract fun memorySupportDao(): MemorySupportDao

    abstract fun memoryGraphDao(): MemoryGraphDao

    abstract fun actionAuditDao(): ActionAuditDao

    abstract fun ragDao(): RagDao

    companion object {
        const val DATABASE_NAME = "pai_database"
    }
}

// ════════════════════ MIGRATIONS ════════════════════

// Миграция с версии 1 на 2: пересоздание таблицы provider_settings
private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("DROP TABLE IF EXISTS provider_settings")
        database.execSQL("""
            CREATE TABLE provider_settings (
                id TEXT PRIMARY KEY NOT NULL,
                provider TEXT NOT NULL,
                apiKey TEXT,
                baseUrl TEXT,
                modelName TEXT,
                isDefault INTEGER NOT NULL DEFAULT 0,
                isEnabled INTEGER NOT NULL DEFAULT 1,
                metadata TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
        """)
    }
}

// Миграция с версии 2 на 3: гарантированное обновление схемы (destructive)
private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("DROP TABLE IF EXISTS provider_settings")
        database.execSQL("""
            CREATE TABLE provider_settings (
                id TEXT PRIMARY KEY NOT NULL,
                provider TEXT NOT NULL,
                apiKey TEXT,
                baseUrl TEXT,
                modelName TEXT,
                isDefault INTEGER NOT NULL DEFAULT 0,
                isEnabled INTEGER NOT NULL DEFAULT 1,
                metadata TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
        """)
    }
}

// Миграция с версии 3 на 4: финальное обновление для UUID
private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("DROP TABLE IF EXISTS provider_settings")
        database.execSQL("""
            CREATE TABLE provider_settings (
                id TEXT PRIMARY KEY NOT NULL,
                provider TEXT NOT NULL,
                apiKey TEXT,
                baseUrl TEXT,
                modelName TEXT,
                isDefault INTEGER NOT NULL DEFAULT 0,
                isEnabled INTEGER NOT NULL DEFAULT 1,
                metadata TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
        """)
    }
}

// Миграция с версии 4 на 5: добавление таблицы roles и поля roleId в chats
private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("""
            CREATE TABLE roles (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                description TEXT,
                systemPrompt TEXT NOT NULL,
                temperature REAL,
                maxTokens INTEGER,
                createdAt INTEGER NOT NULL,
                isDefault INTEGER NOT NULL DEFAULT 0
            )
        """)
        database.execSQL("ALTER TABLE chats ADD COLUMN roleId TEXT")
    }
}

// Миграция с версии 5 на 6: добавление таблицы attachments
private val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("""
            CREATE TABLE attachments (
                id TEXT PRIMARY KEY NOT NULL,
                messageId TEXT NOT NULL,
                type TEXT NOT NULL,
                fileName TEXT NOT NULL,
                mimeType TEXT NOT NULL,
                contentBase64 TEXT,
                localPath TEXT,
                fileSize INTEGER NOT NULL DEFAULT 0,
                metadata TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                FOREIGN KEY (messageId) REFERENCES messages(id) ON DELETE CASCADE
            )
        """)
        database.execSQL("CREATE INDEX idx_attachments_messageId ON attachments (messageId)")
    }
}

// Миграция с версии 6 на 7: добавление таблицы веб-поиска
private val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("""
            CREATE TABLE web_search_settings (
                id TEXT PRIMARY KEY NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 0,
                provider TEXT NOT NULL,
                google_api_key TEXT,
                google_search_engine_id TEXT,
                tavily_api_key TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """)
        database.execSQL("""
            INSERT INTO web_search_settings (id, enabled, provider, created_at, updated_at)
            VALUES ('web_search_settings', 0, 'GOOGLE', ?, ?)
        """, arrayOf(System.currentTimeMillis(), System.currentTimeMillis()))
    }
}

// Миграция с версии 7 на 8: добавление таблиц памяти
private val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("""
            CREATE TABLE daily_memory (
                id TEXT PRIMARY KEY NOT NULL,
                date TEXT NOT NULL UNIQUE,
                content TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                tags TEXT NOT NULL DEFAULT ''
            )
        """)
        database.execSQL("CREATE UNIQUE INDEX index_daily_memory_date ON daily_memory (date)")
        database.execSQL("""
            CREATE TABLE permanent_memory (
                id TEXT PRIMARY KEY NOT NULL,
                category TEXT NOT NULL,
                key TEXT NOT NULL,
                value TEXT NOT NULL,
                confidence REAL NOT NULL DEFAULT 0.8,
                sourceChatId TEXT,
                sourceMessageId TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
        """)
        database.execSQL("CREATE INDEX index_permanent_memory_category ON permanent_memory (category)")
        database.execSQL("CREATE INDEX index_permanent_memory_key ON permanent_memory (key)")
        database.execSQL("CREATE INDEX index_permanent_memory_confidence ON permanent_memory (confidence)")
        database.execSQL("CREATE UNIQUE INDEX index_permanent_memory_category_key ON permanent_memory (category, key)")
    }
}

// Миграция с версии 8 на 9: исправление индекса daily_memory
private val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("DROP INDEX IF EXISTS idx_daily_memory_date")
        database.execSQL("CREATE UNIQUE INDEX index_daily_memory_date ON daily_memory (date)")
    }
}

// Миграция с версии 9 на 10: исправление имён индексов permanent_memory
private val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("DROP INDEX IF EXISTS idx_permanent_memory_category")
        database.execSQL("DROP INDEX IF EXISTS idx_permanent_memory_key")
        database.execSQL("DROP INDEX IF EXISTS idx_permanent_memory_confidence")
        database.execSQL("DROP INDEX IF EXISTS idx_permanent_memory_category_key")
        database.execSQL("CREATE INDEX index_permanent_memory_category ON permanent_memory (category)")
        database.execSQL("CREATE INDEX index_permanent_memory_key ON permanent_memory (key)")
        database.execSQL("CREATE INDEX index_permanent_memory_confidence ON permanent_memory (confidence)")
        database.execSQL("CREATE UNIQUE INDEX index_permanent_memory_category_key ON permanent_memory (category, key)")
    }
}

// Миграция с версии 10 на 11: окончательное исправление всех индексов памяти
private val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("DROP INDEX IF EXISTS idx_daily_memory_date")
        database.execSQL("DROP INDEX IF EXISTS index_daily_memory_date")
        database.execSQL("CREATE UNIQUE INDEX index_daily_memory_date ON daily_memory (date)")
        val oldIndexes = listOf(
            "idx_permanent_memory_category", "idx_permanent_memory_key",
            "idx_permanent_memory_confidence", "idx_permanent_memory_category_key",
            "index_permanent_memory_category", "index_permanent_memory_key",
            "index_permanent_memory_confidence", "index_permanent_memory_category_key"
        )
        oldIndexes.forEach { indexName ->
            database.execSQL("DROP INDEX IF EXISTS $indexName")
        }
        database.execSQL("CREATE INDEX index_permanent_memory_category ON permanent_memory (category)")
        database.execSQL("CREATE INDEX index_permanent_memory_key ON permanent_memory (key)")
        database.execSQL("CREATE INDEX index_permanent_memory_confidence ON permanent_memory (confidence)")
        database.execSQL("CREATE UNIQUE INDEX index_permanent_memory_category_key ON permanent_memory (category, key)")
        println("✅ MIGRATION_10_11: Индексы памяти исправлены")
    }
}

// Миграция с версии 11 на 12: полное пересоздание таблиц памяти с правильной схемой
private val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_11_12: Начинаем полное пересоздание таблиц памяти")
        database.execSQL("DROP TABLE IF EXISTS daily_memory")
        database.execSQL("DROP TABLE IF EXISTS permanent_memory")
        database.execSQL("""
            CREATE TABLE daily_memory (
                id TEXT PRIMARY KEY NOT NULL,
                date TEXT NOT NULL,
                content TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                tags TEXT NOT NULL DEFAULT ''
            )
        """)
        database.execSQL("CREATE UNIQUE INDEX index_daily_memory_date ON daily_memory (date)")
        database.execSQL("""
            CREATE TABLE permanent_memory (
                id TEXT PRIMARY KEY NOT NULL,
                category TEXT NOT NULL,
                key TEXT NOT NULL,
                value TEXT NOT NULL,
                confidence REAL NOT NULL DEFAULT 0.8,
                sourceChatId TEXT,
                sourceMessageId TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
        """)
        database.execSQL("CREATE INDEX index_permanent_memory_category ON permanent_memory (category)")
        database.execSQL("CREATE INDEX index_permanent_memory_key ON permanent_memory (key)")
        database.execSQL("CREATE INDEX index_permanent_memory_confidence ON permanent_memory (confidence)")
        database.execSQL("CREATE UNIQUE INDEX index_permanent_memory_category_key ON permanent_memory (category, key)")
        println("✅ MIGRATION_11_12: Таблицы памяти полностью пересозданы с правильной схемой")
    }
}

// Миграция с версии 12 на 13: добавление таблицы суммаризаций
private val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_12_13: Добавляем таблицу суммаризаций")
        database.execSQL("""
            CREATE TABLE summaries (
                id TEXT PRIMARY KEY NOT NULL,
                chatId TEXT NOT NULL,
                type TEXT NOT NULL,
                content TEXT NOT NULL,
                messageIds TEXT NOT NULL,
                compressionRatio REAL NOT NULL DEFAULT 1.0,
                createdAt INTEGER NOT NULL,
                tags TEXT NOT NULL DEFAULT '',
                qualityScore REAL
            )
        """)
        database.execSQL("CREATE INDEX index_summaries_chatId ON summaries (chatId)")
        database.execSQL("CREATE INDEX index_summaries_type ON summaries (type)")
        database.execSQL("CREATE INDEX index_summaries_createdAt ON summaries (createdAt)")
        println("✅ MIGRATION_12_13: Таблица summaries создана")
    }
}

// Миграция с версии 13 на 14: добавление полей scope, tags, metadata в permanent_memory
private val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_13_14: Добавляем поля scope, tags, metadata в permanent_memory")
        database.execSQL("""
            CREATE TABLE permanent_memory_new (
                id TEXT PRIMARY KEY NOT NULL,
                category TEXT NOT NULL,
                key TEXT NOT NULL,
                value TEXT NOT NULL,
                confidence REAL NOT NULL DEFAULT 0.8,
                scope TEXT NOT NULL DEFAULT 'user',
                tags TEXT,
                metadata TEXT,
                sourceChatId TEXT,
                sourceMessageId TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
        """)
        database.execSQL("""
            INSERT INTO permanent_memory_new 
            (id, category, key, value, confidence, sourceChatId, sourceMessageId, createdAt, updatedAt)
            SELECT id, category, key, value, confidence, sourceChatId, sourceMessageId, createdAt, updatedAt
            FROM permanent_memory
        """)
        database.execSQL("DROP TABLE permanent_memory")
        database.execSQL("ALTER TABLE permanent_memory_new RENAME TO permanent_memory")
        database.execSQL("CREATE INDEX index_permanent_memory_category ON permanent_memory (category)")
        database.execSQL("CREATE INDEX index_permanent_memory_key ON permanent_memory (key)")
        database.execSQL("CREATE INDEX index_permanent_memory_confidence ON permanent_memory (confidence)")
        database.execSQL("CREATE INDEX index_permanent_memory_scope ON permanent_memory (scope)")
        database.execSQL("CREATE INDEX index_permanent_memory_tags ON permanent_memory (tags)")
        database.execSQL("CREATE UNIQUE INDEX index_permanent_memory_category_key ON permanent_memory (category, key)")
        database.execSQL("CREATE UNIQUE INDEX index_permanent_memory_scope_category_key ON permanent_memory (scope, category, key)")
        println("✅ MIGRATION_13_14: Поля scope, tags, metadata добавлены в permanent_memory")
    }
}

// Миграция с версии 14 на 15: добавление таблицы кэша анализа запросов
private val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_14_15: Создаём таблицу query_analysis_cache для AI-анализа запросов")
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS query_analysis_cache (
                query TEXT PRIMARY KEY NOT NULL,
                keywords TEXT,
                suggested_keys TEXT,
                suggested_categories TEXT,
                suggested_scope TEXT NOT NULL DEFAULT 'user',
                confidence REAL NOT NULL DEFAULT 0.0,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER NOT NULL
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS index_query_analysis_created_at ON query_analysis_cache (created_at)")
        database.execSQL("CREATE INDEX IF NOT EXISTS index_query_analysis_last_used_at ON query_analysis_cache (last_used_at)")
        database.execSQL("CREATE INDEX IF NOT EXISTS index_query_analysis_confidence ON query_analysis_cache (confidence)")
        println("✅ MIGRATION_14_15: Таблица query_analysis_cache создана с индексами")
    }
}

// Миграция с версии 15 на 16: удаление колонки use_web_search из web_search_settings
private val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_15_16: Удаляем колонку use_web_search из web_search_settings")
        database.execSQL("ALTER TABLE web_search_settings DROP COLUMN use_web_search")
        println("✅ MIGRATION_15_16: Колонка use_web_search удалена")
    }
}

// Миграция с версии 16 на 17: добавление новых колонок в provider_settings
private val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_16_17: Добавляем новые колонки в provider_settings")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN max_tokens INTEGER DEFAULT NULL")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN model_max_context INTEGER DEFAULT NULL")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN model_max_output INTEGER DEFAULT NULL")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN thinking_mode_enabled INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN context_management TEXT NOT NULL DEFAULT 'truncate'")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN context_buffer_percent INTEGER NOT NULL DEFAULT 90")
        println("✅ MIGRATION_16_17: Колонки добавлены")
    }
}

// Миграция с версии 17 на 18: добавление колонок use_custom_params, temperature, top_p
private val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_17_18: Добавляем колонки temperature, top_p, use_custom_params")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN use_custom_params INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN temperature REAL DEFAULT NULL")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN top_p REAL DEFAULT NULL")
        println("✅ MIGRATION_17_18: Колонки temperature, top_p, use_custom_params добавлены")
    }
}

// Миграция с версии 18 на 19: добавление таблицы geo_tasks
private val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_18_19: Создаём таблицу geo_tasks")
        database.execSQL("""
            CREATE TABLE geo_tasks (
                id TEXT PRIMARY KEY NOT NULL,
                label TEXT NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                address TEXT,
                radiusMeters INTEGER NOT NULL DEFAULT 300,
                isActive INTEGER NOT NULL DEFAULT 1,
                oneShot INTEGER NOT NULL DEFAULT 1,
                lastTriggeredAt INTEGER,
                lastTriggeredAddress TEXT,
                createdAt INTEGER NOT NULL
            )
        """)
        println("✅ MIGRATION_18_19: Таблица geo_tasks создана")
    }
}

// Миграция с версии 19 на 20: добавление полей локальных моделей в provider_settings
internal val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_19_20: Добавляем поля локальных моделей в provider_settings")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN local_model_enabled INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN local_model_name TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN local_model_downloaded INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN local_model_ready INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN router_mode TEXT NOT NULL DEFAULT 'SIMPLE_LOCAL'")
        println("✅ MIGRATION_19_20: Поля локальных моделей добавлены")
    }
}

// Миграция 20 → 21: Добавляем поле use_gpu_backend
internal val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔨 MIGRATION_20_21: Добавляем поле use_gpu_backend в provider_settings")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN use_gpu_backend INTEGER NOT NULL DEFAULT 1")
        println("✅ MIGRATION_20_21: Поле use_gpu_backend добавлено (по умолчанию GPU)")
    }
}

// Миграция 21 → 22: Добавляем поле auto_unload_seconds
internal val MIGRATION_21_22 = object : Migration(21, 22) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔨 MIGRATION_21_22: Добавляем поле auto_unload_seconds в provider_settings")
        database.execSQL("ALTER TABLE provider_settings ADD COLUMN auto_unload_seconds INTEGER NOT NULL DEFAULT 0")
        println("✅ MIGRATION_21_22: Поле auto_unload_seconds добавлено (0 = никогда)")
    }
}

// Миграция 22 → 23 — удалена, т.к. вызывала расхождение identity hash в Room.
// База пересоздаётся через fallbackToDestructiveMigration при переходе 22→24.
// Новая база создаётся Room'ом напрямую из @Entity аннотаций.

// Миграция 26 → 27: статусы/история фактов, токен-индексы и очередь извлечения
internal val MIGRATION_26_27 = object : Migration(26, 27) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_26_27: Расширяем память (status/history/index/queue)")

        database.execSQL("ALTER TABLE permanent_memory ADD COLUMN status TEXT NOT NULL DEFAULT 'confirmed'")
        database.execSQL("ALTER TABLE permanent_memory ADD COLUMN supersedesId TEXT")
        database.execSQL("ALTER TABLE permanent_memory ADD COLUMN validUntil INTEGER")
        database.execSQL("ALTER TABLE permanent_memory ADD COLUMN extractorVersion TEXT")

        database.execSQL("DROP INDEX IF EXISTS index_permanent_memory_category_key")
        database.execSQL("DROP INDEX IF EXISTS index_permanent_memory_scope_category_key")
        database.execSQL("CREATE INDEX IF NOT EXISTS index_permanent_memory_category_key ON permanent_memory(category, key)")
        database.execSQL("CREATE INDEX IF NOT EXISTS index_permanent_memory_scope_category_key ON permanent_memory(scope, category, key)")
        database.execSQL("CREATE INDEX IF NOT EXISTS index_permanent_memory_status ON permanent_memory(status)")

        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `memory_terms` (
                `factId` TEXT NOT NULL,
                `term` TEXT NOT NULL,
                PRIMARY KEY(`factId`, `term`),
                FOREIGN KEY(`factId`) REFERENCES `permanent_memory`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_terms_term` ON `memory_terms` (`term`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_terms_factId` ON `memory_terms` (`factId`)")

        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `daily_memory_terms` (
                `dailyId` TEXT NOT NULL,
                `term` TEXT NOT NULL,
                PRIMARY KEY(`dailyId`, `term`),
                FOREIGN KEY(`dailyId`) REFERENCES `daily_memory`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_memory_terms_term` ON `daily_memory_terms` (`term`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_memory_terms_dailyId` ON `daily_memory_terms` (`dailyId`)")

        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `fact_extraction_jobs` (
                `id` TEXT NOT NULL,
                `chatId` TEXT NOT NULL,
                `userMessageId` TEXT NOT NULL,
                `assistantMessageId` TEXT NOT NULL,
                `userText` TEXT NOT NULL,
                `assistantText` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `attempts` INTEGER NOT NULL,
                `error` TEXT,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_fact_extraction_jobs_status` ON `fact_extraction_jobs` (`status`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_fact_extraction_jobs_chatId` ON `fact_extraction_jobs` (`chatId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_fact_extraction_jobs_createdAt` ON `fact_extraction_jobs` (`createdAt`)")

        println("✅ MIGRATION_26_27: Память обновлена")
    }
}

// Миграция 27 → 28: граф сущностей, связей и атрибутов памяти
internal val MIGRATION_27_28 = object : Migration(27, 28) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_27_28: Создаём граф памяти")

        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `memory_entities` (
                `id` TEXT NOT NULL,
                `type` TEXT NOT NULL,
                `canonicalName` TEXT NOT NULL,
                `normalizedName` TEXT NOT NULL,
                `gender` TEXT,
                `status` TEXT NOT NULL,
                `confidence` REAL NOT NULL,
                `sourceChatId` TEXT,
                `sourceMessageId` TEXT,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_entities_type` ON `memory_entities` (`type`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_entities_normalizedName` ON `memory_entities` (`normalizedName`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_entities_status` ON `memory_entities` (`status`)")

        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `memory_aliases` (
                `entityId` TEXT NOT NULL,
                `alias` TEXT NOT NULL,
                `normalizedAlias` TEXT NOT NULL,
                `language` TEXT,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`entityId`, `normalizedAlias`)
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_aliases_normalizedAlias` ON `memory_aliases` (`normalizedAlias`)")

        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `memory_relations` (
                `id` TEXT NOT NULL,
                `fromEntityId` TEXT NOT NULL,
                `relationType` TEXT NOT NULL,
                `toEntityId` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `confidence` REAL NOT NULL,
                `qualifiers` TEXT,
                `sourceFactId` TEXT,
                `sourceChatId` TEXT,
                `sourceMessageId` TEXT,
                `supersedesId` TEXT,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_relations_fromEntityId` ON `memory_relations` (`fromEntityId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_relations_toEntityId` ON `memory_relations` (`toEntityId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_relations_relationType` ON `memory_relations` (`relationType`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_relations_status` ON `memory_relations` (`status`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_relations_sourceFactId` ON `memory_relations` (`sourceFactId`)")

        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `memory_attributes` (
                `id` TEXT NOT NULL,
                `entityId` TEXT NOT NULL,
                `key` TEXT NOT NULL,
                `value` TEXT NOT NULL,
                `confidence` REAL NOT NULL,
                `status` TEXT NOT NULL,
                `sourceFactId` TEXT,
                `sourceChatId` TEXT,
                `sourceMessageId` TEXT,
                `extractorVersion` TEXT,
                `supersedesId` TEXT,
                `validUntil` INTEGER,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_attributes_entityId` ON `memory_attributes` (`entityId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_attributes_key` ON `memory_attributes` (`key`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_attributes_status` ON `memory_attributes` (`status`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_attributes_sourceFactId` ON `memory_attributes` (`sourceFactId`)")

        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `memory_query_plans` (
                `query` TEXT NOT NULL,
                `planJson` TEXT NOT NULL,
                `confidence` REAL NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `lastUsedAt` INTEGER NOT NULL,
                PRIMARY KEY(`query`)
            )
        """)

        println("✅ MIGRATION_27_28: Граф памяти создан")
    }
}

// Миграция 28 → 29: локальный журнал решений по действиям агента
internal val MIGRATION_28_29 = object : Migration(28, 29) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_28_29: Создаём журнал действий")
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `action_audit` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `taskId` TEXT NOT NULL,
                `taskName` TEXT NOT NULL,
                `stepId` TEXT,
                `stepTitle` TEXT NOT NULL,
                `skill` TEXT NOT NULL,
                `effect` TEXT NOT NULL,
                `risk` TEXT NOT NULL,
                `group` TEXT NOT NULL,
                `decision` TEXT NOT NULL,
                `reason` TEXT NOT NULL,
                `paramsPreview` TEXT NOT NULL
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_action_audit_createdAt` ON `action_audit` (`createdAt`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_action_audit_taskId` ON `action_audit` (`taskId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_action_audit_decision` ON `action_audit` (`decision`)")
        println("✅ MIGRATION_28_29: Журнал действий создан")
    }
}

// Миграция 29 → 30: локальный индекс документов и заметок (RAG)
internal val MIGRATION_29_30 = object : Migration(29, 30) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_29_30: Создаём локальный RAG-индекс")
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `rag_documents` (
                `id` TEXT NOT NULL,
                `sourceKey` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `kind` TEXT NOT NULL,
                `mimeType` TEXT,
                `charCount` INTEGER NOT NULL,
                `chunkCount` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
        """)
        database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_rag_documents_sourceKey` ON `rag_documents` (`sourceKey`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_rag_documents_createdAt` ON `rag_documents` (`createdAt`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_rag_documents_kind` ON `rag_documents` (`kind`)")
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `rag_chunks` (
                `id` TEXT NOT NULL,
                `documentId` TEXT NOT NULL,
                `chunkIndex` INTEGER NOT NULL,
                `text` TEXT NOT NULL,
                `searchTerms` TEXT NOT NULL,
                `charCount` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`documentId`) REFERENCES `rag_documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_rag_chunks_documentId` ON `rag_chunks` (`documentId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_rag_chunks_searchTerms` ON `rag_chunks` (`searchTerms`)")
        println("✅ MIGRATION_29_30: RAG-индекс создан")
    }
}

// Миграция 25 → 26: журнал агентных задач и шагов
internal val MIGRATION_25_26 = object : Migration(25, 26) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_25_26: Создаём журнал агентных задач")
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `agent_tasks` (
                `id` TEXT NOT NULL,
                `chatId` TEXT NOT NULL,
                `goal` TEXT NOT NULL,
                `query` TEXT NOT NULL,
                `context` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `planJson` TEXT,
                `answer` TEXT,
                `error` TEXT,
                `idempotencyKey` TEXT,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_tasks_chatId` ON `agent_tasks` (`chatId`)")
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_tasks_status` ON `agent_tasks` (`status`)")
        database.execSQL("""
            CREATE TABLE IF NOT EXISTS `agent_steps` (
                `id` TEXT NOT NULL,
                `taskId` TEXT NOT NULL,
                `stepIndex` INTEGER NOT NULL,
                `title` TEXT NOT NULL,
                `skill` TEXT NOT NULL,
                `paramsJson` TEXT NOT NULL,
                `effect` TEXT NOT NULL,
                `risk` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `attempts` INTEGER NOT NULL,
                `expectation` TEXT NOT NULL,
                `verificationJson` TEXT,
                `observation` TEXT,
                `evidenceJson` TEXT,
                `error` TEXT,
                `startedAt` INTEGER,
                `finishedAt` INTEGER,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`taskId`) REFERENCES `agent_tasks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """)
        database.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_steps_taskId` ON `agent_steps` (`taskId`)")
        println("✅ MIGRATION_25_26: Журнал создан")
    }
}

// Миграция 24 → 25: добавляем таблицу manufacturer_auth + поле deviceConfig в smart_home_devices
internal val MIGRATION_24_25 = object : Migration(24, 25) {
    override fun migrate(database: SupportSQLiteDatabase) {
        println("🔄 MIGRATION_24_25: Добавляем таблицу manufacturer_auth")
        database.execSQL("""
            CREATE TABLE manufacturer_auth (
                manufacturer TEXT PRIMARY KEY NOT NULL,
                displayName TEXT NOT NULL DEFAULT '',
                authType TEXT NOT NULL DEFAULT 'login_password',
                credentials TEXT NOT NULL DEFAULT '{}',
                enabled INTEGER NOT NULL DEFAULT 1,
                lastSynced INTEGER NOT NULL DEFAULT 0
            )
        """)
        println("✅ MIGRATION_24_25: Таблица manufacturer_auth создана")
        println("🔄 MIGRATION_24_25: Добавляем поле deviceConfig в smart_home_devices")
        database.execSQL("ALTER TABLE smart_home_devices ADD COLUMN deviceConfig TEXT NOT NULL DEFAULT '{}'")
        println("✅ MIGRATION_24_25: Поле deviceConfig добавлено")
    }
}
