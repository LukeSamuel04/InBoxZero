# InBoxZero 实验遥测防污染审计与工程开发规范（开发调用蓝图）

> **文档用途（Context Anchor）**：本文档固化了正式开启 15 天 A/B/C 用户实验前，针对**“后期用大模型或脚本也无法筛除的底层不可逆数据污染（Irreversible Telemetry Aliasing & Contamination）”**的完整审计结论、采集端防污染工程机制、模式 C 状态栏垃圾通知自动消除契约、数据库表结构与真机对账验收清单。后续新开分支开发实验采集功能时，直接引用本文档即可 100% 无损恢复全部设计细节。
>
> **关联理论与反模式文档**：[experimental_attention_telemetry_design.md](./experimental_attention_telemetry_design.md)

---

## 1. 核心采集哲学：表层噪声后置清洗 vs. 底层不可逆污染前置根治

在拥有全量原始 `packageName` 与 `Activity className` 的前提下，我们将移动遥测噪声严格划分为两类：

1. **可逆表层噪声（留给后期 Python / 大模型离线清洗，手机端不做硬编码裁剪）**：
   - 例如桌面启动器（`com.bbk.launcher2`）、系统下拉控制中心（`com.android.systemui`）、权限弹窗（`permissioncontroller`）、第三方 SDK 0.2 秒透明登录/支付跳板页（`WXEntryActivity`）等。
   - **策略**：手机端 **0 AI 开销、0 硬分类裁剪**，无差别原样采集所有应用的 `(packageName, Activity className, eventType, wallClockTimeMs, elapsedRealtimeMs)`，连同本机动态查出的 `07_app_catalog.csv`（标记桌面/输入法/系统应用）一并导出，保证 100% 原始信息无损。
2. **不可逆底层混叠污染（后期大模型绝对筛不掉，必须在手机采集端前置根治！）**：
   - 指**“两种截然不同的物理现实，在导出的 CSV 里产生了完全相同的记录（或静默丢失了边界）”**。一旦在采集时刻混叠，事后任何算法都无法复原，必须通过下方 **7 道采集端硬核防线** 在源头彻底隔离。

---

## 2. 七大底层不可逆污染风险与采集端工程防线

### 防线 1：隔离「亮着屏但人不在看 / 语音通话挂机」的虚假前台时长
- **污染机理**：受试者手机设置了 10～30 分钟自动息屏摊在桌上没锁屏就去学习了，或者**扣在桌上打 40 分钟微信语音/腾讯会议**。若只记 `ACTIVITY_RESUMED -> ACTIVITY_PAUSED`，CSV 中显示的 `(com.tencent.mm, LauncherUI, 2400s)` 与“高强度刷了 40 分钟微信”字节完全一致，后期大模型无法区分。
- **采集端硬核实现**：
  1. **保留用户交互与屏幕旋转事件码**：在 `UsageEvents` 采集中完整保留 `Event.USER_INTERACTION (7)`（系统级实质触控交互打点）与 `Event.CONFIGURATION_CHANGED (5)`（伴随屏幕方向快照：横屏 `LANDSCAPE` 是全屏看视频/打游戏的强物理证据）；
  2. **记录音频通话与充电挂机环境位**：在看板访问、通知到达及同步检查点，读取系统 `AudioManager` 与 `BatteryManager` 状态（零隐私风险布尔位）：
     - `audioMode`（是否处于 `MODE_IN_COMMUNICATION` / `MODE_IN_CALL` 微信语音或电话通话态）；
     - `isMusicActive`（是否有音频流正在播放）；
     - `isCharging`（是否插电常亮挂机）；
  3. **看板内物理可见与触控有效时长双列并存**：在 `messages` 表与访问流水中，同时保存 `rawVisibleMs`（物理亮屏可见毫秒）与 `touchGatedActiveMs`（`collapsedGlanceMs + expandedReadMs`，超过 `30,000 ms` 无触控自动冻结），直接量化摊在桌上发呆的比例。

---

