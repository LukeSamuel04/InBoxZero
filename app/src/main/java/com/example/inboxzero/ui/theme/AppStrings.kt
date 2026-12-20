package com.example.inboxzero.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 支持的界面语言枚举 (简体中文 / English / Svenska)
 */
enum class AppLanguage(val displayName: String) {
    ZH("简体中文"),
    EN("English"),
    SV("Svenska");

    companion object {
        fun fromDisplayName(name: String): AppLanguage {
            return entries.firstOrNull { it.displayName == name } ?: ZH
        }
    }
}

data class SettingsBaseStrings(
    val navInbox: String,
    val navInsights: String,
    val navSettings: String,
    val placeholderSwipeHint: String,
    val settingsPageTitle: String,
    val settingsPageSubtitle: String,
    val sectionService: String,
    val summaryServiceLeft: String,
    val itemNotificationService: String,
    val itemNotificationServiceSubOff: String,
    val itemNotificationServiceSubOn: String,
    val itemUsageStatsPermission: String,
    val itemUsageStatsPermissionSubOff: String,
    val itemUsageStatsPermissionSubOn: String,
    val statusRunning: String,
    val statusRunningDev: String,
    val statusKeepAlivePending: String,
    val statusUnauthorized: String,
    val btnGoSetup: String,
    val itemBatteryUnrestricted: String,
    val itemBatteryUnrestrictedSubOff: String,
    val itemBatteryUnrestrictedSubOn: String,
    val itemKeepAliveGuide: String,
    val itemKeepAliveGuideSubOff: String,
    val itemKeepAliveGuideSubOn: String,
    val dialogKeepAliveTitleTemplate: String,
    val dialogKeepAliveIntro: String,
    val dialogKeepAliveStep1Title: String,
    val dialogKeepAliveStep1Btn: String,
    val dialogKeepAliveStep2Title: String,
    val dialogKeepAliveBtnMarkDone: String,
    val dialogKeepAliveBtnResetMark: String,
    val dialogKeepAliveBtnClose: String,
    val keepAliveVendorNames: List<String>,
    val keepAliveVendorStep1Tips: List<String>,
    val keepAliveVendorStep2Tips: List<String>
)

data class AiAndCloudStrings(
    val sectionAiEngine: String,
    val summaryAiLeftOn: String,
    val summaryAiLeftOff: String,
    val summaryAiRightBaseline: String,
    val itemAiEngine: String,
    val itemAiEngineSubOn: String,
    val itemAiEngineSubOff: String,
    val aiEndpointModeLabel: String,
    val aiEndpointModeTabs: List<String>,
    val aiModeSummaryPrefix: List<String>,
    val aiChannelTabEmulator: String,
    val aiChannelTabEmulatorShort: String,
    val aiChannelTabUsb: String,
    val aiChannelTabUsbShort: String,
    val aiChannelTabLan: String,
    val aiChannelTabCloud: String,
    val aiWheelActiveBadge: String,
    val aiChannelSubEmulator: String,
    val aiChannelSubUsb: String,
    val aiChannelSubLan: String,
    val aiChannelSubCloud: String,
    val aiLocalTunnelLabel: String,
    val aiLocalTunnelBadge: String,
    val aiLocalEmulatorBadge: String,
    val aiLanUrlLabel: String,
    val aiLanUrlPlaceholder: String,
    val aiLanHostSelectLabel: String,
    val aiLanBtnScan: String,
    val aiLanBtnManualIp: String,
    val aiLanBtnCollapseIp: String,
    val aiLanBtnConnect: String,
    val aiLanManualIpLabel: String,
    val aiLanManualIpPlaceholder: String,
    val aiLanStatusScanning: String,
    val aiLanStatusConnected: String,
    val aiLanStatusConnectedNoLatency: String,
    val aiLanStatusEmpty: String,
    val aiLanStatusNotFound: String,
    val aiLanStatusConnectFailed: String,
    val aiCloudProviderLabel: String,
    val aiCloudProviders: List<String>,
    val aiCloudUrlLabel: String,
    val aiCloudApiKeyLabel: String,
    val aiCloudApiKeyPlaceholder: String,
    val aiCloudActiveProfileLabel: String,
    val aiCloudBtnOpenConsole: String,
    val aiCloudEmptyHint: String,
    val aiCloudBtnAddFirst: String,
    val aiHealthStatusOnline: String,
    val aiHealthStatusOnlineNoLatency: String,
    val aiHealthStatusChecking: String,
    val aiHealthStatusRateLimited: String,
    val aiHealthStatusInsufficientBalance: String,
    val aiHealthStatusModelUnavailable: String,
    val aiHealthStatusOffline: String,
    val aiHealthStatusIdle: String,
    val aiBtnCheckHealth: String,
    val cloudConsoleTitle: String,
    val cloudConsoleSubtitle: String,
    val cloudSectionSavedList: String,
    val cloudBadgeInUse: String,
    val cloudTierBadgePaid: String,
    val cloudTierBadgeFree: String,
    val cloudBtnAddAnother: String,
    val cloudEditorTitleAdd: String,
    val cloudEditorTitleEdit: String,
    val cloudBtnCustomProxy: String,
    val cloudBtnHideProxy: String,
    val cloudBtnManualModel: String,
    val cloudBtnPresetModel: String,
    val cloudBtnFetchModels: String,
    val cloudBtnFetchingModels: String,
    val cloudBtnVerifyAndSave: String,
    val cloudBtnVerifying: String,
    val cloudBtnCancelEdit: String,
    val cloudVerifyHintMissingFields: String,
    val cloudVerifyHintUiPreviewSaved: String,
    val cloudFetchHintMissingAuth: String,
    val cloudFetchHintSuccess: String,
    val cloudFetchHintEmpty: String,
    val cloudVerifyErrorAuth: String,
    val cloudVerifyErrorInsufficientBalance: String,
    val cloudVerifyErrorModelNotFound: String,
    val cloudVerifyErrorNetwork: String,
    val cloudVerifyErrorGeneric: String,
    val cloudVerifySuccessSaved: String,
    val itemAiModel: String,
    val itemAiModelSub: String,
    val aiBtnRefreshModels: String,
    val aiBtnRefreshingModels: String,
    val aiLocalStatusScanning: String,
    val aiLocalStatusConnected: String,
    val aiLocalStatusEmpty: String,
    val aiLocalStatusDisconnectedEmulator: String,
    val aiLocalStatusDisconnectedUsb: String,
    val aiLocalEmptyDropdownHint: String,
    val aiCustomModelPlaceholder: String,
    val aiConnectionStatusIdle: String,
    val aiConnectionStatusUiPreview: String,
    val aiBtnTestConnection: String,
    val aiOfflineStrategyLabel: String,
    val aiOfflineStrategySub: String,
    val aiOfflineStrategyOptions: List<String>,
    val aiRecoveryWindowLabel: String,
    val aiRecoveryWindowSub: String,
    val aiRecoveryWindowOptions: List<String>,
    val aiRecoveryBatchLimitLabel: String,
    val aiRecoveryBatchLimitSub: String,
    val aiRecoveryBatchLimitOptions: List<String>
)

data class PrefsAndDataStrings(
    val sectionFiltering: String,
    val summaryFilteringLeft: String,
    val summaryFilteringOff: String,
    val itemAutoFold: String,
    val itemAutoFoldSub: String,
    val itemThreshold: String,
    val itemThresholdSub: String,
    val thresholdOptions: List<String>,
    val thresholdDescriptions: List<String>,
    val sectionAppearance: String,
    val summaryAppearanceLeft: String,
    val summaryThemeDark: String,
    val summaryThemeLight: String,
    val itemLanguage: String,
    val itemLanguageSub: String,
    val itemDarkMode: String,
    val itemDarkModeSub: String,
    val itemFontScale: String,
    val itemFontScaleSub: String,
    val fontScaleOptions: List<String>,
    val fontScaleShortLabels: List<String>,
    val itemHaptic: String,
    val itemHapticSub: String,
    val sectionData: String,
    val summaryDataLeft: String,
    val summaryDataRight: String,
    val summaryDataRightDebug: String,
    val itemExportStudyCsv: String,
    val itemExportStudyCsvSub: String,
    val exportStudyBtnActionShort: String,
    val exportStudyShareChooserTitle: String,
    val toastExportStudyReadyTemplate: String,
    val itemDebugAllChannels: String,
    val itemDebugAllChannelsSub: String,
    val dialogDevModeTitle: String,
    val dialogDevModeMessage: String,
    val dialogDevModeConfirm: String,
    val dialogDevModeCancel: String,
    val itemExportCsv: String,
    val itemExportCsvSub: String,
    val toastExportPending: String,
    val exportBtnActionShort: String,
    val exportBtnBuildingShort: String,
    val exportShareChooserTitle: String,
    val toastExportReadyTemplate: String,
    val toastExportFailedTemplate: String,
    val itemClearDb: String,
    val itemClearDbSub: String,
    val dialogClearTitle: String,
    val dialogClearMessage: String,
    val dialogConfirm: String,
    val dialogCancel: String,
    val toastDbCleared: String,
    val sectionStudyStage: String,
    val summaryStudyStageSub: String,
    val stageBadgeA: String,
    val stageBadgeB: String,
    val stageBadgeC: String,
    val stageBadgeCustom: String,
    val stageTitleA: String,
    val stageSubA: String,
    val stageTitleB: String,
    val stageSubB: String,
    val stageTitleC: String,
    val stageSubC: String,
    val devRawSwitchesHeader: String,
    val switchUsageTrackingTitle: String,
    val switchUsageTrackingSub: String,
    val switchMessageListeningTitle: String,
    val switchMessageListeningSub: String,
    val switchAiAnalysisTitle: String,
    val switchAiAnalysisSub: String,
    val dialogStageSwitchTitleTemplate: String,
    val dialogStageSwitchBodyTemplate: String,
    val dialogStageSwitchToBaselineBodyTemplate: String,
    val dialogStageSwitchBodyCleanTemplate: String,
    val dialogStageSwitchConfirm: String,
    val dialogStageSwitchGoTriage: String,
    val toastStageSwitchedTemplate: String,
    val aiPreconfigStandbyNotice: String,
    val aiSummaryLeftStandby: String,
    val aiSummaryRightStandby: String,
    val archiveVaultLockedWhenListeningOff: String
)

data class AnalyticsStrings(
    val insightStageScopeTemplate: String,
    val insightUsagePermBadge: String,
    val insightUsagePermTitle: String,
    val insightUsagePermBody: String,
    val insightUsagePermBtn: String,
    val insightSectionPhoneOverview: String,
    val insightTodayAppTimeTitle: String,
    val insightTodayAppTimeSubTemplate: String,
    val insightTodayActiveAppsTitle: String,
    val insightActiveAppsCountTemplate: String,
    val insightTopAppSubTemplate: String,
    val insightStageActiveAppsFallbackSubTemplate: String,
    val insightSectionTimeOverview: String,
    val insightTodayBoardTimeTitle: String,
    val insightTodayBoardTimeSubTemplate: String,
    val insightTodayExternalTimeTitle: String,
    val insightTodayExternalTimeSubTemplate: String,
    val insightSectionBaseMetrics: String,
    val insightFoldRateTitle: String,
    val insightFoldRateSub: String,
    val insightFoldRateSubWithDismiss: String,
    val insightInPlaceTitle: String,
    val insightInPlaceValueTemplate: String,
    val insightInPlaceSubTemplate: String,
    val insightInPlaceEmptySub: String,
    val insightSectionAppRank: String,
    val insightAppRankScopeOptions: List<String>,
    val insightAppRankSummaryLeftToday: String,
    val insightAppRankSummaryLeftStage: String,
    val insightAppRankSummaryRightEmpty: String,
    val insightAppRankLinkageSub: String,
    val insightAppRankExpandMore: String,
    val insightAppRankCollapse: String,
    val insightAppRankEmptyHint: String,
    val insightSourceExternalLabel: String,
    val insightSourceBoardLabel: String,
    val insightExternalActiveSub: String,
    val insightBoardVisitsSub: String,
    val insightStageAPhoneTotalLabel: String,
    val insightStageAPhoneSub: String,
    val insightBoardRankEmptyHint: String,
    val insightSectionComposition: String,
    val insightSectionCompositionAi: String,
    val insightAiFoldSummaryLeft: String,
    val insightAiFoldSummaryRight: String,
    val insightStageBCountSummaryLeft: String,
    val insightTabOptions: List<String>,
    val insightCountTabOptions: List<String>,
    val insightDonutSummaryLeft: List<String>,
    val insightDonutSummaryRight: List<String>,
    val insightCountDonutSummaryLeft: List<String>,
    val insightCountDonutSummaryRight: List<String>,
    val insightCenterTitleCount: String,
    val insightCenterTitleAggregated: String,
    val insightCenterTitleTime: String,
    val insightUnitCount: String,
    val insightUnitMin: String,
    val sliceHighUrgency: String,
    val sliceMedUrgency: String,
    val sliceLowUrgency: String,
    val slicePlatformWeChat: String,
    val slicePlatformMail: String,
    val slicePlatformSocial: String,
    val slicePlatformSystem: String,
    val sliceTimeWeChat: String,
    val sliceTimeMail: String,
    val sliceTimeOther: String,
    val insightSectionDailyTrend: String,
    val insightTrendModeOptions: List<String>,
    val insightBarSummaryLeftStage: String,
    val insightBarSummaryRight: String,
    val insightDualBarSummaryLeft: String,
    val insightDualBarSummaryRight: String,
    val insightDualLegendExternal: String,
    val insightDualLegendBoard: String,
    val insightDualSelectedDayTemplate: String,
    val insightDualPreStageHint: String,
    val insightDualAvgExternalPrefix: String,
    val insightDualAvgBoardPrefix: String,
    val insightBarAvgPrefix: String,
    val insightTodayShort: String,
    val insightEmptyHint: String,
    val weekDaysShort: List<String>,
    val insightListeningOffBadge: String,
    val insightListeningOffTitle: String,
    val insightListeningOffBody: String
)

data class InboxStrings(
    val inboxStatusAiActive: String,
    val inboxStatusBaseline: String,
    val inboxStatusThresholdPrefix: String,
    val inboxBtnSimulate: String,
    val inboxCategoryTabs: List<String>,
    val inboxGestureHint: String,
    val badgeAnalyzingShort: String,
    val badgeUnitScore: String,
    val inboxSectionFocus: String,
    val inboxSectionAllChrono: String,
    val inboxQuickOpenLabel: String,
    val inboxBtnOpenTargetWindow: String,
    val inboxBtnOpenSourceApp: String,
    val inboxBtnOpenSourceAppPlain: String,
    val inboxToastWindowFallbackApp: String,
    val inboxBtnArchive: String,
    val inboxBtnMarkDone: String,
    val inboxBtnPromote: String,
    val inboxBtnCopyCode: String,
    val inboxToastCodeCopied: String,
    val inboxToastAppUnavailable: String,
    val badgeInstantExpired: String,
    val inboxExpiredAuthTitle: String,
    val inboxExpiredAuthBtnClear: String,
    val feedbackPromptLabel: String,
    val feedbackBtnAccurate: String,
    val feedbackBtnInaccurate: String,
    val feedbackStatusAccurate: String,
    val feedbackStatusCorrectedPrefix: String,
    val feedbackSliderHintPrefix: String,
    val feedbackHoldWhileOpenHint: String,
    val feedbackBtnReset: String,
    val feedbackTierLabels: List<String>,
    val inboxPendingSingular: String,
    val inboxPendingPlural: String,
    val inboxVaultTitle: String,
    val inboxVaultFoldedPrefix: String,
    val inboxVaultFoldedSuffix: String,
    val inboxVaultPeekPrefix: String,
    val inboxVaultBtnClearAll: String,
    val inboxVaultCollapseCountTemplate: String,
    val inboxVaultExpandedHintTemplate: String,
    val inboxExpiredAuthExpandedHintTemplate: String,
    val inboxEmptyTitle: String,
    val inboxEmptySubtitle: String,
    val inboxBtnLoadOlderViewportTemplate: String,
    val inboxLabelReachedEarliestTemplate: String,
    val inboxPrivacyHiddenPrompt: String,
    val inboxPrivacyHiddenSuffix: String,
    val inboxListeningOffBadge: String,
    val inboxListeningOffTitle: String,
    val inboxListeningOffBody: String
)

data class ArchiveStrings(
    val inboxTopPillAiPrefix: String,
    val inboxTopPillArchiveTemplate: String,
    val inboxBtnOpenArchiveVault: String,
    val itemArchiveVault: String,
    val itemArchiveVaultSub: String,
    val itemArchiveVaultSubEmpty: String,
    val btnOpenArchiveVaultShort: String,
    val archiveVaultTitle: String,
    val archiveVaultSubtitle: String,
    val archiveVaultSubtitleEmpty: String,
    val archiveSortByArchived: String,
    val archiveSortByReceived: String,
    val archiveSearchPlaceholder: String,
    val archiveTimeMetaTemplate: String,
    val archiveTimeReceivedOnlyTemplate: String,
    val archiveTimeJustNow: String,
    val archiveTimeTodayPrefix: String,
    val archiveTimeYesterdayPrefix: String,
    val archiveBtnRestore: String,
    val archiveBtnRestoreShort: String,
    val archiveToastRestored: String,
    val archiveEmptyTitle: String,
    val archiveEmptySubtitle: String,
    val archiveNoMatchTitle: String,
    val archiveNoMatchSubtitle: String
)

data class RuleStrings(
    val itemPriorityRules: String,
    val itemPriorityRulesSub: String,
    val itemPriorityRulesSubEmpty: String,
    val btnManageRulesShort: String,
    val feedPushCardTitleTemplate: String,
    val smsPromoCardTitleTemplate: String,
    val sourceRuleLabelContact: String,
    val sourceRuleLabelGroup: String,
    val sourceRuleLabelEmailSender: String,
    val sourceRuleLabelChannel: String,
    val sourceRuleLabelServiceColumn: String,
    val sourceRuleLabelPushTrack: String,
    val sourceRuleLabelApp: String,
    val sourceRuleBtnWhitelist: String,
    val sourceRuleBtnWhitelisted: String,
    val sourceRuleBtnMuteContact: String,
    val sourceRuleBtnMuteGroup: String,
    val sourceRuleBtnMuteEmailSender: String,
    val sourceRuleBtnMuteChannel: String,
    val sourceRuleBtnMuteServiceColumn: String,
    val sourceRuleBtnMuteSmsBrand: String,
    val sourceRuleBtnMuteAppPush: String,
    val sourceRuleBtnMuteApp: String,
    val dialogMuteAppTitleTemplate: String,
    val dialogMuteAppBodyFromPushTemplate: String,
    val dialogMuteAppBodyGeneralTemplate: String,
    val dialogMuteAppBtnPushOnlyRecommended: String,
    val dialogMuteAppBtnConfirmWholeApp: String,
    val dialogMuteAppBtnCancel: String,
    val sourceRuleToastWhitelisted: String,
    val sourceRuleToastBlacklisted: String,
    val sourceRuleToastRemoved: String,
    val sourceRuleToastAppMuted: String,
    val sourceRuleToastAppUnmuted: String,
    val ruleManageTitle: String,
    val ruleBtnAddToggle: String,
    val ruleBtnCloseAdd: String,
    val ruleActionTabs: List<String>,
    val ruleWhitelistTargetTabs: List<String>,
    val ruleBlacklistTargetTabs: List<String>,
    val ruleTargetTabs: List<String>,
    val ruleTargetShortBadges: List<String>,
    val ruleBadgeTopic: String,
    val ruleBadgeWhitelistKeyword: String,
    val ruleBadgeMuteKeyword: String,
    val ruleInputPlaceholderContact: String,
    val ruleInputPlaceholderTopic: String,
    val ruleInputPlaceholderKeyword: String,
    val ruleInputPlaceholderBlacklistKeyword: String,
    val ruleInputPlaceholderApp: String,
    val ruleHintTopicAiBoost: String,
    val ruleHintMuteKeywordGuard: String,
    val ruleBtnSave: String,
    val ruleBtnDeleteShort: String,
    val ruleEmptyWhitelistTitle: String,
    val ruleEmptyWhitelistSub: String,
    val ruleEmptyBlacklistTitle: String,
    val ruleEmptyBlacklistSub: String,
    val ruleToastSaved: String,
    val ruleToastDeleted: String
)

/**
 * InboxZero 全局强类型多语言词典门面 (AppStrings)
 *
 * 按业务域拆分为 7 个内聚子词典对象以彻底规避 Android DEX 单构造函数 255 寄存器上限，
 * 同时通过零构造开销的计算属性完整保持全站 strings.xxx 调用端 100% 兼容。
 */
