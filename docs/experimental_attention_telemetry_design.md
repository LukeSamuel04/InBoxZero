# InBoxZero 实验注意力与消息处理耗时遥测设计规范：理论依据、物理证据、存储架构与统计分析方案

> **文档定位**：本文档面向学术论文（硕士学位论文及 ACM DIS / CHI / IMWUT 投稿）的 **Methodology（研究方法）** 与 **System Instrumentation（系统遥测实现）** 章节，完整阐述 InBoxZero 在 15 天三阶段被试内消融实验（`A: 原生系统基线` vs `B: 仅跨应用会话聚合` vs `C: 聚合 + AI 语义分级/冷静摘要/杂音折叠`）中的用户注意力与时间特征采集体系。
>
> **工程开发与防污染实现蓝图**：开发采集代码前请务必同步读取 [telemetry_anti_pollution_and_implementation_spec.md](./telemetry_anti_pollution_and_implementation_spec.md)（包含 7 大不可逆采集污染防线、模式 C 状态栏垃圾通知自动消除防自激契约、8 文件脱敏导出表结构及 vivo 真机逐秒对账清单）。

---

## 1. 研究背景与方法论张力：研究者与指导教授的顾虑及科学调和

在移动通知管理系统的野外实证评估（In-the-Wild Field Evaluation）中，如何定量衡量系统对用户**审阅效率（Triage Efficiency）**与**注意力保护（Attention Protection）**的真实贡献，存在一对经典的方法论张力：

### 1.1 指导教授的核心顾虑：构念效度危机（Threat to Construct Validity）
当我们尝试追踪用户从通知跳入外部应用（尤其是微信 `com.tencent.mm` 等多功能超级应用 Super-Apps）后的停留时长，以此判断用户是“高效处理了正事”还是“分心去刷了短视频/朋友圈”时，面临严格的**认识论与隐私边界**：
- 出于 Android 沙盒隔离与科研伦理（IRB / GDPR），我们**绝不能**使用无障碍服务（`AccessibilityService`）去读取或截屏用户在微信内部的画面与文字；
- 在缺乏应用内画面证据的前提下，一位受试者在跳入微信后停留了 **180 秒**，既可能是**与导师或同学进行高价值的学术讨论（高效深度沟通）**，也可能是**用 5 秒回复“收到”后顺手刷了 175 秒朋友圈或视频号（被动分心沉迷）**；
- 若在代码中硬编码主观阈值（例如武断设定 `停留 > 60s = 分心`），在论文审稿时必然因**构念效度不足（Lack of Construct Validity）与主观意图臆测**遭到审稿人质疑。

### 1.2 仅退回测量“每日总屏幕使用时间”的风险：统计检验力不足（Low Statistical Power）
若因上述顾虑而完全放弃细粒度行为采集、仅依赖手机系统的“每日总屏幕使用时间（Daily Total Screen Time）”单一指标，同样面临极高的学术风险：
- **高方差背景噪声淹没干预效应**：大学生某天观看一部 120 分钟的网课/电影，或开启 60 分钟地图导航，所产生的长时亮屏噪声会轻易掩盖通知管理系统每天为用户节省的 15～25 分钟碎片化审阅与打断恢复时间，极易导致显著性检验出现假阴性（Type II Error, $p > 0.05$）；
- **丢失因果作用机制（Mechanism Black-Box）**：即便总屏幕时间下降，单一宏观指标也无法解释时间究竟省在哪里——是因为**减少了被动解锁打断频次**？还是因为**在看板内凭 AI 摘要完成了“原位消化（In-Place Triage）”而无需打开源应用**？抑或是**阻断了处理通知后顺手切去刷抖音/小红书的“跨应用打断链”**？

### 1.3 科学调和范式：零意图猜测的多尺度物理客观原语（Zero-Guesswork Objective Primitives）
为同时满足指导教授对**证据严谨性（不靠猜）**的要求与深层机制研究的**数据丰富度**需求，本方案确立两条核心准则：

1. **采集层零主观定性（No Intent Guessing in Instrumentation）**：
   系统绝不在代码或数据库中给任何单次停留贴上“分心”或“高效”的主观标签，仅记录 **100% 具有物理事件证据的毫秒级时长、交互动作计数与前台包名状态转移序列**。
2. **用“跨应用确定性转移”与“分布形态”替代“单应用内猜测”**：
   - 虽然我们无法观测微信内部的页面切换，但借助 Android 官方 `UsageStatsManager` 的前台生命周期事件流，我们可以 **100% 确定性地观测跨应用转移**：用户在点击 InBoxZero 的「打开对应窗口」进入微信/钉钉处理完后，是**直接锁屏息屏 / 切回 InBoxZero 继续批处理（确定性闭环止损）**，还是**在同一亮屏周期内紧接着打开了抖音、快手、B站、小红书或手游（确定性跨应用娱乐溢出 Cross-App Spillover）**；
   - 对于超级应用内部的停留时长，不设武断及格线，而是在后续统计分析中直接对比 `B` 与 `C` 两种实验条件下的**经验累积分布函数（ECDF）、中位数（Median）与 90 分位长尾厚度（$P_{90}$ Long-Tail Weight）**。

---

## 2. 理论基础与权威人机交互文献支撑矩阵

本特征采集方案的每一个维度均严格锚定人机交互（ACM CHI / IMWUT / UbiComp）领域的经典理论与实证文献：

