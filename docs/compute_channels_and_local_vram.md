# InBoxZero 多通道算力切换、局域网寻机与本地显存保护规范

> **文档定位**：完整记录设置页「AI 推理与模型」算力底座的四通道环境自适应裁剪、中心磁吸胶囊拨轮交互、局域网三层零显存寻机以及本机 Ollama 任务前显存清场防 OOM 机制。云端 API 协议适配与限流详见 [cloud_api_adapters_and_rate_limiting.md](./cloud_api_adapters_and_rate_limiting.md)。

---

## 1. 四大算力连接通道与环境自适应裁剪

定义于 [AiEngineConfig.kt](../app/src/main/java/com/example/inboxzero/core/ai/config/AiEngineConfig.kt) 的 `AiEndpointChannel` 枚举共包含四个独立算力通道：

| 通道枚举 | 界面名称 | 目标端点地址 | 默认可见设备环境（非开发者模式） | 典型适用场景 |
| :--- | :--- | :--- | :---: | :--- |
| **`EMULATOR_DIRECT`** | 模拟器直连 | `http://10.0.2.2:11434/v1` | Android 模拟器（默认首选） | 开发机模拟器穿透虚拟网卡直连宿主机 Ollama，不受 `adb reverse` 重装掉线影响 |
| **`USB_TUNNEL`** | USB 隧道 | `http://127.0.0.1:11434/v1` | 仅开启开发者模式可见 | 研究者真机通过 USB 线配合 [connect_usb_tunnel.ps1](../script/connect_usb_tunnel.ps1)（`adb reverse tcp:11434 tcp:11434`）零延迟调用电脑显卡 |
| **`LAN_WIFI`** | 局域网 | `http://<PC_LAN_IP>:11434/v1` | 物理真机 | 拔掉数据线后，真机与电脑处于同一 Wi-Fi / 校园网子网无线调用宿主机 Ollama |
| **`CLOUD_API`** | 线上 API | 各云端服务商 HTTPS 端点 | 物理真机（默认首选）+ 模拟器 | 脱离本地电脑独立运行，调用 DeepSeek / Gemini / Qwen / SiliconFlow / OpenAI 等云端算力 |

### 环境裁剪与开发者模式开关
- **默认降噪裁剪**（`AiEndpointConfig.visibleEndpointChannels`，`showAllDebug = false`）：
  - **模拟器环境**：仅展示 `[模拟器直连 (默认), 线上 API]`（隐藏在模拟器内无意义的 `USB 隧道` 与虚拟 NAT `局域网`）；
  - **物理真机环境**：仅展示 `[线上 API (默认), 局域网]`（隐藏真机无法路由的 `模拟器直连` 以及普通受试者无法独立配置的 `USB 隧道`）。
- **开发者模式强制全显**：在「设置 → 实验数据与存储」中确认开启 **「开发者模式」** 后，解除环境裁剪展示全部 4 个通道（并同步解锁含明文的原始排障诊断包导出，详见 [developer_mode_and_data_export.md](./developer_mode_and_data_export.md)）；关闭开发者模式时若原选中通道被隐藏，`resolveVisibleChannel` 自动平滑收敛回当前环境默认首选通道。

---

## 2. 中心磁吸缩放胶囊拨轮与同构极简面板

1. **上下合舱一体化布局**（[AiModelEndpointPanel.kt](../app/src/main/java/com/example/inboxzero/ui/components/settings/AiModelEndpointPanel.kt)）：
   算力来源拨轮与下方模型选择器合并在同一内聚子舱中，所有通道在主页均保持 **「模型选择框 + 单行活性状态栏」** 的两行同构高度，切换算力时界面零跳变。
2. **实心主色缩放拨轮**（[CenterSnapWheelPicker.kt](../app/src/main/java/com/example/inboxzero/ui/components/shared/carousels/CenterSnapWheelPicker.kt)）：
   - **视觉排他焦点**：居中激活项渲染为 `1.0x` 莫兰迪通道主色实心胶囊（白字加粗 + 微阴影 + 底部锚点圆点）；两侧待选项退居为 `0.72x` 浅描边小胶囊并带 `4.5dp` 弧线下沉；
   - **手势边界吸收**：内建水平 `NestedScrollConnection` 拦截消费拨轮边缘余量滑动，防止左右拨动算力时误触发外层 `MainScaffold` 翻页到「统计」Tab；
   - **状态收敛同步**：基于 `rememberUpdatedState` 与 `!pagerState.isScrollInProgress to pagerState.currentPage` 双向对齐，杜绝快速点按或惯性轻扫后拨轮中心项与下方表单不同步的问题。

