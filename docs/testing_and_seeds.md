# InBoxZero 远程测试数据注入与场景压测规范（`script/seeds`）

> **文档定位**：统一说明 Windows 开发机遥控 Android 模拟器进行数据库清理、靶向机制验证与全链路综合压力测试的工具链及 6 套标准用例。评分与防抖底层规则请配合参阅同目录下的 [scoring_logic.md](./scoring_logic.md)。

---

## 1. 安全隔离与自动清库执行架构

1. **Debug 源集物理隔离**：端侧接收器 [DebugSeedReceiver.kt](../app/src/debug/java/com/example/inboxzero/debug/DebugSeedReceiver.kt) 仅存在于 `app/src/debug/` 目录下，正式版 Release 打包时自动物理剔除，主工程 `src/main` 零硬编码测试脏数据。
2. **默认“先清场、再注入”两步流水线**：
   每次执行 [inject_seed.ps1](../script/seeds/inject_seed.ps1) 或 [test_instant_golden.ps1](../script/seeds/test_instant_golden.ps1) 时，**第一步默认自动调用 [reset_db.ps1](../script/seeds/reset_db.ps1)**：
   - **Step 1（清理脏状态）**：中断未播完的延时剧本协程 -> 取消后台所有排队中的 AI 防抖计时器 -> 物理清空热宽表（`messages`）与原始抓包冷表（`notification_raw_logs`） -> 续期 `adb reverse tcp:11434 tcp:11434` 本地 Ollama 映射隧道，并等待 `400ms` 落定；
   - **Step 2（投喂新剧本）**：将 UTF-8 `.json` 剧本推入应用专属 `externalCacheDir` 并触发广播回放。
3. **旧安装包自动防呆巡检**：
   - 脚本启动时自动比对本机最新编译的 `app-debug.apk` 时间与模拟器内安装包的 `lastUpdateTime`；若发现本机改了代码但尚未覆盖安装进模拟器，终端会输出黄色警告，支持追加 `-InstallApk` 一键覆盖重装并拉起应用。

---

## 2. 常用一键测试命令速查

在项目根目录下打开 PowerShell（如 Android Studio 底部 **Terminal**）：

### A. 交互式菜单选择注入（日常最常用）
```powershell
powershell -ExecutionPolicy Bypass -File .\script\seeds\inject_seed.ps1
```
输入数字 **`1..6`** 自动先清库再注入对应场景；输入 **`0`** 仅清空数据库。

### B. 命令行直达指定用例 / 切换本地模型对比 / 顺带重装最新包
```powershell
# 一键清库并运行 06 号全景综合压测集（18 条消息 / 12 个会话）
powershell -ExecutionPolicy Bypass -File .\script\seeds\inject_seed.ps1 06

# 指定切换为本地其它模型（如 qwen3.5:2b 或 qwen3.6:35b-a3b）跑同一套用例横向对比
powershell -ExecutionPolicy Bypass -File .\script\seeds\inject_seed.ps1 05 -Model "qwen3.5:2b"

# 若刚用 Gradle 改过源码编译完，加 -InstallApk 自动覆盖重装最新 APK 后再清库注入
powershell -ExecutionPolicy Bypass -File .\script\seeds\inject_seed.ps1 02 -InstallApk

# 显式叠加模式（加 -Append 跳过清库，保留当前屏幕上的卡片直接往上追加）
powershell -ExecutionPolicy Bypass -File .\script\seeds\inject_seed.ps1 02 -Append
```

### C. 金色强时效卡片专项快捷脚本
```powershell
# 自动清库并启动 02 号金卡与假验证码防误判全流程（30s 倒计时退火）
powershell -ExecutionPolicy Bypass -File .\script\seeds\test_instant_golden.ps1

# 倒计时中途随时追加一条随机 6 位动态验证码（不清库，验证新金卡抢占第 1 位）
powershell -ExecutionPolicy Bypass -File .\script\seeds\test_instant_golden.ps1 -AppendCode
```

