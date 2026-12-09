package com.example.inboxzero.ui.screens.settings.rules

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.PresetRuleAppOption
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.data.repository.RuleRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

data class RuleManageUiState(
    val isLoading: Boolean = true,
    val isHapticEnabled: Boolean = true,
    val isAutoFoldNoise: Boolean = true,
    val thresholdIndex: Int = 1,
    val selectedActionTab: Int = 0, // 0 = WHITELIST, 1 = BLACKLIST
    val enabledTotalCount: Int = 0,
    val whitelistRules: List<InterceptRule> = emptyList(),
    val blacklistRules: List<InterceptRule> = emptyList(),
    val whitelistAppOptions: List<PresetRuleAppOption> = PresetRuleAppOption.COMMON_APPS,
    val blacklistAppOptions: List<PresetRuleAppOption> = PresetRuleAppOption.COMMON_APPS.filterNot {
        FeedAndServiceParser.isProtectedCommunicationPackage(it.packageName)
    }
) {
    val activeActionType: RuleActionType
        get() = if (selectedActionTab == 0) RuleActionType.WHITELIST else RuleActionType.BLACKLIST

    val visibleRules: List<InterceptRule>
        get() = if (selectedActionTab == 0) whitelistRules else blacklistRules

    val activeAppOptions: List<PresetRuleAppOption>
        get() = if (selectedActionTab == 0) whitelistAppOptions else blacklistAppOptions
}

private data class ThresholdPrefsSnapshot(
    val isAutoFoldNoise: Boolean,
    val thresholdIndex: Int,
    val isHapticEnabled: Boolean
)

