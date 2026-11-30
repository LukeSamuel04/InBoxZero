package com.example.inboxzero.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.room.withTransaction
import com.example.inboxzero.BuildConfig
import com.example.inboxzero.InboxZeroApplication
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.config.InstantCardConstants
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.messages.UserFeedbackRecord
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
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
        }
    }

    companion object {
        const val ACTION_RESET_DB = "com.example.inboxzero.debug.ACTION_RESET_DB"
        const val ACTION_INJECT_SEED = "com.example.inboxzero.debug.ACTION_INJECT_SEED"

        const val EXTRA_FILE_NAME = "file_name"
        const val EXTRA_RESET_PREFS = "reset_prefs"
        const val EXTRA_CLEAR_RULES = "clear_rules"
        const val EXTRA_CLEAR_BEFORE = "clear_before"
        const val EXTRA_APPLY_RULES = "apply_rules"
        const val EXTRA_SET_MODEL = "set_model"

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
                val recommendedRulesArray = root.optJSONArray("recommendedRules")
                val messagesArray = root.optJSONArray("messages") ?: return@launch

                if (clearBefore) {
                    app.aiAnalysisCoordinator.cancelAllPendingTimers()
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

                    val systemKey = "sim_remote_${batchId}_$index"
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
                            senderName = senderName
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
                            rawExtrasDump = rawExtrasDump,
                            preset = presetObj,
                            triggerAiIfPending = triggerAiForPresets
                        )
                    }
                }

                Log.i(TAG, "✅ 测试剧本 [$scenarioName] 全部投递完毕 ($totalCount 条)")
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
            senderName = senderName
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
                senderName = senderName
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
