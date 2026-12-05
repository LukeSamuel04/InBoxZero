package com.example.inboxzero.core.notificationlistening.service

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

enum class WindowLaunchOutcome {
    /** 成功通过原通知 `contentIntent` 直达目标聊天窗口/详情页 */
    OPENED_TARGET_WINDOW,

    /** 原通知窗口令牌已失效（如已被系统消费注销），已自动清理失效句柄并回退打开应用首页 */
    FELL_BACK_TO_APP_HOME,

    /** 无有效窗口令牌且当前设备未安装目标应用 */
    APP_UNAVAILABLE
}

/**
 * 内存级通知跳转意图缓存池 (Session-Aware Notification ContentIntent Cache)
 *
 * 核心职责：
 * 1. **严格会话归属防串台**：按 `systemKey` 绑定对应的 `sessionId` 与 `postTime`；
 *    当 QQ 等应用复用同一 `sbn.id` 滚动覆盖旧群聊时，旧会话自动失去窗口句柄（仅展示「打开对应应用」），绝不误跳进新群聊窗口。
 * 2. **Android 14+ / 15+ / 16+ (`targetSdk >= 34`) 后台启动授权适配**：
 *    显式携带 `ActivityOptions` 传递前台可见界面启动特权，彻底解决高版本安卓静默拦截无参 `PendingIntent.send()` 的问题。
 * 3. **响应式状态同步**：暴露 [cacheVersion] 供 Compose UI 实时感知窗口句柄的新增、预热回填与失效剔除。
 */
object NotificationIntentCache {

    internal fun interface WindowIntentSender {
        fun send(context: Context): Boolean
    }

    internal data class CachedWindowEntry(
        val systemKey: String,
        val packageName: String,
        val postTime: Long,
        val sender: WindowIntentSender,
        val sessionId: String? = null
    )

    private const val UNBOUND_POST_TIME_TOLERANCE_MS = 65_000L

    private val intentBySystemKey = ConcurrentHashMap<String, CachedWindowEntry>()
    private val revision = AtomicLong(0L)
    private val _cacheVersion = MutableStateFlow(0L)
    val cacheVersion: StateFlow<Long> = _cacheVersion.asStateFlow()

    fun record(
        systemKey: String,
        packageName: String,
        postTime: Long,
        contentIntent: PendingIntent?,
        sessionId: String? = null
    ) {
        if (contentIntent == null || systemKey.isBlank()) return
        recordInternal(
            systemKey = systemKey,
            packageName = packageName,
            postTime = postTime,
            sender = WindowIntentSender { ctx -> sendPendingIntentCompat(ctx, contentIntent) },
            sessionId = sessionId
        )
    }

    internal fun recordInternal(
        systemKey: String,
        packageName: String,
        postTime: Long,
        sender: WindowIntentSender,
        sessionId: String? = null
    ) {
        if (systemKey.isBlank()) return
        intentBySystemKey.compute(systemKey) { _, prev ->
            val preservedSessionId = when {
                sessionId != null -> sessionId
                prev != null && prev.postTime == postTime -> prev.sessionId
                else -> null
            }
            CachedWindowEntry(
                systemKey = systemKey,
                packageName = packageName,
                postTime = postTime,
                sender = sender,
                sessionId = preservedSessionId
            )
        }
        bumpVersion()
    }

    fun bindSessionId(systemKey: String, sessionId: String) {
        if (systemKey.isBlank() || sessionId.isBlank()) return
        var changed = false
        intentBySystemKey.computeIfPresent(systemKey) { _, prev ->
            if (prev.sessionId == sessionId) {
                prev
            } else {
                changed = true
                prev.copy(sessionId = sessionId)
            }
        }
        if (changed) {
            bumpVersion()
        }
    }

    fun clearAll() {
        if (intentBySystemKey.isNotEmpty()) {
            intentBySystemKey.clear()
            bumpVersion()
        }
    }

    /**
     * 判定当前会话是否持有真实可用、且严格归属于本会话的原通知窗口跳转句柄
     */
    fun hasTargetWindowIntent(session: InboxSession): Boolean {
        return hasTargetWindowIntent(session.sessionId, session.messages)
    }

