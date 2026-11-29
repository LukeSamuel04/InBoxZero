# InBoxZero 全人群消息拓扑分类、动态防抖、验证码金卡与神经符号规则规范（v1.8）

> **文档目的**：完整记录从 Android 系统通知拦截入库、`messageType` 拓扑分类、分层动态防抖（含 **0ms 疑似验证码快车道**）、**短效验证码 AI 判别与专属过期折叠栏**、**五档磁吸评分反馈飞轮（模式 A）**到断网离线确定性兜底的全部规则与代码契约。
>
> **相关架构文档索引**：
> - 四通道算力架构与本地显存驻留控制：[compute_channels_and_local_vram.md](./compute_channels_and_local_vram.md)
> - 云端商业 API 双适配器、三类探针分级与限流护栏：[cloud_api_adapters_and_rate_limiting.md](./cloud_api_adapters_and_rate_limiting.md)
> - 真实停留遥测与反事实节省时间统计算法：[analytics_telemetry_and_time_models.md](./analytics_telemetry_and_time_models.md)
> - 论文可复现基准种子集与三组评估模式：[testing_and_seeds.md](./testing_and_seeds.md)

---

## 1. 全局处理状态机定义 (`aiProcessStatus`)

每条消息在 `messages` 热宽表（Database v6，见 `MessageEntity.kt`）中的生命周期由 `aiProcessStatus` 与强时效元数据协同驱动：

| 状态值 | 状态名称 | UI 呈现位置与角标样式 | 触发条件与代码落点 |
| :---: | :--- | :--- | :--- |
| **`0`** | **待分析 (`PENDING`)** | 统一收纳于顶部进度折叠块（`X 条消息待处理`），已评估老卡片位置与样式纹丝不动 | **实验组模式下 100% 新到达消息的统一初始态**（`MessageRepository.mapToEntity`），绝不因本地正则绕过 AI |
| **`1`** | **AI 评估成功 (`SUCCESS`)** | 若 AI 裁定 `isTimeSensitive == true` 则呈**莫兰迪流沙金置顶（`⏳ 30s`）**；否则按常规分进入焦点区或底部杂音舱，角标显示纯数字（如 `88`） | `UrgencyScoringPipeline` 成功解析大模型返回的 JSON 评分、三语摘要、时效标识与快捷回复 |
| **`2`** | **确定性直通 (`BYPASSED`)** | Baseline 对照组模式按纯时间倒序展示原文；硬黑名单直通卡片静默沉入底部折叠舱（`10` 分） | 用于 **Baseline 对照组模式入库**（AI 总开关关闭）或 **阶段 1 硬来源黑名单 `0ms` 前置短路拦截**（拉黑联系人/群组/整包应用且无登录验证信号） |
| **`3`** | **离线降级兜底 (`DEGRADED`)** | 进入对应列表，角标带波浪号前缀（如 **`~88`**、**`~56`**），展示原始通知正文 | 大模型端点超时/断连重试仍失败，且降级策略设为 `OfflineFallbackMode.LOCAL_HEURISTIC` |

---

## 2. 上游消息拓扑分类规则 (`messageType = 1 / 2 / 3`)

在通知监听网关（[DefaultParser.kt](../app/src/main/java/com/example/inboxzero/core/notificationlistening/parser/implementations/DefaultParser.kt)）解析真机 `StatusBarNotification` 时，按以下严格优先级推断 `messageType`，直接决定后续是否享有原生 `0ms` 防抖以及卡片是否开放内联快捷回复框（`canInlineReply`）：