class RuleManageViewModel(
    private val ruleRepository: RuleRepository,
    private val userPreferenceSettings: UserPreferenceSettings,
    private val messageRepository: MessageRepository? = null
) : ViewModel() {

    private val _selectedActionTab = MutableStateFlow(0)

    private val thresholdPrefsFlow = combine(
        userPreferenceSettings.isAutoFoldNoise,
        userPreferenceSettings.thresholdIndex,
        userPreferenceSettings.isHapticEnabled
    ) { isAutoFold, thresholdIndex, isHaptic ->
        ThresholdPrefsSnapshot(
            isAutoFoldNoise = isAutoFold,
            thresholdIndex = thresholdIndex,
            isHapticEnabled = isHaptic
        )
    }

    private val recentCapturedPackagesFlow: Flow<List<String>> =
        messageRepository?.getRecentDistinctPackagesFlow() ?: flowOf(emptyList())

    val uiState: StateFlow<RuleManageUiState> = combine(
        ruleRepository.getAllRulesFlow(),
        _selectedActionTab,
        thresholdPrefsFlow,
        recentCapturedPackagesFlow
    ) { allRules, selectedTab, prefs, capturedPackages ->
        val partitioned = partitionRulesByAction(allRules)
        val mergedApps = buildDynamicAppOptions(
            capturedPackages = capturedPackages,
            resolveLabel = { pkg ->
                messageRepository?.resolveAppDisplayName(pkg)
                    ?: FeedAndServiceParser.resolveFallbackAppDisplayName(pkg)
            }
        )
        val safeBlacklistApps = mergedApps.filterNot {
            FeedAndServiceParser.isProtectedCommunicationPackage(it.packageName)
        }
        RuleManageUiState(
            isLoading = false,
            isHapticEnabled = prefs.isHapticEnabled,
            isAutoFoldNoise = prefs.isAutoFoldNoise,
            thresholdIndex = prefs.thresholdIndex,
            selectedActionTab = selectedTab,
            enabledTotalCount = allRules.count { it.isEnabled },
            whitelistRules = partitioned.first,
            blacklistRules = partitioned.second,
            whitelistAppOptions = mergedApps,
            blacklistAppOptions = safeBlacklistApps
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RuleManageUiState()
    )

    fun selectActionTab(tabIndex: Int) {
        _selectedActionTab.value = tabIndex.coerceIn(0, 1)
    }

    fun setAutoFoldNoise(enabled: Boolean) {
        userPreferenceSettings.setAutoFoldNoise(enabled)
    }

    fun setThresholdIndex(index: Int) {
        userPreferenceSettings.setThresholdIndex(index.coerceIn(0, UserPreferenceSettings.MAX_THRESHOLD_INDEX))
    }

    fun addRule(
        actionType: RuleActionType,
        targetType: RuleTargetType,
        rawMatchValue: String,
        displayLabel: String = rawMatchValue,
        scopePackageName: String? = null,
        onSaved: () -> Unit = {}
    ) {
        val trimmed = rawMatchValue.trim()
        if (trimmed.isEmpty()) return
        if (actionType == RuleActionType.BLACKLIST &&
            targetType == RuleTargetType.APP_PACKAGE &&
            FeedAndServiceParser.isProtectedCommunicationPackage(trimmed)
        ) {
            return
        }

        viewModelScope.launch {
            val saved = ruleRepository.addOrUpdateRule(
                actionType = actionType,
                targetType = targetType,
                rawMatchValue = trimmed,
                displayLabel = displayLabel.trim().ifEmpty { trimmed },
                scopePackageName = scopePackageName
            )
            if (saved) {
                onSaved()
            }
        }
    }

    fun setRuleEnabled(ruleId: Long, enabled: Boolean) {
        viewModelScope.launch {
            ruleRepository.setRuleEnabled(ruleId, enabled)
        }
    }

    fun deleteRule(ruleId: Long) {
        viewModelScope.launch {
            ruleRepository.deleteRule(ruleId)
        }
    }

    companion object {
        private const val MAX_QUICK_APP_CHIPS = 16

        internal fun buildDynamicAppOptions(
            capturedPackages: List<String>,
            resolveLabel: (String) -> String = FeedAndServiceParser::resolveFallbackAppDisplayName
        ): List<PresetRuleAppOption> {
            val presetByLowerPkg = PresetRuleAppOption.COMMON_APPS.associateBy {
                it.packageName.lowercase(Locale.ROOT)
            }
            val seen = HashSet<String>()
            val merged = ArrayList<PresetRuleAppOption>(MAX_QUICK_APP_CHIPS)

            for (rawPkg in capturedPackages) {
                val pkg = rawPkg.trim()
                if (pkg.isEmpty() || pkg == "android" || pkg == "com.android.systemui") continue
                val key = pkg.lowercase(Locale.ROOT)
                if (!seen.add(key)) continue

                val preset = presetByLowerPkg[key]
                if (preset != null) {
                    merged.add(preset)
                } else {
                    val label = resolveLabel(pkg).trim().ifEmpty { pkg.substringAfterLast('.') }
                    merged.add(
                        PresetRuleAppOption(
                            packageName = pkg,
                            labelZh = label,
                            labelEn = label
                        )
                    )
                }
                if (merged.size >= MAX_QUICK_APP_CHIPS) return merged
            }

            for (preset in PresetRuleAppOption.COMMON_APPS) {
                if (merged.size >= MAX_QUICK_APP_CHIPS) break
                if (seen.add(preset.packageName.lowercase(Locale.ROOT))) {
                    merged.add(preset)
                }
            }
            return merged
        }

        internal fun partitionRulesByAction(
            rules: List<InterceptRule>
        ): Pair<List<InterceptRule>, List<InterceptRule>> {
            val sorted = rules.sortedWith(
                compareByDescending<InterceptRule> { it.isEnabled }
                    .thenByDescending { it.createdAt }
                    .thenByDescending { it.id }
            )
            val whitelist = sorted.filter { it.actionType == RuleActionType.WHITELIST }
            val blacklist = sorted.filter { it.actionType == RuleActionType.BLACKLIST }
            return whitelist to blacklist
        }

        fun provideFactory(
            ruleRepository: RuleRepository,
            userPreferenceSettings: UserPreferenceSettings,
            messageRepository: MessageRepository? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(RuleManageViewModel::class.java)) {
                    return RuleManageViewModel(
                        ruleRepository = ruleRepository,
                        userPreferenceSettings = userPreferenceSettings,
                        messageRepository = messageRepository
                    ) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
