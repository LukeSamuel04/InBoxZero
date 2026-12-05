package com.example.inboxzero.core.notificationlistening.service

import android.content.ContextWrapper
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 原应用与目标聊天窗口双模式跳转缓存池回归测试：
 * - 验证窗口句柄存活时「打开对应窗口」可用，无句柄时仅保留「打开对应应用」；
 * - 验证 QQ 等共享 `sbn.id` 滚动覆盖时，旧群聊自动隐藏「打开对应窗口」绝不串门跳错群；
 * - 验证原通知令牌失效时自动剔除缓存、递增 `cacheVersion` 并平滑回退至应用首页。
 */
class NotificationIntentCacheTest {

    private val dummyContext = ContextWrapper(null)

    @Before
    fun setUp() {
        NotificationIntentCache.clearAll()
    }

    @After
    fun tearDown() {
        NotificationIntentCache.clearAll()
    }

    @Test
    fun windowAvailability_distinguishesLiveNotificationSessionFromUncachedSeedSession() {
        val wechatKey = "0|com.tencent.mm|1292242579|null|10267"
        val familySessionId = "com.tencent.mm|group|Family"
        val familySession = buildSession(
            sessionId = familySessionId,
            packageName = "com.tencent.mm",
            messages = listOf(buildMessage(systemKey = wechatKey, packageName = "com.tencent.mm", postTime = 10_000L))
        )
        val uncachedSmsSession = buildSession(
            sessionId = "com.hihonor.mms|direct|招商银行",
            packageName = "com.hihonor.mms",
            messages = listOf(buildMessage(systemKey = "sim_sms_1", packageName = "com.hihonor.mms", postTime = 20_000L))
        )

        var openedWindowCount = 0
        NotificationIntentCache.recordInternal(
            systemKey = wechatKey,
            packageName = "com.tencent.mm",
            postTime = 10_000L,
            sender = NotificationIntentCache.WindowIntentSender {
                openedWindowCount++
                true
            }
        )
        NotificationIntentCache.bindSessionId(wechatKey, familySessionId)

        assertTrue("Live WeChat notification must expose target window button", NotificationIntentCache.hasTargetWindowIntent(familySession))
        assertFalse("Seeded/uncached session must hide target window button", NotificationIntentCache.hasTargetWindowIntent(uncachedSmsSession))

        val outcome = NotificationIntentCache.launchTargetWindow(
            context = dummyContext,
            session = familySession,
            appHomeFallback = { _, _ -> error("Should not fall back to app home when window intent succeeds") }
        )
        assertEquals(WindowLaunchOutcome.OPENED_TARGET_WINDOW, outcome)
        assertEquals(1, openedWindowCount)
    }

    @Test
    fun sharedSlotOverwrite_preventsOldQqGroupFromMisroutingIntoNewerQqGroupWindow() {
        val sharedQqKey = "0|com.tencent.mobileqq|513|null|10218"
        val groupASession = buildSession(
            sessionId = "com.tencent.mobileqq|group|课程讨论群A",
            packageName = "com.tencent.mobileqq",
            messages = listOf(buildMessage(systemKey = sharedQqKey, packageName = "com.tencent.mobileqq", postTime = 1_000L))
        )
        val groupBSession = buildSession(
            sessionId = "com.tencent.mobileqq|group|社团通知群B",
            packageName = "com.tencent.mobileqq",
            messages = listOf(buildMessage(systemKey = sharedQqKey, packageName = "com.tencent.mobileqq", postTime = 6_000L))
        )

        // 1. 群 A 到达时：群 A 拥有直达窗口能力
        NotificationIntentCache.recordInternal(
            systemKey = sharedQqKey,
            packageName = "com.tencent.mobileqq",
            postTime = 1_000L,
            sender = NotificationIntentCache.WindowIntentSender { true },
            sessionId = groupASession.sessionId
        )
        assertTrue(NotificationIntentCache.hasTargetWindowIntent(groupASession))

        // 2. 群 B 复用同一 id=513 覆盖通知后：群 A 自动失去直达窗口按钮（仅显示打开对应应用），群 B 获得直达窗口能力
        NotificationIntentCache.recordInternal(
            systemKey = sharedQqKey,
            packageName = "com.tencent.mobileqq",
            postTime = 6_000L,
            sender = NotificationIntentCache.WindowIntentSender { true }
        )
        NotificationIntentCache.bindSessionId(sharedQqKey, groupBSession.sessionId)

        assertFalse("Overwritten QQ Group A MUST NOT claim Group B's window intent", NotificationIntentCache.hasTargetWindowIntent(groupASession))
        assertTrue("Latest QQ Group B must hold the active window intent", NotificationIntentCache.hasTargetWindowIntent(groupBSession))
    }

    @Test
    fun expiredWindowToken_evictsDeadEntryBumpsVersionAndFallsBackToAppHome() {
        val dingKey = "0|com.alibaba.android.rimet|51|3|10224"
        val oaSessionId = "com.alibaba.android.rimet|direct|工作通知 · 研发部"
        val oaSession = buildSession(
            sessionId = oaSessionId,
            packageName = "com.alibaba.android.rimet",
            messages = listOf(buildMessage(systemKey = dingKey, packageName = "com.alibaba.android.rimet", postTime = 50_000L))
        )

        NotificationIntentCache.recordInternal(
            systemKey = dingKey,
            packageName = "com.alibaba.android.rimet",
            postTime = 50_000L,
            sender = NotificationIntentCache.WindowIntentSender { false }, // 模拟 PendingIntent.CanceledException
            sessionId = oaSessionId
        )
        assertTrue(NotificationIntentCache.hasTargetWindowIntent(oaSession))
        val versionBefore = NotificationIntentCache.cacheVersion.value

        var fallbackCalledPkg: String? = null
        val outcome = NotificationIntentCache.launchTargetWindow(
            context = dummyContext,
            session = oaSession,
            appHomeFallback = { _, pkg ->
                fallbackCalledPkg = pkg
                true
            }
        )

        assertEquals(WindowLaunchOutcome.FELL_BACK_TO_APP_HOME, outcome)
        assertEquals("com.alibaba.android.rimet", fallbackCalledPkg)
        assertFalse("Dead window entry must be evicted immediately", NotificationIntentCache.hasTargetWindowIntent(oaSession))
        assertTrue("cacheVersion must advance so UI hides the stale window button", NotificationIntentCache.cacheVersion.value > versionBefore)
    }

    private fun buildMessage(systemKey: String, packageName: String, postTime: Long): InboxMessage {
        return InboxMessage(
            systemKey = systemKey,
            packageName = packageName,
            appCategory = AppCategory.CHAT.code,
            postTime = postTime,
            title = "测试会话",
            content = "测试内容",
            messageType = 2,
            senderName = "成员甲"
        )
    }

    private fun buildSession(
        sessionId: String,
        packageName: String,
        messages: List<InboxMessage>
    ): InboxSession {
        return InboxSession(
            sessionId = sessionId,
            packageName = packageName,
            appDisplayName = "测试应用",
            appCategory = AppCategory.CHAT,
            latestPostTime = messages.last().postTime,
            messageType = 2,
            senderName = "成员甲",
            messages = messages
        )
    }
}
