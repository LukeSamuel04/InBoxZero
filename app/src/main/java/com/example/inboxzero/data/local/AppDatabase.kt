package com.example.inboxzero.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.inboxzero.data.local.messages.MessageDao
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.local.rawlogs.RawLogDao

@Database(
    entities = [
        MessageEntity::class,
        NotificationRawLogEntity::class
    ],
    version = 6, // 已升级至 v6：InteractionState 新增 viewDurationMs 毫秒级真实卡片查看与扫视遥测字段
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
                    .build()

                INSTANCE = instance
                instance
            }
        }
    }
}
