package com.example.inboxzero.core.notificationlistening.parser.implementations

import android.app.Notification
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.parser.NotificationParser
import com.example.inboxzero.core.notificationlistening.parser.NotificationRawInspector
import com.example.inboxzero.core.notificationlistening.parser.ParsedNotification
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import java.util.Locale

/**
 * 电子邮箱专属通知解析器 (`EmailParser`)
 *
 * 覆盖国际标准流派（Outlook、Gmail、ProtonMail、Thunderbird）与国内厂商推送流派（QQ邮箱、网易邮箱大师、139/189/阿里邮箱、系统自带邮件）：
 * 1. **后台废通知零开销拦截**：静默丢弃 Outlook `"正在优化数据库..."` (`v2.info` / `HxCore`) 与 QQ邮箱 `"邮件发送成功"` (`SEND_MAIL`) 等非来信状态；
 * 2. **多层引用栈切分与群聊式正序翻转 (`更早 -> 更新`)**：
 *    - 兼容国内外两大引用骨架（四字段信头表 `---原始邮件---` / `Original From:...Subject:...` 与单句引导行 `在...写道：` / `On/At...wrote:`）；
 *    - 自动提取被引用层的发言人姓名，彻底剥除信头元数据、校邮外部来信横幅、Canvas 自动页脚、客户端口号尾巴与 QQ/网易自动名片签名；
 *    - 将邮件天然的“上新下旧”引用栈反转为时间正序对话行（`发言人（回复 XXX）：纯正文`），自动补齐我方发信侧缺失的中间轮次；
 * 3. **多层中英瑞回复/转发前缀循环剥离**：兼容 `Re:`、`回复：`、`答复：`、`Re: 回复：`、`Fw:Re:`、`SV:` 等无限层嵌套；
 * 4. **严格四元回复链防串台编码**：生成 `包名 | 收件箱账号 | 发件人 | 归一化主题` 链标识，区分 `MAIL_ROOT|`（全新发起/转发，必建新卡）
 *    与 `MAIL_REPLY|`（相互回复，自动并入同收发方+同主题的活跃卡片），并强制 `isMentioned = false` 杜绝邮箱地址 `@` 误报。
 */
class EmailParser : NotificationParser {

    /**
     * 结构化单轮邮件发言片段（按时间正序组装前的原子单元）
     */
    internal data class EmailTurn(
        val speaker: String,
        val relationLabel: String,
        val body: String,
        val isQuotedHistory: Boolean
    ) {
        fun formatLine(): String = "$speaker（$relationLabel）：$body"
    }

    private data class RawQuoteSegment(
        val speaker: String?,
        val cleanBody: String
    )

    override fun parse(sbn: StatusBarNotification): ParsedNotification {
        Log.d("InboxZero_Parser", "📧 流量进入 [EmailParser] 电子邮箱专属通道 (${sbn.packageName})")

        val notification = sbn.notification
        val extras = notification.extras
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?.ifEmpty { extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim() }
            ?: ""
        val primaryText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim() ?: ""
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.trim()
        val tickerText = notification.tickerText?.toString()?.trim()
        @Suppress("DEPRECATION")
        val rawLocalExtra = extras.get("local")
        val hasLocalResyncExtra = (rawLocalExtra as? Number)?.toInt() == 1 ||
            rawLocalExtra == true ||
            rawLocalExtra?.toString()?.trim() == "1"
        val rawLog = NotificationRawInspector.inspect(sbn)

        val message = parseFields(
            systemKey = sbn.key,
            packageName = sbn.packageName,
            postTime = sbn.postTime,
            sbnTag = sbn.tag,
            channelId = notification.channelId.orEmpty(),
            flags = notification.flags,
            hasContentIntent = notification.contentIntent != null,
            rawTitle = rawTitle,
            primaryText = primaryText,
            bigText = bigText,
            subText = subText,
            summaryText = summaryText,
            tickerText = tickerText,
            hasLocalResyncExtra = hasLocalResyncExtra
        )

        return ParsedNotification(
            message = message,
            rawDataLog = rawLog
        )
    }

    internal fun parseFields(
        systemKey: String,
        packageName: String,
        postTime: Long,
        sbnTag: String? = null,
        channelId: String = "",
        flags: Int = 0,
        hasContentIntent: Boolean = true,
        rawTitle: String,
        primaryText: String,
        bigText: String,
        subText: String? = null,
        summaryText: String? = null,
        tickerText: String? = null,
        hasLocalResyncExtra: Boolean = false
    ): InboxMessage {
        // 1. 过滤非来信的客户端后台维护与发信成功回执（返回空 content 由 Scheduler 直接丢弃，0 Token 不入库）
        if (shouldDropNonIncomingMailNoise(
                sbnTag = sbnTag,
                channelId = channelId,
                flags = flags,
                hasContentIntent = hasContentIntent,
                rawTitle = rawTitle,
                primaryText = primaryText,
                bigText = bigText,
                subText = subText
            )
        ) {
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = "",
                content = "",
                attachmentType = 0,
                messageType = 3,
                isMentioned = false,
                senderName = ""
            )
        }

        // 2. 如果是邮件发送失败告警，作为高优服务单向警报保留
        if (isMailSendFailureAlert(rawTitle, primaryText)) {
            val alertText = primaryText.ifEmpty { bigText }.ifEmpty { rawTitle }
            return InboxMessage(
                systemKey = systemKey,
                packageName = packageName,
                appCategory = AppCategory.WORK.code,
                postTime = postTime,
                title = rawTitle.ifEmpty { "邮件发送失败" },
                content = alertText,
                attachmentType = 0,
                messageType = 3,
                isMentioned = false,
                groupName = null,
                senderName = rawTitle.ifEmpty { "邮件系统" }
            )
        }

        // 3. 提取收件邮箱账号（多账号防混淆第一维）
        val recipientMailbox = extractRecipientMailbox(
            subText = subText,
            summaryText = summaryText,
            channelId = channelId
        )

        // 4. 提取发件人名称（多账号防混淆第二维）
        val cleanSender = cleanSenderDisplayName(rawTitle).ifEmpty { "未知发件人" }

        // 5. 切分邮件原始主题与原始正文
        val (rawSubject, rawBodyPart) = splitSubjectAndBody(
            primaryText = primaryText,
            bigText = bigText,
            tickerText = tickerText
        )

