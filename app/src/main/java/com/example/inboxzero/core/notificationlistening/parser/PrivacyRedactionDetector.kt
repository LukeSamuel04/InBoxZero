package com.example.inboxzero.core.notificationlistening.parser

import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.InboxMessage
import java.util.Locale

enum class RedactionKind {
    NONE,

    /** Android 15+ 内核敏感验证码/数字保护 (`hasSensitiveContent` / `appInfo=android` / `"敏感数据已隐藏"`) */
    OS_SENSITIVE_REDACTED,

    /** 应用自身关闭「通知显示消息详情」或系统应用锁锁屏泛化隐藏 (`"你收到了一条消息"`) */
    APP_PREVIEW_OR_LOCK_HIDDEN
}

/**
 * 内核级与多语言确定性隐私脱敏通知识别器 (Zero-Guesswork Privacy Redaction Detector)
 *
 * 识别依据（由高到低）：
 * 1. Android 15+ (`API 35+`) 官方 `NotificationListenerService.Ranking.hasSensitiveContent() == true`；
 * 2. 内核克隆替身钢印：`extras["android.appInfo"].packageName == "android"` 且 `sbn.packageName != "android"`；
 * 3. 动态读取当前系统语言下的官方资源 `android:string/redacted_notification_message` 及已知中/英/瑞系统脱敏固定短语；
 * 4. 微信/QQ/钉钉关闭详情预览或应用锁锁屏固定占位句式（如 `"你收到了一条消息"`）。
 */
object PrivacyRedactionDetector {

    const val REDACTED_CONTENT_PLACEHOLDER = "[系统已隐藏敏感内容]"
    const val APP_PREVIEW_HIDDEN_PLACEHOLDER = "[消息详情已隐藏]"

    /** 第 3 类：无 `tickerText` 且未命中历史单会话 `sbn.key` 的真未知盲盒（如一次性短信验证码），享受 3 分钟高优置顶后降级低优置顶 */
    const val PRIVACY_BLIND_BOX_MARKER = "PRIVACY_REDACTED_BLIND_BOX"

    /** 第 2 类：已通过唯一 `sbn.key` 或 `tickerText` 确凿归并回本地已知历史会话的脱敏消息，100% 继承原会话分数且不执行 3 分钟退火 */
    const val PRIVACY_KNOWN_SESSION_MARKER = "PRIVACY_REDACTED_KNOWN_SESSION"

    /** 第 4 类：应用关闭详情预览或应用锁锁屏隐藏，按应用聚合为单张中等提醒卡片 */
    const val PRIVACY_APP_LOCK_AGGREGATE_MARKER = "PRIVACY_APP_LOCK_AGGREGATE"

    /** 第 1 类：资讯/娱乐/购物或 `OS_LOW` 低优通道被系统误伤的隐藏推送，直归推送通知轨，不享受高优免死保护 */
    const val PRIVACY_FEED_PUSH_MARKER = "FEED_PUSH_TRACK|PRIVACY_REDACTED"

    /** 第 3 类未知盲盒在高优区间置顶的黄金窗口时长：3 分钟 */
    const val BLIND_BOX_HIGH_TIER_TTL_MILLIS: Long = 3L * 60L * 1_000L

    const val BLIND_BOX_INITIAL_HIGH_SCORE: Int = 78
    const val BLIND_BOX_DECAYED_LOW_SCORE: Int = 24
    const val APP_LOCK_AGGREGATE_SCORE: Int = 52
    const val REDACTED_FEED_FOLDED_SCORE: Int = 14

    private val LEADING_UNREAD_COUNT_PREFIX_REGEX = Regex("""^(?:\[\d+条(?:新消息)?]\s*)+""")

    private val EXACT_OS_REDACTED_PHRASES_LOWER = setOf(
        "敏感数据已隐藏",
        "已隐藏敏感通知内容",
        "敏感通知内容已隐藏",
        "内容已隐藏",
        "锁屏隐藏通知内容",
        "[锁屏已隐藏详情]",
        "[系统已隐藏敏感内容]",
        "sensitive notification content hidden",
        "notification content hidden",
        "känsligt aviseringsinnehåll har dolts",
        "aviseringsinnehåll har dolts"
    )

    private val SUBSTRING_OS_REDACTED_MARKERS_LOWER = listOf(
        "敏感数据已隐藏",
        "已隐藏敏感通知内容",
        "敏感通知内容已隐藏",
        "[锁屏已隐藏详情]",
        "[系统已隐藏敏感内容]",
        "的通知内容已隐藏",
        "sensitive notification content hidden",
        "känsligt aviseringsinnehåll har dolts"
    )

    private val EXACT_APP_PREVIEW_HIDDEN_PHRASES_LOWER = setOf(
        "[消息详情已隐藏]",
        "你收到了一条消息",
        "收到一条新消息",
        "你收到一条新消息",
        "您收到了一条消息",
        "您收到一条新消息",
        "通知显示消息详情已关闭",
        "未显示消息详情",
        "you received a message",
        "new message"
    )

