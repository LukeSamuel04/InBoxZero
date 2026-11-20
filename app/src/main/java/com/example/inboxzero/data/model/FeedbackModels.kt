package com.example.inboxzero.data.model

/**
 * 五档语义重要度刻度枚举（与看板视觉色阶严格 1:1 映射，保持纯 Kotlin 无 UI 依赖）
 *
 * 用于承接用户在五档磁吸滑块上的改判结果，并为未来 SFT 微调、DPO 强化学习与本地个性化 RAG 提供无噪声标准锚点。
 */
enum class FeedbackRatingTier(
    val level: Int,
    val canonicalScore: Int
) {
    NOISE(level = 0, canonicalScore = 10),    // 杂音 (冷雾灰 <20，自动折入底部杂音收纳舱)
    LOW(level = 1, canonicalScore = 30),      // 低优 (鼠尾草绿 20..44)
    MEDIUM(level = 2, canonicalScore = 55),   // 中等 (蜜杏暖橙 45..69)
    HIGH(level = 3, canonicalScore = 85),     // 高优 (灰粉珊瑚红 >=70)
    INSTANT(level = 4, canonicalScore = 100); // 即时验证 (璀璨日光金 100 + 置顶倒计时)

    companion object {
        fun fromLevel(level: Int?): FeedbackRatingTier? {
            if (level == null) return null
            return entries.firstOrNull { it.level == level }
        }

        /**
         * 根据会话当前生效分与强时效状态推断滑块初始吸附刻度
         */
        fun fromSessionState(
            score: Int,
            isInstantOrExpiredAuth: Boolean
        ): FeedbackRatingTier {
            return when {
                isInstantOrExpiredAuth -> INSTANT
                score >= 70 -> HIGH
                score >= 45 -> MEDIUM
                score >= 20 -> LOW
                else -> NOISE
            }
        }
    }
}

/**
 * 用户对 AI 评分的显式反馈状态枚举
 */
enum class UserFeedbackState(val code: Int) {
    NONE(code = 0),      // 未评价
    ACCURATE(code = 1),  // 用户点击 [✓ 准] 显式确认 AI 评分准确（高置信度正样本）
    CORRECTED(code = 2); // 用户通过五档磁吸滑块手动纠偏改判（偏好对齐正负样本对）

    companion object {
        fun fromCode(code: Int): UserFeedbackState {
            return entries.firstOrNull { it.code == code } ?: NONE
        }
    }
}