| 匹配顺序 | 判定条件 | 输出 `messageType` | 典型真机场景举例 | 下游联动效果 |
| :---: | :--- | :---: | :--- | :--- |
| **1** | `rawTitle.isEmpty()` 或包名为 `android` / `com.android.systemui` | **`3`（系统/服务单向通知）** | Android 系统底层安全提醒、无标题状态通知 | 原生 **`0 ms` 零防抖**；隐藏内联回复框 |
| **2** | `notification.category` 命中系统/服务类集合（`CATEGORY_SYSTEM` / `SERVICE` / `STATUS` / `PROMO` / `RECOMMENDATION` / `TRANSPORT` / `REMINDER` / `EVENT` / `PROGRESS` / `ERROR`），**或** `appCategory == SERVICE && !hasInlineReplyAction(notification)` | **`3`（系统/服务单向通知）** | 招商银行动账/验证码、Google Authenticator 登录确认、顺丰/菜鸟驿站取件推送、淘宝/京东促销广播 | 原生 **`0 ms` 零防抖**；隐藏无用快捷回复框 |
| **3** | `EXTRA_IS_GROUP_CONVERSATION == true`、存在非空 `EXTRA_CONVERSATION_TITLE`，**或**（属于 `CHAT`/`WORK` 类或含 `RemoteInput` 回复动作，且标题符合 `"群名: 发言人"` 结构） | **`2`（多人会话群聊）** | 微信群、钉钉研发群、飞书项目群、Slack 频道、QQ 群 | 走群聊聚合防抖窗口（`@我` `1.5s` / 办公群 `4.5s` / 闲聊群 `9.0s`） |
| **4** | 其余所有通知（含携带 `RemoteInput` 快捷回复动作的短信/通讯通知） | **`1`（单人双向私聊）** | 微信好友私聊、导师钉钉私信、系统短信 App（1069 号段或联系人短信） | 默认走 `2.5s` 私聊防抖；若正文含疑似强时效信号则自动升级至 **`0 ms` 快车道** |

> **关键设计原因**：在 Android 真机上，系统短信 App（`com.google.android.apps.messaging` 等）的通知栏普遍携带 `RemoteInput` 回复按钮，因此会被归为 `messageType = 1`；通过下一节的 `hasInstantSignal` 信号联合判定，可确保落在短信或邮件里的验证码同样实现 **0ms 零等待送交 AI**。

---

## 3. 分层动态防抖与 0ms 疑似强时效快车道

调度中枢（[AiAnalysisCoordinator.kt](../app/src/main/java/com/example/inboxzero/core/ai/scheduler/AiAnalysisCoordinator.kt) 与 [AiEngineConfig.kt](../app/src/main/java/com/example/inboxzero/core/ai/config/AiEngineConfig.kt)）在收到 `status == 0` 的新消息时，按以下五级优先级计算防抖等待窗口 `computeDebounceMillis`：

| 优先级顺序 | 命中条件 | 防抖等待窗口 | 设计依据 |
| :---: | :--- | :---: | :--- |
| **1（最高）** | `messageType == 3` **或** `hasInstantSignal == true` | **`0 ms`（立即发车）** | 系统/服务单向通知无需等待连发打字；短信/邮件/私聊中一旦出现疑似验证码/登录确认/取件码信号，零延迟直通大模型做真伪终审 |
| **2** | `isMentioned == true` **或命中显式白名单**（VIP 联系人/群内 VIP 穿透/白名单关键词/应用） | **`1,500 ms`** | 群聊 `@我` 点名及高优白名单专属破窗快车道，仅留 1.5s 吸收紧跟其后的半句补充 |
| **3** | `messageType == 1`（常规单人私聊） | **`2,500 ms`** | 合并好友连发的 2~3 句分段短消息，避免同一句话触发多次推理 |
| **4** | `messageType == 2 && appCategory == WORK`（办公/学业群） | **`4,500 ms`** | 适度聚合项目群/课程群上下文讨论 |
| **5** | 其他普通群聊（社交/生活/闲置拼单群） | **`9,000 ms`** | 充分吸收拼单接龙、闲聊表情包刷屏，大幅降低无效算力消耗 |
| **封顶保护** | **单会话累计最大等待上限 (`maxWaitCapMs`)** | **`18,000 ms`** | 记录会话首条待处理消息进入时刻 `firstQueuedElapsedMs`，累计等待满 18s 强制发车结算，彻底杜绝百人大群持续刷屏导致无限重置饿死 |

