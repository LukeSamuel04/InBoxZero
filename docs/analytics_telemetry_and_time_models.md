# InBoxZero 看板毫秒级交互遥测与反事实时间节省统计规范（Database v6）

> **文档定位**：完整记录「统计与心智洞察页（Analytics / Insights）」的数据来源边界、看板前台毫秒级实测计时器（含 30s 防发呆截断）、反事实对照净节省时间模型（$\hat{T}_{\text{baseline}} - T_{\text{actual}}$）及图表边界保护规则。

---

## 1. 设计哲学：为什么采用「本应用实测遥测 + 反事实基线诚实相减」

在移动端通知减负研究中，评估用户时间开销与节省效果面临两大客观物理约束：
1. **不能直接用 `archivedAt - postTime` 当处理耗时**：若通知在夜间到达、用户次日清晨才打开手机归档，时间戳差值长达数小时，属于“搁置延迟”而非“阅读耗时”。
2. **不能直接读取系统 `UsageStatsManager` 原应用总前台时长**：用户在微信刷朋友圈、看公众号的娱乐时长与“处理通知耗时”因果混杂，且需额外申请高敏系统权限。
3. **不能统计整个 InboxZero 的粗粒度前台时长**：用户在「设置页」调试模型或在「统计页」查看图表的时间不属于处理通知的开销。

因此，InboxZero 采用 **实证交互遥测（Empirical In-Inbox Telemetry）+ 反事实对照差值模型（Counterfactual Time-Savings）**：
- **处理耗时（Handling Time）100% 源于物理实测**：仅统计用户在 **Tab 0 看板页** 真实查看与操作通知会话的毫秒数；
- **节省专注时长（Focus Time Saved）采用诚实相减**：拿每条已消化会话在“传统无降噪手机”上的认知任务基线耗时 $\hat{T}_{\text{baseline}}$ 减去用户在本应用该会话上的实测耗时 $T_{\text{actual}}$，差值下限截断为 `0`，绝不虚报一秒钟收益。

---

## 2. 看板毫秒级审阅与扫视遥测机制（Database v6）

### 2.1 数据库存储契约（防多消息会话重复乘算）
- 在 [MessageEntity.kt](../app/src/main/java/com/example/inboxzero/data/local/messages/MessageEntity.kt)（`AppDatabase` **v6**）的 `InteractionState` 中维护字段 **`viewDurationMs: Long`**。
- **单代表行精确落盘**（[MessageDao.kt](../app/src/main/java/com/example/inboxzero/data/local/messages/MessageDao.kt) -> `addSessionViewDurationMs`）：
  每次向 `sessionId` 累加耗时增量 `deltaMs` 时，SQL 子查询严格定位该会话按 `postTime DESC, id DESC` 排序的**最新单条代表消息**执行累加。无论一个群聊会话包含 1 条还是 10 条消息，后续按类别或按天求和时均保证 **1:1 精确无重复**。

### 2.2 前台页面可见态绑定与双模式归属（[InboxScreen.kt](../app/src/main/java/com/example/inboxzero/ui/screens/inbox/InboxScreen.kt)）
1. **严格可见态门控**：
   [MainScaffold.kt](../app/src/main/java/com/example/inboxzero/ui/navigation/MainScaffold.kt) 将 `currentDestination == AppDestination.INBOX` 传入 `InboxScreen`。即便 `HorizontalPager` 在后台预加载了相邻页面，只要用户滑向「统计」或「设置」页、打开二级控制台或熄屏退后台，计时器**立即停止并将内存残余毫秒同步冲刷入库**，确保切到统计页瞬间即可看到最新实测数据。
2. **30 秒无操作防发呆截断（Idle Cap）**：
   通过根布局 `PointerEventPass.Initial` 无侵入监听所有手指按压、滑动与点击事件刷新 `lastTouchElapsedMs`；若手机亮屏静置超过 **`30,000 ms`（30 秒）** 无任何触控，自动暂停累加，直至手指再次触碰恢复。
3. **展开精算 vs 外层扫视均摊**：
   - **显式展开态**：当用户点开某张会话卡片细读原文、点击快捷回复或拨动五档反馈滑块时，活跃毫秒数 **`100%` 归属该会话**；
   - **列表扫视态**：当用户未展开卡片、直接在列表外层扫视 AI 一句话摘要时，活跃毫秒数按当前屏幕前排可见的外显会话（置顶金卡 + 焦点区前 6 张卡片）均匀分摊；对直接执行双击已读、一键复制验证码、左划归档或内联回复的会话保底记录最小物理动作耗时（`0.9s ~ 1.5s`）。

---

## 3. 核心统计指标与数学计算公式（[InboxAnalyticsEngine.kt](../app/src/main/java/com/example/inboxzero/core/analytics/InboxAnalyticsEngine.kt)）

