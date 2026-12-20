package com.example.inboxzero.core.ai.rules

import java.util.Locale

/**
 * 短效安全验证信号检测与无损提码工具 (Verification & Code Extraction Helper)
 *
 * 严格职责边界：
 * 1. [hasSuspectedAuthSignal]：仅针对“短效一次性验证码 (OTP/2FA) / 登录确认”做 0ms 免防抖加速引导与本地交叉护栏，
 *    绝不包含快递取件码等长效待办凭证，也绝不绕过 AI 直接改状态；
 * 2. [extractNumericOtpCode]：当 AI 终审确认为短效验证码 (`isVerificationCode == true`) 后，无损抠取 4~8 位数字验证码；
 * 3. [extractParcelPickupCode]：当常规高/中优通知包含快递柜/驿站/取餐码时，无损抠取连字符或数字取件码供卡片常驻展示复制按钮（不设倒计时）。
 */
object InstantNotificationDetector {

    private val PROMO_EXCLUDE_KEYWORDS = listOf(
        "退订", "回t", "回n", "满减", "限时疯抢", "百亿补贴",
        "优惠券", "优惠码", "福利码", "神券", "折扣特惠", "戳此抢购", "unsubscribe"
    )

    // 已失效 / 已取消 / 已过期的验证或扫码状态提示（不再触发金色倒计时置顶）
    private val EXPIRED_OR_CLOSED_AUTH_MARKERS = listOf(
        "已失效", "已过期", "已取消", "已退出", "重新扫码", "超时未确认",
        "expired", "cancelled", "canceled", "timed out"
    )

    private val SUSPECTED_AUTH_KEYWORDS = listOf(
        // 短效动态验证码
        "验证码", "动态码", "校验码", "安全码", "授权码", "动态口令", "动态密码",
        "verification code", "security code", "authentication code",
        "two-factor", "2fa", "one-time password", "login code", "sign-in code",
        // 新设备 / 电脑平板扫码 / 异地登录二次确认
        "登录确认", "确认登录", "授权登录", "新设备登录", "尝试登录", "请求登录", "异地登录",
        "登录 windows", "登录 mac", "登录 ipad", "登录 linux", "登录微信电脑版", "扫码登录确认",
        "approve sign-in", "sign-in request", "login attempt", "trying to sign in",
        "verify your sign-in", "tap to approve", "authenticator"
    )

    private val PICKUP_CONTEXT_KEYWORDS = listOf(
        "取件码", "提货码", "取餐码", "pickup code"
    )

    private val AUTHENTICATOR_PACKAGES = listOf(
        "com.google.android.apps.authenticator2",
        "com.azure.authenticator",
        "com.duosecurity.duomobile",
        "com.authy.authy",
        "org.fedorahosted.freeotp",
        "com.twofasapp"
    )

    /**
     * 判断是否为纯粹专职的双因素身份验证器应用（如 Google / Microsoft Authenticator）
     */
    fun isDedicatedAuthenticatorApp(packageName: String): Boolean {
        val pkgLower = packageName.lowercase(Locale.ROOT)
        return AUTHENTICATOR_PACKAGES.any { pkgLower.contains(it) }
    }

    // 驿站取件码格式（如 4-2-1086 或 A2-3-8091）
    private val HYPHENATED_PICKUP_REGEX = Regex("""\b[A-Za-z0-9]{1,4}-\d{1,3}-\d{3,6}\b""")

    // 紧跟“取件码/提货码/取餐码”之后的字母数字组合（如 取件码 802914 或 A508）
    private val LABELED_PICKUP_REGEX = Regex(
        """(?:取件码|提货码|取餐码|pickup\s*code)[:：\s为是]*([A-Za-z0-9-]{4,12})""",
        RegexOption.IGNORE_CASE
    )

    // 紧跟“验证码/动态码/校验码/口令/code/otp”标签的高置信数字验证码（优先于无标签裸数字，防误抓 1069xxxx / 95588 短信号码）
    private val LABELED_OTP_REGEX = Regex(
        """(?:验证码|动态码|校验码|安全码|授权码|动态口令|动态密码|verification\s*code|security\s*code|login\s*code|auth\s*code|otp|pin)[^\d]{0,12}(\d{4,8})(?![\d-])""",
        RegexOption.IGNORE_CASE
    )

    // 4~8 位独立数字验证码（排除紧跟“分钟/秒/小时/元/折/点/年/月/日/人/名/错误”的普通数量词或状态码）
    private val NUMERIC_OTP_REGEX = Regex(
        """(?<![\d-])(\d{4,8})(?![\d-]|分钟|秒|小时|元|折|点|年|月|日|人|名|错误)"""
    )

    /**
     * 判断是否携带疑似【短效验证码 / 登录确认】信号（触发 0ms 零防抖加速送审，并作为金卡交叉护栏）
     */
    fun hasSuspectedAuthSignal(
        packageName: String,
        title: String,
        content: String
    ): Boolean {
        val combinedLower = "$title $content".lowercase(Locale.ROOT)
        val pkgLower = packageName.lowercase(Locale.ROOT)

        if (PROMO_EXCLUDE_KEYWORDS.any { combinedLower.contains(it) }) {
            return false
        }
        if (EXPIRED_OR_CLOSED_AUTH_MARKERS.any { combinedLower.contains(it) }) {
            return false
        }

        if (AUTHENTICATOR_PACKAGES.any { pkgLower.contains(it) }) {
            return true
        }

        return SUSPECTED_AUTH_KEYWORDS.any { combinedLower.contains(it) }
    }

    /**
     * 判断是否为“二维码已失效 / 登录已取消”等作废状态通知
     */
    fun isExpiredOrClosedAuthNotice(title: String, content: String): Boolean {
        val combinedLower = "$title $content".lowercase(Locale.ROOT)
        return EXPIRED_OR_CLOSED_AUTH_MARKERS.any { combinedLower.contains(it) }
    }

    /**
     * 精确提取 4~8 位短效数字验证码（优先从正文中匹配带“验证码/code”前导语义词的数字，杜绝将标题中的 95588 / 10698000 服务号误提取为验证码）
     */
    fun extractNumericOtpCode(text: String): String? {
        LABELED_OTP_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { return it }
        return NUMERIC_OTP_REGEX.find(text)?.groupValues?.getOrNull(1)
    }

    fun extractNumericOtpFromTitleAndBody(title: String, content: String): String? {
        LABELED_OTP_REGEX.find(content)?.groupValues?.getOrNull(1)?.let { return it }
        LABELED_OTP_REGEX.find(title)?.groupValues?.getOrNull(1)?.let { return it }
        extractNumericOtpCode(content)?.let { return it }
        return extractNumericOtpCode(title)
    }

    /**
     * 精确提取长效驿站取件码 / 取餐码（仅在具备取件语境且不含退订促销词时提取）
     */
    fun extractParcelPickupCode(text: String): String? {
        val lower = text.lowercase(Locale.ROOT)
        if (PROMO_EXCLUDE_KEYWORDS.any { lower.contains(it) }) {
            return null
        }
        HYPHENATED_PICKUP_REGEX.find(text)?.value?.let { return it }
        if (PICKUP_CONTEXT_KEYWORDS.any { lower.contains(it) }) {
            LABELED_PICKUP_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }
}