### 并发信号量与账号分级流控保护
- **本地/局域网端点（端侧本地 / 模拟器直连 / 局域网主机 Ollama）**：自动启用 `DynamicConcurrencyGate(permits = 1)` 单路串行推理 + `keep_alive` 显存常驻保护（详见 [compute_channels_and_local_vram.md](./compute_channels_and_local_vram.md)），防止多会话并发挤爆显存。
- **云端商业 API 端点**：根据三类确定性账号探针（余额接口 / 标准响应头 / Gemini 付费专属模型门禁）自动分配并发车道与发车节流器——**商业满速 (`PAID_COMMERCIAL`)** 开放 **`6` 并发 + `0ms` 延迟**；**未核验网关 (`STANDARD_UNVERIFIED`)** 开放 **`3` 并发**；**免费节流 (`FREE_RESTRICTED`)** 收敛为 **`2` 并发 + 令牌桶发车器（前 3 桶 `0ms` 突发，后续 `5.5s` 错峰）**（详见 [cloud_api_adapters_and_rate_limiting.md](./cloud_api_adapters_and_rate_limiting.md)）。

---

## 4. 短效验证码金色卡片 vs 长效取件码：精准分流与专属过期折叠架构

### 4.1 为什么严格区分“短效验证码”与“长效待办码 / 紧急死线”
1. **消除 `time_sensitive` 与纯数字 `code` 的双向歧义**：大模型输出契约采用精准覆盖“动态码 + 登录确认”的键名 **`"isAuthCodeOrPrompt"`**，既确保无数字的推送登录确认（如 Google Authenticator）能被识别，又从根源上杜绝中小参数模型将“导师下午 5 点死线”或“服务器崩溃报警”误判为倒计时卡片；同时严禁在无码消息摘要末尾画蛇添足输出“验证码：无”。
2. **短效安全凭证与长效履约取件码分家**：
   - **短效安全凭证（短信/银行/邮箱 OTP 验证码、Authenticator 登录确认）**：由用户亲手触发、几分钟即作废，赋予**置顶流沙金卡片 + 30s 倒计时**；
   - **长效待办提取码（顺丰/菜鸟快递柜取件码、外卖取餐码）**：需用户下课或下班后实地处理，严禁挂 30 秒倒计时销毁！统一归入**常规高优/中优卡片常驻主列表**，同时通过 `InstantNotificationDetector.extractParcelPickupCode` 无损抠取取件码，在卡片上常驻展示 **`[📋 复制 B1-4-2095]`** 快捷按钮。

### 4.2 双重保险锁机制（0% 聊天/死线误判保证）
1. **前置 0ms 引导（[InstantNotificationDetector.kt](../app/src/main/java/com/example/inboxzero/core/ai/rules/InstantNotificationDetector.kt) -> `hasSuspectedAuthSignal`）**：
   - 排除电商促销词（`满减`、`退订`、`百亿补贴`、`福利码`、`优惠码`等）；
   - 命中验证器包名或验证码/登录确认词库时，仅将防抖延迟清零（`0ms`）立即送交大模型。
2. **AI 终审 + 专职验证器保底 + 本地结构硬护栏（[OpenAiCompatibleClient.kt](../app/src/main/java/com/example/inboxzero/core/ai/client/OpenAiCompatibleClient.kt) + [UrgencyScoringPipeline.kt](../app/src/main/java/com/example/inboxzero/core/ai/pipeline/UrgencyScoringPipeline.kt)）**：
   - 对于纯粹专职的双因素验证器应用（Google / Microsoft Authenticator、Duo、Authy 等，`isDedicatedAuthenticatorApp`），只要命中登录验证信号且非群聊，确定性保底升格金卡；
   - 其余常规应用必须同时满足 **(a) 大模型判定 `isAuthCodeOrPrompt == true`**、**(b) 非群聊会话 (`messageType != 2`)**、**(c) 携带验证信号或 4~8 位数字验证码** 三项条件，才升格为金色卡片（`urgencyScore = 100`，`expireAt = now + 30s`）。
   - 聊天中抱怨“收不到验证码”被 AI 语义拦截；导师紧急死线或群聊服务器故障被 AI 字段定义与本地结构护栏双重否决，误判率严格归零。

