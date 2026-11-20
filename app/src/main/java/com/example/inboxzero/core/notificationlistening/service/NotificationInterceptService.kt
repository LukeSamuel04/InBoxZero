package com.example.inboxzero.core.notificationlistening.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.core.notificationlistening.scheduler.NotificationProcessScheduler

class NotificationInterceptService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i("InboxZero_Service", "✅ 通知拦截服务已成功连接，前台门卫就绪！")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        // 1. 过滤系统底层无用通知与本应用自身通知，杜绝自激死循环
        if (pkg == "android" || pkg == "com.android.systemui" || pkg == packageName) return

        val flags = sbn.notification.flags
        // 2. 过滤 Android 群组折叠汇总通知 (如“2个联系人发来5条消息”) 与进度条/音乐播放等常驻通知
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (sbn.isOngoing || (flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        // 缓存原通知点击跳转句柄，供金色即时卡片“打开验证应用”一键唤醒目标界面
        NotificationIntentCache.record(
            systemKey = sbn.key,
            packageName = pkg,
            contentIntent = sbn.notification.contentIntent
        )

        // 3. 门卫将有效通知异步交由后台调度中心处理，零阻塞主线程
        NotificationProcessScheduler.processNotification(sbn)
    }
}