| 核心文献与出处 | 核心理论构念（Theoretical Construct） | 核心实证发现与对本方案的指导意义 | 对应本系统的客观采集特征 |
| :--- | :--- | :--- | :--- |
| **Pirolli & Card (1999)**<br/>*Information Foraging*, Psychological Review | **信息觅食理论与信息气味**<br/>(Information Scent) | 用户依靠界面表层的“信息气味”评估点开详情的收益成本比。高质量表层线索可支持用户直接做出取舍，免除深层下钻成本。 | `collapsedGlanceMs`（外层扫视耗时）、`expandedReadMs`（展开细读耗时）、`expandCount`、**原位闭环消化率（In-Place Resolution Rate）** |
| **Oulasvirta et al. (2012)**<br/>*Habits make smartphone use more pervasive*, PUC | **习惯性快查与微会话**<br/>(Checking Habits & Micro-Sessions) | 智能手机使用的普遍性主要由高频、短暂（通常 `< 30~60s`）的“快查习惯”驱动，且短快查极易演化为长耗时沉迷的入口。 | `dailyUnlockCount`（每日解锁亮屏次数）、`microSessionUnder60sCount`（`< 60s` 碎片化微会话数）、相邻亮屏间的**连续专注无打断时长** |
| **Sahami Shirazi et al. (2014)**<br/>*Large-scale assessment of mobile notifications*, **ACM CHI '14** | **通知分拣延迟与应用类别差异**<br/>(Notification Triage & Latency) | 基于近 2 亿条真实通知证明：用户对即时通讯与营销系统推送的响应延迟与厌烦度差异悬殊，通知评估必须按应用语义类别分层。 | `arrivalToReadLatencyMs`（到达至审阅延迟）、按类别拆分的看板审阅耗时与全机**五类应用前台屏幕时长** |
| **Pielot et al. (2014)**<br/>*An in-situ study of mobile phone notifications*, **MobileHCI '14** | **通知触发型被动打断**<br/>(Notification-Initiated Sessions) | 高频通知显著提升用户的被动查看压力与精神过载；区分“通知到达后立即引发的被动解锁”与“用户主动使用”至关重要。 | `notifTriggeredUnlockCount`（通知到达后 **60 秒内**触发的亮屏解锁次数） vs 自发主动解锁次数 |
| **Mark et al. (2015 / 2016)**<br/>*Focused, Aroused, but so Distracted* / *Email Batching*, **ACM CHI '15 & '16** | **注意力碎片化与跨任务打断链**<br/>(Chain of Distractions & Resumption Lag) | 外部打断极少孤立结束：一旦脱离原专注任务，用户往往在回归工作前发生一连串**自我打断链（Chain of task-unrelated switches）**。 | `postJumpOutcome`（跳出结局四分类）、`chainAppCount`（同次亮屏后续切换应用数）、`entertainmentSpilloverMs`（跳出后滑向纯娱乐应用溢出时长） |
| **Lukoff et al. (2018)**<br/>*What Makes Smartphone Use Meaningful or Meaningless?*, **PACM IMWUT '18** | **有意义沟通 vs 被动消磨 & 超级应用模糊性**<br/>(Super-App Ambiguity) | **直接支撑教授的顾虑**：超级应用（如微信）混杂了高自主性的社交沟通与低自主性的信息流消磨，不能将单应用总时长简单等同于“无意义分心”，而应区分触发入口与纯被动娱乐流应用。 | 不对微信停留贴主观分心标签；客观记录 `targetAppDwellMs` 完整分布，并单独剥离**纯短视频/游戏类（抖音/B站/手游）**的跨应用溢出时长 |
| **Fitz et al. (2019)**<br/>*Batching smartphone notifications can improve well-being*, CHB | **批量集中分拣吞吐率与错失焦虑权衡**<br/>(Bundled Triage & FoMO Trade-off) | 完全屏蔽通知会加剧错失焦虑（FoMO），而结构化集中批处理（Batching）既能保持掌控感，又能显著减少日常打断频次。 | `InboxVisitEpisode`（看板单次访问时长、单次消化会话吞吐率 `sessionsTriagedPerVisit`、`vaultBatchClearedCount` 收纳舱一键清杂音次数） |

---

## 3. 特征捕获的物理证据与边界审计（什么能 100% 实锤，什么绝不猜测）

为了在论文方法论章节向审稿人证明数据的绝对客观性，下表严格界定了系统每一项特征背后的 **Android 底层物理传感器/事件证据** 与 **严禁越界的推断禁区**：

| 观测场景 | Android 底层物理证据来源（100% 确定性事实） | 本系统记录的客观指标 | 严禁越界的臆测禁区（绝不在代码中硬编码） |
| :--- | :--- | :--- | :--- |
| **看板外层扫视 vs 展开细读** | Compose `LazyListLayoutInfo.visibleItemsInfo` 真实视口几何坐标 + 卡片 `expandedCardKey` 状态机 + 根视图 `PointerEventPass.Initial` 触控脉冲（30s 无触控自动冻结） | `collapsedGlanceMs`（外层扫视毫秒数）、`expandedReadMs`（展开原文阅读毫秒数）、`expandCount` | 不把手机亮屏放在桌上发呆的时长算作阅读耗时（超过 `30,000 ms` 无触控自动截断） |
| **看板原位闭环消化 vs 跳出源应用** | 用户显式点击卡片按钮触发 `NotificationIntentCache.launchTargetWindow()` / `launchAppHome()` / 剪贴板复制 / 左划归档 / 一键清空收纳舱 | `openWindowCount`、`openAppCount`、`copyCodeCount`、`archiveMethod`（单卡左划 vs 收纳舱批量清理） | 不猜测用户“心里觉得重不重要”，只客观记录“是否在未打开源 App 的情况下完成了已读/提码/归档闭环” |
| **跳入源应用后的前台停留** | 点击跳转瞬间打下锚点 $(t_{\text{jump}}, P_{\text{target}})$；匹配系统 `UsageStatsManager.queryEvents()` 中 $P_{\text{target}}$ 的 `ACTIVITY_RESUMED` 至 `ACTIVITY_PAUSED` / `SCREEN_NON_INTERACTIVE` 精确毫秒差 | `targetAppDwellMs`（目标源应用真实前台停留毫秒数） | **绝不设定主观阈值把微信停留久判定为“刷朋友圈分心”**；保留原始连续毫秒值供后续分布（ECDF）分析 |
| **处理通知后的跨应用链式漂移** | 从 $t_{\text{jump}}$ 到下一次 `SCREEN_NON_INTERACTIVE`（息屏锁屏）之间，`UsageEvents` 产出的完整前台包名状态转移有向链 $P_{\text{target}} \to P_2 \to \dots \to P_k$ | `postJumpOutcome`（直接回看板 / 直接锁屏 / 切其他工具 / 漂移至纯娱乐流）、`chainAppCount`、`entertainmentSpilloverMs` | 仅当 $P_i$ 明确命中**纯短视频/流媒体/游戏确定性包名集合**（如抖音、快手、B站、手游）时才计入娱乐溢出时长 |
| **全机日度屏幕时间与阶段 A 回溯** | Android 系统级服务 `UsageStatsManager` 维护的过去 7 天 `UsageEvents` 与 `INTERVAL_DAILY` 聚合账本（即使用户从未点开手机自带“屏幕时间”界面，系统内核仍默认记录） | 过去 5～7 天（阶段 A）及实验期 10 天（阶段 B/C）统一口径的每日分品类屏幕时长、解锁次数、微会话数、连续离线专注块时长 | 不采集任何应用内的文本、URL 或个人隐私小众包名；导出时统一映射为五大功能类别 + 单向 HMAC 令牌 |

