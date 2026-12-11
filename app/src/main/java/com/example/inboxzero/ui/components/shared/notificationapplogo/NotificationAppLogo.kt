package com.example.inboxzero.ui.components.shared.notificationapplogo

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * 全站公用应用几何剪影图标 (Notification App Silhouette Logo)
 *
 * 性能规范：所有矢量 [Path] 与 [Stroke] 均通过 `drawWithCache` 按尺寸一次性构建缓存，滚动列表重绘期 **0 对象分配**。
 */
enum class AppLogoType {
    CHAT_BUBBLE,
    WORK_WING,
    ACADEMIC_CAP,
    SOCIAL_SPARK,
    SECURITY_SHIELD,
    SERVICE_BAG
}

@Composable
fun NotificationAppLogo(
    packageName: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    size: Dp = 22.dp,
    forceSecurityShield: Boolean = false
) {
    val logoType = remember(packageName, forceSecurityShield) {
        if (forceSecurityShield) AppLogoType.SECURITY_SHIELD else resolveAppLogoType(packageName)
    }

    Spacer(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val w = this.size.width
                val h = this.size.height
                val strokeWidth = w * 0.095f
                val roundStroke = Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )

                val primaryPath: Path? = when (logoType) {
                    AppLogoType.WORK_WING -> Path().apply {
                        moveTo(w * 0.12f, h * 0.46f)
                        lineTo(w * 0.88f, h * 0.16f)
                        lineTo(w * 0.62f, h * 0.86f)
                        lineTo(w * 0.44f, h * 0.56f)
                        close()
                    }
                    AppLogoType.ACADEMIC_CAP -> Path().apply {
                        moveTo(w * 0.50f, h * 0.16f)
                        lineTo(w * 0.90f, h * 0.38f)
                        lineTo(w * 0.50f, h * 0.60f)
                        lineTo(w * 0.10f, h * 0.38f)
                        close()
                    }
                    AppLogoType.SOCIAL_SPARK -> Path().apply {
                        moveTo(w * 0.50f, h * 0.10f)
                        quadraticTo(w * 0.54f, h * 0.46f, w * 0.90f, h * 0.50f)
                        quadraticTo(w * 0.54f, h * 0.54f, w * 0.50f, h * 0.90f)
                        quadraticTo(w * 0.46f, h * 0.54f, w * 0.10f, h * 0.50f)
                        quadraticTo(w * 0.46f, h * 0.46f, w * 0.50f, h * 0.10f)
                        close()
                    }
                    AppLogoType.SECURITY_SHIELD -> Path().apply {
                        moveTo(w * 0.50f, h * 0.10f)
                        lineTo(w * 0.84f, h * 0.24f)
                        lineTo(w * 0.84f, h * 0.50f)
                        quadraticTo(w * 0.84f, h * 0.78f, w * 0.50f, h * 0.92f)
                        quadraticTo(w * 0.16f, h * 0.78f, w * 0.16f, h * 0.50f)
                        lineTo(w * 0.16f, h * 0.24f)
                        close()
                    }
                    AppLogoType.SERVICE_BAG -> Path().apply {
                        moveTo(w * 0.35f, h * 0.34f)
                        quadraticTo(w * 0.50f, h * 0.08f, w * 0.65f, h * 0.34f)
                    }
                    AppLogoType.CHAT_BUBBLE -> null
                }

                val secondaryPath: Path? = if (logoType == AppLogoType.ACADEMIC_CAP) {
                    Path().apply {
                        moveTo(w * 0.26f, h * 0.52f)
                        lineTo(w * 0.26f, h * 0.74f)
                        quadraticTo(w * 0.50f, h * 0.88f, w * 0.74f, h * 0.74f)
                        lineTo(w * 0.74f, h * 0.52f)
                    }
                } else null

                onDrawBehind {
                    when (logoType) {
                        AppLogoType.CHAT_BUBBLE -> {
                            drawRoundRect(
                                color = tint.copy(alpha = 0.88f),
                                topLeft = Offset(w * 0.08f, h * 0.14f),
                                size = Size(w * 0.62f, h * 0.50f),
                                cornerRadius = CornerRadius(w * 0.22f, w * 0.22f)
                            )
                            drawRoundRect(
                                color = tint,
                                topLeft = Offset(w * 0.36f, h * 0.40f),
                                size = Size(w * 0.56f, h * 0.46f),
                                cornerRadius = CornerRadius(w * 0.20f, w * 0.20f)
                            )
                        }
                        AppLogoType.WORK_WING -> {
                            primaryPath?.let { drawPath(path = it, color = tint.copy(alpha = 0.92f)) }
                        }
                        AppLogoType.ACADEMIC_CAP -> {
                            primaryPath?.let { drawPath(path = it, color = tint) }
                            secondaryPath?.let {
                                drawPath(path = it, color = tint.copy(alpha = 0.85f), style = roundStroke)
                            }
                        }
                        AppLogoType.SOCIAL_SPARK -> {
                            primaryPath?.let { drawPath(path = it, color = tint) }
                        }
                        AppLogoType.SECURITY_SHIELD -> {
                            primaryPath?.let { drawPath(path = it, color = tint.copy(alpha = 0.94f)) }
                        }
                        AppLogoType.SERVICE_BAG -> {
                            drawRoundRect(
                                color = tint.copy(alpha = 0.90f),
                                topLeft = Offset(w * 0.18f, h * 0.34f),
                                size = Size(w * 0.64f, h * 0.54f),
                                cornerRadius = CornerRadius(w * 0.14f, w * 0.14f)
                            )
                            primaryPath?.let { drawPath(path = it, color = tint, style = roundStroke) }
                        }
                    }
                }
            }
    )
}

private fun resolveAppLogoType(packageName: String): AppLogoType {
    val pkg = packageName.lowercase(Locale.ROOT)
    return when {
        pkg.contains("authenticator") || pkg.contains("cmbchina") || pkg.contains("bank") ||
            pkg.contains("alipay") -> AppLogoType.SECURITY_SHIELD

        pkg.contains("tencent.mm") || pkg.contains("wechat") || pkg.contains("qq") ||
            pkg.contains("whatsapp") || pkg.contains("telegram") -> AppLogoType.CHAT_BUBBLE

        pkg.contains("canvas") || pkg.contains("outlook") || pkg.contains("mail") ||
            pkg.contains("edu") -> AppLogoType.ACADEMIC_CAP

        pkg.contains("wework") || pkg.contains("ding") || pkg.contains("rimet") ||
            pkg.contains("linkedin") || pkg.contains("slack") ||
            pkg.contains("teams") || pkg.contains("feishu") || pkg.contains("lark") -> AppLogoType.WORK_WING

        pkg.contains("xhs") || pkg.contains("xingin") || pkg.contains("instagram") ||
            pkg.contains("tiktok") || pkg.contains("aweme") || pkg.contains("gifmaker") ||
            pkg.contains("weibo") || pkg.contains("bili") || pkg.contains("cloudmusic") -> AppLogoType.SOCIAL_SPARK

        else -> AppLogoType.SERVICE_BAG
    }
}
