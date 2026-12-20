# InBoxZero 开发者模式门控与实验数据导出规范（脱敏科研包 vs 原始排障包）

> **文档定位**：完整定义「设置 → 服务与权限」中的 **开发者模式（Developer Mode）** 双重门控规则，以及「设置 → 实验数据与存储」在 **非开发者模式（正式受试者实验态 `STUDY_ANONYMIZED`）** 与 **开发者模式（研究者本地联调态 `DIAGNOSTIC_RAW`）** 下的两种导出压缩包文件结构、密码学脱敏机制与逐列字段字典。交互耗时遥测公式请配合参阅同目录下的 [analytics_telemetry_and_time_models.md](./analytics_telemetry_and_time_models.md)。

---

## 1. 模式总览与双重门控对比

核心实现位于 [ExperimentDataExporter.kt](../app/src/main/java/com/example/inboxzero/core/export/ExperimentDataExporter.kt)、[AiEngineConfig.kt](../app/src/main/java/com/example/inboxzero/core/ai/config/AiEngineConfig.kt)、[UserPreferenceSettings.kt](../app/src/main/java/com/example/inboxzero/data/local/UserPreferenceSettings.kt) 与 [SettingsScreen.kt](../app/src/main/java/com/example/inboxzero/ui/screens/settings/SettingsScreen.kt)。

App 安装后 **`isDeveloperModeEnabled` 默认强制为 `false`（关闭）**，从界面层与数据导出底层同时执行隔离：

| 控制维度 | 非开发者模式（默认关闭 · 正式用户实验态） | 开发者模式（手动确认开启 · 联调排障态） |
| :--- | :--- | :--- |
| **适用对象** | 参与正式野外用户实验（Field Study）的受试者 | 研究者本人 / 开发者（调试解析器与跨端算力） |
| **物理真机可见算力通道** | 仅展示 **`线上 API`（默认首选）** + **`局域网`**<br>*(自动隐藏需电脑执行 `adb reverse` 的 `USB 隧道` 与 `模拟器直连`)* | 完整展示全部 **4 个通道**：<br>`模拟器直连` / `USB 隧道` / `局域网` / `线上 API` |
| **模拟器可见算力通道** | 仅展示 **`模拟器直连`（默认首选）** + **`线上 API`** | 完整展示全部 **4 个通道** |
| **开启位置与防误触保护** | 开关收纳于「设置 → 服务与权限」底部（远离数据导出按钮，防止受试者导出时误触） | 拨动开启时弹出隐私风险确认弹窗，确认后「服务与权限」徽章变为紫色 `● 运行中 · 开发者`，「实验数据与存储」徽章变为 `含明文排障` |
| **允许导出的数据包** | **仅限脱敏实验包 (`STUDY_ANONYMIZED`)**<br>底层调用 `exportDiagnosticZip()` 会直接抛出 `SecurityException` 拒绝执行 | 同时保留 **脱敏实验包 (`STUDY_ANONYMIZED`)** 与 **原始排障诊断包 (`DIAGNOSTIC_RAW`，含明文)** 两个独立入口 |
| **实验阶段与三项能力开关** | 「实验阶段与功能模式」仅展示 **A / B / C 三档阶段预设卡片**（锁定单开关防止误关操作记录）；切入 AI 阶段时引导先归档已办任务并对留存未办会话自动补跑 AI，全程写入 `capability_switch_logs` 时间戳审计表 | 额外在阶段卡片下方展开 **3 个独立正交底层开关**（1. 监听用户应用操作 / 2. 监听系统通知消息 / 3. 启用 AI 语义分析），支持任意自由组合 |
| **清空本地消息数据库入口** | **100% 物理隐藏（不挂载任何 UI 节点与弹窗）**<br>防止受试者实验中途误触抹除多日实验记录 | 在「实验数据与存储」底部解锁显示红色「清空本地消息数据库」及二次确认弹窗 |
| **导出 ZIP 文件名前缀** | `InboxZero_STUDY_v<版本>_<品牌-型号>_<起止日期>_exp<时间戳>.zip` | `InboxZero_DIAG_v<版本>_<品牌-型号>_<起止日期>_exp<时间戳>.zip` |
| **典型包体积（以 1,000 条通知计）** | 约 **`30 ~ 45 KB`**（纯结构化统计文本） | 约 **`2.5 ~ 5.0 MB`**（含冷库原始 Bundle 与 SQLite 快照） |

