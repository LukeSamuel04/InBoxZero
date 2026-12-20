package com.example.inboxzero.data.local.rawlogs

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 原始系统通知抓包冷库表 (Cold Storage Table)
 *
 * 架构职责：
 * 1. 冷热物理隔离：将数 KB 的 Notification.extras 原始调试文本从高频扫描的 [com.example.inboxzero.data.local.messages.MessageEntity] 热宽表中彻底剥离，
 *    确保首页 Flow 查询与 AI 上下文读取永不触碰大体积调试字段，规避 Android 2MB CursorWindow 瓶颈；
 * 2. 全周期独立留存：采用独立自增主键 [rawLogId] 与可选关联列 [messageId]，使阶段 A（收件箱休眠、`messages` 表 0 写入）下
 *    依然可 100% 无损保存 30 天全量原始抓包（仅供本地沙盒与开启开发者模式的 `DIAGNOSTIC_RAW` 排障包读取，受试者脱敏包物理剔除）。
 */
@Entity(
    tableName = "notification_raw_logs",
    indices = [
        Index(value = ["messageId"]),
        Index(value = ["postTime"]),
        Index(value = ["packageName", "postTime"])
    ]
)
data class NotificationRawLogEntity(
    @PrimaryKey(autoGenerate = true)
    val rawLogId: Long = 0L,
    val messageId: Long? = null,  // 阶段 A 静默采集时为 null；阶段 B/C 关联 messages.id
    val packageName: String,
    val postTime: Long,
    val rawDataLog: String
)
