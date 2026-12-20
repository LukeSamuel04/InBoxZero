package com.example.inboxzero.core.notificationlistening.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.scheduler.NotificationProcessScheduler
import com.example.inboxzero.experiment.ExperimentTelemetry

class NotificationInterceptService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        isListenerConnected = true
        activeInstance = this
        Log.i(TAG, "✅ 通知拦截服务已成功连接，前台门卫就绪！")
        ExperimentTelemetry.recordHealthEvent("LISTENER_CONNECTED")
        ExperimentTelemetry.triggerPiggybackUsageSync("listener_connected")
        if (!isMessageListeningActive()) return
        prewarmActiveIntentsInternal()
    }

    private fun prewarmActiveIntentsInternal() {
        runCatching {
            val activeList = activeNotifications
            if (!activeList.isNullOrEmpty()) {
                NotificationProcessScheduler.prewarmActiveNotificationIntents(
                    activeNotifications = activeList,
                    selfPackageName = packageName
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "预热存量活跃通知跳转句柄跳过: ${err.message}")
        }
    }

    private fun isMessageListeningActive(): Boolean {
        val app = applicationContext as? com.example.inboxzero.InboxZeroApplication ?: return true
        return app.userPreferenceSettings.isMessageListeningEnabled.value
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isListenerConnected = false
        if (activeInstance === this) {
            activeInstance = null
        }
        ExperimentTelemetry.recordHealthEvent("LISTENER_DISCONNECTED")
        Log.w(TAG, "⚠️ 通知拦截服务被系统解绑，正在请求自动重连 (requestRebind)...")
        runCatching {
            requestRebind(ComponentName(applicationContext, NotificationInterceptService::class.java))
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        handlePostedNotification(sbn = sbn, rankingMap = null)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        handlePostedNotification(sbn = sbn, rankingMap = rankingMap)
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        ExperimentTelemetry.triggerPiggybackUsageSync("notif_removed")
        val removed = sbn ?: return
        val pkg = removed.packageName
        if (pkg == "android" || pkg == "com.android.systemui" || pkg == packageName) return

        ExperimentTelemetry.recordNotificationRemoved(
            packageName = pkg,
            systemKey = removed.key,
            rawOsReason = reason,
            notifPostTimeMs = removed.postTime
        )
        if (isMessageListeningActive()) {
            NotificationProcessScheduler.onSystemNotificationRemoved(
                packageName = pkg,
                systemKey = removed.key
            )
        }
    }

    private fun handlePostedNotification(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        // 零耗电捎带唤醒：哪怕在阶段 A 收件箱休眠期，亦依托通知回调按 3 小时冷却同步一次 UsageStats
        ExperimentTelemetry.triggerPiggybackUsageSync("notif_posted")

        val pkg = sbn.packageName
        // 1. 过滤系统底层无用通知与本应用自身通知，杜绝自激死循环
        if (pkg == "android" || pkg == "com.android.systemui" || pkg == packageName) return

        val flags = sbn.notification.flags
        // 2. 过滤 Android 群组折叠汇总通知 (如“2个联系人发来5条消息”) 与进度条/音乐播放等常驻通知
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (sbn.isOngoing || (flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val deliverToInbox = isMessageListeningActive()
        val captureTelemetry = ExperimentTelemetry.isTelemetryEnabled
        val captureRawLog = ExperimentTelemetry.shouldCaptureRawColdLog
        if (!deliverToInbox && !captureTelemetry && !captureRawLog) return

        var osChannelImportance = -1
        val hasOsSensitiveFlag = if (rankingMap != null) {
            runCatching {
                val ranking = Ranking()
                val found = rankingMap.getRanking(sbn.key, ranking)
                if (found) {
                    osChannelImportance = ranking.importance
                }
                found && Build.VERSION.SDK_INT >= 35 && invokeHasSensitiveContent(ranking)
            }.getOrDefault(false)
        } else {
            false
        }

        val isScreenOnAtArrival = runCatching {
            (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == true
        }.getOrDefault(false)

        // 仅当产品收件箱启用时，缓存原通知点击跳转句柄
        if (deliverToInbox) {
            NotificationIntentCache.record(
                systemKey = sbn.key,
                packageName = pkg,
                postTime = sbn.postTime,
                contentIntent = sbn.notification.contentIntent
            )
        }

        val receivedWallMs = System.currentTimeMillis()
        // 3. 一次解析、双路分发：实验黑匣子/冷表记录 与 产品收件箱入库严格物理分离
        NotificationProcessScheduler.processNotification(
            sbn = sbn,
            hasOsSensitiveRankingFlag = hasOsSensitiveFlag,
            isScreenOnAtArrival = isScreenOnAtArrival,
            osChannelImportance = osChannelImportance,
            deliverToProductInbox = deliverToInbox,
            captureExperimentTelemetry = captureTelemetry,
            captureRawColdLog = captureRawLog,
            receivedWallMs = receivedWallMs
        )
    }

    companion object {
        private const val TAG = "InboxZero_Service"

        @Volatile
        private var activeInstance: NotificationInterceptService? = null

        /**
         * 阶段 C（AI + 自动折叠开启时）静默消除已确认折叠进底部收纳舱的系统状态栏低优杂音通知：
         * - 二次校验系统实时存活通知非常驻服务通知 (`!isOngoing`)；
         * - 调用 `cancelNotification` 前预先登记防自激标记，确保回调 `onNotificationRemoved` 精确记为 `osRemoveReason = 100`。
         */
        fun dismissFoldedNoiseFromShadeIfPresent(systemKeys: Collection<String>) {
            if (!ExperimentTelemetry.shouldAutoDismissFoldedShadeSpam) return
            val targetKeys = systemKeys.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            if (targetKeys.isEmpty()) return
            val service = activeInstance ?: return

            runCatching {
                val currentActive = service.activeNotifications ?: return
                for (sbn in currentActive) {
                    val key = sbn.key ?: continue
                    if (key !in targetKeys) continue
                    val flags = sbn.notification.flags
                    if (sbn.isOngoing ||
                        (flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
                        (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
                        (flags and Notification.FLAG_GROUP_SUMMARY) != 0
                    ) {
                        continue
                    }
                    ExperimentTelemetry.markSystemKeyAutoSuppressed(key)
                    service.cancelNotification(key)
                }
            }.onFailure { err ->
                Log.w(TAG, "自动清理状态栏已折叠杂音跳过: ${err.message}")
            }
        }

        private val hasSensitiveContentMethod by lazy {
            runCatching {
                Ranking::class.java.getMethod("hasSensitiveContent")
            }.getOrNull()
        }

        private fun invokeHasSensitiveContent(ranking: Ranking): Boolean {
            val method = hasSensitiveContentMethod ?: return false
            return runCatching {
                method.invoke(ranking) as? Boolean == true
            }.getOrDefault(false)
        }

        @Volatile
        var isListenerConnected: Boolean = false
            private set

        /**
         * 针对国产 ROM (vivo OriginOS / 小米 HyperOS / ColorOS) 覆盖更新 APK 或后台省电清理后的“假授权解绑”自愈机制：
         * 当系统 `enabled_notification_listeners` 开关已开启、但底层 Binder 尚未连接时，
         * 通过翻转组件启用状态 + `requestRebind` 强制触发系统 `NotificationManagerService` 重新绑定。
         */
        fun ensureBoundIfPermitted(context: Context) {
            if (isListenerConnected) return
            val appCtx = context.applicationContext
            if (!isNotificationListenerPermitted(appCtx)) return

            runCatching {
                val component = ComponentName(appCtx, NotificationInterceptService::class.java)
                val pm = appCtx.packageManager
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
                requestRebind(component)
                Log.i(TAG, "🔄 检测到权限已开但服务未绑定，已触发组件翻转 + requestRebind 自愈重连")
            }.onFailure { err ->
                Log.w(TAG, "触发通知监听服务自愈重连失败: ${err.message}")
            }
        }

        fun isNotificationListenerPermitted(context: Context): Boolean {
            val enabledListeners = runCatching {
                Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            }.getOrNull().orEmpty()
            return enabledListeners.contains(context.packageName)
        }
    }
}
