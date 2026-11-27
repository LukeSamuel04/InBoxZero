package com.example.inboxzero.ui.screens.archive

import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveVaultViewModelTest {

    private fun buildSession(
        sessionId: String,
        packageName: String,
        appDisplayName: String,
        appCategory: AppCategory,
        senderName: String,
        groupName: String? = null,
        messageType: Int = if (groupName != null) 2 else 1,
        content: String,
        aiSummary: String? = null,
        extractedCode: String? = null,
        postTime: Long,
        archivedAt: Long?
    ): InboxSession {
        return InboxSession(
            sessionId = sessionId,
            packageName = packageName,
            appDisplayName = appDisplayName,
            appCategory = appCategory,
            latestPostTime = postTime,
            latestArchivedAt = archivedAt,
            messageType = messageType,
            groupName = groupName,
            senderName = senderName,
            urgencyScore = 50,
            aiSummary = aiSummary,
            extractedCode = extractedCode,
            isRead = true,
            unreadCount = 0,
            messages = listOf(
                InboxMessage(
                    id = 1L,
                    systemKey = "key_$sessionId",
                    packageName = packageName,
                    appCategory = appCategory.code,
                    postTime = postTime,
                    title = groupName ?: senderName,
                    content = content,
                    messageType = messageType,
                    groupName = groupName,
                    senderName = senderName
                )
            )
        )
    }

    @Test
    fun `sort by archived time places freshly archived older notification at top`() {
        val olderMsgJustCleared = buildSession(
            sessionId = "sf_express",
            packageName = "com.sf.activity",
            appDisplayName = "顺丰速运",
            appCategory = AppCategory.SERVICE,
            senderName = "顺丰速运·校园驿站",
            content = "包裹已到南区2号柜，凭码 B1-4-2095 取件",
            extractedCode = "B1-4-2095",
            postTime = 1_000_000L,      // 较早收到
            archivedAt = 9_000_000L     // 刚刚误清归档
        )
        val newerMsgArchivedEarlier = buildSession(
            sessionId = "prof_li",
            packageName = "com.tencent.mm",
            appDisplayName = "微信",
            appCategory = AppCategory.CHAT,
            senderName = "导师·李教授",
            content = "收到，明天见",
            postTime = 5_000_000L,      // 较晚收到
            archivedAt = 6_000_000L     // 更早之前归档
        )

        val byArchived = ArchiveVaultViewModel.filterAndSortArchivedSessions(
            sessions = listOf(newerMsgArchivedEarlier, olderMsgJustCleared),
            sortMode = ArchiveSortMode.BY_ARCHIVED_TIME,
            searchQuery = "",
            selectedCategoryTab = 0
        )
        assertEquals(listOf("sf_express", "prof_li"), byArchived.map { it.sessionId })

        val byReceived = ArchiveVaultViewModel.filterAndSortArchivedSessions(
            sessions = listOf(newerMsgArchivedEarlier, olderMsgJustCleared),
            sortMode = ArchiveSortMode.BY_RECEIVED_TIME,
            searchQuery = "",
            selectedCategoryTab = 0
        )
        assertEquals(listOf("prof_li", "sf_express"), byReceived.map { it.sessionId })
    }

    @Test
    fun `multi-token search matches across app name, group, summary, content and extracted code`() {
        val sfParcel = buildSession(
            sessionId = "sf_express",
            packageName = "com.sf.activity",
            appDisplayName = "顺丰速运",
            appCategory = AppCategory.SERVICE,
            senderName = "顺丰速运",
            content = "南区快递柜待取",
            aiSummary = "顺丰包裹已达南区柜",
            extractedCode = "B1-4-2095",
            postTime = 2_000L,
            archivedAt = 3_000L
        )
        val labGroup = buildSession(
            sessionId = "lab_ops",
            packageName = "com.alibaba.android.rimet",
            appDisplayName = "钉钉",
            appCategory = AppCategory.WORK,
            senderName = "张同学",
            groupName = "HCI 实验室运维群",
            content = "容器已重启恢复正常",
            aiSummary = "运维群通报容器恢复",
            postTime = 4_000L,
            archivedAt = 5_000L
        )
        val promoAd = buildSession(
            sessionId = "taobao_ad",
            packageName = "com.taobao.taobao",
            appDisplayName = "淘宝",
            appCategory = AppCategory.SERVICE,
            senderName = "淘宝百亿补贴",
            content = "限时神券满300减50",
            postTime = 6_000L,
            archivedAt = 7_000L
        )

        val all = listOf(sfParcel, labGroup, promoAd)

        // 搜索应用名 + 取件码片段（大小写不敏感）
        val codeHit = ArchiveVaultViewModel.filterAndSortArchivedSessions(
            sessions = all,
            sortMode = ArchiveSortMode.BY_ARCHIVED_TIME,
            searchQuery = "顺丰 b1-4",
            selectedCategoryTab = 0
        )
        assertEquals(listOf("sf_express"), codeHit.map { it.sessionId })

        // 按办公分类 Tab=2 过滤
        val workOnly = ArchiveVaultViewModel.filterAndSortArchivedSessions(
            sessions = all,
            sortMode = ArchiveSortMode.BY_ARCHIVED_TIME,
            searchQuery = "",
            selectedCategoryTab = AppCategory.WORK.tabIndex
        )
        assertEquals(listOf("lab_ops"), workOnly.map { it.sessionId })

        // 无匹配关键词返回空列表
        val emptyHit = ArchiveVaultViewModel.filterAndSortArchivedSessions(
            sessions = all,
            sortMode = ArchiveSortMode.BY_ARCHIVED_TIME,
            searchQuery = "不存在的关键词",
            selectedCategoryTab = 0
        )
        assertTrue(emptyHit.isEmpty())
    }
}