---

## 4. 三层时间与注意力特征采集详细设计方案

系统采用 **微观（Micro）— 中观（Meso）— 宏观（Macro）** 三层嵌套遥测架构，在后台 **零轮询耗电** 的前提下完整还原通知从“到达手机”到“注意力恢复”的全生命周期：

```mermaid
flowchart TD
    subgraph L1["Layer 1: 微观单会话审阅层 (InBoxZero 看板内部视口遥测)"]
        A1["通知到达 postTime — 记录模式快照 isBaselineSnapshot (B/C)"] --> A2["列表外层可见扫视 collapsedGlanceMs (30s 防呆截断)"]
        A2 --> A3{"用户交互深度"}
        A3 -->|"直接左划归档 / 一键清杂音 / 复制验证码"| A4["原位闭环消化 (In-Place Resolution: jumpOutCount == 0)"]
        A3 -->|"点击展开卡片细读原文"| A5["展开态独占计时 expandedReadMs + expandCount"]
        A5 -->|"读完归档或收起"| A4
        A5 -->|"点击 打开对应窗口 / 打开对应应用"| A6["记录跳转锚点 (t_jump, targetPackage, sessionToken)"]
    end

    subgraph L2["Layer 2: 中观访问批次与跳出回流链 (看板会话 + UsageEvents 关联)"]
        A6 --> B1["系统 UsageEvents 追踪同次亮屏状态链 [t_jump ... t_end]"]
        B1 --> B2["计算目标应用前台停留 targetAppFirstStayMs / targetAppTotalStayMs"]
        B2 --> B3{"客观跳出结局四分类 postJumpOutcome"}
        B3 -->|"下一站即回 InBoxZero"| O1["1. RETURNED_TO_INBOX (批处理专注闭环)"]
        B3 -->|"在目标应用直接息屏"| O2["2. LOCKED_SCREEN_DIRECTLY (即办即走，零衍生漂移)"]
        B3 -->|"切向其他通讯/办公/工具"| O3["3. SWITCHED_OTHER_UTILITY (记录后续应用链长 chainAppCount)"]
        B3 -->|"同次亮屏切入抖音/B站/小红书/游戏"| O4["4. DRIFTED_TO_ENTERTAINMENT (记录娱乐溢出 entertainmentSpilloverMs)"]
    end

    subgraph L3["Layer 3: 宏观全机日度注意力层 (UsageStatsManager 增量持久化)"]
        C1["Day 1 授权瞬间自动回溯抓取前 5~7 天 (阶段 A 基线)"] --> C2["本地 Room 日度增量同步 (突破 UsageEvents 7 天滚动上限)"]
        C2 --> C3["输出全程 15 天统一口径日度指标 (分品类时长 / 解锁数 / 被动打断数 / 连续专注块)"]
    end

    L1 --> L2
    L2 --> L3
```

---

### 4.1 Layer 1：微观单会话审阅与原位闭环层（扩展 `02_messages_anonymized.csv`）

针对每一个聚合通知会话 $S$，在单代表行（该会话最新消息行，保证按天/按类求和时 **1:1 零重复乘算**）精确维护以下微观时间与动作特征：

1. **双态看板耗时分离（Glance vs. Deep Read Split）**：
   - **`collapsedGlanceMs`**：当没有卡片处于展开态时，看板每经过一个活跃采样时间片 $\Delta t$（满足 `当前位于看板 Tab && Activity 处于 RESUMED && 距上次触控 <= 30,000 ms`），读取 `LazyColumn` 当前真实可见的会话卡片集合 $V$，向每张可见卡片均匀分配 $\Delta t / |V|$ 毫秒。滑动过程中仅在内存字典 `HashMap<String, Long>` 中累加，**零 SQLite 写入阻塞**，仅在切页、退后台、触发动作或静置检查点时通过单事务 `@Transaction` 批量落盘。
   - **`expandedReadMs`**：当用户点击展开某张卡片 $S^*$ 查看内部消息上下文时，活跃时间片 $\Delta t$ **`100%` 归入 $S^*$ 的 `expandedReadMs`**。
   - **总审阅耗时恒等式**：`viewDurationMs = collapsedGlanceMs + expandedReadMs`。
   - **`expandCount`**：会话卡片被手动点击展开的累计次数。
2. **到达响应延迟（Triage Response Latency）**：
   - **`arrivalToReadLatencyMs`**：定义为 $\max(0,\; \text{readAt} - \text{postTime})$。用于检验模式 `C`（AI 紧急度提权置顶 + 低优折叠）是否显著**缩短了高紧急度重要消息的发现延迟**，同时**延长/延后了低优营销杂音的查看间隔**（证明用户不再被垃圾推送即时打断）。
3. **确定性处置终点动作（Deterministic Resolution Actions）**：
   - **`openWindowCount`**：点击「打开对应窗口」（通过通知 `PendingIntent` 直达具体聊天窗/详情页）的次数；
   - **`openAppCount`**：点击「打开对应应用」（启动源应用主界面）的次数；
   - **`firstJumpOutAt`**：首次从该会话跳出至外部源应用的毫秒时间戳；
   - **`copyCodeCount`**：在卡片上点击「复制验证码 / 取件码」胶囊的次数；
   - **`archiveMethod`**：归档消除方式枚举编码：
     - `0 = NONE`（尚未归档）
     - `1 = MANUAL_SWIPE`（单张卡片左划手动归档）
     - `2 = VAULT_BATCH_CLEAR`（底部「低优与广告收纳舱」点击「一键清空杂音」批量归档）
     - `3 = EXPIRED_AUTH_CLEAR`（过期短效验证码折叠栏一键清理）
