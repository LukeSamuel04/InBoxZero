package com.example.inboxzero.ui.screens.settings

import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.ArchiveMethodCode
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogEntity
import com.example.inboxzero.data.local.switches.CapabilityTimelineResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class CapabilitySwitchesAndStagePresetTest {

    @Test
    fun freshInstall_defaultsToStageABaselineWithMessageListeningAndAiOff() {
        val initial = UserPreferenceSettings.resolveInitialCapabilitySwitches(
            hasSavedUsageTracking = false,
            savedUsageTracking = true,
            hasSavedMessageListening = false,
            savedMessageListening = false,
            hasSavedAiEngine = false,
            savedAiEngine = true,
            hasExistingInstallFootprint = false
        )

        assertTrue(initial.first)
        assertFalse(initial.second)
        assertFalse(initial.third)
        assertEquals(
            StudyStagePreset.STAGE_A,
            StudyStagePreset.fromSwitches(initial.first, initial.second, initial.third)
        )
    }

    @Test
    fun existingUpgrade_preservesMessageListeningAndSavedAiPreference() {
        val upgradedWithAiOn = UserPreferenceSettings.resolveInitialCapabilitySwitches(
            hasSavedUsageTracking = false,
            savedUsageTracking = true,
            hasSavedMessageListening = false,
            savedMessageListening = false,
            hasSavedAiEngine = true,
            savedAiEngine = true,
            hasExistingInstallFootprint = true
        )
        assertEquals(Triple(true, true, true), upgradedWithAiOn)
        assertEquals(
            StudyStagePreset.STAGE_C,
            StudyStagePreset.fromSwitches(
                upgradedWithAiOn.first,
                upgradedWithAiOn.second,
                upgradedWithAiOn.third
            )
        )

        val upgradedWithAiOff = UserPreferenceSettings.resolveInitialCapabilitySwitches(
            hasSavedUsageTracking = false,
            savedUsageTracking = true,
            hasSavedMessageListening = false,
            savedMessageListening = false,
            hasSavedAiEngine = true,
            savedAiEngine = false,
            hasExistingInstallFootprint = true
        )
        assertEquals(Triple(true, true, false), upgradedWithAiOff)
        assertEquals(
            StudyStagePreset.STAGE_B,
            StudyStagePreset.fromSwitches(
                upgradedWithAiOff.first,
                upgradedWithAiOff.second,
                upgradedWithAiOff.third
            )
        )
    }

    @Test
    fun capabilityInvariant_disablingMessageListeningForcesEffectiveAiOff() {
        val coerced = UserPreferenceSettings.resolveInitialCapabilitySwitches(
            hasSavedUsageTracking = true,
            savedUsageTracking = true,
            hasSavedMessageListening = true,
            savedMessageListening = false,
            hasSavedAiEngine = true,
            savedAiEngine = true,
            hasExistingInstallFootprint = true
        )
        assertEquals(Triple(true, false, false), coerced)
        assertEquals(
            StudyStagePreset.STAGE_A,
            StudyStagePreset.fromSwitches(
                usageTracking = true,
                messageListening = false,
                aiEnabled = true
            )
        )
    }

    @Test
    fun stagePresetMapper_distinguishesThreeStudyPresetsFromDeveloperCustomCombinations() {
        assertEquals(StudyStagePreset.STAGE_A, StudyStagePreset.fromSwitches(true, false, false))
        assertEquals(StudyStagePreset.STAGE_B, StudyStagePreset.fromSwitches(true, true, false))
        assertEquals(StudyStagePreset.STAGE_C, StudyStagePreset.fromSwitches(true, true, true))

        // 开发者自由组合（例如关闭操作监听仅日常自用 AI，或全关暂停）应识别为自定义状态 null
        assertNull(StudyStagePreset.fromSwitches(false, true, true))
        assertNull(StudyStagePreset.fromSwitches(false, true, false))
        assertNull(StudyStagePreset.fromSwitches(false, false, false))
    }

    @Test
    fun switchHistoryAuditLog_recordsTransitionsAndDeduplicatesRepeatedIdenticalTuples() {
        val t0 = 1_797_500_000_000L
        val h1 = UserPreferenceSettings.buildAppendedSwitchHistoryJson(
            existingRawJson = null,
            usageTracking = true,
            messageListening = false,
            aiEnabled = false,
            trigger = "INITIAL_STATE",
            nowMillis = t0
        )
        // 重复提交相同三元组不产生冗余日志
        val h1Dup = UserPreferenceSettings.buildAppendedSwitchHistoryJson(
            existingRawJson = h1,
            usageTracking = true,
            messageListening = false,
            aiEnabled = true, // messageListening=false 下有效 ai 仍为 false，三元组未变
            trigger = "REDUNDANT_CALL",
            nowMillis = t0 + 5_000L
        )
        assertEquals(h1, h1Dup)

        val h2 = UserPreferenceSettings.buildAppendedSwitchHistoryJson(
            existingRawJson = h1Dup,
            usageTracking = true,
            messageListening = true,
            aiEnabled = false,
            trigger = "STAGE_PRESET_STAGE_B",
            nowMillis = t0 + 86_400_000L * 5
        )
        val h3 = UserPreferenceSettings.buildAppendedSwitchHistoryJson(
            existingRawJson = h2,
            usageTracking = true,
            messageListening = true,
            aiEnabled = true,
            trigger = "STAGE_PRESET_STAGE_C",
            nowMillis = t0 + 86_400_000L * 10
        )

        val parsed = UserPreferenceSettings.parseSwitchHistoryEntries(h3)
        assertEquals(3, parsed.size)
        assertEquals("INITIAL_STATE", parsed[0].trigger)
        assertEquals(Triple(true, false, false), Triple(parsed[0].usageTracking, parsed[0].messageListening, parsed[0].aiEnabled))
        assertEquals("STAGE_PRESET_STAGE_B", parsed[1].trigger)
        assertEquals(Triple(true, true, false), Triple(parsed[1].usageTracking, parsed[1].messageListening, parsed[1].aiEnabled))
        assertEquals("STAGE_PRESET_STAGE_C", parsed[2].trigger)
        assertEquals(Triple(true, true, true), Triple(parsed[2].usageTracking, parsed[2].messageListening, parsed[2].aiEnabled))
    }

    @Test
    fun archiveMethodCode_mapsAllTransitionAndCleanupCodesDeterministically() {
        assertEquals("NONE", ArchiveMethodCode.toLabel(ArchiveMethodCode.NONE))
        assertEquals("MANUAL_SWIPE", ArchiveMethodCode.toLabel(ArchiveMethodCode.MANUAL_SWIPE))
        assertEquals("VAULT_BATCH_CLEAR", ArchiveMethodCode.toLabel(ArchiveMethodCode.VAULT_BATCH_CLEAR))
        assertEquals("EXPIRED_AUTH_CLEAR", ArchiveMethodCode.toLabel(ArchiveMethodCode.EXPIRED_AUTH_CLEAR))
        assertEquals("MODE_SWITCH_RESET", ArchiveMethodCode.toLabel(ArchiveMethodCode.MODE_SWITCH_RESET))
    }

    @Test
    fun capabilityTimelineResolver_binarySearchesExactStageIntervalsCleanly() {
        val logs = listOf(
            CapabilitySwitchLogEntity(
                segmentId = 1L,
                switchedAt = 1_000L,
                usageTrackingEnabled = true,
                messageListeningEnabled = false,
                aiEngineEnabled = false,
                triggerSource = "INITIAL_STATE"
            ),
            CapabilitySwitchLogEntity(
                segmentId = 2L,
                switchedAt = 5_000L,
                usageTrackingEnabled = true,
                messageListeningEnabled = true,
                aiEngineEnabled = false,
                triggerSource = "STAGE_PRESET_STAGE_B"
            ),
            CapabilitySwitchLogEntity(
                segmentId = 3L,
                switchedAt = 10_000L,
                usageTrackingEnabled = true,
                messageListeningEnabled = true,
                aiEngineEnabled = true,
                triggerSource = "STAGE_PRESET_STAGE_C"
            )
        )

        assertNull(CapabilityTimelineResolver.findActiveSegmentAt(logs, 999L))
        assertEquals(1L, CapabilityTimelineResolver.findActiveSegmentAt(logs, 1_000L)?.segmentId)
        assertEquals(1L, CapabilityTimelineResolver.findActiveSegmentAt(logs, 4_999L)?.segmentId)
        assertEquals(2L, CapabilityTimelineResolver.findActiveSegmentAt(logs, 5_000L)?.segmentId)
        assertEquals(2L, CapabilityTimelineResolver.findActiveSegmentAt(logs, 9_999L)?.segmentId)
        assertEquals(3L, CapabilityTimelineResolver.findActiveSegmentAt(logs, 10_000L)?.segmentId)
        assertEquals(3L, CapabilityTimelineResolver.findActiveSegmentAt(logs, 99_999L)?.segmentId)

        assertEquals("STAGE_A", CapabilityTimelineResolver.resolveMappedStageLabel(true, false, false))
        assertEquals("STAGE_B", CapabilityTimelineResolver.resolveMappedStageLabel(true, true, false))
        assertEquals("STAGE_C", CapabilityTimelineResolver.resolveMappedStageLabel(true, true, true))
        assertEquals("CUSTOM", CapabilityTimelineResolver.resolveMappedStageLabel(false, true, true))
    }

    @Test
    fun crossArchiveSlidingWindowPrompt_marksArchivedStageBTurnsAsContextAndBlocksOldMentionLeak() {
        val client = OpenAiCompatibleClient()
        val archivedStageBMention = MessageEntity(
            id = 1L,
            dedupKey = "k1",
            sessionId = "com.tencent.mm|conv|课题组大群",
            systemKey = "s1",
            packageName = "com.tencent.mm",
            appCategory = 2,
            postTime = 1_797_600_000_000L,
            title = "课题组大群",
            content = "@张三 下午三点交初稿",
            senderInfo = SenderInfo(
                messageType = 2,
                isMentioned = true,
                groupName = "课题组大群",
                senderName = "导师"
            ),
            aiMetadata = AiMetadata(aiProcessStatus = 2),
            interactionState = InteractionState(
                isBaselineSnapshot = true,
                isRead = false,      // 受试者在 B 阶段未双击已读，直接左划归档了
                isArchived = true,
                archivedAt = 1_797_600_100_000L
            )
        )
        val newStageCFollowUp = MessageEntity(
            id = 2L,
            dedupKey = "k2",
            sessionId = "com.tencent.mm|conv|课题组大群",
            systemKey = "s2",
            packageName = "com.tencent.mm",
            appCategory = 2,
            postTime = 1_797_610_000_000L,
            title = "课题组大群",
            content = "改到下午四点吧",
            senderInfo = SenderInfo(
                messageType = 2,
                isMentioned = false,
                groupName = "课题组大群",
                senderName = "导师"
            ),
            aiMetadata = AiMetadata(aiProcessStatus = 0),
            interactionState = InteractionState(
                isBaselineSnapshot = false,
                isRead = false,
                isArchived = false
            )
        )

        val prompt = client.buildUserPrompt(
            appDisplayName = "微信",
            contextMessages = listOf(archivedStageBMention, newStageCFollowUp),
            zoneId = ZoneId.of("Asia/Shanghai")
        )

        assertNotNull(prompt)
        // 1. B 阶段已归档消息作为只读 [CONTEXT] 进入滑动窗口供模型理解“什么改到四点”，C 阶段新消息标为 [NEW]
        assertTrue(prompt.contains("[CONTEXT ") && prompt.contains("下午三点交初稿"))
        assertTrue(prompt.contains("[NEW ") && prompt.contains("改到下午四点吧"))
        // 2. B 阶段已归档但未双击已读的旧 @我 严禁泄漏为当前活跃会话的 Direct @me 提权信号
        assertTrue(prompt.contains("Mention Status: None"))
        assertFalse(prompt.contains("Direct @me"))
    }
}
