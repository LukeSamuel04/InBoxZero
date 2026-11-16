package com.example.inboxzero.core.notificationlistening.parser

import android.service.notification.StatusBarNotification
import com.example.inboxzero.data.model.InboxMessage

/**
 * 解析管线出口载荷：
 * 将进入热宽表的干净业务消息 [message] 与进入独立冷库的系统抓包文本 [rawDataLog] 在解析出口处清晰分离。
 */
data class ParsedNotification(
    val message: InboxMessage,
    val rawDataLog: String
)

/**
 * 解析器接口定义
 * 规定了所有具体的 Parser 都必须实现 parse 方法，输出标准业务包裹与原始冷库抓包快照。
 */
interface NotificationParser {
    fun parse(sbn: StatusBarNotification): ParsedNotification
}