4. **原位闭环消化率（In-Place Resolution Rate）精确数学定义**：
   设某实验阶段内已得到用户处置（`isRead == true || isArchived == true`）的会话集合为 $\mathcal{H}$，则原位闭环消化率定义为：
   $$\text{InPlaceRate} = \frac{\big|\{S \in \mathcal{H} \;\mid\; \text{openWindowCount}(S) + \text{openAppCount}(S) = 0\}\big|}{|\mathcal{H}|}$$
   同时结合字符长度特征计算**信息压缩比** $\text{CompressionRatio}(S) = \frac{\text{summaryCharCount}(S)}{\sum_{m \in S} \text{contentCharCount}(m)}$，直接量化 AI 摘要对阅读负荷的物理压缩率。

---

### 4.2 Layer 2：中观看板访问批次与跳出回流/溢出链层（新增 `04_visits_and_jumps_anonymized.csv`）

#### A. 看板批处理访问批次（InboxZero Visit Episode）
每次用户将 InBoxZero 切至前台（`ON_RESUME`）至离开前台（`ON_PAUSE`）计为一次看板访问批次 $V_i$：
- 记录字段：`visitId`、`openedAt`、`closedAt`、`visitDurationMs`、`experimentMode`（`B_AGGREGATION_ONLY` vs `C_AI_ENABLED`）、`unreadSessionsAtOpen`（打开瞬间待办未读会话数）、`sessionsExpandedCount`、`sessionsReadInPlaceCount`、`sessionsManualArchivedCount`、`sessionsVaultBatchClearedCount`、`jumpOutCount`。
- **批处理吞吐效率（Batch Triage Throughput）**：
  $$\text{Throughput}(V_i) = \frac{\text{sessionsHandled}(V_i)}{\max(1.0,\; \text{visitDurationMs}(V_i) / 1000.0)} \times 60 \quad (\text{单位：会话数 / 分钟})$$

#### B. 跳出至源应用后的客观轨迹重构算法（Post-Jump Trajectory Reconstruction）
当用户在时刻 $t_{\text{jump}}$ 从会话 `sessionToken` 点击跳转至目标包名 $P_{\text{target}}$ 时，系统写入一条待关联跳转锚点；在后台同步或导出数据时，调用 `UsageStatsManager.queryEvents(t_jump - 2s, min(t_jump + 2h, now))` 重构该次亮屏周期内的真实前台应用转移序列：

1. **提取单次亮屏边界 $t_{\text{end}}$**：
   从 $t_{\text{jump}}$ 向后扫描系统 `UsageEvents`，遇到首个满足以下任一终止条件的事件即闭合本次跳转追踪窗口 $[t_{\text{jump}}, t_{\text{end}}]$：
   - 系统息屏/锁屏事件：`Event.SCREEN_NON_INTERACTIVE`（用户处理完毕锁屏放下手机）；
   - 重新回到 `com.example.inboxzero` 的 `Event.ACTIVITY_RESUMED`（用户处理完毕切回 InBoxZero 看板）；
   - 超时保护上限：`t_jump + 7,200,000 ms`（连续亮屏满 2 小时强制闭合）。
2. **过滤桌面与瞬态系统浮层噪声**：
   剔除前台停留 `< 800 ms` 的系统桌面启动器（Launcher，如 `com.bbk.launcher2`、`com.hihonor.android.launcher`、`com.miui.home`）及权限弹窗瞬态过渡帧，得到干净的有向应用驻留序列：
   $$\mathcal{T} = \big[(P_1, d_1),\; (P_2, d_2),\; \dots,\; (P_k, d_k)\big], \quad \text{其中 } P_1 = P_{\text{target}}$$
3. **计算零猜测客观输出特征**：
   - **`targetAppFirstStayMs`** $= d_1$（跳入目标应用后首次连续停留毫秒数）；
   - **`targetAppTotalStayMs`** $= \sum_{j:\, P_j = P_{\text{target}}} d_j$（本次亮屏周期内在目标应用累计停留毫秒数）；
   - **`subsequentDistinctAppsCount`** $= |\{P_j \mid j \ge 2,\; P_j \neq P_{\text{target}}\}|$（离开目标应用后在同一亮屏周期内额外打开的其他应用个数）；
   - **`entertainmentSpilloverMs`** $= \sum_{j \ge 2:\, \text{Category}(P_j) \in \mathcal{E}} d_j$，其中 $\mathcal{E}$ 为预定义的**纯娱乐短视频/流媒体/游戏应用集合**（如抖音、快手、哔哩哔哩、小红书、微博、爱优腾芒、王者荣耀、和平精英等——注意：**微信/QQ 等混合通讯工具绝不归入 $\mathcal{E}$**，彻底杜绝误判！）；
   - **`postJumpOutcome`（跳出结局客观四分类）**：
     - `RETURNED_TO_INBOX`：$k = 1$ 且终止事件为重新回到 InBoxZero；
     - `LOCKED_SCREEN_DIRECTLY`：所有有效驻留均仅限于 $P_{\text{target}}$ 且终止事件为 `SCREEN_NON_INTERACTIVE`；
     - `DRIFTED_TO_ENTERTAINMENT`：离开 $P_{\text{target}}$ 后存在至少一个应用命中纯娱乐流集合 $\mathcal{E}$ 且驻留 $\ge 5,000\text{ ms}$；
     - `SWITCHED_OTHER_UTILITY`：离开 $P_{\text{target}}$ 后切换了其他非娱乐类工具/办公/浏览器应用。

---

### 4.3 Layer 3：宏观全机日度屏幕使用时间与注意力碎片化层（新增 `05_daily_system_attention.csv`）