---

## 2. 非开发者模式：去隐私化科研导出包（`STUDY_ANONYMIZED`）

### 2.1 本机独立随机盐 + `HMAC-SHA256` 单向一致性匿名化机制

为了同时满足 **高校伦理审查 / GDPR 零个人身份信息（Zero PII）** 与 **论文纵向会话级统计分析（Longitudinal Session-Level Analysis）**，系统严禁直接导出明文 `sessionId`（因 `v10` 主键如 `com.tencent.mm|conv|张三` 内嵌真实联系人/群名/邮箱），而是采用端侧密钥隔离的单向令牌化：

1. **本机 256-bit 持久随机盐**：
   App 首次执行脱敏导出时，通过密码学安全随机数生成器 `java.security.SecureRandom` 生成 32 字节（256-bit）密钥，以十六进制保存在应用私有沙盒 `SharedPreferences`（键名 `pref_study_anonymization_salt_hex`）。**该盐值永远驻留受试者本机，绝不写入任何导出 JSON、CSV 或日志。**
2. **分域 `HMAC-SHA256` 短令牌生成**：
   对标识符按语义域拼接 `"$domain|$cleanValue"` 计算 `HmacSHA256`，截取前 6 字节（12 位小写十六进制，48-bit 空间 $\approx 2.81 \times 10^{14}$）并附加类型前缀：
   - 会话令牌：`SES_<12位hex>`（例如 `SES_ec8a384b48a0`）
   - 群组令牌：`GRP_<12位hex>`（非群聊为空字符串）
   - 发送方令牌：`SND_<12位hex>`
   - 规则词条令牌：`RUL_<12位hex>`（仅 `APP_PACKAGE` 整包规则保留公开应用包名，联系人/群组/关键词/关注话题一律哈希化）
3. **科研统计特性**：
   - **同机纵向可聚合**：同一受试者手机上同一微信群或同一联系人的多条通知，始终映射为相同的 `sessionToken`，可精确统计会话聚合比、连发突发率、单会话累计阅读耗时与规则命中效果；
   - **跨机防彩虹表反查**：不同受试者手机拥有各自独立的 256-bit 随机盐，即便两名受试者都在同一个群或拥有同名联系人，导出的令牌也完全不同，无法通过字典暴力枚举反推手机号、微信号、邮箱或真实姓名。

### 2.2 物理剥离清单（脱敏包中 0 字节存在）

在 `STUDY_ANONYMIZED` 模式下，以下文件与字段在流式写出阶段即被**彻底物理剔除**：
- **不打包文件**：
  - ❌ `03_raw_notification_logs.jsonl`（系统 `StatusBarNotification` / `Notification.extras` 原始抓包）
  - ❌ `04_raw_notifications_readable.md`（逐条明文对照报告）
  - ❌ `06_inboxzero_db_snapshot.sqlite`（Room SQLite 数据库二进制文件）
- **不导出字段**：
  - ❌ 通知标题 `title` 与通知正文 `content`
  - ❌ 大模型生成摘要 `aiSummary`（防止摘要中复述人名、银行尾号或消费金额）
  - ❌ 快捷回复建议 `smartRepliesRaw`
  - ❌ 验证码 / 取件码明文数字 `extractedCode`
  - ❌ 含明文线索的内部键 `sessionId`、`dedupKey`、`systemKey`、`groupName`、`senderName`、`senderId`
  - ❌ 黑白名单规则明文 `matchValue`、`normalizedMatchKey`、`displayLabel`
  - ❌ 细分系统固件构建号 `device.device`、`device.product`、`device.romDisplay`

### 2.3 脱敏导出包内 6 个文件的完整字典

