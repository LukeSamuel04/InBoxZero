package com.example.inboxzero.core.analytics

import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.model.AppCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InboxAnalyticsEngineTest {

    private val testZone = ZoneId.of("Europe/Stockholm")
    private val fixedTodayMillis = LocalDate.of(2026, 11, 24)
        .atTime(12, 0)
        .atZone(testZone)
        .toInstant()
        .toEpochMilli()

    @Test
    fun emptyMessages_producesSafeZeroStateAndRollingSevenDaysEndingToday() {
        val snap = InboxAnalyticsEngine.computeSnapshot(
            messages = emptyList(),
            nowMillis = fixedTodayMillis,
            zoneId = testZone
        )

        assertEquals(0, snap.totalEvaluatedCount)
        assertEquals(0, snap.foldedNoiseCount)
        assertEquals(0.0, snap.foldRatePercent, 0.001)
        assertEquals(0.0, snap.totalTimeSavedSeconds, 0.001)
        assertEquals(0.0, snap.totalHandlingSeconds, 0.001)
        assertEquals("0%", InboxAnalyticsEngine.formatPercentSmart(snap.foldRatePercent))
        assertEquals("0s", InboxAnalyticsEngine.formatDurationSmart(snap.totalHandlingSeconds))

        assertEquals(7, snap.dailyTrend.size)
        assertTrue(snap.dailyTrend.last().isToday)
        assertEquals(LocalDate.of(2026, 11, 24), snap.dailyTrend.last().date)
        assertEquals(LocalDate.of(2026, 11, 18), snap.dailyTrend.first().date)
    }

    @Test
    fun expiredGoldenAuthMessage_remainsHighUrgencyAndNeverCountedAsNoise() {
        val expiredOtp = buildEntity(
            id = 1L,
            sessionId = "cmb|bank",
            category = AppCategory.SERVICE,
            postTime = fixedTodayMillis - 60_000L,
            content = "【招商银行】验证码 619402",
            aiMeta = AiMetadata(
                aiProcessStatus = 1,
                urgencyScore = 15, // 30s 倒计时归零后退火分降为 15
                aiScore = 95,
                aiInitialIsAuth = true,
                isTimeSensitive = true,
                isExpiredDemoted = true,
                extractedCode = "619402"
            ),
            interaction = InteractionState(
                isRead = true,
                readAt = fixedTodayMillis - 50_000L,
                viewDurationMs = 3_000L
            )
        )
        val promoAd = buildEntity(
            id = 2L,
            sessionId = "taobao|promo",
            category = AppCategory.SERVICE,
            postTime = fixedTodayMillis - 40_000L,
            content = "百亿补贴限时神券",
            aiMeta = AiMetadata(
                aiProcessStatus = 1,
                urgencyScore = 10,
                aiScore = 10
            ),
            interaction = InteractionState(
                thresholdSnapshot = 40,
                viewDurationMs = 0L
            )
        )

        val snap = InboxAnalyticsEngine.computeSnapshot(
            messages = listOf(expiredOtp, promoAd),
            nowMillis = fixedTodayMillis,
            zoneId = testZone
        )

        assertEquals(2, snap.totalEvaluatedCount)
        assertEquals(1, snap.urgencyDistribution.highCount)
        assertEquals(1, snap.urgencyDistribution.lowCount)
        // 仅淘宝广告算作被静默收纳杂音（50%），过期银行验证码绝不混入杂音！
        assertEquals(1, snap.foldedNoiseCount)
        assertEquals(50.0, snap.foldRatePercent, 0.01)
    }

    @Test
    fun counterfactualSubtraction_honestlySubtractsMeasuredDwellFromBaselineAndClampsAtZero() {
        // 会话 1：微信导师消息，实测仅看 6 秒并一键快捷回复 -> 传统基线 (12s 切应用 + 4s 读 + 15s 打字 = 31s) - 6s = 省 25s
        val mentorChat = buildEntity(
            id = 1L,
            sessionId = "wechat|mentor",
            category = AppCategory.CHAT,
            postTime = fixedTodayMillis - 30_000L,
            content = "今天下午五点前发我终稿图表，收到回复一下",
            aiMeta = AiMetadata(
                aiProcessStatus = 1,
                urgencyScore = 90,
                aiSummary = "导师要求17点前发送终稿图表"
            ),
            interaction = InteractionState(
                isRead = true,
                isReplied = true,
                isArchived = true,
                repliedAt = fixedTodayMillis - 20_000L,
                viewDurationMs = 6_000L
            )
        )

        // 会话 2：办公邮件，用户在卡片内反复细看 50 秒（超过传统基线 ~16s）-> 节省时间诚实截断为 0s，绝不虚报或倒扣其他会话
        val longReadMail = buildEntity(
            id = 2L,
            sessionId = "outlook|course",
            category = AppCategory.WORK,
            postTime = fixedTodayMillis - 25_000L,
            content = "下周课程安排调整通知",
            aiMeta = AiMetadata(
                aiProcessStatus = 1,
                urgencyScore = 58,
                aiSummary = "下周课程调整"
            ),
            interaction = InteractionState(
                isRead = true,
                readAt = fixedTodayMillis - 5_000L,
                viewDurationMs = 50_000L
            )
        )

        val snap = InboxAnalyticsEngine.computeSnapshot(
            messages = listOf(mentorChat, longReadMail),
            nowMillis = fixedTodayMillis,
            zoneId = testZone
        )

        // 实测耗时：CHAT = 6s, WORK = 50s, 总计 56s
        assertEquals(6.0, snap.handlingSecondsByCategory[AppCategory.CHAT] ?: 0.0, 0.01)
        assertEquals(50.0, snap.handlingSecondsByCategory[AppCategory.WORK] ?: 0.0, 0.01)
        assertEquals(56.0, snap.totalHandlingSeconds, 0.01)

        // 活跃日仅今天 1 天 -> 日均值等于今天耗时 56s（不会被前 6 天的 0 拉低）
        assertEquals(56.0, snap.activeDayAverageSeconds, 0.01)

        // 节省时长：仅来自导师快捷回复净省部分 (>20s)，长看邮件会话贡献 0s
        assertTrue(snap.totalTimeSavedSeconds in 23.0..26.0)
    }

    @Test
    fun unscoredBaselineMessages_countInPlatformTotalsWithoutPollutingAiUrgencyOrFoldRate() {
        val stageBChat = buildEntity(
            id = 10L,
            sessionId = "wechat|classmate",
            category = AppCategory.CHAT,
            postTime = fixedTodayMillis - 80_000L,
            content = "晚上一起去图书馆吗",
            aiMeta = AiMetadata(
                aiProcessStatus = 2,
                urgencyScore = null
            ),
            interaction = InteractionState(
                isBaselineSnapshot = true,
                isArchived = true,
                archiveMethod = 4,
                viewDurationMs = 4_000L
            )
        )
        val stageCSpam = buildEntity(
            id = 11L,
            sessionId = "jd|push",
            category = AppCategory.FEED,
            postTime = fixedTodayMillis - 20_000L,
            content = "今晚8点领大额补贴券",
            aiMeta = AiMetadata(
                aiProcessStatus = 1,
                urgencyScore = 10,
                aiScore = 10
            ),
            interaction = InteractionState(
                isBaselineSnapshot = false,
                viewDurationMs = 0L
            )
        )

        val snap = InboxAnalyticsEngine.computeSnapshot(
            messages = listOf(stageBChat, stageCSpam),
            nowMillis = fixedTodayMillis,
            zoneId = testZone
        )

        // 平台与实测耗时完整覆盖两阶段记录
        assertEquals(2, snap.totalEvaluatedCount)
        assertEquals(1, snap.countByCategory[AppCategory.CHAT])
        assertEquals(1, snap.countByCategory[AppCategory.FEED])
        assertEquals(4.0, snap.totalHandlingSeconds, 0.01)

        // 紧急度分布与折叠率仅对具有真实评分的记录计算，无分基线记录绝不伪造 50 分中优数据
        assertEquals(0, snap.urgencyDistribution.mediumCount)
        assertEquals(1, snap.urgencyDistribution.lowCount)
        assertEquals(1, snap.urgencyDistribution.totalCount)
        assertEquals(100.0, snap.foldRatePercent, 0.01)
    }

    @Test
    fun formatDurationSmart_scalesSmoothlyAcrossSecondsDecimalMinutesAndWholeMinutes() {
        assertEquals("0s", InboxAnalyticsEngine.formatDurationSmart(0.0, showPlusPrefix = true))
        assertEquals("+42s", InboxAnalyticsEngine.formatDurationSmart(42.2, showPlusPrefix = true))
        assertEquals("58s", InboxAnalyticsEngine.formatDurationSmart(58.0))
        assertEquals("2.4m", InboxAnalyticsEngine.formatDurationSmart(144.0))
        assertEquals("+3m", InboxAnalyticsEngine.formatDurationSmart(180.0, showPlusPrefix = true))
        assertEquals("+34m", InboxAnalyticsEngine.formatDurationSmart(2040.0, showPlusPrefix = true))
    }

    private fun buildEntity(
        id: Long,
        sessionId: String,
        category: AppCategory,
        postTime: Long,
        content: String,
        aiMeta: AiMetadata,
        interaction: InteractionState
    ): MessageEntity {
        return MessageEntity(
            id = id,
            dedupKey = "dedup_$id",
            sessionId = sessionId,
            systemKey = "sys_$id",
            packageName = "pkg.${category.name.lowercase()}",
            appCategory = category.code,
            postTime = postTime,
            title = "Title $id",
            content = content,
            senderInfo = SenderInfo(messageType = 1, senderName = "Sender $id"),
            aiMetadata = aiMeta,
            interactionState = interaction
        )
    }
}