### 防线 2：防止「App 被杀后台 / 7 天缓冲区断档」伪装成「用户 4 小时深度专注没碰手机」（最危险假阳性！）
- **污染机理**：若某天下午 `14:00 – 18:00` 导出表里没有任何亮屏和通知记录（一片空白），后期分析根本分不清是**“受试者在图书馆深度专注了 4 小时没碰手机”**，还是**“InBoxZero 被国产系统杀后台断连了 4 小时 / 隔太久未同步导致系统 `UsageEvents` 环形缓冲区被覆盖清空”**。把断档当成专注会造成灾难性假阳性！
- **采集端硬核实现**：
  1. **独立落盘采集器存活心跳与同步覆盖账本（`collector_health_logs` 表 → 导出 `08_collector_health_log.csv`）**：
     - 记录 `LISTENER_CONNECTED`、`LISTENER_DISCONNECTED`、周期在岗心跳 `HEARTBEAT`（依托通知到达、屏幕点亮或应用前台唤醒打点），以及每一次 `UsageEvents` 增量同步成功拉取的起止覆盖窗口 `[syncQueryStartMs, syncQueryEndMs, eventsFetchedCount]`；
     - **分析铁律**：只有同时处于「监听器存活在岗」且被「`UsageEvents` 同步窗口连续覆盖」（且无 `DEVICE_SHUTDOWN = 26` 关机事件）的无亮屏空白期，才允许判定为真实的**连续深度专注块（Deep Focus Block）**；任何掉线断档区间在清洗时直接标记为 `NA` 缺失时段剔除！
  2. **双表交叉对账底座（同步导出 `06_daily_usage_stats.csv`）**：
     - 同步调用 `UsageStatsManager.queryUsageStats(INTERVAL_DAILY, ...)` 导出系统内核官方汇总的每日各 `packageName` 总前台时长（系统保留 7～14+ 天）。事后用 `05` 细粒度事件表算出的日时长与 `06` 系统官方汇总表做交叉校验，一旦某天偏差超限即可精准定位系统级事件截断。
  3. **零轮询「通知捎带式」3 小时游标增量落盘（突破系统 7 天清除上限）**：
     - **首次授权回溯**：点亮 `PACKAGE_USAGE_STATS` 权限瞬间，立即回溯拉取过去 `10 天` 的存量 `queryEvents` 与过去 `14 天` 的 `INTERVAL_DAILY`（打上 `PRE_INSTALL` 标记作为免费双保险）；
     - **运行期捎带同步**：绝不跑耗电死循环定时器；每当 `InboxNotificationListenerService` 收到/移除通知时（哪怕在阶段 A 静默期受试者 5 天不打开 App 界面，每天收到的通知也会自然唤醒服务），若距上次同步 `>= 3 小时` 且 `UserManager.isUserUnlocked == true`（避开 Android 11+ 重启未解锁 Direct Boot 空返回陷阱），在 `Dispatchers.IO` 耗时 `< 30 ms` 增量同步一次；叠加 `MainActivity` 前后台切换与点击导出 `.zip` 前强制同步；
     - **5 分钟重叠回看 + 联合唯一索引幂等去重**：每次从 `lastSyncedTimestampMs - 5 分钟` 开始查询，配合 SQLite `UNIQUE(wallClockTimeMs, eventType, packageName, className)` + `OnConflictStrategy.IGNORE`，确保边界毫秒零遗漏、零重复。

---

### 防线 3：破解单 Activity 多会话黑盒 —— 识别微信 `LauncherUI` 内的「顺手横向串群扫荡（Thread Hopping）」
- **污染机理**：微信的朋友圈（`ImproveSnsTimelineUI`）、视频号（`FinderHomeAffinityUI`）、小程序（`AppBrandUI*`）、公众号网页（`MMWebViewUI`）均为独立 Activity，可直接由 `className` 剥离；但**在微信多个聊天窗口之间切换**全程停留在同一个 `com.tencent.mm.ui.LauncherUI`。单看 `UsageEvents` 无法区分“只回了目标导师 1 人”还是“顺手把另外 5 个吹水群挨个点开爬了一遍楼”。
- **采集端硬核实现（零文本隐私泄露）**：
  - 在 `InboxNotificationListenerService.onNotificationRemoved(sbn, rankingMap, reason)` 中，精确记录每条通知从系统状态栏消失的时间戳 `osRemovedAt` 与系统原因码 `osRemoveReason`：
    - `1` (`REASON_CLICK`)：受试者直接在**手机原生下拉通知栏/锁屏点击**了该通知（同时精确度量受试者绕过 InBoxZero 走原生通知栏的**旁路率 Bypass Rate**！）；
    - `2` (`REASON_CANCEL`)：受试者在原生通知栏单条手动划除；
    - `3` (`REASON_CANCEL_ALL`)：受试者在原生通知栏点击“全部清除”；
    - `8 / 9` (`REASON_APP_CANCEL / ALL`)：**受试者在源应用（如微信）内部点开了对应聊天框已读，微信自动撤消了状态栏未读通知**！
  - **物理实锤推理链**：当用户从看板点击会话 `SES_01` 跳入微信 `LauncherUI` 的驻留窗口 `[t_jump, t_leave_wechat]` 内，若数据库捕获到 `SES_02`、`SES_03`、`SES_04` 的状态栏通知接连以 `osRemoveReason = 8` 被消除，无需窥探半个字聊天内容，即可 **100% 实锤用户在微信内发生了跨会话横向扫荡（In-App Thread Hopping）**！
  - 同时在 `onNotificationPosted` 到达瞬间记录 `isScreenOnAtArrival`（`PowerManager.isInteractive`：到达时屏幕原本亮着还是息屏）与 `osChannelImportance`（系统通知渠道打断等级 `0..5`，区分弹窗响铃通知与静默无声通知）。