#### 文件 1：`01_study_manifest.json`（实验环境与汇总清单）
- `exportMode`：固定为 `"STUDY_ANONYMIZED"`。
- `privacyGuarantee`：脱敏算法与零明文隐私声明字符串。
- `exportedAtMillis` / `exportedAtIso`：导出时刻毫秒时间戳与带时区 ISO-8601 字符串。
- `app`：`packageName`、`versionName`、`versionCode`、`buildType`、`roomDatabaseVersion`（`13`）、`isNotificationListenerEnabled`、`isUsageStatsPermissionGranted`（是否已授权屏幕使用时间统计 `PACKAGE_USAGE_STATS`）、`isBatteryOptimizationIgnored`、`isKeepAliveGuideConfirmed`、`isDeveloperModeEnabled`（`false`）。
- `device`：`manufacturer`、`brand`、`model`、`androidRelease`、`sdkInt`、`locale`、`timezoneId`、`utcOffsetMinutes`（不含具体 ROM 小版本指纹）。
- `experimentSettings`：导出时刻的实验控制变量快照与能力切换时间轴：
  - `isUsageTrackingEnabled`（开关 1：是否记录用户应用与看板操作）
  - `isMessageListeningEnabled`（开关 2：是否监听并聚合系统通知消息）
  - `isAiEngineEnabled`（开关 3：是否启用大模型语义分级、摘要与折叠，恒满足 `ai => messageListening`）
  - `capabilitySwitchHistory`（三项正交能力开关每次变更的时间戳与触发源审计数组：`timestampMs`、`isoTime`、`usageTracking`、`messageListening`、`aiEnabled`、`trigger`）
  - `selectedEndpointChannel`、`activeModel`
  - `offlineFallbackMode`、`degradedRecoveryWindowHours`（`6 / 12 / 24`）、`degradedRecoveryBatchLimit`（`15 / 25 / 50`）
  - `isAutoFoldNoise`、`foldIntensityIndex`（`0..3`）、`foldIntensityLevel`（`LIGHT / STANDARD / ENHANCED / STRONG`）、`spamFoldThreshold`（`0.94 / 0.90 / 0.85 / 0.75`）、`thresholdScore`（`20`）
  - `uiLanguage`（`ZH / EN / SV`）、`fontScaleIndex`（`0..2`）
- `summaryCounts`：`totalMessages`、`activeMessages`、`archivedMessages`、`realDeviceMessages`、`seedSimulatedMessages`、`distinctSessions`、`explicitFeedbackMessages`、`totalRawLogs`（恒为 `0`）、`totalInterceptRules`、首末条通知时间以及按应用分组的通知条数 `messagesByApp`（`packageName`、`appDisplayName`、`messageCount`）。

#### 文件 2：`02_messages_anonymized.csv`（UTF-8 with BOM，共 55 列）

在保留原有全部结构特征、评分快照与毫秒级停留遥测列的基础上，导出器自动对照 `capability_switch_logs` 时间区间附加 **6 列阶段归因字段**：
- `arrivalSegmentId` / `arrivalStage`：按 `postTime` 匹配消息**到达时**所处时间段 ID 与阶段（`STAGE_A / STAGE_B / STAGE_C / CUSTOM`）；
- `readSegmentId` / `readStage`：按 `readAt` 匹配消息**被阅读时**所处时间段 ID 与阶段（未读为空）；
- `archivedSegmentId` / `archivedStage`：按 `archivedAt` 匹配消息**被归档时**所处时间段 ID 与阶段（未归档为空）。

