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

    /**
     * 校验一条系统通知是否允许写入看板业务表 (`messages`)：
     * - 严格拦截阶段 A（`messageListeningEnabled == false`）期间收到、但在切入阶段 B / C 后因第三方应用（如 QQ 邮箱、网易邮箱、钉钉）
     *   冷启动本地重刷旧未读而再次广播进状态栏的历史旧通知，确保阶段 A 消息绝对不在看板或归档处任何位置出现；
     * - 保留紧邻开启监听切换点 `boundaryGraceMs`（默认 3 秒）内的实时非重刷通知容差，兼容切阶段瞬间的网络传输在途消息。
     */
    fun shouldDeliverToProductInbox(
        sortedLogsAsc: List<CapabilitySwitchLogEntity>,
        postTimeMs: Long,
        receivedWallMs: Long,
        isLocalResync: Boolean,
        isSimulatedKey: Boolean,
        currentListeningEnabled: Boolean,
        boundaryGraceMs: Long = 3_000L
    ): Boolean {
        if (!currentListeningEnabled) return false
        if (isSimulatedKey) return true
        if (sortedLogsAsc.isEmpty() || postTimeMs <= 0L) return true

        val firstSeg = sortedLogsAsc.first()
        if (postTimeMs < firstSeg.switchedAt) {
            if (!firstSeg.messageListeningEnabled) return false
            if (isLocalResync && (receivedWallMs - postTimeMs) > 60_000L) return false
            return true
        }

        val matchedSeg = findActiveSegmentAt(sortedLogsAsc, postTimeMs) ?: return true
        if (matchedSeg.messageListeningEnabled) return true

        val nextListeningSeg = sortedLogsAsc.firstOrNull {
            it.switchedAt > matchedSeg.switchedAt && it.messageListeningEnabled
        }
        if (!isLocalResync &&
            nextListeningSeg != null &&
            (nextListeningSeg.switchedAt - postTimeMs) in 0L..boundaryGraceMs &&
            kotlin.math.abs(receivedWallMs - nextListeningSeg.switchedAt) <= boundaryGraceMs * 2
        ) {
            return true
        }
        return false
    }
}