---

### 防线 4：全量保留系统生命周期状态码（防锁屏未解锁弹窗、开屏乱序 `STOPPED` 与分屏小窗混叠）
- **污染机理**：若只存 `1 (RESUMED)` 和 `2 (PAUSED)`，锁屏未解锁时弹出的闹钟/锁屏画报/未接语音界面会混入日常使用时长；分屏或自由小窗挂在屏幕角落播放的 B 站视频（已 `PAUSED` 失去输入焦点，但未 `STOPPED` 仍可见）也无法还原。
- **采集端硬核实现**：
  1. 在 `system_usage_events` 表中无损落盘以下全部关键 `UsageEvents.Event` 类型码：
     - `1` (`ACTIVITY_RESUMED`), `2` (`ACTIVITY_PAUSED`), `23` (`ACTIVITY_STOPPED`)
     - `15` (`SCREEN_INTERACTIVE`), `16` (`SCREEN_NON_INTERACTIVE`)
     - `17` (`KEYGUARD_SHOWN` 锁屏盖上), `18` (`KEYGUARD_HIDDEN` 指纹/人脸/密码真正解锁成功)
     - `19` (`FOREGROUND_SERVICE_START`), `20` (`FOREGROUND_SERVICE_STOP`)
     - `5` (`CONFIGURATION_CHANGED` 附带横竖屏状态), `7` (`USER_INTERACTION`)
     - `26` (`DEVICE_SHUTDOWN` 关机), `27` (`DEVICE_STARTUP` 开机)
  2. 生成本机应用元数据目录 **`07_app_catalog.csv`**：动态查询 `PackageManager`（`CATEGORY_HOME`）精确标记本机桌面 `isLauncher = 1`，动态查询 `InputMethodManager` 精确标记所有输入法 `isIme = 1`，并记录 `appDisplayName`、`osCategory` 与 `isSystemApp`。

---

### 防线 5：消除 A / B / C 阶段切换时的「历史积压串味（Carryover Effect）」与单行累加覆盖
- **污染机理**：
  1. 若前 5 天模式 B 看板里积压了 80 张未归档卡片直接带进第 6 天模式 C，模式 C 的初始未归档基线与点击耗时会被模式 B 的历史欠债严重污染，且 `B→C` 组与 `C→B` 组的起跑线不对称；
  2. 跨多天活跃的群聊若只看 `messages` 表行上的累加耗时，无法拆清哪次点击发生在阶段 B、哪次发生在阶段 C；
  3. Android 15 锁屏敏感占位通知在解锁后被原应用明文重发替换（`supersedeUnreadRedactedPlaceholderOnSameSystemKey`）时，若直接删除占位行，会丢掉解锁前刚扫视该占位卡的几秒耗时。