| 列序号 | 字段名 | 类型 / 示例 | 说明与科研分析用途 |
| :---: | :--- | :--- | :--- |
| 1 | `id` | Long (`1397`) | 本地自增消息行主键 |
| 2 | `isRealNotification` | `0` / `1` | `1`=真机系统监听实收通知；`0`=测试种子注入通知 |
| 3 | `postTimeLocal` | String (`2026-12-09 07:41:39.177`) | 通知到达本地可读时间 |
| 4 | `postTime` | Long (`1796773299177`) | 通知到达 Epoch 毫秒时间戳 |
| 5 | `packageName` | String (`com.tencent.mm`) | 来源应用包名 |
| 6 | `appDisplayName` | String (`微信`) | 来源应用显示名称 |
| 7 | `appCategory` | Int (`1..4`) | 生效分类编码（`1`=聊天, `2`=办公, `4`=服务, `3`=动态） |
| 8 | `appCategoryLabel` | String (`CHAT / WORK / SERVICE / FEED`) | 生效四分类枚举名 |
| 9 | `messageType` | Int (`1 / 2 / 3`) | 单条消息拓扑类型（`1`=单聊, `2`=群聊, `3`=单向系统/服务/推送） |
| 10 | `messageTypeLabel` | String (`PRIVATE / GROUP / SYSTEM`) | 消息拓扑可读标签 |
| 11 | `trackType` | String | 会话轨道结构分类：`CONV`（常规对话/服务主轨）、`FEED_PUSH`（应用资讯/营销推送桶）、`SMS_PROMO_PUSH`（促销推送短信轨）、`MAIL_THREAD`（邮件会话链）、`PRIVACY_REDACTED`（系统隐私隐藏通知） |
| 12 | `sessionToken` | String (`SES_ec8a384b48a0`) | 本机加盐 `HMAC-SHA256` 会话一致性匿名令牌 |
| 13 | `groupToken` | String (`GRP_d0be62eac3ba` 或空) | 群聊名称匿名令牌（非群聊为空） |
| 14 | `senderToken` | String (`SND_a3a3162797cf`) | 发送方名称匿名令牌 |
| 15 | `isMentioned` | `0` / `1` | 是否命中官方个人 `@我` / 语音呼叫点名信号 |
| 16 | `attachmentType` | Int (`0..4`) | 富媒体附件类型（图片/语音通话/文件等） |
| 17 | `hasExtractedCode` | `0` / `1` | 是否提取出验证码或取件码（**仅导出布尔值，不导出码本身**） |
| 18 | `isPrivacyRedacted` | `0` / `1` | 是否为 Android 15+ 敏感通知保护 / 应用锁隐藏占位通知 |
| 19 | `titleCharCount` | Int (`6`) | 原始标题字符长度（隐私隐藏卡记为 `0`） |
| 20 | `contentCharCount` | Int (`35`) | 原始正文字符长度（供反事实基线阅读耗时公式 $\text{clamp}(\text{字数}/7, 3\text{s}, 15\text{s})$ 与信息压缩比精确复算；隐私隐藏卡记为 `0`） |
| 21 | `summaryCharCount` | Int (`14`) | AI 摘要字符长度（无摘要记为 `0`） |
| 22 | `aiProcessStatus` | Int (`0..3`) | `0`=待处理, `1`=AI 评估完成, `2`=本地规则短路/隐私直通/基线快照, `3`=离线启发式保底 |
| 23 | `urgencyScore` | Int (`0..100` 或空) | 最终生效综合紧急度评分（看板排序与折叠唯一依据） |
| 24 | `aiScore` | Int (`0..100` 或空) | 大模型原始语义评分快照 |
| 25 | `spamConfidence` | Float (`0.000..1.000` 或空) | 大模型商业广告/营销号置信度快照 |
| 26 | `ruleScore` | Int (`0..100` 或空) | 本地启发式引擎评分快照 |
| 27 | `poissonScore` | Int (`-12..+12` 或空) | 3 分钟滑动窗口突发到达率修正分 |
| 28 | `aiInitialIsAuth` | `0` / `1` | 大模型初始是否判定为短效登录验证/验证码 |
| 29 | `isTimeSensitive` | `0` / `1` | 是否为短效置顶金色卡片 |
| 30 | `expireAt` | Long 或空 | 短效金色卡片倒计时截止毫秒时间戳 |
| 31 | `isExpiredDemoted` | `0` / `1` | 短效金卡到期后是否已退火收纳进过期折叠胶囊 |
| 32 | `isBaselineSnapshot` | `0` / `1` | 到达时是否处于 Baseline 对照组模式（AI 总开关关闭） |
| 33 | `thresholdSnapshot` | Int (`20`) | 到达时的杂音折叠分数线上界快照 |
| 34 | `isRead` | `0` / `1` | 用户是否已在看板内阅读/处理该消息 |
| 35 | `readAtLocal` | String 或空 | 已读本地可读时间 |
| 36 | `readAt` | Long 或空 | 已读 Epoch 毫秒时间戳 |
| 37 | `viewDurationMs` | Long (`4320`) | 看板实测有效停留审阅毫秒数（单会话仅累加在最新代表行上，含 30s 防发呆截断） |
| 38 | `isArchived` | `0` / `1` | 用户是否已归档清理该会话 |
| 39 | `archivedAtLocal` | String 或空 | 归档本地可读时间 |
| 40 | `archivedAt` | Long 或空 | 归档 Epoch 毫秒时间戳 |
| 41 | `archiveMethod` | Int (`0..4`) | 归档触发方式编码：`0`=未归档, `1`=手动左划/按钮归档, `2`=低优收纳舱一键清空, `3`=过期验证一键清空, `4`=模式/阶段切换自动清场 |
| 42 | `archiveMethodLabel` | String | 归档触发方式标签（`NONE / MANUAL_SWIPE / VAULT_BATCH_CLEAR / EXPIRED_AUTH_CLEAR / MODE_SWITCH_RESET`） |
| 43 | `isStarred` | `0` / `1` | 星标预留状态位 |
| 44 | `isUserPromoted` | `0` / `1` | 用户是否手动将其从折叠区提权恢复 |
| 45 | `userFeedbackState` | Int (`0 / 1 / 2`) | 用户对 AI 评分的显式反馈：`0`=未评价, `1`=准, `2`=滑块改判 |
| 46 | `userFeedbackLabel` | String (`NONE / ACCURATE / CORRECTED`) | 显式反馈可读标签 |
| 47 | `userTargetTier` | Int (`0..4` 或空) | 用户手动滑块改判选定的目标档位（`0`=杂音..`4`=即时） |
| 48 | `feedbackAtLocal` | String 或空 | 反馈操作本地可读时间 |
| 49 | `feedbackAt` | Long 或空 | 反馈操作 Epoch 毫秒时间戳 |

