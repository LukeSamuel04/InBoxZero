package com.example.inboxzero.core.notificationlistening.parser.implementations

import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.RedactionKind
import com.example.inboxzero.data.model.AppCategory
import java.util.Locale

/**
 * 单向系统/服务/动态推送双轨分流结果（纯 Kotlin 数据契约，支持纯 JVM 单元测试）
 */
data class OneWayParsedTrackResult(
    val senderName: String,
    val senderId: String,
    val cleanTitle: String,
    val cleanContent: String,
    val resolvedCategory: AppCategory
)

/**
 * 单向通知（`messageType == 3`）双轨聚合与冗余清洗引擎：
 *
 * 解决单向推送“一文一卡”爆炸与“同应用真账单被营销推送污染”两大痛点：
 * 1. **轨道 1 — 服务履约轨 (`SERVICE_FULFILLMENT_TRACK`)**：
 *    - 聚合网约车全流程动态标题（接单/即将到达/已到达/行程完成/账单确认/行程支付）-> `<AppName> · 打车出行`；
 *    - 聚合地图上下班实时路况提醒 -> `<AppName> · 通勤路况`；
 *    - 保留真实账务、购票、充值、安全预警等简短规范栏目头 -> `<AppName> · <栏目>`（当标题等于应用名时直接为 `<AppName>`）。
 * 2. **轨道 2 — 推送通知轨 (`FEED_PUSH_TRACK` / `FEED_PUSH_TRACK|OS_LOW`)**：
 *    - 拦截厂商系统低优营销通道 (`pushagent.LOW` / `CATEGORY_PROMO` / `CATEGORY_RECOMMENDATION`)、纯资讯影音社媒软件、
 *      证券行情评论专栏、伪装借贷/备用金/利率券导流与一次性悬念标题党，统一收拢进 `<AppName>的推送通知` 单卡。
 * 3. **标题正文无损合并与尾缀清洗**：
 *    - 剥除不可见双向控制符与冗余无意义导流尾巴（如 `查看详情>>`、`详情>>`、`点击查看>>>`），避免 `【标题】标题` 重复。
 */
object FeedAndServiceParser {

    const val FEED_PUSH_TRACK_MARKER = "FEED_PUSH_TRACK"
    const val FEED_PUSH_OS_LOW_MARKER = "FEED_PUSH_TRACK|OS_LOW"
    const val SERVICE_FULFILLMENT_MARKER = "SERVICE_FULFILLMENT_TRACK"

    private val INVISIBLE_CONTROL_REGEX = Regex("""[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]""")

    /**
     * 匹配国产 ROM 统一推送与系统通知的低优先级营销通道标识（如 `pushagent.LOW.240303pnc`、`pushagent.low62231`、`channel_low`），
     * 同时严防误伤 `follow` / `workflow` / `yellow` / `allow` 等普通英文单词。
     */
    private val OS_LOW_CHANNEL_TOKEN_REGEX = Regex(
        """(?:^|[._-])low(?:[._0-9-]|$)|pushagent\.low|promo|marketing|ad_push|recommend""",
        RegexOption.IGNORE_CASE
    )

    private val RIDE_HAILING_STAGE_REGEX = Regex(
        """司机已接单|司机即将到达|司机已到达|司机正在.*赶来|已完成本次服务|行程已结束|账单待确认|已支付.*行程费|行程支付成功|(?:快车|专车|特惠|出租车|顺风车).*(?:已接单|已到达)"""
    )

    private val COMMUTE_TRAFFIC_REGEX = Regex(
        """(?:上班|下班|回家|去公司|通勤|出发|早高峰|晚高峰).*(?:途经|路况|拥堵|畅通|缓行)|途经.*(?:有拥堵|路况|缓行)"""
    )

    private val BRACKET_SERVICE_PREFIX_REGEX = Regex("""^【([^】]{2,10})】(.*)$""")

    private val BRAND_ALIAS_SUFFIXES = setOf(
        "网", "官方", "客户端", "app", "平台", "服务中心", "服务"
    )

    private val BATTERY_STATUS_TITLES = setOf(
        "电量低", "电量很低", "电量不足", "低电量提醒"
    )

    private val PERSONAL_SERVICE_HEADER_KEYWORDS = listOf(
        "动账", "交易", "入账", "扣款", "消费", "还款", "充值", "缴费", "退款成功",
        "购票", "出票", "退票", "改签", "登机", "检票", "派件", "取件", "签收",
        "预约", "挂号", "报告", "审批", "安全", "异常", "登录", "警告", "预警", "流量提醒"
    )