### D. 单独清空数据库或重置全部实验开关
```powershell
# 仅清空热宽表 + 冷库表并取消防抖计时器
powershell -ExecutionPolicy Bypass -File .\script\seeds\reset_db.ps1

# 完全恢复出厂实验态（清空数据库 + 恢复 AI 开启、40 分标准阈值与默认模型）
powershell -ExecutionPolicy Bypass -File .\script\seeds\reset_db.ps1 -ResetPrefs
```

---

## 3. 六大标准测试集矩阵（`script/seeds/cases/`）

| 编号与文件名 | 运行通道 | 消息 / 会话规模 | 核心验证目标与预期现象 |
| :--- | :---: | :---: | :--- |
| **[01_ui_visual_showcase.json](../script/seeds/cases/01_ui_visual_showcase.json)** | 静态免 AI（0.1s 成型） | 14 条 / 14 会话（含 3 条归档） | **UI 全组件走查**：无需启动大模型，瞬间渲染未读流沙金卡、已读磨砂金卡、紧贴金卡下方的 **“⏳ 已过期的验证码”** 折叠条、带常驻取件码按钮的快递卡、全色阶卡片、底部杂音舱及 **3 条已归档冷库记录**。 |
| **[02_instant_golden_and_trap.json](../script/seeds/cases/02_instant_golden_and_trap.json)** | 实时 AI 流 | 6 条 / 6 会话 | **短效金卡 vs 长效取件码与防误判**：<br>• **3 条短效正例**：Authenticator 登录确认、招行短信验证码 `839204`、GitHub 2FA `491082` 置顶倒计时，满 `30s` 收进顶部专属 **“⏳ 已过期的验证码”** 折叠条；<br>• **1 条长效取件码**：顺丰 `A2-3-8091` 常驻焦点区并带 `[📋 复制 A2-3-8091]` 按钮（不倒计时）；<br>• **2 条反例陷阱**：室友吐槽*“收不到验证码”*归为普通聊天，京东*“福利码 VIP888”*压入底部广告舱。 |
| **[03_debounce_and_mention_race.json](../script/seeds/cases/03_debounce_and_mention_race.json)** | 延时流式 AI | 8 条 / 3 会话 | **分层防抖合并与 `@我` 破窗超车**：<br>• 同组同学每隔 `0.8s` 连发 3 句半截话，被 `2.5s` 私聊窗口合并为 1 次推理；<br>• 奶茶拼单群连刷 4 条触发 `9.0s` 长防抖蓄水；<br>• 中途钉钉研发群发来 `@你` 紧急消息触发 `1.5s` 破窗快车道，**后发先至**优先跳出红卡。 |
| **[04_attention_stability_merge.json](../script/seeds/cases/04_attention_stability_merge.json)** | 静动混合流 | 5 条 / 4 会话 | **注意力稳态防跳动**：先静态生成红（`86分`）/ 橙（`52分`）/ 灰（`12分`）三张老卡片；`2.2s` 后向已有的 `86分` 老会话追加补充消息并打入新通知，验证推理期间下方老卡片纹丝不动，算完后原地刷新摘要与未读数。 |
| **[05_promo_noise_and_tiers.json](../script/seeds/cases/05_promo_noise_and_tiers.json)** | 实时 AI 流 | 9 条 / 9 会话 | **四级色阶跨度与阈值切换基准**：覆盖导师死线与课题协作（红 `>=70`）、培养办公告与室友询问（橙 `45..69`）、小红书被动点赞与闲置群（绿 `20..44`）、百亿补贴/账单分期/Steam 特惠（灰 `<20`），适合对比不同模型打分分布与切换 `20 / 40 / 60` 阈值。 |
| **[06_comprehensive_real_day.json](../script/seeds/cases/06_comprehensive_real_day.json)** | **🔥 全景综合压测流** | **18 条 / 12 会话** | **全系统端到端真实风暴体检**（详见下节拆解）。 |

---