#### 文件 3：`03_rules_anonymized.csv`（UTF-8 with BOM，共 11 列）

| 列序号 | 字段名 | 类型 / 示例 | 说明 |
| :---: | :--- | :--- | :--- |
| 1 | `id` | Long (`2`) | 规则主键 |
| 2 | `createdAtLocal` | String | 规则创建本地时间 |
| 3 | `createdAt` | Long | 规则创建毫秒时间戳 |
| 4 | `isEnabled` | `0` / `1` | 当前是否启用 |
| 5 | `actionType` | Int (`1 / 2`) | `1`=白名单提权, `2`=黑名单静默 |
| 6 | `actionLabel` | String (`WHITELIST / BLACKLIST`) | 规则动作可读标签 |
| 7 | `targetType` | Int (`1..4`) | `1`=会话来源, `2`=关键词, `3`=整包应用, `4`=关注话题 |
| 8 | `targetLabel` | String (`SESSION_SOURCE / KEYWORD / APP_PACKAGE / FOCUS_TOPIC`) | 规则目标类型标签 |
| 9 | `matchToken` | String (`RUL_5e18a2f09c44` 或包名) | `APP_PACKAGE` 保留应用包名；其余联系人/群名/栏目/关键词/话题全部经本机盐值 `HMAC-SHA256` 脱敏 |
| 10 | `isPushBucketRule` | `0` / `1` | `1`=该规则针对 `<App>的推送通知` / `<品牌>的推送短信` 聚合推送桶；`0`=针对具体联系人/群组/子栏目/词条 |
| 11 | `scopePackageName` | String 或空 | 规则绑定的作用域应用包名（全局关键词/话题为空） |

#### 文件 4：`04_capability_timeline.csv`（UTF-8 with BOM，共 12 列）

由 Room 数据库 `capability_switch_logs` 表直接导出，每一行构成左闭右开的有效运行区间 `[startTimeMs, endTimeMs)`：
`segmentId`、`startTimeLocal`、`startTimeMs`、`endTimeLocal`、`endTimeMs`、`durationSeconds`、`isOngoing`、`usageTrackingEnabled`、`messageListeningEnabled`、`aiEngineEnabled`、`mappedStage`（`STAGE_A / STAGE_B / STAGE_C / CUSTOM`）、`triggerSource`。

#### 文件 5：`05_experiment_events.jsonl`（独立实验黑匣子追加式事件流，零文本原文）

