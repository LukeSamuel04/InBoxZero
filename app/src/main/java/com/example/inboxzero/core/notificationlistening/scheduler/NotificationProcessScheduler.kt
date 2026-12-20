package com.example.inboxzero.core.notificationlistening.scheduler

import android.app.Notification
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.parser.ParserFactory
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.service.NotificationIntentCache
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.experiment.ExperimentTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object NotificationProcessScheduler {

    // 使用 SupervisorJob 隔离单次任务异常，防止单条坏通知导致整个后台调度器协程域失效
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var messageRepository: MessageRepository? = null

    /**
     * 服务连接成功时扫描系统状态栏当前仍存活的通知，回填 `systemKey -> sessionId` 窗口跳转句柄，
     * 确保覆盖安装或进程重启后，未划掉的通知依然可展示「打开对应窗口」并精准直达目标聊天框。
     */
    fun prewarmActiveNotificationIntents(
        activeNotifications: Array<StatusBarNotification>,
        selfPackageName: String
    ) {
        scope.launch {
            var restoredCount = 0
            for (sbn in activeNotifications) {
                runCatching {
                    val pkg = sbn.packageName
                    if (pkg == "android" || pkg == "com.android.systemui" || pkg == selfPackageName) {
                        return@runCatching
                    }
                    val flags = sbn.notification.flags
                    if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return@runCatching
                    if (sbn.isOngoing || (flags and Notification.FLAG_ONGOING_EVENT) != 0) return@runCatching
                    val contentIntent = sbn.notification.contentIntent ?: return@runCatching

                    val parsedMessage = ParserFactory.getParser(pkg).parse(sbn).message
                    val sessionId = MessageRepository.computeSessionId(parsedMessage)
                    NotificationIntentCache.record(
                        systemKey = sbn.key,
                        packageName = pkg,
                        postTime = sbn.postTime,
                        contentIntent = contentIntent,
                        sessionId = sessionId
                    )
                    restoredCount++
                }
            }
            if (restoredCount > 0) {
                Log.i("InboxZero_Scheduler", "🔗 已从状态栏活跃通知回填 $restoredCount 个精准窗口跳转句柄")
            }
        }
    }

    /**
     * 唯一入口：一次解析，双路物理隔离分发
     * - 产品主路 (`deliverToProductInbox == true`)：写入 `messages` 业务表并驱动看板与 AI 引擎；
     * - 实验黑匣子与冷表旁路：在阶段 A / B / C 全程无损记录到达环境与 30 天冷表，阶段 A 对 `messages` 表 0 写入、0 污染。
     */
    fun processNotification(
        sbn: StatusBarNotification,
        hasOsSensitiveRankingFlag: Boolean = false,
        isScreenOnAtArrival: Boolean = false,
        osChannelImportance: Int = -1,
        deliverToProductInbox: Boolean = true,
        captureExperimentTelemetry: Boolean = false,
        captureRawColdLog: Boolean = true,
        receivedWallMs: Long = System.currentTimeMillis()
    ) {
        scope.launch {
            try {
                // 1. 路由分发：向工厂申请对应的解析器
                val parser = ParserFactory.getParser(sbn.packageName)

                // 2. 执行解析：同时拿到干净业务模型与冷库原始抓包快照（透传 API 35+ Ranking.hasSensitiveContent() 信号）
                val parsed = PrivacyRedactionDetector.withOsSensitiveRankingHint(hasOsSensitiveRankingFlag) {
                    parser.parse(sbn)
                }
                val cleanMessage = parsed.message

                dispatchParsedNotification(
                    systemKey = sbn.key,
                    cleanMessage = cleanMessage,
                    rawDataLog = parsed.rawDataLog,
                    isScreenOnAtArrival = isScreenOnAtArrival,
                    osChannelImportance = osChannelImportance,
                    deliverToProductInbox = deliverToProductInbox,
                    captureExperimentTelemetry = captureExperimentTelemetry,
                    captureRawColdLog = captureRawColdLog,
                    receivedWallMs = receivedWallMs
                )
            } catch (e: Exception) {
                Log.e("InboxZero_Scheduler", "通知处理流水线发生异常: ${e.message}", e)
            }
        }
    }

    /**
     * 核心双流分发内核（供真实 `StatusBarNotification` 与 Debug 全链路验收驱动共用同一生产级门禁，零旁路捷径）
     */
    internal suspend fun dispatchParsedNotification(
        systemKey: String,
        cleanMessage: InboxMessage,
        rawDataLog: String?,
        isScreenOnAtArrival: Boolean = true,
        osChannelImportance: Int = 3,
        deliverToProductInbox: Boolean = true,
        captureExperimentTelemetry: Boolean = true,
        captureRawColdLog: Boolean = true,
        receivedWallMs: Long = System.currentTimeMillis()
    ) {
        // 3. 过滤空正文无效通知
        if (cleanMessage.content.isBlank() && cleanMessage.attachmentType == 0) {
            return
        }

        // 3b. 收件箱未启用期（阶段 A），或第三方 App 在阶段 B/C 冷启动重刷阶段 A 期间的历史旧未读通知：
        // 严格禁止写入产品 messages 表（确保阶段 A 消息绝对不在看板或归档处任何地方显示），仅独立落盘 30 天冷表与脱敏实验事件表
        val allowedIntoProductInbox = deliverToProductInbox &&
            ExperimentTelemetry.shouldDeliverNotificationToProductInbox(
                postTimeMs = cleanMessage.postTime,
                receivedWallMs = receivedWallMs,
                isLocalResync = cleanMessage.isLocalResync,
                systemKey = systemKey
            )
        if (!allowedIntoProductInbox) {
            val baseSessionId = MessageRepository.computeSessionId(cleanMessage)
            val isGatewayDup = ExperimentTelemetry.shouldSkipDuplicateInStageA(
                sessionId = baseSessionId,
                senderName = cleanMessage.senderName,
                content = cleanMessage.content,
                postTime = cleanMessage.postTime
            )
            if (isGatewayDup) {
                return
            }
            if (captureRawColdLog) {
                messageRepository?.insertStandaloneRawLog(
                    packageName = cleanMessage.packageName,
                    postTime = cleanMessage.postTime,
                    rawDataLog = rawDataLog
                )
            }
            if (captureExperimentTelemetry) {
                ExperimentTelemetry.recordNotificationPosted(
                    systemKey = systemKey,
                    cleanMessage = cleanMessage,
                    resolvedSessionId = baseSessionId,
                    productMessageId = null,
                    isScreenOnAtArrival = isScreenOnAtArrival,
                    osChannelImportance = osChannelImportance,
                    receivedWallMs = receivedWallMs,
                    isLocalResync = cleanMessage.isLocalResync
                )
            }
            return
        }

        // 4. 产品主路：呼叫仓库执行热表幂等入库（含同 systemKey 已知历史会话归并）+ 冷表原始日志落盘
        val receipt = messageRepository?.insertMessage(
            inboxMessage = cleanMessage,
            rawDataLog = if (captureRawColdLog) rawDataLog else null
        )

        // 绑定实际落盘后的目标 sessionId（确保通过历史 sbn.key 归并回老群的脱敏消息也能直达原窗口）
        val finalSessionId = receipt?.sessionId ?: MessageRepository.computeSessionId(cleanMessage)
        NotificationIntentCache.bindSessionId(
            systemKey = systemKey,
            sessionId = finalSessionId
        )

        if (receipt?.isDuplicate == true && !receipt.isInPlaceRefresh) {
            Log.d("InboxZero_Scheduler", "⏭️ 命中唯一防重锁，忽略重复通知广播: ${receipt.sessionId}")
            return
        }

        if (captureExperimentTelemetry) {
            val linkedMsgId = receipt?.targetMessageId ?: receipt?.rowId?.takeIf { it > 0L }
            ExperimentTelemetry.recordNotificationPosted(
                systemKey = systemKey,
                cleanMessage = cleanMessage,
                resolvedSessionId = finalSessionId,
                productMessageId = linkedMsgId,
                isScreenOnAtArrival = isScreenOnAtArrival,
                osChannelImportance = osChannelImportance,
                receivedWallMs = receivedWallMs,
                isLocalResync = cleanMessage.isLocalResync
            )
        }

        Log.i(
            "InboxZero_Scheduler",
            """
            📦 消息已落盘并移交 AI 防抖调度器 (rowId=${receipt?.rowId}, session=${receipt?.sessionId}):
            [App] ${cleanMessage.packageName} (Category=${cleanMessage.appCategory})
            [Type] ${cleanMessage.messageType} (被@: ${cleanMessage.isMentioned})
            [Sender] ${cleanMessage.senderName} | [Group] ${cleanMessage.groupName ?: "无"}
            [Content] ${cleanMessage.content}
            """.trimIndent()
        )
    }

    /**
     * 当用户在系统横幅或原应用内读完消息触发系统通知消除 (`onNotificationRemoved`) 时：
     * 若对应会话是【无任何明文记录的纯隐私盲盒空壳卡】（如一次性隐藏短信验证码），自动将其标为已读并解除高优置顶。
     */
    fun onSystemNotificationRemoved(packageName: String, systemKey: String) {
        if (systemKey.isBlank()) return
        scope.launch {
            runCatching {
                messageRepository?.markPurePrivacyBlindBoxReadOnSystemDismiss(
                    packageName = packageName,
                    systemKey = systemKey
                )
            }.onFailure { err ->
                Log.w("InboxZero_Scheduler", "处理通知消除联动跳过: ${err.message}")
            }
        }
    }
}
