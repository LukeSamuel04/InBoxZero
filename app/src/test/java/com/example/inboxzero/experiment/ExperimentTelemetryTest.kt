package com.example.inboxzero.experiment

import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.export.ExperimentDataExporter
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogEntity
import com.example.inboxzero.data.local.switches.CapabilityTimelineResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentTelemetryTest {

    @Test
    fun computeFlagsMask_encodesThreeOrthogonalSwitchesDeterministically() {
        // Stage A: telemetry=ON, inbox=OFF, ai=OFF -> 0b001 = 1
        assertEquals(1, ExperimentTelemetry.computeFlagsMask(telemetry = true, inbox = false, ai = false))
        // Invariant: ai cannot activate when inbox is OFF
        assertEquals(1, ExperimentTelemetry.computeFlagsMask(telemetry = true, inbox = false, ai = true))
        // Stage B: telemetry=ON, inbox=ON, ai=OFF -> 0b011 = 3
        assertEquals(3, ExperimentTelemetry.computeFlagsMask(telemetry = true, inbox = true, ai = false))
        // Stage C: telemetry=ON, inbox=ON, ai=ON -> 0b111 = 7
        assertEquals(7, ExperimentTelemetry.computeFlagsMask(telemetry = true, inbox = true, ai = true))
        // All OFF -> 0
        assertEquals(0, ExperimentTelemetry.computeFlagsMask(telemetry = false, inbox = false, ai = false))
    }

    @Test
    fun osRemoveReasonCode_mapsAutoSuppressedAndPreservesNativeReasons() {
        // Native shade click (1), manual swipe (2), WeChat internal thread-read cancel (8)
        assertEquals(
            1,
            OsRemoveReasonCode.resolveEffectiveReason(rawOsReason = 1, wasMarkedAutoSuppressed = false)
        )
        assertEquals("SHADE_CLICK", OsRemoveReasonCode.toLabel(1))

        assertEquals(
            2,
            OsRemoveReasonCode.resolveEffectiveReason(rawOsReason = 2, wasMarkedAutoSuppressed = false)
        )
        assertEquals("USER_SWIPE_CANCEL", OsRemoveReasonCode.toLabel(2))

        assertEquals(
            8,
            OsRemoveReasonCode.resolveEffectiveReason(rawOsReason = 8, wasMarkedAutoSuppressed = false)
        )
        assertEquals("SOURCE_APP_CANCEL", OsRemoveReasonCode.toLabel(8))

        // Pre-marked auto-dismiss or OS REASON_LISTENER_CANCEL (10) -> 100 INBOXZERO_AUTO_SUPPRESSED
        assertEquals(
            OsRemoveReasonCode.INBOXZERO_AUTO_SUPPRESSED,
            OsRemoveReasonCode.resolveEffectiveReason(rawOsReason = 10, wasMarkedAutoSuppressed = true)
        )
        assertEquals(
            OsRemoveReasonCode.INBOXZERO_AUTO_SUPPRESSED,
            OsRemoveReasonCode.resolveEffectiveReason(rawOsReason = 2, wasMarkedAutoSuppressed = true)
        )
        assertEquals(
            OsRemoveReasonCode.INBOXZERO_AUTO_SUPPRESSED,
            OsRemoveReasonCode.resolveEffectiveReason(rawOsReason = 10, wasMarkedAutoSuppressed = false)
        )
        assertEquals(
            "INBOXZERO_AUTO_SUPPRESSED",
            OsRemoveReasonCode.toLabel(OsRemoveReasonCode.INBOXZERO_AUTO_SUPPRESSED)
        )
    }

    @Test
    fun usageStatsCollector_acceptsExactHighValueEventTypesAndRejectsNoise() {
        val expectedAccepted = listOf(1, 2, 5, 7, 15, 16, 17, 18, 19, 20, 23, 26, 27)
        for (code in expectedAccepted) {
            assertTrue("Event code $code should be accepted", UsageStatsCollector.isTargetUsageEventType(code))
            assertFalse(
                "Event code $code should have explicit label",
                UsageStatsCollector.usageEventTypeLabel(code).startsWith("EVENT_")
            )
        }

        val expectedIgnored = listOf(0, 3, 4, 6, 8, 9, 10, 11, 12, 14, 21, 25, 99)
        for (noiseCode in expectedIgnored) {
            assertFalse(
                "Noise event code $noiseCode should be filtered out",
                UsageStatsCollector.isTargetUsageEventType(noiseCode)
            )
        }
    }

    @Test
    fun stageAGatewayDedup_blocksRomTwinBroadcastWithin15sAndAllowsLaterMessages() {
        val baseTime = 1_800_000_000_000L
        val session = "com.tencent.mm|conv|study_group_${System.nanoTime()}"

        // First arrival: accepted
        assertFalse(
            ExperimentTelemetry.shouldSkipDuplicateInStageA(
                sessionId = session,
                senderName = "Alice",
                content = "Meeting at 3pm",
                postTime = baseTime
            )
        )
        // Twin broadcast 800ms later with identical content: deduplicated
        assertTrue(
            ExperimentTelemetry.shouldSkipDuplicateInStageA(
                sessionId = session,
                senderName = "Alice",
                content = "Meeting at 3pm",
                postTime = baseTime + 800L
            )
        )
        // Different content 500ms later: accepted
        assertFalse(
            ExperimentTelemetry.shouldSkipDuplicateInStageA(
                sessionId = session,
                senderName = "Alice",
                content = "Room 402",
                postTime = baseTime + 1_300L
            )
        )
        // Same content repeated 20s later (>15s window): accepted as genuine new message
        assertFalse(
            ExperimentTelemetry.shouldSkipDuplicateInStageA(
                sessionId = session,
                senderName = "Alice",
                content = "Meeting at 3pm",
                postTime = baseTime + 20_000L
            )
        )
    }

    @Test
    fun compactJsonBuilder_escapesSpecialCharactersAndOmitsNulls() {
        val json = CompactJsonBuilder()
            .putString("action", "EXPAND")
            .putString("class", "com.tencent.mm.ui.\"LauncherUI\"\nline2")
            .putString("omittedNull", null)
            .putInt("msgCount", 4)
            .putInt("nullInt", null)
            .putLong("stayMs", 3_450L)
            .putBoolAsDigit("redundantExpand", true)
            .putBoolAsDigit("jumped", false)
            .build()

        assertEquals(
            """{"action":"EXPAND","class":"com.tencent.mm.ui.\"LauncherUI\"\nline2","msgCount":4,"stayMs":3450,"redundantExpand":1,"jumped":0}""",
            json
        )
    }

    @Test
    fun hmacSessionToken_isConsistentAcrossExperimentEventsAndMessagesExport() {
        val salt = ByteArray(32) { (it + 7).toByte() }
        val sessionId = "com.tencent.mm|conv|dis2027_lab"

        val tokenFromFirstCall = ExperimentDataExporter.computeHmacToken(
            salt = salt,
            domain = "SESSION",
            rawValue = sessionId,
            tokenPrefix = "SES"
        )
        val tokenFromSecondCall = ExperimentDataExporter.computeHmacToken(
            salt = salt,
            domain = "SESSION",
            rawValue = sessionId,
            tokenPrefix = "SES"
        )
        val tokenWithDifferentDomain = ExperimentDataExporter.computeHmacToken(
            salt = salt,
            domain = "SYSKEY",
            rawValue = sessionId,
            tokenPrefix = "KEY"
        )

        assertTrue(tokenFromFirstCall.startsWith("SES_"))
        assertEquals(16, tokenFromFirstCall.length)
        assertEquals(tokenFromFirstCall, tokenFromSecondCall)
        assertNotEquals(tokenFromFirstCall.removePrefix("SES_"), tokenWithDifferentDomain.removePrefix("KEY_"))
    }

    @Test
    fun stageAResyncFirewall_blocksHistoricalStageAAndPreInstallResyncsWhileAllowingStageBMessages() {
        val day1InstallStageA = 1_800_000_000_000L
        val day6SwitchStageB = day1InstallStageA + 5L * 86_400_000L
        val day11SwitchStageC = day6SwitchStageB + 5L * 86_400_000L
        val timeline = listOf(
            CapabilitySwitchLogEntity(
                segmentId = 1L,
                switchedAt = day1InstallStageA,
                usageTrackingEnabled = true,
                messageListeningEnabled = false,
                aiEngineEnabled = false,
                triggerSource = "INITIAL_STATE"
            ),
            CapabilitySwitchLogEntity(
                segmentId = 2L,
                switchedAt = day6SwitchStageB,
                usageTrackingEnabled = true,
                messageListeningEnabled = true,
                aiEngineEnabled = false,
                triggerSource = "STAGE_PRESET_STAGE_B"
            ),
            CapabilitySwitchLogEntity(
                segmentId = 3L,
                switchedAt = day11SwitchStageC,
                usageTrackingEnabled = true,
                messageListeningEnabled = true,
                aiEngineEnabled = true,
                triggerSource = "STAGE_PRESET_STAGE_C"
            )
        )

        // 1. QQ Mail cold-start in Stage B re-broadcasting a Day 3 (Stage A) unread email -> MUST BLOCK
        assertFalse(
            CapabilityTimelineResolver.shouldDeliverToProductInbox(
                sortedLogsAsc = timeline,
                postTimeMs = day1InstallStageA + 2L * 86_400_000L,
                receivedWallMs = day6SwitchStageB + 600_000L,
                isLocalResync = true,
                isSimulatedKey = false,
                currentListeningEnabled = true
            )
        )

        // 2. Pre-install old unread email (Day -2) resynced on Day 6 -> MUST BLOCK
        assertFalse(
            CapabilityTimelineResolver.shouldDeliverToProductInbox(
                sortedLogsAsc = timeline,
                postTimeMs = day1InstallStageA - 2L * 86_400_000L,
                receivedWallMs = day6SwitchStageB + 600_000L,
                isLocalResync = true,
                isSimulatedKey = false,
                currentListeningEnabled = true
            )
        )

        // 3. Live notification sent 800ms before Stage A -> Stage B switch and arriving 400ms after switch -> ALLOW
        assertTrue(
            CapabilityTimelineResolver.shouldDeliverToProductInbox(
                sortedLogsAsc = timeline,
                postTimeMs = day6SwitchStageB - 800L,
                receivedWallMs = day6SwitchStageB + 400L,
                isLocalResync = false,
                isSimulatedKey = false,
                currentListeningEnabled = true
            )
        )

        // 4. Normal Stage B and Stage C notifications -> ALLOW
        assertTrue(
            CapabilityTimelineResolver.shouldDeliverToProductInbox(
                sortedLogsAsc = timeline,
                postTimeMs = day6SwitchStageB + 120_000L,
                receivedWallMs = day6SwitchStageB + 120_200L,
                isLocalResync = false,
                isSimulatedKey = false,
                currentListeningEnabled = true
            )
        )
        assertTrue(
            CapabilityTimelineResolver.shouldDeliverToProductInbox(
                sortedLogsAsc = timeline,
                postTimeMs = day11SwitchStageC + 30_000L,
                receivedWallMs = day11SwitchStageC + 30_100L,
                isLocalResync = false,
                isSimulatedKey = false,
                currentListeningEnabled = true
            )
        )
    }

    @Test
    fun otpExtractor_ignoresNumericSmsCarrierShortcodeInTitleAndExtractsRealOtp() {
        val code = InstantNotificationDetector.extractNumericOtpFromTitleAndBody(
            title = "10698000",
            content = "【BTH实验平台】您的登录验证码为 839201，5分钟内有效，请勿泄露给他人。"
        )
        assertEquals("839201", code)
    }
}