data class AppStrings(
    val settingsBase: SettingsBaseStrings,
    val aiAndCloud: AiAndCloudStrings,
    val prefsAndData: PrefsAndDataStrings,
    val analytics: AnalyticsStrings,
    val inbox: InboxStrings,
    val archive: ArchiveStrings,
    val rules: RuleStrings
) {
    val navInbox: String get() = settingsBase.navInbox
    val navInsights: String get() = settingsBase.navInsights
    val navSettings: String get() = settingsBase.navSettings
    val placeholderSwipeHint: String get() = settingsBase.placeholderSwipeHint
    val settingsPageTitle: String get() = settingsBase.settingsPageTitle
    val settingsPageSubtitle: String get() = settingsBase.settingsPageSubtitle
    val sectionService: String get() = settingsBase.sectionService
    val summaryServiceLeft: String get() = settingsBase.summaryServiceLeft
    val itemNotificationService: String get() = settingsBase.itemNotificationService
    val itemNotificationServiceSubOff: String get() = settingsBase.itemNotificationServiceSubOff
    val itemNotificationServiceSubOn: String get() = settingsBase.itemNotificationServiceSubOn
    val itemUsageStatsPermission: String get() = settingsBase.itemUsageStatsPermission
    val itemUsageStatsPermissionSubOff: String get() = settingsBase.itemUsageStatsPermissionSubOff
    val itemUsageStatsPermissionSubOn: String get() = settingsBase.itemUsageStatsPermissionSubOn
    val statusRunning: String get() = settingsBase.statusRunning
    val statusRunningDev: String get() = settingsBase.statusRunningDev
    val statusKeepAlivePending: String get() = settingsBase.statusKeepAlivePending
    val statusUnauthorized: String get() = settingsBase.statusUnauthorized
    val btnGoSetup: String get() = settingsBase.btnGoSetup
    val itemBatteryUnrestricted: String get() = settingsBase.itemBatteryUnrestricted
    val itemBatteryUnrestrictedSubOff: String get() = settingsBase.itemBatteryUnrestrictedSubOff
    val itemBatteryUnrestrictedSubOn: String get() = settingsBase.itemBatteryUnrestrictedSubOn
    val itemKeepAliveGuide: String get() = settingsBase.itemKeepAliveGuide
    val itemKeepAliveGuideSubOff: String get() = settingsBase.itemKeepAliveGuideSubOff
    val itemKeepAliveGuideSubOn: String get() = settingsBase.itemKeepAliveGuideSubOn
    val dialogKeepAliveTitleTemplate: String get() = settingsBase.dialogKeepAliveTitleTemplate
    val dialogKeepAliveIntro: String get() = settingsBase.dialogKeepAliveIntro
    val dialogKeepAliveStep1Title: String get() = settingsBase.dialogKeepAliveStep1Title
    val dialogKeepAliveStep1Btn: String get() = settingsBase.dialogKeepAliveStep1Btn
    val dialogKeepAliveStep2Title: String get() = settingsBase.dialogKeepAliveStep2Title
    val dialogKeepAliveBtnMarkDone: String get() = settingsBase.dialogKeepAliveBtnMarkDone
    val dialogKeepAliveBtnResetMark: String get() = settingsBase.dialogKeepAliveBtnResetMark
    val dialogKeepAliveBtnClose: String get() = settingsBase.dialogKeepAliveBtnClose
    val keepAliveVendorNames: List<String> get() = settingsBase.keepAliveVendorNames
    val keepAliveVendorStep1Tips: List<String> get() = settingsBase.keepAliveVendorStep1Tips
    val keepAliveVendorStep2Tips: List<String> get() = settingsBase.keepAliveVendorStep2Tips
    val sectionAiEngine: String get() = aiAndCloud.sectionAiEngine
    val summaryAiLeftOn: String get() = aiAndCloud.summaryAiLeftOn
    val summaryAiLeftOff: String get() = aiAndCloud.summaryAiLeftOff
    val summaryAiRightBaseline: String get() = aiAndCloud.summaryAiRightBaseline
    val itemAiEngine: String get() = aiAndCloud.itemAiEngine
    val itemAiEngineSubOn: String get() = aiAndCloud.itemAiEngineSubOn
    val itemAiEngineSubOff: String get() = aiAndCloud.itemAiEngineSubOff
    val aiEndpointModeLabel: String get() = aiAndCloud.aiEndpointModeLabel
    val aiEndpointModeTabs: List<String> get() = aiAndCloud.aiEndpointModeTabs
    val aiModeSummaryPrefix: List<String> get() = aiAndCloud.aiModeSummaryPrefix
    val aiChannelTabEmulator: String get() = aiAndCloud.aiChannelTabEmulator
    val aiChannelTabEmulatorShort: String get() = aiAndCloud.aiChannelTabEmulatorShort
    val aiChannelTabUsb: String get() = aiAndCloud.aiChannelTabUsb
    val aiChannelTabUsbShort: String get() = aiAndCloud.aiChannelTabUsbShort
    val aiChannelTabLan: String get() = aiAndCloud.aiChannelTabLan
    val aiChannelTabCloud: String get() = aiAndCloud.aiChannelTabCloud
    val aiWheelActiveBadge: String get() = aiAndCloud.aiWheelActiveBadge
    val aiChannelSubEmulator: String get() = aiAndCloud.aiChannelSubEmulator
    val aiChannelSubUsb: String get() = aiAndCloud.aiChannelSubUsb
    val aiChannelSubLan: String get() = aiAndCloud.aiChannelSubLan
    val aiChannelSubCloud: String get() = aiAndCloud.aiChannelSubCloud
    val aiLocalTunnelLabel: String get() = aiAndCloud.aiLocalTunnelLabel
    val aiLocalTunnelBadge: String get() = aiAndCloud.aiLocalTunnelBadge
    val aiLocalEmulatorBadge: String get() = aiAndCloud.aiLocalEmulatorBadge
    val aiLanUrlLabel: String get() = aiAndCloud.aiLanUrlLabel
    val aiLanUrlPlaceholder: String get() = aiAndCloud.aiLanUrlPlaceholder
    val aiLanHostSelectLabel: String get() = aiAndCloud.aiLanHostSelectLabel
    val aiLanBtnScan: String get() = aiAndCloud.aiLanBtnScan
    val aiLanBtnManualIp: String get() = aiAndCloud.aiLanBtnManualIp
    val aiLanBtnCollapseIp: String get() = aiAndCloud.aiLanBtnCollapseIp
    val aiLanBtnConnect: String get() = aiAndCloud.aiLanBtnConnect
    val aiLanManualIpLabel: String get() = aiAndCloud.aiLanManualIpLabel
    val aiLanManualIpPlaceholder: String get() = aiAndCloud.aiLanManualIpPlaceholder
    val aiLanStatusScanning: String get() = aiAndCloud.aiLanStatusScanning
    val aiLanStatusConnected: String get() = aiAndCloud.aiLanStatusConnected
    val aiLanStatusConnectedNoLatency: String get() = aiAndCloud.aiLanStatusConnectedNoLatency
    val aiLanStatusEmpty: String get() = aiAndCloud.aiLanStatusEmpty
    val aiLanStatusNotFound: String get() = aiAndCloud.aiLanStatusNotFound
    val aiLanStatusConnectFailed: String get() = aiAndCloud.aiLanStatusConnectFailed
    val aiCloudProviderLabel: String get() = aiAndCloud.aiCloudProviderLabel
    val aiCloudProviders: List<String> get() = aiAndCloud.aiCloudProviders
    val aiCloudUrlLabel: String get() = aiAndCloud.aiCloudUrlLabel
    val aiCloudApiKeyLabel: String get() = aiAndCloud.aiCloudApiKeyLabel
    val aiCloudApiKeyPlaceholder: String get() = aiAndCloud.aiCloudApiKeyPlaceholder
    val aiCloudActiveProfileLabel: String get() = aiAndCloud.aiCloudActiveProfileLabel
    val aiCloudBtnOpenConsole: String get() = aiAndCloud.aiCloudBtnOpenConsole
    val aiCloudEmptyHint: String get() = aiAndCloud.aiCloudEmptyHint
    val aiCloudBtnAddFirst: String get() = aiAndCloud.aiCloudBtnAddFirst
    val aiHealthStatusOnline: String get() = aiAndCloud.aiHealthStatusOnline
    val aiHealthStatusOnlineNoLatency: String get() = aiAndCloud.aiHealthStatusOnlineNoLatency
    val aiHealthStatusChecking: String get() = aiAndCloud.aiHealthStatusChecking
    val aiHealthStatusRateLimited: String get() = aiAndCloud.aiHealthStatusRateLimited
    val aiHealthStatusInsufficientBalance: String get() = aiAndCloud.aiHealthStatusInsufficientBalance
    val aiHealthStatusModelUnavailable: String get() = aiAndCloud.aiHealthStatusModelUnavailable
    val aiHealthStatusOffline: String get() = aiAndCloud.aiHealthStatusOffline
    val aiHealthStatusIdle: String get() = aiAndCloud.aiHealthStatusIdle
    val aiBtnCheckHealth: String get() = aiAndCloud.aiBtnCheckHealth
    val cloudConsoleTitle: String get() = aiAndCloud.cloudConsoleTitle
    val cloudConsoleSubtitle: String get() = aiAndCloud.cloudConsoleSubtitle
    val cloudSectionSavedList: String get() = aiAndCloud.cloudSectionSavedList
    val cloudBadgeInUse: String get() = aiAndCloud.cloudBadgeInUse
    val cloudTierBadgePaid: String get() = aiAndCloud.cloudTierBadgePaid
    val cloudTierBadgeFree: String get() = aiAndCloud.cloudTierBadgeFree
    val cloudBtnAddAnother: String get() = aiAndCloud.cloudBtnAddAnother
    val cloudEditorTitleAdd: String get() = aiAndCloud.cloudEditorTitleAdd
    val cloudEditorTitleEdit: String get() = aiAndCloud.cloudEditorTitleEdit
    val cloudBtnCustomProxy: String get() = aiAndCloud.cloudBtnCustomProxy
    val cloudBtnHideProxy: String get() = aiAndCloud.cloudBtnHideProxy
    val cloudBtnManualModel: String get() = aiAndCloud.cloudBtnManualModel
    val cloudBtnPresetModel: String get() = aiAndCloud.cloudBtnPresetModel
    val cloudBtnFetchModels: String get() = aiAndCloud.cloudBtnFetchModels
    val cloudBtnFetchingModels: String get() = aiAndCloud.cloudBtnFetchingModels
    val cloudBtnVerifyAndSave: String get() = aiAndCloud.cloudBtnVerifyAndSave
    val cloudBtnVerifying: String get() = aiAndCloud.cloudBtnVerifying
    val cloudBtnCancelEdit: String get() = aiAndCloud.cloudBtnCancelEdit
    val cloudVerifyHintMissingFields: String get() = aiAndCloud.cloudVerifyHintMissingFields
    val cloudVerifyHintUiPreviewSaved: String get() = aiAndCloud.cloudVerifyHintUiPreviewSaved
    val cloudFetchHintMissingAuth: String get() = aiAndCloud.cloudFetchHintMissingAuth
    val cloudFetchHintSuccess: String get() = aiAndCloud.cloudFetchHintSuccess
    val cloudFetchHintEmpty: String get() = aiAndCloud.cloudFetchHintEmpty
    val cloudVerifyErrorAuth: String get() = aiAndCloud.cloudVerifyErrorAuth
    val cloudVerifyErrorInsufficientBalance: String get() = aiAndCloud.cloudVerifyErrorInsufficientBalance
    val cloudVerifyErrorModelNotFound: String get() = aiAndCloud.cloudVerifyErrorModelNotFound
    val cloudVerifyErrorNetwork: String get() = aiAndCloud.cloudVerifyErrorNetwork
    val cloudVerifyErrorGeneric: String get() = aiAndCloud.cloudVerifyErrorGeneric
    val cloudVerifySuccessSaved: String get() = aiAndCloud.cloudVerifySuccessSaved
    val itemAiModel: String get() = aiAndCloud.itemAiModel
    val itemAiModelSub: String get() = aiAndCloud.itemAiModelSub
    val aiBtnRefreshModels: String get() = aiAndCloud.aiBtnRefreshModels
    val aiBtnRefreshingModels: String get() = aiAndCloud.aiBtnRefreshingModels
    val aiLocalStatusScanning: String get() = aiAndCloud.aiLocalStatusScanning
    val aiLocalStatusConnected: String get() = aiAndCloud.aiLocalStatusConnected
    val aiLocalStatusEmpty: String get() = aiAndCloud.aiLocalStatusEmpty
    val aiLocalStatusDisconnectedEmulator: String get() = aiAndCloud.aiLocalStatusDisconnectedEmulator
    val aiLocalStatusDisconnectedUsb: String get() = aiAndCloud.aiLocalStatusDisconnectedUsb
    val aiLocalEmptyDropdownHint: String get() = aiAndCloud.aiLocalEmptyDropdownHint
    val aiCustomModelPlaceholder: String get() = aiAndCloud.aiCustomModelPlaceholder
    val aiConnectionStatusIdle: String get() = aiAndCloud.aiConnectionStatusIdle
    val aiConnectionStatusUiPreview: String get() = aiAndCloud.aiConnectionStatusUiPreview
    val aiBtnTestConnection: String get() = aiAndCloud.aiBtnTestConnection
    val aiOfflineStrategyLabel: String get() = aiAndCloud.aiOfflineStrategyLabel
    val aiOfflineStrategySub: String get() = aiAndCloud.aiOfflineStrategySub
    val aiOfflineStrategyOptions: List<String> get() = aiAndCloud.aiOfflineStrategyOptions
    val aiRecoveryWindowLabel: String get() = aiAndCloud.aiRecoveryWindowLabel
    val aiRecoveryWindowSub: String get() = aiAndCloud.aiRecoveryWindowSub
    val aiRecoveryWindowOptions: List<String> get() = aiAndCloud.aiRecoveryWindowOptions
    val aiRecoveryBatchLimitLabel: String get() = aiAndCloud.aiRecoveryBatchLimitLabel
    val aiRecoveryBatchLimitSub: String get() = aiAndCloud.aiRecoveryBatchLimitSub
    val aiRecoveryBatchLimitOptions: List<String> get() = aiAndCloud.aiRecoveryBatchLimitOptions
    val sectionFiltering: String get() = prefsAndData.sectionFiltering
    val summaryFilteringLeft: String get() = prefsAndData.summaryFilteringLeft
    val summaryFilteringOff: String get() = prefsAndData.summaryFilteringOff
    val itemAutoFold: String get() = prefsAndData.itemAutoFold
    val itemAutoFoldSub: String get() = prefsAndData.itemAutoFoldSub
    val itemThreshold: String get() = prefsAndData.itemThreshold
    val itemThresholdSub: String get() = prefsAndData.itemThresholdSub
    val thresholdOptions: List<String> get() = prefsAndData.thresholdOptions
    val thresholdDescriptions: List<String> get() = prefsAndData.thresholdDescriptions
    val sectionAppearance: String get() = prefsAndData.sectionAppearance
    val summaryAppearanceLeft: String get() = prefsAndData.summaryAppearanceLeft
    val summaryThemeDark: String get() = prefsAndData.summaryThemeDark
    val summaryThemeLight: String get() = prefsAndData.summaryThemeLight
    val itemLanguage: String get() = prefsAndData.itemLanguage
    val itemLanguageSub: String get() = prefsAndData.itemLanguageSub
    val itemDarkMode: String get() = prefsAndData.itemDarkMode
    val itemDarkModeSub: String get() = prefsAndData.itemDarkModeSub
    val itemFontScale: String get() = prefsAndData.itemFontScale
    val itemFontScaleSub: String get() = prefsAndData.itemFontScaleSub
    val fontScaleOptions: List<String> get() = prefsAndData.fontScaleOptions
    val fontScaleShortLabels: List<String> get() = prefsAndData.fontScaleShortLabels
    val itemHaptic: String get() = prefsAndData.itemHaptic
    val itemHapticSub: String get() = prefsAndData.itemHapticSub
    val sectionData: String get() = prefsAndData.sectionData
    val summaryDataLeft: String get() = prefsAndData.summaryDataLeft
    val summaryDataRight: String get() = prefsAndData.summaryDataRight
    val summaryDataRightDebug: String get() = prefsAndData.summaryDataRightDebug
    val itemExportStudyCsv: String get() = prefsAndData.itemExportStudyCsv
    val itemExportStudyCsvSub: String get() = prefsAndData.itemExportStudyCsvSub
    val exportStudyBtnActionShort: String get() = prefsAndData.exportStudyBtnActionShort
    val exportStudyShareChooserTitle: String get() = prefsAndData.exportStudyShareChooserTitle
    val toastExportStudyReadyTemplate: String get() = prefsAndData.toastExportStudyReadyTemplate
    val itemDebugAllChannels: String get() = prefsAndData.itemDebugAllChannels
    val itemDebugAllChannelsSub: String get() = prefsAndData.itemDebugAllChannelsSub
    val dialogDevModeTitle: String get() = prefsAndData.dialogDevModeTitle
    val dialogDevModeMessage: String get() = prefsAndData.dialogDevModeMessage
    val dialogDevModeConfirm: String get() = prefsAndData.dialogDevModeConfirm
    val dialogDevModeCancel: String get() = prefsAndData.dialogDevModeCancel
    val itemExportCsv: String get() = prefsAndData.itemExportCsv
    val itemExportCsvSub: String get() = prefsAndData.itemExportCsvSub
    val toastExportPending: String get() = prefsAndData.toastExportPending
    val exportBtnActionShort: String get() = prefsAndData.exportBtnActionShort
    val exportBtnBuildingShort: String get() = prefsAndData.exportBtnBuildingShort
    val exportShareChooserTitle: String get() = prefsAndData.exportShareChooserTitle
    val toastExportReadyTemplate: String get() = prefsAndData.toastExportReadyTemplate
    val toastExportFailedTemplate: String get() = prefsAndData.toastExportFailedTemplate
    val itemClearDb: String get() = prefsAndData.itemClearDb
    val itemClearDbSub: String get() = prefsAndData.itemClearDbSub
    val dialogClearTitle: String get() = prefsAndData.dialogClearTitle
    val dialogClearMessage: String get() = prefsAndData.dialogClearMessage
    val dialogConfirm: String get() = prefsAndData.dialogConfirm
    val dialogCancel: String get() = prefsAndData.dialogCancel
    val toastDbCleared: String get() = prefsAndData.toastDbCleared
    val sectionStudyStage: String get() = prefsAndData.sectionStudyStage
    val summaryStudyStageSub: String get() = prefsAndData.summaryStudyStageSub
    val stageBadgeA: String get() = prefsAndData.stageBadgeA
    val stageBadgeB: String get() = prefsAndData.stageBadgeB
    val stageBadgeC: String get() = prefsAndData.stageBadgeC
    val stageBadgeCustom: String get() = prefsAndData.stageBadgeCustom
    val stageTitleA: String get() = prefsAndData.stageTitleA
    val stageSubA: String get() = prefsAndData.stageSubA
    val stageTitleB: String get() = prefsAndData.stageTitleB
    val stageSubB: String get() = prefsAndData.stageSubB
    val stageTitleC: String get() = prefsAndData.stageTitleC
    val stageSubC: String get() = prefsAndData.stageSubC
    val devRawSwitchesHeader: String get() = prefsAndData.devRawSwitchesHeader
    val switchUsageTrackingTitle: String get() = prefsAndData.switchUsageTrackingTitle
    val switchUsageTrackingSub: String get() = prefsAndData.switchUsageTrackingSub
    val switchMessageListeningTitle: String get() = prefsAndData.switchMessageListeningTitle
    val switchMessageListeningSub: String get() = prefsAndData.switchMessageListeningSub
    val switchAiAnalysisTitle: String get() = prefsAndData.switchAiAnalysisTitle
    val switchAiAnalysisSub: String get() = prefsAndData.switchAiAnalysisSub
    val dialogStageSwitchTitleTemplate: String get() = prefsAndData.dialogStageSwitchTitleTemplate
    val dialogStageSwitchBodyTemplate: String get() = prefsAndData.dialogStageSwitchBodyTemplate
    val dialogStageSwitchToBaselineBodyTemplate: String get() = prefsAndData.dialogStageSwitchToBaselineBodyTemplate
    val dialogStageSwitchBodyCleanTemplate: String get() = prefsAndData.dialogStageSwitchBodyCleanTemplate
    val dialogStageSwitchConfirm: String get() = prefsAndData.dialogStageSwitchConfirm
    val dialogStageSwitchGoTriage: String get() = prefsAndData.dialogStageSwitchGoTriage
    val toastStageSwitchedTemplate: String get() = prefsAndData.toastStageSwitchedTemplate
    val aiPreconfigStandbyNotice: String get() = prefsAndData.aiPreconfigStandbyNotice
    val aiSummaryLeftStandby: String get() = prefsAndData.aiSummaryLeftStandby
    val aiSummaryRightStandby: String get() = prefsAndData.aiSummaryRightStandby
    val archiveVaultLockedWhenListeningOff: String get() = prefsAndData.archiveVaultLockedWhenListeningOff
    val insightStageScopeTemplate: String get() = analytics.insightStageScopeTemplate
    val insightUsagePermBadge: String get() = analytics.insightUsagePermBadge
    val insightUsagePermTitle: String get() = analytics.insightUsagePermTitle
    val insightUsagePermBody: String get() = analytics.insightUsagePermBody
    val insightUsagePermBtn: String get() = analytics.insightUsagePermBtn
    val insightSectionPhoneOverview: String get() = analytics.insightSectionPhoneOverview
    val insightTodayAppTimeTitle: String get() = analytics.insightTodayAppTimeTitle
    val insightTodayAppTimeSubTemplate: String get() = analytics.insightTodayAppTimeSubTemplate
    val insightTodayActiveAppsTitle: String get() = analytics.insightTodayActiveAppsTitle
    val insightActiveAppsCountTemplate: String get() = analytics.insightActiveAppsCountTemplate
    val insightTopAppSubTemplate: String get() = analytics.insightTopAppSubTemplate
    val insightStageActiveAppsFallbackSubTemplate: String get() = analytics.insightStageActiveAppsFallbackSubTemplate
    val insightSectionTimeOverview: String get() = analytics.insightSectionTimeOverview
    val insightTodayBoardTimeTitle: String get() = analytics.insightTodayBoardTimeTitle
    val insightTodayBoardTimeSubTemplate: String get() = analytics.insightTodayBoardTimeSubTemplate
    val insightTodayExternalTimeTitle: String get() = analytics.insightTodayExternalTimeTitle
    val insightTodayExternalTimeSubTemplate: String get() = analytics.insightTodayExternalTimeSubTemplate
    val insightSectionBaseMetrics: String get() = analytics.insightSectionBaseMetrics
    val insightFoldRateTitle: String get() = analytics.insightFoldRateTitle
    val insightFoldRateSub: String get() = analytics.insightFoldRateSub
    val insightFoldRateSubWithDismiss: String get() = analytics.insightFoldRateSubWithDismiss
    val insightInPlaceTitle: String get() = analytics.insightInPlaceTitle
    val insightInPlaceValueTemplate: String get() = analytics.insightInPlaceValueTemplate
    val insightInPlaceSubTemplate: String get() = analytics.insightInPlaceSubTemplate
    val insightInPlaceEmptySub: String get() = analytics.insightInPlaceEmptySub
    val insightSectionAppRank: String get() = analytics.insightSectionAppRank
    val insightAppRankScopeOptions: List<String> get() = analytics.insightAppRankScopeOptions
    val insightAppRankSummaryLeftToday: String get() = analytics.insightAppRankSummaryLeftToday
    val insightAppRankSummaryLeftStage: String get() = analytics.insightAppRankSummaryLeftStage
    val insightAppRankSummaryRightEmpty: String get() = analytics.insightAppRankSummaryRightEmpty
    val insightAppRankLinkageSub: String get() = analytics.insightAppRankLinkageSub
    val insightAppRankExpandMore: String get() = analytics.insightAppRankExpandMore
    val insightAppRankCollapse: String get() = analytics.insightAppRankCollapse
    val insightAppRankEmptyHint: String get() = analytics.insightAppRankEmptyHint
    val insightSourceExternalLabel: String get() = analytics.insightSourceExternalLabel
    val insightSourceBoardLabel: String get() = analytics.insightSourceBoardLabel
    val insightExternalActiveSub: String get() = analytics.insightExternalActiveSub
    val insightBoardVisitsSub: String get() = analytics.insightBoardVisitsSub
    val insightStageAPhoneTotalLabel: String get() = analytics.insightStageAPhoneTotalLabel
    val insightStageAPhoneSub: String get() = analytics.insightStageAPhoneSub
    val insightBoardRankEmptyHint: String get() = analytics.insightBoardRankEmptyHint
    val insightSectionComposition: String get() = analytics.insightSectionComposition
    val insightSectionCompositionAi: String get() = analytics.insightSectionCompositionAi
    val insightAiFoldSummaryLeft: String get() = analytics.insightAiFoldSummaryLeft
    val insightAiFoldSummaryRight: String get() = analytics.insightAiFoldSummaryRight
    val insightStageBCountSummaryLeft: String get() = analytics.insightStageBCountSummaryLeft
    val insightTabOptions: List<String> get() = analytics.insightTabOptions
    val insightCountTabOptions: List<String> get() = analytics.insightCountTabOptions
    val insightDonutSummaryLeft: List<String> get() = analytics.insightDonutSummaryLeft
    val insightDonutSummaryRight: List<String> get() = analytics.insightDonutSummaryRight
    val insightCountDonutSummaryLeft: List<String> get() = analytics.insightCountDonutSummaryLeft
    val insightCountDonutSummaryRight: List<String> get() = analytics.insightCountDonutSummaryRight
    val insightCenterTitleCount: String get() = analytics.insightCenterTitleCount
    val insightCenterTitleAggregated: String get() = analytics.insightCenterTitleAggregated
    val insightCenterTitleTime: String get() = analytics.insightCenterTitleTime
    val insightUnitCount: String get() = analytics.insightUnitCount
    val insightUnitMin: String get() = analytics.insightUnitMin
    val sliceHighUrgency: String get() = analytics.sliceHighUrgency
    val sliceMedUrgency: String get() = analytics.sliceMedUrgency
    val sliceLowUrgency: String get() = analytics.sliceLowUrgency
    val slicePlatformWeChat: String get() = analytics.slicePlatformWeChat
    val slicePlatformMail: String get() = analytics.slicePlatformMail
    val slicePlatformSocial: String get() = analytics.slicePlatformSocial
    val slicePlatformSystem: String get() = analytics.slicePlatformSystem
    val sliceTimeWeChat: String get() = analytics.sliceTimeWeChat
    val sliceTimeMail: String get() = analytics.sliceTimeMail
    val sliceTimeOther: String get() = analytics.sliceTimeOther
    val insightSectionDailyTrend: String get() = analytics.insightSectionDailyTrend
    val insightTrendModeOptions: List<String> get() = analytics.insightTrendModeOptions
    val insightBarSummaryLeftStage: String get() = analytics.insightBarSummaryLeftStage
    val insightBarSummaryRight: String get() = analytics.insightBarSummaryRight
    val insightDualBarSummaryLeft: String get() = analytics.insightDualBarSummaryLeft
    val insightDualBarSummaryRight: String get() = analytics.insightDualBarSummaryRight
    val insightDualLegendExternal: String get() = analytics.insightDualLegendExternal
    val insightDualLegendBoard: String get() = analytics.insightDualLegendBoard
    val insightDualSelectedDayTemplate: String get() = analytics.insightDualSelectedDayTemplate
    val insightDualPreStageHint: String get() = analytics.insightDualPreStageHint
    val insightDualAvgExternalPrefix: String get() = analytics.insightDualAvgExternalPrefix
    val insightDualAvgBoardPrefix: String get() = analytics.insightDualAvgBoardPrefix
    val insightBarAvgPrefix: String get() = analytics.insightBarAvgPrefix
    val insightTodayShort: String get() = analytics.insightTodayShort
    val insightEmptyHint: String get() = analytics.insightEmptyHint
    val weekDaysShort: List<String> get() = analytics.weekDaysShort
    val insightListeningOffBadge: String get() = analytics.insightListeningOffBadge
    val insightListeningOffTitle: String get() = analytics.insightListeningOffTitle
    val insightListeningOffBody: String get() = analytics.insightListeningOffBody
    val inboxStatusAiActive: String get() = inbox.inboxStatusAiActive
    val inboxStatusBaseline: String get() = inbox.inboxStatusBaseline
    val inboxStatusThresholdPrefix: String get() = inbox.inboxStatusThresholdPrefix
    val inboxBtnSimulate: String get() = inbox.inboxBtnSimulate
    val inboxCategoryTabs: List<String> get() = inbox.inboxCategoryTabs
    val inboxGestureHint: String get() = inbox.inboxGestureHint
    val badgeAnalyzingShort: String get() = inbox.badgeAnalyzingShort
    val badgeUnitScore: String get() = inbox.badgeUnitScore
    val inboxSectionFocus: String get() = inbox.inboxSectionFocus
    val inboxSectionAllChrono: String get() = inbox.inboxSectionAllChrono
    val inboxQuickOpenLabel: String get() = inbox.inboxQuickOpenLabel
    val inboxBtnOpenTargetWindow: String get() = inbox.inboxBtnOpenTargetWindow
    val inboxBtnOpenSourceApp: String get() = inbox.inboxBtnOpenSourceApp
    val inboxBtnOpenSourceAppPlain: String get() = inbox.inboxBtnOpenSourceAppPlain
    val inboxToastWindowFallbackApp: String get() = inbox.inboxToastWindowFallbackApp
    val inboxBtnArchive: String get() = inbox.inboxBtnArchive
    val inboxBtnMarkDone: String get() = inbox.inboxBtnMarkDone
    val inboxBtnPromote: String get() = inbox.inboxBtnPromote
    val inboxBtnCopyCode: String get() = inbox.inboxBtnCopyCode
    val inboxToastCodeCopied: String get() = inbox.inboxToastCodeCopied
    val inboxToastAppUnavailable: String get() = inbox.inboxToastAppUnavailable
    val badgeInstantExpired: String get() = inbox.badgeInstantExpired
    val inboxExpiredAuthTitle: String get() = inbox.inboxExpiredAuthTitle
    val inboxExpiredAuthBtnClear: String get() = inbox.inboxExpiredAuthBtnClear
    val feedbackPromptLabel: String get() = inbox.feedbackPromptLabel
    val feedbackBtnAccurate: String get() = inbox.feedbackBtnAccurate
    val feedbackBtnInaccurate: String get() = inbox.feedbackBtnInaccurate
    val feedbackStatusAccurate: String get() = inbox.feedbackStatusAccurate
    val feedbackStatusCorrectedPrefix: String get() = inbox.feedbackStatusCorrectedPrefix
    val feedbackSliderHintPrefix: String get() = inbox.feedbackSliderHintPrefix
    val feedbackHoldWhileOpenHint: String get() = inbox.feedbackHoldWhileOpenHint
    val feedbackBtnReset: String get() = inbox.feedbackBtnReset
    val feedbackTierLabels: List<String> get() = inbox.feedbackTierLabels
    val inboxPendingSingular: String get() = inbox.inboxPendingSingular
    val inboxPendingPlural: String get() = inbox.inboxPendingPlural
    val inboxVaultTitle: String get() = inbox.inboxVaultTitle
    val inboxVaultFoldedPrefix: String get() = inbox.inboxVaultFoldedPrefix
    val inboxVaultFoldedSuffix: String get() = inbox.inboxVaultFoldedSuffix
    val inboxVaultPeekPrefix: String get() = inbox.inboxVaultPeekPrefix
    val inboxVaultBtnClearAll: String get() = inbox.inboxVaultBtnClearAll
    val inboxVaultCollapseCountTemplate: String get() = inbox.inboxVaultCollapseCountTemplate
    val inboxVaultExpandedHintTemplate: String get() = inbox.inboxVaultExpandedHintTemplate
    val inboxExpiredAuthExpandedHintTemplate: String get() = inbox.inboxExpiredAuthExpandedHintTemplate
    val inboxEmptyTitle: String get() = inbox.inboxEmptyTitle
    val inboxEmptySubtitle: String get() = inbox.inboxEmptySubtitle
    val inboxBtnLoadOlderViewportTemplate: String get() = inbox.inboxBtnLoadOlderViewportTemplate
    val inboxLabelReachedEarliestTemplate: String get() = inbox.inboxLabelReachedEarliestTemplate
    val inboxPrivacyHiddenPrompt: String get() = inbox.inboxPrivacyHiddenPrompt
    val inboxPrivacyHiddenSuffix: String get() = inbox.inboxPrivacyHiddenSuffix
    val inboxListeningOffBadge: String get() = inbox.inboxListeningOffBadge
    val inboxListeningOffTitle: String get() = inbox.inboxListeningOffTitle
    val inboxListeningOffBody: String get() = inbox.inboxListeningOffBody
    val inboxTopPillAiPrefix: String get() = archive.inboxTopPillAiPrefix
    val inboxTopPillArchiveTemplate: String get() = archive.inboxTopPillArchiveTemplate
    val inboxBtnOpenArchiveVault: String get() = archive.inboxBtnOpenArchiveVault
    val itemArchiveVault: String get() = archive.itemArchiveVault
    val itemArchiveVaultSub: String get() = archive.itemArchiveVaultSub
    val itemArchiveVaultSubEmpty: String get() = archive.itemArchiveVaultSubEmpty
    val btnOpenArchiveVaultShort: String get() = archive.btnOpenArchiveVaultShort
    val archiveVaultTitle: String get() = archive.archiveVaultTitle
    val archiveVaultSubtitle: String get() = archive.archiveVaultSubtitle
    val archiveVaultSubtitleEmpty: String get() = archive.archiveVaultSubtitleEmpty
    val archiveSortByArchived: String get() = archive.archiveSortByArchived
    val archiveSortByReceived: String get() = archive.archiveSortByReceived
    val archiveSearchPlaceholder: String get() = archive.archiveSearchPlaceholder
    val archiveTimeMetaTemplate: String get() = archive.archiveTimeMetaTemplate
    val archiveTimeReceivedOnlyTemplate: String get() = archive.archiveTimeReceivedOnlyTemplate
    val archiveTimeJustNow: String get() = archive.archiveTimeJustNow
    val archiveTimeTodayPrefix: String get() = archive.archiveTimeTodayPrefix
    val archiveTimeYesterdayPrefix: String get() = archive.archiveTimeYesterdayPrefix
    val archiveBtnRestore: String get() = archive.archiveBtnRestore
    val archiveBtnRestoreShort: String get() = archive.archiveBtnRestoreShort
    val archiveToastRestored: String get() = archive.archiveToastRestored
    val archiveEmptyTitle: String get() = archive.archiveEmptyTitle
    val archiveEmptySubtitle: String get() = archive.archiveEmptySubtitle
    val archiveNoMatchTitle: String get() = archive.archiveNoMatchTitle
    val archiveNoMatchSubtitle: String get() = archive.archiveNoMatchSubtitle
    val itemPriorityRules: String get() = rules.itemPriorityRules
    val itemPriorityRulesSub: String get() = rules.itemPriorityRulesSub
    val itemPriorityRulesSubEmpty: String get() = rules.itemPriorityRulesSubEmpty
    val btnManageRulesShort: String get() = rules.btnManageRulesShort
    val feedPushCardTitleTemplate: String get() = rules.feedPushCardTitleTemplate
    val smsPromoCardTitleTemplate: String get() = rules.smsPromoCardTitleTemplate
    val sourceRuleLabelContact: String get() = rules.sourceRuleLabelContact
    val sourceRuleLabelGroup: String get() = rules.sourceRuleLabelGroup
    val sourceRuleLabelEmailSender: String get() = rules.sourceRuleLabelEmailSender
    val sourceRuleLabelChannel: String get() = rules.sourceRuleLabelChannel
    val sourceRuleLabelServiceColumn: String get() = rules.sourceRuleLabelServiceColumn
    val sourceRuleLabelPushTrack: String get() = rules.sourceRuleLabelPushTrack
    val sourceRuleLabelApp: String get() = rules.sourceRuleLabelApp
    val sourceRuleBtnWhitelist: String get() = rules.sourceRuleBtnWhitelist
    val sourceRuleBtnWhitelisted: String get() = rules.sourceRuleBtnWhitelisted
    val sourceRuleBtnMuteContact: String get() = rules.sourceRuleBtnMuteContact
    val sourceRuleBtnMuteGroup: String get() = rules.sourceRuleBtnMuteGroup
    val sourceRuleBtnMuteEmailSender: String get() = rules.sourceRuleBtnMuteEmailSender
    val sourceRuleBtnMuteChannel: String get() = rules.sourceRuleBtnMuteChannel
    val sourceRuleBtnMuteServiceColumn: String get() = rules.sourceRuleBtnMuteServiceColumn
    val sourceRuleBtnMuteSmsBrand: String get() = rules.sourceRuleBtnMuteSmsBrand
    val sourceRuleBtnMuteAppPush: String get() = rules.sourceRuleBtnMuteAppPush
    val sourceRuleBtnMuteApp: String get() = rules.sourceRuleBtnMuteApp
    val dialogMuteAppTitleTemplate: String get() = rules.dialogMuteAppTitleTemplate
    val dialogMuteAppBodyFromPushTemplate: String get() = rules.dialogMuteAppBodyFromPushTemplate
    val dialogMuteAppBodyGeneralTemplate: String get() = rules.dialogMuteAppBodyGeneralTemplate
    val dialogMuteAppBtnPushOnlyRecommended: String get() = rules.dialogMuteAppBtnPushOnlyRecommended
    val dialogMuteAppBtnConfirmWholeApp: String get() = rules.dialogMuteAppBtnConfirmWholeApp
    val dialogMuteAppBtnCancel: String get() = rules.dialogMuteAppBtnCancel
    val sourceRuleToastWhitelisted: String get() = rules.sourceRuleToastWhitelisted
    val sourceRuleToastBlacklisted: String get() = rules.sourceRuleToastBlacklisted
    val sourceRuleToastRemoved: String get() = rules.sourceRuleToastRemoved
    val sourceRuleToastAppMuted: String get() = rules.sourceRuleToastAppMuted
    val sourceRuleToastAppUnmuted: String get() = rules.sourceRuleToastAppUnmuted
    val ruleManageTitle: String get() = rules.ruleManageTitle
    val ruleBtnAddToggle: String get() = rules.ruleBtnAddToggle
    val ruleBtnCloseAdd: String get() = rules.ruleBtnCloseAdd
    val ruleActionTabs: List<String> get() = rules.ruleActionTabs
    val ruleWhitelistTargetTabs: List<String> get() = rules.ruleWhitelistTargetTabs
    val ruleBlacklistTargetTabs: List<String> get() = rules.ruleBlacklistTargetTabs
    val ruleTargetTabs: List<String> get() = rules.ruleTargetTabs
    val ruleTargetShortBadges: List<String> get() = rules.ruleTargetShortBadges
    val ruleBadgeTopic: String get() = rules.ruleBadgeTopic
    val ruleBadgeWhitelistKeyword: String get() = rules.ruleBadgeWhitelistKeyword
    val ruleBadgeMuteKeyword: String get() = rules.ruleBadgeMuteKeyword
    val ruleInputPlaceholderContact: String get() = rules.ruleInputPlaceholderContact
    val ruleInputPlaceholderTopic: String get() = rules.ruleInputPlaceholderTopic
    val ruleInputPlaceholderKeyword: String get() = rules.ruleInputPlaceholderKeyword
    val ruleInputPlaceholderBlacklistKeyword: String get() = rules.ruleInputPlaceholderBlacklistKeyword
    val ruleInputPlaceholderApp: String get() = rules.ruleInputPlaceholderApp
    val ruleHintTopicAiBoost: String get() = rules.ruleHintTopicAiBoost
    val ruleHintMuteKeywordGuard: String get() = rules.ruleHintMuteKeywordGuard
    val ruleBtnSave: String get() = rules.ruleBtnSave
    val ruleBtnDeleteShort: String get() = rules.ruleBtnDeleteShort
    val ruleEmptyWhitelistTitle: String get() = rules.ruleEmptyWhitelistTitle
    val ruleEmptyWhitelistSub: String get() = rules.ruleEmptyWhitelistSub
    val ruleEmptyBlacklistTitle: String get() = rules.ruleEmptyBlacklistTitle
    val ruleEmptyBlacklistSub: String get() = rules.ruleEmptyBlacklistSub
    val ruleToastSaved: String get() = rules.ruleToastSaved
    val ruleToastDeleted: String get() = rules.ruleToastDeleted

    fun formatPendingMessagesCount(count: Int): String {
        val template = if (count == 1) inboxPendingSingular else inboxPendingPlural
        return template.replace("%d", count.toString())
    }
}

