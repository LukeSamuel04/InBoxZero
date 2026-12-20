package com.example.inboxzero.data.local.switches

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface CapabilitySwitchLogDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSwitchLog(entry: CapabilitySwitchLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSwitchLogs(entries: List<CapabilitySwitchLogEntity>)

    @Query("SELECT * FROM capability_switch_logs ORDER BY switchedAt ASC, segmentId ASC")
    suspend fun getAllSwitchLogsAsc(): List<CapabilitySwitchLogEntity>

    @Query("SELECT * FROM capability_switch_logs ORDER BY switchedAt DESC, segmentId DESC LIMIT 1")
    suspend fun getLatestSwitchLog(): CapabilitySwitchLogEntity?

    @Query("SELECT COUNT(*) FROM capability_switch_logs")
    suspend fun getSwitchLogCount(): Int

    @Query("DELETE FROM capability_switch_logs")
    suspend fun clearAllSwitchLogs()

    /**
     * 幂等追加一条能力开关切换记录：若与数据库最新一条的三项有效布尔组合完全一致，则不重复插入冗余区间。
     */
    @Transaction
    suspend fun appendSwitchLogIfChanged(
        switchedAt: Long,
        usageTrackingEnabled: Boolean,
        messageListeningEnabled: Boolean,
        aiEngineEnabled: Boolean,
        triggerSource: String
    ): Long {
        val effectiveAi = messageListeningEnabled && aiEngineEnabled
        val latest = getLatestSwitchLog()
        if (latest != null &&
            latest.usageTrackingEnabled == usageTrackingEnabled &&
            latest.messageListeningEnabled == messageListeningEnabled &&
            latest.aiEngineEnabled == effectiveAi
        ) {
            return latest.segmentId
        }
        return insertSwitchLog(
            CapabilitySwitchLogEntity(
                switchedAt = switchedAt,
                usageTrackingEnabled = usageTrackingEnabled,
                messageListeningEnabled = messageListeningEnabled,
                aiEngineEnabled = effectiveAi,
                triggerSource = triggerSource
            )
        )
    }
}
