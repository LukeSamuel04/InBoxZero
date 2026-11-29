package com.example.inboxzero.data.local.rules

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 用户自定义黑白名单优先/静默规则持久化实体 (Database v7)
 */
@Entity(
    tableName = "intercept_rules",
    indices = [
        Index(value = ["targetType", "normalizedMatchKey"], unique = true),
        Index(value = ["actionType", "isEnabled"])
    ]
)
data class InterceptRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    /** 1 = WHITELIST (高优白名单), 2 = BLACKLIST (静默黑名单) */
    val actionType: Int,
    /** 1 = SESSION_SOURCE (联系人/群组), 2 = KEYWORD (关键词/屏蔽词), 3 = APP_PACKAGE (应用包名), 4 = FOCUS_TOPIC (白名单关注话题) */
    val targetType: Int,
    /** 原始匹配文本（联系人/群名、关键词或包名） */
    val matchValue: String,
    /** 小写裁剪后的归一化唯一键，防重复添加同一对象并在黑白名单切换时原地覆盖 */
    val normalizedMatchKey: String,
    /** 前端友好展示标签（如应用包名 com.taobao.taobao 展示为“淘宝”） */
    val displayLabel: String,
    /** 可选来源包名上下文（用于在规则列表渲染对应软件剪影图标） */
    val scopePackageName: String? = null,
    val isEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)