// ============================================================================
// 🇨🇳 简体中文词典实例 (ZhStrings)
// ============================================================================
val ZhStrings = AppStrings(
    settingsBase = SettingsBaseStrings(
        navInbox = "看板",
        navInsights = "统计",
        navSettings = "设置",
        placeholderSwipeHint = "👈 尝试左右滑动屏幕，或点击下方悬浮胶囊切换 👉",
        settingsPageTitle = "设置",
        settingsPageSubtitle = "系统守护、推理端点与心智减负偏好",
        sectionService = "服务与权限",
        summaryServiceLeft = "通知监听、后台保活与开发者权限",
        itemNotificationService = "通知监听服务",
        itemNotificationServiceSubOff = "需授权读取系统通知，以在本地生成摘要与优先级",
        itemNotificationServiceSubOn = "已开启实时通知监听，数据仅写入本机安全库",
        itemUsageStatsPermission = "屏幕使用时间统计",
        itemUsageStatsPermissionSubOff = "需开启使用情况访问权限，用于记录实验期间应用切换与驻留时长",
        itemUsageStatsPermissionSubOn = "已授权使用情况统计，低频增量同步本机前台应用使用时长",
        statusRunning = "● 运行中",
        statusRunningDev = "● 运行中 · 开发者",
        statusKeepAlivePending = "● 保活待设",
        statusUnauthorized = "● 未授权",
        btnGoSetup = "去设置 ▸",
        itemBatteryUnrestricted = "后台无限制耗电",
        itemBatteryUnrestrictedSubOff = "防止息屏省电冻结通知监听与云端 AI 评分",
        itemBatteryUnrestrictedSubOn = "已豁免系统电池优化，息屏保持稳定运行",
        itemKeepAliveGuide = "后台锁定与自启动",
        itemKeepAliveGuideSubOff = "开启手机管家自启动并在多任务锁定卡片，防清理误杀",
        itemKeepAliveGuideSubOn = "已确认自启动与多任务卡片锁定（点击可重看指引）",
        dialogKeepAliveTitleTemplate = "后台保活指引（%s）",
        dialogKeepAliveIntro = "安卓系统不允许应用通过代码直接锁住多任务卡片，请按以下两步完成一次性保活配置：",
        dialogKeepAliveStep1Title = "① 允许自启动与后台活动",
        dialogKeepAliveStep1Btn = "前往启动管理 / 应用设置 ▸",
        dialogKeepAliveStep2Title = "② 多任务界面锁定卡片",
        dialogKeepAliveBtnMarkDone = "我已完成配置",
        dialogKeepAliveBtnResetMark = "重置未确认",
        dialogKeepAliveBtnClose = "关闭",
        keepAliveVendorNames = listOf(
            "荣耀 MagicOS",
            "华为 鸿蒙/EMUI",
            "小米 澎湃/MIUI",
            "vivo OriginOS",
            "OPPO ColorOS",
            "三星 One UI",
            "通用 Android"
        ),
        keepAliveVendorStep1Tips = listOf(
            "点击下方按钮进入手机管家「应用启动管理」，找到 InboxZero，关闭“自动管理”，手动勾选「允许自启动」与「允许后台活动」。",
            "点击下方按钮进入手机管家「应用启动管理」，找到 InboxZero，关闭“自动管理”，手动开启「允许自启动」与「允许后台活动」。",
            "点击下方按钮进入安全中心，开启 InboxZero 的「自启动」权限，并在省电策略中设为「无限制」。",
            "点击下方按钮进入权限管理，开启 InboxZero 的「自启动」与「后台高耗电 / 关联启动」权限。",
            "点击下方按钮进入应用耗电管理，开启 InboxZero 的「允许自启动」与「允许完全后台行为」。",
            "点击下方按钮进入电池管理，确保未将 InboxZero 列入「休眠 / 深度休眠应用」，并在电池中设为「不受限制」。",
            "点击下方按钮打开「应用信息 → 应用电池使用情况」，确认已设为「无限制」并允许后台数据连接。"
        ),
        keepAliveVendorStep2Tips = listOf(
            "从屏幕底部上滑并停顿进入多任务界面 → 找到 InboxZero 卡片向下拉动（或点击卡片上方菜单选择“锁定”），右上角出现 🔒 图标即可。",
            "从屏幕底部上滑并停顿进入多任务界面 → 将 InboxZero 卡片向下拉动松手，卡片右上角出现 🔒 图标即可。",
            "进入多任务界面 → 长按 InboxZero 卡片，点击弹出的 🔒「锁定」按钮，防止一键清理时被误杀。",
            "进入多任务界面 → 点击 InboxZero 卡片顶部名称右侧箭头（或下拉卡片），选择「锁定后台」出现 🔒 图标即可。",
            "进入多任务界面 → 点击 InboxZero 卡片右上角「⋮」菜单，选择「锁定」出现 🔒 图标即可。",
            "进入最近使用应用界面 → 点击 InboxZero 卡片上方应用图标，选择「保持打开」出现 🔒 图标即可。",
            "在多任务界面中请避免手动划掉 InboxZero 卡片；若系统支持卡片菜单「锁定 / 保持打开」，建议一并开启。"
        )
    ),
    aiAndCloud = AiAndCloudStrings(
        sectionAiEngine = "AI 推理与模型",
        summaryAiLeftOn = "智能紧急度引擎已启用",
        summaryAiLeftOff = "AI 已关闭（纯时间序）",
        summaryAiRightBaseline = "Baseline 模式",
        itemAiEngine = "AI 混合紧急度引擎",
        itemAiEngineSubOn = "启用大模型语义分级、冷静摘要与快捷回复",
        itemAiEngineSubOff = "已关闭 AI 干预，按到达时间倒序排列",
        aiEndpointModeLabel = "当前算力来源",
        aiEndpointModeTabs = listOf("本机隧道", "局域网", "线上 API"),
        aiModeSummaryPrefix = listOf("本机", "局域网", "云端"),
        aiChannelTabEmulator = "模拟器直连",
        aiChannelTabEmulatorShort = "模拟直连",
        aiChannelTabUsb = "USB 隧道",
        aiChannelTabUsbShort = "USB 隧道",
        aiChannelTabLan = "局域网",
        aiChannelTabCloud = "线上 API",
        aiWheelActiveBadge = "● 当前使用",
        aiChannelSubEmulator = "本机直通",
        aiChannelSubUsb = "有线连接",
        aiChannelSubLan = "同网 Wi-Fi",
        aiChannelSubCloud = "云端算力",
        aiLocalTunnelLabel = "本机 Ollama 调试地址",
        aiLocalTunnelBadge = "USB 映射",
        aiLocalEmulatorBadge = "模拟器直连",
        aiLanUrlLabel = "局域网算力服务地址 (Base URL)",
        aiLanUrlPlaceholder = "http://192.168.1.100:11434/v1",
        aiLanHostSelectLabel = "已发现多台算力主机",
        aiLanBtnScan = "↻ 扫描主机",
        aiLanBtnManualIp = "手动 IP",
        aiLanBtnCollapseIp = "收起",
        aiLanBtnConnect = "连接",
        aiLanManualIpLabel = "手动指定电脑 IP（默认自动补全 11434 端口）",
        aiLanManualIpPlaceholder = "如 192.168.31.222",
        aiLanStatusScanning = "⏳ 正在扫描局域网内的 Ollama 主机…",
        aiLanStatusConnected = "🟢 已连接 %1\$s (%2\$dms) · 共 %3\$d 个模型",
        aiLanStatusConnectedNoLatency = "🟢 已连接 %1\$s · 共 %2\$d 个模型",
        aiLanStatusEmpty = "🟠 已连接 %s，暂未安装对话模型",
        aiLanStatusNotFound = "⚪ 当前网段未发现主机（可输入电脑 Wi-Fi IP 连接）",
        aiLanStatusConnectFailed = "🔴 连接失败（请检查电脑 IP、Ollama 网络公开开关与防火墙）",
        aiCloudProviderLabel = "云服务提供商",
        aiCloudProviders = listOf(
            "Google Gemini (AI Studio)",
            "DeepSeek 官方",
            "阿里云百炼 (Qwen)",
            "SiliconFlow",
            "OpenAI",
            "自定义兼容接口"
        ),
        aiCloudUrlLabel = "接口地址 (Base URL)",
        aiCloudApiKeyLabel = "接口密钥 (API Key)",
        aiCloudApiKeyPlaceholder = "%s（仅保存在手机本地安全沙盒）",
        aiCloudActiveProfileLabel = "当前云端推理模型",
        aiCloudBtnOpenConsole = "⚙ 管理配置",
        aiCloudEmptyHint = "尚未添加可用的线上 API 模型配置",
        aiCloudBtnAddFirst = "+ 添加线上 API 配置",
        aiHealthStatusOnline = "服务在线 · %dms",
        aiHealthStatusOnlineNoLatency = "服务在线",
        aiHealthStatusChecking = "正在检测服务活性…",
        aiHealthStatusRateLimited = "服务在线 · 算力繁忙或触发限流",
        aiHealthStatusInsufficientBalance = "账户余额不足，请先充值",
        aiHealthStatusModelUnavailable = "当前所选模型不可用或已停用",
        aiHealthStatusOffline = "密钥失效或网络不可达",
        aiHealthStatusIdle = "待检测活性",
        aiBtnCheckHealth = "↻ 测活",
        cloudConsoleTitle = "线上 API 管理控制台",
        cloudConsoleSubtitle = "密钥仅保存在本机安全沙盒，验证连通后自动加入可用列表",
        cloudSectionSavedList = "已可用的云端配置",
        cloudBadgeInUse = "使用中",
        cloudTierBadgePaid = "商业满速",
        cloudTierBadgeFree = "免费节流",
        cloudBtnAddAnother = "+ 新增线上 API 服务",
        cloudEditorTitleAdd = "新增线上 API 服务",
        cloudEditorTitleEdit = "编辑线上 API 服务",
        cloudBtnCustomProxy = "自定义代理",
        cloudBtnHideProxy = "恢复官方默认",
        cloudBtnManualModel = "手动输入",
        cloudBtnPresetModel = "模型列表",
        cloudBtnFetchModels = "↻ 拉取模型",
        cloudBtnFetchingModels = "拉取中…",
        cloudBtnVerifyAndSave = "⚡ 验证连通并保存",
        cloudBtnVerifying = "⏳ 正在验证连通…",
        cloudBtnCancelEdit = "取消",
        cloudVerifyHintMissingFields = "请先填写完整的接口地址、API 密钥与模型名称",
        cloudVerifyHintUiPreviewSaved = "✓ 已加入可用配置列表",
        cloudFetchHintMissingAuth = "请先填写有效的接口地址与 API 密钥后再拉取模型",
        cloudFetchHintSuccess = "✓ 已成功拉取 %d 个可用对话模型",
        cloudFetchHintEmpty = "接口连通，但未列出模型清单，请手动输入模型标识",
        cloudVerifyErrorAuth = "✕ 鉴权失败：API 密钥无效或无访问权限，请检查密钥",
        cloudVerifyErrorInsufficientBalance = "✕ 验证未通过：该账户当前可用余额为 0，请充值后再试",
        cloudVerifyErrorModelNotFound = "✕ 模型 [%s] 当前账号不可用或已停用，请改选 latest 或新一代模型",
        cloudVerifyErrorNetwork = "✕ 网络不可达：请检查接口地址或当前网络连接",
        cloudVerifyErrorGeneric = "✕ 服务请求被拒绝，请检查代理地址与模型兼容性",
        cloudVerifySuccessSaved = "✓ 验证通过 (%dms)，已安全保存至本机",
        itemAiModel = "当前对话推理模型",
        itemAiModelSub = "连接电脑时支持动态刷新检测本机可用模型",
        aiBtnRefreshModels = "↻ 刷新检测",
        aiBtnRefreshingModels = "扫描中…",
        aiLocalStatusScanning = "⏳ 正在检测本机 Ollama 可用模型…",
        aiLocalStatusConnected = "🟢 本机 Ollama 已就绪 · 共 %d 个对话模型",
        aiLocalStatusEmpty = "🟠 已连接 Ollama，暂未安装对话模型",
        aiLocalStatusDisconnectedEmulator = "⚪ 未连接本机 Ollama（请确认电脑已启动 Ollama 并允许本地网络权限）",
        aiLocalStatusDisconnectedUsb = "⚪ 未检测到 USB 隧道（请启动电脑 Ollama 并运行 USB 连接脚本）",
        aiLocalEmptyDropdownHint = "未检测到可用模型",
        aiCustomModelPlaceholder = "输入或选择模型标识（如 deepseek-chat）",
        aiConnectionStatusIdle = "⚪ 尚未执行连接检测",
        aiConnectionStatusUiPreview = "✦ UI 预览就绪（下一步接入实时探测）",
        aiBtnTestConnection = "⚡ 测试连接",
        aiOfflineStrategyLabel = "断网离线兜底策略",
        aiOfflineStrategySub = "当本地算力或云端网络不可达时的降级方式",
        aiOfflineStrategyOptions = listOf("启发式保底 (~分)", "保持待处理队列"),
        aiRecoveryWindowLabel = "联网补评时间范围",
        aiRecoveryWindowSub = "恢复连接后，自动重评未归档保底卡的时限",
        aiRecoveryWindowOptions = listOf("6 小时内", "12 小时内", "24 小时内"),
        aiRecoveryBatchLimitLabel = "单次补评数量上限",
        aiRecoveryBatchLimitSub = "按最新优先，每次恢复连接最多重评的会话数",
        aiRecoveryBatchLimitOptions = listOf("15 个会话", "25 个会话", "50 个会话")
    ),
    prefsAndData = PrefsAndDataStrings(
        sectionFiltering = "降噪过滤策略",
        summaryFilteringLeft = "营销与广告静默折叠策略",
        summaryFilteringOff = "不自动折叠",
        itemAutoFold = "自动折叠营销杂音",
        itemAutoFoldSub = "仅将高置信度广告、营销号与已静默来源收进底部收纳舱",
        itemThreshold = "广告折叠力度",
        itemThresholdSub = "从左至右折叠范围逐级扩大，自动保护聊天、邮件与账单",
        thresholdOptions = listOf("轻度", "标准", "增强", "强力"),
        thresholdDescriptions = listOf(
            "仅折叠直球硬广（打折促销、优惠券、借贷推销），放行软文与活动推送",
            "推荐 · 折叠全部商业广告、会员推销与标题党，保留正常资讯与账单",
            "额外折叠品牌软广与导流专栏，仍完整保留新闻要闻与日常通知",
            "最大力度收纳擦边营销与活动邀请，严守聊天、邮件与账单零误伤"
        ),
        sectionAppearance = "外观与无障碍",
        summaryAppearanceLeft = "语言、主题与阅读字号",
        summaryThemeDark = "深色",
        summaryThemeLight = "浅色",
        itemLanguage = "界面语言",
        itemLanguageSub = "切换应用界面与 AI 摘要输出语言",
        itemDarkMode = "深色模式",
        itemDarkModeSub = "开启柔和低对比防眩光深色界面",
        itemFontScale = "字号与字重缩放",
        itemFontScaleSub = "全局放大字号并增加字重，减轻视觉疲劳",
        fontScaleOptions = listOf("标准 (1.0x)", "大号加粗 (1.2x)", "特大关怀 (1.35x)"),
        fontScaleShortLabels = listOf("1.0x", "1.2x", "1.35x"),
        itemHaptic = "全局触觉反馈",
        itemHapticSub = "滑动刻度或触发操作时的清脆微震动",
        sectionData = "实验数据与存储",
        summaryDataLeft = "导出实验行为日志与数据库维护",
        summaryDataRight = "数据维护",
        summaryDataRightDebug = "含明文排障",
        itemExportStudyCsv = "导出脱敏实验数据 (.zip)",
        itemExportStudyCsvSub = "仅导出分类、评分与交互耗时统计，不含聊天原文、摘要或验证码",
        exportStudyBtnActionShort = "安全导出 ▸",
        exportStudyShareChooserTitle = "发送 InboxZero 脱敏实验数据",
        toastExportStudyReadyTemplate = "✅ 已生成脱敏实验包（共 %d 条记录，不含任何原文）",
        itemDebugAllChannels = "开发者模式",
        itemDebugAllChannelsSub = "解锁调试算力通道（USB / 模拟器）与含原文的排障抓包导出",
        dialogDevModeTitle = "开启开发者模式？",
        dialogDevModeMessage = "开发者模式仅供开发联调与解析器排障使用。开启后将显示全部调试连接通道，并允许导出包含通知原文的排障诊断包。\n\n若您正在参与正式用户实验，请保持关闭以保护个人隐私。",
        dialogDevModeConfirm = "开启开发者模式",
        dialogDevModeCancel = "保持关闭",
        itemExportCsv = "导出原始排障诊断包（含明文）",
        itemExportCsvSub = "包含通知原文、冷库抓包与数据库快照，仅供开发者本地排障",
        toastExportPending = "正在生成全量测试诊断包…",
        exportBtnActionShort = "排障导出 ▸",
        exportBtnBuildingShort = "打包中…",
        exportShareChooserTitle = "发送 InboxZero 测试诊断包",
        toastExportReadyTemplate = "✅ 已打包 %1\$d 条消息与 %2\$d 条抓包，请选择发送方式",
        toastExportFailedTemplate = "❌ 导出失败：%s",
        itemClearDb = "清空本地消息数据库",
        itemClearDbSub = "物理抹除所有已拦截的历史通知记录（不可逆）",
        dialogClearTitle = "确认清空本地数据库？",
        dialogClearMessage = "此操作将物理删除 messages 表中已收集的所有历史通知与 AI 评分记录，且无法恢复。\n\n在 User Study 实验进行期间请勿轻易执行。",
        dialogConfirm = "确认清空",
        dialogCancel = "取消",
        toastDbCleared = "✅ 本地消息数据库已彻底清空",
        sectionStudyStage = "实验阶段与功能模式",
        summaryStudyStageSub = "按研究阶段一键同步采集、消息聚合与 AI 能力",
        stageBadgeA = "阶段 A · 基线",
        stageBadgeB = "阶段 B · 仅聚合",
        stageBadgeC = "阶段 C · AI 智能",
        stageBadgeCustom = "自定义组合",
        stageTitleA = "阶段 A：日常习惯基线",
        stageSubA = "后台静默记录屏幕使用与通知到达节奏，看板不聚合展示卡片（请照常使用系统通知栏）",
        stageTitleB = "阶段 B：仅消息聚合",
        stageSubB = "开启跨应用时间序会话聚合，不启用 AI 评分、摘要与低优折叠",
        stageTitleC = "阶段 C：AI 智能减负",
        stageSubC = "开启会话聚合 + 大模型紧急度分级、一句话冷静摘要与低优自动折叠",
        devRawSwitchesHeader = "开发者底层独立能力开关（自由组合）",
        switchUsageTrackingTitle = "1. 监听用户应用操作",
        switchUsageTrackingSub = "记录屏幕解锁、各应用停留时长与看板交互行为",
        switchMessageListeningTitle = "2. 监听系统通知消息",
        switchMessageListeningSub = "拦截系统新通知并在看板中聚合成会话卡片",
        switchAiAnalysisTitle = "3. 启用 AI 语义分析",
        switchAiAnalysisSub = "调用大模型执行紧急度评分、冷静摘要与杂音收纳（需开启消息监听）",
        dialogStageSwitchTitleTemplate = "切换至「%s」？",
        dialogStageSwitchBodyTemplate = "%1\$s\n\n切换前建议您先回到看板，将已处理完的消息手动归档。当前看板保留的 %2\$d 个未归档会话不会丢失，确认切换后将由 AI 自动补充评分、概括与低优折叠。请仅在研究者通知切换阶段时执行。",
        dialogStageSwitchToBaselineBodyTemplate = "%1\$s\n\n切换前建议您先回到看板，将目前已处理完的消息手动归档。当前看板保留的 %2\$d 个未归档会话不会丢失，确认切换后将统一退回纯时间顺序展示（不显示 AI 评分、概括与折叠）。请仅在研究者通知切换阶段时执行。",
        dialogStageSwitchBodyCleanTemplate = "%s\n\n系统将同步更新功能开关并在时间戳审计表中记录本次阶段切换（已有消息与评分记录完整保留）。请仅在研究者通知切换阶段时执行。",
        dialogStageSwitchConfirm = "确认切换",
        dialogStageSwitchGoTriage = "先去归档整理",
        toastStageSwitchedTemplate = "✅ 已切换至 %s",
        aiPreconfigStandbyNotice = "当前模式未启用实时 AI 评分；您仍可在此提前填写并测活云端 API 密钥，切入阶段 C 后即刻生效。",
        aiSummaryLeftStandby = "实时评分未启用 · 可提前配置并测活密钥",
        aiSummaryRightStandby = "待机预配",
        archiveVaultLockedWhenListeningOff = "当前未开启通知消息监听，历史归档库已暂停访问"
    ),
    analytics = AnalyticsStrings(
        insightStageScopeTemplate = "当前统计范围：本阶段累计（自 %1\$s 起 · 第 %2\$d 天）",
        insightUsagePermBadge = "● 待开启使用记录权限",
        insightUsagePermTitle = "需开启「屏幕使用时间统计」",
        insightUsagePermBody = "授权后即可实时统计你在各外部应用的前台使用时长，所有数据仅保存在本机。",
        insightUsagePermBtn = "去开启",
        insightSectionPhoneOverview = "手机应用总览",
        insightTodayAppTimeTitle = "今日应用时长",
        insightTodayAppTimeSubTemplate = "本阶段累计 %1\$s · 日均 %2\$s",
        insightTodayActiveAppsTitle = "今日活跃应用",
        insightActiveAppsCountTemplate = "%d 个",
        insightTopAppSubTemplate = "最常使用：%1\$s (%2\$s)",
        insightStageActiveAppsFallbackSubTemplate = "本阶段共活跃 %d 个应用",
        insightSectionTimeOverview = "看板与手机耗时总览",
        insightTodayBoardTimeTitle = "今日看板耗时",
        insightTodayBoardTimeSubTemplate = "打开看板 %1\$d 次 · 已归档 %2\$d 项",
        insightTodayExternalTimeTitle = "今日外部应用",
        insightTodayExternalTimeSubTemplate = "活跃 %1\$d 个应用 · 看板跳转 %2\$d 次",
        insightSectionBaseMetrics = "AI 降噪与原位闭环",
        insightFoldRateTitle = "AI 低优杂音收折",
        insightFoldRateSub = "已静默折叠收纳 %d 条低优杂音",
        insightFoldRateSubWithDismiss = "收纳 %1\$d 条 · 状态栏消除 %2\$d 条",
        insightInPlaceTitle = "看板原位闭环",
        insightInPlaceValueTemplate = "%d 项",
        insightInPlaceSubTemplate = "免跳转直接归档 · 占已处理 %d%%",
        insightInPlaceEmptySub = "读摘要或提码后原位归档会话数",
        insightSectionAppRank = "应用耗时总览与明细",
        insightAppRankScopeOptions = listOf("今日", "本阶段累计"),
        insightAppRankSummaryLeftToday = "今日活跃 %d 个应用",
        insightAppRankSummaryLeftStage = "本阶段活跃 %d 个应用",
        insightAppRankSummaryRightEmpty = "暂无记录",
        insightAppRankLinkageSub = "收到 %1\$d 条通知 · 看板跳转 %2\$d 次",
        insightAppRankExpandMore = "展开其余 %d 个应用 ▾",
        insightAppRankCollapse = "收起应用列表 ▴",
        insightAppRankEmptyHint = "暂无外部应用前台使用记录，正常使用手机后自动更新",
        insightSourceExternalLabel = "外部应用",
        insightSourceBoardLabel = "看板处理",
        insightExternalActiveSub = "活跃 %d 个应用",
        insightBoardVisitsSub = "打开 %1\$d 次 · 归档 %2\$d 项",
        insightStageAPhoneTotalLabel = "手机应用总用时",
        insightStageAPhoneSub = "活跃 %1\$d 个应用 · 日均 %2\$s",
        insightBoardRankEmptyHint = "暂无看板卡片审阅耗时，浏览或展开通知卡片后自动统计",
        insightSectionComposition = "通知数量构成",
        insightSectionCompositionAi = "通知构成与 AI 降噪",
        insightAiFoldSummaryLeft = "共评估 %d 条通知",
        insightAiFoldSummaryRight = "AI 杂音收折 %s",
        insightStageBCountSummaryLeft = "已聚合 %1\$d 条 (%2\$d 类来源)",
        insightTabOptions = listOf("按紧急度", "按通知来源", "按看板耗时"),
        insightCountTabOptions = listOf("按紧急度", "按通知来源"),
        insightDonutSummaryLeft = listOf(
            "按紧急度统计 (共 %d 条)",
            "按通知来源统计 (共 %d 类)",
            "按看板耗时统计 (共 %s)"
        ),
        insightDonutSummaryRight = listOf(
            "低优杂音占 %s",
            "%1\$s占 %2\$s",
            "%1\$s占 %2\$s"
        ),
        insightCountDonutSummaryLeft = listOf(
            "按紧急度统计 (共 %d 条)",
            "按通知来源统计 (共 %d 类)"
        ),
        insightCountDonutSummaryRight = listOf(
            "低优杂音占 %s",
            "%1\$s占 %2\$s"
        ),
        insightCenterTitleCount = "已评估通知",
        insightCenterTitleAggregated = "已聚合通知",
        insightCenterTitleTime = "看板审阅",
        insightUnitCount = "条",
        insightUnitMin = "min",
        sliceHighUrgency = "高优核心",
        sliceMedUrgency = "普通日常",
        sliceLowUrgency = "低优杂音",
        slicePlatformWeChat = "聊天通讯",
        slicePlatformMail = "办公学业",
        slicePlatformSocial = "社媒动态",
        slicePlatformSystem = "民生服务",
        sliceTimeWeChat = "聊天通讯",
        sliceTimeMail = "办公学业",
        sliceTimeOther = "服务与动态",
        insightSectionDailyTrend = "每日耗时趋势 (本阶段)",
        insightTrendModeOptions = listOf("手机应用时长", "看板审阅时长"),
        insightBarSummaryLeftStage = "本阶段累计 %s",
        insightBarSummaryRight = "日均 %1\$s · 今日 %2\$s",
        insightDualBarSummaryLeft = "外部 %1\$s · 看板 %2\$s",
        insightDualBarSummaryRight = "日均 %1\$s / %2\$s",
        insightDualLegendExternal = "外部应用",
        insightDualLegendBoard = "看板处理 (独立比例)",
        insightDualSelectedDayTemplate = "%1\$s：外部 %2\$s · 看板 %3\$s",
        insightDualPreStageHint = "%s：本阶段尚未开始",
        insightDualAvgExternalPrefix = "外部日均",
        insightDualAvgBoardPrefix = "看板日均",
        insightBarAvgPrefix = "日均",
        insightTodayShort = "今日",
        insightEmptyHint = "暂无统计记录，接收并在看板浏览通知后实时生成",
        weekDaysShort = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日"),
        insightListeningOffBadge = "● 统计功能未启用",
        insightListeningOffTitle = "统计当前未启用",
        insightListeningOffBody = "当前未开启屏幕使用记录与通知监听。前往设置开启任意一项后，此处将实时展示对应统计数据。"
    ),
    inbox = InboxStrings(
        inboxStatusAiActive = "● AI 降噪守护中",
        inboxStatusBaseline = "● Baseline 时间序模式",
        inboxStatusThresholdPrefix = "阈值",
        inboxBtnSimulate = "+ 模拟来信",
        inboxCategoryTabs = listOf("全部", "聊天", "办公", "服务", "动态"),
        inboxGestureHint = "单击展开 · 双击已读 · 左划归档",
        badgeAnalyzingShort = "✦ ...",
        badgeUnitScore = "分",
        inboxSectionFocus = "焦点待办 (FOCUS)",
        inboxSectionAllChrono = "全部会话 (BASELINE)",
        inboxQuickOpenLabel = "前往处理：",
        inboxBtnOpenTargetWindow = "打开对应窗口",
        inboxBtnOpenSourceApp = "打开对应应用",
        inboxBtnOpenSourceAppPlain = "打开应用",
        inboxToastWindowFallbackApp = "原通知窗口已失效，已为你打开对应应用",
        inboxBtnArchive = "归档",
        inboxBtnMarkDone = "✓ 归档",
        inboxBtnPromote = "↑ 移出杂音舱",
        inboxBtnCopyCode = "📋 复制",
        inboxToastCodeCopied = "✓ 已复制 %s（已标为已读）",
        inboxToastAppUnavailable = "当前设备未安装目标应用",
        badgeInstantExpired = "已过期",
        inboxExpiredAuthTitle = "⏳ 已过期的登录验证",
        inboxExpiredAuthBtnClear = "🧹 清空过期验证",
        feedbackPromptLabel = "AI 评分准确吗？",
        feedbackBtnAccurate = "✓ 准",
        feedbackBtnInaccurate = "✎ 不准",
        feedbackStatusAccurate = "已标记评分准确",
        feedbackStatusCorrectedPrefix = "已校准为：",
        feedbackSliderHintPrefix = "滑动校准：",
        feedbackHoldWhileOpenHint = "（合上卡片后移位）",
        feedbackBtnReset = "↺ 恢复原判",
        feedbackTierLabels = listOf("杂音", "低", "中", "高", "即时"),
        inboxPendingSingular = "%d 条消息待处理",
        inboxPendingPlural = "%d 条消息待处理",
        inboxVaultTitle = "📦 低优与广告收纳舱",
        inboxVaultFoldedPrefix = "已折叠",
        inboxVaultFoldedSuffix = "个",
        inboxVaultPeekPrefix = "包含：",
        inboxVaultBtnClearAll = "🧹 一键清空杂音",
        inboxVaultCollapseCountTemplate = "收起 (%d)",
        inboxVaultExpandedHintTemplate = "共 %d 项 · 可逐条审阅或批量归档",
        inboxExpiredAuthExpandedHintTemplate = "共 %d 项过期验证 · 可一键清理",
        inboxEmptyTitle = "🎉 收件箱已清零 (Inbox Zero)",
        inboxEmptySubtitle = "当前没有任何待处理的高优打断，享受专注时光吧",
        inboxBtnLoadOlderViewportTemplate = "↑ %1\$d / %2\$d · 点击加载更早消息",
        inboxLabelReachedEarliestTemplate = "— 已到最早记录 · 共 %d 条 —",
        inboxPrivacyHiddenPrompt = "该消息被系统隐藏，请前往查看",
        inboxPrivacyHiddenSuffix = "（含被系统隐藏消息，请前往查看）",
        inboxListeningOffBadge = "● 通知消息聚合未启用",
        inboxListeningOffTitle = "当前仅记录日常屏幕使用习惯",
        inboxListeningOffBody = "当前阶段未开启系统通知聚合，看板不会接收或展示任何通知卡片。请像平时一样直接使用手机系统自带通知栏与各软件，保持应用在后台运行即可。"
    ),
    archive = ArchiveStrings(
        inboxTopPillAiPrefix = "AI 降噪 ",
        inboxTopPillArchiveTemplate = "归档记录：%d项",
        inboxBtnOpenArchiveVault = "归档",
        itemArchiveVault = "历史归档消息库",
        itemArchiveVaultSub = "已收纳 %d 项会话 · 支持检索与恢复回看板",
        itemArchiveVaultSubEmpty = "暂无已归档会话 · 左划归档或清空杂音后收录于此",
        btnOpenArchiveVaultShort = "查看 ▸",
        archiveVaultTitle = "历史归档库",
        archiveVaultSubtitle = "共收纳 %1\$d 个会话（%2\$d 条消息）",
        archiveVaultSubtitleEmpty = "安全留存每一条已处理通知，随时检索找回",
        archiveSortByArchived = "按归档时间",
        archiveSortByReceived = "按接收时间",
        archiveSearchPlaceholder = "搜索归档记录…",
        archiveTimeMetaTemplate = "归档 %1\$s · 接收 %2\$s",
        archiveTimeReceivedOnlyTemplate = "接收于 %s",
        archiveTimeJustNow = "刚刚",
        archiveTimeTodayPrefix = "今天",
        archiveTimeYesterdayPrefix = "昨天",
        archiveBtnRestore = "↩ 恢复至看板",
        archiveBtnRestoreShort = "↩ 恢复",
        archiveToastRestored = "✓ 已将「%s」恢复至首页看板",
        archiveEmptyTitle = "历史归档库暂无记录",
        archiveEmptySubtitle = "在看板左划归档或点击一键清空杂音后，消息将安全收纳于此，可随时找回",
        archiveNoMatchTitle = "未找到匹配的归档记录",
        archiveNoMatchSubtitle = "请尝试更换关键词或切换上方的分类筛选胶囊"
    ),
    rules = RuleStrings(
        itemPriorityRules = "黑白名单规则",
        itemPriorityRulesSub = "已启用 %d 条自定义高亮或静默规则",
        itemPriorityRulesSubEmpty = "管理常驻高优联系人、群组与静默关键词",
        btnManageRulesShort = "管理 ▸",
        feedPushCardTitleTemplate = "%s的推送通知",
        smsPromoCardTitleTemplate = "%s的推送短信",
        sourceRuleLabelContact = "该联系人：",
        sourceRuleLabelGroup = "该群聊：",
        sourceRuleLabelEmailSender = "该发件人：",
        sourceRuleLabelChannel = "该频道：",
        sourceRuleLabelServiceColumn = "该栏目：",
        sourceRuleLabelPushTrack = "该推送：",
        sourceRuleLabelApp = "该应用：",
        sourceRuleBtnWhitelist = "加入白名单",
        sourceRuleBtnWhitelisted = "已在白名单",
        sourceRuleBtnMuteContact = "静默联系人",
        sourceRuleBtnMuteGroup = "静默此群聊",
        sourceRuleBtnMuteEmailSender = "静默发件人",
        sourceRuleBtnMuteChannel = "静默此频道",
        sourceRuleBtnMuteServiceColumn = "静默此栏目",
        sourceRuleBtnMuteSmsBrand = "静默此短信",
        sourceRuleBtnMuteAppPush = "静默此推送",
        sourceRuleBtnMuteApp = "静默此应用",
        dialogMuteAppTitleTemplate = "确认静默「%s」整款应用？",
        dialogMuteAppBodyFromPushTemplate = "静默整款应用后，来自「%s」的所有通知（包括账单动账、出行订单、重要服务提醒等）都会被直接折叠进低优收纳舱。\n\n若您只想屏蔽营销广告与资讯，建议选择「仅静默此应用推送」。",
        dialogMuteAppBodyGeneralTemplate = "静默整款应用后，来自「%s」的所有通知（包括账单动账、出行订单、重要服务提醒等）都会被直接折叠进低优收纳舱，可能导致错过重要信息。",
        dialogMuteAppBtnPushOnlyRecommended = "仅静默此应用推送（推荐）",
        dialogMuteAppBtnConfirmWholeApp = "仍要静默整款应用",
        dialogMuteAppBtnCancel = "取消",
        sourceRuleToastWhitelisted = "★ 已将「%s」加入高优白名单",
        sourceRuleToastBlacklisted = "已将「%s」设为静默黑名单",
        sourceRuleToastRemoved = "已取消「%s」的常驻规则",
        sourceRuleToastAppMuted = "已静默「%s」整款应用的通知",
        sourceRuleToastAppUnmuted = "已解除对「%s」整款应用的静默",
        ruleManageTitle = "降噪规则与门槛",
        ruleBtnAddToggle = "+ 添加",
        ruleBtnCloseAdd = "收起",
        ruleActionTabs = listOf("★ 高优白名单", "🔕 静默黑名单"),
        ruleWhitelistTargetTabs = listOf("会话", "✦ 话题", "关键词", "应用"),
        ruleBlacklistTargetTabs = listOf("联系人/群组", "屏蔽词", "应用"),
        ruleTargetTabs = listOf("联系人/群组", "关键词", "应用"),
        ruleTargetShortBadges = listOf("会话", "词条", "应用"),
        ruleBadgeTopic = "话题",
        ruleBadgeWhitelistKeyword = "关键词",
        ruleBadgeMuteKeyword = "屏蔽词",
        ruleInputPlaceholderContact = "输入联系人昵称或完整群聊名…",
        ruleInputPlaceholderTopic = "输入近期关注话题（如：毕设答辩、租房看房）…",
        ruleInputPlaceholderKeyword = "输入必看关键词（如：面试通知、经费报销）…",
        ruleInputPlaceholderBlacklistKeyword = "输入精确广告词（如：百亿补贴、退订回T）…",
        ruleInputPlaceholderApp = "点选上方常用软件，或输入包名…",
        ruleHintTopicAiBoost = "✦ AI 将理解通知语义，相关内容自动提拔至高优",
        ruleHintMuteKeywordGuard = "🛡 仅在确认属于广告/群发闲讯时降权，工作与学业正事自动豁免",
        ruleBtnSave = "保存",
        ruleBtnDeleteShort = "删除",
        ruleEmptyWhitelistTitle = "暂无高优白名单规则",
        ruleEmptyWhitelistSub = "可添加近期「✦ 关注话题」，或在看板展开卡片点「★ 白名单」",
        ruleEmptyBlacklistTitle = "暂无静默黑名单规则",
        ruleEmptyBlacklistSub = "可在看板展开卡片点「🔕 静默」，或添加广告屏蔽词",
        ruleToastSaved = "✓ 规则已保存",
        ruleToastDeleted = "已删除「%s」"
    )
)

