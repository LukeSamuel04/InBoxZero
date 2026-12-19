package com.example.inboxzero.data.local.messages

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.inboxzero.data.model.AppCategory

// ==========================================
// 逻辑分组组件 (供 @Embedded 编译期拍平使用，零 JOIN 损耗)
// ==========================================

data class SenderInfo(
    /**
     * 消息类型：
     * 1 = 单聊 (Private)
     * 2 = 群聊 (Group)
     * 3 = 系统/服务通知 (System)
     */
    val messageType: Int,
    val isMentioned: Boolean = false,
    val groupName: String? = null,
    val senderName: String,
    val senderId: String? = null
)

data class AiMetadata(
    /**
     * 评分与分析状态机：
     * 0 = 等待处理 (默认)
     * 1 = AI 分析成功
     * 2 = 本地规则直通 / Baseline 模式免分析
     * 3 = 网络异常 / 降级本地评分
     */
    val aiProcessStatus: Int = 0,
    val urgencyScore: Int? = null,         // 最终综合生效总分 (0..100)，UI 渲染与排序唯一读取口径
    val aiScore: Int? = null,              // 纯 LLM 原始语义评分快照 (0..100，永不被用户改判覆盖)
    val spamConfidence: Float? = null,     // 纯 LLM 原始商业广告/营销号置信度快照 (0.00..1.00，永不被用户改判覆盖)
    val aiInitialIsAuth: Boolean = false,  // 纯 LLM 原始短效验证判定快照 (永不被用户改判覆盖)
    val ruleScore: Int? = null,            // 本地规则直通或加减分
    val poissonScore: Int? = null,         // 预留：泊松过程突发到达率评分
    val aiSummary: String? = null,         // LLM 一句话精炼无焦虑摘要
    val smartRepliesRaw: String? = null,   // 以换行符分隔存储快捷回复短语
    val isTimeSensitive: Boolean = false,  // 当前生效：是否为验证码、登录确认等短效置顶消息
    val expireAt: Long? = null,            // 短效金色置顶的绝对过期毫秒时间戳
    val extractedCode: String? = null,     // 提取出的数字验证码或驿站取件码
    val isExpiredDemoted: Boolean = false  // 倒计时结束后是否已完成退火收纳进过期折叠栏
)

data class InteractionState(
    val isRead: Boolean = false,
    val isArchived: Boolean = false,
    val isStarred: Boolean = false,
    val isUserPromoted: Boolean = false,
    val isReplied: Boolean = false,
    val readAt: Long? = null,
    val repliedAt: Long? = null,
    val archivedAt: Long? = null,
    /**
     * 归档消除方式编码（0=未归档/历史默认, 1=单卡左划归档, 2=收纳舱一键清空杂音, 3=过期短效卡一键清理, 4=工作模式切换台面清场归档）
     */
    val archiveMethod: Int = ArchiveMethodCode.NONE,
    val isBaselineSnapshot: Boolean = false,
    val thresholdSnapshot: Int = 20,
    /** 用户在 InboxZero 看板内对该会话真实产生的有效阅读与交互累计毫秒数（含防发呆截断） */
    val viewDurationMs: Long = 0L
)

object ArchiveMethodCode {
    const val NONE = 0
    const val MANUAL_SWIPE = 1
    const val VAULT_BATCH_CLEAR = 2
    const val EXPIRED_AUTH_CLEAR = 3
    const val MODE_SWITCH_RESET = 4

    fun toLabel(code: Int): String = when (code) {
        NONE -> "NONE"
        MANUAL_SWIPE -> "MANUAL_SWIPE"
        VAULT_BATCH_CLEAR -> "VAULT_BATCH_CLEAR"
        EXPIRED_AUTH_CLEAR -> "EXPIRED_AUTH_CLEAR"
        MODE_SWITCH_RESET -> "MODE_SWITCH_RESET"
        else -> "UNKNOWN_$code"
    }
}

/**
 * 用户显式评分反馈记录 (v5 新增，专供 SFT 微调、DPO 强化学习与本地个性化 RAG 检索)
 */
data class UserFeedbackRecord(
    /**
     * 显式反馈状态：
     * 0 = 未反馈 (NONE)
     * 1 = 确认准确 (ACCURATE)
     * 2 = 滑块改判 (CORRECTED)
     */
    val userFeedbackState: Int = 0,
    /** 用户在五档磁吸滑块选定的目标刻度 (0=杂音, 1=低, 2=中, 3=高, 4=即时；未改判时为 null) */
    val userTargetTier: Int? = null,
    /** 最近一次反馈或修改的毫秒时间戳 */
    val feedbackAt: Long? = null
)

// ==========================================
// 核心业务热宽表 (Hot Wide Table v5)
// ==========================================

@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["dedupKey"], unique = true),
        Index(value = ["sessionId", "isArchived", "postTime"]),
        Index(value = ["isArchived", "postTime"]),
        Index(value = ["isTimeSensitive", "isExpiredDemoted", "expireAt"]),
        Index(value = ["userFeedbackState", "isArchived"]),
        Index(value = ["postTime"]),
        Index(value = ["aiProcessStatus"]),
        Index(value = ["packageName", "messageType"])
    ]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val dedupKey: String,
    val sessionId: String,
    val systemKey: String,
    val packageName: String,
    val appCategory: Int = AppCategory.SERVICE.code,
    val postTime: Long,
    val title: String,
    val content: String,
    val attachmentType: Int = 0,

    @Embedded
    val senderInfo: SenderInfo,

    @Embedded
    val aiMetadata: AiMetadata = AiMetadata(),

    @Embedded
    val interactionState: InteractionState = InteractionState(),

    @Embedded
    val feedbackRecord: UserFeedbackRecord = UserFeedbackRecord()
)
