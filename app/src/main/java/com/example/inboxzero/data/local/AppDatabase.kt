package com.example.inboxzero.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.inboxzero.data.local.messages.MessageDao
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.local.rawlogs.RawLogDao
import com.example.inboxzero.data.local.rules.InterceptRuleEntity
import com.example.inboxzero.data.local.rules.RuleDao

@Database(
    entities = [
        MessageEntity::class,
        NotificationRawLogEntity::class,
        InterceptRuleEntity::class
    ],
    version = 8, // v8：messages 表新增 spamConfidence 营销杂音置信度列（含 v6->v7->v8 全链路无损迁移）
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao

    abstract fun rawLogDao(): RawLogDao

    abstract fun ruleDao(): RuleDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `intercept_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `actionType` INTEGER NOT NULL,
                        `targetType` INTEGER NOT NULL,
                        `matchValue` TEXT NOT NULL,
                        `normalizedMatchKey` TEXT NOT NULL,
                        `displayLabel` TEXT NOT NULL,
                        `scopePackageName` TEXT,
                        `isEnabled` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_intercept_rules_targetType_normalizedMatchKey` ON `intercept_rules` (`targetType`, `normalizedMatchKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_intercept_rules_actionType_isEnabled` ON `intercept_rules` (`actionType`, `isEnabled`)"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `spamConfidence` REAL")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            val appContext = context.applicationContext
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    "inboxzero_db"
                )
                    .addMigrations(MIGRATION_6_7, MIGRATION_7_8)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()

                INSTANCE = instance
                instance
            }
        }
    }
}
