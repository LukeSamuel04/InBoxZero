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
    // - 微信/TIM/飞书 方括号格式: "[3条]", "[99+条]", "[5条新消息]"
    // - 国际应用 (Telegram/WhatsApp/Teams/瑞语) 格式: "(3 messages)", "(2 new messages)", "(5 meddelanden)", "(3 nya meddelanden)"
    // 严格锚定未读计数单位词，绝不误伤 "2026级计科(1)班"、"研发组(深圳)"、"实验室(302)" 等正常带括号群名。
    private val TRAILING_UNREAD_SUFFIX_REGEX = Regex(
        """(?:\s*[（\(](?:\d+\+?\s*条(?:以上)?(?:新|未读)?(?:消息|通知)?|\d+\+|\d+\+?\s*(?:new\s+|unread\s+|nya\s+|olästa\s+)?(?:messages?|meddelanden))[）\)]|\s*\[\d+\+?\s*(?:条(?:以上)?(?:新|未读)?(?:消息|通知)?|(?:new\s+)?messages?)\])+$""",
        RegexOption.IGNORE_CASE
    )

    // 匹配正文或标题最开头的方括号未读计数前缀：如 "[2条]"、"[3条] "、"[99+条]"
    private val LEADING_UNREAD_PREFIX_REGEX = Regex(
        """^\[\d+\+?\s*条(?:以上)?(?:通知|消息|新消息|未读)?\]\s*"""
    )

    // 匹配微信/QQ/企微/飞书 系统级真实 "@我 / 特别关心" 前缀标签（区分于群友之间互相 @他人）
    private val LEADING_OFFICIAL_AT_ME_REGEX = Regex(
        """^\[(?:有人@我|@我|有人@你|@你|特别关心|特别关注|mentioned(?:\s+you)?|@me)\]\s*""",
        RegexOption.IGNORE_CASE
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

    private val GROUP_AT_ME_SYSTEM_TEMPLATE_REGEX = Regex(
        """^(.{1,28}?)在群(?:聊|组)中@了你$"""
    )

    private val GENERIC_VOIP_CALLER_TEMPLATE_REGEX = Regex(
        """^([^:：\n]{1,24}?)(?:邀请你(?:进行|加入|参与)?(?:语音|视频)(?:通话|会议)|向你发起(?:语音|视频)通话)$"""
    )

    /**
     * 匹配微信/QQ 系统固定无冒号群 @ 模板（如 `#741 "LukeSamuel在群聊中@了你"` 或 `"有人在群聊中@了你"`）：
     * 返回提取出的发言人昵称（若为泛指 `"有人"` 则返回空串 `""`），未命中返回 `null`。
     */
    fun matchGroupAtMeSystemTemplate(cleanBody: String): String? {
        val trimmed = cleanBody.trim()
        if (trimmed == "有人在群聊中@了你" || trimmed == "有人在群组中@了你") return ""
        val m = GROUP_AT_ME_SYSTEM_TEMPLATE_REGEX.matchEntire(trimmed) ?: return null
        val speaker = m.groupValues[1].trim()
        return if (speaker == "有人") "" else speaker
    }

    /**
     * 当外层标题泛化为应用空壳名（如 `"微信"` / `"QQ"` / `"钉钉"`）时，从固定音视频呼叫模板还原真实主叫联系人
     */
    fun matchGenericVoipCallCaller(cleanBody: String): String? {
        val m = GENERIC_VOIP_CALLER_TEMPLATE_REGEX.matchEntire(cleanBody.trim()) ?: return null
        return m.groupValues[1].trim().takeIf { it.isNotEmpty() }
    }

    /**
     * 从群消息正文中安全切分 `"{发言人昵称}: {实际内容}"`
     * 兼容包含特殊符号/未闭合全角括号的超长群昵称（如 `逃离塔克夫但是暗区剪辑版（史: ...`），
     * 在已确认为群容器时兼容纯数字门牌/工号群昵称（如 `#1223 亿城嘉园业主群 -> "[2条]16: 有一个双车位出租"`），
     * 同时过滤富媒体标签开头（如 `[文件] 报告: v2.pdf`）、URL 与模板字段名。
     */
    fun splitGroupSpeakerAndContent(
        body: String,
        cleanTitle: String,
        allowNumericSpeaker: Boolean = false
    ): Pair<String, String>? {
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
        if (speakerLower.all { it.isDigit() }) {
            if (!allowNumericSpeaker || speakerLower.length > 6) return null
        }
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
