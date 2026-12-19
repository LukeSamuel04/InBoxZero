package com.example.inboxzero.core.analytics

import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.AppCategory
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
 * 单日处理耗时趋势柱数据模型
 * @param dayOfWeekIndex `0..6` 对应周一至周日（供多语言词典映射）
 */
data class DailyTrendPoint(
    val date: LocalDate,
    val dayOfWeekIndex: Int,
    val isToday: Boolean,
    val handlingSeconds: Double,
    val messageCount: Int
)

/**
 * 统计与心智洞察页全量计算快照
 */
data class AnalyticsSnapshot(
    val totalReceivedCount: Int = 0,
    val totalEvaluatedCount: Int = 0,
    val foldedNoiseCount: Int = 0,
    val foldRatePercent: Double = 0.0,
    val totalTimeSavedSeconds: Double = 0.0,
    val avoidedInterruptionsCount: Int = 0,
    val totalHandlingSeconds: Double = 0.0,
    val urgencyDistribution: UrgencyDistribution = UrgencyDistribution(),
    val countByCategory: Map<AppCategory, Int> = emptyMap(),
    val handlingSecondsByCategory: Map<AppCategory, Double> = emptyMap(),
    val dailyTrend: List<DailyTrendPoint> = emptyList(),
    val activeDayAverageSeconds: Double = 0.0
)

/**
 * InboxZero 实证统计与反事实时间节省计算引擎 (Empirical Telemetry & Counterfactual Engine)
 *
 * 核心准则：
 * 1. **耗时分布与 7 天趋势 100% 源于物理实测**：直接累加数据库 `InteractionState.viewDurationMs`（仅在看板活跃浏览或展开卡片时计秒，含 30s 防发呆截断）；
 * 2. **节省专注时长采用诚实相减模型**：对已自动折叠进杂音舱或已被用户阅读/回复/归档的会话，计算传统无辅助基线耗时 $\hat{T}_{\text{baseline}}$ 减去本应用实测耗时 $T_{\text{actual}}$（下限截断为 0，绝不虚报）；
 * 3. **短效验证金卡语义保护**：即使验证码满 30s 后退火分降为 15，凡 `isTimeSensitive` 或 `aiInitialIsAuth` 为真的消息始终归入「高优核心」，绝不误算作低优杂音。
 */