    private val MARKET_COMMENTARY_COLUMN_KEYWORDS = listOf(
        "早参", "早班车", "盘前", "开盘", "盘中", "午评", "收评", "复盘", "盘后",
        "夜读", "外盘", "热点追踪", "市场解读", "风向标", "基金热点", "投资前瞻",
        "避雷针", "涨停分析", "金股", "研报", "晚间公告", "晚间要闻", "主题前瞻",
        "首席笔记", "解盘", "收盘点评", "投顾",
        "信融周报", "周报", "周评", "一周策略", "要闻汇总", "期权学堂", "期权策略", "行情监控"
    )

    private val DISGUISED_LOAN_OR_PROMO_LURES = listOf(
        // 预授信贷款、备用金、分期与利率券伪装入账
        "备用金", "最高可借", "可借额度", "额度已批", "具体以审核为准", "以审核为准",
        "闪电贷", "借钱", "利率券", "免息券", "立减金", "待提现", "点击提现",
        // 商业促销、打卡积分任务、周边推荐与清理类诱导
        "打卡任务", "攒视频会员", "理财攻略", "买1天得", "限时疯抢", "百亿补贴",
        "宠粉节", "免费抽", "100%中奖", "折优惠", "8折起", "立享", "限量派送",
        "升金有礼", "登录有礼", "见面有礼", "攒积分兑", "龙积分可兑", "话费充值福利",
        "清堵塞", "释放手机空间", "马上清理垃圾", "参与知识挑战", "游戏机会", "打卡邀请",
        "出游邀请", "好去处推荐", "别宅家了", "账户信息及时知", "燃油附加费再次调整"
    )

    private val SAFETY_WARNING_HEADER_KEYWORDS = listOf("预警", "警告", "安全", "风险", "灾害", "台风", "暴雨")

    private val HEADLINE_EMOJI_OR_DECORATION_REGEX = Regex(
        """[\uD83C-\uDBFF\uDC00-\uDFFF✅✨🔔💰🎭🌍📞💨👉🔥🎁🎉🧧]"""
    )

    private val TRAILING_EMPTY_CTA_REGEX = Regex(
        """(?:[，,；;\s]*(?:点击查看详情|点击查看|查看详情|查看更多|点此查看详情|点此查看|请及时查看|立即查看|去看看|来看看|来逛逛|速戳兑换|速戳|速看|详情)\s*(?:>{1,4}|→|👉|[。！!.])*\s*|\s*(?:>{2,4})\s*)$"""
    )

    private val PURE_VIEW_ACTION_BODY_REGEX = Regex(
        """^(?:点击|点此|立即|前往)?(?:查看|了解|查询)[^，,。！!]{0,10}(?:>{1,4}|→|👉|[。！!.])*$"""
    )

    private val FINANCIAL_LEDGER_VERB_REGEX = Regex(
        """消费|支出|扣款|入账|到账|转入|转出|收款|付款|充值|退款"""
    )

    private val CURRENCY_AMOUNT_REGEX = Regex(
        """\d+(?:\.\d+)?\s*(?:元|圆|块|美元|欧元|瑞典克朗|英镑|日元|港币|克朗|USD|EUR|SEK|CNY|RMB|GBP|JPY|HKD)""",
        RegexOption.IGNORE_CASE
    )

    fun isFeedPushTrack(senderId: String?): Boolean {
        return senderId?.startsWith(FEED_PUSH_TRACK_MARKER) == true
    }

    fun hasOsLowChannelMarker(senderId: String?): Boolean {
        return senderId?.contains("OS_LOW") == true
    }

    fun isOsLowOrPromoChannel(channelId: String?, category: String?): Boolean {
        val catLower = category?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (catLower == "promo" || catLower == "recommendation") {
            return true
        }
        val ch = channelId?.trim().orEmpty()
        if (ch.isEmpty()) return false
        return OS_LOW_CHANNEL_TOKEN_REGEX.containsMatchIn(ch)
    }

    fun stripInvisibleControls(raw: String): String {
        if (raw.isEmpty()) return ""
        return raw.replace(INVISIBLE_CONTROL_REGEX, "").trim()
    }