// ============================================================================
// 🇬🇧 英文词典实例 (EnStrings)
// ============================================================================
val EnStrings = AppStrings(
    settingsBase = SettingsBaseStrings(
        navInbox = "Inbox",
        navInsights = "Insights",
        navSettings = "Settings",
        placeholderSwipeHint = "👈 Swipe left/right or tap the floating pill bar below 👉",
        settingsPageTitle = "Settings",
        settingsPageSubtitle = "System shield, AI endpoints & calm preferences",
        sectionService = "Service & Access",
        summaryServiceLeft = "Listener, background keep-alive & dev mode",
        itemNotificationService = "Notification Listener",
        itemNotificationServiceSubOff = "Grant notification access for local triage & summaries",
        itemNotificationServiceSubOn = "Live listener active; data stays in local secure database",
        itemUsageStatsPermission = "Screen Time & Usage Access",
        itemUsageStatsPermissionSubOff = "Grant Usage Access to log foreground app switches & dwell durations",
        itemUsageStatsPermissionSubOn = "Usage Access granted; syncing foreground app transitions locally",
        statusRunning = "● Active",
        statusRunningDev = "● Active · Dev",
        statusKeepAlivePending = "● Setup Needed",
        statusUnauthorized = "● Unauthorized",
        btnGoSetup = "Set Up ▸",
        itemBatteryUnrestricted = "Unrestricted Background Power",
        itemBatteryUnrestrictedSubOff = "Prevent Doze mode from freezing listener & cloud AI scoring",
        itemBatteryUnrestrictedSubOn = "Exempt from battery optimization for reliable background triage",
        itemKeepAliveGuide = "Background Lock & Autostart",
        itemKeepAliveGuideSubOff = "Allow OEM autostart & lock card in Recents against task kills",
        itemKeepAliveGuideSubOn = "Autostart & Recents lock confirmed (tap to review guide)",
        dialogKeepAliveTitleTemplate = "Keep-Alive Guide (%s)",
        dialogKeepAliveIntro = "Android does not allow apps to lock Recent cards via code. Complete these two one-time steps:",
        dialogKeepAliveStep1Title = "① Allow Autostart & Background Run",
        dialogKeepAliveStep1Btn = "Open Startup / App Settings ▸",
        dialogKeepAliveStep2Title = "② Lock Card in Recent Apps",
        dialogKeepAliveBtnMarkDone = "Mark Completed",
        dialogKeepAliveBtnResetMark = "Reset Status",
        dialogKeepAliveBtnClose = "Close",
        keepAliveVendorNames = listOf(
            "HONOR MagicOS",
            "HUAWEI HarmonyOS/EMUI",
            "Xiaomi HyperOS/MIUI",
            "vivo OriginOS",
            "OPPO ColorOS",
            "Samsung One UI",
            "Generic Android"
        ),
        keepAliveVendorStep1Tips = listOf(
            "Tap below to open App Launch manager, find InboxZero, turn off 'Manage automatically', and enable 'Auto-launch' & 'Run in background'.",
            "Tap below to open App Launch manager, find InboxZero, turn off 'Manage automatically', and enable 'Auto-launch' & 'Run in background'.",
            "Tap below to open Security Autostart, enable Autostart for InboxZero, and set Battery Saver to 'No restrictions'.",
            "Tap below to open Permission Manager and enable 'Autostart' & 'High background power usage' for InboxZero.",
            "Tap below to open Battery / App Management and enable 'Auto-launch' & 'Allow background activity' for InboxZero.",
            "Tap below to open Battery settings, ensure InboxZero is not in Deep Sleeping apps, and set battery usage to 'Unrestricted'.",
            "Tap below to open App Info → App Battery Usage, confirm 'Unrestricted' is selected and background data is allowed."
        ),
        keepAliveVendorStep2Tips = listOf(
            "Swipe up and hold to enter Recents → pull down on the InboxZero card (or tap its menu → Lock) until the 🔒 icon appears.",
            "Swipe up and hold to enter Recents → pull down on the InboxZero card and release until the 🔒 icon appears.",
            "Open Recents → long-press the InboxZero card and tap the 🔒 Lock icon to protect it from Clear All.",
            "Open Recents → tap the arrow next to InboxZero at the top of the card and select 'Lock' (🔒).",
            "Open Recents → tap the '⋮' menu at the top-right of the InboxZero card and select 'Lock' (🔒).",
            "Open Recents → tap the app icon above the InboxZero card and select 'Keep open' (🔒).",
            "Avoid swiping InboxZero away in Recent Apps; if your launcher offers a 'Lock / Keep open' card menu option, enable it."
        )
    ),
    aiAndCloud = AiAndCloudStrings(
        sectionAiEngine = "AI Engine & Models",
        summaryAiLeftOn = "Smart Triage Engine Active",
        summaryAiLeftOff = "AI Disabled (Chronological)",
        summaryAiRightBaseline = "Baseline Mode",
        itemAiEngine = "Hybrid AI Urgency Engine",
        itemAiEngineSubOn = "Enable LLM scoring, calm summaries & quick replies",
        itemAiEngineSubOff = "AI disabled, sorted chronologically",
        aiEndpointModeLabel = "Compute Source",
        aiEndpointModeTabs = listOf("USB Tunnel", "LAN Host", "Cloud API"),
        aiModeSummaryPrefix = listOf("Local", "LAN", "Cloud"),
        aiChannelTabEmulator = "Emulator Direct",
        aiChannelTabEmulatorShort = "Emulator",
        aiChannelTabUsb = "USB Tunnel",
        aiChannelTabUsbShort = "USB",
        aiChannelTabLan = "LAN Host",
        aiChannelTabCloud = "Cloud API",
        aiWheelActiveBadge = "● Active",
        aiChannelSubEmulator = "Host Direct",
        aiChannelSubUsb = "Wired ADB",
        aiChannelSubLan = "Wi-Fi LAN",
        aiChannelSubCloud = "Cloud LLM",
        aiLocalTunnelLabel = "Local Ollama Tunnel URL",
        aiLocalTunnelBadge = "ADB Reverse",
        aiLocalEmulatorBadge = "Emulator Direct",
        aiLanUrlLabel = "LAN Server Base URL",
        aiLanUrlPlaceholder = "http://192.168.1.100:11434/v1",
        aiLanHostSelectLabel = "Discovered LAN Hosts",
        aiLanBtnScan = "↻ Scan LAN",
        aiLanBtnManualIp = "Manual IP",
        aiLanBtnCollapseIp = "Hide",
        aiLanBtnConnect = "Connect",
        aiLanManualIpLabel = "Enter PC LAN IP (port 11434 auto-filled)",
        aiLanManualIpPlaceholder = "e.g. 192.168.31.222",
        aiLanStatusScanning = "⏳ Scanning Wi-Fi subnet for Ollama hosts…",
        aiLanStatusConnected = "🟢 Connected %1\$s (%2\$dms) · %3\$d models",
        aiLanStatusConnectedNoLatency = "🟢 Connected %1\$s · %2\$d models",
        aiLanStatusEmpty = "🟠 Connected %s, no chat models found",
        aiLanStatusNotFound = "⚪ No host found on subnet (enter PC IP below)",
        aiLanStatusConnectFailed = "🔴 Connection failed (check IP, Ollama network toggle & firewall)",
        aiCloudProviderLabel = "Cloud Provider",
        aiCloudProviders = listOf(
            "Google Gemini (AI Studio)",
            "DeepSeek",
            "Alibaba Qwen",
            "SiliconFlow",
            "OpenAI",
            "Custom Compatible"
        ),
        aiCloudUrlLabel = "Base URL",
        aiCloudApiKeyLabel = "API Key",
        aiCloudApiKeyPlaceholder = "%s (stored locally on device)",
        aiCloudActiveProfileLabel = "Active Cloud Profile",
        aiCloudBtnOpenConsole = "⚙ Manage",
        aiCloudEmptyHint = "No verified Cloud API profiles added yet",
        aiCloudBtnAddFirst = "+ Add Cloud API Profile",
        aiHealthStatusOnline = "Online · %dms",
        aiHealthStatusOnlineNoLatency = "Service Online",
        aiHealthStatusChecking = "Checking endpoint health…",
        aiHealthStatusRateLimited = "Online · Busy or rate-limited",
        aiHealthStatusInsufficientBalance = "Insufficient account balance",
        aiHealthStatusModelUnavailable = "Selected model unavailable or deprecated",
        aiHealthStatusOffline = "Invalid key or unreachable",
        aiHealthStatusIdle = "Health check pending",
        aiBtnCheckHealth = "↻ Ping",
        cloudConsoleTitle = "Cloud API Console",
        cloudConsoleSubtitle = "Keys stay on device; verified profiles appear in selector",
        cloudSectionSavedList = "VERIFIED CLOUD PROFILES",
        cloudBadgeInUse = "Active",
        cloudTierBadgePaid = "Paid",
        cloudTierBadgeFree = "Free Paced",
        cloudBtnAddAnother = "+ Add New Cloud API Service",
        cloudEditorTitleAdd = "Add Cloud API Service",
        cloudEditorTitleEdit = "Edit Cloud API Service",
        cloudBtnCustomProxy = "Custom Proxy",
        cloudBtnHideProxy = "Default URL",
        cloudBtnManualModel = "Custom ID",
        cloudBtnPresetModel = "Model List",
        cloudBtnFetchModels = "↻ Fetch",
        cloudBtnFetchingModels = "Fetching…",
        cloudBtnVerifyAndSave = "⚡ Verify & Save Profile",
        cloudBtnVerifying = "⏳ Verifying Endpoint…",
        cloudBtnCancelEdit = "Cancel",
        cloudVerifyHintMissingFields = "Please complete Base URL, API key and model name",
        cloudVerifyHintUiPreviewSaved = "✓ Added to verified profiles",
        cloudFetchHintMissingAuth = "Please enter a valid Base URL and API key first",
        cloudFetchHintSuccess = "✓ Fetched %d available chat models",
        cloudFetchHintEmpty = "Connected, no model list returned; enter model ID manually",
        cloudVerifyErrorAuth = "✕ Auth failed: Invalid or unauthorized API key",
        cloudVerifyErrorInsufficientBalance = "✕ Account balance is zero; please top up credits",
        cloudVerifyErrorModelNotFound = "✕ Model [%s] not found; check ID or fetch models",
        cloudVerifyErrorNetwork = "✕ Unreachable: Check Base URL or network connection",
        cloudVerifyErrorGeneric = "✕ Request rejected; verify proxy URL & model compatibility",
        cloudVerifySuccessSaved = "✓ Verified (%dms) & saved on device",
        itemAiModel = "Active Chat Model",
        itemAiModelSub = "Scan available Ollama models dynamically when connected",
        aiBtnRefreshModels = "↻ Scan Models",
        aiBtnRefreshingModels = "Scanning…",
        aiLocalStatusScanning = "⏳ Scanning local Ollama models…",
        aiLocalStatusConnected = "🟢 Local Ollama ready · %d chat models",
        aiLocalStatusEmpty = "🟠 Connected to Ollama, no chat models found",
        aiLocalStatusDisconnectedEmulator = "⚪ Host Ollama unreachable (ensure PC Ollama is running & allow local network)",
        aiLocalStatusDisconnectedUsb = "⚪ USB tunnel offline (start PC Ollama & run USB tunnel script)",
        aiLocalEmptyDropdownHint = "No models detected",
        aiCustomModelPlaceholder = "Enter or pick model ID (e.g. deepseek-chat)",
        aiConnectionStatusIdle = "⚪ Not tested yet",
        aiConnectionStatusUiPreview = "✦ UI Preview Ready (live ping in next step)",
        aiBtnTestConnection = "⚡ Test Link",
        aiOfflineStrategyLabel = "Offline Fallback Strategy",
        aiOfflineStrategySub = "Behavior when AI endpoint is unreachable",
        aiOfflineStrategyOptions = listOf("Heuristic (~pts)", "Keep Pending"),
        aiRecoveryWindowLabel = "Recovery Time Window",
        aiRecoveryWindowSub = "Max age of unarchived fallback cards to re-score",
        aiRecoveryWindowOptions = listOf("Within 6h", "Within 12h", "Within 24h"),
        aiRecoveryBatchLimitLabel = "Recovery Batch Limit",
        aiRecoveryBatchLimitSub = "Max sessions re-evaluated per reconnect (newest first)",
        aiRecoveryBatchLimitOptions = listOf("15 sessions", "25 sessions", "50 sessions")
    ),
    prefsAndData = PrefsAndDataStrings(
        sectionFiltering = "Noise Filtering Rules",
        summaryFilteringLeft = "Ad & Spam Auto-Folding",
        summaryFilteringOff = "Folding Off",
        itemAutoFold = "Auto-Fold Ad & Marketing Spam",
        itemAutoFoldSub = "Silently tuck high-confidence ads and muted sources into bottom vault",
        itemThreshold = "Ad Folding Strength",
        itemThresholdSub = "Folding scope increases from left to right; chats, mail & bills stay safe",
        thresholdOptions = listOf("Light", "Standard", "Enhanced", "Strong"),
        thresholdDescriptions = listOf(
            "Folds blatant sales, coupons & loan ads only; lets soft promos through",
            "Recommended · Folds all ads, VIP upsells & clickbait; keeps news & bills",
            "Also folds soft brand promos & referral columns; keeps routine news & alerts",
            "Maximum cleanup of borderline promos & invites; chats, mail & bills stay safe"
        ),
        sectionAppearance = "Appearance & Accessibility",
        summaryAppearanceLeft = "Language, Theme & Text Scale",
        summaryThemeDark = "Dark",
        summaryThemeLight = "Light",
        itemLanguage = "App Language",
        itemLanguageSub = "Switch UI & AI summary language (ZH / EN / SV)",
        itemDarkMode = "Dark Mode",
        itemDarkModeSub = "Enable low-glare dark interface",
        itemFontScale = "Text Scale & Weight",
        itemFontScaleSub = "Enlarge font size and weight to reduce eye strain",
        fontScaleOptions = listOf("Standard (1.0x)", "Large Bold (1.2x)", "Extra Large (1.35x)"),
        fontScaleShortLabels = listOf("1.0x", "1.2x", "1.35x"),
        itemHaptic = "Global Haptic Feedback",
        itemHapticSub = "Crisp tactile vibration on sliders and actions",
        sectionData = "Study Data & Storage",
        summaryDataLeft = "CSV Export & Database Maintenance",
        summaryDataRight = "Data Tools",
        summaryDataRightDebug = "Raw Export On",
        itemExportStudyCsv = "Export Anonymized Study Data (.zip)",
        itemExportStudyCsvSub = "Exports category, scores & dwell time only — zero chat text, summaries, or codes",
        exportStudyBtnActionShort = "Safe Export ▸",
        exportStudyShareChooserTitle = "Share InboxZero Anonymized Study Data",
        toastExportStudyReadyTemplate = "✅ Packed %d anonymized records (zero raw text)",
        itemDebugAllChannels = "Developer Mode",
        itemDebugAllChannelsSub = "Unlock debug compute channels (USB / Emulator) & raw cleartext diagnostic export",
        dialogDevModeTitle = "Enable Developer Mode?",
        dialogDevModeMessage = "Developer Mode is strictly for parser debugging and development. Enabling it exposes debug compute channels and allows exporting raw notification text.\n\nIf you are participating in the formal user study, please keep this OFF to protect your privacy.",
        dialogDevModeConfirm = "Enable Dev Mode",
        dialogDevModeCancel = "Keep Off",
        itemExportCsv = "Export Raw Diagnostic Bundle (Cleartext)",
        itemExportCsvSub = "Contains raw notification text, extras & SQLite snapshot (developer use only)",
        toastExportPending = "Building diagnostic bundle…",
        exportBtnActionShort = "Raw Export ▸",
        exportBtnBuildingShort = "Packing…",
        exportShareChooserTitle = "Share InboxZero Diagnostic Bundle",
        toastExportReadyTemplate = "✅ Packed %1\$d msgs & %2\$d raw logs",
        toastExportFailedTemplate = "❌ Export failed: %s",
        itemClearDb = "Clear Local Message Database",
        itemClearDbSub = "Permanently wipe all intercepted notification records",
        dialogClearTitle = "Clear Local Database?",
        dialogClearMessage = "This will permanently delete all intercepted notifications and AI scores in the 'messages' table. This action cannot be undone.\n\nPlease do not clear during an active User Study.",
        dialogConfirm = "Clear All",
        dialogCancel = "Cancel",
        toastDbCleared = "✅ Local message database cleared",
        sectionStudyStage = "Study Stage & Operating Mode",
        summaryStudyStageSub = "Sync usage logging, notification aggregation & AI triage",
        stageBadgeA = "Stage A · Baseline",
        stageBadgeB = "Stage B · Aggregation",
        stageBadgeC = "Stage C · AI Triage",
        stageBadgeCustom = "Custom Switches",
        stageTitleA = "Stage A: Native Habit Baseline",
        stageSubA = "Silently logs app usage & notification rhythm; inbox cards remain hidden",
        stageTitleB = "Stage B: Aggregation Only",
        stageSubB = "Chronological cross-app session aggregation without AI scoring or folding",
        stageTitleC = "Stage C: AI Semantic Triage",
        stageSubC = "Session aggregation + LLM urgency scoring, calm summaries & noise folding",
        devRawSwitchesHeader = "Developer Orthogonal Capability Switches",
        switchUsageTrackingTitle = "1. Track App & UI Usage",
        switchUsageTrackingSub = "Record screen unlocks, app foreground stays & inbox actions",
        switchMessageListeningTitle = "2. Listen to Notifications",
        switchMessageListeningSub = "Capture incoming OS notifications into aggregated inbox sessions",
        switchAiAnalysisTitle = "3. Enable AI Semantic Analysis",
        switchAiAnalysisSub = "Run LLM urgency scoring, calm summaries & noise vault (requires #2)",
        dialogStageSwitchTitleTemplate = "Switch to \"%s\"?",
        dialogStageSwitchBodyTemplate = "%1\$s\n\nBefore switching, please archive any completed items on your board. Your %2\$d remaining unarchived sessions will stay intact and automatically receive AI urgency scores, summaries, and noise folding.",
        dialogStageSwitchToBaselineBodyTemplate = "%1\$s\n\nBefore switching, please archive any completed items on your board. Your %2\$d remaining unarchived sessions will stay intact and revert to pure chronological display without AI scores, summaries, or folding.",
        dialogStageSwitchBodyCleanTemplate = "%s\n\nCapability switches will update immediately and this transition timestamp will be recorded (existing messages and scores remain intact).",
        dialogStageSwitchConfirm = "Confirm Switch",
        dialogStageSwitchGoTriage = "Archive Completed First",
        toastStageSwitchedTemplate = "✅ Switched to %s",
        aiPreconfigStandbyNotice = "Real-time AI scoring is currently inactive; you can still pre-configure and verify your Cloud API key here in advance.",
        aiSummaryLeftStandby = "Live AI inactive · Pre-configure & verify key",
        aiSummaryRightStandby = "Standby",
        archiveVaultLockedWhenListeningOff = "Archive Vault is paused while notification listening is disabled"
    ),
    analytics = AnalyticsStrings(
        insightStageScopeTemplate = "Scope: Current stage (since %1\$s · Day %2\$d)",
        insightUsagePermBadge = "● Usage Access Required",
        insightUsagePermTitle = "Enable Usage Access",
        insightUsagePermBody = "Grant usage access to measure foreground time across external apps locally on this device.",
        insightUsagePermBtn = "Enable",
        insightSectionPhoneOverview = "PHONE APP OVERVIEW",
        insightTodayAppTimeTitle = "Today's App Time",
        insightTodayAppTimeSubTemplate = "Stage total %1\$s · Avg %2\$s",
        insightTodayActiveAppsTitle = "Active Apps Today",
        insightActiveAppsCountTemplate = "%d apps",
        insightTopAppSubTemplate = "Top app: %1\$s (%2\$s)",
        insightStageActiveAppsFallbackSubTemplate = "%d active apps this stage",
        insightSectionTimeOverview = "BOARD VS EXTERNAL TIME",
        insightTodayBoardTimeTitle = "Today's Inbox Time",
        insightTodayBoardTimeSubTemplate = "%1\$d visits · %2\$d archived",
        insightTodayExternalTimeTitle = "Today's App Time",
        insightTodayExternalTimeSubTemplate = "%1\$d apps · %2\$d board jumps",
        insightSectionBaseMetrics = "AI NOISE REDUCTION & TRIAGE",
        insightFoldRateTitle = "AI Noise Folded",
        insightFoldRateSub = "%d low-priority items folded",
        insightFoldRateSubWithDismiss = "%1\$d folded · %2\$d shade-dismissed",
        insightInPlaceTitle = "In-Place Closed",
        insightInPlaceValueTemplate = "%d sessions",
        insightInPlaceSubTemplate = "Closed without jumping · %d%%",
        insightInPlaceEmptySub = "Focus sessions closed via summary or OTP",
        insightSectionAppRank = "APP TIME OVERVIEW & BREAKDOWN",
        insightAppRankScopeOptions = listOf("Today", "This Stage"),
        insightAppRankSummaryLeftToday = "%d active apps today",
        insightAppRankSummaryLeftStage = "%d active apps this stage",
        insightAppRankSummaryRightEmpty = "No data",
        insightAppRankLinkageSub = "%1\$d notifs · %2\$d board jumps",
        insightAppRankExpandMore = "Show %d more apps ▾",
        insightAppRankCollapse = "Collapse list ▴",
        insightAppRankEmptyHint = "No external foreground app usage recorded yet",
        insightSourceExternalLabel = "External Apps",
        insightSourceBoardLabel = "Inbox Board",
        insightExternalActiveSub = "%d active apps",
        insightBoardVisitsSub = "%1\$d visits · %2\$d archived",
        insightStageAPhoneTotalLabel = "Total App Time",
        insightStageAPhoneSub = "%1\$d apps · Avg %2\$s",
        insightBoardRankEmptyHint = "No card dwell recorded yet; browse or expand notifications to populate",
        insightSectionComposition = "NOTIFICATION COUNT BREAKDOWN",
        insightSectionCompositionAi = "COMPOSITION & AI NOISE FOLDING",
        insightAiFoldSummaryLeft = "%d evaluated notifications",
        insightAiFoldSummaryRight = "AI folded %s",
        insightStageBCountSummaryLeft = "%1\$d aggregated (%2\$d sources)",
        insightTabOptions = listOf("By Urgency", "By Source", "By Dwell"),
        insightCountTabOptions = listOf("By Urgency", "By Source"),
        insightDonutSummaryLeft = listOf(
            "By Urgency (%d msgs)",
            "By Source (%d types)",
            "By Board Dwell (%s)"
        ),
        insightDonutSummaryRight = listOf(
            "Low noise %s",
            "%1\$s %2\$s",
            "%1\$s %2\$s"
        ),
        insightCountDonutSummaryLeft = listOf(
            "By Urgency (%d msgs)",
            "By Source (%d types)"
        ),
        insightCountDonutSummaryRight = listOf(
            "Low noise %s",
            "%1\$s %2\$s"
        ),
        insightCenterTitleCount = "Evaluated",
        insightCenterTitleAggregated = "Aggregated",
        insightCenterTitleTime = "Board Dwell",
        insightUnitCount = "msgs",
        insightUnitMin = "min",
        sliceHighUrgency = "High Priority",
        sliceMedUrgency = "Normal Daily",
        sliceLowUrgency = "Low Noise",
        slicePlatformWeChat = "Chat",
        slicePlatformMail = "Work & Study",
        slicePlatformSocial = "Feed & Promos",
        slicePlatformSystem = "Life Services",
        sliceTimeWeChat = "Chat",
        sliceTimeMail = "Work & Study",
        sliceTimeOther = "Services & Feed",
        insightSectionDailyTrend = "DAILY TREND (CURRENT STAGE)",
        insightTrendModeOptions = listOf("App Time", "Inbox Time"),
        insightBarSummaryLeftStage = "Stage total %s",
        insightBarSummaryRight = "Avg %1\$s · Today %2\$s",
        insightDualBarSummaryLeft = "Apps %1\$s · Inbox %2\$s",
        insightDualBarSummaryRight = "Avg %1\$s / %2\$s",
        insightDualLegendExternal = "External Apps",
        insightDualLegendBoard = "Inbox Board (scaled)",
        insightDualSelectedDayTemplate = "%1\$s: Apps %2\$s · Inbox %3\$s",
        insightDualPreStageHint = "%s: Stage not started yet",
        insightDualAvgExternalPrefix = "Apps avg",
        insightDualAvgBoardPrefix = "Inbox avg",
        insightBarAvgPrefix = "Avg",
        insightTodayShort = "Today",
        insightEmptyHint = "No records yet; updates live as you triage notifications",
        weekDaysShort = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
        insightListeningOffBadge = "● Insights Disabled",
        insightListeningOffTitle = "Statistics Currently Paused",
        insightListeningOffBody = "Both usage tracking and notification listening are turned off. Enable either switch in Settings to view live statistics here."
    ),
    inbox = InboxStrings(
        inboxStatusAiActive = "● AI Shield Active",
        inboxStatusBaseline = "● Baseline Mode",
        inboxStatusThresholdPrefix = "Cutoff",
        inboxBtnSimulate = "+ Simulate",
        inboxCategoryTabs = listOf("All", "Chat", "Work", "Service", "Feed"),
        inboxGestureHint = "Tap: Peek · Double-Tap: Read · Swipe Left: Archive",
        badgeAnalyzingShort = "✦ ...",
        badgeUnitScore = "pts",
        inboxSectionFocus = "FOCUS INBOX",
        inboxSectionAllChrono = "ALL SESSIONS (BASELINE)",
        inboxQuickOpenLabel = "Open in:",
        inboxBtnOpenTargetWindow = "Open Chat / View",
        inboxBtnOpenSourceApp = "Open App",
        inboxBtnOpenSourceAppPlain = "Open App",
        inboxToastWindowFallbackApp = "Notification view expired; opened app instead",
        inboxBtnArchive = "Archive",
        inboxBtnMarkDone = "✓ Archive",
        inboxBtnPromote = "↑ Move to Focus",
        inboxBtnCopyCode = "📋 Copy",
        inboxToastCodeCopied = "✓ Copied %s (marked as read)",
        inboxToastAppUnavailable = "Target app is not installed",
        badgeInstantExpired = "Expired",
        inboxExpiredAuthTitle = "⏳ Expired Sign-in Verifications",
        inboxExpiredAuthBtnClear = "🧹 Clear Expired",
        feedbackPromptLabel = "AI score accurate?",
        feedbackBtnAccurate = "✓ Accurate",
        feedbackBtnInaccurate = "✎ Adjust",
        feedbackStatusAccurate = "Marked accurate",
        feedbackStatusCorrectedPrefix = "Calibrated: ",
        feedbackSliderHintPrefix = "Slide tier: ",
        feedbackHoldWhileOpenHint = "(moves on close)",
        feedbackBtnReset = "↺ Reset",
        feedbackTierLabels = listOf("Noise", "Low", "Med", "High", "Instant"),
        inboxPendingSingular = "%d message to be processed",
        inboxPendingPlural = "%d messages to be processed",
        inboxVaultTitle = "📦 Low-Priority & Ads Vault",
        inboxVaultFoldedPrefix = "Folded",
        inboxVaultFoldedSuffix = "",
        inboxVaultPeekPrefix = "Includes: ",
        inboxVaultBtnClearAll = "🧹 Clear All Noise",
        inboxVaultCollapseCountTemplate = "Collapse (%d)",
        inboxVaultExpandedHintTemplate = "%d items · Review below or clear all",
        inboxExpiredAuthExpandedHintTemplate = "%d expired codes · Clear in one tap",
        inboxEmptyTitle = "🎉 You've reached Inbox Zero",
        inboxEmptySubtitle = "No high-priority interruptions pending. Enjoy your focus time!",
        inboxBtnLoadOlderViewportTemplate = "↑ %1\$d / %2\$d · Tap to load earlier",
        inboxLabelReachedEarliestTemplate = "— Earliest message · %d total —",
        inboxPrivacyHiddenPrompt = "Message hidden by system; open app to view",
        inboxPrivacyHiddenSuffix = " (contains hidden message; open app to view)",
        inboxListeningOffBadge = "● Notification Aggregation Off",
        inboxListeningOffTitle = "Recording Native Screen Habits Only",
        inboxListeningOffBody = "Notification aggregation is turned off in this mode, so no cards are shown here. Please use your phone's native notification shade and apps as usual while keeping InboxZero running in the background."
    ),
    archive = ArchiveStrings(
        inboxTopPillAiPrefix = "AI Triage ",
        inboxTopPillArchiveTemplate = "Archived: %d",
        inboxBtnOpenArchiveVault = "Archive",
        itemArchiveVault = "Archived History Vault",
        itemArchiveVaultSub = "%d sessions stored · Search & restore to Inbox",
        itemArchiveVaultSubEmpty = "No archived sessions yet · Archived items appear here",
        btnOpenArchiveVaultShort = "Open ▸",
        archiveVaultTitle = "Archive Vault",
        archiveVaultSubtitle = "%1\$d sessions (%2\$d messages) archived",
        archiveVaultSubtitleEmpty = "Every archived notification stays searchable & restorable",
        archiveSortByArchived = "Archived Time",
        archiveSortByReceived = "Received Time",
        archiveSearchPlaceholder = "Search archive…",
        archiveTimeMetaTemplate = "Archived %1\$s · Received %2\$s",
        archiveTimeReceivedOnlyTemplate = "Received %s",
        archiveTimeJustNow = "Just now",
        archiveTimeTodayPrefix = "Today",
        archiveTimeYesterdayPrefix = "Yesterday",
        archiveBtnRestore = "↩ Restore to Inbox",
        archiveBtnRestoreShort = "↩ Restore",
        archiveToastRestored = "✓ Restored \"%s\" to Inbox",
        archiveEmptyTitle = "No Archived Notifications Yet",
        archiveEmptySubtitle = "Notifications you swipe-archive or clear from the noise vault are safely kept here",
        archiveNoMatchTitle = "No Matching Archived Items",
        archiveNoMatchSubtitle = "Try adjusting your search keywords or category filter above"
    ),
    rules = RuleStrings(
        itemPriorityRules = "Priority & Mute Rules",
        itemPriorityRulesSub = "%d custom highlight or mute rules active",
        itemPriorityRulesSubEmpty = "Manage VIP contacts, groups & muted keywords",
        btnManageRulesShort = "Manage ▸",
        feedPushCardTitleTemplate = "%s Push",
        smsPromoCardTitleTemplate = "%s Promo SMS",
        sourceRuleLabelContact = "Contact:",
        sourceRuleLabelGroup = "Group:",
        sourceRuleLabelEmailSender = "Sender:",
        sourceRuleLabelChannel = "Channel:",
        sourceRuleLabelServiceColumn = "Category:",
        sourceRuleLabelPushTrack = "Push:",
        sourceRuleLabelApp = "App:",
        sourceRuleBtnWhitelist = "Add to VIP",
        sourceRuleBtnWhitelisted = "In VIP List",
        sourceRuleBtnMuteContact = "Mute Contact",
        sourceRuleBtnMuteGroup = "Mute Group",
        sourceRuleBtnMuteEmailSender = "Mute Sender",
        sourceRuleBtnMuteChannel = "Mute Channel",
        sourceRuleBtnMuteServiceColumn = "Mute Category",
        sourceRuleBtnMuteSmsBrand = "Mute Promo SMS",
        sourceRuleBtnMuteAppPush = "Mute Push",
        sourceRuleBtnMuteApp = "Mute App",
        dialogMuteAppTitleTemplate = "⚠️ Mute entire \"%s\" app?",
        dialogMuteAppBodyFromPushTemplate = "Muting the entire app will fold all notifications from \"%s\"—including bills, travel orders, and important alerts—into the Low-Priority Vault.\n\nIf you only want to block ads and news, choose \"Mute App Push Only\".",
        dialogMuteAppBodyGeneralTemplate = "Muting the entire app will fold all notifications from \"%s\"—including bills, travel orders, and important alerts—into the Low-Priority Vault, which may cause you to miss critical updates.",
        dialogMuteAppBtnPushOnlyRecommended = "🔕 Mute App Push Only (Recommended)",
        dialogMuteAppBtnConfirmWholeApp = "🚫 Mute Entire App Anyway",
        dialogMuteAppBtnCancel = "Cancel",
        sourceRuleToastWhitelisted = "★ Added \"%s\" to VIP Whitelist",
        sourceRuleToastBlacklisted = "🔕 Muted \"%s\" via Blacklist",
        sourceRuleToastRemoved = "Removed rule for \"%s\"",
        sourceRuleToastAppMuted = "🚫 Muted all notifications from \"%s\"",
        sourceRuleToastAppUnmuted = "Unmuted app \"%s\"",
        ruleManageTitle = "Rules & Threshold",
        ruleBtnAddToggle = "+ Add",
        ruleBtnCloseAdd = "Close",
        ruleActionTabs = listOf("★ VIP Whitelist", "🔕 Mute Blacklist"),
        ruleWhitelistTargetTabs = listOf("Chat", "✦ Topic", "Keyword", "App"),
        ruleBlacklistTargetTabs = listOf("Chat / Group", "Mute Word", "App"),
        ruleTargetTabs = listOf("Contact / Group", "Keyword", "App"),
        ruleTargetShortBadges = listOf("Chat", "Word", "App"),
        ruleBadgeTopic = "Topic",
        ruleBadgeWhitelistKeyword = "Keyword",
        ruleBadgeMuteKeyword = "Muted",
        ruleInputPlaceholderContact = "Enter contact or group name…",
        ruleInputPlaceholderTopic = "Enter focus topic (e.g., thesis defense, apartment)…",
        ruleInputPlaceholderKeyword = "Enter priority keyword (e.g., interview, stipend)…",
        ruleInputPlaceholderBlacklistKeyword = "Enter exact ad phrase (e.g., flash sale, unsubscribe)…",
        ruleInputPlaceholderApp = "Pick an app above or enter package name…",
        ruleHintTopicAiBoost = "✦ AI understands meaning & boosts related notifications",
        ruleHintMuteKeywordGuard = "🛡 Only mutes confirmed ads/chatter; work & study notices stay safe",
        ruleBtnSave = "Save",
        ruleBtnDeleteShort = "Delete",
        ruleEmptyWhitelistTitle = "No VIP Whitelist Rules",
        ruleEmptyWhitelistSub = "Tap \"★ VIP\" inside any expanded card, or tap + Add above",
        ruleEmptyBlacklistTitle = "No Mute Blacklist Rules",
        ruleEmptyBlacklistSub = "Tap \"🔕 Mute\" inside any expanded card, or add promo keywords",
        ruleToastSaved = "✓ Rule saved",
        ruleToastDeleted = "Deleted \"%s\""
    )
)

