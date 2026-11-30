package com.example.inboxzero.data.local.rawlogs

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RawLogDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRawLog(log: NotificationRawLogEntity)

    @Query("SELECT * FROM notification_raw_logs WHERE messageId = :messageId LIMIT 1")
    suspend fun getRawLogByMessageId(messageId: Long): NotificationRawLogEntity?

    @Query("SELECT * FROM notification_raw_logs WHERE packageName = :packageName ORDER BY postTime DESC LIMIT :limit")
    suspend fun getRecentRawLogsByPackage(packageName: String, limit: Int = 50): List<NotificationRawLogEntity>

    @Query("SELECT * FROM notification_raw_logs ORDER BY postTime DESC LIMIT :limit")
    suspend fun getRecentRawLogs(limit: Int = 100): List<NotificationRawLogEntity>

    /**
     * 冷库滚动淘汰策略：仅保留最近 [keepCount] 条且晚于 [expireBeforeMillis] 的抓包快照，防止长期运行占满磁盘
     */
    @Query(
        """
        DELETE FROM notification_raw_logs 
        WHERE postTime < :expireBeforeMillis 
           OR messageId NOT IN (
               SELECT messageId FROM notification_raw_logs ORDER BY postTime DESC LIMIT :keepCount
           )
        """
    )
    suspend fun pruneOldRawLogs(
        expireBeforeMillis: Long,
        keepCount: Int = 1000
    )

    @Query("DELETE FROM notification_raw_logs")
    suspend fun clearAllRawLogs()
}
