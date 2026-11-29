package com.example.inboxzero.data.model

/**
 * 规则动作二元枚举：
 * - [WHITELIST]: ★ 高优白名单（VIP 保底高亮，绝不误折进杂音舱）
 * - [BLACKLIST]: 🔕 静默黑名单（0ms 免打扰降噪，静默收纳至杂音舱）
 */
enum class RuleActionType(val code: Int) {
    WHITELIST(code = 1),
    BLACKLIST(code = 2);

    companion object {
        fun fromCode(code: Int): RuleActionType {
            return entries.firstOrNull { it.code == code } ?: BLACKLIST
        }
    }
}

/**
 * 规则匹配目标粒度枚举：
 * - [SESSION_SOURCE]: 特定联系人或群组名称（如“导师·李教授”、“HCI 实验室运维群”）
 * - [KEYWORD]: 通知标题或正文词条（白名单为必看关键词；黑名单为带 AI 广告复核护栏的屏蔽关键词，如“百亿补贴”）
 * - [APP_PACKAGE]: 整款应用包名（如“com.taobao.taobao”）
 * - [FOCUS_TOPIC]: ✦ 关注话题（白名单专属正向语义意图，如“毕设答辩”，注入大模型做跨词汇语义提权）
 */
enum class RuleTargetType(val code: Int) {
    SESSION_SOURCE(code = 1),
    KEYWORD(code = 2),
    APP_PACKAGE(code = 3),
    FOCUS_TOPIC(code = 4);

    companion object {
        fun fromCode(code: Int): RuleTargetType {
            return entries.firstOrNull { it.code == code } ?: SESSION_SOURCE
        }
    }
}

/**
 * UI 与业务层使用的黑白名单规则领域模型（纯 Kotlin，无 Room 注解耦合）
 */
data class InterceptRule(
    val id: Long = 0L,
    val actionType: RuleActionType,
    val targetType: RuleTargetType,
    val matchValue: String,
    val displayLabel: String,
    val scopePackageName: String? = null,
    val isEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * 供添加规则面板快捷点选的常见应用预设项（免去用户手动输入包名）
 */
data class PresetRuleAppOption(
    val packageName: String,
    val labelZh: String,
    val labelEn: String
) {
    companion object {
        val COMMON_APPS: List<PresetRuleAppOption> = listOf(
            PresetRuleAppOption("com.tencent.mm", "微信", "WeChat"),
            PresetRuleAppOption("com.tencent.mobileqq", "QQ", "QQ"),
            PresetRuleAppOption("com.alibaba.android.rimet", "钉钉", "DingTalk"),
            PresetRuleAppOption("com.instagram.android", "Instagram", "Instagram"),
            PresetRuleAppOption("com.xingin.xhs", "小红书", "Xiaohongshu"),
            PresetRuleAppOption("com.microsoft.office.outlook", "Outlook", "Outlook"),
            PresetRuleAppOption("com.taobao.taobao", "淘宝", "Taobao"),
            PresetRuleAppOption("com.jingdong.app.mall", "京东", "JD"),
            PresetRuleAppOption("com.valvesoftware.android.steam.community", "Steam", "Steam"),
            PresetRuleAppOption("com.sf.activity", "顺丰速运", "SF Express")
        )
    }
}