### 4.3 金色队列排序、防焦虑已读与“⏳ 已过期的登录验证”独立折叠栏
- **活跃金卡置顶排序**：所有未过期的金色卡片排在全部普通红卡之上；队列内遵循 **未读优先 -> 最新到达排第 1 位 -> 已读磨砂金沉在金卡队列底部**。
- **复制 / 跳转自动转磨砂已读但保留在金卡队列**：点击 `[📋 复制 XXX]`、`[↗ 打开验证应用]` 或双击卡片时标为已读（`✓ Xs`），在 30s 结束前绝不提前收折。
- **30 秒归零收折进紧贴金卡下方的专属“⏳ 已过期的验证码”轻量折叠条**：
  - 倒计时归零瞬间，[InboxViewModel.kt](../app/src/main/java/com/example/inboxzero/ui/screens/inbox/InboxViewModel.kt) 将其移入 `expiredGoldenSessions`，呈现在金卡正下方的单行紧凑胶囊（**无过期验证时完全隐形 0 占位**）；
  - **与底部的“📦 低优与广告收纳舱”彻底物理隔离**：点击底部 `[🧹 一键清空杂音]` 只清理商业广告与低分闲聊，绝不会误删验证记录；展开顶部过期验证条仍可一键补复制或单独点击 `[🧹 清空过期验证]`。

---

## 5. 全人群双维度五档评分标尺与 UI 视觉色阶映射

对于 `isTimeSensitive == false` 的常规通知，系统摒弃特定职业偏见与“唯行动论”盲区，从 **「时间行动紧迫性（Action Urgency）」** 与 **「切身利害 / 安心确认价值（Personal Stake & Peace-of-Mind Closure）」** 双维度在 `0..100` 区间打分，并与三档折叠门槛（宽松 `20` / 标准 `40` / 严格 `60`）严格对齐：

| 分数区间 | 紧急度定义 | 前端莫兰迪色阶 (`InboxSessionCard`) | 全人群典型通知语境（跨职业通用） | 默认标准阈值 (`40分`) 下行为 |
| :---: | :--- | :--- | :--- | :--- |
| **`100`（特权态）** | **强时效即时卡片 (`isTimeSensitive=true`)** | **流沙暖金 (`MorandiGold`)** + 底部流沙进度条 | 真实 OTP/2FA 登录验证码、新设备登录二次确认 | 绝对置顶；满 30s 自动移入顶部专属过期验证折叠条 |
| **`85 .. 98`** | **关键紧急 (`Critical`)** | **莫兰迪珊瑚红 (`MorandiRed`)** | 数小时内迫在眉睫的时限或临时调班/排班救急、家人/班主任/负责人紧急呼叫、`@本人` 突发异常告警 | 焦点区最前排展示 |
| **`70 .. 84`** | **高优先级 (`High`)** | **莫兰迪珊瑚红 (`MorandiRed`)** | ① 当日需回复处理的个人/工作请求、快递/餐品取件码；<br>② **高关切安心确认与民生预警**（薪资/报销/补助金入账、银行大额动账与待还账单、医疗检验报告出炉、重要申请/考试审批结果、车票航班检票/延误变更、停水停电通知） | 焦点区前排展示（即使在 `60分` 严格专注模式下亦常驻可见） |
| **`45 .. 69`** | **日常正事 (`Medium`)** | **莫兰迪琥珀橙 (`MorandiAmber`)** | 工作群/门店群/家校群/业主群内无紧迫时限的集体事务安排（即使未单独 `@本人`）、亲友同事不着急的日常私聊询问、常规物流进度 | 焦点区展示（`60分` 严格模式下低于 60 分部分折入收纳舱） |
| **`20 .. 44`** | **低优背景音 (`Low`)** | **莫兰迪鼠尾草绿 (`MorandiGreen`)** | 无关水群闲聊接龙、拼单/顺风车/二手闲置、社交平台点赞/收藏/关注提醒、泛资讯订阅推送 | 标准模式（`<40`）下自动静默折入底部收纳舱；宽松模式（`<20`）下保留外显 |
| **`5 .. 19`** | **商业杂音 (`Noise`)** | **莫兰迪冷雾灰 (`MorandiGray`)** | 商城满减优惠券、私域导购领券软广、会员促销活动、游戏打折广播 | 在所有阈值档位（`20 / 40 / 60`）下均 100% 自动收折进底部收纳舱 |