- **采集端硬核实现**：
  1. **三阶段显式实验状态机（`StudyPhaseMode`）**：
     - `PHASE_A_SILENT_BASELINE`（阶段 A：5 天日常静默基线）：首页隐藏所有通知列表与统计引导，仅展示清爽的「第一阶段：日常基线静默记录中 ✓（请照常使用手机自带通知栏）」状态卡；后台全量静默采集通知到达/原生栏移除与 `UsageEvents`（`aiProcessStatus = 2`, 0 Token，**绝不干预或消除任何系统通知**）；
     - `PHASE_B_AGGREGATION_ONLY`（阶段 B：5 天仅跨应用聚合）：展示时间倒序聚合卡片（无评分、无 AI 摘要、无低优收纳舱；统计页自动隐藏杂音折叠率/节省时长/紧急度圆环，仅保留客观平台数量与浏览时长；Android 15 隐私隐藏通知正常显示中性文字提示），**绝不消除系统状态栏通知**；
     - `PHASE_C_AI_ENABLED`（阶段 C：5 天 AI 智能减负）：完整启用 AI 紧急度排序、一句话冷静摘要、低优收纳舱折叠及**状态栏垃圾杂音自动消除**（见防线 7）；若当前未配置有效云端 API Key，首页顶部弹出醒目的一键「去填写实验 API 密钥」横幅提醒。
  2. **阶段切换自动清场交割（Phase Boundary Clean-Slate Reset）**：
     - 设置页切换 `A / B / C` 阶段时必须经过防误触二次确认弹窗；
     - 用户确认切换的瞬间，系统在单事务内自动将主看板所有存量未归档卡片批量归档入库，打上专属枚举 `archiveMethod = 4 (PHASE_TRANSITION_RESET)`，并将本次切换事件写入 `01_study_manifest.json` 的 `experimentAuditLog`，确保每个新阶段 100% 从公平干净的 `0 积压` 起跑！
  3. **独立落盘看板原子交互时间轴表（`inbox_ui_events` → 导出 `04_inbox_ui_events.csv`）**：
     - 每一次进出看板与每一次交互动作均追加一条不可覆盖的独立事件行（携带 `wallClockTimeMs`、`elapsedRealtimeMs`、`visitId`、`studyPhaseSnapshot`）：
       - `VISIT_OPEN` / `VISIT_CLOSE`（携带进出瞬间主列表 `activeUnarchivedSessions`、`unreadSessions`、`foldedVaultSessions`）；
       - `CARD_EXPAND`（携带当前会话 `messageCount` 及无新消息重复展开标记 `isRedundantReExpand = 0/1`） / `CARD_COLLAPSE`（携带单次展开停留 `expandStayMs`）；
       - `CARD_DOUBLE_TAP_READ`、`CARD_SWIPE_ARCHIVE`、`VAULT_EXPAND`、`VAULT_CLEAR_ALL`（携带本次批量清空卡片数）、`EXPIRED_AUTH_CLEAR`；
       - `JUMP_TARGET_WINDOW`、`JUMP_SOURCE_APP`（携带 `sessionToken` 与 `targetPackageName`）、`COPY_CODE`、`RULE_CHANGE`、`FEEDBACK_SUBMIT`、`TAB_FILTER_SWITCH`。
  4. **隐私占位行替换耗时无损结转**：在 `supersedeUnreadRedactedPlaceholderOnSameSystemKey` 删除临时隐私占位行前，先将其已累积的 `collapsedGlanceMs` / `expandedReadMs` 结转累加到新到达的明文消息上。

---

### 防线 6：双时钟锚定与受试者本地时区固化（防墙钟 NTP 校时回拨与跨国 7 小时时差）
- **污染机理**：手机没电关机重启联网校时可能导致 `System.currentTimeMillis()` 发生回拨或跳变；且研究者电脑位于瑞典（`UTC+1`），受试学生位于中国（`UTC+8`），若不锁死受试者本地时区，日界线（`00:00`）、日间窗口（`08:00–23:00`）与深夜睡前拖延窗口（`23:00–03:00`）会发生整整 7 小时的错位！
- **采集端硬核实现**：
  1. 所有事件表同时持久化 `wallClockTimeMs`（自然墙钟）与 `elapsedRealtimeMs`（硬件单调递增开机毫秒时钟）+ `bootCount`（开机代数）；一切单次驻留差值均支持用单调时钟精确核算，彻底杜绝负数或异常虚增时长；
  2. 在 `01_study_manifest.json` 中固化受试者手机的 `timezoneId`（如 `"Asia/Shanghai"`）与 `utcOffsetMinutes`（如 `480`）。

---

