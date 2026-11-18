package com.example.inboxzero.data.model

import java.util.Locale

/**
 * 跨层统一的应用性质四分类枚举
 *
 * 数据库物理列存储 [code] (1..4)，前端顶部筛选栏对应 [tabIndex] (1..4，0 为“全部”)。
 * 严格保持纯 Kotlin 定义，不引入任何 UI 颜色依赖。
 */
enum class AppCategory(val code: Int, val tabIndex: Int) {
    CHAT(code = 1, tabIndex = 1),     // 聊天通讯
    WORK(code = 2, tabIndex = 2),     // 办公学业
    SOCIAL(code = 3, tabIndex = 3),   // 社交内容
    SERVICE(code = 4, tabIndex = 4);  // 生活服务与系统推送

    companion object {
        fun fromCode(code: Int): AppCategory {
            return entries.firstOrNull { it.code == code } ?: SERVICE
        }

        fun fromPackageName(packageName: String): AppCategory {
            val pkg = packageName.lowercase(Locale.ROOT)
            return when {
                pkg.contains("tencent.mm") || pkg.contains("wechat") ||
                    pkg.contains("mobileqq") || pkg.contains(".qq") ||
                    pkg.contains("whatsapp") || pkg.contains("telegram") ||
                    pkg.contains("messenger") || pkg.contains("signal") -> CHAT

                pkg.contains("ding") || pkg.contains("rimet") ||
                    pkg.contains("feishu") || pkg.contains("lark") ||
                    pkg.contains("linkedin") || pkg.contains("canvas") ||
                    pkg.contains("instructure") || pkg.contains("outlook") ||
                    pkg.contains("mail") || pkg.contains("slack") ||
                    pkg.contains("teams") || pkg.contains("zoom") ||
                    pkg.contains("notion") -> WORK

                pkg.contains("xhs") || pkg.contains("xingin") ||
                    pkg.contains("instagram") || pkg.contains("tiktok") ||
                    pkg.contains("aweme") || pkg.contains("weibo") ||
                    pkg.contains("bili") || pkg.contains("steam") ||
                    pkg.contains("zhihu") || pkg.contains("reddit") -> SOCIAL

                else -> SERVICE
            }
        }
    }
}
