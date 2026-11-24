# InBoxZero 线上云端 API 双适配器、三合一账户探针与令牌桶限流规范

> **文档定位**：详细记录线上云端 API 的二级控制台存储架构、「发送方言 + 接收清洗」双 Adapter 跨厂商兼容规则、三合一确定性账户计费等级探针（告别盲猜）以及无碰撞令牌桶（Token-Bucket）工业级限流与退避重试机制。

---

## 1. 界面分层与本机安全沙盒持久化

1. **人机工效分层**：
   - **设置主页**（[AiModelEndpointPanel.kt](../app/src/main/java/com/example/inboxzero/ui/components/settings/AiModelEndpointPanel.kt)）：仅保留「已验证云端配置下拉框 + `[⚙ 管理配置]` 入口 + [EndpointHealthStatusBar.kt](../app/src/main/java/com/example/inboxzero/ui/components/settings/EndpointHealthStatusBar.kt)（在线延迟 / 账户等级徽章 / `[↻ 测活]`）」，日常切换零视觉干扰。
   - **独立二级管理控制台**（[CloudApiConsoleScreen.kt](../app/src/main/java/com/example/inboxzero/ui/screens/settings/CloudApiConsoleScreen.kt) & [CloudProfileEditorCard.kt](../app/src/main/java/com/example/inboxzero/ui/components/settings/cloud/CloudProfileEditorCard.kt)）：集中承载 6 类服务商（Google Gemini、DeepSeek、阿里云百炼 Qwen、SiliconFlow、OpenAI、自定义兼容接口）的新增、脱敏展示（`AIza••••yjcA`）、代理地址覆盖、`[↻ 拉取模型]` 与 `[⚡ 验证连通并保存]`。
2. **本机私有落盘与通道严格隔离**：
   - 所有 [CloudApiProfile](../app/src/main/java/com/example/inboxzero/data/model/CloudApiModels.kt) 经纯 Kotlin JSON 序列化保存在本机 `Context.MODE_PRIVATE` 的 `SharedPreferences` 中，严禁写入代码库或日志；重启重载时自动将瞬态 `CHECKING` 归位为 `IDLE`。
   - 当算力通道选为 `CLOUD_API` 且尚未配置任何档案时，`AiConfigProvider` 返回哨兵地址 `UNCONFIGURED_CLOUD_SENTINEL_URL`，管线在 `0ms` 内直接走离线兜底策略，绝不暗中回连本地电脑 Ollama。

---

## 2. 双 Adapter 跨厂商协议解耦架构（`core/ai/adapter/`）

[OpenAiCompatibleClient.kt](../app/src/main/java/com/example/inboxzero/core/ai/client/OpenAiCompatibleClient.kt) 仅负责纯粹的 HTTP 传输，厂商方言与报文清洗完全交由两个零 Android SDK 依赖的纯 Kotlin 适配器处理：

### 2.1 发送侧适配器：[ApiModelRequestAdapter.kt](../app/src/main/java/com/example/inboxzero/core/ai/adapter/ApiModelRequestAdapter.kt)
根据所选模型标识自动匹配三类思考链与采样方言（`resolveRequestSpec`）：