由物理独立的 SQLite 数据库 `inboxzero_experiment.db`（单表 `experiment_events`）游标流式导出（导出前自动执行一次 `UsageStats` 强制增量冲刷）。每行一个 JSON 对象：
- 公共外层信封：`id`、`timestampMs`、`timeLocal`、`elapsedRealtimeMs`（单调运行毫秒钟，防改系统时间/跨时区扭曲）、`segmentId`、`stage`（`PRE_INSTALL / STAGE_A / STAGE_B / STAGE_C / CUSTOM`）、`stageSnapshot`、`flagsMask`（位掩码：`1`=遥测开启, `2`=收件箱开启, `4`=AI 开启）、`eventType`、`packageName`（可选）、`sessionToken`（与 `02_messages_anonymized.csv` 完全同盐同域的 `SES_xxx` 令牌，可选）、`payload`（结构化 JSON 字典）。
- 10 类标准 `eventType`：
  1. `STAGE_SWITCH`：三项正交能力开关变更快照（`usage / inbox / ai / trigger`）；
  2. `NOTIF_POSTED`：阶段 A / B / C 全通采通知到达结构特征（`sysKeyHash / msgId / receivedWallMs / localResync / cat / msgType / track / groupToken / senderToken / mentioned / attach / hasCode / redacted / titleChars / bodyChars / screenOn / unlocked / importance / audioMode`，**零标题与正文原文**）；
  3. `NOTIF_REMOVED`：系统通知栏消失归因（`sysKeyHash / msgId / notifPostTimeMs / reason / reasonLabel / rawOsReason / autoSuppressed / lifeMs`；区分 `1=SHADE_CLICK` 原生通知栏点击、`2=USER_SWIPE_CANCEL / 3=USER_CANCEL_ALL` 手划清除、`8=SOURCE_APP_CANCEL / 9=SOURCE_APP_CANCEL_ALL` 宿主应用内已读消去、`100=INBOXZERO_AUTO_SUPPRESSED` 阶段 C 本应用静默消除已折叠低优杂音）；
  4. `INBOX_VISIT_OPEN` / `INBOX_VISIT_CLOSE`：看板单次访问批次进出快照（待办积压会话数、未读数、收纳舱折叠数、30s 防发呆净活跃时长 `activeDurationMs`、毛时长 `rawDurationMs`、是否跳出外部应用 `jumpedExternal`）；
  5. `CARD_DWELL`：会话卡片微观双态停留拆分（所属分区 `zone`、折叠列表扫视 `collapsedGlanceMs` vs 展开详情细读 `expandedReadMs` vs 未截断可见时长 `rawVisibleMs`）；
  6. `CARD_ACTION`：看板与归档处细粒度交互锚点（`EXPAND` 含 `redundantExpand` 无新消息重复展开标记、`COLLAPSE` 含 `expandStayMs`、`JUMP_WINDOW`、`JUMP_APP`、`COPY_CODE`、`DOUBLE_TAP_READ`、`SWIPE_ARCHIVE`、`VAULT_EXPAND / VAULT_CLEAR_ALL`、`EXPIRED_AUTH_CLEAR_ALL`、`TAB_SWITCH`、`SOURCE_RULE`、`MUTE_APP_PACKAGE`、`FEEDBACK`、`OPEN_ARCHIVE_VAULT`、`ARCHIVE_RESTORE`、`OPEN_RULE_MANAGE`）；
  7. `USAGE_EVENT`：Android `UsageStatsManager.queryEvents` 全应用 + 全 `Activity className` 前后台切换与系统屏幕/解锁事件流（精确保留事件码 `1, 2, 5, 7, 15, 16, 17, 18, 19, 20, 23, 26, 27`，如微信内部 `LauncherUI` 聊天 vs `Finder*` 视频号 vs `ImproveSnsTimelineUI` 朋友圈切换；首次授权自动回溯最长 10 天 `PRE_INSTALL` 历史基线）；
  8. `DAILY_USAGE_STAT`：Android 官方 `INTERVAL_DAILY` 日度包级前台总时长对账账本（`bucketStart / bucketEnd / foregroundMs / visibleMs`，首次回溯 14 天）；
  9. `COLLECTOR_HEALTH`：采集器同步时间窗与进程存活心跳（`syncStart / syncEnd / fetched / dailyBuckets / bootCount / audioMode / music / charging / screenOn / unlocked`）。

#### 文件 6：`06_app_catalog.csv`（UTF-8 with BOM，共 10 列）