---

## 6. 断网与模型故障离线兜底决策表 (`UrgencyScoringPipeline`)

当网络断连、本地 Ollama 未启动或请求超时，经 **1 次快速自动重试（间隔 `800 ms`）** 仍失败时，系统根据 `AiConfigProvider.offlineFallbackMode` 执行确定性兜底：

### 6.1 两种可选离线策略枚举 (`OfflineFallbackMode`)
1. **`LOCAL_HEURISTIC`（当前默认启用）**：将 `aiProcessStatus` 更新为 **`3`**，保留原始通知正文不编造摘要，UI 角标渲染波浪号前缀 **`~分值`**（诚实告知用户该分值为离线保守估计），防止顶部待处理折叠块在断网期间无限积压。
2. **`KEEP_PENDING`（预留策略）**：严格保持 `aiProcessStatus = 0` 留在顶部待处理队列，不做任何本地启发式猜测，待网络或模型服务恢复后由 `sweepPendingDatabaseQueue()` 统一补评。

### 6.2 `LOCAL_HEURISTIC` 完整 8 级确定性优先级匹配表

代码实现见 `UrgencyScoringPipeline.computeLocalFallbackScore(messages)`，自上而下命中第一条即返回：

| 匹配优先级 | 命中条件（基于最新消息文本、会话 `@` 状态与 `AppCategory`） | 离线保底分 (`status = 3`) | UI 角标与落点（标准阈值 `40`） | 设计考量 |
| :---: | :--- | :---: | :--- | :--- |
| **1** | 标题或正文包含强时效凭证关键词（`验证码`、`动态码`、`校验码`、`取件码`、`提货码`、`verification code`、`security code`、`authentication code`、`two-factor`） | **`88`** | **`~88`**（珊瑚红焦点区顶部，展示含验证码原文） | 断网时虽无法经 AI 升格金卡，但必须保底高分置顶展示原文，绝不漏看验证码 |
| **2** | 标题或正文包含明确商业促销/退订特征词（`退订`、`回t`、`满减`、`限时疯抢`、`百亿补贴`、`优惠券`、`神券`、`折扣特惠`、`戳此抢购`、`unsubscribe`） | **`12`** | **`~12`**（自动折入底部杂音收纳舱） | 断网期间依然能干净拦截特征鲜明的电商垃圾轰炸 |
| **3** | 会话内存在未读 `@我` 点名消息（`hasMention == true`） | **`76`** | **`~76`**（珊瑚红焦点区） | 群内明确点名大概率需要本人响应，予以高优保底 |
| **4** | 单人私聊且属于办公/学业软件（`messageType == 1 && category == WORK`） | **`64`** | **`~64`**（琥珀橙焦点区，专注模式 `60` 下仍可见） | 钉钉/飞书/Outlook/Canvas 私信具备较高工作学业先验权重 |
| **5** | 其他单人双向私聊（`messageType == 1`，如微信/QQ/短信联系人） | **`56`** | **`~56`**（琥珀橙焦点区） | 真人一对一发信默认高于 `40` 分标准线，确保断网不漏重要私聊 |
| **6** | 办公/学业软件群聊且未 `@我`（`messageType == 2 && category == WORK`） | **`48`** | **`~48`**（琥珀橙焦点区；专注模式 `60` 下自动折叠） | 课程群/工作群普通通知在标准模式下可见，专注模式下让路 |
| **`7`** | 其他社交/生活群聊且未 `@我`（`messageType == 2`） | **`28`** | **`~28`**（鼠尾草绿，标准阈值 `40` 下折入收纳舱） | 未点名的普通微信群/闲聊群在断网时默认静默收纳 |
| **`8`** | 其余未命中关键词的系统/单向服务通知（`messageType == 3` 兜底） | **`22`** | **`~22`**（鼠尾草绿，标准阈值 `40` 下折入收纳舱） | 普通资讯推送、平台动态在断网时保守归入低优区 |