### 防线 7：模式 C 自动消除系统状态栏垃圾通知的「安全豁免边界」与「防自激遥测污染」契约
- **功能目标**：在 **阶段 C (`PHASE_C_AI_ENABLED`)** 下，将已被判定为低优杂音/黑名单静默的垃圾推送自动从手机原生状态栏与锁屏上消除（调用 `NotificationListenerService.cancelNotification(systemKey)`），仅静默收录在 InBoxZero 底部的「低优与广告收纳舱」内，真正帮用户清净锁屏视觉诱饵（**阶段 A 与阶段 B 严禁调用 `cancelNotification`**）。
- **1. 严苛安全豁免边界（宁可不消，绝不误消任何重要或真人消息！）**：
  仅当同时满足以下**全部条件**时，才允许调用 `cancelNotification(systemKey)` 从系统状态栏静默消除：
  - 当前处于 `StudyPhaseMode == PHASE_C_AI_ENABLED`；
  - 通知非常驻服务通知（`!sbn.isOngoing` 且非前台媒体/导航会话）；
  - 不含未读 `@我`（`!isMentioned`）、非疑似验证码/短效凭证（`!isTimeSensitive && !aiInitialIsAuth && !hasSuspectedAuthSignal`）、非 Android 15 系统敏感隐藏通知（`!PrivacyRedactionDetector.isRedacted`）；
  - 且满足下列二者之一：
    - **(a)** 命中用户主动配置的静默黑名单规则（静默此推送 / 静默此栏目 / 静默此应用）；**或**
    - **(b)** 用户开启了自动折叠低优杂音（`isAutoFoldNoise == true`），且经 AI 推理完成后，该会话最终综合生效评分落入底部杂音收纳舱（`urgencyScore < NOISE_VAULT_SCORE_CEILING [40]`）。
- **2. 防自激遥测污染契约（Self-Cancellation Telemetry Guard —— 极其关键！）**：
  - 当本应用调用 `cancelNotification(systemKey)` 时，Android 系统会紧接着向本服务的 `onNotificationRemoved(sbn, rankingMap, reason)` 发送移除回调（通常 `reason == REASON_LISTENER_CANCEL [10]`）！
  - 若不做隔离，日志就会把“InBoxZero 自动替用户消除了垃圾通知”误混淆进用户的状态栏操作里！
  - **实现铁律**：在调用 `cancelNotification(systemKey)` **之前**，必须先将 `systemKey` 记入线程安全内存集合 `autoSuppressedSystemKeys`（保留最近 500 条 LRU），并在数据库对应消息行写入 `isAutoSuppressedFromShade = true`；当 `onNotificationRemoved` 触发时，凡命中 `autoSuppressedSystemKeys` 或 `reason == 10`，一律写入专属原因码 **`osRemoveReason = 100` (`INBOXZERO_AUTO_SUPPRESSED`)**，与用户原生栏点击（`1`）、用户手动划除（`2`）、原应用内已读消除（`8`）物理彻底隔离！

---

## 3. 脱敏实验导出包（`STUDY_ANONYMIZED` `.zip`）八文件全景契约

非开发者模式下，一键导出的脱敏压缩包（15 天全量数据约 `350 ~ 500 KB`）严格包含以下 **8 个纯结构化文件**（零标题、零聊天正文、零验证码数字、零真名、零 SQLite 原件）：

| 文件序号与名称 | 核心内容概要 | 关键防污染对账字段 |
| :--- | :--- | :--- |
| `01_study_manifest.json` | 机型、版本、4 项权限绿勾状态、**本地时区 `timezoneId` / `utcOffsetMinutes`**、全量阶段与设置变更审计流水 `experimentAuditLog` | 精确切分 A/B/C 阶段时间边界，核验受试者是否按规程切换、有无中途违规篡改开关 |
| `02_messages_anonymized.csv` | 每条通知的 HMAC 匿名会话/群/发送者令牌、包名、轨道、字数长度、阶段快照、AI 评分（C 模式）、微观审阅双态毫秒与动作计数 | `collapsedGlanceMs`, `expandedReadMs`, `rawVisibleMs`, `expandCount`, `redundantExpandCount`, `openWindowCount`, `openAppCount`, `archiveMethod`, `isScreenOnAtArrival`, `osChannelImportance`, `osRemovedAt`, `osRemoveReason (1/2/3/8/100)` |
| `03_rules_anonymized.csv` | 用户增删的黑白名单规则（匹配词条经同盐 `HMAC-SHA256` 令牌化） | `actionType`, `targetType`, `createdAt` |
| `04_inbox_ui_events.csv` | 看板每一次进出批次（`VISIT_OPEN / CLOSE`）与每一次点击、展开、跳转、批量清杂音的毫秒级原子事件流 | `wallClockTimeMs`, `elapsedRealtimeMs`, `visitId`, `studyPhase`, `eventType`, `sessionToken`, `targetPackageName`, `activeSessionsCount`, `unreadSessionsCount` |
| `05_raw_usage_events.csv` | 系统 `UsageStatsManager.queryEvents()` 全应用原始生命周期原子事件流（无损采集所有 App 的包名与 `Activity className`） | `wallClockTimeMs`, `eventType (1/2/5/7/15/16/17/18/19/20/23/26/27)`, `packageName`, `activityClassName`, `orientationOrExtra` |
| `06_daily_usage_stats.csv` | 系统 `queryUsageStats(INTERVAL_DAILY)` 内核官方日度各包名总时长兜底账本（含入组回溯近 14 天） | `bucketStartMs`, `bucketEndMs`, `packageName`, `totalTimeInForegroundMs`, `totalTimeVisibleMs`（与 `05` 表交叉对账防截断漏采） |
| `07_app_catalog.csv` | 本机出现过的所有 `packageName` 元数据字典 | `packageName`, `appDisplayName`, `osCategoryCode`, `isSystemApp`, `isLauncher (动态检测)`, `isIme (动态检测)` |
| `08_collector_health_log.csv` | 监听服务连接/断开/心跳、音频通话/充电环境快照、以及每次 `UsageEvents` 同步覆盖的时间窗口 | `timestampMs`, `healthEventType`, `syncWindowStartMs`, `syncWindowEndMs`, `isAudioInCall`, `isMusicActive`, `isCharging`（严防掉线断档冒充深度专注） |