object InboxAnalyticsEngine {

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
     * 基于近 7 天消息实体列表生成完整统计快照
     */
    fun computeSnapshot(
        messages: List<MessageEntity>,
        currentThreshold: Int = 20,
        isAutoFoldEnabled: Boolean = true,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): AnalyticsSnapshot {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val rollingDates = (6 downTo 0).map { offset -> today.minusDays(offset.toLong()) }
        val dateSet = rollingDates.toSet()

        val evaluatedMessages = messages.filter { it.aiMetadata.aiProcessStatus != 0 }
        val scoredMessages = evaluatedMessages.filter {
            !(it.interactionState.isBaselineSnapshot && it.aiMetadata.urgencyScore == null)
        }

        // 1. 紧急度三档精确统计 & 静默折叠杂音计数（仅统计具有真实评分/时效标记的消息，排除无分纯时间序基线行）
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

        // 2. 四大平台消息条数与物理实测查看耗时聚合
        val countByCategory = LinkedHashMap<AppCategory, Int>().apply {
            AppCategory.entries.forEach { put(it, 0) }
        }
        val handlingByCategory = LinkedHashMap<AppCategory, Double>().apply {
            AppCategory.entries.forEach { put(it, 0.0) }
        }
        val dailyHandlingMap = LinkedHashMap<LocalDate, Double>().apply {
            rollingDates.forEach { put(it, 0.0) }
        }
        val dailyMsgCountMap = LinkedHashMap<LocalDate, Int>().apply {
            rollingDates.forEach { put(it, 0) }
        }

        for (msg in messages) {
            val cat = AppCategory.fromCode(msg.appCategory)
            if (msg.aiMetadata.aiProcessStatus != 0) {
                countByCategory[cat] = (countByCategory[cat] ?: 0) + 1
            }

            val dwellSec = (msg.interactionState.viewDurationMs.coerceAtLeast(0L)) / 1_000.0
            if (dwellSec > 0.0) {
                handlingByCategory[cat] = (handlingByCategory[cat] ?: 0.0) + dwellSec
            }

            val arrivalDate = Instant.ofEpochMilli(msg.postTime).atZone(zoneId).toLocalDate()
            if (arrivalDate in dateSet) {
                dailyMsgCountMap[arrivalDate] = (dailyMsgCountMap[arrivalDate] ?: 0) + 1
            }

            if (dwellSec > 0.0) {
                val activeTimestamp = maxOf(
                    msg.postTime,
                    msg.interactionState.readAt ?: 0L,
                    msg.interactionState.repliedAt ?: 0L,
                    msg.interactionState.archivedAt ?: 0L
                ).coerceAtMost(nowMillis)
                val activeDate = Instant.ofEpochMilli(activeTimestamp).atZone(zoneId).toLocalDate()
                val bucketDate = if (activeDate in dateSet) activeDate else today
                dailyHandlingMap[bucketDate] = (dailyHandlingMap[bucketDate] ?: 0.0) + dwellSec
            }
        }

        val totalHandlingSeconds = handlingByCategory.values.sum()

        // 3. 反事实对照节省时长计算 (T_saved = max(0, T_traditional_baseline - T_actual_in_app))
        var totalTimeSavedSeconds = 0.0
        var avoidedInterruptions = 0

        val sessionsMap = scoredMessages.groupBy { it.sessionId }
        for ((_, sessionMsgs) in sessionsMap) {
            val chronological = sessionMsgs.sortedBy { it.postTime }
            val latest = chronological.last()
            val actualSessionSec = chronological.sumOf {
                it.interactionState.viewDurationMs.coerceAtLeast(0L)
            } / 1_000.0

            val allFoldedNoise = chronological.all {
                isAutoFoldedNoiseMessage(it, fallbackThreshold = currentThreshold, autoFoldGlobal = isAutoFoldEnabled)
            }
            val isUserHandled = chronological.any {
                it.interactionState.isRead ||
                    it.interactionState.isArchived ||
                    it.interactionState.isReplied
            }

            if (allFoldedNoise) {
                // 静默折叠进底部杂音舱：首条免除锁屏打断+视线恢复 25s，同源连发杂音每条免除 10s
                val extraSpamCount = (chronological.size - 1).coerceAtLeast(0)
                val baselineSec = TRADITIONAL_NOISE_INTERRUPT_SEC + extraSpamCount * TRADITIONAL_EXTRA_NOISE_SEC
                val netSaved = (baselineSec - actualSessionSec).coerceAtLeast(0.0)
                totalTimeSavedSeconds += netSaved
                avoidedInterruptions += chronological.size
            } else if (isUserHandled) {
                // 焦点区已由用户在看板内消化（已读 / 快捷回复 / 复制验证码 / 归档）
                val readingBaselineSec = chronological.sumOf { m ->
                    (m.content.trim().length / 7.0).coerceIn(3.0, 15.0)
                }
                val repliedBonusSec = if (chronological.any { it.interactionState.isReplied }) {
                    TRADITIONAL_MANUAL_REPLY_SEC
                } else 0.0
                val codeCopyBonusSec = if (chronological.any { !it.aiMetadata.extractedCode.isNullOrBlank() }) {
                    TRADITIONAL_MANUAL_CODE_COPY_SEC
                } else 0.0

                val baselineSec = TRADITIONAL_APP_SWITCH_SEC +
                    readingBaselineSec +
                    repliedBonusSec +
                    codeCopyBonusSec

                val netSaved = (baselineSec - actualSessionSec).coerceAtLeast(0.0)
                totalTimeSavedSeconds += netSaved

                // 统计免除的跨应用切换与连发刷屏打断次数
                val extraMerged = (chronological.size - 1).coerceAtLeast(0)
                val savedAppSwitch = if (latest.interactionState.isReplied ||
                    !latest.aiMetadata.aiSummary.isNullOrBlank() ||
                    !latest.aiMetadata.extractedCode.isNullOrBlank()
                ) 1 else 0
                avoidedInterruptions += (extraMerged + savedAppSwitch)
            }
        }

        // 4. 组装滚动近 7 天柱状图与活跃日均值
        val dailyTrend = rollingDates.map { date ->
            DailyTrendPoint(
                date = date,
                dayOfWeekIndex = (date.dayOfWeek.value - 1).coerceIn(0, 6),
                isToday = (date == today),
                handlingSeconds = dailyHandlingMap[date] ?: 0.0,
                messageCount = dailyMsgCountMap[date] ?: 0
            )
        }

        val activeDays = dailyTrend.filter { it.handlingSeconds > 0.4 || it.messageCount > 0 }
        val activeDayAverageSeconds = if (activeDays.isEmpty()) {
            0.0
        } else {
            dailyTrend.sumOf { it.handlingSeconds } / activeDays.size.toDouble()
        }

        return AnalyticsSnapshot(
            totalReceivedCount = messages.size,
            totalEvaluatedCount = evaluatedMessages.size,
            foldedNoiseCount = foldedNoiseCount,
            foldRatePercent = foldRatePercent,
            totalTimeSavedSeconds = totalTimeSavedSeconds,
            avoidedInterruptionsCount = avoidedInterruptions,
            totalHandlingSeconds = totalHandlingSeconds,
            urgencyDistribution = UrgencyDistribution(
                highCount = highUrgency,
                mediumCount = medUrgency,
                lowCount = lowUrgency
            ),
            countByCategory = countByCategory,
            handlingSecondsByCategory = handlingByCategory,
            dailyTrend = dailyTrend,
            activeDayAverageSeconds = activeDayAverageSeconds
        )
    }