#### A. 授权即自动回溯阶段 A（前 5～7 天原生基线统一时钟口径）
Android 系统内核的 `UsageStatsService` 默认始终在 `/data/system/usagestats` 中维护近 7～14 天的应用前台事件与日度统计（**即便用户此前从未点开过手机设置里的“屏幕使用时间/健康使用手机”页面，底层数据依然存在**）：
- 受试者在入组首日安装 InBoxZero 并在「设置 → 服务与权限」中点亮第 4 项 **「屏幕使用时间统计 (`PACKAGE_USAGE_STATS`)」** 的瞬间，系统立即执行首次历史回溯同步，将**入组前 5～7 个完整自然日（阶段 A：无 InBoxZero 原生系统基线）**的全机数据按完全一致的算法固化存入本地数据库；
- 配合受试者入组时提交的系统「屏幕使用时间」截图进行**双源交叉核验（Cross-Validation）**，确保阶段 `A`、`B`、`C` 全程 15 天的客观测量口径 100% 统一。

#### B. 零 AI 开销 · 直接导出原始 `packageName` 与微信子模块明细（零端上硬分类信息损失）
应用在手机端**绝不调用任何大模型（0 Token）去判断应用类别**，也不提前粗暴合并成几个固定大类：
- 直接读取并导出每日各应用的原始 `packageName`（如 `com.tencent.mm`、`com.ss.android.ugc.aweme`、`com.xingin.xhs`）、应用显示名 `appDisplayName` 及 Android 系统原生 `ApplicationInfo.category` 标签，将聚类自由度 100% 留给实验结束后的 Python / R 分析脚本；
- **利用系统 `UsageEvents.Event.getClassName()` 物理剥离超级应用（微信）内部子模块**：
  Android 系统在每次页面前台切换（`ACTIVITY_RESUMED` / `ACTIVITY_PAUSED`）时会自动记录静态编译的 `Activity` 类名（不含任何聊天对象姓名或文本隐私）。由于微信采用多 Activity 架构，系统无需猜测即可 100% 物理剥离各子模块停留时长：
  - **聊天主界面**：`com.tencent.mm.ui.LauncherUI` / `com.tencent.mm.ui.chatting.ChattingUI`
  - **微信视频号（刷短视频 / 直播）**：`com.tencent.mm.plugin.finder.*`（如发现页进入视频号主页 `FinderHomeAffinityUI`）
  - **微信朋友圈（刷动态流）**：`com.tencent.mm.plugin.sns.ui.ImproveSnsTimelineUI` / `SnsTimeLineUI`
  - **微信小程序 / 小游戏**：`com.tencent.mm.plugin.appbrand.ui.AppBrandUI*`
  - **微信公众号文章 / 网页**：`com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI`

---

### 4.4 本方案可确定性捕获的 8 类纯行为「注意力反模式」矩阵（100% 零内容依赖、零 AI 评分循环依赖）

遵循**“严格保密通知正文内容”**与**“跨实验阶段（A/B/C 或 B/C）物理标尺完全对称可比”**两条铁律，所有反模式判定 **100% 仅依赖时间戳、屏幕亮灭/解锁状态、`packageName`、静态页面类名 `Activity className`、会话消息条数计数及看板物理点击动作**，绝不依赖消息内容或仅在模式 C 存在的 AI 分数字段：

