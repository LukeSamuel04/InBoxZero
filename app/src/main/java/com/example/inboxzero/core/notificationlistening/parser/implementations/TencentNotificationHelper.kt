package com.example.inboxzero.core.notificationlistening.parser.implementations

import java.util.Locale

/**
 * 微信与 QQ 共用的底层前缀剥离、动态未读尾巴归一化、群发言人切分与富媒体标签识别器
 *
 * 纯 Kotlin 实现（零 Android 运行时依赖），可直接由 JVM 单元测试对真机抓包样本做 100% 确定性回归校验。
 */
internal object TencentNotificationHelper {

    data class StrippedStatusResult(
        val cleanText: String,
        val hasOfficialAtMe: Boolean,
        val hasMassBroadcast: Boolean,
        val hadUnreadCountPrefix: Boolean
    )

    // 匹配标题末尾的动态未读计数尾巴：
    // - QQ 真机格式: "(2条新消息)", "(100条新消息)", "(100条以上新消息)", "(99+条新消息)", "(3条未读消息)", "（5条新消息）", "(99+)"
    // - 微信/TIM 方括号格式: "[3条]", "[99+条]", "[5条新消息]"
    // 严格锚定未读计数特征，绝不误伤 "2026级计科(1)班"、"研发组(深圳)"、"实验室(302)" 等正常带括号群名。
    private val TRAILING_UNREAD_SUFFIX_REGEX = Regex(
        """(?:\s*[（\(](?:\d+\+?\s*条(?:以上)?(?:新|未读)?(?:消息|通知)?|\d+\+)[）\)]|\s*\[\d+\+?\s*条(?:以上)?(?:新|未读)?(?:消息|通知)?\])+$"""
    )

    // 匹配正文或标题最开头的方括号未读计数前缀：如 "[2条]"、"[3条] "、"[99+条]"
    private val LEADING_UNREAD_PREFIX_REGEX = Regex(
        """^\[\d+\+?\s*条(?:以上)?(?:通知|消息|新消息|未读)?\]\s*"""
    )

    // 匹配微信/QQ 系统级真实 "@我 / 特别关心" 前缀标签（区分于群友之间互相 @他人）
    private val LEADING_OFFICIAL_AT_ME_REGEX = Regex(
        """^\[(?:有人@我|@我|有人@你|特别关心|特别关注)\]\s*"""
    )

    // 匹配微信/QQ 系统级群公告与全体成员广播前缀标签
    private val LEADING_MASS_BROADCAST_REGEX = Regex(
        """^\[(?:@所有人|@全体成员|有全体消息|群公告|公告)\]\s*"""
    )

    // 匹配其他非正文的输入状态弱提示前缀
    private val LEADING_TRANSIENT_TAG_REGEX = Regex(
        """^\[(?:草稿|弱提醒)\]\s*"""
    )

    // 正文开头的富媒体内容占位符（属于消息本体，绝不可剥离，也绝不可误判为群成员昵称）
    private val MEDIA_CONTENT_PREFIXES = listOf(
        "[图片]", "[动画表情]", "[表情]", "[商城表情]", "[闪照]",
        "[语音]", "[语音通话]", "[视频通话]", "[视频]", "[直播]",
        "[文件]", "[链接]", "[小程序]", "[qq小程序]", "[聊天记录]",
        "[合并转发]", "[位置]", "[音乐]", "[名片]",
        "[微信红包]", "[qq红包]", "[红包]", "[转账]", "[收款]",
        "[photo]", "[voice]", "[video]", "[file]", "[sticker]", "[link]"
    )

    // 单聊或公众号模板消息中常见的“字段名: 内容”标签（防止在无 tickerText 时误拆为群发言人）
    private val NON_SPEAKER_PROSE_LABELS = setOf(
        "验证码", "动态码", "校验码", "取件码", "提货码", "取餐码",
        "就诊时间", "预约时间", "会议时间", "活动时间", "截止时间", "发车时间", "派送时间",
        "报告状态", "审批状态", "当前状态", "订单状态", "物流状态",
        "时间", "地点", "地址", "科室", "诊室", "房间", "座位",
        "订单号", "运单号", "快递单号", "流水号", "单号",
        "交易金额", "消费金额", "账单金额", "还款金额", "实付金额", "金额",
        "温馨提示", "重要通知", "紧急通知", "系统通知", "安全提醒",
        "注意", "提示", "提醒", "通知", "备注", "原因", "结果", "问题", "总结",
        "回复", "答复", "转发", "主题", "标题", "摘要", "链接", "账号", "密码",
        "http", "https", "ftp", "mailto", "tel", "weixin", "mqqapi"
    )

    /**
     * 安全剥离标题首尾的动态未读计数与状态标签，还原恒定不变的群名/联系人名
     */
    fun normalizeConversationTitle(rawTitle: String): StrippedStatusResult {
        val leadingStripped = extractAndStripLeadingStatusTags(rawTitle.trim())
        val withoutTrailingCount = leadingStripped.cleanText
            .replace(TRAILING_UNREAD_SUFFIX_REGEX, "")
            .trim()
        return leadingStripped.copy(
            cleanText = withoutTrailingCount.ifEmpty { rawTitle.trim() }
        )
    }

