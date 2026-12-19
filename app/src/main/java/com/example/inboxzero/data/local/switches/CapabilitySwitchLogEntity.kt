package com.example.inboxzero.data.local.switches

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 后端三项正交能力开关变更时间戳审计表 (`capability_switch_logs`)
 *
 * 设计原则：
 * 1. 严格保持后端正交清洁：仅持久化记录 `(usageTrackingEnabled, messageListeningEnabled, aiEngineEnabled)` 三个布尔能力位与生效时间戳 `switchedAt`；
 * 2. 相邻两行自然构成左闭右开的有效运行区间 `[switchedAt_i, switchedAt_{i+1})`，供导出独立时间轴对照表 `04_capability_timeline.csv`，
 *    以及按 `postTime / readAt / archivedAt` 精确归因每条消息与用户交互事件所处阶段。
 */
@Entity(
    tableName = "capability_switch_logs",
    indices = [Index(value = ["switchedAt"])]
)
data class CapabilitySwitchLogEntity(
    @PrimaryKey(autoGenerate = true)
    val segmentId: Long = 0L,
    val switchedAt: Long,
    val usageTrackingEnabled: Boolean,
    val messageListeningEnabled: Boolean,
    val aiEngineEnabled: Boolean,
    val triggerSource: String
)

/**
 * 纯函数时间轴区间匹配器与阶段标签推导器（零 Android 框架依赖，支持 JVM 单元测试）
 */
object CapabilityTimelineResolver {

    /**
     * 将三项正交开关组合映射为科研分析可读阶段标签（严格维持单向不变量 `effectiveAi = messageListening && ai`）
     */
    fun resolveMappedStageLabel(
        usageTracking: Boolean,
        messageListening: Boolean,
        aiEnabled: Boolean
    ): String {
        val effectiveAi = messageListening && aiEnabled
        return when {
            usageTracking && !messageListening && !effectiveAi -> "STAGE_A"
            usageTracking && messageListening && !effectiveAi -> "STAGE_B"
            usageTracking && messageListening && effectiveAi -> "STAGE_C"
            else -> "CUSTOM"
        }
    }

    /**
     * 二分查找给定毫秒时间戳 [timestampMs] 命中的生效区间行（输入 [sortedLogsAsc] 需按 `switchedAt ASC, segmentId ASC` 升序）。
     * 若 [timestampMs] 为空、`<= 0` 或早于首条日志记录，则返回 `null`。
     */
    fun findActiveSegmentAt(
        sortedLogsAsc: List<CapabilitySwitchLogEntity>,
        timestampMs: Long?
    ): CapabilitySwitchLogEntity? {
        if (timestampMs == null || timestampMs <= 0L || sortedLogsAsc.isEmpty()) return null
        if (timestampMs < sortedLogsAsc.first().switchedAt) return null

        var low = 0
        var high = sortedLogsAsc.lastIndex
        var matchedIdx = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (sortedLogsAsc[mid].switchedAt <= timestampMs) {
                matchedIdx = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return if (matchedIdx >= 0) sortedLogsAsc[matchedIdx] else null
    }
}