| 反模式名称与文献构念 | 典型真实场景（Use Case） | 纯物理客观特征签名（0 消息内容、0 AI 分数依赖） | 对称可比阶段与干预机制 |
| :--- | :--- | :--- | :--- |
| **1. 跨平台跳板漂移**<br/>(Cross-App Gateway Spillover)<br/>*Mark et al., CHI '15* | 收到微信消息后解锁（或从看板跳进微信）花 15 秒回完，未锁屏回去学习，而是退回桌面顺手点开**抖音 / B站 / 小红书 / 手游**刷了 25 分钟。 | 同次亮屏周期 `[t_unlock/jump, t_screen_off]` 内出现跨包名转移链：`com.tencent.mm (LauncherUI, 15s) -> com.ss.android.ugc.aweme (1500s)` | **A vs. B vs. C**<br/>C 模式提升原位闭环消化率，减少打开源 App 次数，从源头切断跨平台漂移导火索。 |
| **2. 超级应用内生漩涡**<br/>(Intra-SuperApp Feed Vortex)<br/>*Lukoff et al., IMWUT '18* | 进微信原本只想回一句“收到”，回完退到微信主界面看到红点，顺手在微信里点进**视频号刷短视频**或**刷朋友圈 / 玩小游戏** 15 分钟。 | 同次 `com.tencent.mm` 驻留内发生确定性 `Activity className` 跃迁：`LauncherUI (14s) -> FinderHomeAffinityUI (680s) / ImproveSnsTimelineUI (220s) / AppBrandUI*` | **A vs. B vs. C**<br/>C 模式凭 AI 摘要过滤非必回闲聊，降低进入微信主界面的暴露频次，压缩视频号/朋友圈连带溢出。 |
| **3. 被动闪断打断**<br/>(Reactive & Abortive Unlocks)<br/>*Pielot et al., MobileHCI '14* | 息屏学习时被无关推送震动亮屏打断，被迫拿起手机解锁查看，发现无事处理后 `< 20 秒` 立即锁屏，但深度思考心流已断裂。 | ① 息屏收到通知（尤其本地确定性识别的 `FEED_PUSH / SMS_PROMO_PUSH` 推送轨）后 **`<= 60s` 内触发被动解锁率**；② 全天 `< 20s` 闪断亮屏次数。 | **B vs. C**（通知触发率）<br/>**A vs. B vs. C**（闪断次数）<br/>静默折叠消除无效被动唤醒。 |
| **4. 碎片化巡检与专注块碎裂**<br/>(Compulsive Micro-Checking)<br/>*Oulasvirta et al., PUC 2012* | 担心漏看消息（FoMO）每隔几分钟自发解锁看一眼 10 秒，或刚锁屏 `< 5 分钟` 又重解锁，整个下午缺乏完整连续专注块。 | 无前置通知的自发解锁频次、`< 60s` 微会话占比、锁屏后 `< 5min` 极速重解锁簇，及日间（08:00–23:00）**连续 ≥ 45 分钟不碰手机深度专注块个数**。 | **A vs. B vs. C**<br/>结合 FoMO 量表验证高优保底机制降低巡检焦虑，拉长日间连续深度专注块。 |
| **5. 多应用乒乓式横跳巡检**<br/>(Multi-App Ping-Pong Thrashing)<br/>*González & Mark, CHI '04* | 无统一聚合看板时（阶段 A），单次亮屏内在微信、QQ、钉钉、邮箱、淘宝之间 `X -> Y -> X -> Z` 来回切窗口查消息，承受高昂切换损耗。 | 单次亮屏周期内的跨包名切换频率（Switches/min）与 `App X -> App Y -> App X` 往返折返震荡次数（Ping-Pong Oscillations）。 | **A vs. B vs. C**<br/>**专门隔离验证 `A -> B` 跨应用统一聚合看板 UI 本身的独立减负贡献！** |
| **6. 长会话下钻爬楼与重复复查**<br/>(Scroll Overload & Re-Inspection)<br/>*Pirolli & Card '99; Whittaker & Sidner CHI '96* | 多条消息群聊/会话在无摘要（模式 B）时需点开展开爬楼甚至跳进源群；且若暂未归档，下次打开忘了聊啥还需**二次展开重复重读**。 | 仅按纯条数结构分层（如 `msgCount >= 5` 的多消息会话，不看正文、不用 AI 分数）：对比外层扫视耗时、展开细读耗时 `expandedReadMs`、跳出率及**无新消息时的重复展开次数 `redundantExpandCount`**。 | **B vs. C**<br/>直接量化一句话 AI 冷静摘要在首次阅读与防重复复查上的双重信息压缩效应。 |
| **7. 逐条清理劳损与通知破产**<br/>(Triage Fatigue & Bankruptcy)<br/>*Fitz et al., CHB 2019* | InBoxZero 核心目标是阅后归档清零，但无折叠列表（模式 B）需逐张肉眼甄别左划，几天后因劳损放弃归档，未归档积压破百条（通知破产）。 | 每次打开看板时未归档总卡片数 `activeSessionsAtOpen` 随天数的膨胀斜率、离开时清零达成率、单次归档吞吐率及 `VAULT_BATCH_CLEAR`（收纳舱一键清空）占比。 | **B vs. C**<br/>量化底部低优收纳舱对批处理清零吞吐率（卡片/分钟）的倍增效应及抗劳损维持力。 |
| **8. 睡前确认诱发的深夜拖延链**<br/>(Bedtime Procrastination Chain)<br/>*Kroese et al., 2014* | 深夜 `23:00–02:00` 睡前本想花半分钟确认有无遗漏通知就睡，结果点进微信/社媒查看后滑向视频号/抖音，拖成半小时以上熬夜刷手机。 | 夜间窗口（`23:00–03:00`）内 `> 15 分钟` 长尾亮屏会话发生率，以及深夜时段短视频/微信视频号/朋友圈驻留总时长。 | **A vs. B vs. C**<br/>睡前 3 秒扫一眼看板无紧急待办即可安心锁屏，阻断睡前信息流黑洞。 |

#### C. 每日注意力碎片化与深度专注块指标（按本地自然日 `YYYY-MM-DD` 聚合）
对每一天 `[00:00:00.000, 23:59:59.999]`（跨午夜亮屏会话在 `00:00:00` 处精确切分归入各自自然日），输出：
1. **分品类屏幕时长**：`totalScreenTimeMs`、`inboxZeroTimeMs`、`imAndWorkTimeMs`、`shortVideoAndGameTimeMs`、`socialFeedAndShoppingTimeMs`、`utilityAndOtherTimeMs`；
2. **解锁与微会话碎片化指标**：
   - `dailyUnlockCount`：当日有效解锁/亮屏交互会话总次数；
   - `microSessionUnder60sCount`：单次亮屏总时长 `< 60,000 ms` 的碎片化快查次数及占比 `microSessionRatio`；
   - `medianScreenSessionMs` / `p90ScreenSessionMs`：单次亮屏会话时长的中位数与 90 分位值；
3. **通知被动打断率（仅限 B/C 阶段通知监听开启期）**：
   - `totalNotificationsReceived`：当日接收到的真实外部通知总数；
   - `notifTriggeredUnlockCount`：手机处于息屏状态下收到新通知后 **`60,000 ms`（60 秒）内** 发生解锁亮屏的次数（直接量化用户被通知铃声/震动/亮屏“牵着鼻子走”的被动打断频率）；
4. **日间连续无打断专注块时长（Daytime Continuous Offline Focus Blocks）**：
   - 在日间清醒活跃窗口 **`08:00` – `23:00`** 内，提取相邻两次手机使用会话之间的息屏间隔序列 $\{\Delta_{\text{off}, 1}, \Delta_{\text{off}, 2}, \dots\}$（过滤 `< 1 分钟` 的瞬时锁屏重开）；
   - 输出 **`medianFocusBlockMinutes`**（日间连续不碰手机中位时长）、**`p90FocusBlockMinutes`**（日间高专注长块时长）及 **`deepFocusBlocksOver45mCount`**（当日连续 **45 分钟以上** 完全不看手机的“深度专注番茄钟块”个数！）。

---

## 5. 数据存储架构、系统边界容错与隐私合规设计

### 5.1 为什么必须做“本地 Room 增量持久化”（突破 Android 7 天环形缓冲区限制）
Android 系统自带的 `UsageStatsManager.queryEvents()` 底层采用固定配额的环形文件存储，**细粒度 `UsageEvents` 通常仅保留最近约 7 天**，超过 7 天的早期事件会被系统自动滚动覆盖！
- 若等到第 10 天实验结束导出 `.zip` 时才临时调用一次 `queryEvents()`，前几天（阶段 A 回溯期及实验 Day 1–3）的细粒度解锁与跳出轨迹将全部丢失！
- **工程保障机制**：本系统在 `AppDatabase` 中建立独立的本地持久化表，每当用户打开 InBoxZero 前台或每日后台收到通知触发轻量检查点（间隔 $\ge 6$ 小时才增量同步一次，耗时 `< 40 ms`），系统按游标 `lastSyncedUsageEventTimestamp` 增量拉取最新 `UsageEvents`，即时完成跳出轨迹闭合与日度注意力账本归档落盘。如此在实验第 10 天导出时，**全部 15 天（5 天回溯 A + 5 天 B + 5 天 C）的毫秒级特征 100% 完整留存**。

