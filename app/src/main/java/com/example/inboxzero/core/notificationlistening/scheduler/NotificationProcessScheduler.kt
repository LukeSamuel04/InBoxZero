package com.example.inboxzero.core.notificationlistening.scheduler

import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.parser.ParserFactory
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
                    📦 消息已落盘 (rowId=${receipt?.rowId}, session=${receipt?.sessionId}):
                    [App] ${cleanMessage.packageName} (Category=${cleanMessage.appCategory})
                    [Type] ${cleanMessage.messageType} (被@: ${cleanMessage.isMentioned})
                    [Sender] ${cleanMessage.senderName} | [Group] ${cleanMessage.groupName ?: "无"}
                    [Content] ${cleanMessage.content}
                    """.trimIndent()
                )

                // TODO(Next Step): 若当前非 Baseline 模式，将 receipt.sessionId 推入防抖 AI 算分引擎
            } catch (e: Exception) {
                Log.e("InboxZero_Scheduler", "通知处理流水线发生异常: ${e.message}", e)
            }
        }
    }
}