    private val systemRedactedStringLower: String? by lazy {
        runCatching {
            val sysRes = Resources.getSystem()
            val id = sysRes.getIdentifier("redacted_notification_message", "string", "android")
                .takeIf { it != 0 }
                ?: sysRes.getIdentifier("notification_hidden_text", "string", "android")
                    .takeIf { it != 0 }
            id?.let { sysRes.getString(it).trim().lowercase(Locale.ROOT) }?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /**
     * 线程局部系统级信号传递槽：供 `NotificationInterceptService` 在调用 `Parser.parse(sbn)` 期间无侵入透传 `Ranking.hasSensitiveContent()`
     */
    private val activeSbnOsSensitiveHint = ThreadLocal<Boolean>()

    fun <T> withOsSensitiveRankingHint(hasSensitiveContent: Boolean, block: () -> T): T {
        val prev = activeSbnOsSensitiveHint.get()
        activeSbnOsSensitiveHint.set(hasSensitiveContent)
        return try {
            block()
        } finally {
            if (prev == null) activeSbnOsSensitiveHint.remove() else activeSbnOsSensitiveHint.set(prev)
        }
    }

    fun currentOsSensitiveRankingHint(): Boolean = activeSbnOsSensitiveHint.get() == true

    fun detectFromSbn(
        sbn: StatusBarNotification,
        rawTitle: String,
        rawBody: String,
        hasOsSensitiveRankingFlag: Boolean = currentOsSensitiveRankingHint()
    ): RedactionKind {
        val isKernelCloned = isKernelClonedAppInfo(sbn.packageName, sbn.notification?.extras)
        return detectFromText(
            rawTitle = rawTitle,
            rawBody = rawBody,
            hasOsSensitiveSignal = hasOsSensitiveRankingFlag || isKernelCloned
        )
    }

    fun detectFromText(
        rawTitle: String,
        rawBody: String,
        hasOsSensitiveSignal: Boolean = false
    ): RedactionKind {
        if (hasOsSensitiveSignal) {
            return RedactionKind.OS_SENSITIVE_REDACTED
        }

        val trimmedBody = rawBody.trim()
        val strippedBody = trimmedBody.replace(LEADING_UNREAD_COUNT_PREFIX_REGEX, "").trim()
        val bodyLower = strippedBody.lowercase(Locale.ROOT)
        val titleLower = rawTitle.trim().lowercase(Locale.ROOT)

        val sysRedacted = systemRedactedStringLower
        if (sysRedacted != null && (bodyLower == sysRedacted || titleLower == sysRedacted)) {
            return RedactionKind.OS_SENSITIVE_REDACTED
        }

        if (bodyLower in EXACT_OS_REDACTED_PHRASES_LOWER || titleLower in EXACT_OS_REDACTED_PHRASES_LOWER) {
            return RedactionKind.OS_SENSITIVE_REDACTED
        }

        if (SUBSTRING_OS_REDACTED_MARKERS_LOWER.any { bodyLower.contains(it) || titleLower == it }) {
            return RedactionKind.OS_SENSITIVE_REDACTED
        }

        if (bodyLower in EXACT_APP_PREVIEW_HIDDEN_PHRASES_LOWER) {
            return RedactionKind.APP_PREVIEW_OR_LOCK_HIDDEN
        }

        return RedactionKind.NONE
    }

    fun placeholderFor(kind: RedactionKind): String {
        return when (kind) {
            RedactionKind.APP_PREVIEW_OR_LOCK_HIDDEN -> APP_PREVIEW_HIDDEN_PLACEHOLDER
            else -> REDACTED_CONTENT_PLACEHOLDER
        }
    }

    fun isRedactedMessageContent(content: String): Boolean {
        val clean = content.trim()
        if (clean.isEmpty()) return false
        if (clean == REDACTED_CONTENT_PLACEHOLDER || clean == APP_PREVIEW_HIDDEN_PLACEHOLDER) return true
        // 兼容形如 "【财经早班车】[系统已隐藏敏感内容]" 的带栏目前缀隐藏记录
        if (clean.endsWith(REDACTED_CONTENT_PLACEHOLDER) || clean.endsWith(APP_PREVIEW_HIDDEN_PLACEHOLDER)) {
            return true
        }
        return detectFromText(rawTitle = "", rawBody = clean) != RedactionKind.NONE
    }

    fun isRedactedMessage(message: InboxMessage): Boolean {
        val marker = message.senderId.orEmpty()
        if (marker == PRIVACY_BLIND_BOX_MARKER ||
            marker == PRIVACY_KNOWN_SESSION_MARKER ||
            marker == PRIVACY_APP_LOCK_AGGREGATE_MARKER ||
            marker == PRIVACY_FEED_PUSH_MARKER
        ) {
            return true
        }
        return isRedactedMessageContent(message.content)
    }

    fun isRedactedEntity(entity: MessageEntity): Boolean {
        val marker = entity.senderInfo.senderId.orEmpty()
        if (marker == PRIVACY_BLIND_BOX_MARKER ||
            marker == PRIVACY_KNOWN_SESSION_MARKER ||
            marker == PRIVACY_APP_LOCK_AGGREGATE_MARKER ||
            marker == PRIVACY_FEED_PUSH_MARKER
        ) {
            return true
        }
        return isRedactedMessageContent(entity.content)
    }

    fun isCategory3BlindBoxEntity(entity: MessageEntity): Boolean {
        val marker = entity.senderInfo.senderId.orEmpty()
        if (marker == PRIVACY_BLIND_BOX_MARKER) return true
        if (marker == PRIVACY_KNOWN_SESSION_MARKER ||
            marker == PRIVACY_APP_LOCK_AGGREGATE_MARKER ||
            marker.startsWith("FEED_PUSH_TRACK")
        ) {
            return false
        }
        // 兼容升级前存量库中的纯短信隐藏记录（如 #978 / #1286）或未知第三方的单条脱敏服务记录
        return isRedactedMessageContent(entity.content)
    }

    @Suppress("DEPRECATION")
    internal fun isKernelClonedAppInfo(sbnPackageName: String, extras: Bundle?): Boolean {
        if (extras == null || sbnPackageName == "android") return false
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable("android.appInfo", ApplicationInfo::class.java)
            } else {
                extras.getParcelable("android.appInfo") as? ApplicationInfo
            }
            appInfo != null && appInfo.packageName == "android"
        }.getOrDefault(false)
    }
}