### 5.2 数据库新增与扩展 Schema 概览（Room 非破坏性平滑迁移 `Migration`）

1. **`messages` 表扩展列（Layer 1 微观特征，均带默认值 `DEFAULT 0` 无损兼容存量数据）**：
   - `collapsedGlanceMs INTEGER NOT NULL DEFAULT 0`
   - `expandedReadMs INTEGER NOT NULL DEFAULT 0`
   - `expandCount INTEGER NOT NULL DEFAULT 0`
   - `redundantExpandCount INTEGER NOT NULL DEFAULT 0`（无新消息到达期间的重复展开复查次数）
   - `openWindowCount INTEGER NOT NULL DEFAULT 0`
   - `openAppCount INTEGER NOT NULL DEFAULT 0`
   - `firstJumpOutAt INTEGER` (Nullable)
   - `copyCodeCount INTEGER NOT NULL DEFAULT 0`
   - `archiveMethod INTEGER NOT NULL DEFAULT 0`
2. **`inbox_visit_episodes` 表（Layer 2A 看板批处理访问记录）**：
   - 主键 `visitId`，记录 `openedAt`、`closedAt`、`visitDurationMs`、`isAiEnabledSnapshot`、`thresholdIndexSnapshot`、`activeSessionsAtOpen`（打开时未归档总会话数）、`unreadSessionsAtOpen`（打开时未读会话数）、`activeSessionsAtClose`（离开时剩余未归档数，用于计算清零达成率）、`expandedCount`、`inPlaceHandledCount`、`manualArchivedCount`、`vaultBatchClearedCount`、`jumpOutCount`。
3. **`jump_trajectories` 与 `screen_usage_segments` 表（Layer 2B & Layer 3 原始包名 + Activity 级前台驻留序列）**：
   - 增量持久化 `UsageStatsManager.queryEvents()` 捕获的每一次前台驻留片段 `(packageName, activityClassName, startTimeMs, endTimeMs, durationMs, screenEpisodeId)`，精准关联看板跳出锚点 `jumpTimestamp`，计算目标应用停留时长、同次亮屏跨应用转移序列、乒乓往返震荡次数 `pingPongOscillationCount` 与微信内部 `LauncherUI -> Finder* / Sns* / AppBrand*` 子模块跃迁。
4. **`daily_system_attention` 表（Layer 3 宏观全机日度注意力与分包名账本）**：
   - 按 `localDate` (`YYYY-MM-DD`) 输出所属实验阶段标记（`PHASE_A_RETROACTIVE` / `MODE_B` / `MODE_C` / `MIXED_TRANSITION_DAY`）、各原始 `packageName`（及微信内部子模块）日度前台时长与启动次数、全天解锁总次数、`<= 20s` 闪断亮屏数、`< 60s` 微会话数、通知触发 60s 内被动解锁数、日间（08:00–23:00）连续专注块指标（含 `>= 45min` 深度专注块数）及深夜（23:00–03:00）长尾会话时长。
5. **实验阶段合规审计日志（写入 `01_study_manifest.json`）**：
   - 在 `UserPreferenceSettings` 中追加持久化数组 **`aiModeSwitchHistory`**：每当受试者切换「AI 混合紧急度引擎」开关或修改降噪折叠档位时，精确追加一条 `{ "timestampMs": ..., "isoTime": ..., "event": "AI_ENGINE_TOGGLED", "enabled": true/false }`，供研究者在数据清洗阶段 **100% 校验受试者是否严格遵守了第 5 天末切换 B/C 模式的实验规程**。

### 5.3 正式实验脱敏导出包结构（`STUDY_ANONYMIZED` 模式，符合 GDPR 与伦理审查）

当「开发者模式」处于默认关闭状态时，受试者点击「导出脱敏实验数据 (.zip)」生成的压缩包严格限制为以下 **5 个纯结构化统计文件**（物理剥离一切通知标题、聊天正文、AI 摘要文本、验证码数字、真实姓名及冷库 SQLite 原件）：

| 导出文件名 | 层级定位 | 隐私脱敏与安全保障策略 |
| :--- | :--- | :--- |
| `01_study_manifest.json` | 实验元数据与合规审计 | 包含 App 版本、系统机型、4 项保活与使用统计权限点亮状态、**`aiModeSwitchHistory` 模式切换时间轴**（不含本机 HMAC 密钥与 API Key） |
| `02_messages_anonymized.csv` | Layer 1 微观单消息与单会话特征 | 会话/群组/发送者标识经本机独有 256-bit 随机盐 `HMAC-SHA256` 单向令牌化（`SES_...` / `GRP_...` / `SND_...`）；输出字数长度、`collapsedGlanceMs`、`expandedReadMs`、`expandCount`、`redundantExpandCount`、跳转/归档方式 |
| `03_rules_anonymized.csv` | 用户黑白名单偏好规则 | 规则匹配词条经同盐 `HMAC-SHA256` 令牌化，保留规则动作类型与创建时间戳 |
| `04_visits_and_jumps_anonymized.csv` | Layer 2 中观访问吞吐与跳出状态链 | 输出每次打开看板的积压数、清零率与批处理吞吐率，以及跳出后同次亮屏内的 `(packageName, activityClassName, durationMs)` 完整转移序列（静态类名不含任何聊天对象或文字隐私） |
| `05_daily_app_and_attention.csv` | Layer 3 宏观全机 15 天应用与注意力账本 | 按自然日输出阶段 A/B/C 全程 15 天各原始 `packageName`（及微信子模块）前台时长、解锁频次、闪断数、乒乓横跳数、日间深度专注块与深夜拖延指标 |