    /**
     * 判断是否为不可在卡片内提供「🚫 静默应用」按钮的核心双向通讯/社交底座包名（防误杀微信/钉钉/短信/电话/邮箱整包）
     */
    fun isProtectedCommunicationPackage(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase(Locale.ROOT)
        if (pkg.isEmpty()) return false
        if (DingTalkParser.isDingTalkPackage(pkg) || EmailParser.isEmailPackage(pkg)) {
            return true
        }
        return pkg == "com.tencent.mm" ||
            pkg == "com.tencent.wechat" ||
            pkg == "com.tencent.mobileqq" ||
            pkg == "com.tencent.tim" ||
            pkg == "com.tencent.qqlite" ||
            pkg.contains("wework") ||
            pkg.contains("feishu") ||
            pkg.contains("lark") ||
            pkg.contains("whatsapp") ||
            pkg.contains("telegram") ||
            pkg.contains("messenger") ||
            pkg.contains("signal") ||
            pkg.contains("slack") ||
            pkg.contains("teams") ||
            pkg.contains("apps.messaging") ||
            pkg.endsWith(".mms") ||
            pkg.contains("android.mms") ||
            pkg.contains("contacts") ||
            pkg.contains("dialer") ||
            pkg.contains("incallui") ||
            pkg.contains("telecom")
    }

    /**
     * 判断单向消息是否属于真实逐笔账务流水（如连续两笔同金额刷卡消费），防止跨分钟原地去重误合并真实重复消费记录
     */
    fun isNonCollapsibleLedgerNotice(content: String): Boolean {
        if (DISGUISED_LOAN_OR_PROMO_LURES.any { content.contains(it) }) return false
        return FINANCIAL_LEDGER_VERB_REGEX.containsMatchIn(content) &&
            CURRENCY_AMOUNT_REGEX.containsMatchIn(content)
    }

    /**
     * 对单向系统/服务/动态通知 (`messageType == 3`) 执行双轨路由与文案规整
     */
    fun parseOneWayNotification(
        packageName: String,
        appDisplayName: String,
        channelId: String?,
        category: String?,
        rawTitle: String,
        rawBody: String,
        tickerText: String? = null,
        hasOsSensitiveSignal: Boolean = false
    ): OneWayParsedTrackResult {
        val cleanApp = appDisplayName.trim().ifEmpty { resolveFallbackAppDisplayName(packageName) }
        val cleanTitle = stripInvisibleControls(rawTitle)
        val cleanRawBody = stripInvisibleControls(rawBody)
        val cleanTicker = tickerText
            ?.let(::stripInvisibleControls)
            ?.takeIf {
                it.isNotEmpty() &&
                    !it.equals(cleanApp, ignoreCase = true) &&
                    !PrivacyRedactionDetector.isRedactedMessageContent(it)
            }
        val combined = "$cleanTitle $cleanRawBody"
        val combinedLower = combined.lowercase(Locale.ROOT)

        val isOsLow = isOsLowOrPromoChannel(channelId = channelId, category = category)
        val redactionKind = PrivacyRedactionDetector.detectFromText(
            rawTitle = cleanTitle,
            rawBody = cleanRawBody,
            hasOsSensitiveSignal = hasOsSensitiveSignal
        )
        val isPrivacyMasked = redactionKind != RedactionKind.NONE ||
            LocalRuleScoringEngine.isPrivacyMaskedNotification(cleanTitle, cleanRawBody)
        val hasAuthSignal = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = packageName,
            title = cleanTitle,
            content = cleanRawBody
        )

