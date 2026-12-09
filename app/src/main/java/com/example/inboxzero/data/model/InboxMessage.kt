package com.example.inboxzero.data.model

/**
 * 纯数据实体：所有消息解析后的最终标准归宿。
 * 它是隔绝底层数据库和系统通知的“通用货币”，负责在 Parser、Scheduler、Repository 和 UI 之间安全流转。
 *
 * 注：原始系统 Bundle 抓包日志 (rawDataLog) 已彻底移出此热流转模型，
 * 仅在解析管线入口处通过 [com.example.inboxzero.core.notificationlistening.parser.ParsedNotification] 旁路写入独立冷库表。
 */
data class InboxMessage(
    // ==========================================
    // 1. 基础通知内容
    // ==========================================
    val id: Long = 0L,                // 数据库物理行主键 (未落盘前默认为 0)
    val systemKey: String,            // 系统通知的唯一凭证 (sbn.key)
    val packageName: String,
    val appCategory: Int = AppCategory.fromPackageName(packageName).code,
    val postTime: Long,
    val title: String,
    val content: String,

    /**
     * 附件类型标识：
     * 0 = 无附件 (纯文本)
     * 1 = 图片
     * 2 = 语音
     */
    val attachmentType: Int = 0,

    // ==========================================
    // 2. 逻辑分组信息 (对应底层数据库的 SenderInfo)
    // ==========================================

    /**
     * 消息类型：
     * 1 = 单聊 (Private)
     * 2 = 群聊 (Group)
     * 3 = 系统/服务通知 (System)
     */
    val messageType: Int = 1,
    val isMentioned: Boolean = false,
    val groupName: String? = null,
    val senderName: String = "",
    val senderId: String? = null,
    val shortcutId: String? = null,
    /**
     * 标记该通知是否由邮箱客户端在冷启动/前台同步时对收件箱存量未读邮件执行的「本地换壳重刷」
     * （如 QQ邮箱携带 `extras.local = 1` 或 `channelId = NO_SOUND_VIBRATE`），供入库层执行跨时段幂等防重与倒序合卡。
     */
    val isLocalResync: Boolean = false
)
