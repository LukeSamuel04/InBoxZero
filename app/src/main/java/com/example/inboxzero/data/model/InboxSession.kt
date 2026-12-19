package com.example.inboxzero.data.model

/**
 * 看板聚合会话标准实体 (Inbox Session Entity)
 */
data class InboxSession(
    // 1. 基础客观来源信息
    val sessionId: String,
    val packageName: String,
    val appDisplayName: String,
    val appCategory: AppCategory = AppCategory.fromPackageName(packageName),
    val latestPostTime: Long,
    val latestArchivedAt: Long? = null,

    // 2. 发送者与群组信息
    val messageType: Int = 1,         // 1 = 单聊, 2 = 群聊, 3 = 系统/服务通知
    val isMentioned: Boolean = false,
    val groupName: String? = null,
    val senderName: String = "",
    val senderId: String? = null,

    // 3. AI 与混合引擎计算结果 (对应数据库 AiMetadata)
    val isAnalyzing: Boolean = false,
    val isDegradedFallback: Boolean = false,
    val hasEvaluatedScore: Boolean = true,
    val urgencyScore: Int = 0,
    val aiScore: Int? = null,
    val spamConfidence: Float? = null,
    val aiSummary: String? = null,

    // 4. 强时效金色即时卡片专属属性 (验证码 / 登录确认 / 动态口令)
    val isTimeSensitive: Boolean = false,
    val isInstantActive: Boolean = false,  // true = 处于 30s 倒计时置顶期 (莫兰迪金色卡片)
    val isInstantExpired: Boolean = false, // true = 倒计时已归零并自动退火降级进杂音折叠栏
    val expireAtMillis: Long? = null,
    val extractedCode: String? = null,

    // 4b. 系统隐私隐藏通知状态（⚠️ 角标、区间置顶与 3 分钟高优自动降级低优）
    val isPurePrivacyBlindBox: Boolean = false,
    val hasUnreadPrivacyRedaction: Boolean = false,
    val showPrivacyWarningBadge: Boolean = false,
    val isPinnedAtTierTop: Boolean = false,
    val privacyHighTierExpireAtMillis: Long? = null,
    val isLatestMessagePrivacyRedacted: Boolean = false,

    // 5. 聚合消息列表、交互状态与 AI 评分显式反馈状态
    val unreadCount: Int = 1,
    val isRead: Boolean = false,
    val isUserPromoted: Boolean = false,
    val feedbackState: UserFeedbackState = UserFeedbackState.NONE,
    val userTargetTier: FeedbackRatingTier? = null,
    val messages: List<InboxMessage>,
    val canInlineReply: Boolean = true,
    val smartReplies: List<String> = emptyList()
)
