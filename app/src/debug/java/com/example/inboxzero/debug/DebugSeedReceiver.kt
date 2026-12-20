package com.example.inboxzero.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.room.withTransaction
import com.example.inboxzero.BuildConfig
import com.example.inboxzero.InboxZeroApplication
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.config.InstantCardConstants
import com.example.inboxzero.core.export.ExperimentDataExporter
import com.example.inboxzero.core.notificationlistening.parser.implementations.DefaultParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.QqParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.WeChatParser
import com.example.inboxzero.core.notificationlistening.scheduler.NotificationProcessScheduler
import com.example.inboxzero.core.notificationlistening.service.NotificationIntentCache
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.ArchiveMethodCode
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.messages.UserFeedbackRecord
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.experiment.ExperimentDatabase
import com.example.inboxzero.experiment.ExperimentTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 仅在 Debug 构建中存在的电脑端遥控种子接收器 (Debug Seed Receiver)
 *
 * 安全隔离保证：
 * 1. 位于 `app/src/debug/` 源集，Release 正式构建时完全不参与编译；
 * 2. 无需 Root 权限、不破坏 Android 沙盒：电脑端脚本将 UTF-8 JSON 剧本投递至本应用专属 `externalCacheDir`，
 *    由本接收器在进程内合法读取并调用 [MessageRepository] / `AppDatabase` 写入热冷双表。
 */
class DebugSeedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext as? InboxZeroApplication ?: return

        when (action) {
            ACTION_RESET_DB -> {
                val resetPrefs = intent.getBooleanExtra(EXTRA_RESET_PREFS, false)
                val clearRules = intent.getBooleanExtra(EXTRA_CLEAR_RULES, false)
                val switchModel = intent.getStringExtra(EXTRA_SET_MODEL)?.trim()
                val pendingResult = goAsync()

                DebugReplayCoordinator.scope.launch {
                    try {
                        DebugReplayCoordinator.cancelActiveReplay()
                        app.aiAnalysisCoordinator.cancelAllPendingTimers()
                        NotificationIntentCache.clearAll()
                        app.repository.clearAllMessages()
                        if (clearRules || resetPrefs) {
                            app.ruleRepository.clearAllRules()
                        }

                        if (resetPrefs) {
                            app.userPreferenceSettings.setAiEngineEnabled(true)
                            app.userPreferenceSettings.setShowAllChannelsDebug(false)
                            app.userPreferenceSettings.setSelectedEndpointChannel(
                                AiEndpointConfig.defaultEndpointChannel()
                            )
                            app.userPreferenceSettings.setAutoFoldNoise(true)
                            app.userPreferenceSettings.setThresholdIndex(1)
                            val targetDefault = app.userPreferenceSettings.availableAiModels.firstOrNull()
                                ?: BuildConfig.AI_DEFAULT_MODEL.ifBlank { "qwen3.6:35b-a3b" }
                            switchLocalModelSafely(app, targetDefault)
                        } else if (!switchModel.isNullOrEmpty()) {
                            switchLocalModelSafely(app, switchModel)
                        }

                        val suffix = when {
                            resetPrefs -> "（含实验偏好与规则已重置）"
                            clearRules -> "（含黑白名单规则已清空）"
                            !switchModel.isNullOrEmpty() -> "（模型已切至 $switchModel）"
                            else -> ""
                        }
                        Log.i(TAG, "🧹 已通过远程指令清空热冷数据库$suffix")
                        showToastOnMain(app, "🧹 数据库已清空重置$suffix")
                    } catch (e: Exception) {
                        Log.e(TAG, "清空重置数据库失败: ${e.message}", e)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_INJECT_SEED -> {
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME)
                    ?.trim()
                    ?.ifEmpty { DEFAULT_PAYLOAD_FILE }
                    ?: DEFAULT_PAYLOAD_FILE

                val switchModel = intent.getStringExtra(EXTRA_SET_MODEL)?.trim()
                val switchChannel = intent.getStringExtra(EXTRA_SET_CHANNEL)?.trim()
                val thresholdIdx = intent.getIntExtra(EXTRA_SET_THRESHOLD_INDEX, -1)
                val forceClear = intent.getBooleanExtra(EXTRA_CLEAR_BEFORE, false)
                val applyRules = intent.getBooleanExtra(EXTRA_APPLY_RULES, false)
                val pendingResult = goAsync()

                DebugReplayCoordinator.scope.launch {
                    try {
                        val cacheDir = app.externalCacheDir
                        val payloadFile = File(cacheDir, fileName)
                        if (!payloadFile.exists()) {
                            Log.e(TAG, "❌ 未找到种子文件: ${payloadFile.absolutePath}")
                            showToastOnMain(app, "❌ 未找到测试剧本文件: $fileName")
                            return@launch
                        }

                        val rawJson = payloadFile.readText(StandardCharsets.UTF_8)
                        payloadFile.delete()

                        if (thresholdIdx in 0..com.example.inboxzero.data.local.UserPreferenceSettings.MAX_THRESHOLD_INDEX) {
                            app.userPreferenceSettings.setThresholdIndex(thresholdIdx)
                        }
                        if (!switchChannel.isNullOrEmpty()) {
                            runCatching { AiEndpointChannel.valueOf(switchChannel.uppercase(Locale.ROOT)) }
                                .onSuccess { ch -> app.userPreferenceSettings.setSelectedEndpointChannel(ch) }
                        }
                        if (!switchModel.isNullOrEmpty()) {
                            switchLocalModelSafely(app, switchModel)
                        }

                        // 将可能包含多秒延迟模拟 (delayMs) 的剧本交由常驻协程域回放，立即释放 BroadcastReceiver 防止 10s ANR
                        DebugReplayCoordinator.startScenarioReplay(
                            app = app,
                            rawJson = rawJson,
                            forceClearOverride = forceClear,
                            applyRecommendedRules = applyRules
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "读取测试剧本异常: ${e.message}", e)
                        showToastOnMain(app, "❌ 剧本解析失败: ${e.message}")
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_DUMP_RAW_LOGS -> {
                val limit = intent.getIntExtra(EXTRA_LIMIT, 100).coerceIn(1, 500)
                val pkgFilter = intent.getStringExtra(EXTRA_PKG_FILTER)?.trim().orEmpty()
                val excludeSeed = intent.getBooleanExtra(EXTRA_EXCLUDE_SEED, true)
                val pendingResult = goAsync()

                DebugReplayCoordinator.scope.launch {
                    try {
                        val summary = DebugSnifferExporter.exportRawLogs(
                            app = app,
                            limit = limit,
                            packageFilter = pkgFilter,
                            excludeRemoteSeeds = excludeSeed
                        )
                        pendingResult.resultData = summary
                        Log.i(TAG, "📤 真机原始通知抓包快照已导出: $summary")
                    } catch (e: Exception) {
                        val errMsg = "ERROR|${e.javaClass.simpleName}: ${e.message}"
                        pendingResult.resultData = errMsg
                        Log.e(TAG, "导出原始抓包快照失败: ${e.message}", e)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_EXPORT_DIAGNOSTIC_ZIP -> {
                val pendingResult = goAsync()
                DebugReplayCoordinator.scope.launch {
                    try {
                        val internalArchive = ExperimentDataExporter.exportDiagnosticZip(
                            context = app,
                            allowBypassDeveloperGateForDebugReceiver = true
                        )
                        app.externalCacheDir?.let { extRoot ->
                            val extExportsDir = File(extRoot, "exports").apply { mkdirs() }
                            extExportsDir.listFiles()?.forEach { old ->
                                if (old.isFile && old.name.endsWith(".zip")) runCatching { old.delete() }
                            }
                            internalArchive.zipFile.copyTo(
                                File(extExportsDir, internalArchive.zipFile.name),
                                overwrite = true
                            )
                        }
                        val summary = "OK|file=${internalArchive.zipFile.name}|msgs=${internalArchive.totalMessages}|raws=${internalArchive.totalRawLogs}|rules=${internalArchive.totalInterceptRules}|events=${internalArchive.totalExperimentEvents}"
                        pendingResult.resultData = summary
                        Log.i(TAG, "📦 全量测试诊断包已生成: $summary")
                    } catch (e: Exception) {
                        val errMsg = "ERROR|${e.javaClass.simpleName}: ${e.message}"
                        pendingResult.resultData = errMsg
                        Log.e(TAG, "生成全量测试诊断包失败: ${e.message}", e)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_E2E_HARNESS -> {
                val cmd = intent.getStringExtra("cmd")?.trim().orEmpty()
                val pendingResult = goAsync()
                DebugReplayCoordinator.scope.launch {
                    try {
                        val out = handleE2eHarnessCommand(app = app, intent = intent, cmd = cmd)
                        pendingResult.resultData = out
                        Log.i(TAG, "🧪 E2E Harness [$cmd] -> $out")
                    } catch (e: Exception) {
                        val err = "ERROR|${e.javaClass.simpleName}: ${e.message}"
                        pendingResult.resultData = err
                        Log.e(TAG, "E2E Harness [$cmd] 失败: ${e.message}", e)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_RESET_DB = "com.example.inboxzero.debug.ACTION_RESET_DB"
        const val ACTION_INJECT_SEED = "com.example.inboxzero.debug.ACTION_INJECT_SEED"
        const val ACTION_DUMP_RAW_LOGS = "com.example.inboxzero.debug.ACTION_DUMP_RAW_LOGS"
        const val ACTION_EXPORT_DIAGNOSTIC_ZIP = "com.example.inboxzero.debug.ACTION_EXPORT_DIAGNOSTIC_ZIP"
        const val ACTION_E2E_HARNESS = "com.example.inboxzero.debug.ACTION_E2E_HARNESS"

        const val EXTRA_FILE_NAME = "file_name"
        const val EXTRA_RESET_PREFS = "reset_prefs"
        const val EXTRA_CLEAR_RULES = "clear_rules"
        const val EXTRA_CLEAR_BEFORE = "clear_before"
        const val EXTRA_APPLY_RULES = "apply_rules"
        const val EXTRA_SET_MODEL = "set_model"
        const val EXTRA_SET_CHANNEL = "set_channel"
        const val EXTRA_SET_THRESHOLD_INDEX = "set_threshold_index"
        const val EXTRA_LIMIT = "limit"
        const val EXTRA_PKG_FILTER = "pkg_filter"
        const val EXTRA_EXCLUDE_SEED = "exclude_seed"

        private const val DEFAULT_PAYLOAD_FILE = "debug_seed_payload.json"
        private const val TAG = "InboxZero_DebugSeed"

        private fun switchLocalModelSafely(app: InboxZeroApplication, nextModel: String) {
            app.userPreferenceSettings.setSelectedAiModel(nextModel)
            app.userPreferenceSettings.setSelectedLanModel(nextModel)
        }

        internal fun showToastOnMain(context: Context, text: String) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            }
        }

        private suspend fun handleE2eHarnessCommand(
            app: InboxZeroApplication,
            intent: Intent,
            cmd: String
        ): String {
            val prefs = app.userPreferenceSettings
            val expDao = ExperimentDatabase.getDatabase(app).experimentEventDao()

            return when (cmd) {
                "INIT_CLEAN_STAGE_A" -> {
                    val stageAStartMs = intent.getLongExtra(
                        "stage_start_ms",
                        System.currentTimeMillis() - 2L * 3_600_000L
                    )
                    DebugReplayCoordinator.cancelActiveReplay()
                    app.aiAnalysisCoordinator.cancelAllPendingTimers()
                    NotificationIntentCache.clearAll()
                    app.repository.clearAllMessages()
                    app.ruleRepository.clearAllRules()
                    app.database.capabilitySwitchLogDao().clearAllSwitchLogs()
                    expDao.clearAllExperimentEvents()

                    if (prefs.getActiveCloudProfile() != null) {
                        prefs.setSelectedEndpointChannel(AiEndpointChannel.CLOUD_API)
                    }
                    prefs.setAutoFoldNoise(true)
                    prefs.setThresholdIndex(1)
                    prefs.resetCapabilityTimelineToSingleStage(
                        switchedAtMs = stageAStartMs,
                        usageTracking = true,
                        messageListening = false,
                        aiEnabled = false,
                        trigger = "INITIAL_STATE"
                    )
                    app.database.capabilitySwitchLogDao().insertSwitchLog(
                        CapabilitySwitchLogEntity(
                            switchedAt = stageAStartMs,
                            usageTrackingEnabled = true,
                            messageListeningEnabled = false,
                            aiEngineEnabled = false,
                            triggerSource = "INITIAL_STATE"
                        )
                    )
                    ExperimentTelemetry.recordStageSwitch(
                        switchedAtMs = stageAStartMs,
                        usageTracking = true,
                        inboxEnabled = false,
                        aiEnabled = false,
                        trigger = "INITIAL_STATE"
                    )
                    ExperimentTelemetry.triggerPiggybackUsageSync("e2e_init_stage_a", force = true)
                    delay(500L)
                    "OK|stage=STAGE_A|startMs=$stageAStartMs|channel=${prefs.selectedEndpointChannel.value.name}"
                }

                "SWITCH_STAGE" -> {
                    val target = intent.getStringExtra("stage")?.trim()?.uppercase(Locale.ROOT).orEmpty()
                    val customSwitchedAt = intent.getLongExtra("switched_at_ms", 0L)
                        .takeIf { it > 0L } ?: System.currentTimeMillis()
                    val (u, m, a) = when (target) {
                        "STAGE_A", "A" -> Triple(true, false, false)
                        "STAGE_B", "B" -> Triple(true, true, false)
                        "STAGE_C", "C" -> Triple(true, true, true)
                        else -> throw IllegalArgumentException("Unknown stage: $target")
                    }
                    prefs.applyCapabilitySwitches(
                        usageTracking = u,
                        messageListening = m,
                        aiEnabled = a,
                        trigger = "STAGE_PRESET_$target",
                        nowMillis = customSwitchedAt
                    )
                    delay(450L)
                    "OK|switchedTo=$target|switchedAt=$customSwitchedAt|unarchived=${app.repository.countActiveUnarchivedSessions()}"
                }

                "SHADE_REMOVE" -> {
                    val pkg = intent.getStringExtra("pkg")?.trim().orEmpty()
                    val sysKey = intent.getStringExtra("sys_key")?.trim().orEmpty()
                    val reason = intent.getIntExtra("reason", 1)
                    val postMs = intent.getLongExtra("post_ms", 0L).takeIf { it > 0L }
                    ExperimentTelemetry.recordNotificationRemoved(
                        packageName = pkg,
                        systemKey = sysKey,
                        rawOsReason = reason,
                        notifPostTimeMs = postMs
                    )
                    if (prefs.isMessageListeningEnabled.value) {
                        NotificationProcessScheduler.onSystemNotificationRemoved(
                            packageName = pkg,
                            systemKey = sysKey
                        )
                    }
                    delay(200L)
                    "OK|removed=$sysKey|reason=$reason"
                }

                "ARCHIVE_SESSION" -> {
                    val sid = intent.getStringExtra("session_id")?.trim().orEmpty()
                    val method = intent.getIntExtra("method", ArchiveMethodCode.MANUAL_SWIPE)
                    val pkg = sid.substringBefore('|', "")
                    app.repository.archiveSession(sessionId = sid, archiveMethod = method)
                    ExperimentTelemetry.recordCardAction(
                        visitId = "V_E2E_TRIAGE",
                        action = if (method == ArchiveMethodCode.VAULT_BATCH_CLEAR) "VAULT_CLEAR_ALL" else "SWIPE_ARCHIVE",
                        sessionId = sid,
                        packageName = pkg.ifEmpty { null }
                    )
                    delay(200L)
                    "OK|archived=$sid|activeLeft=${app.repository.countActiveUnarchivedSessions()}"
                }

                "EXPORT_STUDY_ZIP" -> {
                    prefs.setShowAllChannelsDebug(false)
                    val diagRejected = try {
                        ExperimentDataExporter.exportDiagnosticZip(
                            context = app,
                            allowBypassDeveloperGateForDebugReceiver = false
                        )
                        false
                    } catch (_: SecurityException) {
                        true
                    }
                    val studyArchive = ExperimentDataExporter.exportStudyAnonymizedZip(context = app)
                    app.externalCacheDir?.let { extRoot ->
                        val extExportsDir = File(extRoot, "exports").apply { mkdirs() }
                        studyArchive.zipFile.copyTo(
                            File(extExportsDir, studyArchive.zipFile.name),
                            overwrite = true
                        )
                    }
                    "OK|studyFile=${studyArchive.zipFile.name}|diagBlockedWhenDevOff=$diagRejected|msgs=${studyArchive.totalMessages}|events=${studyArchive.totalExperimentEvents}"
                }

                "DUMP_STATE" -> {
                    val tag = intent.getStringExtra("tag")?.trim().ifNullOrBlank { "latest" }
                    delay(250L)
                    val activeSnap = app.repository.getActiveInboxSnapshot().first()
                    val archivedList = app.repository.getArchivedSessions().first()
                    val archivedCount = app.repository.getArchivedSessionCount().first()
                    val allDbMsgs = app.database.messageDao().getAllMessagesSnapshot()
                    val rawCount = app.database.rawLogDao().getTotalRawLogCount()
                    val switchLogs = app.database.capabilitySwitchLogDao().getAllSwitchLogsAsc()
                    val expTotal = expDao.getTotalEventCount()
                    val expByType = expDao.getEventCountsByType()

                    val dumpJson = JSONObject().apply {
                        put("tag", tag)
                        put("currentStage", ExperimentTelemetry.currentStageLabel())
                        put("flagsMask", ExperimentTelemetry.computeFlagsMask())
                        put("totalMessagesInDb", allDbMsgs.size)
                        put("totalRawColdLogs", rawCount)
                        put("archivedSessionCountFlow", archivedCount)
                        put("pendingMessageCount", activeSnap.pendingMessageCount)
                        put("totalExperimentEvents", expTotal)
                        put(
                            "experimentEventsByType",
                            JSONObject().apply {
                                expByType.forEach { put(it.eventType, it.cnt) }
                            }
                        )
                        put(
                            "switchTimeline",
                            JSONArray().apply {
                                switchLogs.forEach { seg ->
                                    put(
                                        JSONObject().apply {
                                            put("segmentId", seg.segmentId)
                                            put("switchedAt", seg.switchedAt)
                                            put("usage", seg.usageTrackingEnabled)
                                            put("inbox", seg.messageListeningEnabled)
                                            put("ai", seg.aiEngineEnabled)
                                            put("trigger", seg.triggerSource)
                                        }
                                    )
                                }
                            }
                        )
                        put(
                            "activeChronoSessions",
                            JSONArray().apply {
                                activeSnap.allChronologicalSessions
                                    .sortedByDescending { it.latestPostTime }
                                    .forEach { s ->
                                        put(
                                            JSONObject().apply {
                                                put("sessionId", s.sessionId)
                                                put("packageName", s.packageName)
                                                put("latestPostTime", s.latestPostTime)
                                                put("messageBubbleCount", s.messages.size)
                                                put("unreadCount", s.unreadCount)
                                                put("hasEvaluatedScore", s.hasEvaluatedScore)
                                                put("urgencyScore", s.urgencyScore)
                                                put("aiScore", s.aiScore ?: JSONObject.NULL)
                                                put("aiSummary", s.aiSummary ?: JSONObject.NULL)
                                                put("extractedCode", s.extractedCode ?: JSONObject.NULL)
                                                put("isInstantActive", s.isInstantActive)
                                                put(
                                                    "bubbleContents",
                                                    JSONArray(s.messages.map { it.content })
                                                )
                                            }
                                        )
                                    }
                            }
                        )
                        put(
                            "archivedSessions",
                            JSONArray().apply {
                                archivedList.forEach { s ->
                                    put(
                                        JSONObject().apply {
                                            put("sessionId", s.sessionId)
                                            put("messageBubbleCount", s.messages.size)
                                            put("hasEvaluatedScore", s.hasEvaluatedScore)
                                            put("aiScore", s.aiScore ?: JSONObject.NULL)
                                            put("aiSummary", s.aiSummary ?: JSONObject.NULL)
                                            put("latestArchivedAt", s.latestArchivedAt ?: JSONObject.NULL)
                                        }
                                    )
                                }
                            }
                        )
                        put(
                            "dbRows",
                            JSONArray().apply {
                                allDbMsgs.forEach { row ->
                                    put(
                                        JSONObject().apply {
                                            put("id", row.id)
                                            put("sessionId", row.sessionId)
                                            put("postTime", row.postTime)
                                            put("content", row.content)
                                            put("aiStatus", row.aiMetadata.aiProcessStatus)
                                            put("urgencyScore", row.aiMetadata.urgencyScore ?: JSONObject.NULL)
                                            put("aiScore", row.aiMetadata.aiScore ?: JSONObject.NULL)
                                            put("aiSummary", row.aiMetadata.aiSummary ?: JSONObject.NULL)
                                            put("isBaselineSnapshot", row.interactionState.isBaselineSnapshot)
                                            put("isArchived", row.interactionState.isArchived)
                                            put("archivedAt", row.interactionState.archivedAt ?: JSONObject.NULL)
                                            put("archiveMethod", row.interactionState.archiveMethod)
                                        }
                                    )
                                }
                            }
                        )
                    }

                    app.externalCacheDir?.let { extRoot ->
                        File(extRoot, "e2e_state_${tag}.json").writeText(
                            dumpJson.toString(2),
                            StandardCharsets.UTF_8
                        )
                    }
                    "OK|tag=$tag|stage=${ExperimentTelemetry.currentStageLabel()}|dbMsgs=${allDbMsgs.size}|activeSessions=${activeSnap.allChronologicalSessions.size}|archivedSessions=$archivedCount|rawLogs=$rawCount|expEvents=$expTotal"
                }

                else -> "ERROR|Unknown cmd: $cmd"
            }
        }

        private fun String?.ifNullOrBlank(fallback: () -> String): String {
            return if (this.isNullOrBlank()) fallback() else this
        }
    }
}

/**
 * 负责在应用进程后台按剧本时间轴执行流式投喂或快照写入，支持随时被 Reset 中断
 */
private object DebugReplayCoordinator {

    private const val TAG = "InboxZero_DebugSeed"
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeReplayJob: Job? = null

    fun cancelActiveReplay() {
        activeReplayJob?.cancel()
        activeReplayJob = null
    }

    fun startScenarioReplay(
        app: InboxZeroApplication,
        rawJson: String,
        forceClearOverride: Boolean,
        applyRecommendedRules: Boolean = false
    ) {
        cancelActiveReplay()
        activeReplayJob = scope.launch {
            try {
                val root = JSONObject(rawJson)
                val scenarioName = root.optString("name", "未命名测试用例")
                val clearBefore = forceClearOverride || root.optBoolean("clearBefore", false)
                val triggerAiForPresets = root.optBoolean("triggerAiForPresets", false)
                val coalesceAiPerSession = root.optBoolean("coalesceAiPerSession", false)
                val recommendedRulesArray = root.optJSONArray("recommendedRules")
                val messagesArray = root.optJSONArray("messages") ?: return@launch

                val dingTalkParser = DingTalkParser()
                val weChatParser = WeChatParser()
                val qqParser = QqParser()
                val emailParser = EmailParser()
                val smsParser = SmsParser()
                val defaultParser = DefaultParser()

                if (clearBefore) {
                    app.aiAnalysisCoordinator.cancelAllPendingTimers()
                    NotificationIntentCache.clearAll()
                    app.repository.clearAllMessages()
                }

                if (applyRecommendedRules && recommendedRulesArray != null && recommendedRulesArray.length() > 0) {
                    app.ruleRepository.clearAllRules()
                    var seededRuleCount = 0
                    for (rIdx in 0 until recommendedRulesArray.length()) {
                        val ruleObj = recommendedRulesArray.getJSONObject(rIdx)
                        val actionStr = ruleObj.optString("action", "WHITELIST").uppercase()
                        val targetStr = ruleObj.optString("target", "KEYWORD").uppercase()
                        val matchVal = ruleObj.optString("value", "").trim()
                        val labelVal = ruleObj.optString("label", matchVal).trim().ifEmpty { matchVal }
                        val scopePkg = ruleObj.optString("scopePackageName", "").trim().ifEmpty { null }
                        if (matchVal.isEmpty()) continue

                        val actionType = runCatching { RuleActionType.valueOf(actionStr) }
                            .getOrDefault(RuleActionType.WHITELIST)
                        val targetType = runCatching { RuleTargetType.valueOf(targetStr) }
                            .getOrDefault(RuleTargetType.KEYWORD)

                        app.ruleRepository.addOrUpdateRule(
                            actionType = actionType,
                            targetType = targetType,
                            rawMatchValue = matchVal,
                            displayLabel = labelVal,
                            scopePackageName = scopePkg
                        )
                        seededRuleCount++
                    }
                    Log.i(TAG, "⚙️ 已自动装载测试剧本配套规则集: 共 $seededRuleCount 条规则")
                }

                val totalCount = messagesArray.length()
                Log.i(TAG, "🎬 开始执行测试剧本 [$scenarioName]，共 $totalCount 条消息 (clearBefore=$clearBefore)")
                DebugSeedReceiver.showToastOnMain(app, "🎬 注入剧本: $scenarioName ($totalCount 条)")

                val batchId = UUID.randomUUID().toString().take(8)
                val baseNow = System.currentTimeMillis()

                for (index in 0 until totalCount) {
                    val item = messagesArray.getJSONObject(index)
                    val delayMs = item.optLong("delayMs", 0L).coerceAtLeast(0L)
                    if (delayMs > 0L) {
                        delay(delayMs)
                    }

                    val rawSbnObj = item.optJSONObject("rawSbn")
                    if (rawSbnObj != null) {
                        val rawPkg = rawSbnObj.optString("packageName", "com.alibaba.android.rimet").trim()
                        val rawSysKey = rawSbnObj.optString("systemKey", "0|$rawPkg|$index|null|10000")
                        val rawPostTime = rawSbnObj.optLong("postTime", System.currentTimeMillis())
                        val rawChannelId = rawSbnObj.optString("channelId", "")
                        val rawCategory = if (rawSbnObj.isNull("category")) null else rawSbnObj.optString("category", "").ifEmpty { null }
                        val rawTag = if (rawSbnObj.isNull("sbnTag")) null else rawSbnObj.optString("sbnTag", "").ifEmpty { null }
                        val rawFlags = rawSbnObj.optInt("flags", 0x10)
                        val rawHasIntent = rawSbnObj.optBoolean("hasContentIntent", true)
                        val sbnTitle = rawSbnObj.optString("rawTitle", "")
                        val sbnPrimaryText = rawSbnObj.optString("primaryText", "")
                        val sbnBigText = rawSbnObj.optString("bigText", "")
                        val sbnSubText = if (rawSbnObj.isNull("subText")) null else rawSbnObj.optString("subText", "").ifEmpty { null }
                        val sbnSummaryText = if (rawSbnObj.isNull("summaryText")) null else rawSbnObj.optString("summaryText", "").ifEmpty { null }
                        val sbnTicker = if (rawSbnObj.isNull("tickerText")) null else rawSbnObj.optString("tickerText", "").ifEmpty { null }
                        val sbnConvTitle = if (rawSbnObj.isNull("conversationTitle")) null else rawSbnObj.optString("conversationTitle", "").ifEmpty { null }
                        val sbnIsGroup = rawSbnObj.optBoolean("isSystemGroup", false)
                        val sbnIsLocalResync = rawSbnObj.optBoolean("isLocalResync", false)
                        val sbnUseLivePipeline = rawSbnObj.optBoolean("useLivePipeline", false)
                        val sbnReceivedWallMs = rawSbnObj.optLong("receivedWallMs", System.currentTimeMillis())
                        val sbnScreenOn = rawSbnObj.optBoolean("isScreenOn", true)
                        val sbnImportance = rawSbnObj.optInt("importance", 4)
                        val sbnRawLog = rawSbnObj.optString("rawDataLog", "").ifBlank {
                            "=== [SBN 深度抓包快照 | $rawPkg] ===\npostTime: $rawPostTime\nsbn.key: $rawSysKey\nandroid.title = $sbnTitle\nandroid.text = ${sbnPrimaryText.ifEmpty { sbnBigText }}"
                        }

                        val baseParsedMsg = when {
                            DingTalkParser.isDingTalkPackage(rawPkg) -> {
                                val effectiveBody = if (sbnBigText.trim().length > sbnPrimaryText.trim().length) sbnBigText else sbnPrimaryText
                                dingTalkParser.parseFields(
                                    systemKey = rawSysKey,
                                    packageName = rawPkg,
                                    postTime = rawPostTime,
                                    channelId = rawChannelId,
                                    rawTitle = sbnTitle,
                                    rawBody = effectiveBody,
                                    tickerText = sbnTicker,
                                    conversationTitle = sbnConvTitle,
                                    isSystemGroup = sbnIsGroup
                                )
                            }
                            rawPkg == "com.tencent.mm" || rawPkg == "com.tencent.wechat" -> {
                                weChatParser.parseFields(
                                    systemKey = rawSysKey,
                                    packageName = rawPkg,
                                    postTime = rawPostTime,
                                    channelId = rawChannelId,
                                    category = rawCategory,
                                    rawTitle = sbnTitle,
                                    rawBody = sbnPrimaryText.ifEmpty { sbnBigText },
                                    tickerText = sbnTicker,
                                    conversationTitle = sbnConvTitle,
                                    isSystemGroup = sbnIsGroup
                                )
                            }
                            rawPkg == "com.tencent.mobileqq" || rawPkg == "com.tencent.tim" || rawPkg == "com.tencent.qqlite" -> {
                                qqParser.parseFields(
                                    systemKey = rawSysKey,
                                    packageName = rawPkg,
                                    postTime = rawPostTime,
                                    channelId = rawChannelId,
                                    category = rawCategory,
                                    rawTitle = sbnTitle,
                                    rawBody = sbnPrimaryText.ifEmpty { sbnBigText },
                                    tickerText = sbnTicker,
                                    conversationTitle = sbnConvTitle,
                                    isSystemGroup = sbnIsGroup
                                )
                            }
                            EmailParser.isEmailPackage(rawPkg) -> {
                                emailParser.parseFields(
                                    systemKey = rawSysKey,
                                    packageName = rawPkg,
                                    postTime = rawPostTime,
                                    sbnTag = rawTag,
                                    channelId = rawChannelId,
                                    flags = rawFlags,
                                    hasContentIntent = rawHasIntent,
                                    rawTitle = sbnTitle,
                                    primaryText = sbnPrimaryText,
                                    bigText = sbnBigText,
                                    subText = sbnSubText,
                                    summaryText = sbnSummaryText,
                                    tickerText = sbnTicker,
                                    hasLocalResyncExtra = sbnIsLocalResync
                                )
                            }
                            SmsParser.isSmsPackage(rawPkg) -> {
                                val effectiveBody = if (sbnBigText.isNotBlank() && sbnBigText.length >= sbnPrimaryText.length) {
                                    sbnBigText
                                } else {
                                    sbnPrimaryText
                                }
                                smsParser.parseFields(
                                    systemKey = rawSysKey,
                                    packageName = rawPkg,
                                    postTime = rawPostTime,
                                    channelId = rawChannelId,
                                    category = rawCategory,
                                    rawTitle = sbnTitle,
                                    rawBody = effectiveBody
                                )
                            }
                            else -> {
                                val effectiveBody = if (sbnBigText.isNotBlank() && sbnBigText.length >= sbnPrimaryText.length) {
                                    sbnBigText
                                } else {
                                    sbnPrimaryText
                                }
                                val rawHasReply = rawSbnObj.optBoolean("hasReplyAction", false)
                                defaultParser.parseFields(
                                    systemKey = rawSysKey,
                                    packageName = rawPkg,
                                    appDisplayName = app.repository.resolveAppDisplayName(rawPkg),
                                    postTime = rawPostTime,
                                    channelId = rawChannelId,
                                    category = rawCategory,
                                    rawTitle = sbnTitle,
                                    rawBody = effectiveBody,
                                    tickerText = sbnTicker,
                                    conversationTitle = sbnConvTitle,
                                    isSystemGroup = sbnIsGroup,
                                    hasReplyAction = rawHasReply
                                )
                            }
                        }

                        val parsedMsg = if (sbnIsLocalResync && !baseParsedMsg.isLocalResync) {
                            baseParsedMsg.copy(isLocalResync = true)
                        } else {
                            baseParsedMsg
                        }

                        if (sbnUseLivePipeline) {
                            NotificationProcessScheduler.dispatchParsedNotification(
                                systemKey = rawSysKey,
                                cleanMessage = parsedMsg,
                                rawDataLog = sbnRawLog,
                                isScreenOnAtArrival = sbnScreenOn,
                                osChannelImportance = sbnImportance,
                                deliverToProductInbox = app.userPreferenceSettings.isMessageListeningEnabled.value,
                                captureExperimentTelemetry = ExperimentTelemetry.isTelemetryEnabled,
                                captureRawColdLog = ExperimentTelemetry.shouldCaptureRawColdLog,
                                receivedWallMs = sbnReceivedWallMs
                            )
                        } else if (parsedMsg.content.isNotBlank()) {
                            app.repository.insertMessage(
                                inboxMessage = parsedMsg,
                                rawDataLog = sbnRawLog,
                                suppressImmediateAiTrigger = coalesceAiPerSession
                            )
                        }
                        continue
                    }

                    val now = System.currentTimeMillis()
                    val offsetMinutes = item.optLong("offsetMinutes", 0L)
                    val postTime = if (offsetMinutes != 0L) {
                        baseNow + offsetMinutes * 60_000L
                    } else {
                        now
                    }

                    val packageName = item.optString("packageName", "com.tencent.mm").trim()
                    val messageType = item.optInt("messageType", 1)
                    val groupName = item.optString("groupName", "").trim().ifEmpty { null }
                    val senderName = item.optString("senderName", "测试联系人").trim()
                    val title = item.optString("title", "").trim().ifEmpty {
                        groupName ?: senderName
                    }
                    val content = item.optString("content", "")
                    val attachmentType = item.optInt("attachmentType", 0)
                    val isMentioned = if (item.has("isMentioned")) {
                        item.optBoolean("isMentioned", false)
                    } else {
                        title.contains("@") || content.contains("@")
                    }

                    val systemKey = item.optString("systemKey", "").trim().ifEmpty {
                        "sim_remote_${batchId}_$index"
                    }
                    val senderId = item.optString("senderId", "").trim().ifEmpty { null }
                    val appCategoryCode = if (item.has("appCategory")) {
                        item.optInt("appCategory", AppCategory.SERVICE.code)
                    } else {
                        AppCategory.inferCategory(
                            packageName = packageName,
                            messageType = messageType,
                            title = title,
                            senderName = senderName,
                            groupName = groupName,
                            content = content
                        ).code
                    }

                    val rawExtrasDump = buildString {
                        append("--- [$packageName 原始包裹 (RemoteSeed: $scenarioName #$index)] ---\n")
                        append("android.title -> $title\n")
                        append("android.text -> $content\n")
                        if (groupName != null) {
                            append("android.conversationTitle -> $groupName\n")
                            append("android.isGroupConversation -> true\n")
                        }
                        append("debug.batchId -> $batchId\n")
                    }

                    val presetObj = item.optJSONObject("preset")
                    if (presetObj == null) {
                        // 【流式真实通道】：不带 preset 时，完全模拟真机收到新通知，走防抖调度器与本地 Ollama 实时算分
                        val liveMessage = InboxMessage(
                            systemKey = systemKey,
                            packageName = packageName,
                            appCategory = appCategoryCode,
                            postTime = postTime,
                            title = title,
                            content = content,
                            attachmentType = attachmentType,
                            messageType = messageType,
                            isMentioned = isMentioned,
                            groupName = groupName,
                            senderName = senderName,
                            senderId = senderId
                        )
                        app.repository.insertMessage(
                            inboxMessage = liveMessage,
                            rawDataLog = rawExtrasDump
                        )
                    } else {
                        // 【静态快照通道】：携带 preset 时，按指定评分、摘要、已读/归档状态直接原子写入数据库
                        insertPresetSnapshotRecord(
                            app = app,
                            systemKey = systemKey,
                            packageName = packageName,
                            appCategoryCode = appCategoryCode,
                            postTime = postTime,
                            title = title,
                            content = content,
                            attachmentType = attachmentType,
                            messageType = messageType,
                            isMentioned = isMentioned,
                            groupName = groupName,
                            senderName = senderName,
                            senderId = senderId,
                            rawExtrasDump = rawExtrasDump,
                            preset = presetObj,
                            triggerAiIfPending = triggerAiForPresets
                        )
                    }
                }

                if (coalesceAiPerSession) {
                    app.aiAnalysisCoordinator.sweepPendingDatabaseQueue()
                }
                Log.i(TAG, "✅ 测试剧本 [$scenarioName] 全部投递完毕 ($totalCount 条, coalesceAi=$coalesceAiPerSession)")
            } catch (e: kotlinx.coroutines.CancellationException) {
                Log.i(TAG, "⏹️ 测试剧本回放已被重置指令中断")
            } catch (e: Exception) {
                Log.e(TAG, "执行测试剧本时出错: ${e.message}", e)
            }
        }
    }

    private suspend fun insertPresetSnapshotRecord(
        app: InboxZeroApplication,
        systemKey: String,
        packageName: String,
        appCategoryCode: Int,
        postTime: Long,
        title: String,
        content: String,
        attachmentType: Int,
        messageType: Int,
        isMentioned: Boolean,
        groupName: String?,
        senderName: String,
        senderId: String?,
        rawExtrasDump: String,
        preset: JSONObject,
        triggerAiIfPending: Boolean
    ) {
        val tempModel = InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = appCategoryCode,
            postTime = postTime,
            title = title,
            content = content,
            attachmentType = attachmentType,
            messageType = messageType,
            isMentioned = isMentioned,
            groupName = groupName,
            senderName = senderName,
            senderId = senderId
        )
        val sessionId = MessageRepository.computeSessionId(tempModel)
        val dedupKey = "preset|$systemKey|$postTime"

        val status = preset.optInt("aiProcessStatus", 1)
        val urgencyScore = if (preset.has("urgencyScore") && !preset.isNull("urgencyScore")) {
            preset.optInt("urgencyScore")
        } else null
        val aiScore = if (preset.has("aiScore") && !preset.isNull("aiScore")) {
            preset.optInt("aiScore")
        } else urgencyScore
        val ruleScore = if (preset.has("ruleScore") && !preset.isNull("ruleScore")) {
            preset.optInt("ruleScore")
        } else null
        val poissonScore = if (preset.has("poissonScore") && !preset.isNull("poissonScore")) {
            preset.optInt("poissonScore")
        } else null
        val summary = preset.optString("aiSummary", "").trim().ifEmpty { null }

        val repliesArray = preset.optJSONArray("smartReplies")
        val smartRepliesRaw = if (repliesArray != null && repliesArray.length() > 0) {
            buildList {
                for (i in 0 until repliesArray.length()) {
                    val reply = repliesArray.optString(i, "").trim()
                    if (reply.isNotEmpty()) add(reply)
                }
            }.joinToString("\n").ifEmpty { null }
        } else null

        val isRead = preset.optBoolean("isRead", false)
        val isArchived = preset.optBoolean("isArchived", false)
        val isReplied = preset.optBoolean("isReplied", false)
        val isUserPromoted = preset.optBoolean("isUserPromoted", false)
        val isTimeSensitive = preset.optBoolean("isTimeSensitive", false)
        val isExpiredDemoted = preset.optBoolean("isExpiredDemoted", false)
        val ttlSeconds = preset.optLong("ttlSeconds", -1L)
        val expireAt = when {
            !isTimeSensitive -> null
            isExpiredDemoted -> System.currentTimeMillis() - 60_000L
            ttlSeconds > 0L -> System.currentTimeMillis() + ttlSeconds * 1000L
            else -> System.currentTimeMillis() + InstantCardConstants.DEFAULT_TTL_MILLIS
        }
        val extractedCode = preset.optString("extractedCode", "").trim().ifEmpty { null }
        val userFeedbackState = preset.optInt("userFeedbackState", 0)
        val userTargetTier = if (preset.has("userTargetTier") && !preset.isNull("userTargetTier")) {
            preset.optInt("userTargetTier")
        } else null

        val entity = MessageEntity(
            dedupKey = dedupKey,
            sessionId = sessionId,
            systemKey = systemKey,
            packageName = packageName,
            appCategory = appCategoryCode,
            postTime = postTime,
            title = title,
            content = content,
            attachmentType = attachmentType,
            senderInfo = SenderInfo(
                messageType = messageType,
                isMentioned = isMentioned,
                groupName = groupName,
                senderName = senderName,
                senderId = senderId
            ),
            aiMetadata = AiMetadata(
                aiProcessStatus = status,
                urgencyScore = urgencyScore,
                aiScore = aiScore,
                aiInitialIsAuth = isTimeSensitive,
                ruleScore = ruleScore,
                poissonScore = poissonScore,
                aiSummary = summary,
                smartRepliesRaw = smartRepliesRaw,
                isTimeSensitive = isTimeSensitive,
                expireAt = expireAt,
                extractedCode = extractedCode,
                isExpiredDemoted = isExpiredDemoted
            ),
            interactionState = InteractionState(
                isRead = isRead,
                isArchived = isArchived,
                isReplied = isReplied,
                isUserPromoted = isUserPromoted,
                readAt = if (isRead) postTime + 30_000L else null,
                repliedAt = if (isReplied) postTime + 45_000L else null,
                archivedAt = if (isArchived) postTime + 45_000L else null,
                isBaselineSnapshot = !app.userPreferenceSettings.isAiEngineEnabled.value,
                thresholdSnapshot = app.userPreferenceSettings.getCurrentThresholdScore()
            ),
            feedbackRecord = UserFeedbackRecord(
                userFeedbackState = userFeedbackState,
                userTargetTier = userTargetTier,
                feedbackAt = if (userFeedbackState != 0) postTime + 20_000L else null
            )
        )

        app.database.withTransaction {
            val rowId = app.database.messageDao().insertMessage(entity)
            if (rowId != -1L) {
                app.database.rawLogDao().insertRawLog(
                    NotificationRawLogEntity(
                        messageId = rowId,
                        packageName = packageName,
                        postTime = postTime,
                        rawDataLog = rawExtrasDump
                    )
                )
            }
        }

        if (status == 0 && triggerAiIfPending) {
            app.aiAnalysisCoordinator.onNewPendingMessage(sessionId, tempModel)
        }
    }
}

/**
 * 真机通知抓包冷表快照导出器 (Debug Raw Log Exporter)
 *
 * 同时写入内部 `cacheDir/sniffer/`（供 `run-as` 读取）与外部 `externalCacheDir/sniffer/`（供国产 ROM `adb pull` 兜底读取），
 * 无需手机端安装 `sqlite3`、无需任何额外存储权限即可 100% 兼容各品牌物理真机。
 */
private object DebugSnifferExporter {

    private const val MD_FILE_NAME = "raw_notifications_latest.md"
    private const val JSON_FILE_NAME = "raw_notifications_latest.json"

    suspend fun exportRawLogs(
        app: InboxZeroApplication,
        limit: Int,
        packageFilter: String,
        excludeRemoteSeeds: Boolean
    ): String {
        val rawCandidates = app.database.rawLogDao().getRecentRawLogs(limit = (limit * 3).coerceAtMost(600))
        val filterLower = packageFilter.lowercase(Locale.ROOT)

        val filteredLogs = rawCandidates.filter { log ->
            val passSeed = !excludeRemoteSeeds || !log.rawDataLog.contains("RemoteSeed:")
            val passPkg = filterLower.isEmpty() || log.packageName.lowercase(Locale.ROOT).contains(filterLower)
            passSeed && passPkg
        }.take(limit)

        val messageMap: Map<Long, MessageEntity> = if (filteredLogs.isEmpty()) {
            emptyMap()
        } else {
            filteredLogs.mapNotNull { it.messageId }
                .chunked(200)
                .flatMap { batchIds -> app.database.messageDao().getMessagesByIds(batchIds) }
                .associateBy { it.id }
        }

        val nowText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val timeFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
        val deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})"

        val byPkgCounts = filteredLogs.groupingBy { it.packageName }.eachCount()
            .entries.sortedByDescending { it.value }

        val mdContent = buildString(8192) {
            appendLine("# 📱 InboxZero 真机通知原始结构抓包报告")
            appendLine()
            appendLine("- **导出时间**: `$nowText`")
            appendLine("- **运行设备**: `$deviceInfo`")
            appendLine("- **抓取条数**: `${filteredLogs.size}` 条（过滤模拟种子: `$excludeRemoteSeeds`；包名筛选: `${packageFilter.ifEmpty { "全部" }}`）")
            appendLine()

            if (byPkgCounts.isNotEmpty()) {
                appendLine("## 📊 应用包名分布汇总")
                appendLine()
                appendLine("| 应用名称 | 包名 (`packageName`) | 捕获条数 |")
                appendLine("| :--- | :--- | :---: |")
                for ((pkg, cnt) in byPkgCounts) {
                    appendLine("| ${resolveLabel(app, pkg)} | `$pkg` | $cnt |")
                }
                appendLine()
            }

            if (filteredLogs.isEmpty()) {
                appendLine("> 暂无符合条件的真机原始通知记录。请确认已在系统设置开启「InboxZero 通知监听服务」，并让微信、邮件或短信收到新通知后再重新拉取。")
            } else {
                appendLine("## 🔍 逐条通知解析对照与底层原始报文")
                appendLine()
                filteredLogs.forEachIndexed { idx, raw ->
                    val msg = raw.messageId?.let { messageMap[it] }
                    val appLabel = resolveLabel(app, raw.packageName)
                    val postTimeStr = timeFmt.format(Date(raw.postTime))
                    appendLine("### [${idx + 1}/${filteredLogs.size}] $appLabel (`${raw.packageName}`) — `$postTimeStr`")
                    appendLine()
                    if (msg != null) {
                        val catLabel = categoryName(msg.appCategory)
                        val typeLabel = messageTypeName(msg.senderInfo.messageType)
                        appendLine("- **当前解析快照**: `messageId=${msg.id}` | 分类=`$catLabel` | 拓扑=`$typeLabel` | `@提及=${msg.senderInfo.isMentioned}`")
                        appendLine("- **会话聚合键 (`sessionId`)**: `${msg.sessionId}`")
                        appendLine("- **提取字段**: `senderName=\"${msg.senderInfo.senderName}\"` | `groupName=${msg.senderInfo.groupName?.let { "\"$it\"" } ?: "null"}` | `title=\"${msg.title}\"`")
                        appendLine("- **提取正文 (`content`)**: `${msg.content.replace("\n", "\\n")}`")
                        appendLine(
                            "- **AI / 规则评分状态**: `status=${msg.aiMetadata.aiProcessStatus}` | " +
                                "`urgency=${msg.aiMetadata.urgencyScore ?: "pending"}` " +
                                "(AI=${msg.aiMetadata.aiScore ?: "-"}, Rule=${msg.aiMetadata.ruleScore ?: "-"}, Burst=${msg.aiMetadata.poissonScore ?: "-"}) | " +
                                "摘要=${msg.aiMetadata.aiSummary ?: "无"}"
                        )
                        appendLine()
                    }
                    appendLine("```text")
                    appendLine(raw.rawDataLog.trimEnd())
                    appendLine("```")
                    appendLine()
                }
            }
        }

        val jsonRoot = JSONObject().apply {
            put("exportedAt", nowText)
            put("device", deviceInfo)
            put("count", filteredLogs.size)
            put("excludeRemoteSeeds", excludeRemoteSeeds)
            put("packageFilter", packageFilter)
            val itemsArr = JSONArray()
            for (raw in filteredLogs) {
                val msg = raw.messageId?.let { messageMap[it] }
                val obj = JSONObject().apply {
                    put("rawLogId", raw.rawLogId)
                    put("messageId", raw.messageId ?: JSONObject.NULL)
                    put("packageName", raw.packageName)
                    put("appName", resolveLabel(app, raw.packageName))
                    put("postTime", raw.postTime)
                    put("postTimeFormatted", timeFmt.format(Date(raw.postTime)))
                    if (msg != null) {
                        put("sessionId", msg.sessionId)
                        put("appCategory", categoryName(msg.appCategory))
                        put("messageType", msg.senderInfo.messageType)
                        put("isMentioned", msg.senderInfo.isMentioned)
                        put("senderName", msg.senderInfo.senderName)
                        put("groupName", msg.senderInfo.groupName ?: JSONObject.NULL)
                        put("title", msg.title)
                        put("content", msg.content)
                        put("aiProcessStatus", msg.aiMetadata.aiProcessStatus)
                        put("urgencyScore", msg.aiMetadata.urgencyScore ?: JSONObject.NULL)
                        put("aiScore", msg.aiMetadata.aiScore ?: JSONObject.NULL)
                        put("ruleScore", msg.aiMetadata.ruleScore ?: JSONObject.NULL)
                        put("poissonScore", msg.aiMetadata.poissonScore ?: JSONObject.NULL)
                        put("aiSummary", msg.aiMetadata.aiSummary ?: JSONObject.NULL)
                    }
                    put("rawDataLog", raw.rawDataLog)
                }
                itemsArr.put(obj)
            }
            put("items", itemsArr)
        }
        val jsonContent = jsonRoot.toString(2)

        val targetDirs = listOfNotNull(
            File(app.cacheDir, "sniffer"),
            app.externalCacheDir?.let { File(it, "sniffer") }
        )
        for (dir in targetDirs) {
            dir.mkdirs()
            File(dir, MD_FILE_NAME).writeText(mdContent, StandardCharsets.UTF_8)
            File(dir, JSON_FILE_NAME).writeText(jsonContent, StandardCharsets.UTF_8)
        }

        val pkgBrief = byPkgCounts.take(4).joinToString(",") { "${it.key}(${it.value})" }
        return "OK|count=${filteredLogs.size}|pkgs=$pkgBrief"
    }

    private fun resolveLabel(context: Context, packageName: String): String {
        return runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString().takeIf { it.isNotBlank() }
        }.getOrNull() ?: packageName.substringAfterLast('.')
    }

    private fun categoryName(code: Int): String = when (code) {
        AppCategory.CHAT.code -> "聊天(1)"
        AppCategory.WORK.code -> "办公(2)"
        AppCategory.FEED.code -> "动态(3)"
        AppCategory.SERVICE.code -> "服务(4)"
        else -> "未知($code)"
    }

    private fun messageTypeName(type: Int): String = when (type) {
        1 -> "单聊(1)"
        2 -> "群聊(2)"
        3 -> "单向通知(3)"
        else -> "未知($type)"
    }
}
