package com.example.inboxzero.core.notificationlistening.scheduler

import android.app.Notification
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.parser.ParserFactory
import com.example.inboxzero.core.notificationlistening.service.NotificationIntentCache
import com.example.inboxzero.data.repository.MessageRepository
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
     * 唯一入口：接收原始通知并开启完整的清洗、热冷分流落盘与算分调度生命周期
     */
    fun processNotification(sbn: StatusBarNotification) {
        scope.launch {
            try {
                // 1. 路由分发：向工厂申请对应的解析器
                val parser = ParserFactory.getParser(sbn.packageName)

                // 2. 执行解析：同时拿到干净业务模型与冷库原始抓包快照
                val parsed = parser.parse(sbn)
                val cleanMessage = parsed.message

                // 3. 过滤空正文无效通知
                if (cleanMessage.content.isBlank() && cleanMessage.attachmentType == 0) {
                    return@launch
                }

                // 绑定 systemKey 归属的目标 sessionId（即使后续命中去重锁也刷新句柄归属）
                val computedSessionId = MessageRepository.computeSessionId(cleanMessage)
                NotificationIntentCache.bindSessionId(
                    systemKey = sbn.key,
                    sessionId = computedSessionId
                )

                // 4. 呼叫仓库执行热表幂等入库 + 冷表原始日志落盘
                val receipt = messageRepository?.insertMessage(
                    inboxMessage = cleanMessage,
                    rawDataLog = parsed.rawDataLog
                )

                if (receipt?.isDuplicate == true) {
                    Log.d("InboxZero_Scheduler", "⏭️ 命中唯一防重锁，忽略重复通知广播: ${receipt.sessionId}")
                    return@launch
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
            } catch (e: Exception) {
                Log.e("InboxZero_Scheduler", "通知处理流水线发生异常: ${e.message}", e)
            }
        }
    }
}
