package com.example.inboxzero.core.notificationlistening.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.scheduler.NotificationProcessScheduler

class NotificationInterceptService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        isListenerConnected = true
        Log.i(TAG, "✅ 通知拦截服务已成功连接，前台门卫就绪！")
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
        Log.w(TAG, "⚠️ 通知拦截服务被系统解绑，正在请求自动重连 (requestRebind)...")
        runCatching {
            requestRebind(ComponentName(applicationContext, NotificationInterceptService::class.java))
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        handlePostedNotification(sbn = sbn, rankingMap = null)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        handlePostedNotification(sbn = sbn, rankingMap = rankingMap)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (!isMessageListeningActive()) return
        val removed = sbn ?: return
        val pkg = removed.packageName
        if (pkg == "android" || pkg == "com.android.systemui" || pkg == packageName) return
        NotificationProcessScheduler.onSystemNotificationRemoved(
            packageName = pkg,
            systemKey = removed.key
        )
    }

    private fun handlePostedNotification(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        if (!isMessageListeningActive()) return
        val pkg = sbn.packageName
        // 1. 过滤系统底层无用通知与本应用自身通知，杜绝自激死循环
        if (pkg == "android" || pkg == "com.android.systemui" || pkg == packageName) return

        val flags = sbn.notification.flags
        // 2. 过滤 Android 群组折叠汇总通知 (如“2个联系人发来5条消息”) 与进度条/音乐播放等常驻通知
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (sbn.isOngoing || (flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val hasOsSensitiveFlag = if (Build.VERSION.SDK_INT >= 35 && rankingMap != null) {
            runCatching {
                val ranking = Ranking()
                rankingMap.getRanking(sbn.key, ranking) && invokeHasSensitiveContent(ranking)
            }.getOrDefault(false)
        } else {
            false
        }

        // 缓存原通知点击跳转句柄，供卡片展开态「打开对应窗口」与金色即时卡一键直达目标界面
        NotificationIntentCache.record(
            systemKey = sbn.key,
            packageName = pkg,
            postTime = sbn.postTime,
            contentIntent = sbn.notification.contentIntent
        )

        // 3. 门卫将有效通知异步交由后台调度中心处理，零阻塞主线程
        NotificationProcessScheduler.processNotification(
            sbn = sbn,
            hasOsSensitiveRankingFlag = hasOsSensitiveFlag
        )
    }

    companion object {
        private const val TAG = "InboxZero_Service"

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