---

## 4. 封版前必做：「模拟器 + vivo 真机」2 分钟剧本式逐秒对账验收清单

代码实现完毕后，**严禁仅凭编译通过直接发给受试者**，必须在模拟器与 **vivo V2443BA 真机** 上完整跑通以下实操剧本，并将导出的 `.zip` 解包逐行对账：

1. **权限与历史回溯对账**：在「设置 → 服务与权限」点亮第 4 项 **「屏幕使用时间统计」** 绿勾，导出验证 `05` 与 `06` 表是否立即成功抓到了装机前数天的历史记录，且 `07_app_catalog.csv` 是否准确识别出 vivo 桌面（`isLauncher=1`）与本机输入法（`isIme=1`）。
2. **锁屏门控与被动唤醒对账**：锁屏静置 $\rightarrow$ 发送一条高优测试通知与一条低优营销测试通知：
   - 验证模式 C 下低优营销通知是否自动从 vivo 状态栏消失且 `02` 表准确记为 `osRemoveReason = 100 (INBOXZERO_AUTO_SUPPRESSED)`（绝不误记为用户划掉）；
   - 按亮锁屏不解锁看 3 秒再灭屏 $\rightarrow$ 验证 `05` 表只有 `15 -> 16` 而无 `18 (KEYGUARD_HIDDEN)`；随后指纹真解锁 $\rightarrow$ 验证 `18` 准确打点。
3. **看板微观双态计时与跳出锚点对账**：打开 InBoxZero 外层扫视 5 秒 $\rightarrow$ 展开某张卡片停 8 秒 $\rightarrow$ 收起后再重复展开同张无新消息卡片（验证 `redundantExpandCount == 1`） $\rightarrow$ 点击「打开对应窗口」跳入微信。
4. **微信内生子模块与横向串群对账**：
   - 在微信聊天界面（`LauncherUI`）停 10 秒，期间顺手点开另一个有未读通知的微信会话（验证另一会话记录到 `osRemoveReason = 8`）；
   - 点进**微信朋友圈**停 10 秒 $\rightarrow$ 点进**微信视频号**刷 10 秒 $\rightarrow$ 下拉一次 vivo 控制中心（`com.android.systemui`）2 秒 $\rightarrow$ 切去另一个娱乐/浏览器 App 停 10 秒 $\rightarrow$ 锁屏息屏。
   - 解包核对 `05_raw_usage_events.csv`：确认 `LauncherUI`、`ImproveSnsTimelineUI`、`Finder*`、`systemui`、外部 App 与 `SCREEN_NON_INTERACTIVE` 的时间戳与实际秒表 **100% 严丝合缝**，且无任何不明后台幽灵进程混入 `ACTIVITY_RESUMED`！
5. **三阶段切换清场防串味对账**：在设置页从模式 C 切向模式 B / 模式 A，验证确认弹窗后旧未归档卡片是否以 `archiveMethod = 4 (PHASE_TRANSITION_RESET)` 干净归档清场，阶段 A 首页是否切换为静默基线状态卡，且 `01_study_manifest.json` 准确记录切换毫秒时间戳。