        // 6. 循环剥离多层 Re:/回复：/Fw:/转发：前缀，识别是否为相互回复链
        val subjectInfo = parseSubjectPrefixes(rawSubject)
        val normalizedSubject = subjectInfo.cleanSubject.ifEmpty { "无主题邮件" }

        // 7. 切分引用栈、深度剥离信头与小尾巴，并反转为从早到晚（更早 -> 更新）的群聊式对话行
        val chronologicalTurns = extractChronologicalTurns(
            rawBody = rawBodyPart,
            outerSender = cleanSender,
            normalizedSubject = normalizedSubject,
            isReply = subjectInfo.isReply,
            isForward = subjectInfo.isForward
        )
        val formattedContent = chronologicalTurns.joinToString("\n") { it.formatLine() }

        // 8. 构造严格的四元回复链标记写入 senderId，交由 MessageRepository 执行精确聚合或分卡
        val chainKey = buildMailChainKey(
            packageName = packageName,
            recipientMailbox = recipientMailbox,
            senderName = cleanSender,
            normalizedSubject = normalizedSubject
        )
        val chainMarker = if (subjectInfo.isReply) {
            "$MAIL_REPLY_MARKER_PREFIX$chainKey"
        } else {
            "$MAIL_ROOT_MARKER_PREFIX$chainKey"
        }

        val displayCardTitle = "$cleanSender · $normalizedSubject"
        val inferredCategoryCode = inferEmailCategory(
            packageName = packageName,
            senderName = cleanSender,
            subject = normalizedSubject,
            content = formattedContent
        ).code

        val isLocalUnreadResync = hasLocalResyncExtra ||
            channelId.trim().equals("NO_SOUND_VIBRATE", ignoreCase = true)

