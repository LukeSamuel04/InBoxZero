package com.example.inboxzero.core.notificationlistening.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.concurrent.ConcurrentHashMap

/**
 * 内存级通知跳转意图缓存池 (Notification ContentIntent Cache)
 *
 * 用于保存活跃通知自带的 [PendingIntent]（如点击跳转 Google Authenticator、微信登录确认页等）。
 * 若通知为模拟注入或目标 PendingIntent 已失效，自动回退通过 PackageManager 启动对应包名主界面。
 */
object NotificationIntentCache {

    private val intentBySystemKey = ConcurrentHashMap<String, PendingIntent>()
    private val latestIntentByPackage = ConcurrentHashMap<String, PendingIntent>()

    fun record(systemKey: String, packageName: String, contentIntent: PendingIntent?) {
        if (contentIntent == null) return
        intentBySystemKey[systemKey] = contentIntent
        latestIntentByPackage[packageName] = contentIntent
    }

    /**
     * 尝试唤醒原通知绑定的目标界面或对应 App 主入口
     * @return true 表示成功拉起目标应用；false 表示当前设备未安装该应用
     */
    fun launchSourceApp(context: Context, packageName: String, systemKey: String? = null): Boolean {
        val pendingIntent = (if (systemKey != null) intentBySystemKey[systemKey] else null)
            ?: latestIntentByPackage[packageName]

        if (pendingIntent != null) {
            try {
                pendingIntent.send()
                return true
            } catch (_: Exception) {
                if (systemKey != null) intentBySystemKey.remove(systemKey)
            }
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (launchIntent != null) {
            try {
                context.startActivity(launchIntent)
                true
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
    }
}