---

## 6. 后续数据处理管线与论文统计分析路线图

采集回 $N \approx 20$ 名受试者全程 15 天的 `.zip` 数据包、3 次系统屏幕时间核验截图与 3 次阶段主观量表（NASA-TLX + FoMO + SUS）后，按以下四步标准管线开展论文实证分析：

### 6.1 第一步：自动化数据清洗与实验依从性校验（Compliance Filtering）
1. **阶段边界切分**：读取 `01_study_manifest.json` 中的首次安装时间 $t_{\text{install}}$ 与 `aiModeSwitchHistory` 切换时间 $t_{\text{switch}}$，自动将每位受试者的 15 天切分为：
   - **阶段 A（Baseline）**：$[t_{\text{install}} - 5\text{d},\; t_{\text{install}})$；
   - **阶段 1（Period 1, Day 1–5）** 与 **阶段 2（Period 2, Day 6–10）**：按切换时刻精确分割，并将切换当日（Transition Day）或中途违规反复开关 AI 的异常天标记出来进行敏感度稳健性检验（Sensitivity Analysis）。
2. **后台存活率校验**：检查每日 `totalNotificationsReceived` 与系统截图通知数的一致性，剔除因手机关机或权限被撤销导致全天 0 捕获的无效异常日。

### 6.2 第二步：核心假设与混合效应回归模型（LMM / GLMM）
由于每个受试者贡献 15 天的重复测量日度数据与数百至上千个通知会话（嵌套结构且时间变量呈右偏态分布），采用 CHI / IMWUT 标准的 **线性混合效应模型（Linear Mixed-Effects Model, LMM）** 与 **广义线性混合效应模型（GLMM）**：

- 对右偏连续时长变量（如每日总屏幕时长、分品类时长、单会话看板审阅耗时 `viewDurationMs`、响应延迟 `arrivalToReadLatencyMs`）先做自然对数变换 $Y' = \ln(Y + 1)$，拟合 LMM：
  $$Y'_{ijt} = \beta_0 + \beta_1 \,\text{Condition}_{ijt} + \beta_2 \,\text{Period}_{ijt} + \beta_3 \,\text{IsWeekend}_{t} + u_i + \varepsilon_{ijt}$$
  其中：
  - $\text{Condition} \in \{A,\; B,\; C\}$（Layer 3 宏观指标对比 $A$ vs $B$ vs $C$；Layer 1/2 看板指标对比 $B$ vs $C$）；
  - $\text{Period} \in \{1, 2\}$ 控制先后顺序/学习效应（Counterbalancing Order Control）；
  - $\text{IsWeekend} \in \{0, 1\}$ 控制大学生周末与课业工作日的自然作息差异；
  - $u_i \sim \mathcal{N}(0, \sigma_u^2)$ 为受试者个体随机截距（Participant Random Intercept），吸收个体基线手机重度程度差异。
- 对二元/计数结局变量（如某会话是否实现了**原位闭环消化 `isInPlaceResolved`**、跳出后是否触发了**跨应用娱乐溢出 `isEntertainmentDrift`**、每日解锁次数 `dailyUnlockCount`），采用 **Logistic GLMM（二项分布簇）** 或 **Negative Binomial GLMM（负二项分布簇）** 报告优势比（Odds Ratio, OR）与发生率比（Incidence Rate Ratio, IRR）及 95% 置信区间。
- 若样本日均值不满足正态残差假设，同步报告非参数 **Friedman 检验** + 成对 **Wilcoxon 符号秩检验**（采用 **Holm-Bonferroni 多重比较校正**）及效应量（Kendall's $W$ / Rank-Biserial $r$）。

### 6.3 第三步：超级应用停留时长的无偏分布分析（回应教授顾虑的终极呈现方式）
针对跳入微信/QQ 等超级应用后的 `targetAppTotalStayMs`：
1. **绘制 B vs C 经验累积分布函数对比图（ECDF Plot）**：横轴为跳入目标应用后的停留秒数（对数刻度 `1s` – `30min`），纵轴为累积完成比例。审稿人可直观看到在整个连续时间轴上，模式 `C` 的曲线是否系统性左移（即更高比例的跳转属于“目标明确的短平快回复即走”），**全程无需引入任何人为拍脑袋的“60 秒分心阈值”**；
2. **双分位数对比（Median vs $P_{90}$ Long-Tail）**：同时报告每位受试者在模式 `B` 与 `C` 下的跳转停留**中位数（代表常规回复效率）**与 **90 分位数 $P_{90}$（代表长尾沉迷厚度）**，配合 `DRIFTED_TO_ENTERTAINMENT`（跨应用切入抖音/B站/小红书）的客观发生率，构成无可辩驳的证据链。

### 6.4 第四步：四维三角互证（Methodological Triangulation）
在论文 Results 与 Discussion 章节构建完整的四维互证闭环：
1. **宏观成效（H1）**：对比 `A → B → C` 的全机屏幕时间（特别是纯娱乐短视频/社媒品类时长）、每日解锁频次、被动打断解锁率及日间连续 45 分钟深度专注块数量（`05_daily_system_attention.csv` × 系统屏幕时间截图双源印证）；
2. **微观与中观机制（H2 & H3）**：对比 `B vs C` 的单会话外层扫视/展开细读耗时、**原位闭环消化率**、单次访问批处理吞吐率，以及跳出后的**跨应用娱乐溢出率**（`02` 与 `04` 表客观行为证据）；
3. **主观认知减负（H4）**：对比 `A vs B vs C` 三次阶段量表中的 **NASA-TLX 心智负荷得分** 与 **FoMO 错失焦虑 / 掌控感得分**；
4. **定性深描（Qualitative Insights）**：利用终期半结构化访谈，结合该受试者本人的客观分布曲线（例如某位受试者在模式 C 下原位消化率从 35% 升至 78%、解锁次数下降 30%），请受试者亲自解释背后的真实体验（如“看到 AI 摘要知道群里只是在发表情包接龙，我就直接左划归档没点进微信，也就没顺手刷朋友圈了”），从而用**受试者自述定性证据**补齐最后一环因果解释。
