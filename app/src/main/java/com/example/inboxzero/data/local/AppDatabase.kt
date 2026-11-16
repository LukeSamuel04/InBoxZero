package com.example.inboxzero.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.inboxzero.data.local.messages.MessageDao
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.local.rawlogs.RawLogDao
import com.example.inboxzero.data.local.seed.DatabaseSeeder

@Database(
    entities = [
        MessageEntity::class,
        NotificationRawLogEntity::class
    ],
    version = 3, // 已升级至 v3：热宽表 messages + 独立原始抓包冷库 notification_raw_logs 双表分离架构
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao

    abstract fun rawLogDao(): RawLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            val appContext = context.applicationContext
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    "inboxzero_db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .addCallback(
                        object : Callback() {
                            override fun onDestructiveMigration(db: SupportSQLiteDatabase) {
                                super.onDestructiveMigration(db)
                                // 若开发期升级数据库版本号触发破坏性重建，重置播种标记以便重新注入初始种子集
                                DatabaseSeeder.resetSeedFlag(appContext)
                            }
                        }
                    )
                    .build()

                INSTANCE = instance
                instance
            }
        }
    }
}