| 方言分类 | 命中模型家族 | 出站参数策略 | 设计目的 |
| :--- | :--- | :--- | :--- |
| **`HYBRID_DISABLE_THINKING`**<br>（可控混合思考） | `gemini-flash-latest`、`gemini-flash-lite-latest`、`gemini-3*-flash*`、`gemini-2.5-flash*`、`qwen3*`、`qwq` | 注入 `"reasoning_effort": "none"`（初代 `qwen3` 同步附加 `/no_think` 软标签），`max_tokens = 768`，启用 `json_object` | 关闭通知分级不需要的冗长思考链，使响应时延从数秒压降至 `~0.5s - 1.0s` |
| **`MANDATORY_REASONING`**<br>（强制深思考推理） | • `gemini-pro-latest` / `gemini-2.5-pro` / `gemini-3*-pro*`<br>• `deepseek-reasoner` / `deepseek-r1`<br>• OpenAI `o1` / `o3` / `o4-mini` | 严禁注入关思考参数；输出上限自动扩容至 **`2048`** 防思考链耗尽配额截断 JSON；对 `deepseek-reasoner` 预先免除不支持的 `temperature` 与 `response_format`；对 OpenAI `o` 系列自动切换为 `max_completion_tokens` | 一次性发出合法请求体，消除首次 `HTTP 400` 报错重试往返开销 |
| **`STANDARD_DIRECT`**<br>（常规非思考对话） | `deepseek-chat`、`deepseek-flash`、`qwen-plus/max/turbo`、`gpt-4o*`、`llama3.1` 等 | `temperature = 0.15`、`max_tokens = 640`、`response_format = json_object` | 紧凑稳定直出结构化评分 JSON |

> **通用兼容兜底**：若第三方代理网关对扩展字段返回非鉴权类 `HTTP 400`，客户端自动调用 `enforceExtendedParams = false` 剥离全部扩展约束无缝重试一次。

### 2.2 接收侧清洗器：[ApiModelResponseSanitizer.kt](../app/src/main/java/com/example/inboxzero/core/ai/adapter/ApiModelResponseSanitizer.kt)
1. **远端 `/models` 清单清洗与推荐置顶**：
   - 自动剥离 Google Gemini 返回的 `models/` 前缀；
   - 全量剔除生图（`imagen`、`-image`、`nano-banana`、`dall-e`、`wanx`、`flux`）、视频/世界模型（`veo`、`sora`、`genie-`）、语音/实时流（`whisper`、`tts`、`native-audio`、`-live`、`lyria`）、动作/判别专用端（`decision`、`computer-use`、`robotics`、`deep-research`、`customtools`）、向量重排（`embed`、`bge-`、`rerank`）及审核模型；
   - 对大列表自动将全账号通用的长青别名（如 `gemini-flash-latest`、`gemini-flash-lite-latest`、`deepseek-chat`）置顶在旧代受限模型之前。
2. **推理正文清洗**：剥离 `<think>...</think>` 块、孤立 `</think>` 前缀与 Markdown 代码块围栏，容错解析同义键名与字符串分值。
3. **异构错误码语义归一化**：精准区分 `401/403`（含 Gemini 特殊 `400 API_KEY_INVALID`）密钥无效、`402` 账户欠费、`404`（含 `no longer available to new users`）所选模型停用、`429` 频率限制与 `503` 共享算力池瞬时高负载。

---

## 3. 三合一确定性账户等级探针（告别启发式盲猜）

为彻底避免“盲猜账号是否付费导致冲爆免费配额”，[CloudAccountTierProber.kt](../app/src/main/java/com/example/inboxzero/core/ai/adapter/CloudAccountTierProber.kt) 在「⚡ 验证连通并保存」与「↻ 测活」阶段按厂商能力执行三级确定性探测，并将结果持久化为 `CloudAccountTier`：