---

## 3. 本机 / 局域网零显存模型发现与 Android 17 权限适配

1. **零显存对话模型清单拉取**（[OpenAiCompatibleClient.kt](../app/src/main/java/com/example/inboxzero/core/ai/client/OpenAiCompatibleClient.kt) -> `fetchAvailableChatModels`）：
   - 仅请求轻量元数据接口 `GET /v1/models`（绝不向 `/chat/completions` 发送测试推理包），**0 MB 显存占用**；
   - 经 [ApiModelResponseSanitizer.kt](../app/src/main/java/com/example/inboxzero/core/ai/adapter/ApiModelResponseSanitizer.kt) 自动过滤 `embed`、`bge-`、`rerank`、`whisper`、`tts` 等非对话工具模型；
   - **幽灵模型自愈**（[UserPreferenceSettings.kt](../app/src/main/java/com/example/inboxzero/data/local/UserPreferenceSettings.kt) -> `updateCachedLocalModels`）：若电脑端通过 `ollama rm` 删除了此前选中的模型，手机端刷新后自动切换至最新可用列表第 1 项。
2. **Android 17 (`API 37+`) 本地子网运行时权限**：
   - Android 17 内核对访问 `10.0.2.2` 及 `192.168.x.x` 私有网段新增了运行时危险权限 `android.permission.ACCESS_LOCAL_NETWORK`；
   - 已在 `AndroidManifest.xml` 声明，并在切换至 `模拟器直连` 或 `局域网` 通道时由 `MainActivity` 与 `SettingsScreen` 按需动态拉起授权弹窗。
3. **局域网三层自动寻机**（[LanOllamaScanner.kt](../app/src/main/java/com/example/inboxzero/core/ai/discovery/LanOllamaScanner.kt)）：
   - **第一层（记忆秒连，`~15ms`）**：优先探测上次成功连接并持久化的 `savedLanBaseUrl`；
   - **第二层（同网段并发雷达，`~400ms`）**：枚举手机 `LinkProperties` 获取真实 Wi-Fi IPv4（自动跳过 `10.0.2.x` 模拟器虚拟网段），以 `48` 路协程并发扫描同 `/24` 网段 `253` 个邻居的 `11434` 端口并拉取模型表；若实验室同一 Wi-Fi 存在多台算力主机，自动浮现主机切换下拉框；
   - **第三层（纯数字 IP 简写兜底）**：点击 `[手动 IP]` 支持直接输入如 `192.168.31.222`，自动补全为 `http://192.168.31.222:11434/v1` 直连并记忆。

---

## 4. 任务前显存清场哨兵（防多模型重叠 OOM）

针对单张消费级显卡在切换不同本地大模型（例如从 22GB 的 `qwen3.6:35b-a3b` 切换至 `llama3.1:latest`）或外部终端残留驻留模型时极易发生的显存溢出（VRAM OOM），系统在 [AiAnalysisCoordinator.kt](../app/src/main/java/com/example/inboxzero/core/ai/scheduler/AiAnalysisCoordinator.kt) 与 [UrgencyScoringPipeline.kt](../app/src/main/java/com/example/inboxzero/core/ai/pipeline/UrgencyScoringPipeline.kt) 中实施双重保护：

1. **单路硬件串行锁（`localGpuSemaphore = Semaphore(1)`）**：凡判定 `endpoint.isLocalOrLanEndpoint == true`，强制限制为全局单路串行推理。
2. **任务前显存巡检与同步驱逐（`prepareCleanLocalVramForTask`）**：
   - 每次本地/局域网推理发车前，先请求 `GET /api/ps` 查询当前实际驻留在显存中的所有模型；
   - **热缓存保持**：若显存为空或仅驻留即将使用的目标模型（忽略 `:latest` 归一化差异），`~3ms` 直接放行，完整保留热启动速度；
   - **异构模型同步清场**：若发现任何非目标模型驻留显存，先同步发送 `POST /api/generate {"model": "<foreign>", "keep_alive": 0}` 并阻塞等待服务端完成页表解绑返回 `200 OK` 后，再发起目标模型的推理请求，彻底根除双模型显存踩踏。