动态扫描本机已观测包名、启动器应用以及通过 `<queries>` 精确识别的系统桌面（`CATEGORY_HOME`）与输入法（`android.view.InputMethod`），供后期脚本精准剔除桌面过场与输入法弹窗噪声：
`packageName,appDisplayName,inferredInboxCategory,inferredInboxCategoryLabel,osCategoryCode,osCategoryLabel,isSystemApp,isUpdatedSystemApp,isLauncher,isIme`。

---

## 3. 开发者模式：原始排障诊断包（`DIAGNOSTIC_RAW`）

仅当用户在设置页手动确认开启 **「开发者模式」**（或开发机在 `debug` 构建下通过 `ADB` 向 `DebugSeedReceiver` 发送本地诊断广播）时方可生成。**严禁在正式受试者数据回收中使用此模式。**

### 3.1 排障导出包内 10 个文件的完整清单

1. **`01_device_manifest.json`**
   - `exportMode` 标记为 `"DIAGNOSTIC_RAW"`；
   - 在脱敏版 Manifest 基础上，额外包含细分硬件与 ROM 编译指纹（`device.device`、`device.product`、`device.romDisplay`）以及实际导出的冷库原始抓包总数 `totalRawLogs`。
2. **`02_messages_diagnostic.csv`（UTF-8 with BOM，共 60 列）**
   - 包含 `messages` 热宽表全量原始列：在保留全部时间戳、分类、评分与交互遥测列的同时，直接输出未脱敏明文列：
     - 会话与系统标识：`sessionId`、`dedupKey`、`systemKey`、`groupName`、`senderName`、`senderId`
     - 内容与 AI 生成物：`extractedCode`、`title`、`content`、`aiSummary`、`smartRepliesRaw`
     - 历史兼容列：`isReplied`、`repliedAtLocal`、`repliedAt`
3. **`03_raw_notification_logs.jsonl`（30 天解绑冷库原始系统通知抓包流）**
   - 冷库表 `notification_raw_logs`（`AppDatabase v13`）采用独立自增主键 `rawLogId` + 可空 `messageId`（阶段 A 静默基线期 `messageId = null`，阶段 B/C 关联对应 `messages.id`），本地滚动保留提升至 **30 天 / 25,000 条**；
   - 每行一个 JSON 对象（`rawLogId`、`messageId`、`postTimeLocal`、`postTime`、`packageName`、`appDisplayName`、`rawDataLog`），完整记录 `NotificationRawInspector` 抓取的原始 `Notification.extras`，供离线 100% 复现重跑各应用 Parser。
4. **`04_raw_notifications_readable.md`（人工走查对照报告）**
   - 将每条消息的 **解析后入库字段（`sessionId / groupName / senderName / title / content / AI 评分摘要`）** 与折叠块内的 **原始 `Notification.extras` 抓包文本** 并排排版为 Markdown，方便直接用编辑器搜索核对解析准确性。
5. **`05_intercept_rules.csv`（UTF-8 with BOM，共 12 列）**
   - 原样导出 `intercept_rules` 表全部字段（含明文 `matchValue`、`normalizedMatchKey`、`displayLabel` 与 `scopePackageName`），用于排查黑白名单作用域匹配问题。
6. **`06_inboxzero_db_snapshot.sqlite`（单文件完整 SQLite 数据库快照）**
   - 导出前先执行 `PRAGMA wal_checkpoint(FULL)` 并在 Android 11+ 上优先采用 `VACUUM INTO` 热备生成独立单文件 `.sqlite`，可直接拖入 Android Studio *Database Inspector* 或 *DB Browser for SQLite* 复现现场数据库状态与迁移行为。
7. **`07_capability_timeline.csv`（UTF-8 with BOM，共 12 列）**
   - 与脱敏包 `04_capability_timeline.csv` 同构的三项正交能力开关变更时间轴表。
8. **`08_experiment_events.jsonl`**
   - 与脱敏包 `05_experiment_events.jsonl` 同构的实验黑匣子事件流。
9. **`09_app_catalog.csv`**
   - 与脱敏包 `06_app_catalog.csv` 同构的本机应用/桌面/输入法元数据字典。
10. **`10_inboxzero_experiment_db_snapshot.sqlite`**
   - 独立实验黑匣子数据库 `inboxzero_experiment.db` 的 `VACUUM INTO` 单文件 SQLite 二进制快照。
