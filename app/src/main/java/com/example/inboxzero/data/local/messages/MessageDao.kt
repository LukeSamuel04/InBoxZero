package com.example.inboxzero.data.local.messages

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {

    // ==========================================
    // 1. 基础写入与幂等防重
    // ==========================================

    /**
     * 幂等插入新消息：
     * 若命中 [MessageEntity.dedupKey] 唯一索引，SQLite 自动忽略重复广播并返回 -1L，防止重复入库与重复调用 AI。
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Update
    suspend fun updateMessage(message: MessageEntity)

    @Delete
    suspend fun deleteMessage(message: MessageEntity)

    @Query("DELETE FROM messages")
    suspend fun clearAllMessages()

    // ==========================================
    // 2. 核心业务响应式数据流 (供 Repository / UI / 统计页订阅)
    // ==========================================

    @Query("SELECT * FROM messages WHERE isArchived = 0 ORDER BY postTime DESC")
    fun getAllActiveMessages(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND isArchived = 0 ORDER BY postTime ASC")
    fun getSessionMessagesFlow(sessionId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE packageName = :packageName AND senderName = :senderName AND messageType = :messageType ORDER BY postTime ASC")
    fun getChatThread(packageName: String, senderName: String, messageType: Int): Flow<List<MessageEntity>>

    @Query("SELECT COUNT(*) FROM messages WHERE isRead = 0 AND isArchived = 0")
    fun getGlobalUnreadCount(): Flow<Int>

    /**
     * 统计洞察页与近 N 天趋势查询 (涵盖未归档与已归档历史消息，命中 postTime 索引)
     */
    @Query("SELECT * FROM messages WHERE postTime >= :sinceMillis ORDER BY postTime ASC")
    fun getMessagesSinceFlow(sinceMillis: Long): Flow<List<MessageEntity>>

    /**
     * 供实验行为日志 (CSV) 全量导出快照读取
     */
    @Query("SELECT * FROM messages ORDER BY postTime ASC")
    suspend fun getAllMessagesSnapshot(): List<MessageEntity>

    // ==========================================
    // 3. 会话级交互状态快操 (双击已读 / 左划归档 / 内联回复 / 一键清杂音 / 人工提权)
    // ==========================================

    @Query("UPDATE messages SET isRead = 1, readAt = :readAt WHERE sessionId = :sessionId AND isRead = 0")
    suspend fun markSessionAsRead(sessionId: String, readAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isRead = 1, readAt = :readAt WHERE sessionId = :sessionId AND isRead = 0 AND aiProcessStatus != 0")
    suspend fun markEvaluatedSessionAsRead(sessionId: String, readAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isRead = 1, readAt = :readAt WHERE sessionId = :sessionId AND isRead = 0 AND aiProcessStatus = 0")
    suspend fun markPendingSessionAsRead(sessionId: String, readAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt WHERE sessionId = :sessionId AND isArchived = 0")
    suspend fun archiveSession(sessionId: String, archivedAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt WHERE sessionId = :sessionId AND isArchived = 0 AND aiProcessStatus != 0")
    suspend fun archiveEvaluatedSession(sessionId: String, archivedAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt WHERE sessionId = :sessionId AND isArchived = 0 AND aiProcessStatus = 0")
    suspend fun archivePendingSession(sessionId: String, archivedAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt WHERE sessionId IN (:sessionIds) AND isArchived = 0")
    suspend fun archiveSessions(sessionIds: List<String>, archivedAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt WHERE sessionId IN (:sessionIds) AND isArchived = 0 AND aiProcessStatus != 0")
    suspend fun archiveEvaluatedSessions(sessionIds: List<String>, archivedAt: Long = System.currentTimeMillis())

    @Query(
        """
        UPDATE messages 
        SET isReplied = 1,
            repliedAt = :now,
            isRead = 1,
            readAt = COALESCE(readAt, :now),
            isArchived = 1,
            archivedAt = :now
        WHERE sessionId = :sessionId AND isArchived = 0
        """
    )
    suspend fun markSessionRepliedAndArchived(
        sessionId: String,
        now: Long = System.currentTimeMillis()
    )

    /**
     * 用户手动点击“移出杂音舱”提权：
     * 仅提升综合生效分 urgencyScore 并标记 isUserPromoted = 1，完整保留原始 aiScore 不被覆盖，便于统计 AI 漏报率。
     */
    @Query(
        """
        UPDATE messages 
        SET urgencyScore = :promotedScore,
            isUserPromoted = 1,
            aiProcessStatus = CASE WHEN aiProcessStatus = 0 THEN 2 ELSE aiProcessStatus END
        WHERE sessionId = :sessionId AND isArchived = 0
        """
    )
    suspend fun promoteSessionPriority(sessionId: String, promotedScore: Int)

    @Query("UPDATE messages SET isRead = 1, readAt = :readAt WHERE packageName = :packageName AND senderName = :senderName AND messageType = :messageType AND isRead = 0")
    suspend fun markThreadAsRead(
        packageName: String,
        senderName: String,
        messageType: Int,
        readAt: Long = System.currentTimeMillis()
    )

    // ==========================================
    // 4. AI 引擎与后续规则/泊松混合算分调度接口
    // ==========================================

    @Query("SELECT * FROM messages WHERE aiProcessStatus = 0 ORDER BY postTime ASC")
    suspend fun getPendingAiMessages(): List<MessageEntity>

    /**
     * 拉取指定会话最近的活跃消息 (供防抖聚合、LLM 上下文拼接与后续泊松突发查询使用)
     */
    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND isArchived = 0 ORDER BY postTime DESC LIMIT :limit")
    suspend fun getRecentSessionMessages(sessionId: String, limit: Int = 10): List<MessageEntity>

    /**
     * 查询指定会话在给定时间窗口内的消息到达数量 (预留给后续泊松过程突发率计算)
     */
    @Query("SELECT COUNT(*) FROM messages WHERE sessionId = :sessionId AND postTime >= :sinceMillis")
    suspend fun countSessionMessagesSince(sessionId: String, sinceMillis: Long): Int

    /**
     * 单条消息评分与摘要回填
     */
    @Query(
        """
        UPDATE messages 
        SET aiProcessStatus = :status,
            aiSummary = :summary,
            aiScore = :aiScore,
            ruleScore = COALESCE(:ruleScore, ruleScore),
            poissonScore = COALESCE(:poissonScore, poissonScore),
            urgencyScore = CASE WHEN isUserPromoted = 1 THEN MAX(COALESCE(urgencyScore, 0), :finalScore) ELSE :finalScore END,
            smartRepliesRaw = :smartRepliesRaw
        WHERE id = :id
        """
    )
    suspend fun updateAiResult(
        id: Long,
        status: Int,
        summary: String?,
        finalScore: Int,
        aiScore: Int? = finalScore,
        ruleScore: Int? = null,
        poissonScore: Int? = null,
        smartRepliesRaw: String? = null
    )

    /**
     * 会话级当前批次评分结果回填：
     * 仅更新当前未读或仍在等待分析 (aiProcessStatus = 0 OR isRead = 0) 的消息，绝不篡改该会话更早期已读历史消息的原始得分；
     * 若用户此前已手动提权 (isUserPromoted = 1)，防止异步晚到的低分结果将其重新拉回杂音舱。
     */
    @Query(
        """
        UPDATE messages 
        SET aiProcessStatus = :status,
            aiSummary = :summary,
            aiScore = :aiScore,
            ruleScore = COALESCE(:ruleScore, ruleScore),
            poissonScore = COALESCE(:poissonScore, poissonScore),
            urgencyScore = CASE WHEN isUserPromoted = 1 THEN MAX(COALESCE(urgencyScore, 0), :finalScore) ELSE :finalScore END,
            smartRepliesRaw = :smartRepliesRaw
        WHERE sessionId = :sessionId 
          AND isArchived = 0 
          AND (aiProcessStatus = 0 OR isRead = 0)
        """
    )
    suspend fun updateSessionAiResult(
        sessionId: String,
        status: Int,
        summary: String?,
        finalScore: Int,
        aiScore: Int? = finalScore,
        ruleScore: Int? = null,
        poissonScore: Int? = null,
        smartRepliesRaw: String? = null
    )
}
