package com.example.inboxzero.core.analytics

import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.experiment.ExperimentEventEntity
import com.example.inboxzero.experiment.ExperimentEventType
import com.example.inboxzero.experiment.OsRemoveReasonCode
import com.example.inboxzero.experiment.UsageStatsCollector
import com.example.inboxzero.experiment.AppCatalogEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 紧急度三档分布聚合槽
 */
data class UrgencyDistribution(
    val highCount: Int = 0,
    val mediumCount: Int = 0,
    val lowCount: Int = 0
) {
    val totalCount: Int
        get() = highCount + mediumCount + lowCount
}

/**
 * 外部应用使用时长排行条目（水平比例进度条数据源）
 */
data class AppUsageRankItem(
    val packageName: String,
    val appDisplayName: String,
    val category: AppCategory,
    val foregroundSeconds: Double,
    val sharePercent: Double,
    val notificationCount: Int = 0,
    val inboxJumpCount: Int = 0
)

/**
 * 单日趋势柱数据模型
 * - [isBeforeStageStart]: 早于当前实验阶段起点的日期（口径 A 下留空 `"—"` 且不计入日均分母）
 * - [dayOfWeekIndex]: `0..6` 对应周一至周日（供多语言词典映射）
 */
data class DailyTrendPoint(
    val date: LocalDate,
    val dayOfWeekIndex: Int,
    val isToday: Boolean,
    val isBeforeStageStart: Boolean = false,
    val externalAppSeconds: Double = 0.0,
    val inboxBoardSeconds: Double = 0.0,
    val messageCount: Int = 0
)

/**
 * 统计与心智洞察页全量实证快照 (100% 物理实测，零经验公式虚估)
 */
data class AnalyticsSnapshot(
    val effectiveWindowStartMs: Long = 0L,
    val stageDaySpanCount: Int = 1,
    // --- 模块一/二：外部手机应用使用统计（Usage 开关驱动，A/B/C 全阶段常驻） ---
    val todayExternalAppSeconds: Double = 0.0,
    val stageTotalExternalAppSeconds: Double = 0.0,
    val stageDailyAvgExternalAppSeconds: Double = 0.0,
    val todayActiveAppCount: Int = 0,
    val stageActiveAppCount: Int = 0,
    val todayAppRankList: List<AppUsageRankItem> = emptyList(),
    val stageAppRankList: List<AppUsageRankItem> = emptyList(),
    val todayBoardAppRankList: List<AppUsageRankItem> = emptyList(),
    val stageBoardAppRankList: List<AppUsageRankItem> = emptyList(),
    // --- 模块一/三：看板审阅与通知聚合统计（Inbox 开关驱动，B/C 阶段） ---
    val todayInboxBoardSeconds: Double = 0.0,
    val stageInboxBoardSeconds: Double = 0.0,
    val stageDailyAvgInboxBoardSeconds: Double = 0.0,
    val todayInboxVisitCount: Int = 0,
    val stageInboxVisitCount: Int = 0,
    val totalReceivedCount: Int = 0,
    val totalEvaluatedCount: Int = 0,
    val todayArchivedSessionCount: Int = 0,
    val stageArchivedSessionCount: Int = 0,
    val todayJumpCount: Int = 0,
    val stageTotalJumpCount: Int = 0,
    val totalCategorizedCardSeconds: Double = 0.0,
    val urgencyDistribution: UrgencyDistribution = UrgencyDistribution(),
    val countByCategory: Map<AppCategory, Int> = emptyMap(),
    val handlingSecondsByCategory: Map<AppCategory, Double> = emptyMap(),
    // --- 模块一：AI 降噪与免跳转闭环实测统计（AI 开关驱动，C 阶段） ---
    val foldedNoiseCount: Int = 0,
    val foldRatePercent: Double = 0.0,
    val autoDismissedShadeCount: Int = 0,
    val inPlaceClosedSessionCount: Int = 0,
    val handledFocusSessionCount: Int = 0,
    val inPlaceClosedRatePercent: Double = 0.0,
    // --- 模块四：滚动 7 天双轨趋势 ---
    val dailyTrend: List<DailyTrendPoint> = emptyList()
)

