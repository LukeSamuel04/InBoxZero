package com.example.inboxzero.core.analytics

import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.experiment.AppCatalogEntry
import com.example.inboxzero.experiment.ExperimentEventEntity
import com.example.inboxzero.experiment.ExperimentEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InboxAnalyticsEngineTest {

    private val testZone = ZoneId.of("Europe/Stockholm")
    private val fixedToday = LocalDate.of(2026, 11, 24)
    private val fixedTodayMillis = fixedToday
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
        assertEquals(0, snap.inPlaceClosedSessionCount)
        assertEquals(0, snap.handledFocusSessionCount)
        assertEquals(0, snap.autoDismissedShadeCount)
        assertEquals(0.0, snap.todayExternalAppSeconds, 0.001)
        assertEquals(0.0, snap.todayInboxBoardSeconds, 0.001)
        assertEquals(0.0, snap.totalCategorizedCardSeconds, 0.001)
        assertEquals("0%", InboxAnalyticsEngine.formatPercentSmart(snap.foldRatePercent))
        assertEquals("0s", InboxAnalyticsEngine.formatDurationSmart(snap.totalCategorizedCardSeconds))

        assertEquals(7, snap.dailyTrend.size)
        assertTrue(snap.dailyTrend.last().isToday)
        assertEquals(fixedToday, snap.dailyTrend.last().date)
        assertEquals(fixedToday.minusDays(6), snap.dailyTrend.first().date)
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
                urgencyScore = 15,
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
        assertEquals(1, snap.foldedNoiseCount)
        assertEquals(50.0, snap.foldRatePercent, 0.01)
    }

    @Test
    fun empiricalInPlaceClosedAndAutoDismiss_excludeJumpedSessionsAndNoise() {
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

        val jumpedMail = buildEntity(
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
                isArchived = true,
                readAt = fixedTodayMillis - 5_000L,
                viewDurationMs = 50_000L
            )
        )

        val foldedSpam = buildEntity(
            id = 3L,
            sessionId = "jd|spam",
            category = AppCategory.FEED,
            postTime = fixedTodayMillis - 15_000L,
            content = "限时神券",
            aiMeta = AiMetadata(
                aiProcessStatus = 1,
                urgencyScore = 8
            ),
            interaction = InteractionState(
                isArchived = true,
                viewDurationMs = 0L
            )
        )

        val events = listOf(
            ev(
                id = 1L,
                ts = fixedTodayMillis - 12_000L,
                type = ExperimentEventType.CARD_ACTION,
                pkg = "com.microsoft.office.outlook",
                token = "TOK_outlook|course",
                payload = """{"action":"JUMP_WINDOW","extra":"OPENED_WINDOW"}"""
            ),
            ev(
                id = 2L,
                ts = fixedTodayMillis - 10_000L,
                type = ExperimentEventType.NOTIF_REMOVED,
                pkg = "com.jingdong.app.mall",
                payload = """{"reason":100,"autoSuppressed":1}"""
            ),
            ev(
                id = 3L,
                ts = fixedTodayMillis - 8_000L,
                type = ExperimentEventType.INBOX_VISIT_CLOSE,
                payload = """{"activeDurationMs":72000}"""
            )
        )

        val snap = InboxAnalyticsEngine.computeSnapshot(
            messages = listOf(mentorChat, jumpedMail, foldedSpam),
            experimentEvents = events,
            sessionTokenizer = { sid -> "TOK_$sid" },
            nowMillis = fixedTodayMillis,
            zoneId = testZone
        )

        assertEquals(6.0, snap.handlingSecondsByCategory[AppCategory.CHAT] ?: 0.0, 0.01)
        assertEquals(50.0, snap.handlingSecondsByCategory[AppCategory.WORK] ?: 0.0, 0.01)
        assertEquals(56.0, snap.totalCategorizedCardSeconds, 0.01)
        assertEquals(72.0, snap.todayInboxBoardSeconds, 0.01)
        assertEquals(1, snap.todayInboxVisitCount)
        assertEquals(3, snap.stageArchivedSessionCount)
        assertEquals(3, snap.todayArchivedSessionCount)
        assertEquals(1, snap.todayJumpCount)
        assertEquals(1, snap.stageTotalJumpCount)
        assertEquals(1, snap.autoDismissedShadeCount)
        assertEquals(2, snap.handledFocusSessionCount)
        assertEquals(1, snap.inPlaceClosedSessionCount)
        assertEquals(50.0, snap.inPlaceClosedRatePercent, 0.01)
        assertEquals(72.0, snap.stageDailyAvgInboxBoardSeconds, 0.01)
        assertEquals(listOf("pkg.work", "pkg.chat"), snap.todayBoardAppRankList.map { it.packageName })
        assertEquals(listOf("pkg.work", "pkg.chat"), snap.stageBoardAppRankList.map { it.packageName })
        assertEquals(50.0, snap.todayBoardAppRankList.first().foregroundSeconds, 0.01)
        assertEquals(6.0, snap.todayBoardAppRankList.last().foregroundSeconds, 0.01)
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

        assertEquals(2, snap.totalEvaluatedCount)
        assertEquals(1, snap.countByCategory[AppCategory.CHAT])
        assertEquals(1, snap.countByCategory[AppCategory.FEED])
        assertEquals(4.0, snap.totalCategorizedCardSeconds, 0.01)

        assertEquals(0, snap.urgencyDistribution.mediumCount)
        assertEquals(1, snap.urgencyDistribution.lowCount)
        assertEquals(1, snap.urgencyDistribution.totalCount)
        assertEquals(100.0, snap.foldRatePercent, 0.01)
    }

    @Test
    fun currentSegmentSlicingAndUsageStateMachine_filterPreStageEventsIgnoreSubActivityStopsAndKeepSettings() {
        val yesterday = fixedToday.minusDays(1)
        val yesterdayStartMs = yesterday.atTime(10, 0).atZone(testZone).toInstant().toEpochMilli()
        val stageStartMs = yesterday.atTime(14, 0).atZone(testZone).toInstant().toEpochMilli()
        val todayStartMs = fixedToday.atTime(9, 0).atZone(testZone).toInstant().toEpochMilli()

        val catalog = mapOf(
            "com.bbk.launcher2" to AppCatalogEntry("com.bbk.launcher2", "系统桌面", -1, "UNDEFINED", true, true, true, false),
            "com.android.settings" to AppCatalogEntry("com.android.settings", "设置", -1, "UNDEFINED", true, false, true, false),
            "tv.danmaku.bili" to AppCatalogEntry("tv.danmaku.bili", "哔哩哔哩", 3, "VIDEO", false, false, false, false),
            "com.tencent.mm" to AppCatalogEntry("com.tencent.mm", "微信", 1, "SOCIAL", false, false, false, false)
        )

        val events = listOf(
            // 阶段开始前的旧消息与旧应用使用（必须被口径 A 严格剔除）
            ev(1L, yesterdayStartMs, ExperimentEventType.USAGE_EVENT, "com.tencent.mm", payload = """{"code":1,"class":"LauncherUI"}"""),
            ev(2L, yesterdayStartMs + 300_000L, ExperimentEventType.USAGE_EVENT, "com.tencent.mm", payload = """{"code":2,"class":"LauncherUI"}"""),

            // 昨天阶段开始后的真实 B 站视频播放（包含延迟到来的 MainActivityV2 STOPPED，不能截断 UnitedBizDetailsActivity）
            ev(3L, stageStartMs + 10_000L, ExperimentEventType.USAGE_EVENT, "tv.danmaku.bili", payload = """{"code":1,"class":"MainActivityV2"}"""),
            ev(4L, stageStartMs + 15_000L, ExperimentEventType.USAGE_EVENT, "tv.danmaku.bili", payload = """{"code":1,"class":"UnitedBizDetailsActivity"}"""),
            ev(5L, stageStartMs + 16_000L, ExperimentEventType.USAGE_EVENT, "tv.danmaku.bili", payload = """{"code":23,"class":"MainActivityV2"}"""),
            ev(6L, stageStartMs + 45_000L, ExperimentEventType.USAGE_EVENT, "tv.danmaku.bili", payload = """{"code":16}"""), // 息屏截断

            // 桌面必须被排除，而 com.android.settings 即使标记了 isLauncher=true 也必须保留
            ev(7L, todayStartMs, ExperimentEventType.USAGE_EVENT, "com.bbk.launcher2", payload = """{"code":1,"class":"Launcher"}"""),
            ev(8L, todayStartMs + 20_000L, ExperimentEventType.USAGE_EVENT, "com.android.settings", payload = """{"code":1,"class":"Settings"}"""),
            ev(9L, todayStartMs + 80_000L, ExperimentEventType.USAGE_EVENT, "com.android.settings", payload = """{"code":2,"class":"Settings"}""")
        )

        val oldMsg = buildEntity(
            id = 100L,
            sessionId = "old|msg",
            category = AppCategory.CHAT,
            postTime = yesterdayStartMs + 1_000L,
            content = "旧阶段消息",
            aiMeta = AiMetadata(aiProcessStatus = 1, urgencyScore = 80),
            interaction = InteractionState()
        )

        val snap = InboxAnalyticsEngine.computeSnapshot(
            messages = listOf(oldMsg),
            experimentEvents = events,
            appCatalogByPackage = catalog,
            currentSegmentStartMs = stageStartMs,
            nowMillis = fixedTodayMillis,
            zoneId = testZone
        )

        // 旧阶段消息被口径 A 完全剔除
        assertEquals(0, snap.totalReceivedCount)
        assertEquals(2, snap.stageDaySpanCount)

        // 昨天 B 站总时长 = 5s(MainActivityV2) + 30s(UnitedBizDetailsActivity) = 35s
        // 今天 设置总时长 = 60s（桌面 20s 被排除）
        assertEquals(60.0, snap.todayExternalAppSeconds, 0.01)
        assertEquals(95.0, snap.stageTotalExternalAppSeconds, 0.01)
        assertEquals(47.5, snap.stageDailyAvgExternalAppSeconds, 0.01)
        assertEquals(listOf("com.android.settings"), snap.todayAppRankList.map { it.packageName })
        assertEquals(listOf("com.android.settings", "tv.danmaku.bili"), snap.stageAppRankList.map { it.packageName })

        // 前 5 天标记为 isBeforeStageStart = true，昨天与今天为 false
        assertTrue(snap.dailyTrend.take(5).all { it.isBeforeStageStart })
        assertFalse(snap.dailyTrend[5].isBeforeStageStart)
        assertFalse(snap.dailyTrend[6].isBeforeStageStart)
        assertEquals(35.0, snap.dailyTrend[5].externalAppSeconds, 0.01)
        assertEquals(60.0, snap.dailyTrend[6].externalAppSeconds, 0.01)
    }

    @Test
    fun formatDurationSmart_scalesSmoothlyAcrossSecondsMinutesAndHours() {
        assertEquals("0s", InboxAnalyticsEngine.formatDurationSmart(0.0, showPlusPrefix = true))
        assertEquals("+42s", InboxAnalyticsEngine.formatDurationSmart(42.2, showPlusPrefix = true))
        assertEquals("58s", InboxAnalyticsEngine.formatDurationSmart(58.0))
        assertEquals("2.4m", InboxAnalyticsEngine.formatDurationSmart(144.0))
        assertEquals("+3m", InboxAnalyticsEngine.formatDurationSmart(180.0, showPlusPrefix = true))
        assertEquals("+34m", InboxAnalyticsEngine.formatDurationSmart(2040.0, showPlusPrefix = true))
        assertEquals("2h", InboxAnalyticsEngine.formatDurationSmart(7200.0))
        assertEquals("2h 18m", InboxAnalyticsEngine.formatDurationSmart(8280.0))
        assertEquals("2.3h", InboxAnalyticsEngine.formatDurationSmart(8280.0, compactHours = true))
    }

    @Test
    fun appRankDisplayName_fallsBackToFriendlyDictionaryWhenCatalogMissingOrEqualsRawPackage() {
        val dingTalk = buildEntity(
            id = 20L,
            sessionId = "ding|1",
            category = AppCategory.WORK,
            postTime = fixedTodayMillis - 10_000L,
            content = "实验版本冻结",
            aiMeta = AiMetadata(aiProcessStatus = 1, urgencyScore = 70),
            interaction = InteractionState(viewDurationMs = 15_000L)
        ).copy(packageName = "com.alibaba.android.rimet")

        val sms = buildEntity(
            id = 21L,
            sessionId = "sms|1",
            category = AppCategory.SERVICE,
            postTime = fixedTodayMillis - 8_000L,
            content = "验证码 123456",
            aiMeta = AiMetadata(aiProcessStatus = 1, urgencyScore = 95, isTimeSensitive = true),
            interaction = InteractionState(viewDurationMs = 8_000L)
        ).copy(packageName = "com.android.mms")

        val rawPkgCatalog = mapOf(
            "com.alibaba.android.rimet" to AppCatalogEntry(
                packageName = "com.alibaba.android.rimet",
                appDisplayName = "com.alibaba.android.rimet",
                osCategoryCode = -1,
                osCategoryLabel = "UNDEFINED",
                isSystemApp = false,
                isUpdatedSystemApp = false,
                isLauncher = false,
                isIme = false
            )
        )

        val snap = InboxAnalyticsEngine.computeSnapshot(
            messages = listOf(dingTalk, sms),
            appCatalogByPackage = rawPkgCatalog,
            nowMillis = fixedTodayMillis,
            zoneId = testZone
        )

        assertEquals(listOf("钉钉", "短信"), snap.todayBoardAppRankList.map { it.appDisplayName })
    }

    private fun ev(
        id: Long,
        ts: Long,
        type: String,
        pkg: String? = null,
        token: String? = null,
        payload: String = "{}"
    ): ExperimentEventEntity = ExperimentEventEntity(
        id = id,
        timestampMs = ts,
        elapsedRealtimeMs = id * 100L,
        stageSnapshot = "STAGE_C",
        flagsMask = 7,
        eventType = type,
        packageName = pkg,
        sessionToken = token,
        payloadJson = payload
    )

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