        return InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = inferredCategoryCode,
            postTime = postTime,
            title = displayCardTitle,
            content = formattedContent,
            attachmentType = 0,
            messageType = 3,          // 0ms 免防抖直通 + 隐藏无效内联聊天回复框
            isMentioned = false,      // 邮件绝不触发群聊 @我（彻底根除 a@b.com 邮箱地址误报）
            groupName = normalizedSubject,
            senderName = cleanSender,
            senderId = chainMarker,
            isLocalResync = isLocalUnreadResync
        )
    }

    private enum class PrefixKind {
        REPLY,
        FORWARD
    }

    internal data class SubjectPrefixResult(
        val cleanSubject: String,
        val isReply: Boolean,
        val isForward: Boolean
    )

    internal fun parseSubjectPrefixes(rawSubject: String): SubjectPrefixResult {
        var remaining = rawSubject.trim()
        var outermostKind: PrefixKind? = null
        var sawAnyReply = false
        var sawAnyForward = false

        while (remaining.isNotEmpty()) {
            val replyMatch = LEADING_REPLY_PREFIX_REGEX.find(remaining)
            if (replyMatch != null) {
                if (outermostKind == null) outermostKind = PrefixKind.REPLY
                sawAnyReply = true
                remaining = remaining.substring(replyMatch.range.last + 1).trimStart()
                continue
            }

            val forwardMatch = LEADING_FORWARD_PREFIX_REGEX.find(remaining)
            if (forwardMatch != null) {
                if (outermostKind == null) outermostKind = PrefixKind.FORWARD
                sawAnyForward = true
                remaining = remaining.substring(forwardMatch.range.last + 1).trimStart()
                continue
            }

            break
        }

        // 仅当最外层动作为回复（如 "Re: ..."、"回复：..."、"Re: 回复：..."、"Re: Fw: ..."）时，才归入相互回复链；
        // 若最外层为转发（如 #823 "Fw:Re: PR #14"），属于将外部邮件新转发给收件人，开启独立新卡片。
        val isReplyAction = (outermostKind == PrefixKind.REPLY)
        val isForwardAction = (outermostKind == PrefixKind.FORWARD) || (sawAnyForward && !sawAnyReply)

        return SubjectPrefixResult(
            cleanSubject = remaining.trim(),
            isReply = isReplyAction,
            isForward = isForwardAction
        )
    }

    private fun splitSubjectAndBody(
        primaryText: String,
        bigText: String,
        tickerText: String?
    ): Pair<String, String> {
        val normalizedBig = bigText.replace("\r\n", "\n").trim()
        val normalizedPrimary = primaryText.replace("\r\n", "\n").trim()

        // 1. Outlook / Gmail / 网易邮箱大师标准 BigTextStyle：首行是完整主题，首个换行后是正文 + 引用
        if (normalizedBig.contains('\n')) {
            val firstNewline = normalizedBig.indexOf('\n')
            val subj = normalizedBig.substring(0, firstNewline).trim()
            val body = normalizedBig.substring(firstNewline + 1).trim()
            if (subj.isNotEmpty()) {
                return subj to body
            }
        }

        // 2. Gmail 另一常见形态：primaryText 是纯主题，而 bigText 是纯正文（不含主题首行）
        if (normalizedPrimary.isNotEmpty() &&
            normalizedBig.isNotEmpty() &&
            normalizedBig != normalizedPrimary &&
            !normalizedPrimary.contains(" • ")
        ) {
            val body = if (normalizedBig.startsWith(normalizedPrimary)) {
                normalizedBig.removePrefix(normalizedPrimary).trimStart('\n', ' ', '•', '-')
            } else {
                normalizedBig
            }
            return normalizedPrimary to body.trim()
        }

        // 3. Outlook 单行紧凑文本回退："主题 • 正文"
        if (normalizedPrimary.contains(" • ")) {
            val idx = normalizedPrimary.indexOf(" • ")
            val subj = normalizedPrimary.substring(0, idx).trim()
            val body = normalizedPrimary.substring(idx + 3).trim()
            if (subj.isNotEmpty()) {
                return subj to body
            }
        }

        // 4. 国内邮箱厂商推送（如 QQ邮箱 VPushChannel_1）：text 与 bigText 均仅包含邮件主题
        val fallbackSubject = normalizedPrimary.ifEmpty { normalizedBig }.ifEmpty { tickerText.orEmpty().trim() }
        return fallbackSubject to ""
    }

    /**
     * 将单封邮件正文（可能含多层逆序引用栈）拆解、洗净并翻转为时间正序（`更早 -> 更新`）对话行列表。
     */
    internal fun extractChronologicalTurns(
        rawBody: String,
        outerSender: String,
        normalizedSubject: String,
        isReply: Boolean,
        isForward: Boolean
    ): List<EmailTurn> {
        val fallbackSubjectPlaceholder = "[主题：$normalizedSubject]"

        if (rawBody.isBlank()) {
            val label = when {
                isReply -> "回复邮件"
                isForward -> "转发邮件"
                else -> "发起邮件"
            }
            return listOf(
                EmailTurn(
                    speaker = outerSender,
                    relationLabel = label,
                    body = fallbackSubjectPlaceholder,
                    isQuotedHistory = false
                )
            )
        }

        val preCleaned = stripGlobalBannersAndFooters(rawBody)
        val splitMatches = QUOTE_BLOCK_START_REGEX.findAll(preCleaned).toList()

        // 无引用块：单段直接清洗返回
        if (splitMatches.isEmpty()) {
            val singleBody = cleanSegmentText(preCleaned, outerSender)
                .take(MAX_CLEAN_TURN_CHARS)
                .ifEmpty { fallbackSubjectPlaceholder }
            val label = when {
                isReply -> "回复邮件"
                isForward -> "转发邮件"
                else -> "发起邮件"
            }
            return listOf(
                EmailTurn(
                    speaker = outerSender,
                    relationLabel = label,
                    body = singleBody,
                    isQuotedHistory = false
                )
            )
        }

        // 切出栈顶最新发言 (Segment 0) 与后续各层历史引用块 (Segment 1..k，原顺序为上新下旧)
        val freshRaw = preCleaned.substring(0, splitMatches.first().range.first)
        val freshClean = cleanSegmentText(freshRaw, outerSender).take(MAX_CLEAN_TURN_CHARS)

        val quotedNewestToOldest = splitMatches.mapIndexed { idx, match ->
            val segStart = match.range.first
            val segEnd = if (idx + 1 < splitMatches.size) {
                splitMatches[idx + 1].range.first
            } else {
                preCleaned.length
            }
            parseQuotedSegment(
                rawSegment = preCleaned.substring(segStart, segEnd),
                normalizedSubject = normalizedSubject
            )
        }

        // 1. 转发场景（如 #823 Fw:Re:...）：若外层转发无个人附言，合并为单行「转发 原作者」；若有附言，先展示原邮件再展示转发附言
        if (isForward && !isReply) {
            val topQuoted = quotedNewestToOldest.firstOrNull()
            val origAuthor = topQuoted?.speaker?.takeIf { it.isNotBlank() }
            val origBody = topQuoted?.cleanBody.orEmpty().take(MAX_CLEAN_TURN_CHARS)

            return when {
                freshClean.isEmpty() -> {
                    val relation = if (origAuthor != null) "转发 $origAuthor" else "转发邮件"
                    listOf(
                        EmailTurn(
                            speaker = outerSender,
                            relationLabel = relation,
                            body = origBody.ifEmpty { fallbackSubjectPlaceholder },
                            isQuotedHistory = false
                        )
                    )
                }

                origBody.isNotEmpty() -> {
                    listOf(
                        EmailTurn(
                            speaker = origAuthor ?: "原发件人",
                            relationLabel = "原邮件",
                            body = origBody,
                            isQuotedHistory = true
                        ),
                        EmailTurn(
                            speaker = outerSender,
                            relationLabel = if (origAuthor != null) "转发 $origAuthor" else "转发邮件",
                            body = freshClean,
                            isQuotedHistory = false
                        )
                    )
                }

                else -> {
                    listOf(
                        EmailTurn(
                            speaker = outerSender,
                            relationLabel = if (origAuthor != null) "转发 $origAuthor" else "转发邮件",
                            body = freshClean,
                            isQuotedHistory = false
                        )
                    )
                }
            }
        }

        // 2. 相互回复场景：将有效历史引用层反转为时间正序（更早 -> 更新），再将本封最新回复置于最末！
        val validQuotedOldestToNewest = quotedNewestToOldest
            .filter { it.cleanBody.isNotEmpty() }
            .take(MAX_QUOTED_LAYERS_PER_MAIL)
            .reversed()

        val result = ArrayList<EmailTurn>(validQuotedOldestToNewest.size + 1)
        validQuotedOldestToNewest.forEachIndexed { idx, quoted ->
            val speaker = quoted.speaker?.takeIf { it.isNotBlank() } ?: "对方"
            val prevSpeaker = if (idx > 0) {
                validQuotedOldestToNewest[idx - 1].speaker?.takeIf { it.isNotBlank() }
            } else {
                // 在双人往返回复链中，若被引用的上一封发言人与本封收到的发件人不同（如 #1158 Letian Zhou != Samuel Luke），
                // 说明该层正是回复给 outerSender 的中间轮！
                outerSender.takeIf { !it.equals(speaker, ignoreCase = true) }
            }
            val relation = if (prevSpeaker != null && !prevSpeaker.equals(speaker, ignoreCase = true)) {
                "回复 $prevSpeaker"
            } else {
                "前序邮件"
            }
            result.add(
                EmailTurn(
                    speaker = speaker,
                    relationLabel = relation,
                    body = quoted.cleanBody.take(MAX_QUOTED_SNIPPET_CHARS),
                    isQuotedHistory = true
                )
            )
        }

        val immediateParentSpeaker = result.lastOrNull()?.speaker
            ?: quotedNewestToOldest.firstOrNull()?.speaker?.takeIf { it.isNotBlank() }
        val latestRelation = when {
            !isReply && !isForward -> "发起邮件"
            immediateParentSpeaker != null && !immediateParentSpeaker.equals(outerSender, ignoreCase = true) -> {
                "回复 $immediateParentSpeaker"
            }
            else -> "回复邮件"
        }

        result.add(
            EmailTurn(
                speaker = outerSender,
                relationLabel = latestRelation,
                body = freshClean.ifEmpty { fallbackSubjectPlaceholder },
                isQuotedHistory = false
            )
        )

        return result
    }

    /**
     * 解析单个被引用邮件块（兼容四字段信头表与 `wrote:`/`写道：` 单句引导行），提取发言人与纯正文。
     */
    private fun parseQuotedSegment(
        rawSegment: String,
        normalizedSubject: String
    ): RawQuoteSegment {
        val working = rawSegment.trim()
        if (working.isEmpty()) return RawQuoteSegment(null, "")

        // 分支 B：Gmail / 网易 163 / iOS 邮件单句引导行（"在 ... 写道：" / "On/At ... wrote:" / "Den ... skrev ...:"）
        val wroteZhMatch = WROTE_HEADER_ZH_REGEX.find(working)
        if (wroteZhMatch != null) {
            val speaker = extractSpeakerFromWroteHeader(wroteZhMatch.groupValues[1])
            val bodyPart = working.substring(wroteZhMatch.range.last + 1)
            return RawQuoteSegment(
                speaker = speaker,
                cleanBody = cleanSegmentText(bodyPart, speaker)
            )
        }

        val wroteEnMatch = WROTE_HEADER_EN_REGEX.find(working)
        if (wroteEnMatch != null) {
            val speaker = extractSpeakerFromWroteHeader(wroteEnMatch.groupValues[1])
            val bodyPart = working.substring(wroteEnMatch.range.last + 1)
            return RawQuoteSegment(
                speaker = speaker,
                cleanBody = cleanSegmentText(bodyPart, speaker)
            )
        }

        val wroteSvMatch = WROTE_HEADER_SV_REGEX.find(working)
        if (wroteSvMatch != null) {
            val speaker = extractDisplayNameFromAddress(wroteSvMatch.groupValues[1])
            val bodyPart = working.substring(wroteSvMatch.range.last + 1)
            return RawQuoteSegment(
                speaker = speaker,
                cleanBody = cleanSegmentText(bodyPart, speaker)
            )
        }

        // 分支 A：腾讯 / 微软 / 阿里 / 网易四字段信头表（"---原始邮件--- 发件人:... 主题:..." 或 "Original From:... Subject:..."）
        val afterBanner = working.replaceFirst(QUOTE_DIVIDER_BANNER_LEAD_REGEX, "").trimStart()
        val fromMatch = FOUR_FIELD_FROM_CAPTURE_REGEX.find(afterBanner)
        val extractedSpeaker = fromMatch?.groupValues?.getOrNull(1)
            ?.let { extractDisplayNameFromAddress(it) }
            ?.takeIf { it.isNotBlank() }

        // 优先直接定位到 Subject / 主题 / Ämne 字段末尾一刀切断，将中间夹杂的所有时间、收件人、抄送、引号、分号彻底连根拔除
        val headerInspectWindow = afterBanner.take(HEADER_SEARCH_WINDOW_CHARS)
        val subjectFieldMatch = SUBJECT_FIELD_ANCHOR_REGEX.find(headerInspectWindow)
        if (subjectFieldMatch != null) {
            var afterSubject = afterBanner.substring(subjectFieldMatch.range.last + 1).trimStart()
            afterSubject = stripLeadingQuotedSubjectLine(afterSubject, normalizedSubject)
            return RawQuoteSegment(
                speaker = extractedSpeaker,
                cleanBody = cleanSegmentText(afterSubject, extractedSpeaker)
            )
        }

        // 若通知在到达 Subject: 之前就被系统截断（如真机 #823 截断在 To: 半途）：
        // 若存在换行，剔除首部纯信头行；若全为单行信头残片，返回空正文（仅保留提取出的原作者姓名）
        if (fromMatch != null) {
            val remainingLines = afterBanner.lines()
                .dropWhile { line -> HEADER_LINE_ONLY_REGEX.containsMatchIn(line.trim()) }
                .joinToString("\n")
                .trim()
            return RawQuoteSegment(
                speaker = extractedSpeaker,
                cleanBody = cleanSegmentText(remainingLines, extractedSpeaker)
            )
        }

        // 兜底：纯 "---原始邮件---" 分隔线后直接跟正文（未附带信头字段）
        return RawQuoteSegment(
            speaker = null,
            cleanBody = cleanSegmentText(afterBanner, null)
        )
    }

    private fun stripLeadingQuotedSubjectLine(
        afterSubject: String,
        normalizedSubject: String
    ): String {
        val withoutPrefixes = stripRepeatedReplyForwardPrefixes(afterSubject)
        if (normalizedSubject.isNotEmpty() &&
            withoutPrefixes.startsWith(normalizedSubject, ignoreCase = true)
        ) {
            return withoutPrefixes.substring(normalizedSubject.length)
                .trimStart(' ', '\t', '\n', ';', '；', '。')
        }
        // 若被转发/引用邮件的内层主题与外层主题不同，但保留了换行符，按首行切掉内层主题
        val newlineIdx = afterSubject.indexOf('\n')
        if (newlineIdx in 1..120) {
            return afterSubject.substring(newlineIdx + 1).trimStart()
        }
        return withoutPrefixes
    }

    private fun stripRepeatedReplyForwardPrefixes(text: String): String {
        var rem = text.trimStart()
        while (rem.isNotEmpty()) {
            val r = LEADING_REPLY_PREFIX_REGEX.find(rem)
            if (r != null) {
                rem = rem.substring(r.range.last + 1).trimStart()
                continue
            }
            val f = LEADING_FORWARD_PREFIX_REGEX.find(rem)
            if (f != null) {
                rem = rem.substring(f.range.last + 1).trimStart()
                continue
            }
            break
        }
        return rem
    }

    private fun stripGlobalBannersAndFooters(raw: String): String {
        return raw
            .replace("\r\n", "\n")
            .replace(SAFETY_BANNER_ZH_REGEX, " ")
            .replace(SAFETY_BANNER_EN_REGEX, " ")
            .replace(SAFETY_BANNER_SV_REGEX, " ")
            .replace(CANVAS_ANNOUNCEMENT_FOOTER_REGEX, " ")
            .replace(EXTERNAL_TAG_PREFIX_REGEX, "")
            .trim()
    }

    private fun cleanSegmentText(rawSegment: String, speakerName: String?): String {
        if (rawSegment.isBlank()) return ""

        var cleaned = stripGlobalBannersAndFooters(rawSegment)
            // 剥除邮件客户端引用行首常见的 '>' 嵌套符号
            .replace(LEADING_QUOTE_CARET_REGEX, " ")

        cleaned = collapseWhitespace(cleaned)
        if (cleaned.isEmpty()) return ""

        // 循环剥除段尾可能叠加出现的客户端签名小尾巴、半截截断信头残片与电子名片
        var changed = true
        while (changed && cleaned.isNotEmpty()) {
            changed = false
            val withoutTruncatedHeaderStub = cleaned.replace(TRAILING_TRUNCATED_HEADER_STUB_REGEX, "").trim()
            if (withoutTruncatedHeaderStub != cleaned) {
                cleaned = withoutTruncatedHeaderStub
                changed = true
            }

            val withoutClientTail = cleaned.replace(CLIENT_SIGNATURE_TAIL_REGEX, "").trim()
            if (withoutClientTail != cleaned) {
                cleaned = withoutClientTail
                changed = true
            }

            if (!speakerName.isNullOrBlank()) {
                val escapedSpeaker = Regex.escape(speakerName.trim())
                val speakerCardRegex = Regex(
                    """(?:\s*[-—_]{0,3}\s*)$escapedSpeaker\s*<?[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}>?[;；。.\s]*$""",
                    RegexOption.IGNORE_CASE
                )
                val withoutCard = cleaned.replace(speakerCardRegex, "").trim()
                if (withoutCard != cleaned) {
                    cleaned = withoutCard
                    changed = true
                }
            }
        }

        return cleaned.trim()
    }

    private fun extractSpeakerFromWroteHeader(rawBeforeWrote: String): String? {
        var candidate = rawBeforeWrote.trim().trimEnd(',', '，', ';')
        var fallbackEmail: String? = null

        val angleMatch = TRAILING_ANGLE_EMAIL_REGEX.find(candidate)
        if (angleMatch != null) {
            fallbackEmail = angleMatch.groupValues[1].trim()
            candidate = candidate.substring(0, angleMatch.range.first).trim()
        }

        // 剥除日期与最后一个时间点（如 "2026-12-03 16:25:15，" 或 "Thu, Dec 3, 2026 at 4:25 PM "）之前的前缀
        val timeMatches = TIME_TOKEN_IN_WROTE_REGEX.findAll(candidate).toList()
        if (timeMatches.isNotEmpty()) {
            candidate = candidate.substring(timeMatches.last().range.last + 1).trim()
        } else {
            val lastComma = maxOf(candidate.lastIndexOf('，'), candidate.lastIndexOf(','))
            if (lastComma >= 0) {
                candidate = candidate.substring(lastComma + 1).trim()
            }
        }

        val cleanName = candidate.trim('"', '\'', ' ', ',', '，', '、', ';', '；')
        return cleanName.ifEmpty { fallbackEmail }
    }

    private fun extractDisplayNameFromAddress(rawAddress: String): String {
        val trimmed = rawAddress.trim().trimEnd(';', '；', ',', '，')
        val angleIdx = trimmed.indexOf('<')
        if (angleIdx > 0) {
            val name = trimmed.substring(0, angleIdx).trim().trim('"', '\'')
            if (name.isNotEmpty()) return name
        }
        if (angleIdx == 0 && trimmed.endsWith(">")) {
            return trimmed.substring(1, trimmed.length - 1).trim()
        }
        return trimmed.trim('"', '\'')
    }

    private fun inferEmailCategory(
        packageName: String,
        senderName: String,
        subject: String,
        content: String
    ): AppCategory {
        val fullText = "$senderName $subject $content"
        val baseInferred = AppCategory.inferCategory(
            packageName = packageName,
            messageType = 3,
            title = subject,
            senderName = senderName,
            groupName = subject,
            content = content
        )
        val resolved = if (fullText.contains("验证码") || fullText.contains("verification code", ignoreCase = true)) {
            AppCategory.SERVICE
        } else {
            baseInferred
        }
        // 电子邮箱客户端绝不归入即时通讯「聊天 (CHAT)」页签
        return if (resolved == AppCategory.CHAT) AppCategory.WORK else resolved
    }

    private fun extractRecipientMailbox(
        subText: String?,
        summaryText: String?,
        channelId: String
    ): String {
        val sub = subText?.trim().orEmpty()
        if (sub.contains("@")) {
            return sub.lowercase(Locale.ROOT)
        }
        val summary = summaryText?.trim().orEmpty()
        if (summary.contains("@")) {
            return summary.lowercase(Locale.ROOT)
        }
        val chMatch = CHANNEL_ACCOUNT_EMAIL_REGEX.find(channelId)
        if (chMatch != null) {
            return chMatch.groupValues[1].lowercase(Locale.ROOT)
        }
        if (sub.isNotEmpty() && !GENERIC_SUBTEXT_LABELS.contains(sub.lowercase(Locale.ROOT))) {
            return sub.lowercase(Locale.ROOT)
        }
        return DEFAULT_MAILBOX_KEY
    }

    private fun cleanSenderDisplayName(rawTitle: String): String {
        val tencentStripped = TencentNotificationHelper.normalizeConversationTitle(rawTitle).cleanText
        val mailBadgeStripped = tencentStripped
            .replace(MAIL_LEADING_UNREAD_BADGE_REGEX, "")
            .replace(MAIL_TRAILING_UNREAD_BADGE_REGEX, "")
            .trim()
        return extractDisplayNameFromAddress(mailBadgeStripped)
            .ifEmpty { mailBadgeStripped }
            .ifEmpty { tencentStripped }
    }

    private fun shouldDropNonIncomingMailNoise(
        sbnTag: String?,
        channelId: String,
        flags: Int,
        hasContentIntent: Boolean,
        rawTitle: String,
        primaryText: String,
        bigText: String,
        subText: String?
    ): Boolean {
        if (isMailSendFailureAlert(rawTitle, primaryText)) return false

        val chLower = channelId.lowercase(Locale.ROOT).trim()
        if (chLower == "v2.info" || chLower == "send_mail" || chLower == "mail_send" || chLower.contains("sync_status")) {
            return true
        }
        if (sbnTag.equals("HxCore", ignoreCase = true)) {
            return true
        }

        val combined = "$rawTitle $primaryText $bigText".trim()
        if (combined.isEmpty()) return true

        val combinedLower = combined.lowercase(Locale.ROOT)
        if (TRANSIENT_NON_MAIL_PHRASES.any { combinedLower.contains(it) }) {
            return true
        }

        // Outlook 等客户端无点击意图且标记 LOCAL_ONLY 的纯内部通知
        if (!hasContentIntent &&
            (flags and Notification.FLAG_LOCAL_ONLY) != 0 &&
            subText.isNullOrBlank()
        ) {
            return true
        }

        // 多封邮件折叠纯数字壳（无具体主题也无正文，如 "3 封新邮件"）
        if (MULTI_MAIL_COUNT_ONLY_REGEX.matches(rawTitle) && primaryText.isBlank() && bigText.isBlank()) {
            return true
        }

        return false
    }

    private fun isMailSendFailureAlert(rawTitle: String, primaryText: String): Boolean {
        val combined = "$rawTitle $primaryText".lowercase(Locale.ROOT)
        return combined.contains("发送失败") ||
            combined.contains("发信失败") ||
            combined.contains("未能发送") ||
            combined.contains("failed to send") ||
            combined.contains("delivery failed")
    }

    private fun collapseWhitespace(input: String): String {
        return input.replace(WHITESPACE_COLLAPSE_REGEX, " ").trim()
    }

    companion object {
        const val MAIL_ROOT_MARKER_PREFIX = "MAIL_ROOT|"
        const val MAIL_REPLY_MARKER_PREFIX = "MAIL_REPLY|"
        private const val DEFAULT_MAILBOX_KEY = "default_mailbox"

        private const val HEADER_SEARCH_WINDOW_CHARS = 380
        private const val MAX_QUOTED_LAYERS_PER_MAIL = 4
        private const val MAX_QUOTED_SNIPPET_CHARS = 180
        private const val MAX_CLEAN_TURN_CHARS = 360
        private const val DEDUP_COMPARISON_PREFIX_LEN = 16
        private const val MIN_DEDUP_QUOTE_NORM_LEN = 4

        val SUPPORTED_EMAIL_PACKAGES = setOf(
            "com.microsoft.office.outlook",
            "com.tencent.androidqqmail",
            "com.google.android.gm",
            "com.netease.mobimail",
            "com.netease.mail",
            "com.sina.mail",
            "cn.cj.pe",
            "com.corp21cn.mail189",
            "com.alibaba.cloudmail",
            "com.android.email",
            "com.vivo.email",
            "com.xiaomi.email",
            "com.huawei.email",
            "com.samsung.android.email.provider",
            "ch.protonmail.android",
            "com.fsck.k9"
        )

        private val GENERIC_SUBTEXT_LABELS = setOf(
            "新邮件", "邮件", "收件箱", "inbox", "mail", "email"
        )

        private val TRANSIENT_NON_MAIL_PHRASES = listOf(
            "正在优化数据库",
            "optimizing database",
            "正在同步邮件",
            "正在同步...",
            "syncing mail",
            "邮件发送成功",
            "邮件已发送",
            "正在发送邮件",
            "正在发送...",
            "mail sent"
        )

        // 支持中/英/瑞/德多语种回复前缀：Re:, 回复：, 答复：, 自动回复:, SV: (Swedish Svar), AW:
        private val LEADING_REPLY_PREFIX_REGEX = Regex(
            """^(?:re|回复|答复|自动回复|sv|aw)\s*[:：]\s*""",
            RegexOption.IGNORE_CASE
        )

        // 支持中/英/瑞多语种转发前缀：Fw:, Fwd:, 转发：, VB: (Swedish Vidarebefordrat)
        private val LEADING_FORWARD_PREFIX_REGEX = Regex(
            """^(?:fw|fwd|转发|vb)\s*[:：]\s*""",
            RegexOption.IGNORE_CASE
        )

        private val CHANNEL_ACCOUNT_EMAIL_REGEX = Regex(
            """account_([^\s|:;]+@[^\s|:;]+)""",
            RegexOption.IGNORE_CASE
        )

        private val SAFETY_BANNER_ZH_REGEX = Regex(
            """你通常不会收到来自\s*\S+\s*的电子邮件[。.]?\s*了解为什么这一点很重要[。.]?\s*"""
        )

        private val SAFETY_BANNER_EN_REGEX = Regex(
            """You don't often get email from\s*\S+[.]?\s*Learn why this is important[.]?\s*""",
            RegexOption.IGNORE_CASE
        )

        private val SAFETY_BANNER_SV_REGEX = Regex(
            """Du får inte ofta e-post från\s*\S+[.]?\s*Läs om varför det här är viktigt[.]?\s*""",
            RegexOption.IGNORE_CASE
        )

        private val CANVAS_ANNOUNCEMENT_FOOTER_REGEX = Regex(
            """Replies to this email will be posted as a reply to the announcement,?\s*which will be seen by everyone in the course[.]?""",
            RegexOption.IGNORE_CASE
        )

        private val EXTERNAL_TAG_PREFIX_REGEX = Regex(
            """^(?:\[(?:External|EXTERNAL|外部邮件|外部)\]\s*)+"""
        )

        private val LEADING_QUOTE_CARET_REGEX = Regex("""(?m)^\s*>+\s*""")

        // 兜底剥除在 ~215 字通知长度上限处被系统腰斩、尚未露出完整后续字段的句末残缺信头（如 "... 发件人: 周乐田 <luke"）
        private val TRAILING_TRUNCATED_HEADER_STUB_REGEX = Regex(
            """\s+(?:[-_]{2,}\s*)?(?:Original From|发件人|Från)\s*[:：][^\n]{0,65}$""",
            RegexOption.IGNORE_CASE
        )

        private val CLIENT_SIGNATURE_TAIL_REGEX = Regex(
            """(?:\s*[-—_]{0,3}\s*(?:获取\s*Outlook\s*for\s*(?:Android|iOS|Mac|Windows)|Get\s+Outlook\s+for\s+(?:Android|iOS|Mac|Windows)|签名由\s*网易邮箱大师\s*定制|发自\s*网易邮箱大师|发自我的\s*(?:iPhone|iPad|Mac|华为\S*|小米\S*|荣耀\S*|vivo\S*|OPPO\S*|一加\S*|三星\S*|手机|网易邮箱大师|QQ邮箱|阿里邮箱)|来自\s*(?:网易邮箱大师|QQ邮箱|阿里邮箱|139邮箱|189邮箱)|Sent\s+from\s+(?:my\s+)?(?:iPhone|iPad|Galaxy|Android|Phone|Mail\s+for\s+Windows|Yahoo\s+Mail|Proton\s*Mail))[。.\s]*)+$""",
            RegexOption.IGNORE_CASE
        )

        /**
         * 统一匹配所有主流邮件引用块起点：
         * 1. 显式分隔横幅：`---原始邮件---`、`---- 回复的原邮件 ----`、`-----Original Message-----`、`---转发的邮件---`（并原子吞并紧随其后的首信头词防止双重切分）；
         * 2. 无横幅四字段信头块：`Original From:` / `From:` / `发件人:`（后方 240 字内紧邻 `Sent/Date/To/Subject` 等信头键）；
         * 3. Gmail / 网易 163 / iOS 单句引导行：`在 2026-... 写道：`、`On/At ... wrote:`、`Den ... skrev ...:`。
         */
        private val QUOTE_BLOCK_START_REGEX = Regex(
            """(?:[-_]{2,}\s*(?:原始邮件|回复的原邮件|转发的邮件|原邮件|历史邮件|Original Message|Forwarded [Mm]essage|Reply Message)\s*[-_]{2,}(?:\s*(?:(?:Original From|From|发件人|Från)\s*[:：]|在\s*\d{4}[-年/.]\d{1,2}[-月/.]\d{1,2}[^\n]{0,95}?写道\s*[:：]|\b(?:On|At)\s+[^\n]{6,115}?\bwrote\s*:))?|(?<!\w)(?:Original From|From|发件人|Från)\s*[:：]\s*(?=.{1,240}?(?:Sent Time|Sent|Date|发送时间|发送日期|日期|时间|Skickat|To|收件人|Till|Subject|主题|Ämne)\s*[:：])|在\s*\d{4}[-年/.]\d{1,2}[-月/.]\d{1,2}[^\n]{0,95}?写道\s*[:：]|\b(?:On|At)\s+(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun|[A-Z][a-z]{2,8}|\d{1,4})[^\n]{6,115}?\bwrote\s*:|\bDen\s+[^\n]{6,115}?\bskrev\s+[^:\n]{1,60}?:)""",
            RegexOption.IGNORE_CASE
        )

        private val QUOTE_DIVIDER_BANNER_LEAD_REGEX = Regex(
            """^[-_]{2,}\s*(?:原始邮件|回复的原邮件|转发的邮件|原邮件|历史邮件|Original Message|Forwarded [Mm]essage|Reply Message)\s*[-_]{2,}\s*""",
            RegexOption.IGNORE_CASE
        )

        private val FOUR_FIELD_FROM_CAPTURE_REGEX = Regex(
            """^(?:Original From|From|发件人|Från)\s*[:：]\s*(.+?)(?=\s*(?:Sent Time|Sent|Date|发送时间|发送日期|日期|时间|Skickat|To|收件人|Till|Cc|抄送|Subject|主题|Ämne)\s*[:：]|$)""",
            RegexOption.IGNORE_CASE
        )

        private val SUBJECT_FIELD_ANCHOR_REGEX = Regex(
            """(?:Subject|主题|Ämne)\s*[:：]\s*""",
            RegexOption.IGNORE_CASE
        )

        private val HEADER_LINE_ONLY_REGEX = Regex(
            """^(?:Original From|From|发件人|Från|Sent Time|Sent|Date|发送时间|发送日期|日期|时间|Skickat|To|收件人|Till|Cc|抄送)\s*[:：]""",
            RegexOption.IGNORE_CASE
        )

        private val WROTE_HEADER_ZH_REGEX = Regex(
            """^(?:[-_]{2,}\s*)?在\s*(.+?)\s*写道\s*[:：]\s*"""
        )

        private val WROTE_HEADER_EN_REGEX = Regex(
            """^(?:[-_]{2,}\s*)?(?:On|At)\s+(.+?)\s+wrote\s*:\s*""",
            RegexOption.IGNORE_CASE
        )

        private val WROTE_HEADER_SV_REGEX = Regex(
            """^(?:[-_]{2,}\s*)?Den\s+.+?\bskrev\s+([^:\n]{1,60}?)\s*:\s*""",
            RegexOption.IGNORE_CASE
        )

        private val TRAILING_ANGLE_EMAIL_REGEX = Regex("""<([^>]+)>\s*$""")

        private val TIME_TOKEN_IN_WROTE_REGEX = Regex(
            """\d{1,2}:\d{2}(?::\d{2})?(?:[\s\u202F]*[APap][Mm])?"""
        )

        private val MULTI_MAIL_COUNT_ONLY_REGEX = Regex(
            """^\d+\s*(?:封新邮件|封未读邮件|封未读|封邮件|new emails?|new messages?)$""",
            RegexOption.IGNORE_CASE
        )

        private val MAIL_LEADING_UNREAD_BADGE_REGEX = Regex(
            """^(?:\[\d+\+?\s*封(?:以上)?(?:新邮件|未读邮件|未读|邮件)?\]\s*)+"""
        )

        private val MAIL_TRAILING_UNREAD_BADGE_REGEX = Regex(
            """(?:\s*[（\(]\d+\+?\s*封(?:以上)?(?:新邮件|未读邮件|未读|邮件)?[）\)]|\s*\[\d+\+?\s*封(?:以上)?(?:新邮件|未读邮件|未读|邮件)?\])+$"""
        )

        private val TURN_LINE_PARSE_REGEX = Regex("""^(.+?)（[^）]+）：(.*)$""")
        private val NORM_NON_WORD_REGEX = Regex("""[^\p{L}\p{N}]""")
        private val WHITESPACE_COLLAPSE_REGEX = Regex("""\s+""")

        fun isEmailPackage(packageName: String): Boolean {
            val lower = packageName.lowercase(Locale.ROOT).trim()
            return lower in SUPPORTED_EMAIL_PACKAGES || lower.endsWith(".mail") || lower.endsWith(".email")
        }

        fun buildMailChainKey(
            packageName: String,
            recipientMailbox: String,
            senderName: String,
            normalizedSubject: String
        ): String {
            val pkg = packageName.trim().lowercase(Locale.ROOT)
            val mailbox = recipientMailbox.trim().lowercase(Locale.ROOT).ifEmpty { DEFAULT_MAILBOX_KEY }
            val sender = senderName.trim().lowercase(Locale.ROOT)
            val subject = normalizedSubject.trim().lowercase(Locale.ROOT)
            return "$pkg|mail|$mailbox|$sender|$subject"
        }

        /**
         * 两级智能回复链会话匹配器（兼顾严格多邮箱账号隔离与国产 ROM 前后台省电通道无缝切换）：
         * 1. 第一优先级（严格四元组全等匹配）：优先匹配完全一致的 `包名 + 收件账号 + 发件人 + 归一化主题`；
         *    若新旧两封均携带明确的 `@` 收件账号且互不相同（如 `a@bth.se` vs `b@outlook.com`），绝不互通合并；
         * 2. 第二优先级（省电通道缺省账号回退）：当同一个邮箱 App 在「进程存活本地富通知（带具体账号）」与
         *    「系统省电离线代发推送（`subText == null` -> `default_mailbox`）」之间切换时，允许单侧 `default_mailbox`
         *    平滑匹配同 App 下 `同发件人 + 同纯主题` 的最近活跃卡片，彻底杜绝省电状态切换导致的断链分卡。
         */
        fun resolveMatchingChainSessionId(
            incomingChainKey: String,
            candidatesNewestFirst: List<Pair<String, String?>>
        ): String? {
            val incomingParts = parseChainKeyParts(incomingChainKey) ?: return null

            // 第 1 级：严格全等匹配
            for ((sessionId, rawSenderId) in candidatesNewestFirst) {
                val candChainKey = stripMailMarkerPrefix(rawSenderId) ?: continue
                if (candChainKey == incomingChainKey) {
                    return sessionId
                }
            }

            // 第 2 级：仅当新旧任一侧处于省电缺失收件箱 (`default_mailbox`) 时，按同包名+同发件人+同主题回退接续
            for ((sessionId, rawSenderId) in candidatesNewestFirst) {
                val candChainKey = stripMailMarkerPrefix(rawSenderId) ?: continue
                val candParts = parseChainKeyParts(candChainKey) ?: continue
                val sameAppAndThread = (candParts.pkg == incomingParts.pkg) &&
                    (candParts.senderAndSubject == incomingParts.senderAndSubject)
                val powerStateFallbackAllowed = (incomingParts.mailbox == DEFAULT_MAILBOX_KEY) ||
                    (candParts.mailbox == DEFAULT_MAILBOX_KEY)
                if (sameAppAndThread && powerStateFallbackAllowed) {
                    return sessionId
                }
            }

            return null
        }

        private data class MailChainParts(
            val pkg: String,
            val mailbox: String,
            val senderAndSubject: String
        )

        private fun stripMailMarkerPrefix(senderId: String?): String? {
            val raw = senderId?.trim().orEmpty()
            return when {
                raw.startsWith(MAIL_ROOT_MARKER_PREFIX) -> raw.removePrefix(MAIL_ROOT_MARKER_PREFIX)
                raw.startsWith(MAIL_REPLY_MARKER_PREFIX) -> raw.removePrefix(MAIL_REPLY_MARKER_PREFIX)
                else -> null
            }
        }

        private fun parseChainKeyParts(chainKey: String): MailChainParts? {
            val delimiter = "|mail|"
            val delimIdx = chainKey.indexOf(delimiter)
            if (delimIdx <= 0) return null
            val pkg = chainKey.substring(0, delimIdx)
            val rest = chainKey.substring(delimIdx + delimiter.length)
            val pipeIdx = rest.indexOf('|')
            if (pipeIdx <= 0 || pipeIdx + 1 >= rest.length) return null
            val mailbox = rest.substring(0, pipeIdx)
            val senderAndSubject = rest.substring(pipeIdx + 1)
            return MailChainParts(pkg = pkg, mailbox = mailbox, senderAndSubject = senderAndSubject)
        }

        /**
         * 跨轮次邮件对话历史去重：
         * 当新到达的回复邮件携带多层历史引用（如 T3 同时引用了 T2 和早已入库的 T1）时，
         * 将本封的引用历史行 (`dropLast(1)`) 与当前卡片已存的对话行做「发言人 + 归一化正文前缀」比对：
         * - 已存在于前序消息中的老轮次（如 T1）自动剔除，防止滚雪球重复；
         * - 缺失的中间轮次（如我方发出的 T2）与最新到达轮次（`last()`，即 T3）完整保留，维持严格的 `T1 -> T2 -> T3` 正序！
         */
        fun deduplicateEmailContentAgainstExisting(
            newFormattedContent: String,
            existingContentsChronological: List<String>
        ): String {
            if (existingContentsChronological.isEmpty() || !newFormattedContent.contains('\n')) {
                return newFormattedContent
            }

            val newLines = newFormattedContent.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (newLines.size <= 1) return newFormattedContent

            val existingKeys = existingContentsChronological
                .flatMap { it.lines() }
                .mapNotNull { extractTurnDedupSignature(it.trim()) }

            if (existingKeys.isEmpty()) return newFormattedContent

            val historicalQuotes = newLines.dropLast(1)
            val latestFreshTurn = newLines.last()

            val keptQuotes = historicalQuotes.filter { quoteLine ->
                val quoteSig = extractTurnDedupSignature(quoteLine) ?: return@filter true
                if (quoteSig.second.length < MIN_DEDUP_QUOTE_NORM_LEN) return@filter true
                val alreadyExists = existingKeys.any { (existSpeaker, existNorm) ->
                    val speakerMatches = existSpeaker == quoteSig.first ||
                        existSpeaker == "对方" ||
                        quoteSig.first == "对方"
                    speakerMatches && isSameNormalizedTurnBody(existNorm, quoteSig.second)
                }
                !alreadyExists
            }

            return (keptQuotes + latestFreshTurn).joinToString("\n")
        }

        private fun extractTurnDedupSignature(line: String): Pair<String, String>? {
            if (line.isEmpty()) return null
            val match = TURN_LINE_PARSE_REGEX.matchEntire(line)
            return if (match != null) {
                val speaker = match.groupValues[1].trim().lowercase(Locale.ROOT)
                val normBody = match.groupValues[2].replace(NORM_NON_WORD_REGEX, "").lowercase(Locale.ROOT)
                speaker to normBody
            } else {
                val normBody = line.replace(NORM_NON_WORD_REGEX, "").lowercase(Locale.ROOT)
                "" to normBody
            }
        }

        private fun isSameNormalizedTurnBody(existingNorm: String, quoteNorm: String): Boolean {
            if (existingNorm.isEmpty() || quoteNorm.isEmpty()) return false
            if (existingNorm == quoteNorm) return true
            val compareLen = minOf(DEDUP_COMPARISON_PREFIX_LEN, existingNorm.length, quoteNorm.length)
            if (compareLen < MIN_DEDUP_QUOTE_NORM_LEN) return false
            return existingNorm.startsWith(quoteNorm.take(compareLen)) ||
                quoteNorm.startsWith(existingNorm.take(compareLen))
        }
    }
}
