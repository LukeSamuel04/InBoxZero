package com.example.inboxzero.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.inboxzero.BuildConfig
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.config.DegradedRecoveryBatchLimit
import com.example.inboxzero.core.ai.config.DegradedRecoveryWindow
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.data.model.CloudAccountTier
import com.example.inboxzero.data.model.CloudApiProfile
import com.example.inboxzero.data.model.EndpointHealthStatus
import com.example.inboxzero.ui.theme.AppLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/**
 * InboxZero 全局用户偏好与实验参数磁盘持久化管家
 *
 * 核心职责：
 * 1. 使用 Android 原生 SharedPreferences 将设置项物理写入手机闪存，杀后台/重启手机绝不丢失；
 * 2. 缓存最近一次从本机 Ollama 动态扫描到的真实可用对话模型列表，当旧模型在电脑端被删除时自动回退自愈。
 */
class UserPreferenceSettings(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        "inboxzero_user_prefs",
        Context.MODE_PRIVATE
    )

    // --- 1. 界面语言 (ZH / EN / SV) ---
    private val _language = MutableStateFlow(loadLanguage())
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    private fun loadLanguage(): AppLanguage {
        val savedName = prefs.getString(KEY_LANGUAGE, AppLanguage.ZH.name) ?: AppLanguage.ZH.name
        return runCatching { AppLanguage.valueOf(savedName) }.getOrDefault(AppLanguage.ZH)
    }

    fun setLanguage(newLanguage: AppLanguage) {
        _language.value = newLanguage
        prefs.edit().putString(KEY_LANGUAGE, newLanguage.name).apply()
    }

    // --- 2. 深色模式 ---
    private val _isDarkMode = MutableStateFlow(loadDarkMode())
    val isDarkMode: StateFlow<Boolean?> = _isDarkMode.asStateFlow()

    private fun loadDarkMode(): Boolean? {
        return if (prefs.contains(KEY_DARK_MODE)) {
            prefs.getBoolean(KEY_DARK_MODE, false)
        } else null
    }

    fun setDarkMode(enabled: Boolean) {
        _isDarkMode.value = enabled
        prefs.edit().putBoolean(KEY_DARK_MODE, enabled).apply()
    }

    // --- 3. 适老大字与加粗档位索引 (0: 1.0x, 1: 1.2x, 2: 1.35x) ---
    private val _fontScaleIndex = MutableStateFlow(prefs.getInt(KEY_FONT_SCALE_INDEX, 0))
    val fontScaleIndex: StateFlow<Int> = _fontScaleIndex.asStateFlow()

    fun setFontScaleIndex(index: Int) {
        _fontScaleIndex.value = index
        prefs.edit().putInt(KEY_FONT_SCALE_INDEX, index).apply()
    }

    // --- 4. AI 混合紧急度引擎总开关 ---
    private val _isAiEngineEnabled = MutableStateFlow(prefs.getBoolean(KEY_AI_ENGINE, true))
    val isAiEngineEnabled: StateFlow<Boolean> = _isAiEngineEnabled.asStateFlow()

    fun setAiEngineEnabled(enabled: Boolean) {
        _isAiEngineEnabled.value = enabled
        prefs.edit().putBoolean(KEY_AI_ENGINE, enabled).apply()
    }

    // --- 5. 开发者模式总开关（默认关闭：精简算力通道并强制禁止导出含隐私明文的诊断包）与当前激活通道 ---
    private val _isShowAllChannelsDebug = MutableStateFlow(
        prefs.getBoolean(KEY_DEVELOPER_MODE_ENABLED, false)
    )
    val isShowAllChannelsDebug: StateFlow<Boolean> = _isShowAllChannelsDebug.asStateFlow()
    val isDeveloperModeEnabled: StateFlow<Boolean> get() = isShowAllChannelsDebug

    private val _selectedEndpointChannel = MutableStateFlow(loadSelectedEndpointChannel())
    val selectedEndpointChannel: StateFlow<AiEndpointChannel> = _selectedEndpointChannel.asStateFlow()

    private fun loadSelectedEndpointChannel(): AiEndpointChannel {
        val defaultChannel = AiEndpointConfig.defaultEndpointChannel()
        val savedName = prefs.getString(KEY_SELECTED_ENDPOINT_CHANNEL, defaultChannel.name)
            ?: defaultChannel.name
        val parsed = runCatching { AiEndpointChannel.valueOf(savedName) }
            .getOrDefault(defaultChannel)
        return AiEndpointConfig.resolveVisibleChannel(
            selected = parsed,
            showAllDebug = _isShowAllChannelsDebug.value
        )
    }

    fun setSelectedEndpointChannel(channel: AiEndpointChannel) {
        val resolved = AiEndpointConfig.resolveVisibleChannel(
            selected = channel,
            showAllDebug = _isShowAllChannelsDebug.value
        )
        _selectedEndpointChannel.value = resolved
        prefs.edit().putString(KEY_SELECTED_ENDPOINT_CHANNEL, resolved.name).apply()
    }

    fun setShowAllChannelsDebug(enabled: Boolean) {
        _isShowAllChannelsDebug.value = enabled
        prefs.edit().putBoolean(KEY_DEVELOPER_MODE_ENABLED, enabled).apply()

        if (!enabled) {
            val coerced = AiEndpointConfig.resolveVisibleChannel(
                selected = _selectedEndpointChannel.value,
                showAllDebug = false
            )
            if (coerced != _selectedEndpointChannel.value) {
                _selectedEndpointChannel.value = coerced
                prefs.edit().putString(KEY_SELECTED_ENDPOINT_CHANNEL, coerced.name).apply()
            }
        }
    }

    fun setDeveloperModeEnabled(enabled: Boolean) = setShowAllChannelsDebug(enabled)

    // --- 5b. 国产 ROM 自启动与后台卡片锁定指引自查确认标记 ---
    private val _isKeepAliveGuideConfirmed = MutableStateFlow(
        prefs.getBoolean(KEY_KEEP_ALIVE_GUIDE_CONFIRMED, false)
    )
    val isKeepAliveGuideConfirmed: StateFlow<Boolean> = _isKeepAliveGuideConfirmed.asStateFlow()

    fun setKeepAliveGuideConfirmed(confirmed: Boolean) {
        _isKeepAliveGuideConfirmed.value = confirmed
        prefs.edit().putBoolean(KEY_KEEP_ALIVE_GUIDE_CONFIRMED, confirmed).apply()
    }

    /**
     * 获取或首次生成仅驻留本机的 256-bit 随机脱敏密钥（绝不随任何日志或导出包外发）：
     * 供 `STUDY_ANONYMIZED` 模式对会话主键、发送者、群组名与规则词条执行单向一致性 `HMAC-SHA256` 匿名化。
     */
    @Synchronized
    fun getOrCreateStudyAnonymizationSalt(): ByteArray {
        val existingHex = prefs.getString(KEY_STUDY_ANONYMIZATION_SALT, null)
            ?.trim()
            ?.takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
        if (existingHex != null) {
            return hexToBytes(existingHex)
        }

        val freshSalt = ByteArray(32)
        SecureRandom().nextBytes(freshSalt)
        val encodedHex = bytesToHex(freshSalt)
        prefs.edit().putString(KEY_STUDY_ANONYMIZATION_SALT, encodedHex).commit()
        return freshSalt
    }

    // --- 6. 本机动态可用模型缓存列表与当前激活模型 ---
    private val initialFallbackModels: List<String> = buildList {
        val fromCandidates = BuildConfig.AI_MODEL_CANDIDATES
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (BuildConfig.AI_DEFAULT_MODEL.isNotBlank()) {
            add(BuildConfig.AI_DEFAULT_MODEL.trim())
        }
        addAll(fromCandidates)
    }.distinct().ifEmpty { listOf("qwen3.6:35b-a3b") }

    private val _cachedLocalModels = MutableStateFlow(loadCachedLocalModels())
    val cachedLocalModels: StateFlow<List<String>> = _cachedLocalModels.asStateFlow()

    val availableAiModels: List<String>
        get() = _cachedLocalModels.value

    private val _selectedAiModel = MutableStateFlow(loadSelectedAiModel())
    val selectedAiModel: StateFlow<String> = _selectedAiModel.asStateFlow()

    private fun loadCachedLocalModels(): List<String> {
        val raw = prefs.getString(KEY_CACHED_LOCAL_MODELS, null)
        if (!raw.isNullOrBlank()) {
            val parsed = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (parsed.isNotEmpty()) return parsed
        }
        return initialFallbackModels
    }

    private fun loadSelectedAiModel(): String {
        val fallback = _cachedLocalModels.value.firstOrNull()
            ?: BuildConfig.AI_DEFAULT_MODEL.ifBlank { "qwen3.6:35b-a3b" }
        val saved = prefs.getString(KEY_SELECTED_AI_MODEL, fallback)?.trim()
        return if (!saved.isNullOrBlank()) saved else fallback
    }

    /**
     * 更新本机 Ollama 实时扫描到的对话模型清单：
     * 若此前选中的模型已在电脑端被删除，自动平滑切换至新列表第 1 个可用模型。
     */
    fun updateCachedLocalModels(models: List<String>) {
        val cleanList = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        _cachedLocalModels.value = cleanList
        prefs.edit().putString(KEY_CACHED_LOCAL_MODELS, cleanList.joinToString("\n")).apply()

        if (cleanList.isNotEmpty() && _selectedAiModel.value !in cleanList) {
            setSelectedAiModel(cleanList.first())
        }
    }

    fun setSelectedAiModel(modelName: String) {
        val trimmed = modelName.trim()
        if (trimmed.isEmpty()) return
        _selectedAiModel.value = trimmed
        prefs.edit().putString(KEY_SELECTED_AI_MODEL, trimmed).apply()
    }

    // --- 7. 局域网 Ollama 记忆主机地址与独立模型缓存 ---
    private val _savedLanBaseUrl = MutableStateFlow(
        prefs.getString(KEY_SAVED_LAN_BASE_URL, "")?.trim().orEmpty()
    )
    val savedLanBaseUrl: StateFlow<String> = _savedLanBaseUrl.asStateFlow()

    fun setSavedLanBaseUrl(baseUrl: String) {
        val clean = baseUrl.trim().trimEnd('/')
        _savedLanBaseUrl.value = clean
        prefs.edit().putString(KEY_SAVED_LAN_BASE_URL, clean).apply()
    }

    private val _cachedLanModels = MutableStateFlow(loadCachedLanModels())
    val cachedLanModels: StateFlow<List<String>> = _cachedLanModels.asStateFlow()

    private val _selectedLanModel = MutableStateFlow(loadSelectedLanModel())
    val selectedLanModel: StateFlow<String> = _selectedLanModel.asStateFlow()

    private fun loadCachedLanModels(): List<String> {
        val raw = prefs.getString(KEY_CACHED_LAN_MODELS, null)
        if (!raw.isNullOrBlank()) {
            val parsed = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyList()
    }

    private fun loadSelectedLanModel(): String {
        val fallback = _cachedLanModels.value.firstOrNull()
            ?: _selectedAiModel.value
        val saved = prefs.getString(KEY_SELECTED_LAN_MODEL, fallback)?.trim()
        return if (!saved.isNullOrBlank()) saved else fallback
    }

    fun updateCachedLanModels(models: List<String>) {
        val cleanList = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        _cachedLanModels.value = cleanList
        prefs.edit().putString(KEY_CACHED_LAN_MODELS, cleanList.joinToString("\n")).apply()

        if (cleanList.isNotEmpty() && _selectedLanModel.value !in cleanList) {
            setSelectedLanModel(cleanList.first())
        }
    }

    fun setSelectedLanModel(modelName: String) {
        val trimmed = modelName.trim()
        if (trimmed.isEmpty()) return
        _selectedLanModel.value = trimmed
        prefs.edit().putString(KEY_SELECTED_LAN_MODEL, trimmed).apply()
    }

    // --- 7B. 线上云端 API 档案私有持久化列表与当前激活档案 ID ---
    private val _savedCloudProfiles = MutableStateFlow(loadSavedCloudProfiles())
    val savedCloudProfiles: StateFlow<List<CloudApiProfile>> = _savedCloudProfiles.asStateFlow()

    private val _activeCloudProfileId = MutableStateFlow(loadActiveCloudProfileId())
    val activeCloudProfileId: StateFlow<String?> = _activeCloudProfileId.asStateFlow()

    private fun loadSavedCloudProfiles(): List<CloudApiProfile> {
        val raw = prefs.getString(KEY_SAVED_CLOUD_PROFILES, null)
        return CloudApiProfile.deserializeListFromJson(raw)
    }

    private fun loadActiveCloudProfileId(): String? {
        val profiles = _savedCloudProfiles.value
        if (profiles.isEmpty()) return null
        val savedId = prefs.getString(KEY_ACTIVE_CLOUD_PROFILE_ID, null)?.trim()
        return if (!savedId.isNullOrEmpty() && profiles.any { it.id == savedId }) {
            savedId
        } else {
            profiles.first().id
        }
    }

    fun getActiveCloudProfile(): CloudApiProfile? {
        val list = _savedCloudProfiles.value
        if (list.isEmpty()) return null
        val activeId = _activeCloudProfileId.value
        return list.firstOrNull { it.id == activeId } ?: list.first()
    }

    fun setActiveCloudProfileId(profileId: String?) {
        val list = _savedCloudProfiles.value
        val validId = when {
            list.isEmpty() -> null
            profileId != null && list.any { it.id == profileId } -> profileId
            else -> list.first().id
        }
        _activeCloudProfileId.value = validId
        prefs.edit().apply {
            if (validId != null) putString(KEY_ACTIVE_CLOUD_PROFILE_ID, validId)
            else remove(KEY_ACTIVE_CLOUD_PROFILE_ID)
        }.apply()
    }

    fun upsertCloudProfile(profile: CloudApiProfile, setAsActive: Boolean = false) {
        val current = _savedCloudProfiles.value
        val exists = current.any { it.id == profile.id }
        val nextList = if (exists) {
            current.map { if (it.id == profile.id) profile else it }
        } else {
            current + profile
        }
        _savedCloudProfiles.value = nextList
        val nextActiveId = if (setAsActive || _activeCloudProfileId.value == null || !exists) {
            profile.id
        } else {
            _activeCloudProfileId.value
        }
        _activeCloudProfileId.value = nextActiveId

        prefs.edit()
            .putString(KEY_SAVED_CLOUD_PROFILES, CloudApiProfile.serializeListToJson(nextList))
            .apply {
                if (nextActiveId != null) putString(KEY_ACTIVE_CLOUD_PROFILE_ID, nextActiveId)
            }
            .apply()
    }

    fun deleteCloudProfile(profileId: String) {
        val remaining = _savedCloudProfiles.value.filterNot { it.id == profileId }
        _savedCloudProfiles.value = remaining

        val nextActiveId = if (_activeCloudProfileId.value == profileId) {
            remaining.firstOrNull()?.id
        } else {
            _activeCloudProfileId.value?.takeIf { id -> remaining.any { it.id == id } }
                ?: remaining.firstOrNull()?.id
        }
        _activeCloudProfileId.value = nextActiveId

        prefs.edit()
            .putString(KEY_SAVED_CLOUD_PROFILES, CloudApiProfile.serializeListToJson(remaining))
            .apply {
                if (nextActiveId != null) putString(KEY_ACTIVE_CLOUD_PROFILE_ID, nextActiveId)
                else remove(KEY_ACTIVE_CLOUD_PROFILE_ID)
            }
            .apply()
    }

    fun updateCloudProfileHealth(
        profileId: String,
        status: EndpointHealthStatus,
        latencyMs: Long? = null,
        updatedTier: CloudAccountTier? = null,
        persistToDisk: Boolean = true
    ) {
        val current = _savedCloudProfiles.value
        if (current.none { it.id == profileId }) return

        val nextList = current.map { item ->
            if (item.id == profileId) {
                item.copy(
                    accountTier = updatedTier ?: item.accountTier,
                    healthStatus = status,
                    lastLatencyMs = latencyMs ?: if (status == EndpointHealthStatus.CHECKING) item.lastLatencyMs else null
                )
            } else {
                item
            }
        }
        _savedCloudProfiles.value = nextList
        if (persistToDisk && status != EndpointHealthStatus.CHECKING) {
            prefs.edit()
                .putString(KEY_SAVED_CLOUD_PROFILES, CloudApiProfile.serializeListToJson(nextList))
                .apply()
        }
    }

    // --- 8. 断网或模型不可达时的离线兜底策略 ---
    private val _offlineFallbackMode = MutableStateFlow(loadOfflineFallbackMode())
    val offlineFallbackMode: StateFlow<OfflineFallbackMode> = _offlineFallbackMode.asStateFlow()

    private fun loadOfflineFallbackMode(): OfflineFallbackMode {
        val saved = prefs.getString(KEY_OFFLINE_FALLBACK_MODE, OfflineFallbackMode.LOCAL_HEURISTIC.name)
            ?: OfflineFallbackMode.LOCAL_HEURISTIC.name
        return runCatching { OfflineFallbackMode.valueOf(saved) }
            .getOrDefault(OfflineFallbackMode.LOCAL_HEURISTIC)
    }

    fun setOfflineFallbackMode(mode: OfflineFallbackMode) {
        _offlineFallbackMode.value = mode
        prefs.edit().putString(KEY_OFFLINE_FALLBACK_MODE, mode.name).apply()
    }

    // --- 8B. 联网恢复自动补评时间范围 (6h / 12h / 24h [默认]) 与单次会话上限 (15 / 25 [默认] / 50) ---
    private val _degradedRecoveryWindow = MutableStateFlow(loadDegradedRecoveryWindow())
    val degradedRecoveryWindow: StateFlow<DegradedRecoveryWindow> = _degradedRecoveryWindow.asStateFlow()

    private fun loadDegradedRecoveryWindow(): DegradedRecoveryWindow {
        val saved = prefs.getString(KEY_DEGRADED_RECOVERY_WINDOW, DegradedRecoveryWindow.DEFAULT.name)
            ?: DegradedRecoveryWindow.DEFAULT.name
        return runCatching { DegradedRecoveryWindow.valueOf(saved) }
            .getOrDefault(DegradedRecoveryWindow.DEFAULT)
    }

    fun setDegradedRecoveryWindow(window: DegradedRecoveryWindow) {
        _degradedRecoveryWindow.value = window
        prefs.edit().putString(KEY_DEGRADED_RECOVERY_WINDOW, window.name).apply()
    }

    private val _degradedRecoveryBatchLimit = MutableStateFlow(loadDegradedRecoveryBatchLimit())
    val degradedRecoveryBatchLimit: StateFlow<DegradedRecoveryBatchLimit> = _degradedRecoveryBatchLimit.asStateFlow()

    private fun loadDegradedRecoveryBatchLimit(): DegradedRecoveryBatchLimit {
        val saved = prefs.getString(KEY_DEGRADED_RECOVERY_BATCH_LIMIT, DegradedRecoveryBatchLimit.DEFAULT.name)
            ?: DegradedRecoveryBatchLimit.DEFAULT.name
        return runCatching { DegradedRecoveryBatchLimit.valueOf(saved) }
            .getOrDefault(DegradedRecoveryBatchLimit.DEFAULT)
    }

    fun setDegradedRecoveryBatchLimit(batchLimit: DegradedRecoveryBatchLimit) {
        _degradedRecoveryBatchLimit.value = batchLimit
        prefs.edit().putString(KEY_DEGRADED_RECOVERY_BATCH_LIMIT, batchLimit.name).apply()
    }

    // --- 7. 自动折叠低优杂音开关 ---
    private val _isAutoFoldNoise = MutableStateFlow(prefs.getBoolean(KEY_AUTO_FOLD, true))
    val isAutoFoldNoise: StateFlow<Boolean> = _isAutoFoldNoise.asStateFlow()

    fun setAutoFoldNoise(enabled: Boolean) {
        _isAutoFoldNoise.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_FOLD, enabled).apply()
    }

    // --- 8. 广告折叠力度四档索引 (0: 轻度 ≥0.94, 1: 标准 ≥0.90 [默认], 2: 增强 ≥0.85, 3: 强力 ≥0.75) ---
    private val _thresholdIndex = MutableStateFlow(loadMigratedThresholdIndex())
    val thresholdIndex: StateFlow<Int> = _thresholdIndex.asStateFlow()

    private fun loadMigratedThresholdIndex(): Int {
        if (prefs.contains(KEY_FOLD_INTENSITY_INDEX_V2)) {
            return prefs.getInt(KEY_FOLD_INTENSITY_INDEX_V2, DEFAULT_THRESHOLD_INDEX)
                .coerceIn(0, MAX_THRESHOLD_INDEX)
        }
        val migrated = if (prefs.contains(KEY_LEGACY_THRESHOLD_INDEX)) {
            migrateLegacyThreeTierIndex(prefs.getInt(KEY_LEGACY_THRESHOLD_INDEX, 1))
        } else {
            DEFAULT_THRESHOLD_INDEX
        }
        prefs.edit().putInt(KEY_FOLD_INTENSITY_INDEX_V2, migrated).apply()
        return migrated
    }

    fun setThresholdIndex(index: Int) {
        _thresholdIndex.value = index.coerceIn(0, MAX_THRESHOLD_INDEX)
        prefs.edit().putInt(KEY_FOLD_INTENSITY_INDEX_V2, _thresholdIndex.value).apply()
    }

    /**
     * 当前自动折叠所要求的 AI 商业广告/营销号置信度门槛 (`0.94 / 0.90 / 0.85 / 0.75`)
     */
    fun getCurrentSpamFoldThreshold(): Float {
        return spamFoldThresholdForIndex(_thresholdIndex.value)
    }

    /**
     * 杂音折叠舱 (`NOISE_VAULT`) 的统一综合分数上界（所有非折叠常规会话保底 `>= 22`，仅确认折叠项落入 `< 20`）
     */
    fun getCurrentThresholdScore(): Int = NOISE_VAULT_SCORE_CEILING

    // --- 9. 全局触觉反馈开关 ---
    private val _isHapticEnabled = MutableStateFlow(prefs.getBoolean(KEY_HAPTIC, true))
    val isHapticEnabled: StateFlow<Boolean> = _isHapticEnabled.asStateFlow()

    fun setHapticEnabled(enabled: Boolean) {
        _isHapticEnabled.value = enabled
        prefs.edit().putBoolean(KEY_HAPTIC, enabled).apply()
    }

    companion object {
        const val NOISE_VAULT_SCORE_CEILING: Int = 20
        const val DEFAULT_THRESHOLD_INDEX: Int = 1
        const val MAX_THRESHOLD_INDEX: Int = 3

        /**
         * 广告折叠力度四档阈值映射（从左至右折叠范围单调递增）：
         * - 0 (`LIGHT` / 轻度): `0.94f`（仅折叠直球硬广）
         * - 1 (`STANDARD` / 标准，默认): `0.90f`（折叠全部商业广告、会员推销与标题党，保留正常资讯与账单）
         * - 2 (`ENHANCED` / 增强): `0.85f`（额外折叠品牌软广与导流专栏）
         * - 3 (`STRONG` / 强力): `0.75f`（最大力度收纳擦边营销与活动邀请，仍严守正事红线）
         */
        fun spamFoldThresholdForIndex(index: Int): Float = when (index) {
            0 -> 0.94f
            1 -> 0.90f
            2 -> 0.85f
            3 -> 0.75f
            else -> 0.90f
        }

        fun foldIntensityKeyForIndex(index: Int): String = when (index) {
            0 -> "LIGHT"
            1 -> "STANDARD"
            2 -> "ENHANCED"
            3 -> "STRONG"
            else -> "STANDARD"
        }

        /**
         * 旧版三档 (`0: 0.98, 1: 0.94, 2: 0.90`) 向新版四档平滑迁移：
         * - 旧版主动选过最保守档 (`0`) 的用户映射至新版 `0` (`轻度 0.94`)；
         * - 旧版默认档 (`1`) 与旧版 `0.90` 档 (`2`) 统一平滑对齐至新版默认推荐档 `1` (`标准 0.90`)。
         */
        fun migrateLegacyThreeTierIndex(legacyIndex: Int): Int = when (legacyIndex) {
            0 -> 0
            else -> DEFAULT_THRESHOLD_INDEX
        }

        private fun bytesToHex(bytes: ByteArray): String {
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append(HEX_DIGITS[v ushr 4])
                sb.append(HEX_DIGITS[v and 0x0F])
            }
            return sb.toString()
        }

        private fun hexToBytes(hex: String): ByteArray {
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                val hi = Character.digit(hex[i * 2], 16)
                val lo = Character.digit(hex[i * 2 + 1], 16)
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }

        private const val HEX_DIGITS = "0123456789abcdef"
        private const val KEY_LANGUAGE = "pref_language"
        private const val KEY_DARK_MODE = "pref_dark_mode"
        private const val KEY_FONT_SCALE_INDEX = "pref_font_scale_index"
        private const val KEY_AI_ENGINE = "pref_ai_engine_enabled"
        private const val KEY_DEVELOPER_MODE_ENABLED = "pref_developer_mode_enabled"
        private const val KEY_KEEP_ALIVE_GUIDE_CONFIRMED = "pref_keep_alive_guide_confirmed"
        private const val KEY_STUDY_ANONYMIZATION_SALT = "pref_study_anonymization_salt_hex"
        private const val KEY_SELECTED_ENDPOINT_CHANNEL = "pref_selected_endpoint_channel"
        private const val KEY_CACHED_LOCAL_MODELS = "pref_cached_local_models"
        private const val KEY_SELECTED_AI_MODEL = "pref_selected_ai_model"
        private const val KEY_SAVED_LAN_BASE_URL = "pref_saved_lan_base_url"
        private const val KEY_CACHED_LAN_MODELS = "pref_cached_lan_models"
        private const val KEY_SELECTED_LAN_MODEL = "pref_selected_lan_model"
        private const val KEY_SAVED_CLOUD_PROFILES = "pref_saved_cloud_profiles_json"
        private const val KEY_ACTIVE_CLOUD_PROFILE_ID = "pref_active_cloud_profile_id"
        private const val KEY_OFFLINE_FALLBACK_MODE = "pref_offline_fallback_mode"
        private const val KEY_DEGRADED_RECOVERY_WINDOW = "pref_degraded_recovery_window"
        private const val KEY_DEGRADED_RECOVERY_BATCH_LIMIT = "pref_degraded_recovery_batch_limit"
        private const val KEY_AUTO_FOLD = "pref_auto_fold_noise"
        private const val KEY_LEGACY_THRESHOLD_INDEX = "pref_threshold_index"
        private const val KEY_FOLD_INTENSITY_INDEX_V2 = "pref_fold_intensity_index_v2"
        private const val KEY_HAPTIC = "pref_haptic_enabled"
    }
}