统计引擎基于 `MessageDao.getMessagesSinceFlow(sevenDaysStartMillis)`（涵盖近 7 个本地自然日内**未归档与已归档**的全部消息）实时计算：

### 3.1 短效验证码金卡语义保护规则
凡满足 `isTimeSensitive == true || aiInitialIsAuth == true` 的安全验证通知，即使在 30 秒倒计时归零后被后台退火设为 `urgencyScore = 15` 收折进顶部「已过期的登录验证」栏：
- 在「按紧急度分布」中**始终归入「高优核心」**；
- 在「杂音折叠率」中**绝不计入低优杂音分子**，确保安全凭证与商业垃圾杂音在统计口径上彻底物理隔离。

### 3.2 顶部左卡：杂音折叠率（Noise Fold Rate）
设近 7 天已完成评估的消息集合为 $E$（`aiProcessStatus != 0`），其中非验证类、未被用户人工提权（`!isUserPromoted`）且 `urgencyScore < thresholdSnapshot` 的自动静默折叠消息集合为 $F$：

$$\text{FoldRate} = \begin{cases} 0\% & \text{if } |E| = 0 \\ \dfrac{|F|}{|E|} \times 100\% & \text{if } |E| > 0 \end{cases}$$

### 3.3 中部环形图 Tab 2 & 底部 7 天趋势柱：实测处理耗时 $T_{\text{actual}}$
- **按来源平台耗时**：直接按 `AppCategory`（`聊天通讯` / `办公学业` / `社交资讯` / `生活与系统`）对 `viewDurationMs / 1000.0` 求和；
- **滚动近 7 天趋势与活跃日均值**：
  - 横轴按本地日历从 `Today - 6` 排布至最右侧第 7 根 **`今日`（Today）**；
  - 每条消息的实测耗时归入其最近一次有效交互所在自然日（`max(postTime, readAt, repliedAt, archivedAt)`）；
  - 水平参考虚线 **「日均（Avg）」** 仅除以近 7 天中**实际存在消息或交互的活跃天数**，避免首日装机使用时被前 6 天的空白记录稀释失真。

### 3.4 顶部右卡：反事实净节省专注时长 $T_{\text{saved}}$
仅对**已由 InboxZero 完成减负接管**的会话 $S$（即 **(a) 已自动静默折入底部杂音舱**，或 **(b) 焦点区已被用户已读 / 快捷回复 / 复制提取码 / 归档**）计算传统无辅助基线耗时 $\hat{T}_{\text{baseline}}(S)$ 并减去实测耗时 $T_{\text{actual}}(S)$：

$$T_{\text{saved}}(S) = \max\Big(0,\;\; \hat{T}_{\text{baseline}}(S) - T_{\text{actual}}(S)\Big)$$

其中传统手机无辅助认知任务基线 $\hat{T}_{\text{baseline}}(S)$ 组成如下：
1. **自动静默折叠的低优杂音会话**（含 $k$ 条同源杂音）：
   - 首条免除锁屏弹窗打断、解锁识别与注意力恢复开销：**`25 秒`**；
   - 同会话每多拦截 1 条连发促销/闲聊刷屏：**`+10 秒`**；
   - 即 $\hat{T}_{\text{baseline}}(S) = 25 + 10 \times (k - 1)$ 秒。
2. **焦点区已处理会话**（含 $k$ 条消息）：
   - 免除传统跨应用冷启动切换与查找会话列表：**`12 秒`**；
   - 传统逐条爬楼阅读原文开销：$\sum_{m \in S} \text{clamp}(\text{字数}(m) / 7.0,\; 3\text{s},\; 15\text{s})$；
   - 若在看板内直接完成了快捷回复（`isReplied == true`），免除传统切入原软件打字与切回：**`+15 秒`**；
   - 若包含自动提取的验证码/取件码（`extractedCode != null`），免除打开原应用肉眼翻找抄写：**`+10 秒`**。

---

## 4. 三级自适应时长单位与空态视觉保护

1. **自适应时长格式化（`formatDurationSmart`）**：
   - `< 0.5 秒` ➔ 显示 `0s`；
   - `0.5 秒 .. 59 秒` ➔ 精确到秒（如 `42s`、`+54s`），保障小样本现场演示时每次点击查看均肉眼可见精确增长；
   - `1 分钟 .. 9.9 分钟` ➔ 保留一位小数分钟（如 `2.4m`、`+3.5m`，整分自动隐去 `.0`）；
   - `>= 10 分钟` ➔ 整数分钟（如 `34m`、`+42m`）。
2. **环形图零状态保护（[InsightDonutChart.kt](../app/src/main/java/com/example/inboxzero/ui/components/analytics/InsightDonutChart.kt)）**：
   - 当总数值为 `0` 时，自动绘制柔和的 360° 浅灰莫兰迪底环与空态引导文案，杜绝 `0/0` 异常；
   - 当存在非零数据时，数值为 `0` 的空类别不分配圆弧角度，避免在圆环上残留伪窄线。