    /**
     * 智能三级自适应时长格式化：
     * - `< 60s` -> 精确显示秒（如 `42s`、`+54s`、`0s`）
     * - `1m .. 9.9m` -> 一位小数分钟（如 `2.4m`、`+3.5m`；若小数为 `.0` 则化简为 `3m`）
     * - `>= 10m` -> 整数分钟（如 `34m`、`+42m`）
     */
    fun formatDurationSmart(seconds: Double, showPlusPrefix: Boolean = false): String {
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

        return "$prefix${minutes.roundToInt()}m"
    }

    /**
     * 格式化百分比（0 条时优雅显示 `0%`，否则保留 1 位小数并剥离多余 `.0`）
     */
    fun formatPercentSmart(percent: Double): String {
        val clamped = percent.coerceIn(0.0, 100.0)
        if (clamped < 0.05) return "0%"
        val text = String.format(Locale.US, "%.1f", clamped).removeSuffix(".0")
        return "$text%"
    }

    private fun isAuthSecurityMessage(msg: MessageEntity): Boolean {
        return msg.aiMetadata.isTimeSensitive || msg.aiMetadata.aiInitialIsAuth
    }

    private fun isAutoFoldedNoiseMessage(
        msg: MessageEntity,
        fallbackThreshold: Int,
        autoFoldGlobal: Boolean
    ): Boolean {
        if (!autoFoldGlobal && !msg.interactionState.isBaselineSnapshot) {
            // 若用户当前关闭了自动折叠，仅统计入库快照时低于阈值的噪音或返回 false
            return false
        }
        if (msg.interactionState.isBaselineSnapshot) return false
        if (isAuthSecurityMessage(msg)) return false
        if (msg.interactionState.isUserPromoted) return false

        val score = msg.aiMetadata.urgencyScore ?: 50
        return score < fallbackThreshold
    }

    private const val TRADITIONAL_NOISE_INTERRUPT_SEC = 25.0
    private const val TRADITIONAL_EXTRA_NOISE_SEC = 10.0
    private const val TRADITIONAL_APP_SWITCH_SEC = 12.0
    private const val TRADITIONAL_MANUAL_REPLY_SEC = 15.0
    private const val TRADITIONAL_MANUAL_CODE_COPY_SEC = 10.0
}
