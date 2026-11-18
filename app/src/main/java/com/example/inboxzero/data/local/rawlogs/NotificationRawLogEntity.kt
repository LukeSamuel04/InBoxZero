package com.example.inboxzero.data.local.rawlogs

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.inboxzero.data.local.messages.MessageEntity

/**
 * 原始系统通知抓包冷库表 (Cold Storage Table)
 *
 * 架构职责：
 * 1. 冷热物理隔离：将动辄数 KB 的 Notification.extras 原始调试文本从高频扫描的 [MessageEntity] 热宽表中彻底剥离，
 *    确保首页 Flow 查询与 AI 上下文读取永不触碰大体积调试字段，彻底规避 Android 2MB CursorWindow 瓶颈与页分裂。
 * 2. 级联生命周期：通过外键 CASCADE 绑定 `messages.id`，清空消息库或删除消息时由 SQLite 底层自动级联销毁对应冷日志。
 * 3. 按需唤醒：平时完全休眠（零内存占用），仅在逆向适配新 App 专职 Parser 或排查解析异常时按需检索。
 */
@Entity(
    tableName = "notification_raw_logs",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["postTime"]),
        Index(value = ["packageName", "postTime"])
    ]
)
data class NotificationRawLogEntity(
    @PrimaryKey
    val messageId: Long,          // 1:1 关联 messages.id (主键自带唯一索引，同时满足外键子列索引要求)
    val packageName: String,
    val postTime: Long,
    val rawDataLog: String
)