    fun hasTargetWindowIntent(sessionId: String, messages: List<InboxMessage>): Boolean {
        if (messages.isEmpty()) return false
        for (i in messages.indices.reversed()) {
            val msg = messages[i]
            val entry = intentBySystemKey[msg.systemKey] ?: continue
            if (matchesSession(entry, sessionId, msg.postTime)) {
                return true
            }
        }
        return false
    }

    /**
     * 按钮 1 ——「打开对应窗口」：
     * 按时间倒序尝试本会话绑定的 `PendingIntent`；若令牌已被系统销毁，立即剔除失效缓存并平滑回退启动应用首页。
     */
    fun launchTargetWindow(
        context: Context,
        session: InboxSession,
        appHomeFallback: (Context, String) -> Boolean = ::launchAppHome
    ): WindowLaunchOutcome {
        return launchTargetWindow(
            context = context,
            sessionId = session.sessionId,
            packageName = session.packageName,
            messages = session.messages,
            appHomeFallback = appHomeFallback
        )
    }

    internal fun launchTargetWindow(
        context: Context,
        sessionId: String,
        packageName: String,
        messages: List<InboxMessage>,
        appHomeFallback: (Context, String) -> Boolean = ::launchAppHome
    ): WindowLaunchOutcome {
        var evictedAny = false

        for (i in messages.indices.reversed()) {
            val msg = messages[i]
            val entry = intentBySystemKey[msg.systemKey] ?: continue
            if (!matchesSession(entry, sessionId, msg.postTime)) continue

            val sent = runCatching { entry.sender.send(context) }.getOrDefault(false)
            if (sent) {
                if (evictedAny) bumpVersion()
                return WindowLaunchOutcome.OPENED_TARGET_WINDOW
            } else {
                if (intentBySystemKey.remove(msg.systemKey, entry)) {
                    evictedAny = true
                }
            }
        }

        if (evictedAny) {
            bumpVersion()
        }

        return if (appHomeFallback(context, packageName)) {
            WindowLaunchOutcome.FELL_BACK_TO_APP_HOME
        } else {
            WindowLaunchOutcome.APP_UNAVAILABLE
        }
    }

    /**
     * 按钮 2 ——「打开对应应用」：
     * 始终直接启动来源应用的主入口界面（不消费通知窗口令牌），便于用户进入应用主列表自由处理消息。
     */
    fun launchAppHome(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val primaryIntent = pm.getLaunchIntentForPackage(packageName)
        val fallbackCategoryIntent = if (primaryIntent == null) {
            when {
                SmsParser.isSmsPackage(packageName) -> Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_APP_MESSAGING)
                    .setPackage(packageName)
                    .takeIf { it.resolveActivity(pm) != null }

                EmailParser.isEmailPackage(packageName) -> Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_APP_EMAIL)
                    .setPackage(packageName)
                    .takeIf { it.resolveActivity(pm) != null }

                else -> null
            }
        } else null

        val targetIntent = (primaryIntent ?: fallbackCategoryIntent)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false

        return try {
            context.startActivity(targetIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun matchesSession(
        entry: CachedWindowEntry,
        targetSessionId: String,
        messagePostTime: Long
    ): Boolean {
        return if (entry.sessionId != null) {
            entry.sessionId == targetSessionId
        } else {
            abs(entry.postTime - messagePostTime) <= UNBOUND_POST_TIME_TOLERANCE_MS
        }
    }

    private fun sendPendingIntentCompat(context: Context, pendingIntent: PendingIntent): Boolean {
        return try {
            val optionsBundle = when {
                Build.VERSION.SDK_INT >= 36 -> {
                    ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                        )
                        .toBundle()
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                    @Suppress("DEPRECATION")
                    ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                        .toBundle()
                }
                else -> null
            }

            if (optionsBundle != null) {
                pendingIntent.send(context, 0, null, null, null, null, optionsBundle)
            } else {
                pendingIntent.send()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun bumpVersion() {
        _cacheVersion.value = revision.incrementAndGet()
    }
}
