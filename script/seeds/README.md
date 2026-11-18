# InboxZero 远程测试数据注入工具箱 (`script/seeds`)

本目录用于在 Windows 开发机上通过 Android Studio 自带的 `adb` 向运行中的 **Debug 版 InboxZero** 实时投喂测试用例或清空重置数据库，**无需重装 App、无需 Root 权限、正式版 Release 打包时自动物理剔除调试接收器**。

---

## 1. 快速上手命令

在项目根目录或 `script/seeds` 目录下打开终端（如 Android Studio 底部的 **Terminal**）：

### A. 交互式菜单选择注入（最直观）
```powershell
powershell -ExecutionPolicy Bypass -File .\script\seeds\inject_seed.ps1
```
输入对应数字（`1..6`）即可注入对应场景；输入 `0` 清空数据库。

### B. 命令行一键指定用例注入（适合反复对比模型）
```powershell
# 注入 02 号 AI 评分基准集（自动匹配编号或文件名前缀），并在注入前清空旧库、指定使用 llama3.1:latest
powershell -ExecutionPolicy Bypass -File .\script\seeds\inject_seed.ps1 02 -Clear -Model "llama3.1:latest"

# 切换为 qwen3.5:2b 重跑完全相同的 02 号基准集对比效果与耗时
powershell -ExecutionPolicy Bypass -File .\script\seeds\inject_seed.ps1 02 -Clear -Model "qwen3.5:2b"
```

### C. 一键清空与重置数据库
```powershell
# 仅清空热宽表 + 冷库表，并取消排队中的防抖计时器
powershell -ExecutionPolicy Bypass -File .\script\seeds\reset_db.ps1

# 完全重置（清空数据库 + 将实验开关、40分标准阈值、默认模型全部恢复初始状态）
powershell -ExecutionPolicy Bypass -File .\script\seeds\reset_db.ps1 -ResetPrefs
```

---

## 2. `cases/` 预设测试用例说明

| 文件名 | 通道模式 | 测试目标说明 |
| :--- | :---: | :--- |
| `01_ui_full_showcase.json` | 静态快照 | 跳过大模型推理，瞬间写入全色阶、3D未读 vs 磨砂已读、顶部待处理块、人工提权、杂音舱与已归档记录，用于快速检查 UI。 |
| `02_ai_scoring_benchmark.json` | 实时 AI 流 | 8 条覆盖高/中/低/噪音与模糊语境的代表性通知，走完整防抖与本地 Ollama 推理，用于对比 `llama3.1:latest` 与 `qwen3.5:2b`。 |
| `03_system_instant_0ms.json` | 实时 AI 流 | 银行验证码与驿站取件码（`messageType = 3`），验证 **0ms 零防抖立即触发 AI 分析**。 |
| `04_private_chat_debounce.json` | 延时连发流 | 模拟同一好友每隔 `0.9s` 连发 3 句分段短话，验证 **2.5s 私聊防抖窗口** 将 3 条合并为 1 次模型请求。 |
| `05_group_spam_and_mention.json` | 延时连发流 | 模拟闲聊群刷屏（触发 **9.0s 长防抖**）期间，工作群突然有人 `@你`（触发 **1.5s 破窗快车道** 优先完成分析）。 |
| `06_incremental_old_session.json` | 混合双轨 | 先写入已评 `88分` 的红色老卡片，停顿 `2.5s` 后追加新消息进入顶部进度块，验证**“老卡片纹丝不动，新消息算完无缝合并”**。 |

---

## 3. 自定义编写新测试用例格式

你可以直接在 `cases/` 下新建或修改任意 `.json` 文件（UTF-8 编码）：
- **不写 `"preset"` 字段**：走**真实通知流**（进入顶部待处理进度块 -> 动态防抖 -> 请求本地 Ollama / 云端 API -> 自动回填落盘）。
- **携带 `"preset"` 字段**：走**静态直写库**（直接按你指定的 `urgencyScore`、`aiSummary`、`isRead` 等状态落盘）。
- **`"delayMs"`**：发送该条消息前等待的毫秒数（用于模拟真人连续打字间隔）。