        // =====================================================================
        // Step 1: 短效安全验证与隐私脱敏四分类前置分流
        // - 若属于第 1 类（低优营销通道 / 纯内容媒体宿主 / tickerText 确证为证券评论或促销标题党），直归【轨道 2：推送通知轨】，不给免死金牌；
        // - 其余隐私脱敏与短效安全验证进【轨道 1：服务履约轨】。
        // =====================================================================
        if (isPrivacyMasked && !hasAuthSignal) {
            val tickerLower = cleanTicker.orEmpty().lowercase(Locale.ROOT)
            val tickerProvesFeedOrPromo = cleanTicker != null && (
                MARKET_COMMENTARY_COLUMN_KEYWORDS.any { cleanTicker.contains(it) } ||
                    DISGUISED_LOAN_OR_PROMO_LURES.any { cleanTicker.contains(it) } ||
                    LocalRuleScoringEngine.looksLikeObviousPromoNoise(tickerLower)
                )

            if (isOsLow || isPureContentFeedPackage(packageName) || isAssistantFeedBoardPackage(packageName) || tickerProvesFeedOrPromo) {
                val pushSenderName = "${cleanApp}的推送通知"
                val placeholder = PrivacyRedactionDetector.placeholderFor(redactionKind)
                val formattedContent = if (cleanTicker != null) {
                    "【$cleanTicker】$placeholder"
                } else {
                    placeholder
                }
                return OneWayParsedTrackResult(
                    senderName = pushSenderName,
                    senderId = PrivacyRedactionDetector.PRIVACY_FEED_PUSH_MARKER,
                    cleanTitle = cleanTicker ?: cleanTitle.ifEmpty { pushSenderName },
                    cleanContent = formattedContent,
                    resolvedCategory = AppCategory.FEED
                )
            }

            val effectiveSourceTitle = cleanTicker ?: cleanTitle
            val header = normalizeServiceModuleHeader(effectiveSourceTitle, cleanApp)
            val senderName = formatServiceTrackSender(cleanApp, header)
            val normalizedBody = if (cleanRawBody.isNotEmpty()) {
                cleanRawBody
            } else {
                PrivacyRedactionDetector.placeholderFor(redactionKind)
            }
            return OneWayParsedTrackResult(
                senderName = senderName,
                senderId = SERVICE_FULFILLMENT_MARKER,
                cleanTitle = effectiveSourceTitle.ifEmpty { senderName },
                cleanContent = normalizedBody,
                resolvedCategory = AppCategory.SERVICE
            )
        }

        if (hasAuthSignal) {
            val header = normalizeServiceModuleHeader(cleanTitle, cleanApp)
            val senderName = formatServiceTrackSender(cleanApp, header)
            val merged = mergeOneWayTitleAndBody(
                cleanTitle = cleanTitle,
                rawBody = cleanRawBody,
                includeTitlePrefix = false
            )
            return OneWayParsedTrackResult(
                senderName = senderName,
                senderId = SERVICE_FULFILLMENT_MARKER,
                cleanTitle = cleanTitle.ifEmpty { senderName },
                cleanContent = merged,
                resolvedCategory = AppCategory.SERVICE
            )
        }

        if (isMapOrMobilityApp(packageName) && RIDE_HAILING_STAGE_REGEX.containsMatchIn(combined)) {
            val senderName = "$cleanApp · 打车出行"
            val merged = mergeOneWayTitleAndBody(
                cleanTitle = cleanTitle,
                rawBody = cleanRawBody,
                includeTitlePrefix = cleanTitle.isNotEmpty() && cleanTitle != cleanApp
            )
            return OneWayParsedTrackResult(
                senderName = senderName,
                senderId = SERVICE_FULFILLMENT_MARKER,
                cleanTitle = cleanTitle.ifEmpty { senderName },
                cleanContent = merged,
                resolvedCategory = AppCategory.SERVICE
            )
        }

        if (!isOsLow && isMapOrMobilityApp(packageName) &&
            (COMMUTE_TRAFFIC_REGEX.containsMatchIn(cleanTitle) ||
                (cleanTitle.contains("高峰") && COMMUTE_TRAFFIC_REGEX.containsMatchIn(combined)))
        ) {
            val senderName = "$cleanApp · 通勤路况"
            val merged = mergeOneWayTitleAndBody(
                cleanTitle = cleanTitle,
                rawBody = cleanRawBody,
                includeTitlePrefix = true
            )
            return OneWayParsedTrackResult(
                senderName = senderName,
                senderId = SERVICE_FULFILLMENT_MARKER,
                cleanTitle = cleanTitle.ifEmpty { senderName },
                cleanContent = merged,
                resolvedCategory = AppCategory.SERVICE
            )
        }

        // =====================================================================
        // Step 2: 低优营销通道 / 纯内容媒体软件 / 负一屏资讯流 / 伪装借贷促销 / 证券评论专栏 / 悬念标题党 -> 进【轨道 2：推送通知轨】
        // =====================================================================
        val bracketMatch = BRACKET_SERVICE_PREFIX_REGEX.matchEntire(cleanTitle)
        val leadingBracketHeader = bracketMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val trailingTitleAfterBracket = bracketMatch?.groupValues?.getOrNull(2)?.trim().orEmpty()
        val hasPersonalBracketServiceHeader = leadingBracketHeader.isNotEmpty() &&
            PERSONAL_SERVICE_HEADER_KEYWORDS.any { leadingBracketHeader.contains(it) }
        val hasPersonalServiceKeywordInTitle = PERSONAL_SERVICE_HEADER_KEYWORDS.any { cleanTitle.contains(it) }

