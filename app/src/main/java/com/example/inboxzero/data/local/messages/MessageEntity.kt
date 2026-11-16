package com.example.inboxzero.data.local.messages

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.inboxzero.data.model.AppCategory

// ==========================================
// 逻辑分组组件 (供 @Embedded 编译期拍平使用，零 JOIN 损耗)
// ==========================================

data class SenderInfo(
    /**
     * 消息类型：
     * 1 = 单聊 (Private)
     * 2 = 群聊 (Group)
     * 3 = 系统/服务通知 (System)
     */
    val messageType: Int,
    val isMentioned: Boolean = false,
    val groupName: String? = null,
    val senderName: String,
    val senderId: String? = null
)

data class AiMetadata(
    /**
     * 评分与分析状态机：
     * 0 = 等待处理 (默认)
     * 1 = AI 分析成功
     * 2 = 文本过短 / 本地规则直通 / Baseline 模式免分析
     * 3 = 网络异常 / 降级本地评分
     */
    val aiProcessStatus: Int = 0,
    val urgencyScore: Int? = null,    // 最终综合生效总分 (0..100)，UI 渲染与排序唯一读取口径
    val aiScore: Int? = null,         // 纯 LLM 原始语义评分 (0..100)
    val ruleScore: Int? = null,       // 预留：本地规则加减分或直通评分
    val poissonScore: Int? = null,    // 预留：泊松过程突发到达率评分
    val aiSummary: String? = null,    // LLM 一句话精炼无焦虑摘要
    val smartRepliesRaw: String? = null // 以换行符分隔存储快捷回复短语
)

data class InteractionState(
    val isRead: Boolean = false,
    val isArchived: Boolean = false,
    val isStarred: Boolean = false,
    val isUserPromoted: Boolean = false,    // 用户是否手动点击“移出杂音舱”提权 (保留 aiScore 原始分以统计漏报纠偏率)
    val isReplied: Boolean = false,         // 用户是否通过卡片内联回复处理
    val readAt: Long? = null,               // 标记已读时间戳 (用于计算响应时延 readAt - postTime)
    val repliedAt: Long? = null,            // 内联快捷回复发送时间戳
    val archivedAt: Long? = null,           // 归档时间戳
    val isBaselineSnapshot: Boolean = false,// 消息入库瞬间是否处于 Baseline 对照组模式
    val thresholdSnapshot: Int = 40         // 消息入库瞬间的折叠阈值快照 (20 / 40 / 60)
)

// ==========================================
// 核心业务热宽表 (Hot Wide Table)
// 注：大体积原始抓包日志已物理剥离至独立冷表 [NotificationRawLogEntity]
// ==========================================

@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["dedupKey"], unique = true),                   // 1. O(log N) 硬件级防重入库锁
        Index(value = ["sessionId", "isArchived", "postTime"]),       // 2. 加速会话聚合、AI 上下文拉取与泊松时间窗查询
        Index(value = ["isArchived", "postTime"]),                    // 3. 加速首页看板活跃消息流实时监听
        Index(value = ["postTime"]),                                  // 4. 加速统计页近 7 天全量(含已归档)趋势聚合
        Index(value = ["aiProcessStatus"]),                           // 5. 加速重启后扫描未完成 AI 分析的消息
        Index(value = ["packageName", "messageType"])                 // 6. 加速按来源应用与拓扑类型检索
    ]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val dedupKey: String,             // 幂等去重指纹 (拦截通知栏重发导致的重复入库与重复调 AI)
    val sessionId: String,            // 会话聚合唯一标识 (包名|group|群名 或 包名|direct|发件人)
    val systemKey: String,            // 系统状态栏通知唯一凭证 (sbn.key)
    val packageName: String,
    val appCategory: Int = AppCategory.SERVICE.code, // 应用性质分类 (1=聊天, 2=办公, 3=社交, 4=服务)
    val postTime: Long,
    val title: String,
    val content: String,
    val attachmentType: Int = 0,

    @Embedded
    val senderInfo: SenderInfo,

    @Embedded
    val aiMetadata: AiMetadata = AiMetadata(),

    @Embedded
    val interactionState: InteractionState = InteractionState()
)