| 探针层级 | 适用服务商 | 探测接口与判定标准 | 输出等级与附加保护 |
| :---: | :--- | :--- | :--- |
| **第一级：<br>官方原生账单探针** | **DeepSeek 官方**<br>**SiliconFlow** | • DeepSeek：`GET /user/balance` 核验 `topped_up_balance` 与 `total_balance`<br>• SiliconFlow：`GET /v1/user/info` 核验 `chargeBalance` 与 `totalBalance` | • 真实充值余额 `> 0` ➔ **`PAID_COMMERCIAL`（商业满速）**<br>• 仅含赠送体验金 ➔ **`FREE_RESTRICTED`（免费节流）**<br>• 总可用余额 `<= 0` ➔ 直接拦截并标红 **「账户余额不足」** |
| **第二级：<br>标准响应头探针** | **OpenAI**<br>及标准商业网关 | 解析 HTTP 响应头 `x-ratelimit-limit-requests` / `x-ratelimit-limit-rpm` | • `>= 60 RPM` ➔ **`PAID_COMMERCIAL`**<br>• `1 .. 59 RPM` ➔ **`FREE_RESTRICTED`**（并按真实 `RPM - 1` 动态设定精确放行间隔） |
| **第三级：<br>零对话损耗门禁探针** | **Google Gemini**<br>(AI Studio) | 向 Free Tier 硬编码配额为 `limit: 0` 的付费专属模型 `models/gemini-3-pro-image:generateContent` 发送 1-Token 纯文本模态探针（配额按模型独立统计，**0 对话 RPM 损耗、不生成图片**） | • 返回 `429` 且含明确 `FreeTier` 指纹 ➔ 100% 实锤 **`FREE_RESTRICTED`**<br>• 跨过 `limit: 0` 门禁（不含 `FreeTier`）➔ 100% 实锤 **`PAID_COMMERCIAL`** |
| **默认稳态回退** | 阿里云百炼 / 自定义无头代理 | 无公开查账接口且未返回限流头（若运行期 429 暴露 `FreeTier` 则自动降级锁定） | **`STANDARD_UNVERIFIED`**（稳健 3 路并发，不盲目超频） |

> **强制保存真握手守门员**：在 `verifyCloudEndpointAndModel` 中，即使所选模型出现在 `/models` 目录里，也**强制执行一次真实的 `/chat/completions` 极简握手（~10 Token）**，当场识破并拦截如 `gemini-2.5-flash-lite` 等“目录保留但对新注册账号返回 404 禁用”的模型。

---

## 4. 确定性并发分配、无碰撞令牌桶与阶梯退避

[AiAnalysisCoordinator.kt](../app/src/main/java/com/example/inboxzero/core/ai/scheduler/AiAnalysisCoordinator.kt) 的 `DynamicConcurrencyGate` 与 [ApiModelRequestAdapter.kt](../app/src/main/java/com/example/inboxzero/core/ai/adapter/ApiModelRequestAdapter.kt) 的 `reserveDispatchDelayMillis` 协同驱动流量分配：

1. **`PAID_COMMERCIAL`（商业满速）**：
   - 固定开放 **`6` 路高并发**，发射预约延迟恒为 **`0 ms`**，十余个并发会话可在数秒内并排清空。
2. **`FREE_RESTRICTED`（免费节流 —— 无碰撞令牌桶 Token-Bucket Pacer）**：
   - 限制为 **`2` 路并发** + **容量为 `3` 的突发令牌桶**：
     - **日常零星通知零延迟**：闲时桶内满载 `3` 个突发令牌，日常同时收到 1~3 条消息 **`0 ms` 瞬发**；
     - **批量风暴错峰防 429**：当压测或早高峰一次性涌入十余条消息耗尽突发令牌后，适配器按默认 `5,500 ms`（`~10.9 RPM`）为后续请求依次预约**严格单调递增、互不重叠的未来发射时间槽**（`+5.5s`、`+11.0s`、`+16.5s`...），从源头避免触发 429 惩罚并杜绝多协程同时苏醒踩踏。
3. **`STANDARD_UNVERIFIED`（标准稳态）**：
   - 固定 **`3` 路并发**，`0 ms` 延迟。
4. **瞬时拥塞三轮阶梯退避重试**：
   - 遇到确定性错误（`401` 密钥无效、`402` 余额不足、`404` 模型停用）：**`0` 重试**立即快速失败并精准更新状态灯；
   - 遇到云端共享池 `503 高负载繁忙` 或跨轮 `429 限流`：支持最多 **3 轮阶梯式指数退避**（`1.8s -> 3.6s -> 6.0s` 或遵循服务端 `Retry-After`），且状态灯归入温和琥珀色「算力繁忙或触发限流」，绝不误报为红灯密钥失效。