        val isSafetyWarningTitle = SAFETY_WARNING_HEADER_KEYWORDS.any { cleanTitle.contains(it) }
        val isEmptyCtaInvitePush = !hasPersonalBracketServiceHeader &&
            !hasPersonalServiceKeywordInTitle &&
            !isSafetyWarningTitle &&
            cleanRawBody.isNotEmpty() &&
            PURE_VIEW_ACTION_BODY_REGEX.matches(cleanRawBody)

        val shouldRouteToFeedPushTrack = when {
            isOsLow -> true
            isPureContentFeedPackage(packageName) -> true
            isAssistantFeedBoardPackage(packageName) && !isSafetyWarningTitle -> true
            isEmptyCtaInvitePush -> true
            LocalRuleScoringEngine.looksLikeObviousPromoNoise(combinedLower) -> true
            DISGUISED_LOAN_OR_PROMO_LURES.any { combined.contains(it) } -> true
            MARKET_COMMENTARY_COLUMN_KEYWORDS.any { cleanTitle.contains(it) } -> true
            isHeadlineOrCliffhangerStyle(
                cleanTitle = cleanTitle,
                cleanBody = cleanRawBody,
                hasPersonalBracketServiceHeader = hasPersonalBracketServiceHeader,
                isSafetyWarningTitle = isSafetyWarningTitle
            ) -> true
            else -> false
        }

        if (shouldRouteToFeedPushTrack) {
            val pushSenderName = "${cleanApp}的推送通知"
            val pushMarker = if (isOsLow) FEED_PUSH_OS_LOW_MARKER else FEED_PUSH_TRACK_MARKER
            val includePrefix = cleanTitle.isNotEmpty() &&
                !cleanTitle.equals(cleanApp, ignoreCase = true) &&
                !cleanTitle.equals(pushSenderName, ignoreCase = true)
            val merged = mergeOneWayTitleAndBody(
                cleanTitle = cleanTitle,
                rawBody = cleanRawBody,
                includeTitlePrefix = includePrefix
            )
            return OneWayParsedTrackResult(
                senderName = pushSenderName,
                senderId = pushMarker,
                cleanTitle = cleanTitle.ifEmpty { pushSenderName },
                cleanContent = merged,
                resolvedCategory = AppCategory.FEED
            )
        }

        // =====================================================================
        // Step 3: 规范简短服务栏目头 -> 进【轨道 1：服务履约轨】
        // =====================================================================
        if (hasPersonalBracketServiceHeader && trailingTitleAfterBracket.isNotEmpty()) {
            // 例如标题 = "【充值提醒】您已成功充值408.0元"，正文 = "点击查看话费余额情况>>>"
            val senderName = formatServiceTrackSender(cleanApp, leadingBracketHeader)
            val strippedBody = cleanRedundantCtaTail(cleanRawBody)
            val effectiveContent = if (strippedBody.isEmpty() || PURE_VIEW_ACTION_BODY_REGEX.matches(strippedBody)) {
                trailingTitleAfterBracket
            } else {
                "$trailingTitleAfterBracket（$strippedBody）"
            }
            return OneWayParsedTrackResult(
                senderName = senderName,
                senderId = SERVICE_FULFILLMENT_MARKER,
                cleanTitle = cleanTitle,
                cleanContent = effectiveContent,
                resolvedCategory = AppCategory.inferCategory(
                    packageName = packageName,
                    messageType = 3,
                    title = cleanTitle,
                    senderName = senderName,
                    content = effectiveContent
                )
            )
        }

        val moduleHeader = if (isAssistantFeedBoardPackage(packageName) && isSafetyWarningTitle) {
            "天气预警"
        } else {
            normalizeServiceModuleHeader(cleanTitle, cleanApp)
        }
        val serviceSenderName = formatServiceTrackSender(cleanApp, moduleHeader)
        val shouldPrependDynamicStatusTitle = cleanTitle.isNotEmpty() &&
            !isBrandAliasTitle(cleanTitle.removeSurrounding("【", "】").trim(), cleanApp) &&
            (
                (moduleHeader.isEmpty() && !cleanTitle.equals(cleanApp, ignoreCase = true)) ||
                    moduleHeader == "电量提醒" ||
                    moduleHeader == "天气预警"
                )
        val mergedServiceContent = mergeOneWayTitleAndBody(
            cleanTitle = cleanTitle,
            rawBody = cleanRawBody,
            includeTitlePrefix = shouldPrependDynamicStatusTitle
        )
        val resolvedCat = AppCategory.inferCategory(
            packageName = packageName,
            messageType = 3,
            title = cleanTitle.ifEmpty { serviceSenderName },
            senderName = serviceSenderName,
            content = mergedServiceContent
        )

