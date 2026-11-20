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
     * 2 = 本地规则直通 / 强时效 0ms 瞬时卡片 / Baseline 模式免分析
     * 3 = 网络异常 / 降级本地评分
     */
    val aiProcessStatus: Int = 0,
    val urgencyScore: Int? = null,         // 最终综合生效总分 (0..100)，UI 渲染与排序唯一读取口径
    val aiScore: Int? = null,              // 纯 LLM 原始语义评分 (0..100)
    val ruleScore: Int? = null,            // 本地规则直通或加减分
    val poissonScore: Int? = null,         // 预留：泊松过程突发到达率评分
    val aiSummary: String? = null,         // LLM 一句话精炼无焦虑摘要
    val smartRepliesRaw: String? = null,   // 以换行符分隔存储快捷回复短语
    val isTimeSensitive: Boolean = false,  // 是否为验证码、登录确认等强时效即时消息
    val expireAt: Long? = null,            // 强时效金色置顶的绝对过期毫秒时间戳
    val extractedCode: String? = null,     // 提取出的数字验证码或驿站取件码
    val isExpiredDemoted: Boolean = false  // 倒计时结束后是否已完成退火降级进折叠栏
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
    val isBaselineSnapshot: Boolean = false,
    val thresholdSnapshot: Int = 40
)

// ==========================================
// 核心业务热宽表 (Hot Wide Table v4)
// ==========================================

@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["dedupKey"], unique = true),
        Index(value = ["sessionId", "isArchived", "postTime"]),
        Index(value = ["isArchived", "postTime"]),
        Index(value = ["isTimeSensitive", "isExpiredDemoted", "expireAt"]),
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
    val interactionState: InteractionState = InteractionState()
)