// ============================================================================
// 🇸🇪 瑞典语词典实例 (SvStrings)
// ============================================================================
val SvStrings = AppStrings(
    settingsBase = SettingsBaseStrings(
        navInbox = "Inkorg",
        navInsights = "Insikter",
        navSettings = "Inställningar",
        placeholderSwipeHint = "👈 Svep åt sidan eller tryck på menyn nedan 👉",
        settingsPageTitle = "Inställningar",
        settingsPageSubtitle = "Systemskydd, AI-anslutning & lugna val",
        sectionService = "Tjänst & Åtkomst",
        summaryServiceLeft = "Aviseringstjänst, bakgrundsskydd & utv.-läge",
        itemNotificationService = "Aviseringstjänst",
        itemNotificationServiceSubOff = "Tillåt aviseringsåtkomst för lokal prioritering & sammanfattning",
        itemNotificationServiceSubOn = "Realtidslyssnare aktiv; data sparas endast lokalt",
        itemUsageStatsPermission = "Skärmtid & Användningsåtkomst",
        itemUsageStatsPermissionSubOff = "Tillåt användningsåtkomst för att logga appbyten & skärmtid",
        itemUsageStatsPermissionSubOn = "Användningsåtkomst aktiv; synkar appanvändning lokalt",
        statusRunning = "● Aktiv",
        statusRunningDev = "● Aktiv · Utv.",
        statusKeepAlivePending = "● Skydd saknas",
        statusUnauthorized = "● Ej behörig",
        btnGoSetup = "Ställ in ▸",
        itemBatteryUnrestricted = "Obegränsad bakgrundsström",
        itemBatteryUnrestrictedSubOff = "Förhindra att viloläge fryser aviseringstjänst & moln-AI",
        itemBatteryUnrestrictedSubOn = "Undantagen från batterioptimering i bakgrunden",
        itemKeepAliveGuide = "Bakgrundslås & Autostart",
        itemKeepAliveGuideSubOff = "Tillåt autostart & lås kortet i Senaste appar mot rensning",
        itemKeepAliveGuideSubOn = "Autostart & kortlås bekräftat (tryck för att visa guide)",
        dialogKeepAliveTitleTemplate = "Bakgrundsguide (%s)",
        dialogKeepAliveIntro = "Android tillåter inte appar att låsa kort via kod. Utför dessa två engångssteg:",
        dialogKeepAliveStep1Title = "① Tillåt autostart & bakgrundsaktivitet",
        dialogKeepAliveStep1Btn = "Öppna Autostart / Appinfo ▸",
        dialogKeepAliveStep2Title = "② Lås kortet i Senaste appar",
        dialogKeepAliveBtnMarkDone = "Markera klar",
        dialogKeepAliveBtnResetMark = "Återställ",
        dialogKeepAliveBtnClose = "Stäng",
        keepAliveVendorNames = listOf(
            "HONOR MagicOS",
            "HUAWEI HarmonyOS/EMUI",
            "Xiaomi HyperOS/MIUI",
            "vivo OriginOS",
            "OPPO ColorOS",
            "Samsung One UI",
            "Generisk Android"
        ),
        keepAliveVendorStep1Tips = listOf(
            "Tryck nedan för att öppna Appstart, hitta InboxZero, stäng av 'Hantera automatiskt' och aktivera 'Autostart' & 'Kör i bakgrunden'.",
            "Tryck nedan för att öppna Appstart, hitta InboxZero, stäng av 'Hantera automatiskt' och aktivera 'Autostart' & 'Kör i bakgrunden'.",
            "Tryck nedan för att öppna Säkerhet → Autostart, aktivera för InboxZero och välj 'Inga begränsningar' under batteri.",
            "Tryck nedan för att öppna Behörigheter och aktivera 'Autostart' & 'Hög bakgrundsförbrukning' för InboxZero.",
            "Tryck nedan för att öppna Batteri / Apphantering och aktivera 'Autostart' & 'Bakgrundsaktivitet' för InboxZero.",
            "Tryck nedan för att öppna Batteri, kontrollera att InboxZero inte ligger under Djupvila och välj 'Obegränsad'.",
            "Tryck nedan för att öppna Appinfo → Batterianvändning, välj 'Obegränsad' och tillåt bakgrundsdata."
        ),
        keepAliveVendorStep2Tips = listOf(
            "Svep upp och håll kvar till Senaste appar → dra nedåt på InboxZero-kortet tills låsikonen 🔒 visas.",
            "Svep upp och håll kvar till Senaste appar → dra nedåt på InboxZero-kortet och släpp tills 🔒 visas.",
            "Öppna Senaste appar → håll ned på InboxZero-kortet och tryck på låsikonen 🔒.",
            "Öppna Senaste appar → tryck på pilen vid InboxZero högst upp på kortet och välj 'Lås' (🔒).",
            "Öppna Senaste appar → tryck på '⋮' uppe till höger på InboxZero-kortet och välj 'Lås' (🔒).",
            "Öppna Senaste appar → tryck på appikonen ovanför InboxZero-kortet och välj 'Håll öppen' (🔒).",
            "Undvik att svepa bort InboxZero i Senaste appar; aktivera 'Lås / Håll öppen' om din telefon stöder det."
        )
    ),
    aiAndCloud = AiAndCloudStrings(
        sectionAiEngine = "AI-motor & Modeller",
        summaryAiLeftOn = "Smart prioriteringsmotor aktiv",
        summaryAiLeftOff = "AI avstängd (Kronologisk)",
        summaryAiRightBaseline = "Baslinjeläge",
        itemAiEngine = "Hybrid AI-brådskemotor",
        itemAiEngineSubOn = "Aktivera LLM-poäng, lugna sammanfattningar & snabbsvar",
        itemAiEngineSubOff = "AI avstängd, kronologisk ordning",
        aiEndpointModeLabel = "Beräkningskälla",
        aiEndpointModeTabs = listOf("USB-tunnel", "LAN-värd", "Moln-API"),
        aiModeSummaryPrefix = listOf("Lokal", "LAN", "Moln"),
        aiChannelTabEmulator = "Emulator direkt",
        aiChannelTabEmulatorShort = "Emulator",
        aiChannelTabUsb = "USB-tunnel",
        aiChannelTabUsbShort = "USB",
        aiChannelTabLan = "LAN-värd",
        aiChannelTabCloud = "Moln-API",
        aiWheelActiveBadge = "● Aktiv",
        aiChannelSubEmulator = "Värd direkt",
        aiChannelSubUsb = "USB-kabel",
        aiChannelSubLan = "Wi-Fi LAN",
        aiChannelSubCloud = "Moln-LLM",
        aiLocalTunnelLabel = "Lokal Ollama-adress",
        aiLocalTunnelBadge = "ADB-tunnel",
        aiLocalEmulatorBadge = "Emulator direkt",
        aiLanUrlLabel = "LAN-serveradress (Base URL)",
        aiLanUrlPlaceholder = "http://192.168.1.100:11434/v1",
        aiLanHostSelectLabel = "Upptäckta LAN-värdar",
        aiLanBtnScan = "↻ Skanna LAN",
        aiLanBtnManualIp = "Manuell IP",
        aiLanBtnCollapseIp = "Dölj",
        aiLanBtnConnect = "Anslut",
        aiLanManualIpLabel = "Ange datorns LAN-IP (port 11434 fylls i)",
        aiLanManualIpPlaceholder = "t.ex. 192.168.31.222",
        aiLanStatusScanning = "⏳ Söker efter Ollama-värdar på Wi-Fi…",
        aiLanStatusConnected = "🟢 Ansluten %1\$s (%2\$dms) · %3\$d modeller",
        aiLanStatusConnectedNoLatency = "🟢 Ansluten %1\$s · %2\$d modeller",
        aiLanStatusEmpty = "🟠 Ansluten %s, inga chattmodeller",
        aiLanStatusNotFound = "⚪ Ingen värd hittades (ange datorns IP nedan)",
        aiLanStatusConnectFailed = "🔴 Anslutning misslyckades (kontrollera IP, Ollama & brandvägg)",
        aiCloudProviderLabel = "Molnleverantör",
        aiCloudProviders = listOf(
            "Google Gemini (AI Studio)",
            "DeepSeek",
            "Alibaba Qwen",
            "SiliconFlow",
            "OpenAI",
            "Anpassad kompatibel"
        ),
        aiCloudUrlLabel = "Basadress (Base URL)",
        aiCloudApiKeyLabel = "API-nyckel (API Key)",
        aiCloudApiKeyPlaceholder = "%s (sparas endast lokalt)",
        aiCloudActiveProfileLabel = "Aktiv molnprofil",
        aiCloudBtnOpenConsole = "⚙ Hantera",
        aiCloudEmptyHint = "Inga verifierade moln-API-profiler ännu",
        aiCloudBtnAddFirst = "+ Lägg till moln-API",
        aiHealthStatusOnline = "Online · %dms",
        aiHealthStatusOnlineNoLatency = "Tjänst online",
        aiHealthStatusChecking = "Kontrollerar status…",
        aiHealthStatusRateLimited = "Online · Upptagen eller begränsad",
        aiHealthStatusInsufficientBalance = "Otillräckligt kontosaldo",
        aiHealthStatusModelUnavailable = "Vald modell ej tillgänglig",
        aiHealthStatusOffline = "Ogiltig nyckel eller nås ej",
        aiHealthStatusIdle = "Väntar på kontroll",
        aiBtnCheckHealth = "↻ Testa",
        cloudConsoleTitle = "Moln-API-konsol",
        cloudConsoleSubtitle = "Nycklar sparas lokalt; verifierade profiler visas i listan",
        cloudSectionSavedList = "VERIFIERADE MOLNPROFILER",
        cloudBadgeInUse = "Aktiv",
        cloudTierBadgePaid = "Betald",
        cloudTierBadgeFree = "Gratis",
        cloudBtnAddAnother = "+ Lägg till ny molntjänst",
        cloudEditorTitleAdd = "Lägg till moln-API-tjänst",
        cloudEditorTitleEdit = "Redigera moln-API-tjänst",
        cloudBtnCustomProxy = "Egen URL",
        cloudBtnHideProxy = "Standard-URL",
        cloudBtnManualModel = "Ange ID",
        cloudBtnPresetModel = "Modellista",
        cloudBtnFetchModels = "↻ Hämta",
        cloudBtnFetchingModels = "Hämtar…",
        cloudBtnVerifyAndSave = "⚡ Verifiera & spara",
        cloudBtnVerifying = "⏳ Verifierar…",
        cloudBtnCancelEdit = "Avbryt",
        cloudVerifyHintMissingFields = "Fyll i basadress, API-nyckel och modellnamn",
        cloudVerifyHintUiPreviewSaved = "✓ Sparad i verifierade profiler",
        cloudFetchHintMissingAuth = "Ange giltig basadress och API-nyckel först",
        cloudFetchHintSuccess = "✓ Hämtade %d tillgängliga chattmodeller",
        cloudFetchHintEmpty = "Ansluten men ingen lista; ange modell-ID manuellt",
        cloudVerifyErrorAuth = "✕ Autentisering misslyckades: Ogiltig API-nyckel",
        cloudVerifyErrorInsufficientBalance = "✕ Kontosaldot är noll; fyll på krediter",
        cloudVerifyErrorModelNotFound = "✕ Modellen [%s] hittades inte",
        cloudVerifyErrorNetwork = "✕ Nås ej: Kontrollera adress eller nätverk",
        cloudVerifyErrorGeneric = "✕ Begäran avvisades; kontrollera adress & modell",
        cloudVerifySuccessSaved = "✓ Verifierad (%dms) & sparad lokalt",
        itemAiModel = "Aktiv chattmodell",
        itemAiModelSub = "Sök tillgängliga Ollama-modeller dynamiskt",
        aiBtnRefreshModels = "↻ Uppdatera",
        aiBtnRefreshingModels = "Söker…",
        aiLocalStatusScanning = "⏳ Söker lokala Ollama-modeller…",
        aiLocalStatusConnected = "🟢 Lokal Ollama redo · %d modeller",
        aiLocalStatusEmpty = "🟠 Ansluten till Ollama, inga chattmodeller",
        aiLocalStatusDisconnectedEmulator = "⚪ Värd-Ollama nås ej (kontrollera Ollama & tillåt lokalt nätverk)",
        aiLocalStatusDisconnectedUsb = "⚪ USB-tunnel frånkopplad (starta Ollama & kör USB-skript)",
        aiLocalEmptyDropdownHint = "Inga modeller hittades",
        aiCustomModelPlaceholder = "Ange eller välj modell-ID",
        aiConnectionStatusIdle = "⚪ Ej testad ännu",
        aiConnectionStatusUiPreview = "✦ UI-förhandsgranskning redo",
        aiBtnTestConnection = "⚡ Testa länk",
        aiOfflineStrategyLabel = "Offline-reservstrategi",
        aiOfflineStrategySub = "Beteende när AI-servern inte kan nås",
        aiOfflineStrategyOptions = listOf("Heuristik (~p)", "Behåll väntande"),
        aiRecoveryWindowLabel = "Återhämtningsfönster",
        aiRecoveryWindowSub = "Tidsgräns för ombedömning av reservkort",
        aiRecoveryWindowOptions = listOf("Inom 6 tim", "Inom 12 tim", "Inom 24 tim"),
        aiRecoveryBatchLimitLabel = "Max antal per omgång",
        aiRecoveryBatchLimitSub = "Max konversationer per återanslutning (nyast först)",
        aiRecoveryBatchLimitOptions = listOf("15 konv.", "25 konv.", "50 konv.")
    ),
    prefsAndData = PrefsAndDataStrings(
        sectionFiltering = "Brusfiltrering",
        summaryFilteringLeft = "Automatisk döljning av reklam",
        summaryFilteringOff = "Döljning av",
        itemAutoFold = "Dölj reklam & marknadsföring",
        itemAutoFoldSub = "Samla tyst bekräftad reklam och tystade källor i bottenvalvet",
        itemThreshold = "Styrka för reklamfilter",
        itemThresholdSub = "Filtreringen ökar från vänster till höger; chattar, mejl & fakturor skyddas",
        thresholdOptions = listOf("Lätt", "Standard", "Utökad", "Stark"),
        thresholdDescriptions = listOf(
            "Döljer endast tydlig rea-, kupong- och lånereklam; släpper igenom kampanjer",
            "Rekommenderas · Döljer all reklam, VIP-sälj & clickbait; behåller nyheter & fakturor",
            "Döljer även mjuk varumärkesreklam; behåller vanliga nyheter och notiser",
            "Maximal städning av gränsfallsreklam & inbjudningar; chattar, mejl & fakturor skyddas"
        ),
        sectionAppearance = "Utseende & Tillgänglighet",
        summaryAppearanceLeft = "Språk, tema & textstorlek",
        summaryThemeDark = "Mörkt",
        summaryThemeLight = "Ljust",
        itemLanguage = "Språk",
        itemLanguageSub = "Byt språk för gränssnitt och AI-sammanfattning",
        itemDarkMode = "Mörkt läge",
        itemDarkModeSub = "Aktivera mörkt tema med låg bländning",
        itemFontScale = "Textstorlek & fetstil",
        itemFontScaleSub = "Förstora text och vikt för bekvämare läsning",
        fontScaleOptions = listOf("Standard (1.0x)", "Stor fet (1.2x)", "Extra stor (1.35x)"),
        fontScaleShortLabels = listOf("1.0x", "1.2x", "1.35x"),
        itemHaptic = "Haptisk respons",
        itemHapticSub = "Mjuk vibration vid reglage och knapptryck",
        sectionData = "Studiedata & Lagring",
        summaryDataLeft = "CSV-export & databasunderhåll",
        summaryDataRight = "Dataverktyg",
        summaryDataRightDebug = "Råexport på",
        itemExportStudyCsv = "Exportera anonymiserad studiedata (.zip)",
        itemExportStudyCsvSub = "Endast kategori, poäng & tidsstatistik — ingen chatttext, sammanfattning eller koder",
        exportStudyBtnActionShort = "Säker export ▸",
        exportStudyShareChooserTitle = "Dela InboxZero anonymiserad studiedata",
        toastExportStudyReadyTemplate = "✅ Packade %d anonymiserade poster (ingen råtext)",
        itemDebugAllChannels = "Utvecklarläge",
        itemDebugAllChannelsSub = "Lås upp felsökningskanaler (USB / Emulator) & rådataexport i klartext",
        dialogDevModeTitle = "Aktivera utvecklarläge?",
        dialogDevModeMessage = "Utvecklarläget är endast avsett för utveckling och felsökning. Det visar felsökningskanaler och tillåter export av aviseringar i klartext.\n\nOm du deltar i användarstudien, behåll detta AV för att skydda din integritet.",
        dialogDevModeConfirm = "Aktivera",
        dialogDevModeCancel = "Behåll av",
        itemExportCsv = "Exportera rått diagnostikpaket (Klartext)",
        itemExportCsvSub = "Innehåller råtext, systemloggar och databassnapshot (endast för utvecklare)",
        toastExportPending = "Skapar diagnostikpaket…",
        exportBtnActionShort = "Råexport ▸",
        exportBtnBuildingShort = "Packar…",
        exportShareChooserTitle = "Dela InboxZero diagnostikpaket",
        toastExportReadyTemplate = "✅ Packade %1\$d meddelanden & %2\$d råloggar",
        toastExportFailedTemplate = "❌ Export misslyckades: %s",
        itemClearDb = "Rensa lokal meddelandedatabas",
        itemClearDbSub = "Radera alla sparade aviseringar permanent (kan ej ångras)",
        dialogClearTitle = "Rensa lokal databas?",
        dialogClearMessage = "Detta raderar permanent alla sparade aviseringar och AI-poäng i tabellen 'messages'. Åtgärden kan inte ångras.\n\nRensa inte under pågående användarstudie.",
        dialogConfirm = "Rensa allt",
        dialogCancel = "Avbryt",
        toastDbCleared = "✅ Den lokala databasen har rensats",
        sectionStudyStage = "Studiefas & Driftläge",
        summaryStudyStageSub = "Synkronisera användningslogg, aggregering & AI-analys",
        stageBadgeA = "Fas A · Baslinje",
        stageBadgeB = "Fas B · Aggregering",
        stageBadgeC = "Fas C · AI-analys",
        stageBadgeCustom = "Anpassat läge",
        stageTitleA = "Fas A: Naturlig baslinje",
        stageSubA = "Loggar appanvändning & aviseringsrytm tyst; inkorgskort är dolda",
        stageTitleB = "Fas B: Endast aggregering",
        stageSubB = "Kronologisk samtalsaggregering utan AI-poäng eller brusvikning",
        stageTitleC = "Fas C: AI-driven prioritering",
        stageSubC = "Samtalsaggregering + LLM-brådskepoäng, lugna sammanfattningar & brusfack",
        devRawSwitchesHeader = "Fristående utvecklarreglage",
        switchUsageTrackingTitle = "1. Logga appanvändning",
        switchUsageTrackingSub = "Spela in skärmupplåsningar, apptider & interaktioner",
        switchMessageListeningTitle = "2. Lyssna på aviseringar",
        switchMessageListeningSub = "Fånga systemaviseringar och samla dem i inkorgen",
        switchAiAnalysisTitle = "3. Aktivera AI-semantisk analys",
        switchAiAnalysisSub = "Kör LLM-prioritering, sammanfattning & brusvikning (kräver #2)",
        dialogStageSwitchTitleTemplate = "Byt till \"%s\"?",
        dialogStageSwitchBodyTemplate = "%1\$s\n\nArkivera gärna färdiga ärenden i inkorgen före bytet. Dina %2\$d kvarvarande aktiva samtal behålls och får automatiskt AI-poäng, sammanfattningar och brusvikning.",
        dialogStageSwitchToBaselineBodyTemplate = "%1\$s\n\nArkivera gärna färdiga ärenden i inkorgen före bytet. Dina %2\$d kvarvarande aktiva samtal behålls och visas i ren kronologisk ordning utan AI-poäng eller sammanfattning.",
        dialogStageSwitchBodyCleanTemplate = "%s\n\nFunktionsreglagen uppdateras direkt och tidsstämpeln sparas i loggtabellen (befintliga meddelanden och poäng behålls).",
        dialogStageSwitchConfirm = "Bekräfta byte",
        dialogStageSwitchGoTriage = "Ordna inkorg först",
        toastStageSwitchedTemplate = "✅ Bytte till %s",
        aiPreconfigStandbyNotice = "AI-poängsättning är inaktiv i nuvarande fas; du kan ändå förkonfigurera och testa din moln-API-nyckel här.",
        aiSummaryLeftStandby = "Realtids-AI inaktiv · Förkonfigurera nyckel",
        aiSummaryRightStandby = "Viloläge",
        archiveVaultLockedWhenListeningOff = "Arkivet är pausat när aviseringslyssning är avstängd"
    ),
    analytics = AnalyticsStrings(
        insightStageScopeTemplate = "Omfång: Nuvarande fas (sedan %1\$s · Dag %2\$d)",
        insightUsagePermBadge = "● Behörighet saknas",
        insightUsagePermTitle = "Aktivera användningsåtkomst",
        insightUsagePermBody = "Ge åtkomst för att mäta skärmtid i externa appar lokalt på enheten.",
        insightUsagePermBtn = "Aktivera",
        insightSectionPhoneOverview = "APPÖVERSIKT",
        insightTodayAppTimeTitle = "Apptid idag",
        insightTodayAppTimeSubTemplate = "Fas totalt %1\$s · Snitt %2\$s",
        insightTodayActiveAppsTitle = "Aktiva appar idag",
        insightActiveAppsCountTemplate = "%d st",
        insightTopAppSubTemplate = "Mest använd: %1\$s (%2\$s)",
        insightStageActiveAppsFallbackSubTemplate = "%d aktiva appar denna fas",
        insightSectionTimeOverview = "INKORG VS EXTERN TID",
        insightTodayBoardTimeTitle = "Inkorgstid idag",
        insightTodayBoardTimeSubTemplate = "%1\$d besök · %2\$d arkiverade",
        insightTodayExternalTimeTitle = "Apptid idag",
        insightTodayExternalTimeSubTemplate = "%1\$d appar · %2\$d app-hopp",
        insightSectionBaseMetrics = "AI-BRUSREDUKTION & AVSLUT",
        insightFoldRateTitle = "AI-brus filtrerat",
        insightFoldRateSub = "%d lågprio-notiser undanlagda",
        insightFoldRateSubWithDismiss = "%1\$d vikta · %2\$d bortrensade",
        insightInPlaceTitle = "Direkt avslutade",
        insightInPlaceValueTemplate = "%d st",
        insightInPlaceSubTemplate = "Arkiverade utan hopp · %d%%",
        insightInPlaceEmptySub = "Sessioner avslutade via sammanfattning/kod",
        insightSectionAppRank = "APPTID ÖVERSIKT & FÖRDELNING",
        insightAppRankScopeOptions = listOf("Idag", "Denna fas"),
        insightAppRankSummaryLeftToday = "%d aktiva appar idag",
        insightAppRankSummaryLeftStage = "%d aktiva appar i fasen",
        insightAppRankSummaryRightEmpty = "Inga data",
        insightAppRankLinkageSub = "%1\$d notiser · %2\$d inkorgshopp",
        insightAppRankExpandMore = "Visa %d fler appar ▾",
        insightAppRankCollapse = "Fäll ihop ▴",
        insightAppRankEmptyHint = "Ingen extern appanvändning registrerad ännu",
        insightSourceExternalLabel = "Externa appar",
        insightSourceBoardLabel = "Inkorg",
        insightExternalActiveSub = "%d aktiva appar",
        insightBoardVisitsSub = "%1\$d besök · %2\$d arkiverade",
        insightStageAPhoneTotalLabel = "Total apptid",
        insightStageAPhoneSub = "%1\$d appar · Snitt %2\$s",
        insightBoardRankEmptyHint = "Ingen korttid registrerad ännu; bläddra eller öppna notiser",
        insightSectionComposition = "NOTISANTAL PER KATEGORI",
        insightSectionCompositionAi = "FÖRDELNING & AI-BRUSFILTER",
        insightAiFoldSummaryLeft = "%d utvärderade notiser",
        insightAiFoldSummaryRight = "AI-filtrerat %s",
        insightStageBCountSummaryLeft = "%1\$d samlade (%2\$d källor)",
        insightTabOptions = listOf("Brådska", "Källa", "Tid"),
        insightCountTabOptions = listOf("Brådska", "Källa"),
        insightDonutSummaryLeft = listOf(
            "Efter brådska (%d st)",
            "Efter källa (%d typer)",
            "Efter inkorgstid (%s)"
        ),
        insightDonutSummaryRight = listOf(
            "Lågprio %s",
            "%1\$s %2\$s",
            "%1\$s %2\$s"
        ),
        insightCountDonutSummaryLeft = listOf(
            "Efter brådska (%d st)",
            "Efter källa (%d typer)"
        ),
        insightCountDonutSummaryRight = listOf(
            "Lågprio %s",
            "%1\$s %2\$s"
        ),
        insightCenterTitleCount = "Utvärderade",
        insightCenterTitleAggregated = "Samlade",
        insightCenterTitleTime = "Inkorgstid",
        insightUnitCount = "st",
        insightUnitMin = "min",
        sliceHighUrgency = "Hög prioritet",
        sliceMedUrgency = "Normal vardag",
        sliceLowUrgency = "Lågprio brus",
        slicePlatformWeChat = "Chatt",
        slicePlatformMail = "Jobb & Studier",
        slicePlatformSocial = "Flöde & Reklam",
        slicePlatformSystem = "Tjänster",
        sliceTimeWeChat = "Chatt",
        sliceTimeMail = "Jobb & Studier",
        sliceTimeOther = "Tjänster & Flöde",
        insightSectionDailyTrend = "DAGLIG TREND (DENNA FAS)",
        insightTrendModeOptions = listOf("Apptid", "Inkorgstid"),
        insightBarSummaryLeftStage = "Fas totalt %s",
        insightBarSummaryRight = "Snitt %1\$s · Idag %2\$s",
        insightDualBarSummaryLeft = "Appar %1\$s · Inkorg %2\$s",
        insightDualBarSummaryRight = "Snitt %1\$s / %2\$s",
        insightDualLegendExternal = "Externa appar",
        insightDualLegendBoard = "Inkorg (separat skala)",
        insightDualSelectedDayTemplate = "%1\$s: Appar %2\$s · Inkorg %3\$s",
        insightDualPreStageHint = "%s: Fasen har inte startat ännu",
        insightDualAvgExternalPrefix = "Appar snitt",
        insightDualAvgBoardPrefix = "Inkorg snitt",
        insightBarAvgPrefix = "Snitt",
        insightTodayShort = "Idag",
        insightEmptyHint = "Inga poster ännu; uppdateras i realtid vid användning",
        weekDaysShort = listOf("Mån", "Tis", "Ons", "Tor", "Fre", "Lör", "Sön"),
        insightListeningOffBadge = "● Statistik avstängd",
        insightListeningOffTitle = "Statistik är pausad",
        insightListeningOffBody = "Både användningsspårning och aviseringslyssning är avstängda. Aktivera valfri växel i Inställningar för att visa statistik."
    ),
    inbox = InboxStrings(
        inboxStatusAiActive = "● AI-skydd aktivt",
        inboxStatusBaseline = "● Baslinjeläge",
        inboxStatusThresholdPrefix = "Gräns",
        inboxBtnSimulate = "+ Simulera",
        inboxCategoryTabs = listOf("Alla", "Chatt", "Jobb", "Tjänst", "Flöde"),
        inboxGestureHint = "Tryck: Detalj · Dubbeltryck: Läst · Svep vänster: Arkivera",
        badgeAnalyzingShort = "✦ ...",
        badgeUnitScore = "p",
        inboxSectionFocus = "FOKUSINKORG",
        inboxSectionAllChrono = "ALLA CHATTAR (BASLINJE)",
        inboxQuickOpenLabel = "Öppna i:",
        inboxBtnOpenTargetWindow = "Öppna vy",
        inboxBtnOpenSourceApp = "Öppna app",
        inboxBtnOpenSourceAppPlain = "Öppna app",
        inboxToastWindowFallbackApp = "Aviseringsvyn har löpt ut; öppnade appen istället",
        inboxBtnArchive = "Arkivera",
        inboxBtnMarkDone = "✓ Arkivera",
        inboxBtnPromote = "↑ Flytta till fokus",
        inboxBtnCopyCode = "📋 Kopiera",
        inboxToastCodeCopied = "✓ Kopierade %s (markerad som läst)",
        inboxToastAppUnavailable = "Appen är inte installerad",
        badgeInstantExpired = "Utgången",
        inboxExpiredAuthTitle = "⏳ Utgångna inloggningsverifieringar",
        inboxExpiredAuthBtnClear = "🧹 Rensa utgångna",
        feedbackPromptLabel = "Rätt AI-poäng?",
        feedbackBtnAccurate = "✓ Rätt",
        feedbackBtnInaccurate = "✎ Ändra",
        feedbackStatusAccurate = "Markerad rätt",
        feedbackStatusCorrectedPrefix = "Ändrad: ",
        feedbackSliderHintPrefix = "Dra nivå: ",
        feedbackHoldWhileOpenHint = "(flyttas vid stängning)",
        feedbackBtnReset = "↺ Återställ",
        feedbackTierLabels = listOf("Brus", "Låg", "Medel", "Hög", "Direkt"),
        inboxPendingSingular = "%d meddelande att behandla",
        inboxPendingPlural = "%d meddelanden att behandla",
        inboxVaultTitle = "📦 Lågprio & Reklamvalv",
        inboxVaultFoldedPrefix = "Dolda",
        inboxVaultFoldedSuffix = "st",
        inboxVaultPeekPrefix = "Innehåller: ",
        inboxVaultBtnClearAll = "🧹 Rensa allt brus",
        inboxVaultCollapseCountTemplate = "Dölj (%d)",
        inboxVaultExpandedHintTemplate = "%d objekt · Granska eller rensa alla",
        inboxExpiredAuthExpandedHintTemplate = "%d utgångna koder · Rensa direkt",
        inboxEmptyTitle = "🎉 Inkorgen är tom (Inbox Zero)",
        inboxEmptySubtitle = "Inga brådskande avbrott just nu. Njut av din fokustid!",
        inboxBtnLoadOlderViewportTemplate = "↑ %1\$d / %2\$d · Tryck för äldre",
        inboxLabelReachedEarliestTemplate = "— Äldsta meddelandet · %d totalt —",
        inboxPrivacyHiddenPrompt = "Meddelandet döljs av systemet; öppna appen för att visa",
        inboxPrivacyHiddenSuffix = " (innehåller dolt meddelande; öppna appen)",
        inboxListeningOffBadge = "● Aviseringsaggregering av",
        inboxListeningOffTitle = "Loggar endast naturlig skärmanvändning",
        inboxListeningOffBody = "Aviseringsaggregering är avstängd i denna fas och inga kort visas här. Använd telefonens vanliga aviseringsfält och appar som vanligt och låt InboxZero köra i bakgrunden."
    ),
    archive = ArchiveStrings(
        inboxTopPillAiPrefix = "AI-filter ",
        inboxTopPillArchiveTemplate = "Arkiverade: %d",
        inboxBtnOpenArchiveVault = "Arkiv",
        itemArchiveVault = "Arkiverad meddelandehistorik",
        itemArchiveVaultSub = "%d trådar lagrade · Sök & återställ till inkorg",
        itemArchiveVaultSubEmpty = "Inga arkiverade trådar ännu",
        btnOpenArchiveVaultShort = "Öppna ▸",
        archiveVaultTitle = "Arkivvalv",
        archiveVaultSubtitle = "%1\$d trådar (%2\$d meddelanden) arkiverade",
        archiveVaultSubtitleEmpty = "Alla arkiverade aviseringar kan sökas och återställas",
        archiveSortByArchived = "Arkivtid",
        archiveSortByReceived = "Mottagen tid",
        archiveSearchPlaceholder = "Sök i arkivet…",
        archiveTimeMetaTemplate = "Arkiverad %1\$s · Mottagen %2\$s",
        archiveTimeReceivedOnlyTemplate = "Mottagen %s",
        archiveTimeJustNow = "Nyss",
        archiveTimeTodayPrefix = "Idag",
        archiveTimeYesterdayPrefix = "Igår",
        archiveBtnRestore = "↩ Återställ till inkorg",
        archiveBtnRestoreShort = "↩ Återställ",
        archiveToastRestored = "✓ Återställde \"%s\" till inkorgen",
        archiveEmptyTitle = "Inga arkiverade aviseringar ännu",
        archiveEmptySubtitle = "Aviseringar som arkiveras sparas säkert här och kan alltid återställas",
        archiveNoMatchTitle = "Inga matchande arkiverade objekt",
        archiveNoMatchSubtitle = "Prova ett annat sökord eller byt kategorifilter ovan"
    ),
    rules = RuleStrings(
        itemPriorityRules = "Prioritets- & tystnadsregler",
        itemPriorityRulesSub = "%d aktiva anpassade regler",
        itemPriorityRulesSubEmpty = "Hantera VIP-kontakter, grupper & tystade ord",
        btnManageRulesShort = "Hantera ▸",
        feedPushCardTitleTemplate = "%s-notiser",
        smsPromoCardTitleTemplate = "%s Reklam-SMS",
        sourceRuleLabelContact = "Kontakt:",
        sourceRuleLabelGroup = "Grupp:",
        sourceRuleLabelEmailSender = "Avsändare:",
        sourceRuleLabelChannel = "Kanal:",
        sourceRuleLabelServiceColumn = "Kategori:",
        sourceRuleLabelPushTrack = "Push:",
        sourceRuleLabelApp = "App:",
        sourceRuleBtnWhitelist = "Lägg till VIP",
        sourceRuleBtnWhitelisted = "I VIP-listan",
        sourceRuleBtnMuteContact = "Tysta kontakt",
        sourceRuleBtnMuteGroup = "Tysta grupp",
        sourceRuleBtnMuteEmailSender = "Tysta avsändare",
        sourceRuleBtnMuteChannel = "Tysta kanal",
        sourceRuleBtnMuteServiceColumn = "Tysta kategori",
        sourceRuleBtnMuteSmsBrand = "Tysta SMS",
        sourceRuleBtnMuteAppPush = "Tysta push",
        sourceRuleBtnMuteApp = "Tysta appen",
        dialogMuteAppTitleTemplate = "⚠️ Tysta hela appen \"%s\"?",
        dialogMuteAppBodyFromPushTemplate = "Om du tystar hela appen fälls alla aviseringar från \"%s\"—inklusive fakturor, bokningar och viktiga meddelanden—in i lågprioritetsvalvet.\n\nOm du bara vill blockera reklam och nyheter, välj \"Tysta endast app-push\".",
        dialogMuteAppBodyGeneralTemplate = "Om du tystar hela appen fälls alla aviseringar från \"%s\"—inklusive fakturor, bokningar och viktiga meddelanden—in i lågprioritetsvalvet, vilket kan göra att du missar viktig information.",
        dialogMuteAppBtnPushOnlyRecommended = "🔕 Tysta endast app-push (Rekommenderas)",
        dialogMuteAppBtnConfirmWholeApp = "🚫 Tysta hela appen ändå",
        dialogMuteAppBtnCancel = "Avbryt",
        sourceRuleToastWhitelisted = "★ Lade till \"%s\" i VIP-listan",
        sourceRuleToastBlacklisted = "🔕 Tystade \"%s\" via svartlistan",
        sourceRuleToastRemoved = "Tog bort regel för \"%s\"",
        sourceRuleToastAppMuted = "🚫 Tystade alla notiser från \"%s\"",
        sourceRuleToastAppUnmuted = "Återställde notiser för \"%s\"",
        ruleManageTitle = "Regler & gräns",
        ruleBtnAddToggle = "+ Lägg till",
        ruleBtnCloseAdd = "Stäng",
        ruleActionTabs = listOf("★ VIP-vitlista", "🔕 Tyst svartlista"),
        ruleWhitelistTargetTabs = listOf("Chatt", "✦ Ämne", "Ord", "App"),
        ruleBlacklistTargetTabs = listOf("Kontakt / Grupp", "Tysta ord", "App"),
        ruleTargetTabs = listOf("Kontakt / Grupp", "Nyckelord", "App"),
        ruleTargetShortBadges = listOf("Chatt", "Ord", "App"),
        ruleBadgeTopic = "Ämne",
        ruleBadgeWhitelistKeyword = "Nyckelord",
        ruleBadgeMuteKeyword = "Tystad",
        ruleInputPlaceholderContact = "Ange kontakt- eller gruppnamn…",
        ruleInputPlaceholderTopic = "Ange fokusämne (t.ex. examensarbete, bostad)…",
        ruleInputPlaceholderKeyword = "Ange viktigt nyckelord…",
        ruleInputPlaceholderBlacklistKeyword = "Ange exakt reklamord (t.ex. utförsäljning)…",
        ruleInputPlaceholderApp = "Välj app ovan eller ange paketnamn…",
        ruleHintTopicAiBoost = "✦ AI förstår innebörden och höjer relaterade notiser",
        ruleHintMuteKeywordGuard = "🛡 Tystar endast bekräftad reklam; viktiga meddelanden skyddas",
        ruleBtnSave = "Spara",
        ruleBtnDeleteShort = "Ta bort",
        ruleEmptyWhitelistTitle = "Inga VIP-regler ännu",
        ruleEmptyWhitelistSub = "Tryck \"★ VIP\" på ett kort eller + Lägg till ovan",
        ruleEmptyBlacklistTitle = "Inga tystnadsregler ännu",
        ruleEmptyBlacklistSub = "Tryck \"🔕 Tysta\" på ett kort eller lägg till nyckelord",
        ruleToastSaved = "✓ Regel sparad",
        ruleToastDeleted = "Tog bort \"%s\""
    )
)

val LocalAppStrings = staticCompositionLocalOf { ZhStrings }
