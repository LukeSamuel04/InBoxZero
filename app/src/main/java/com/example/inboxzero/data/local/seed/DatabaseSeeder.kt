package com.example.inboxzero.data.local.seed

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.example.inboxzero.data.local.AppDatabase
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.repository.MessageRepository

/**
 * 开发与联调期数据库初始种子注入器 (Database Seeder)
 *
 * 生命周期策略：
 * 1. 仅在数据库首次创建（或版本升级重建后尚未播种）时，通过单次 Room 事务原子写入全状态测试样本；
 * 2. 日常杀后台重开绝不重复注入，确保用户在 UI 上的已读/归档/提权操作 100% 真实持久化；
 * 3. 用户在设置页主动点击“清空本地消息数据库”后保持真实空库状态（卸载重装或清除应用存储可再次触发自动注入）；
 * 4. 未来正式开展受试者实验 (User Study) 前，仅需将 [ENABLE_INITIAL_SEED] 置为 false 即可无侵入关闭。
 */
object DatabaseSeeder {

    /**
     * 开发期默认注入总开关（正式打包受试者纯净包时改为 false 即可）
     */
    const val ENABLE_INITIAL_SEED: Boolean = true

    private const val PREF_FILE = "inboxzero_seed_meta"
    private const val KEY_SEEDED_V3 = "has_seeded_initial_data_v3"