    /**
     * 循环剥离文本开头的 `[3条]`、`[有人@我]`、`[@我]`、`[特别关心]`、`[群公告]` 等信封状态前缀，
     * 同时完整保留 `[图片]`、`[文件]`、`[动画表情]`、`[旺柴]` 等真实消息本体。
     */
    fun extractAndStripLeadingStatusTags(rawText: String): StrippedStatusResult {
        var remaining = rawText.trimStart()
        var hasAtMe = false
        var hasMass = false
        var hadUnread = false

        while (remaining.startsWith("[")) {
            val unreadMatch = LEADING_UNREAD_PREFIX_REGEX.find(remaining)
            if (unreadMatch != null) {
                hadUnread = true
                remaining = remaining.substring(unreadMatch.range.last + 1).trimStart()
                continue
            }

            val atMeMatch = LEADING_OFFICIAL_AT_ME_REGEX.find(remaining)
            if (atMeMatch != null) {
                hasAtMe = true
                remaining = remaining.substring(atMeMatch.range.last + 1).trimStart()
                continue
            }

            val massMatch = LEADING_MASS_BROADCAST_REGEX.find(remaining)
            if (massMatch != null) {
                hasMass = true
                remaining = remaining.substring(massMatch.range.last + 1).trimStart()
                continue
            }

            val transientMatch = LEADING_TRANSIENT_TAG_REGEX.find(remaining)
            if (transientMatch != null) {
                remaining = remaining.substring(transientMatch.range.last + 1).trimStart()
                continue
            }

            break
        }

        return StrippedStatusResult(
            cleanText = remaining.trim(),
            hasOfficialAtMe = hasAtMe,
            hasMassBroadcast = hasMass,
            hadUnreadCountPrefix = hadUnread
        )
    }

    /**
     * 从群消息正文中安全切分 `"{发言人昵称}: {实际内容}"`
     * 兼容包含特殊符号/未闭合全角括号的超长群昵称（如 `逃离塔克夫但是暗区剪辑版（史: ...`），
     * 同时过滤富媒体标签开头（如 `[文件] 报告: v2.pdf`）、URL 与模板字段名。
     */
    fun splitGroupSpeakerAndContent(body: String, cleanTitle: String): Pair<String, String>? {
        if (body.isBlank() || startsWithMediaPlaceholder(body)) return null

        val delimiterIdx = body.indexOf(": ")
        if (delimiterIdx <= 0 || delimiterIdx > 32) return null

        val candidateSpeaker = body.substring(0, delimiterIdx).trim()
        val remainder = body.substring(delimiterIdx + 2).trim()
        if (candidateSpeaker.isEmpty() || remainder.isEmpty()) return null
        if (candidateSpeaker == cleanTitle) return null
        if (candidateSpeaker.contains('\n') || candidateSpeaker.contains('\r')) return null

        val speakerLower = candidateSpeaker.lowercase(Locale.ROOT)
        if (speakerLower in NON_SPEAKER_PROSE_LABELS) return null
        if (speakerLower.all { it.isDigit() }) return null
        if (startsWithMediaPlaceholder(candidateSpeaker)) return null

        return Pair(candidateSpeaker, remainder)
    }

    fun startsWithMediaPlaceholder(text: String): Boolean {
        val trimmedLower = text.trimStart().lowercase(Locale.ROOT)
        return MEDIA_CONTENT_PREFIXES.any { trimmedLower.startsWith(it) }
    }

    /**
     * 识别微信/QQ 真机通知的多媒体与卡片附件类型：
     * 0=纯文本, 1=图片, 2=语音/音视频通话, 3=文件文档, 4=视频/直播, 5=动画表情, 6=红包/转账, 7=链接/小程序/合并记录
     */
    fun detectAttachmentType(text: String): Int {
        val lower = text.trimStart().lowercase(Locale.ROOT)
        return when {
            lower.startsWith("[图片]") || lower.startsWith("[闪照]") || lower.startsWith("[photo]") -> 1
            lower.startsWith("[语音]") || lower.startsWith("[语音通话]") || lower.startsWith("[视频通话]") ||
                lower.startsWith("[voice]") || lower.contains("邀请你语音通话") ||
                lower.contains("邀请你进行语音通话") || lower.contains("邀请你视频通话") -> 2
            lower.startsWith("[文件]") || lower.startsWith("[file]") -> 3
            lower.startsWith("[视频]") || lower.startsWith("[直播]") || lower.startsWith("[video]") -> 4
            lower.startsWith("[动画表情]") || lower.startsWith("[表情]") ||
                lower.startsWith("[商城表情]") || lower.startsWith("[sticker]") -> 5
            lower.startsWith("[微信红包]") || lower.startsWith("[qq红包]") ||
                lower.startsWith("[红包]") || lower.startsWith("[转账]") || lower.startsWith("[收款]") -> 6
            lower.startsWith("[链接]") || lower.startsWith("[小程序]") || lower.startsWith("[qq小程序]") ||
                lower.startsWith("[聊天记录]") || lower.startsWith("[合并转发]") ||
                lower.startsWith("[位置]") || lower.startsWith("[音乐]") || lower.startsWith("[名片]") ||
                lower.contains("#小程序://") -> 7
            else -> 0
        }
    }
}