/**
 * InboxZero 实证统计引擎 (Empirical Telemetry Engine — 口径 A 当前阶段窗口)
 *
 * 核心准则：
 * 1. **零跨阶段串味**：统一按 `effectiveStartMs = max(近 7 天零点, currentSegmentStartMs)` 切片；
 * 2. **100% 物理实测**：外部应用前台时长由 `USAGE_EVENT` 状态机按自然日零点切分还原，排除系统桌面/输入法/权限框/本应用（保留真实系统设置）；
 * 3. **废除虚估节省时长**：阶段 C 直接展示自动折叠杂音率、状态栏静默消除条数与看板原位闭环（免跳转）焦点会话数；
 * 4. **纯 Kotlin 零 Android 依赖**：不使用 `org.json`，确保 JVM 单元测试全量可运行。
 */
object InboxAnalyticsEngine {

    private const val MAX_SINGLE_FOREGROUND_INTERVAL_MS = 4L * 3_600_000L
    private const val MAX_TRAILING_OPEN_INTERVAL_MS = 5L * 60_000L
    private const val FUTURE_TIMESTAMP_TOLERANCE_MS = 60_000L
    private const val SETTINGS_PACKAGE_NAME = "com.android.settings"

    private val ALWAYS_EXCLUDED_SYSTEM_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller"
    )

    private val KNOWN_OEM_HOME_LAUNCHERS = setOf(
        "com.bbk.launcher2",
        "com.bbk.scene.launcher.theme",
        "com.vivo.privacylauncher",
        "com.miui.home",
        "com.huawei.android.launcher",
        "com.hihonor.android.launcher",
        "com.oppo.launcher",
        "com.sec.android.app.launcher",
        "com.google.android.apps.nexuslauncher"
    )

    /**
     * 计算滚动近 7 天窗口起点毫秒时间戳（含今天在内的 7 个完整本地自然日）
     */
    fun computeRollingSevenDaysStartMillis(
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val startDay = today.minusDays(6)
        return startDay.atStartOfDay(zoneId).toInstant().toEpochMilli()
    }

    /**
     * 基于当前阶段切片计算全量统计快照（口径 A）
     */
    fun computeSnapshot(
        messages: List<MessageEntity>,
        experimentEvents: List<ExperimentEventEntity> = emptyList(),
        appCatalogByPackage: Map<String, AppCatalogEntry> = emptyMap(),
        currentSegmentStartMs: Long = 0L,
        selfPackageName: String = "com.example.inboxzero",
        sessionTokenizer: ((String) -> String)? = null,
        currentThreshold: Int = 20,
        isAutoFoldEnabled: Boolean = true,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): AnalyticsSnapshot {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val rollingDates = (6 downTo 0).map { offset -> today.minusDays(offset.toLong()) }
        val rollingDateSet = rollingDates.toSet()

        val rollingStartMs = computeRollingSevenDaysStartMillis(nowMillis, zoneId)
        val effectiveStartMs = maxOf(rollingStartMs, currentSegmentStartMs).coerceAtMost(nowMillis)
        val stageStartDate = Instant.ofEpochMilli(effectiveStartMs).atZone(zoneId).toLocalDate()
        val stageDaySpanCount = (ChronoUnit.DAYS.between(stageStartDate, today).toInt() + 1).coerceAtLeast(1)

        // =====================================================================
        // 1. 排除系统壳层包名（保留 com.android.settings，避免 vivo FallbackHome 误排）
        // =====================================================================
        val excludedExternalPackages = HashSet<String>(ALWAYS_EXCLUDED_SYSTEM_PACKAGES.size + KNOWN_OEM_HOME_LAUNCHERS.size + 16).apply {
            add(selfPackageName)
            addAll(ALWAYS_EXCLUDED_SYSTEM_PACKAGES)
            addAll(KNOWN_OEM_HOME_LAUNCHERS)
            for (entry in appCatalogByPackage.values) {
                if (entry.isIme) {
                    add(entry.packageName)
                }
                if (entry.isLauncher && entry.packageName != SETTINGS_PACKAGE_NAME) {
                    add(entry.packageName)
                }
            }
        }

        // =====================================================================
        // 2. USAGE_EVENT 前台驻留状态机（支持跨午夜切分、防子 Activity 延迟 STOPPED 误截断）
        // =====================================================================
        val todayMsByPkg = HashMap<String, Long>()
        val stageMsByPkg = HashMap<String, Long>()
        val dailyExternalMsByDate = LinkedHashMap<LocalDate, Long>().apply {
            rollingDates.forEach { put(it, 0L) }
        }

        var currentPkg: String? = null
        var currentClass = ""
        var currentStartMs = 0L

        fun recordSplitInterval(pkg: String, rawStartMs: Long, rawEndMs: Long) {
            if (pkg in excludedExternalPackages) return
            val clippedStart = maxOf(rawStartMs, effectiveStartMs)
            val clippedEnd = minOf(rawEndMs, nowMillis)
            if (clippedEnd <= clippedStart) return

            var cursorMs = clippedStart
            while (cursorMs < clippedEnd) {
                val cursorDate = Instant.ofEpochMilli(cursorMs).atZone(zoneId).toLocalDate()
                val nextMidnightMs = cursorDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val segmentEndMs = minOf(clippedEnd, nextMidnightMs)
                val deltaMs = (segmentEndMs - cursorMs).coerceAtLeast(0L)
                if (deltaMs > 0L) {
                    stageMsByPkg[pkg] = (stageMsByPkg[pkg] ?: 0L) + deltaMs
                    if (cursorDate == today) {
                        todayMsByPkg[pkg] = (todayMsByPkg[pkg] ?: 0L) + deltaMs
                    }
                    if (cursorDate in rollingDateSet) {
                        dailyExternalMsByDate[cursorDate] = (dailyExternalMsByDate[cursorDate] ?: 0L) + deltaMs
                    }
                }
                cursorMs = if (segmentEndMs > cursorMs) segmentEndMs else clippedEnd
            }
        }

        fun closeCurrentInterval(endMs: Long) {
            val activePkg = currentPkg ?: return
            if (endMs > currentStartMs) {
                val cappedEndMs = minOf(endMs, currentStartMs + MAX_SINGLE_FOREGROUND_INTERVAL_MS)
                recordSplitInterval(activePkg, currentStartMs, cappedEndMs)
            }
            currentPkg = null
            currentClass = ""
            currentStartMs = 0L
        }

        val sortedEvents = if (experimentEvents.isEmpty()) {
            emptyList()
        } else {
            experimentEvents.sortedWith(compareBy<ExperimentEventEntity> { it.timestampMs }.thenBy { it.id })
        }

        // =====================================================================
        // 3. 单遍遍历 experimentEvents：外部时长状态机 + 看板批次 + 跳转归因 + 状态栏静默消去
        // =====================================================================
        var stageVisitMs = 0L
        var todayVisitMs = 0L
        var stageVisitCount = 0
        var todayVisitCount = 0
        val dailyBoardVisitMsByDate = LinkedHashMap<LocalDate, Long>().apply {
            rollingDates.forEach { put(it, 0L) }
        }

        var todayJumpCount = 0
        var stageJumpCount = 0
        val todayJumpByPkg = HashMap<String, Int>()
        val stageJumpByPkg = HashMap<String, Int>()
        val jumpedSessionTokens = HashSet<String>()
        var autoDismissedShadeCount = 0

        val maxAcceptedTs = nowMillis + FUTURE_TIMESTAMP_TOLERANCE_MS

        for (ev in sortedEvents) {
            if (ev.timestampMs > maxAcceptedTs) continue
            val payload = ev.payloadJson

            when (ev.eventType) {
                ExperimentEventType.USAGE_EVENT -> {
                    if (extractJsonInt(payload, "preInstall") == 1) continue
                    val code = extractJsonInt(payload, "code") ?: continue
                    val pkg = ev.packageName?.trim().orEmpty()
                    val cls = extractJsonString(payload, "class").orEmpty()

                    when (code) {
                        1 -> { // ACTIVITY_RESUMED
                            closeCurrentInterval(ev.timestampMs)
                            if (pkg.isNotEmpty()) {
                                currentPkg = pkg
                                currentClass = cls
                                currentStartMs = ev.timestampMs
                            }
                        }
                        2, 23 -> { // ACTIVITY_PAUSED / ACTIVITY_STOPPED
                            if (currentPkg == pkg &&
                                (currentClass.isEmpty() || cls.isEmpty() || currentClass == cls)
                            ) {
                                closeCurrentInterval(ev.timestampMs)
                            }
                        }
                        16, 17, 26 -> { // SCREEN_NON_INTERACTIVE / KEYGUARD_SHOWN / DEVICE_SHUTDOWN
                            closeCurrentInterval(ev.timestampMs)
                        }
                    }
                }

                ExperimentEventType.INBOX_VISIT_CLOSE -> {
                    if (ev.timestampMs in effectiveStartMs..nowMillis) {
                        val activeMs = (extractJsonLong(payload, "activeDurationMs") ?: 0L).coerceAtLeast(0L)
                        val evDate = Instant.ofEpochMilli(ev.timestampMs).atZone(zoneId).toLocalDate()
                        stageVisitMs += activeMs
                        stageVisitCount++
                        if (evDate == today) {
                            todayVisitMs += activeMs
                            todayVisitCount++
                        }
                        if (evDate in rollingDateSet) {
                            dailyBoardVisitMsByDate[evDate] = (dailyBoardVisitMsByDate[evDate] ?: 0L) + activeMs
                        }
                    }
                }

                ExperimentEventType.CARD_ACTION -> {
                    if (ev.timestampMs in effectiveStartMs..nowMillis) {
                        val action = extractJsonString(payload, "action")
                        val extra = extractJsonString(payload, "extra")
                        if ((action == "JUMP_WINDOW" || action == "JUMP_APP") && extra != "APP_UNAVAILABLE") {
                            stageJumpCount++
                            val evDate = Instant.ofEpochMilli(ev.timestampMs).atZone(zoneId).toLocalDate()
                            if (evDate == today) {
                                todayJumpCount++
                            }
                            val pkg = ev.packageName?.trim().orEmpty()
                            if (pkg.isNotEmpty()) {
                                stageJumpByPkg[pkg] = (stageJumpByPkg[pkg] ?: 0) + 1
                                if (evDate == today) {
                                    todayJumpByPkg[pkg] = (todayJumpByPkg[pkg] ?: 0) + 1
                                }
                            }
                            ev.sessionToken?.takeIf { it.isNotBlank() }?.let { jumpedSessionTokens.add(it) }
                        }
                    }
                }

                ExperimentEventType.NOTIF_REMOVED -> {
                    if (ev.timestampMs in effectiveStartMs..nowMillis) {
                        val autoSuppressed = extractJsonInt(payload, "autoSuppressed") == 1
                        val reason = extractJsonInt(payload, "reason")
                        if (autoSuppressed || reason == OsRemoveReasonCode.INBOXZERO_AUTO_SUPPRESSED) {
                            autoDismissedShadeCount++
                        }
                    }
                }
            }
        }

        // 收尾仍在活跃前台的尾段会话（上限 5 分钟防后台断档虚增）
        if (currentPkg != null && currentPkg !in excludedExternalPackages) {
            val tailEndMs = minOf(nowMillis, currentStartMs + MAX_TRAILING_OPEN_INTERVAL_MS)
            if (tailEndMs > currentStartMs) {
                recordSplitInterval(currentPkg!!, currentStartMs, tailEndMs)
            }
        }

        // =====================================================================
        // 4. 切片当前阶段消息（口径 A：严格 postTime in effectiveStartMs..nowMillis）
        // =====================================================================
        val stageMessages = messages.filter { it.postTime in effectiveStartMs..nowMillis }
        val evaluatedMessages = stageMessages.filter { it.aiMetadata.aiProcessStatus != 0 }
        val scoredMessages = evaluatedMessages.filter {
            !(it.interactionState.isBaselineSnapshot && it.aiMetadata.urgencyScore == null)
        }

        var highUrgency = 0
        var medUrgency = 0
        var lowUrgency = 0
        var foldedNoiseCount = 0

        for (msg in scoredMessages) {
            if (isAuthSecurityMessage(msg)) {
                highUrgency++
                continue
            }
            val score = msg.aiMetadata.urgencyScore ?: 50
            when {
                score >= 70 -> highUrgency++
                score >= 40 -> medUrgency++
                else -> lowUrgency++
            }
            if (isAutoFoldedNoiseMessage(msg, fallbackThreshold = currentThreshold, autoFoldGlobal = isAutoFoldEnabled)) {
                foldedNoiseCount++
            }
        }

        val foldRatePercent = if (scoredMessages.isEmpty()) {
            0.0
        } else {
            (foldedNoiseCount.toDouble() / scoredMessages.size.toDouble()) * 100.0
        }

        val countByCategory = LinkedHashMap<AppCategory, Int>().apply {
            AppCategory.entries.forEach { put(it, 0) }
        }
        val handlingByCategory = LinkedHashMap<AppCategory, Double>().apply {
            AppCategory.entries.forEach { put(it, 0.0) }
        }
        val dailyMessageDwellMsByDate = LinkedHashMap<LocalDate, Long>().apply {
            rollingDates.forEach { put(it, 0L) }
        }
        val dailyMsgCountMap = LinkedHashMap<LocalDate, Int>().apply {
            rollingDates.forEach { put(it, 0) }
        }
        val todayNotifCountByPkg = HashMap<String, Int>()
        val stageNotifCountByPkg = HashMap<String, Int>()
        val todayBoardMsByPkg = HashMap<String, Long>()
        val stageBoardMsByPkg = HashMap<String, Long>()

        var todayMessageDwellMs = 0L

        for (msg in stageMessages) {
            val cat = AppCategory.fromCode(msg.appCategory)
            val pkg = msg.packageName.trim()
            val arrivalDate = Instant.ofEpochMilli(msg.postTime).atZone(zoneId).toLocalDate()

            if (msg.aiMetadata.aiProcessStatus != 0) {
                countByCategory[cat] = (countByCategory[cat] ?: 0) + 1
            }

            if (pkg.isNotEmpty()) {
                stageNotifCountByPkg[pkg] = (stageNotifCountByPkg[pkg] ?: 0) + 1
                if (arrivalDate == today) {
                    todayNotifCountByPkg[pkg] = (todayNotifCountByPkg[pkg] ?: 0) + 1
                }
            }

            if (arrivalDate in rollingDateSet) {
                dailyMsgCountMap[arrivalDate] = (dailyMsgCountMap[arrivalDate] ?: 0) + 1
            }

            val dwellMs = msg.interactionState.viewDurationMs.coerceAtLeast(0L)
            if (dwellMs > 0L) {
                handlingByCategory[cat] = (handlingByCategory[cat] ?: 0.0) + (dwellMs / 1_000.0)
                val activeTimestamp = maxOf(
                    msg.postTime,
                    msg.interactionState.readAt ?: 0L,
                    msg.interactionState.repliedAt ?: 0L,
                    msg.interactionState.archivedAt ?: 0L
                ).coerceAtMost(nowMillis)
                val activeDate = Instant.ofEpochMilli(activeTimestamp).atZone(zoneId).toLocalDate()
                val bucketDate = if (activeDate in rollingDateSet && activeDate >= stageStartDate) activeDate else today
                dailyMessageDwellMsByDate[bucketDate] = (dailyMessageDwellMsByDate[bucketDate] ?: 0L) + dwellMs
                if (pkg.isNotEmpty()) {
                    stageBoardMsByPkg[pkg] = (stageBoardMsByPkg[pkg] ?: 0L) + dwellMs
                    if (bucketDate == today) {
                        todayBoardMsByPkg[pkg] = (todayBoardMsByPkg[pkg] ?: 0L) + dwellMs
                    }
                }
                if (bucketDate == today) {
                    todayMessageDwellMs += dwellMs
                }
            }
        }

        val totalCategorizedCardSeconds = handlingByCategory.values.sum()

        // =====================================================================
        // 5. 原位闭环（免跳转处理）与归档会话数统计
        // =====================================================================
        var todayArchivedSessionCount = 0
        var stageArchivedSessionCount = 0
        var handledFocusSessionCount = 0
        var inPlaceClosedSessionCount = 0

        val sessionsMap = evaluatedMessages.groupBy { it.sessionId }
        for ((sessionId, sessionMsgs) in sessionsMap) {
            if (sessionMsgs.any { it.interactionState.isArchived }) {
                stageArchivedSessionCount++
                val archivedTs = sessionMsgs.mapNotNull { it.interactionState.archivedAt }.maxOrNull()
                    ?: sessionMsgs.maxOf { it.postTime }
                val archivedDate = Instant.ofEpochMilli(archivedTs).atZone(zoneId).toLocalDate()
                if (archivedDate == today) {
                    todayArchivedSessionCount++
                }
            }

            val sessionScored = sessionMsgs.filter {
                !(it.interactionState.isBaselineSnapshot && it.aiMetadata.urgencyScore == null)
            }
            if (sessionScored.isEmpty()) continue

            val allFoldedNoise = sessionScored.all {
                isAutoFoldedNoiseMessage(it, fallbackThreshold = currentThreshold, autoFoldGlobal = isAutoFoldEnabled)
            }
            if (allFoldedNoise) continue

            val isCompletedByUser = sessionScored.any {
                it.interactionState.isArchived ||
                    it.interactionState.isReplied ||
                    (it.interactionState.isRead && !it.aiMetadata.extractedCode.isNullOrBlank())
            }
            if (!isCompletedByUser) continue

            handledFocusSessionCount++
            val sessionToken = sessionTokenizer?.invoke(sessionId).orEmpty()
            val didJumpExternal = sessionToken.isNotEmpty() && sessionToken in jumpedSessionTokens
            if (!didJumpExternal) {
                inPlaceClosedSessionCount++
            }
        }

        val inPlaceClosedRatePercent = if (handledFocusSessionCount > 0) {
            (inPlaceClosedSessionCount.toDouble() / handledFocusSessionCount.toDouble()) * 100.0
        } else {
            0.0
        }

        // =====================================================================
        // 6. 组装今日 & 本阶段外部应用排行列表
        // =====================================================================
        val todayAppRankList = buildAppRankList(
            msByPkg = todayMsByPkg,
            notifByPkg = todayNotifCountByPkg,
            jumpByPkg = todayJumpByPkg,
            appCatalogByPackage = appCatalogByPackage,
            minDurationMs = 1_000L
        )
        val stageAppRankList = buildAppRankList(
            msByPkg = stageMsByPkg,
            notifByPkg = stageNotifCountByPkg,
            jumpByPkg = stageJumpByPkg,
            appCatalogByPackage = appCatalogByPackage,
            minDurationMs = 1_000L
        )
        val todayBoardAppRankList = buildAppRankList(
            msByPkg = todayBoardMsByPkg,
            notifByPkg = todayNotifCountByPkg,
            jumpByPkg = todayJumpByPkg,
            appCatalogByPackage = appCatalogByPackage,
            minDurationMs = 500L
        )
        val stageBoardAppRankList = buildAppRankList(
            msByPkg = stageBoardMsByPkg,
            notifByPkg = stageNotifCountByPkg,
            jumpByPkg = stageJumpByPkg,
            appCatalogByPackage = appCatalogByPackage,
            minDurationMs = 500L
        )

        val todayExternalAppSeconds = todayMsByPkg.values.sum() / 1_000.0
        val stageTotalExternalAppSeconds = stageMsByPkg.values.sum() / 1_000.0

        // =====================================================================
        // 7. 组装滚动近 7 天双轨柱状图与本阶段活跃日均值（排除阶段开始前空白日）
        // =====================================================================
        val dailyTrend = rollingDates.map { date ->
            val isBeforeStart = date < stageStartDate
            val extSec = if (isBeforeStart) 0.0 else (dailyExternalMsByDate[date] ?: 0L) / 1_000.0
            val boardSec = if (isBeforeStart) {
                0.0
            } else {
                maxOf(
                    dailyBoardVisitMsByDate[date] ?: 0L,
                    dailyMessageDwellMsByDate[date] ?: 0L
                ) / 1_000.0
            }
            val msgCount = if (isBeforeStart) 0 else (dailyMsgCountMap[date] ?: 0)
            DailyTrendPoint(
                date = date,
                dayOfWeekIndex = (date.dayOfWeek.value - 1).coerceIn(0, 6),
                isToday = (date == today),
                isBeforeStageStart = isBeforeStart,
                externalAppSeconds = extSec,
                inboxBoardSeconds = boardSec,
                messageCount = msgCount
            )
        }

        val eligibleDays = dailyTrend.filter { !it.isBeforeStageStart }

        val activeExternalDays = eligibleDays.filter { it.externalAppSeconds > 0.4 }
        val stageDailyAvgExternalAppSeconds = if (activeExternalDays.isEmpty()) {
            0.0
        } else {
            eligibleDays.sumOf { it.externalAppSeconds } / activeExternalDays.size.toDouble()
        }

        val todayInboxBoardSeconds = maxOf(todayVisitMs, todayMessageDwellMs) / 1_000.0
        val stageInboxBoardSeconds = maxOf(
            eligibleDays.sumOf { it.inboxBoardSeconds },
            maxOf(stageVisitMs / 1_000.0, totalCategorizedCardSeconds)
        )
        val activeBoardDays = eligibleDays.filter { it.inboxBoardSeconds > 0.4 || it.messageCount > 0 }
        val stageDailyAvgInboxBoardSeconds = if (activeBoardDays.isEmpty()) {
            0.0
        } else {
            eligibleDays.sumOf { it.inboxBoardSeconds } / activeBoardDays.size.toDouble()
        }

        return AnalyticsSnapshot(
            effectiveWindowStartMs = effectiveStartMs,
            stageDaySpanCount = stageDaySpanCount,
            todayExternalAppSeconds = todayExternalAppSeconds,
            stageTotalExternalAppSeconds = stageTotalExternalAppSeconds,
            stageDailyAvgExternalAppSeconds = stageDailyAvgExternalAppSeconds,
            todayActiveAppCount = todayAppRankList.size,
            stageActiveAppCount = stageAppRankList.size,
            todayAppRankList = todayAppRankList,
            stageAppRankList = stageAppRankList,
            todayBoardAppRankList = todayBoardAppRankList,
            stageBoardAppRankList = stageBoardAppRankList,
            todayInboxBoardSeconds = todayInboxBoardSeconds,
            stageInboxBoardSeconds = stageInboxBoardSeconds,
            stageDailyAvgInboxBoardSeconds = stageDailyAvgInboxBoardSeconds,
            todayInboxVisitCount = todayVisitCount,
            stageInboxVisitCount = stageVisitCount,
            totalReceivedCount = stageMessages.size,
            totalEvaluatedCount = evaluatedMessages.size,
            todayArchivedSessionCount = todayArchivedSessionCount,
            stageArchivedSessionCount = stageArchivedSessionCount,
            todayJumpCount = todayJumpCount,
            stageTotalJumpCount = stageJumpCount,
            totalCategorizedCardSeconds = totalCategorizedCardSeconds,
            urgencyDistribution = UrgencyDistribution(
                highCount = highUrgency,
                mediumCount = medUrgency,
                lowCount = lowUrgency
            ),
            countByCategory = countByCategory,
            handlingSecondsByCategory = handlingByCategory,
            foldedNoiseCount = foldedNoiseCount,
            foldRatePercent = foldRatePercent,
            autoDismissedShadeCount = autoDismissedShadeCount,
            inPlaceClosedSessionCount = inPlaceClosedSessionCount,
            handledFocusSessionCount = handledFocusSessionCount,
            inPlaceClosedRatePercent = inPlaceClosedRatePercent,
            dailyTrend = dailyTrend
        )
    }

    /**
     * 智能多级自适应时长格式化：
     * - `< 60s` -> 精确显示秒（如 `42s`、`+42s`、`0s`）
     * - `1m .. 9.9m` -> 一位小数分钟（如 `2.4m`、`+3m`）
     * - `10m .. 59m` -> 整数分钟（如 `34m`、`+34m`）
     * - `>= 60m` -> 小时 + 分钟（如 `2h 18m`、`2h`）；`compactHours = true` 时化简为 `2.3h` 供窄柱状图顶栏展示
     */
    fun formatDurationSmart(
        seconds: Double,
        showPlusPrefix: Boolean = false,
        compactHours: Boolean = false
    ): String {
        val safeSec = seconds.coerceAtLeast(0.0)
        if (safeSec < 0.5) return "0s"

        val prefix = if (showPlusPrefix) "+" else ""
        if (safeSec < 60.0) {
            return "$prefix${safeSec.roundToInt().coerceAtLeast(1)}s"
        }

        val minutes = safeSec / 60.0
        if (minutes < 10.0) {
            val oneDec = String.format(Locale.US, "%.1f", minutes).removeSuffix(".0")
            return "${prefix}${oneDec}m"
        }

        val totalMinutes = minutes.roundToInt()
        if (totalMinutes < 60) {
            return "$prefix${totalMinutes}m"
        }

        val hours = totalMinutes / 60
        val remMinutes = totalMinutes % 60
        if (remMinutes == 0) {
            return "$prefix${hours}h"
        }
        return if (compactHours) {
            val oneDecHours = String.format(Locale.US, "%.1f", totalMinutes / 60.0).removeSuffix(".0")
            "$prefix${oneDecHours}h"
        } else {
            "$prefix${hours}h ${remMinutes}m"
        }
    }

    /**
     * 格式化百分比（0 时优雅显示 `0%`，否则保留 1 位小数并剥离多余 `.0`）
     */
    fun formatPercentSmart(percent: Double): String {
        val clamped = percent.coerceIn(0.0, 100.0)
        if (clamped < 0.05) return "0%"
        val text = String.format(Locale.US, "%.1f", clamped).removeSuffix(".0")
        return "$text%"
    }

    private fun buildAppRankList(
        msByPkg: Map<String, Long>,
        notifByPkg: Map<String, Int>,
        jumpByPkg: Map<String, Int>,
        appCatalogByPackage: Map<String, AppCatalogEntry>,
        minDurationMs: Long = 1_000L
    ): List<AppUsageRankItem> {
        val nonZeroEntries = msByPkg.entries
            .filter { it.value >= minDurationMs }
            .sortedByDescending { it.value }
        if (nonZeroEntries.isEmpty()) return emptyList()

        val totalMs = nonZeroEntries.sumOf { it.value }.coerceAtLeast(1L).toDouble()
        return nonZeroEntries.map { (pkg, fgMs) ->
            val catalog = appCatalogByPackage[pkg]
            val displayName = catalog?.appDisplayName
                ?.takeIf { it.isNotBlank() && !it.equals(pkg, ignoreCase = true) }
                ?: FeedAndServiceParser.resolveFallbackAppDisplayName(pkg)
            val category = resolveDisplayCategory(pkg, catalog?.osCategoryLabel)
            AppUsageRankItem(
                packageName = pkg,
                appDisplayName = displayName,
                category = category,
                foregroundSeconds = fgMs / 1_000.0,
                sharePercent = (fgMs.toDouble() / totalMs) * 100.0,
                notificationCount = notifByPkg[pkg] ?: 0,
                inboxJumpCount = jumpByPkg[pkg] ?: 0
            )
        }
    }

    private fun resolveDisplayCategory(pkg: String, osCategoryLabel: String?): AppCategory {
        val mapped = AppCategory.fromPackageName(pkg)
        if (mapped != AppCategory.SERVICE) return mapped
        return when (osCategoryLabel) {
            "VIDEO", "AUDIO", "GAME", "NEWS" -> AppCategory.FEED
            "PRODUCTIVITY" -> AppCategory.WORK
            "SOCIAL" -> AppCategory.CHAT
            else -> AppCategory.SERVICE
        }
    }

    private fun isAuthSecurityMessage(msg: MessageEntity): Boolean {
        return msg.aiMetadata.isTimeSensitive || msg.aiMetadata.aiInitialIsAuth
    }

    private fun isAutoFoldedNoiseMessage(
        msg: MessageEntity,
        fallbackThreshold: Int,
        autoFoldGlobal: Boolean
    ): Boolean {
        if (!autoFoldGlobal && !msg.interactionState.isBaselineSnapshot) return false
        if (msg.interactionState.isBaselineSnapshot) return false
        if (isAuthSecurityMessage(msg)) return false
        if (msg.interactionState.isUserPromoted) return false

        val score = msg.aiMetadata.urgencyScore ?: 50
        return score < fallbackThreshold
    }

    // --- 纯 Kotlin 轻量 JSON 字段提取（免 Android `org.json` 桩类依赖，兼容 JVM 单元测试） ---

    internal fun extractJsonString(json: String, key: String): String? {
        val needle = "\"$key\":\""
        val startIdx = json.indexOf(needle)
        if (startIdx < 0) return null
        val contentStart = startIdx + needle.length
        val sb = StringBuilder(24)
        var i = contentStart
        while (i < json.length) {
            val ch = json[i]
            if (ch == '\\' && i + 1 < json.length) {
                val next = json[i + 1]
                when (next) {
                    '"', '\\', '/' -> sb.append(next)
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    else -> sb.append(next)
                }
                i += 2
                continue
            }
            if (ch == '"') {
                return sb.toString()
            }
            sb.append(ch)
            i++
        }
        return null
    }

    internal fun extractJsonLong(json: String, key: String): Long? {
        val needle = "\"$key\":"
        val startIdx = json.indexOf(needle)
        if (startIdx < 0) return null
        var i = startIdx + needle.length
        while (i < json.length && json[i] == ' ') i++
        if (i >= json.length) return null
        val numStart = i
        if (json[i] == '-') i++
        while (i < json.length && json[i] in '0'..'9') i++
        if (i == numStart || (i == numStart + 1 && json[numStart] == '-')) return null
        return json.substring(numStart, i).toLongOrNull()
    }

    internal fun extractJsonInt(json: String, key: String): Int? {
        return extractJsonLong(json, key)?.toInt()
    }
}