        return OneWayParsedTrackResult(
            senderName = serviceSenderName,
            senderId = SERVICE_FULFILLMENT_MARKER,
            cleanTitle = cleanTitle.ifEmpty { serviceSenderName },
            cleanContent = mergedServiceContent,
            resolvedCategory = resolvedCat
        )
    }

    internal fun cleanRedundantCtaTail(rawText: String): String {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return ""
        val stripped = trimmed.replace(TRAILING_EMPTY_CTA_REGEX, "").trim()
        return stripped
    }

    internal fun mergeOneWayTitleAndBody(
        cleanTitle: String,
        rawBody: String,
        includeTitlePrefix: Boolean
    ): String {
        val strippedBody = cleanRedundantCtaTail(rawBody)
        if (strippedBody.isEmpty()) {
            val cleanHeaderFallback = cleanRedundantCtaTail(cleanTitle).ifEmpty { cleanTitle }
            return cleanHeaderFallback.ifEmpty { rawBody.trim() }
        }
        if (!includeTitlePrefix || cleanTitle.isEmpty()) {
            return strippedBody
        }

        val titleCore = cleanTitle
            .removeSurrounding("【", "】")
            .trimEnd('!', '！', '?', '？', ':', '：', '>', ' ', '…', '.')
            .trim()

        if (strippedBody.equals(cleanTitle, ignoreCase = true) ||
            (titleCore.length >= 4 && strippedBody.startsWith(titleCore))
        ) {
            return strippedBody
        }

        val innerBracketMatch = BRACKET_SERVICE_PREFIX_REGEX.matchEntire(cleanTitle)
        if (innerBracketMatch != null) {
            val badge = innerBracketMatch.groupValues[1].trim()
            val afterBadge = innerBracketMatch.groupValues[2]
                .trimEnd('!', '！', '?', '？', ':', '：', '>', ' ', '…', '.')
                .trim()
            if (afterBadge.length >= 4 && strippedBody.startsWith(afterBadge)) {
                return "【$badge】$strippedBody"
            }
        }

        return if (cleanTitle.endsWith("】")) {
            "$cleanTitle$strippedBody"
        } else {
            "【$cleanTitle】$strippedBody"
        }
    }

    private fun isBrandAliasTitle(unbracketedTitle: String, appDisplayName: String): Boolean {
        if (unbracketedTitle.equals(appDisplayName, ignoreCase = true)) return true
        if (unbracketedTitle.startsWith(appDisplayName, ignoreCase = true)) {
            val rest = unbracketedTitle
                .substring(appDisplayName.length)
                .trimStart(' ', '·', '-', '—', ':')
                .lowercase(Locale.ROOT)
            if (rest.isEmpty() || rest in BRAND_ALIAS_SUFFIXES) {
                return true
            }
        }
        return false
    }

    private fun isOneOffOutcomeOrSentenceHeader(unbracketedTitle: String): Boolean {
        return unbracketedTitle.contains("成功") ||
            unbracketedTitle.contains("失败") ||
            unbracketedTitle.startsWith("你收到") ||
            unbracketedTitle.startsWith("您收到") ||
            unbracketedTitle.startsWith("你有") ||
            unbracketedTitle.startsWith("您有")
    }

    private fun normalizeServiceModuleHeader(cleanTitle: String, appDisplayName: String): String {
        if (cleanTitle.isEmpty()) return ""
        val unbracketed = cleanTitle.removeSurrounding("【", "】").trim()
        if (isBrandAliasTitle(unbracketed, appDisplayName)) {
            return ""
        }
        if (unbracketed in BATTERY_STATUS_TITLES) {
            return "电量提醒"
        }
        if (isOneOffOutcomeOrSentenceHeader(unbracketed)) {
            return ""
        }
        return unbracketed
    }

    private fun formatServiceTrackSender(appDisplayName: String, moduleHeader: String): String {
        if (moduleHeader.isEmpty() || isBrandAliasTitle(moduleHeader, appDisplayName)) {
            return appDisplayName
        }
        if (moduleHeader.startsWith(appDisplayName, ignoreCase = true)) {
            val rest = moduleHeader.substring(appDisplayName.length).trimStart(' ', '·', '-', '—', ':')
            return if (rest.isEmpty()) appDisplayName else "$appDisplayName · $rest"
        }
        return "$appDisplayName · $moduleHeader"
    }

    private fun isHeadlineOrCliffhangerStyle(
        cleanTitle: String,
        cleanBody: String,
        hasPersonalBracketServiceHeader: Boolean,
        isSafetyWarningTitle: Boolean
    ): Boolean {
        if (hasPersonalBracketServiceHeader) return false
        if (cleanTitle.contains('!') || cleanTitle.contains('！') ||
            cleanTitle.contains('?') || cleanTitle.contains('？') ||
            cleanTitle.contains(">>") || cleanTitle.contains('→') ||
            cleanTitle.contains('|')
        ) {
            return true
        }
        if (HEADLINE_EMOJI_OR_DECORATION_REGEX.containsMatchIn(cleanTitle)) {
            return true
        }
        if (!isSafetyWarningTitle &&
            (cleanBody.endsWith("…") || cleanBody.endsWith("...") || cleanBody.endsWith("→"))
        ) {
            return true
        }
        val unbracketedLen = cleanTitle.removeSurrounding("【", "】").trim().length
        if (unbracketedLen > 12) {
            return true
        }
        return false
    }

    private fun isPureContentFeedPackage(packageName: String): Boolean {
        val pkg = packageName.lowercase(Locale.ROOT)
        return pkg.contains("browser") ||
            pkg.contains("ucmobile") ||
            pkg.contains("tencent.mtt") ||
            pkg.contains("quark") ||
            pkg.contains("cloudmusic") ||
            pkg.contains("qqmusic") ||
            pkg.contains("hnmusic") ||
            pkg.contains("kugou") ||
            pkg.contains("kuwo") ||
            pkg.contains("ximalaya") ||
            pkg.contains("spotify") ||
            pkg.contains("xhs") ||
            pkg.contains("xingin") ||
            pkg.contains("instagram") ||
            pkg.contains("tiktok") ||
            pkg.contains("aweme") ||
            pkg.contains("gifmaker") ||
            pkg.contains("weibo") ||
            pkg.contains("bili") ||
            pkg.contains("zhihu") ||
            pkg.contains("reddit") ||
            pkg.contains("qiyi") ||
            pkg.contains("youku") ||
            pkg.contains("qqlive") ||
            pkg.contains("hunantv") ||
            pkg.contains("toutiao") ||
            pkg.contains("dragon.read")
    }

    private fun isAssistantFeedBoardPackage(packageName: String): Boolean {
        val pkg = packageName.lowercase(Locale.ROOT)
        return pkg.contains("hiboard") ||
            pkg.contains("huawei.intelligent") ||
            pkg.contains("personalassistant") ||
            pkg.contains("assistantscreen")
    }

    private fun isMapOrMobilityApp(packageName: String): Boolean {
        val pkg = packageName.lowercase(Locale.ROOT)
        return pkg.contains("autonavi") ||
            pkg.contains("minimap") ||
            pkg.contains("baidumap") ||
            pkg.contains("didi") ||
            pkg.contains("caocao") ||
            pkg.contains("t3go") ||
            pkg.contains("uber") ||
            pkg.contains("bolt")
    }

    /**
     * 跨组件共享的离线/未安装应用友好名称兜底映射表（真机优先读取系统 PackageManager 应用名）
     */
    fun resolveFallbackAppDisplayName(packageName: String): String {
        val pkg = packageName.trim().lowercase(Locale.ROOT)
        return when {
            pkg.contains("apps.messaging") || pkg.endsWith(".mms") || pkg.contains("android.mms") -> "短信"
            pkg.contains("contacts") || pkg.contains("dialer") || pkg.contains("incallui") -> "电话"
            pkg.contains("wework") -> "企业微信"
            pkg.contains("tencent.mm") || pkg.contains("wechat") -> "微信"
            pkg.contains("qqmail") -> "QQ邮箱"
            pkg.contains("mobileqq") || pkg.contains("tencent.tim") || pkg.contains("qqlite") || pkg.contains(".qq") -> "QQ"
            pkg.contains("whatsapp") -> "WhatsApp"
            pkg.contains("telegram") -> "Telegram"
            pkg.contains("rimet") || pkg.contains("ding") -> "钉钉"
            pkg.contains("feishu") || pkg.contains("lark") -> "飞书"
            pkg.contains("canvas") || pkg.contains("instructure") -> "Canvas"
            pkg.contains("linkedin") -> "LinkedIn"
            pkg.contains("google.android.gm") || pkg.contains("gmail") -> "Gmail"
            pkg.contains("mobimail") || pkg.contains("netease.mail") -> "网易邮箱"
            pkg.contains("outlook") -> "Outlook"
            pkg.contains("slack") -> "Slack"
            pkg.contains("teams") -> "Teams"
            pkg.contains("foundersc.app.xf") -> "小方"
            pkg.contains("eastmoney") -> "东方财富"
            pkg.contains("hexin.plat") -> "同花顺"
            pkg.contains("chinamworld.main") -> "中国建设银行"
            pkg.contains("chinamworld.bocmbci") -> "中国银行"
            pkg == "com.icbc" || pkg.contains(".icbc") -> "中国工商银行"
            pkg.contains("abchina") -> "中国农业银行"
            pkg.contains("cmbchina.ccd") || pkg.contains("cmbactivity") -> "掌上生活"
            pkg == "cmb.pb" || pkg.contains("cmbchina") -> "招商银行"
            pkg.contains("spdb") -> "浦发银行"
            pkg.contains("pingan.carowner") -> "平安好车主"
            pkg.contains("alipay") || pkg.contains("alipaygphone") -> "支付宝"
            pkg.contains("hihonor.wallet") -> "荣耀钱包"
            pkg.contains("huawei.wallet") || pkg.endsWith(".wallet") -> "钱包"
            pkg.contains("autonavi") || pkg.contains("minimap") -> "高德地图"
            pkg.contains("baidumap") -> "百度地图"
            pkg.contains("didi") -> "滴滴出行"
            pkg.contains("mobileticket") || pkg.contains("railway") || pkg.contains("12306") -> "铁路12306"
            pkg.contains("ctrip") -> "携程旅行"
            pkg.contains("taobao.trip") -> "飞猪旅行"
            pkg.contains("qunar") -> "去哪儿旅行"
            pkg == "com.ct.client" -> "中国电信"
            pkg.contains("mc10086") -> "中国移动"
            pkg.contains("unicom") -> "中国联通"
            pkg == "com.smk" -> "杭州市民卡"
            pkg.contains("kfc") -> "肯德基"
            pkg.contains("mcdonalds") -> "麦当劳"
            pkg.contains("vipshop") -> "唯品会"
            pkg.contains("dianping") -> "大众点评"
            pkg.contains("jingdong") || pkg.contains(".jd.") -> "京东"
            pkg.contains("taobao") -> "淘宝"
            pkg.contains("pinduoduo") -> "拼多多"
            pkg.contains("meituan") || pkg.contains("sankuai") -> "美团"
            pkg.contains("ele") -> "饿了么"
            pkg.contains("cainiao") -> "菜鸟"
            pkg.contains("sf.activity") -> "顺丰速运"
            pkg.contains("hihonor.cloudmusic") || pkg.contains("hihonor.hnmusic") -> "荣耀音乐"
            pkg.contains("netease.cloudmusic") -> "网易云音乐"
            pkg.contains("qqmusic") -> "QQ音乐"
            pkg.contains("chrome") -> "Chrome"
            pkg.contains("browser") -> "浏览器"
            pkg.contains("hiboard") || pkg.contains("huawei.intelligent") -> "负一屏"
            pkg.contains("appmarket") -> "应用市场"
            pkg.contains("systemmanager") -> "系统管家"
            pkg.contains("systemserver") -> "系统服务"
            pkg.contains("xhs") || pkg.contains("xingin") -> "小红书"
            pkg.contains("instagram") -> "Instagram"
            pkg.contains("tiktok") || pkg.contains("aweme") -> "抖音"
            pkg.contains("weibo") -> "微博"
            pkg.contains("bili") -> "Bilibili"
            pkg.contains("steam") -> "Steam"
            pkg.contains("authenticator") -> "Authenticator"
            pkg.contains("github") -> "GitHub"
            pkg.contains("bluetooth") -> "蓝牙"
            pkg.contains(".nfc") || pkg.endsWith("nfc") -> "NFC"
            pkg.contains("deskclock", ignoreCase = true) || pkg.contains("clock") -> "时钟"
            pkg.contains("android") -> "系统"
            else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}
