package com.example.inboxzero.core.ai

import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.ui.components.inbox.formatInstantCountdownMmSs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstantNotificationDetectorTest {

    @Test
    fun bankVerificationCode_flagsAuthFastTrackAndExtractsExactDigitsIgnoringMinutes() {
        val text = "【招商银行】验证码 839204，您正在提交科研经费报销授权，5分钟内有效，请勿泄露。"
        val hasAuth = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = "com.cmbchina.ccd.pluto.cmbActivity",
            title = "招商银行",
            content = text
        )
        val otp = InstantNotificationDetector.extractNumericOtpCode(text)

        assertTrue(hasAuth)
        assertEquals("839204", otp)
    }

    @Test
    fun expressPickupCode_isNotShortLivedAuth_butExtractsPickupCodeForPermanentCard() {
        val text = "您的冷链包裹已到南区 2 号柜，请凭取件码 A2-3-8091 尽快取出。"
        val hasAuth = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = "com.sf.activity",
            title = "顺丰速运",
            content = text
        )
        val pickup = InstantNotificationDetector.extractParcelPickupCode(text)

        assertFalse(hasAuth)
        assertEquals("A2-3-8091", pickup)
    }

    @Test
    fun authenticatorLoginApprovalWithoutDigits_flagsDedicatedAuthAndFastTrackWithoutNumericOtp() {
        val text = "检测到新设备正在请求登录您的云主机，请确认登录。"
        val pkg = "com.google.android.apps.authenticator2"
        val hasAuth = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = pkg,
            title = "Google Authenticator",
            content = text
        )
        val isDedicated = InstantNotificationDetector.isDedicatedAuthenticatorApp(pkg)
        val otp = InstantNotificationDetector.extractNumericOtpCode(text)

        assertTrue(hasAuth)
        assertTrue(isDedicated)
        assertNull(otp)
    }

    @Test
    fun promotionalDiscountNotification_isStrictlyRejected() {
        val text = "专属福利码 VIP888 满1000减120神券今晚失效，退订回T"
        val hasAuth = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = "com.jingdong.app.mall",
            title = "京东超级品牌日",
            content = text
        )
        val pickup = InstantNotificationDetector.extractParcelPickupCode(text)

        assertFalse(hasAuth)
        assertNull(pickup)
    }

    @Test
    fun smsCarrierShortcodeTitle_doesNotShadowBodyOtp() {
        val otp = InstantNotificationDetector.extractNumericOtpFromTitleAndBody(
            title = "10698000",
            content = "【BTH实验平台】您的登录验证码为 839201，5分钟内有效，请勿泄露。"
        )
        assertEquals("839201", otp)
    }

    @Test
    fun formatInstantCountdownMmSs_formatsTwoFiftyNineDownToZeroZeroOne() {
        assertEquals("2:59", formatInstantCountdownMmSs(179))
        assertEquals("2:00", formatInstantCountdownMmSs(120))
        assertEquals("1:05", formatInstantCountdownMmSs(65))
        assertEquals("1:00", formatInstantCountdownMmSs(60))
        assertEquals("0:59", formatInstantCountdownMmSs(59))
        assertEquals("0:09", formatInstantCountdownMmSs(9))
        assertEquals("0:01", formatInstantCountdownMmSs(1))
        assertEquals("0:01", formatInstantCountdownMmSs(0))
    }
}