---

## 7. 显式评分反馈与强化学习 / 个性化 RAG 数据闭环（Database v5）

为支撑后续监督微调（SFT）、偏好对齐强化学习（DPO / GRPO）与本地隐私 RAG 个性化纠偏，展开态底部搭载两阶段组件 [InboxFeedbackBar.kt](../app/src/main/java/com/example/inboxzero/ui/components/inbox/InboxFeedbackBar.kt) 与通用磁吸滑轨 [MagneticTierSlider.kt](../app/src/main/java/com/example/inboxzero/ui/components/shared/sliders/MagneticTierSlider.kt)：

### 7.1 五档磁吸刻度映射表 ([FeedbackModels.kt](../app/src/main/java/com/example/inboxzero/data/model/FeedbackModels.kt))

| 磁吸刻度 `level` | 枚举名 | 界面显示名 | 标准锚点分 `canonicalScore` | 对应莫兰迪色与联动行为 |
| :---: | :--- | :---: | :---: | :--- |
| **`0`** | `NOISE` | 杂音 | **`10`** | 冷雾灰；收起卡片后静默归入底部“低优与广告收纳舱” |
| **`1`** | `LOW` | 低 | **`30`** | 鼠尾草绿；宽松阈值外显，标准/严格阈值自动折叠 |
| **`2`** | `MEDIUM` | 中 | **`55`** | 蜜杏暖橙；移入日常关注区（可从杂音舱一键捞出） |
| **`3`** | `HIGH` | 高 | **`85`** | 灰粉珊瑚红；移入焦点区前排 |
| **`4`** | `INSTANT` | 即时 | **`100`** | 璀璨日光金；自动提取数字码，收起卡片瞬间开启满额 `30s` 置顶倒计时 |

### 7.2 模式 A（展开态原地锁位防手滑）与无损样本记录
1. **展开锁位防误触**：当某张卡片处于展开态时，[InboxViewModel.kt](../app/src/main/java/com/example/inboxzero/ui/screens/inbox/InboxViewModel.kt) 通过 `PinnedExpandedLock` 冻结其所在物理分区与排序锚点；用户拨动磁吸滑块时，整张卡片实时预览切换目标颜色（同时临时挂起卡片水平左滑归档手势防止冲突），但**物理位置纹丝不动**，可随时重拨或点击 **`[↺ 恢复原判]`** 反悔；直到用户**单击合上卡片**或**左滑归档**时才释放锁位平滑归位。
2. **原始预测快照永不覆盖（严格单向评估隔离）**：`messages` 表永久保留大模型原始 `aiScore`、本地四维分 `ruleScore`、突发到达率修正分 `poissonScore` 与 `aiInitialIsAuth` 快照，将用户操作独立写入 `UserFeedbackRecord`（`userFeedbackState`：`1=确认准确` / `2=滑块改判`、`userTargetTier`、`feedbackAt`）。用户滑块反馈仅影响该单张卡片展示并作为论文评估 Ground Truth 与后续 SFT/DPO 微调数据集导出，绝不反向混入实时自动打分管线。

---

## 8. 神经符号规则引擎、关注话题与 3 分钟突发频率融合架构（Database v7）

代码落点见 [RuleEngineEvaluator.kt](../app/src/main/java/com/example/inboxzero/core/ai/rules/RuleEngineEvaluator.kt) 与 [LocalRuleScoringEngine.kt](../app/src/main/java/com/example/inboxzero/core/ai/rules/LocalRuleScoringEngine.kt)。核心遵循 **「大模型只做纯语义客观分类，本地确定性代码执掌最终加减分与豁免」** 原则：

