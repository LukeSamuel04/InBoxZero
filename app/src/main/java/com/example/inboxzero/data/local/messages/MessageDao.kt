package com.example.inboxzero.data.local.messages

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class ActiveMailChainProjection(
    val sessionId: String,
    val senderId: String?
)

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

    @Query(
        """
        SELECT * FROM messages m
        WHERE m.isArchived = 1
          AND NOT EXISTS (
              SELECT 1 FROM messages active
              WHERE active.sessionId = m.sessionId AND active.isArchived = 0
          )
        ORDER BY COALESCE(m.archivedAt, m.postTime) DESC, m.postTime DESC
        """
    )
    fun getAllArchivedMessages(): Flow<List<MessageEntity>>

    @Query(
        """
        SELECT COUNT(DISTINCT m.sessionId) FROM messages m
        WHERE m.isArchived = 1
          AND NOT EXISTS (
              SELECT 1 FROM messages active
              WHERE active.sessionId = m.sessionId AND active.isArchived = 0
          )
        """
    )
    fun getArchivedSessionCount(): Flow<Int>

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND isArchived = 0 ORDER BY postTime ASC")
    fun getSessionMessagesFlow(sessionId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE packageName = :packageName AND senderName = :senderName AND messageType = :messageType ORDER BY postTime ASC")
    fun getChatThread(packageName: String, senderName: String, messageType: Int): Flow<List<MessageEntity>>

    @Query("SELECT COUNT(*) FROM messages WHERE isRead = 0 AND isArchived = 0")
    fun getGlobalUnreadCount(): Flow<Int>

    /**
     * 动态发现手机近期实际收到过通知的应用包名列表（供黑白名单规则管理页一键展示已捕获应用胶囊，免手输包名）
     */
    @Query("SELECT packageName FROM messages GROUP BY packageName ORDER BY MAX(postTime) DESC LIMIT 40")
    fun getRecentDistinctPackagesFlow(): Flow<List<String>>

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

    /**
     * 按主键游标分页顺序扫描全量消息（覆盖未归档与已归档），规避超大数据量下单次 CursorWindow 内存峰值
     */
    @Query("SELECT * FROM messages WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getMessagesPageByIdAsc(afterId: Long, limit: Int = 250): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun getTotalMessageCount(): Int

    @Query("SELECT * FROM messages WHERE id IN (:ids)")
    suspend fun getMessagesByIds(ids: List<Long>): List<MessageEntity>

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteMessagesByIds(ids: List<Long>)

    /**
     * 检查某个统一会话键下是否已确认属于真人单聊（存在 `messageType = 1` 且从未出现过 `messageType = 2` 群证据），
     * 供离线无 `tickerText` 时保护已知单聊好友发带冒号句子不被误切发言人。
     */
    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM messages WHERE sessionId = :convSessionId AND messageType = 1 LIMIT 1)
           AND NOT EXISTS(SELECT 1 FROM messages WHERE sessionId = :convSessionId AND messageType = 2 LIMIT 1)
        """
    )
    suspend fun hasConfirmedPrivateSession(convSessionId: String): Boolean

    /**
     * 当应用在后台离线走厂商推送（`shortcutId == null`）时，桥接回已建立的同窗口标题 `pkg|sc|<shortcutId>` 会话
     * （同时覆盖未归档与已归档历史会话，确保从归档复活时 100% 沿用原 sessionId 不断链）
     */
    @Query(
        """
        SELECT sessionId FROM messages
        WHERE packageName = :packageName
          AND sessionId LIKE (:packageName || '|sc|%')
          AND (groupName = :canonicalTitle OR title = :canonicalTitle)
        ORDER BY isArchived ASC, postTime DESC
        LIMIT 1
        """
    )
    suspend fun findLatestActiveShortcutSessionForTitle(
        packageName: String,
        canonicalTitle: String
    ): String?

    /**
     * 按前缀查找同包名下的 `conv` 会话（供动态群人数后缀 `研发群` <-> `研发群(38)` 查库对齐，支持已归档群复活对齐）
     */
    @Query(
        """
        SELECT sessionId FROM messages
        WHERE packageName = :packageName
          AND sessionId LIKE (:sessionPrefix || '%')
        GROUP BY sessionId
        ORDER BY MIN(isArchived) ASC, MAX(postTime) DESC
        LIMIT 8
        """
    )
    suspend fun findMatchingConvSessionsByPrefix(
        packageName: String,
        sessionPrefix: String
    ): List<String>

    /**
     * 15 秒级跨通道重复广播幂等查重（过滤荣耀/小米/vivo 系统推送网关数秒内的重复投递）
     */
    @Query(
        """
        SELECT id FROM messages
        WHERE sessionId = :sessionId
          AND senderName = :senderName
          AND content = :content
          AND ABS(postTime - :postTime) <= :windowMillis
        LIMIT 1
        """
    )
    suspend fun findRecentIdenticalMessageId(
        sessionId: String,
        senderName: String,
        content: String,
        postTime: Long,
        windowMillis: Long = 15_000L
    ): Long?

    /**
     * 查询指定会话在极短时间窗 (`[minPostTime, maxPostTime]`) 内的未归档消息（供吸收钉钉同秒“给你发来一条消息”废话占位符）
     */
    @Query(
        """
        SELECT * FROM messages
        WHERE sessionId = :sessionId
          AND isArchived = 0
          AND postTime BETWEEN :minPostTime AND :maxPostTime
        ORDER BY postTime DESC
        """
    )
    suspend fun findActiveSessionMessagesInWindow(
        sessionId: String,
        minPostTime: Long,
        maxPostTime: Long
    ): List<MessageEntity>

    /**
     * 钉钉系统通知冷启动换壳查重（覆盖未归档与已归档）：匹配同包名近 24h 内正文完全一致的系统通知
     */
    @Query(
        """
        SELECT * FROM messages
        WHERE packageName = :packageName
          AND messageType = 3
          AND postTime >= :sinceMillis
          AND content = :content
        ORDER BY postTime DESC
        LIMIT 1
        """
    )
    suspend fun findRecentMatchingSystemNotice(
        packageName: String,
        content: String,
        sinceMillis: Long
    ): MessageEntity?

    /**
     * 精确匹配邮件回复链（覆盖未归档与近窗已归档记录，确保阶段 B 已归档邮件收到 Re: 回复复活时沿用同一 sessionId）：
     */
    @Query(
        """
        SELECT sessionId FROM messages
        WHERE packageName = :packageName
          AND postTime >= :sinceMillis
          AND (senderId = :rootMarker OR senderId = :replyMarker)
        ORDER BY isArchived ASC, postTime DESC
        LIMIT 1
        """
    )
    suspend fun findLatestActiveMailChainSessionId(
        packageName: String,
        rootMarker: String,
        replyMarker: String,
        sinceMillis: Long = 0L
    ): String?

    /**
     * 读取指定邮箱包名下的邮件回复链轻量候选集（覆盖未归档与已归档记录，供跨省电状态 `default_mailbox` 回退匹配与归档复活）
     */
    @Query(
        """
        SELECT sessionId, senderId FROM messages
        WHERE packageName = :packageName
          AND postTime >= :sinceMillis
          AND senderId IS NOT NULL
        ORDER BY isArchived ASC, postTime DESC
        LIMIT 120
        """
    )
    suspend fun getActiveMailChainCandidates(
        packageName: String,
        sinceMillis: Long = 0L
    ): List<ActiveMailChainProjection>

    /**
     * 邮箱客户端本地换壳重刷幂等查重（同时覆盖未归档与已归档记录）：
     * 当 QQ邮箱等应用在冷启动时把收件箱存量未读邮件通过本地通道 (`local = 1` / `NO_SOUND_VIBRATE`) 批量重刷进通知栏时，
     * 若近 [sinceMillis] 内已捕获过同包名+同发件人+同纯主题+同清洗内容的记录，直接命中并返回原 `sessionId` 静默忽略，
     * 防止重复入库、倒序裂卡以及已归档推广邮件重新弹出。
     */
    @Query(
        """
        SELECT sessionId FROM messages
        WHERE packageName = :packageName
          AND postTime >= :sinceMillis
          AND LOWER(senderName) = LOWER(:senderName)
          AND LOWER(COALESCE(groupName, '')) = LOWER(:groupName)
          AND content = :content
        ORDER BY postTime DESC
        LIMIT 1
        """
    )
    suspend fun findRecentMatchingEmailSessionId(
        packageName: String,
        senderName: String,
        groupName: String,
        content: String,
        sinceMillis: Long
    ): String?

    // ==========================================
    // 3. 会话级交互状态快操 (双击已读 / 左划归档 / 内联回复 / 一键清杂音 / 人工提权)
    // ==========================================

    @Query("UPDATE messages SET isRead = 1, readAt = :readAt WHERE sessionId = :sessionId AND isArchived = 0 AND isRead = 0")
    suspend fun markSessionAsRead(sessionId: String, readAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isRead = 1, readAt = :readAt WHERE sessionId = :sessionId AND isArchived = 0 AND isRead = 0 AND aiProcessStatus != 0")
    suspend fun markEvaluatedSessionAsRead(sessionId: String, readAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isRead = 1, readAt = :readAt WHERE sessionId = :sessionId AND isArchived = 0 AND isRead = 0 AND aiProcessStatus = 0")
    suspend fun markPendingSessionAsRead(sessionId: String, readAt: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt, archiveMethod = :archiveMethod WHERE sessionId = :sessionId AND isArchived = 0")
    suspend fun archiveSession(
        sessionId: String,
        archivedAt: Long = System.currentTimeMillis(),
        archiveMethod: Int = ArchiveMethodCode.MANUAL_SWIPE
    )

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt, archiveMethod = :archiveMethod WHERE sessionId = :sessionId AND isArchived = 0 AND aiProcessStatus != 0")
    suspend fun archiveEvaluatedSession(
        sessionId: String,
        archivedAt: Long = System.currentTimeMillis(),
        archiveMethod: Int = ArchiveMethodCode.MANUAL_SWIPE
    )

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt, archiveMethod = :archiveMethod WHERE sessionId = :sessionId AND isArchived = 0 AND aiProcessStatus = 0")
    suspend fun archivePendingSession(
        sessionId: String,
        archivedAt: Long = System.currentTimeMillis(),
        archiveMethod: Int = ArchiveMethodCode.MANUAL_SWIPE
    )

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt, archiveMethod = :archiveMethod WHERE sessionId IN (:sessionIds) AND isArchived = 0")
    suspend fun archiveSessions(
        sessionIds: List<String>,
        archivedAt: Long = System.currentTimeMillis(),
        archiveMethod: Int = ArchiveMethodCode.MANUAL_SWIPE
    )

    @Query("UPDATE messages SET isArchived = 1, archivedAt = :archivedAt, archiveMethod = :archiveMethod WHERE sessionId IN (:sessionIds) AND isArchived = 0 AND aiProcessStatus != 0")
    suspend fun archiveEvaluatedSessions(
        sessionIds: List<String>,
        archivedAt: Long = System.currentTimeMillis(),
        archiveMethod: Int = ArchiveMethodCode.VAULT_BATCH_CLEAR
    )

    @Query("SELECT COUNT(DISTINCT sessionId) FROM messages WHERE isArchived = 0")
    suspend fun countActiveUnarchivedSessions(): Int

    @Query(
        """
        UPDATE messages
        SET isArchived = 1,
            archivedAt = :archivedAt,
            archiveMethod = :archiveMethod,
            aiProcessStatus = CASE WHEN aiProcessStatus = 0 THEN 2 ELSE aiProcessStatus END
        WHERE isArchived = 0
        """
    )
    suspend fun archiveAllActiveMessagesForModeSwitch(
        archivedAt: Long = System.currentTimeMillis(),
        archiveMethod: Int = ArchiveMethodCode.MODE_SWITCH_RESET
    ): Int

    @Query(
        """
        UPDATE messages
        SET aiProcessStatus = 0
        WHERE id = :messageId AND urgencyScore IS NULL
        """
    )
    suspend fun markUnscoredMessagePendingForAi(messageId: Long)

    /**
     * 当 AI 语义引擎从关闭切为开启（例如阶段 B -> 阶段 C）时：
     * 将当前主看板所有未归档且尚无 AI 评分 (`urgencyScore IS NULL`) 的留存消息原子置为待分析态 (`aiProcessStatus = 0`)，
     * 完整保留其入库时的 `isBaselineSnapshot` 与原始 `postTime` 不变。
     */
    @Query(
        """
        UPDATE messages
        SET aiProcessStatus = 0
        WHERE isArchived = 0
          AND urgencyScore IS NULL
          AND aiProcessStatus != 0
        """
    )
    suspend fun enqueueAllUnscoredActiveMessagesForAi(): Int

    /**
     * 取消归档并将会话恢复至首页看板：
     * - 重置 `isArchived = 0, archivedAt = NULL` 并保持已读态，无缝并回首页同 sessionId 会话；
     * - 若恢复的是早已过期的短效验证码金卡，安全归入“已过期的登录验证”折叠栏；
     * - 若用户在归档库内刚刚手动将其改判为“即时 (tier=4)”，赋予满额 30s 置顶倒计时。
     */
    @Query(
        """
        UPDATE messages
        SET isArchived = 0,
            archivedAt = NULL,
            archiveMethod = 0,
            isRead = 1,
            readAt = COALESCE(readAt, :now),
            expireAt = CASE
                WHEN userFeedbackState = 2 AND userTargetTier = 4 THEN :freshInstantExpireAt
                ELSE expireAt
            END,
            isExpiredDemoted = CASE
                WHEN userFeedbackState = 2 AND userTargetTier = 4 THEN 0
                WHEN isTimeSensitive = 1 AND (expireAt IS NULL OR expireAt <= :now) THEN 1
                ELSE isExpiredDemoted
            END,
            urgencyScore = CASE
                WHEN userFeedbackState = 2 AND userTargetTier = 4 THEN 100
                WHEN isTimeSensitive = 1 AND (expireAt IS NULL OR expireAt <= :now) AND userFeedbackState != 2 THEN :expiredDemotedScore
                ELSE urgencyScore
            END
        WHERE sessionId = :sessionId AND isArchived = 1
        """
    )
    suspend fun restoreArchivedSession(
        sessionId: String,
        now: Long = System.currentTimeMillis(),
        freshInstantExpireAt: Long = now + 180_000L,
        expiredDemotedScore: Int = 15
    )

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND isArchived = 1 ORDER BY postTime DESC LIMIT :limit")
    suspend fun getRecentArchivedSessionMessages(sessionId: String, limit: Int = 10): List<MessageEntity>

    @Query(
        """
        UPDATE messages
        SET userFeedbackState = 1,
            userTargetTier = NULL,
            feedbackAt = :now,
            isUserPromoted = 0,
            urgencyScore = COALESCE(aiScore, urgencyScore),
            isTimeSensitive = aiInitialIsAuth,
            isExpiredDemoted = CASE
                WHEN aiInitialIsAuth = 1 AND (expireAt IS NULL OR expireAt <= :now) THEN 1
                ELSE 0
            END
        WHERE sessionId = :sessionId AND isArchived = 1 AND aiProcessStatus != 0
        """
    )
    suspend fun confirmArchivedSessionAiAccurate(
        sessionId: String,
        now: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE messages
        SET userFeedbackState = 2,
            userTargetTier = :targetTier,
            feedbackAt = :now,
            urgencyScore = :targetScore,
            isUserPromoted = CASE WHEN :targetTier >= 2 THEN 1 ELSE 0 END,
            isTimeSensitive = :isInstantTier,
            expireAt = :expireAt,
            isExpiredDemoted = 0,
            extractedCode = COALESCE(:extractedCode, extractedCode)
        WHERE sessionId = :sessionId AND isArchived = 1 AND aiProcessStatus != 0
        """
    )
    suspend fun applyArchivedSessionTierCorrection(
        sessionId: String,
        targetTier: Int,
        targetScore: Int,
        isInstantTier: Boolean,
        expireAt: Long?,
        extractedCode: String?,
        now: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE messages
        SET userFeedbackState = 0,
            userTargetTier = NULL,
            feedbackAt = NULL,
            isUserPromoted = 0,
            urgencyScore = COALESCE(aiScore, urgencyScore, 50),
            isTimeSensitive = aiInitialIsAuth,
            isExpiredDemoted = CASE
                WHEN aiInitialIsAuth = 1 AND (expireAt IS NULL OR expireAt <= :now) THEN 1
                ELSE 0
            END
        WHERE sessionId = :sessionId AND isArchived = 1 AND aiProcessStatus != 0
        """
    )
    suspend fun resetArchivedSessionFeedback(
        sessionId: String,
        now: Long = System.currentTimeMillis()
    )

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
     * 用户显式点击 [✓ 准] 确认 AI 评分准确：
     * 若此前曾滑块改判过，同步恢复 AI 原始分数与原始验证状态，并将 userFeedbackState 记为 1 (ACCURATE)。
     */
    @Query(
        """
        UPDATE messages
        SET userFeedbackState = 1,
            userTargetTier = NULL,
            feedbackAt = :now,
            isUserPromoted = 0,
            urgencyScore = COALESCE(aiScore, urgencyScore),
            isTimeSensitive = aiInitialIsAuth,
            isExpiredDemoted = CASE
                WHEN aiInitialIsAuth = 1 AND expireAt IS NOT NULL AND expireAt <= :now THEN 1
                ELSE 0
            END
        WHERE sessionId = :sessionId AND isArchived = 0 AND aiProcessStatus != 0
        """
    )
    suspend fun confirmSessionAiAccurate(
        sessionId: String,
        now: Long = System.currentTimeMillis()
    )

    /**
     * 用户通过五档磁吸滑块改判重要度档位（支持反复重拉原地覆盖，不产生重复脏记录，且完整保留原始 aiScore 与 aiInitialIsAuth）：
     */
    @Query(
        """
        UPDATE messages
        SET userFeedbackState = 2,
            userTargetTier = :targetTier,
            feedbackAt = :now,
            urgencyScore = :targetScore,
            isUserPromoted = CASE WHEN :targetTier >= 2 THEN 1 ELSE 0 END,
            isTimeSensitive = :isInstantTier,
            expireAt = :expireAt,
            isExpiredDemoted = 0,
            extractedCode = COALESCE(:extractedCode, extractedCode)
        WHERE sessionId = :sessionId AND isArchived = 0 AND aiProcessStatus != 0
        """
    )
    suspend fun applySessionTierCorrection(
        sessionId: String,
        targetTier: Int,
        targetScore: Int,
        isInstantTier: Boolean,
        expireAt: Long?,
        extractedCode: String?,
        now: Long = System.currentTimeMillis()
    )

    /**
     * 撤销用户反馈（恢复未评价状态及 AI 原始打分与分类）
     */
    @Query(
        """
        UPDATE messages
        SET userFeedbackState = 0,
            userTargetTier = NULL,
            feedbackAt = NULL,
            isUserPromoted = 0,
            urgencyScore = COALESCE(aiScore, urgencyScore, 50),
            isTimeSensitive = aiInitialIsAuth,
            isExpiredDemoted = CASE
                WHEN aiInitialIsAuth = 1 AND expireAt IS NOT NULL AND expireAt <= :now THEN 1
                ELSE 0
            END
        WHERE sessionId = :sessionId AND isArchived = 0 AND aiProcessStatus != 0
        """
    )
    suspend fun resetSessionFeedback(
        sessionId: String,
        now: Long = System.currentTimeMillis()
    )

    /**
     * 当用户手动将卡片调至“即时验证”档位并收起卡片时，刷新满额 30s 置顶倒计时窗口
     */
    @Query(
        """
        UPDATE messages
        SET expireAt = :newExpireAt,
            isExpiredDemoted = 0,
            urgencyScore = 100
        WHERE sessionId = :sessionId AND isArchived = 0 AND isTimeSensitive = 1
        """
    )
    suspend fun refreshSessionInstantExpireAt(
        sessionId: String,
        newExpireAt: Long
    )

    /**
     * 将看板实测查看/操作毫秒数累加至该会话最新一条代表消息上（防止多消息会话在聚合求和时重复乘算）
     */
    @Query(
        """
        UPDATE messages
        SET viewDurationMs = viewDurationMs + :deltaMs
        WHERE id = (
            SELECT id FROM messages
            WHERE sessionId = :sessionId
            ORDER BY postTime DESC, id DESC
            LIMIT 1
        )
        """
    )
    suspend fun addSessionViewDurationMs(
        sessionId: String,
        deltaMs: Long
    )

    @Transaction
    suspend fun addBatchSessionViewDurations(deltasBySessionId: Map<String, Long>) {
        for ((sessionId, deltaMs) in deltasBySessionId) {
            if (sessionId.isNotBlank() && deltaMs > 0L) {
                addSessionViewDurationMs(sessionId = sessionId, deltaMs = deltaMs)
            }
        }
    }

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
     * 拉取当前所有未归档的活跃消息快照（按时间升序，供黑白名单规则增删改开关后的毫秒级全盘无损重算使用）
     */
    @Query("SELECT * FROM messages WHERE isArchived = 0 ORDER BY postTime ASC")
    suspend fun getAllActiveMessagesSnapshot(): List<MessageEntity>

    /**
     * 查询最近指定时间窗口内处于离线降级状态 (`aiProcessStatus = 3`) 且未被人工滑块改判的活跃会话 ID：
     * 按会话最新消息倒序排列，并按用户设定的单次补评上限 [limit] 定量封顶。
     */
    @Query(
        """
        SELECT sessionId FROM messages
        WHERE isArchived = 0
          AND aiProcessStatus = 3
          AND userFeedbackState != 2
          AND postTime >= :sinceMillis
        GROUP BY sessionId
        ORDER BY MAX(postTime) DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentDegradedActiveSessionIds(
        sinceMillis: Long,
        limit: Int = 25
    ): List<String>

    /**
     * 阶段 1 硬来源黑名单（拉黑联系人/群组/整包应用）0ms 前置短路直通落盘 (`status = 2`)
     */
    @Query(
        """
        UPDATE messages
        SET aiProcessStatus = 2,
            ruleScore = :score,
            poissonScore = COALESCE(:poissonScore, poissonScore),
            urgencyScore = CASE WHEN userFeedbackState = 2 THEN COALESCE(urgencyScore, :score) ELSE :score END
        WHERE sessionId = :sessionId
          AND isArchived = 0
          AND aiProcessStatus = 0
        """
    )
    suspend fun shortCircuitPendingSessionByRule(
        sessionId: String,
        score: Int,
        poissonScore: Int? = null
    )

    /**
     * 规则增删改开关时，原地刷新未归档活跃会话的生效总分与规则分（严格保护 `aiScore` 原判与 `userFeedbackState = 2` 手动改判）
     */
    @Query(
        """
        UPDATE messages
        SET aiProcessStatus = :status,
            ruleScore = :ruleScore,
            urgencyScore = :finalScore
        WHERE sessionId = :sessionId
          AND isArchived = 0
          AND aiProcessStatus != 0
          AND userFeedbackState != 2
        """
    )
    suspend fun updateActiveSessionRescoredResult(
        sessionId: String,
        status: Int,
        finalScore: Int,
        ruleScore: Int
    )

    /**
     * 拉取指定会话最近的活跃消息 (供防抖聚合、LLM 上下文拼接与后续泊松突发查询使用)
     */
    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND isArchived = 0 ORDER BY postTime DESC LIMIT :limit")
    suspend fun getRecentSessionMessages(sessionId: String, limit: Int = 10): List<MessageEntity>

    /**
     * 只读拉取同 `sessionId` 在近 [sinceMillis] 时间窗内已归档的消息（供复活对话补齐 8 条 AI 滑动窗口历史语境，不反归档旧行）
     */
    @Query(
        """
        SELECT * FROM messages
        WHERE sessionId = :sessionId
          AND isArchived = 1
          AND postTime >= :sinceMillis
          AND postTime <= :beforeOrAtMillis
        ORDER BY postTime DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentArchivedSessionContext(
        sessionId: String,
        sinceMillis: Long,
        beforeOrAtMillis: Long,
        limit: Int
    ): List<MessageEntity>

    @Query(
        """
        SELECT * FROM messages
        WHERE sessionId IN (:sessionIds)
          AND isArchived = 1
          AND postTime >= :sinceMillis
        ORDER BY postTime ASC
        """
    )
    suspend fun getArchivedContextForSessionsSince(
        sessionIds: List<String>,
        sinceMillis: Long
    ): List<MessageEntity>

    /**
     * 查询指定活跃未归档会话在给定时间窗口内的消息到达数量 (严格过滤 `isArchived = 0`，防跨归档周期突发率串扰)
     */
    @Query("SELECT COUNT(*) FROM messages WHERE sessionId = :sessionId AND isArchived = 0 AND postTime >= :sinceMillis")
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
     * 强时效金色卡片到期自动退火降级：
     * 将已到达 [nowMillis] 截止时间的未归档强时效消息标记为 `isExpiredDemoted = 1`，并将综合分下调至噪音区间 [demotedScore]，
     * 使其平滑退下置顶位并自动收折进底部杂音收纳舱。
     */
    @Query(
        """
        UPDATE messages 
        SET isExpiredDemoted = 1,
            urgencyScore = :demotedScore
        WHERE isTimeSensitive = 1 
          AND isExpiredDemoted = 0 
          AND expireAt IS NOT NULL 
          AND expireAt <= :nowMillis
          AND isArchived = 0
        """
    )
    suspend fun demoteExpiredTimeSensitiveMessages(
        nowMillis: Long = System.currentTimeMillis(),
        demotedScore: Int = 15
    ): Int

    /**
     * 会话级当前批次评分结果回填：
     * 仅更新当前未读或仍在等待分析 (aiProcessStatus = 0 OR isRead = 0) 的消息；
     * 同时支持由大模型语义补抓识别到的无数字码登录确认请求，升格为强时效金色卡片。
     */
    @Query(
        """
        UPDATE messages 
        SET aiProcessStatus = :status,
            appCategory = COALESCE(:resolvedCategoryCode, appCategory),
            aiSummary = :summary,
            aiScore = :aiScore,
            spamConfidence = COALESCE(:spamConfidence, spamConfidence),
            aiInitialIsAuth = CASE WHEN :isTimeSensitive = 1 THEN 1 ELSE aiInitialIsAuth END,
            ruleScore = COALESCE(:ruleScore, ruleScore),
            poissonScore = COALESCE(:poissonScore, poissonScore),
            urgencyScore = CASE WHEN userFeedbackState = 2 THEN COALESCE(urgencyScore, :finalScore) ELSE :finalScore END,
            smartRepliesRaw = :smartRepliesRaw,
            isTimeSensitive = CASE WHEN :isTimeSensitive = 1 THEN 1 ELSE isTimeSensitive END,
            expireAt = COALESCE(expireAt, :expireAt),
            isExpiredDemoted = CASE WHEN :isExpiredDemoted = 1 THEN 1 ELSE isExpiredDemoted END,
            extractedCode = COALESCE(extractedCode, :extractedCode)
        WHERE sessionId = :sessionId 
          AND isArchived = 0 
          AND (aiProcessStatus = 0 OR aiProcessStatus = 3 OR isRead = 0)
        """
    )
    suspend fun updateSessionAiResult(
        sessionId: String,
        status: Int,
        summary: String?,
        finalScore: Int,
        aiScore: Int? = finalScore,
        spamConfidence: Float? = null,
        ruleScore: Int? = null,
        poissonScore: Int? = null,
        smartRepliesRaw: String? = null,
        isTimeSensitive: Boolean = false,
        expireAt: Long? = null,
        isExpiredDemoted: Boolean = false,
        extractedCode: String? = null,
        resolvedCategoryCode: Int? = null
    )

    @Query("UPDATE messages SET appCategory = :categoryCode WHERE sessionId = :sessionId AND isArchived = 0")
    suspend fun syncActiveSessionCategory(sessionId: String, categoryCode: Int)

    /**
     * 按 `(packageName, systemKey)` 查询近期历史消息：
     * - 供隐私隐藏消息执行零猜测同槽位单会话溯源（要求该槽位历史仅唯一绑定单一 `sessionId`，防 QQ 共享槽位误合）；
     * - 供人脸解锁后系统在同 `systemKey` 补发明文时原地替换早先的临时脱敏占位行；
     * - 供系统状态栏通知消除 (`onNotificationRemoved`) 时定位并自动将纯盲盒空壳卡标为已读。
     */
    @Query(
        """
        SELECT * FROM messages
        WHERE packageName = :packageName
          AND systemKey = :systemKey
        ORDER BY postTime DESC
        LIMIT :limit
        """
    )
    suspend fun findRecentMessagesBySystemKey(
        packageName: String,
        systemKey: String,
        limit: Int = 8
    ): List<MessageEntity>

    /**
     * 跨归档状态读取指定 `sessionId` 的近期消息（覆盖未归档与已归档）：
     * 供归并回老群/老联系人的脱敏通知在早先明文已归档时，依然能 100% 继承该历史会话的优先级分数。
     */
    @Query(
        """
        SELECT * FROM messages
        WHERE sessionId = :sessionId
        ORDER BY postTime DESC
        LIMIT :limit
        """
    )
    suspend fun findLatestMessagesForSessionAnyState(
        sessionId: String,
        limit: Int = 15
    ): List<MessageEntity>

    /**
     * 仅针对当前待处理 (`aiProcessStatus = 0`) 的隐私隐藏占位消息执行 0-Token 本地落分，
     * 绝不覆盖同会话内早先明文消息已保存的 `aiSummary` 与 `aiScore`。
     */
    @Query(
        """
        UPDATE messages
        SET aiProcessStatus = 2,
            appCategory = COALESCE(:resolvedCategoryCode, appCategory),
            urgencyScore = CASE WHEN userFeedbackState = 2 THEN COALESCE(urgencyScore, :finalScore) ELSE :finalScore END,
            ruleScore = :ruleScore
        WHERE sessionId = :sessionId
          AND isArchived = 0
          AND aiProcessStatus IN (0, 3)
        """
    )
    suspend fun evaluatePendingPrivacyRedactedMessages(
        sessionId: String,
        finalScore: Int,
        ruleScore: Int,
        resolvedCategoryCode: Int? = null
    )

    /**
     * 纯隐私盲盒空壳卡在满 3 分钟超时或被标为已读/消除后，从高优分平滑退回低优分 (`24`)
     */
    @Query(
        """
        UPDATE messages
        SET urgencyScore = :lowScore
        WHERE sessionId = :sessionId
          AND isArchived = 0
          AND userFeedbackState != 2
          AND COALESCE(urgencyScore, 78) > :lowScore
        """
    )
    suspend fun demotePrivacyBlindBoxScore(
        sessionId: String,
        lowScore: Int = 24
    ): Int
}