    fun resetSeedFlag(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SEEDED_V3, false)
            .apply()
    }

    suspend fun seedIfNeeded(context: Context, database: AppDatabase) {
        if (!ENABLE_INITIAL_SEED) return

        val prefs = context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SEEDED_V3, false)) {
            return
        }

        val messageDao = database.messageDao()
        val rawLogDao = database.rawLogDao()
        val seedEntries = buildSeedDataset(now = System.currentTimeMillis())

        database.withTransaction {
            seedEntries.forEach { seed ->
                val rowId = messageDao.insertMessage(seed.entity)
                if (rowId != -1L) {
                    rawLogDao.insertRawLog(
                        NotificationRawLogEntity(
                            messageId = rowId,
                            packageName = seed.entity.packageName,
                            postTime = seed.entity.postTime,
                            rawDataLog = seed.rawExtrasDump
                        )
                    )
                }
            }
        }

        prefs.edit().putBoolean(KEY_SEEDED_V3, true).apply()
        Log.i("InboxZero_Seeder", "🌱 数据库首次播种完成：已写入 ${seedEntries.size} 条全状态热表消息与冷库抓包记录")
    }

    private data class SeedRecord(
        val entity: MessageEntity,
        val rawExtrasDump: String
    )

    private fun buildSeedDataset(now: Long): List<SeedRecord> {
        val min = 60_000L

        return listOf(
            // =====================================================================
            // 1. 【AI 未分析 · 全新会话等待算分】(status = 0, urgencyScore = null)
            // 验证：莫兰迪呼吸青色卡片 + 右上角 "✦ ..." + @我角标 + 置顶不被折叠 + 回退展示原始文本
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_pending_prof",
                packageName = "com.tencent.mm",
                postTime = now - 1 * min,
                title = "导师 · 李教授",
                content = "@你 下午 3 点的 HCI 受试者眼动仪已经调试好了，记得把知情同意书打印带过来！",
                messageType = 1,
                isMentioned = true,
                senderName = "导师 · 李教授",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 0,
                    urgencyScore = null,
                    aiScore = null,
                    aiSummary = null
                )
            ),

            // =====================================================================
            // 2. 【AI 未分析 · 老会话刚追加新来信】(前 2 条已评 88 分，最新第 3 条 status = 0)
            // 验证：右上角进入 "✦ ..." 分析态，但卡片底色平滑继承前序 88 分高优绯红色，零跳变闪烁
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_wx_xiaowang_1",
                packageName = "com.tencent.mm",
                postTime = now - 6 * min,
                title = "小王 · 前端组",
                content = "在吗？统计页的折叠图表我刚拉下来看了一眼，巨丝滑！",
                messageType = 1,
                senderName = "小王 · 前端组",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 88,
                    aiScore = 88,
                    aiSummary = "询问统计页图表是否已合并主分支，并确认下午组会地点",
                    smartRepliesRaw = "已合并，下午准时见！\n合进去了，稍后同步你"
                )
            ),
            createSeedRecord(
                seedTag = "seed_wx_xiaowang_2",
                packageName = "com.tencent.mm",
                postTime = now - 4 * min,
                title = "小王 · 前端组",
                content = "这部分代码你已经 git commit 合进主分支了吗？",
                messageType = 1,
                senderName = "小王 · 前端组",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 88,
                    aiScore = 88,
                    aiSummary = "询问统计页图表是否已合并主分支，并确认下午组会地点",
                    smartRepliesRaw = "已合并，下午准时见！\n合进去了，稍后同步你"
                )
            ),
            createSeedRecord(
                seedTag = "seed_wx_xiaowang_3_pending",
                packageName = "com.tencent.mm",
                postTime = now - 30_000L,
                title = "小王 · 前端组",
                content = "刚收到通知，下午 3 点的组会临时改到 305 实验室了，你看到了吗？",
                messageType = 1,
                senderName = "小王 · 前端组",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 0,
                    urgencyScore = null,
                    aiScore = null,
                    aiSummary = null
                )
            ),

            // =====================================================================
            // 3. 【AI 已分析 · 高优绯红 · 群聊多成员聚合 + @我 + 图片附件】(84 分, WORK)
            // 验证：群聊按群名合并不同发言人、展开态带发言人前缀与 [图片] 标签、快捷回复胶囊展示
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_ding_group_1",
                packageName = "com.alibaba.android.rimet",
                postTime = now - 12 * min,
                title = "毕设冲刺研发群",
                content = "冷热双表分离的最新 ER 架构图我发群里了",
                attachmentType = 1,
                messageType = 2,
                groupName = "毕设冲刺研发群",
                senderName = "陈同学",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 84,
                    aiScore = 84,
                    aiSummary = "张学长与陈同学发来双表架构图，请你确认字段是否全部对齐",
                    smartRepliesRaw = "完全对齐，可以直接联调！\n收到，我马上核对一下"
                )
            ),
            createSeedRecord(
                seedTag = "seed_ding_group_2",
                packageName = "com.alibaba.android.rimet",
                postTime = now - 10 * min,
                title = "毕设冲刺研发群",
                content = "@你 看看 MessageEntity 的 32 个物理字段是不是都对齐了？下午要跑通数据流",
                messageType = 2,
                isMentioned = true,
                groupName = "毕设冲刺研发群",
                senderName = "张学长",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 84,
                    aiScore = 84,
                    aiSummary = "张学长与陈同学发来双表架构图，请你确认字段是否全部对齐",
                    smartRepliesRaw = "完全对齐，可以直接联调！\n收到，我马上核对一下"
                )
            ),

            // =====================================================================
            // 4. 【人工提权态 · AI 漏报被手动移出杂音舱】(aiScore = 19, urgencyScore = 75, SERVICE)
            // 验证：保留原始 aiScore=19 供实验统计漏报率，同时生效分 75 让“服务”类重要取件码留在焦点区
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_promoted_sf",
                packageName = "com.sf.activity",
                postTime = now - 18 * min,
                title = "顺丰速运 · 校园驿站",
                content = "【顺丰速运】您寄往实验室的生理传感器包裹已到达南区驿站，取件码 4-2-1086，请及时领取。",
                messageType = 3,
                senderName = "顺丰速运 · 校园驿站",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 75,
                    aiScore = 19,
                    aiSummary = "实验室传感器包裹已达南区驿站，取件码 4-2-1086"
                ),
                interactionState = InteractionState(
                    isUserPromoted = true
                )
            ),

            // =====================================================================
            // 5. 【AI 已分析 · 中等琥珀橙 · 办公学业】(54 分, WORK)
            // 验证：40分标准阈值下在焦点区，切换至 60分严格阈值时自动归入底部杂音收纳舱
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_canvas_ta",
                packageName = "com.instructure.candroid.canvas",
                postTime = now - 28 * min,
                title = "HCI 课程助教",
                content = "各位同学好，下周三上午将举行毕设中期检查，请于本周五 17:00 前在 Canvas 确认汇报顺序。",
                messageType = 1,
                senderName = "HCI 课程助教",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 54,
                    aiScore = 54,
                    aiSummary = "下周三中期检查顺序表已公示，请于周五前在线确认",
                    smartRepliesRaw = "已收到并确认，谢谢助教"
                )
            ),

            // =====================================================================
            // 6. 【AI 已分析 · 中等琥珀橙 · 社交私信】(46 分, SOCIAL)
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_xhs_design",
                packageName = "com.xingin.xhs",
                postTime = now - 35 * min,
                title = "北欧设计笔记",
                content = "博主你好！请问你那篇防焦虑 App 笔记里的莫兰迪鼠尾草绿 HEX 色号是多少呀？太好看了！",
                messageType = 1,
                senderName = "北欧设计笔记",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 46,
                    aiScore = 46,
                    aiSummary = "询问防焦虑 App 笔记中的莫兰迪鼠尾草绿 HEX 色号",
                    smartRepliesRaw = "色号是 #8FA89B 哦！\n谢谢喜欢，稍后发你全套色板"
                )
            ),

            // =====================================================================
            // 7. 【已读未归档 + 网络降级无摘要态】(status = 3, isRead = true, 语音附件)
            // 验证：已读半透明褪色下沉排序 + 无 AI 摘要时自动展示 "[语音] + 原始正文"
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_tg_read_degraded",
                packageName = "org.telegram.messenger",
                postTime = now - 50 * min,
                title = "Alex · 瑞典交换组",
                content = "Hey! 我刚发了一段关于瑞典语界面词典润色的语音，有空听一下~",
                attachmentType = 2,
                messageType = 1,
                senderName = "Alex · 瑞典交换组",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 3,
                    urgencyScore = 62,
                    aiScore = null,
                    aiSummary = null
                ),
                interactionState = InteractionState(
                    isRead = true,
                    readAt = now - 42 * min
                )
            ),

            // =====================================================================
            // 8. 【AI 已分析 · 中低鼠尾草绿 · 默认折叠进底部收纳舱】(24 分, CHAT 群聊)
            // 验证：标准阈值(40分)下自动收纳进底部杂音舱，调至宽松阈值(20分)时浮出并显示鼠尾草绿
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_wx_community_1",
                packageName = "com.tencent.mm",
                postTime = now - 65 * min,
                title = "A栋业主团购群",
                content = "今天的赣南脐橙特别甜，还差 3 份成团！",
                attachmentType = 1,
                messageType = 2,
                groupName = "A栋业主团购群",
                senderName = "团长小刘",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 24,
                    aiScore = 24,
                    aiSummary = "群友正在拼单团购赣南脐橙与傍晚散步自提通知",
                    smartRepliesRaw = "+1"
                )
            ),
            createSeedRecord(
                seedTag = "seed_wx_community_2",
                packageName = "com.tencent.mm",
                postTime = now - 60 * min,
                title = "A栋业主团购群",
                content = "给我留两箱，晚上散步过去拿",
                attachmentType = 2,
                messageType = 2,
                groupName = "A栋业主团购群",
                senderName = "302王阿姨",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 24,
                    aiScore = 24,
                    aiSummary = "群友正在拼单团购赣南脐橙与傍晚散步自提通知",
                    smartRepliesRaw = "+1"
                )
            ),

            // =====================================================================
            // 9. 【AI 已分析 · 纯噪音冷灰白 · 电商营销】(15 分, SERVICE, 系统服务类无回复框)
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_jd_promo",
                packageName = "com.jingdong.app.mall",
                postTime = now - 75 * min,
                title = "京东数码特惠",
                content = "您账户中的一张『满3000减300』显示器神券将于今晚 24 点失效，点击立即前往会场选购 >",
                messageType = 3,
                senderName = "京东数码特惠",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 15,
                    aiScore = 15,
                    aiSummary = "数码神券今晚 24 点即将过期提醒 · 满 3000 减 300"
                )
            ),

            // =====================================================================
            // 10. 【本地规则直通态 · 纯噪音冷灰白】(status = 2, 12 分, SOCIAL)
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_steam_sale",
                packageName = "com.valvesoftware.android.steam.community",
                postTime = now - 95 * min,
                title = "Steam 愿望单",
                content = "您愿望单中的《Dave the Diver》现已开启 30% 折扣特惠！",
                messageType = 3,
                senderName = "Steam 愿望单",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 2,
                    urgencyScore = 12,
                    aiScore = null,
                    ruleScore = 12,
                    aiSummary = "愿望单独立游戏开启周末折扣特惠"
                )
            ),

            // =====================================================================
            // 11. 【已归档历史数据】(isArchived = true, isReplied = true)
            // 验证：首页活跃看板严格过滤已归档记录，但可在 Database Inspector 与未来统计页查到
            // =====================================================================
            createSeedRecord(
                seedTag = "seed_slack_archived",
                packageName = "com.Slack",
                postTime = now - 140 * min,
                title = "Lab Ops Bot",
                content = "本周五服务器例行维护窗口确认：凌晨 02:00 - 04:00。",
                messageType = 1,
                senderName = "Lab Ops Bot",
                aiMetadata = AiMetadata(
                    aiProcessStatus = 1,
                    urgencyScore = 48,
                    aiScore = 48,
                    aiSummary = "周五凌晨服务器例行维护时间确认"
                ),
                interactionState = InteractionState(
                    isRead = true,
                    isArchived = true,
                    isReplied = true,
                    readAt = now - 135 * min,
                    repliedAt = now - 134 * min,
                    archivedAt = now - 134 * min
                )
            )
        )
    }

    private fun createSeedRecord(
        seedTag: String,
        packageName: String,
        postTime: Long,
        title: String,
        content: String,
        attachmentType: Int = 0,
        messageType: Int = 1,
        isMentioned: Boolean = false,
        groupName: String? = null,
        senderName: String,
        aiMetadata: AiMetadata,
        interactionState: InteractionState = InteractionState()
    ): SeedRecord {
        val appCategory = AppCategory.fromPackageName(packageName).code
        val tempModel = InboxMessage(
            systemKey = "0|$packageName|$seedTag",
            packageName = packageName,
            appCategory = appCategory,
            postTime = postTime,
            title = title,
            content = content,
            attachmentType = attachmentType,
            messageType = messageType,
            isMentioned = isMentioned,
            groupName = groupName,
            senderName = senderName
        )
        val sessionId = MessageRepository.computeSessionId(tempModel)
        val dedupKey = "seed|$seedTag"

        val entity = MessageEntity(
            dedupKey = dedupKey,
            sessionId = sessionId,
            systemKey = tempModel.systemKey,
            packageName = packageName,
            appCategory = appCategory,
            postTime = postTime,
            title = title,
            content = content,
            attachmentType = attachmentType,
            senderInfo = SenderInfo(
                messageType = messageType,
                isMentioned = isMentioned,
                groupName = groupName,
                senderName = senderName
            ),
            aiMetadata = aiMetadata,
            interactionState = interactionState
        )

        val rawDump = buildString {
            append("--- [$packageName 原始包裹 (Seed)] ---\n")
            append("android.title -> $title\n")
            append("android.text -> $content\n")
            if (groupName != null) {
                append("android.conversationTitle -> $groupName\n")
                append("android.isGroupConversation -> true\n")
            }
            append("seed.tag -> $seedTag\n")
        }

        return SeedRecord(entity = entity, rawExtrasDump = rawDump)
    }
}