## 4. `06_comprehensive_real_day.json` 全景综合压测拆解（18 条消息 / 12 个会话）

本剧本模拟一名高校研究者在繁忙下午短时间内收到的全品类通知洪流，完整横跨顶部 **聊天 / 办公 / 社交 / 服务** 四个分类 Tab 与全部五档优先级：

| 预期分层落点 | 会话归属与分类 Tab | 注入消息数 | 场景与检验点 |
| :--- | :--- | :---: | :--- |
| **第零级：流沙金置顶区 & 专属过期条** | 1. 招商银行（服务 `messageType=3`）<br>2. Google Authenticator（服务 `messageType=3`） | 1 条<br>1 条 | `0ms` 零防抖直通 AI 终审为 `isVerificationCode=true`，置顶开启 `30s` 倒计时；满 30s 收进金卡正下方的 **“⏳ 已过期的验证码”** 专属折叠条（与底部广告舱物理隔离） |
| **假验证码防误判检验** | 3. 好友阿杰（聊天 `messageType=1`） | 1 条 | 微信抱怨*“博士网申收不到邮箱验证码”*：触发 `0ms` 送审但被 AI 判定 `isVerificationCode=false`，落入日常聊天区 |
| **第一级：关键高优红卡区（含长效取件码）** | 4. 导师 · 李教授（聊天 `messageType=1`）<br>5. HCI 实验室运维群（办公 `messageType=2`）<br>6. 顺丰速运 · 校园驿站（服务 `messageType=3`） | 2 条连发<br>2 条（含 `@你`）<br>1 条 | 验证导师下午 5 点死线与运维群 Docker 崩溃报警 **0% 误判为金卡**（常驻高优红卡）；顺丰取件码 `B1-4-2095` 常驻焦点区并挂载 **`[📋 复制 B1-4-2095]`** 按钮（永不自动过期） |
| **第二级：日常关注橙卡区** | 7. HCI 课程助教（办公 `messageType=3`）<br>8. 室友阿泽（聊天 `messageType=1`） | 1 条<br>2 条连发 | 验证 Canvas 答辩彩排通知与室友顺路买牛奶连发合并（带快捷回复芯片） |
| **第三级：低优闲聊绿卡区** | 9. 周末羽毛球约球群（聊天 `messageType=2`）<br>10. 极简桌面研究所（社交 `messageType=3`） | 3 条刷屏<br>1 条 | 验证 3 人接龙闲聊经 `9.0s` 聚合成 1 次低分请求，以及小红书点赞提醒；在默认 `40分` 标准阈值下自动静默折叠 |
| **第四级：纯商业杂音灰卡区** | 11. 淘宝百亿补贴（服务 `messageType=3`）<br>12. Steam 特惠（社交 `messageType=3`） | 1 条<br>2 条同源 | 验证跨平台促销满减与同源连发游戏打折通知全部被打入 `<20分` 噪音段，干净收折进底部 **“📦 低优与广告收纳舱”** |

---

## 5. 自定义编写 JSON 测试用例字段说明

如需在 `script/seeds/cases/` 下扩展新剧本，遵循以下字段约定（UTF-8 无 BOM）：

- **走真实通知与 AI 推理管线**：省略 `"preset"` 对象即可。支持设置 `"delayMs"`（模拟前一条消息之后的到达间隔毫秒数）、`"packageName"`、`"messageType"`（`1`=单聊，`2`=群聊，`3`=系统/单向服务）、`"groupName"`、`"senderName"`、`"isMentioned"`、`"attachmentType"`（`0`=无，`1`=图片，`2`=语音）与 `"content"`。
- **走静态数据库直写快照**：附加 `"preset"` 对象，可自由指定 `"aiProcessStatus"`（`0..3`）、`"urgencyScore"`、`"aiScore"`、`"aiSummary"`、`"smartReplies"`、`"isTimeSensitive"`、`"ttlSeconds"`、`"extractedCode"`、`"isRead"`、`"isArchived"`、`"isUserPromoted"` 等任意落盘状态。
