package com.example.inboxzero.data.local.rawlogs

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RawLogDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRawLog(log: NotificationRawLogEntity): Long

    @Query("SELECT * FROM notification_raw_logs WHERE messageId = :messageId ORDER BY rawLogId DESC LIMIT 1")
    suspend fun getRawLogByMessageId(messageId: Long): NotificationRawLogEntity?

    @Query("SELECT * FROM notification_raw_logs WHERE packageName = :packageName ORDER BY postTime DESC LIMIT :limit")
    suspend fun getRecentRawLogsByPackage(packageName: String, limit: Int = 50): List<NotificationRawLogEntity>

    @Query("SELECT * FROM notification_raw_logs ORDER BY postTime DESC LIMIT :limit")
    suspend fun getRecentRawLogs(limit: Int = 100): List<NotificationRawLogEntity>

    /**
     * 按独立自增主键 [rawLogId] 游标小批量分页扫描全表原始通知抓包（同时覆盖阶段 A `messageId IS NULL` 与阶段 B/C 记录）
     */
    @Query("SELECT * FROM notification_raw_logs WHERE rawLogId > :afterRawLogId ORDER BY rawLogId ASC LIMIT :limit")
    suspend fun getRawLogsPageByIdAsc(afterRawLogId: Long, limit: Int = 80): List<NotificationRawLogEntity>

    @Query("SELECT COUNT(*) FROM notification_raw_logs")
    suspend fun getTotalRawLogCount(): Int

    /**
     * 冷库 30 天全量滚动保留策略：默认保留最近 30 天且不超过 25,000 条抓包快照，确保 15 天实验全程 0 丢失
     */
    @Query(
        """
        DELETE FROM notification_raw_logs 
        WHERE postTime < :expireBeforeMillis 
           OR rawLogId NOT IN (
               SELECT rawLogId FROM notification_raw_logs ORDER BY postTime DESC, rawLogId DESC LIMIT :keepCount
           )
        """
    )
    suspend fun pruneOldRawLogs(
        expireBeforeMillis: Long,
        keepCount: Int = 25_000
    )

    @Query("DELETE FROM notification_raw_logs")
    suspend fun clearAllRawLogs()
}