### 8.1 非对称规则形态与防幻觉提示词边界
1. **高优白名单（4 类目标）**：支持 `联系人/群组`（含**群聊内 VIP 发言人穿透**）、`✦ 关注话题`（正向 AI 语义泛化，仅限白名单）、`关键词`（`「词条」` 字面匹配）与 `整包应用`。
2. **静默黑名单（3 类确定性目标）**：支持 `联系人/群组`（仅限当前会话容器，黑名单个人在正常大群发言绝不误杀整群）、`屏蔽词` 与 `整包应用`。
3. **黑名单屏蔽词绝不进 Prompt**：不在提示词中向大模型暴露用户的黑名单屏蔽词，仅要求大模型输出客观布尔值 `"isPromoOrSpam": true/false`（以及存在关注话题时按需输出 `"matchesFocusTopic": true/false`），彻底消除提示词负向引导引发的过度扣分幻觉。

### 8.2 在线五级确定性融合裁决链（P0 → P4 保底微梯度模型）
- **阶段 1 前置短路**：命中硬来源黑名单（`SESSION_SOURCE` / `APP_PACKAGE`）且无短效登录验证信号、无白名单覆盖时，`0ms` 直接落盘 `status = 2, urgencyScore = 10`，节省 100% 大模型算力。
- **P0 短效安全金卡**：经交叉核验确认的登录验证码 / 登录确认（哪怕所属应用在黑名单中亦最高优豁免） -> **固定 `100` 分**。
- **P1 显式白名单微梯度保底（`86 .. 96` 分）**：保留大模型生成的摘要与快捷回复，通过单调映射 `max(aiScore, clamp(86 + aiScore * 10 / 100, 86, 96))` 提权——既确保 100% 稳居红卡顶层，又严格保留白名单内部的轻重次序（避免非紧急白名单事项与十万火急 VIP 消息平分倒挂）。
- **P2 `✦ 关注话题` 语义微梯度提权（`78 .. 88` 分）**：`matchesFocusTopic == true && isPromoOrSpam == false`（严防商业广告碰瓷关注话题） -> 按 `max(aiScore, clamp(78 + aiScore * 10 / 100, 78, 88))` 提权，稳定承接于显式 VIP 白名单之下。
- **P3 屏蔽词双重确认护栏（「宁不误拦，绝不乱拦」）**：本地字面命中黑名单屏蔽词（如 `「补贴」`、`「福利」`）时：
  - 若 `isPromoOrSpam == true`（如百亿补贴或会员日领券广告） -> 强制压降至 **`10` 分**；
  - 若 `isPromoOrSpam == false`（如薪资补贴/防暑福利发放通知） -> **100% 自动豁免，分文不扣**！
- **P4 常规会话突发微调（`poissonScore`）**：基于 3 分钟滑动窗口消息数，未接音视频通话保底 **`>= 78` 分**，单聊连发急事（`>= 3` 条）温和上推 `+4..+8` 分，无精确 `@我` 水群刷屏（`>= 6` 条，自动在本地与 User Prompt 双端区分个人 `@me` 与群发 `@all`）温和下压 `-4..-8` 分。

### 8.3 离线「四不拦」保护伞、联网静默恢复与存量卡片 0-Token 即时重算
1. **断网「四不拦」**：离线降级（`status = 3`）下命中屏蔽词时，凡属白名单、办公学业类应用、无退订字样的真人单聊/`@我`、或含学业/行政/求职/账单/安全等正事语境词，一律豁免不压分。
2. **联网静默恢复**：`AiAnalysisCoordinator` 监听系统 `ConnectivityManager.NetworkCallback` 与算力端点切换事件，就绪后自动挑选**最近 30 分钟内未归档的 `status = 3` 会话**原地静默补评（不跳回顶部进度条防闪烁）。
3. **规则变更 0-Token 即时重算**：增删改开关任何规则时，直接基于库内已保存的纯净 `aiScore` 快照毫秒级重算所有未归档活跃卡片总分；取消静默即刻无损恢复原分，同时严格跳过用户已用五档滑块手动改判（`userFeedbackState == 2`）的卡片。
