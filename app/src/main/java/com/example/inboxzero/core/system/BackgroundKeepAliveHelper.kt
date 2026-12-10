package com.example.inboxzero.core.system

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale

/**
 * 主流手机厂商 ROM 分类枚举（用于匹配手机管家自启动页面与多任务卡片加锁指引文案）
 */
enum class OemKeepAliveVendor {
    HONOR,
    HUAWEI,
    XIAOMI,
    VIVO,
    OPPO,
    SAMSUNG,
    GENERIC
}

/**
 * 后台无限制耗电（忽略电池优化）实时检测与分品牌自启动/后台保活跳转辅助器
 *
 * 设计边界说明：
 * 1. `isIgnoringBatteryOptimizations` 通过标准 Android `PowerManager` 100% 精确实时检测，
 *    未豁免时优先拉起单包原生授权弹窗 (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)；
 * 2. 多任务界面的“卡片下拉上锁”属于各厂商桌面 Launcher 私有状态，Android 无公开 API 可直接代锁或读取状态，
 *    因此采用「精准匹配手机管家启动管理 Intent 一键直达 + 分品牌多任务加锁手势指引」的诚实交互方案。
 */
object BackgroundKeepAliveHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
    }

    @SuppressLint("BatteryLife")
    fun buildPrimaryBatteryOptimizationIntent(
        packageName: String,
        currentlyUnrestricted: Boolean
    ): Intent {
        return if (!currentlyUnrestricted) {
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
        } else {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }

    /**
     * 打开或请求后台无限制耗电设置：
     * - 未开启时优先使用 `launcher` 触发单包确认弹窗，以便用户点击「允许」后立即刷新 UI 状态；
     * - 若定制 ROM 裁剪了单包弹窗 Intent，自动降级至全局电池优化列表页或应用详情页。
     */
    fun launchBatteryOptimizationFlow(
        context: Context,
        currentlyUnrestricted: Boolean,
        startForResult: ((Intent) -> Unit)? = null
    ): Boolean {
        val primary = buildPrimaryBatteryOptimizationIntent(
            packageName = context.packageName,
            currentlyUnrestricted = currentlyUnrestricted
        )
        val candidates = listOf(
            primary,
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            buildAppDetailsIntent(context.packageName)
        )

        for ((index, intent) in candidates.withIndex()) {
            val launched = runCatching {
                if (index == 0 && startForResult != null) {
                    startForResult(intent)
                } else {
                    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        return false
    }

    fun resolveVendor(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty()
    ): OemKeepAliveVendor {
        val token = "${manufacturer.trim()} ${brand.trim()}".lowercase(Locale.ROOT)
        return when {
            token.contains("honor") || token.contains("hihonor") -> OemKeepAliveVendor.HONOR
            token.contains("huawei") -> OemKeepAliveVendor.HUAWEI
            token.contains("xiaomi") || token.contains("redmi") ||
                token.contains("poco") || token.contains("blackshark") -> OemKeepAliveVendor.XIAOMI
            token.contains("vivo") || token.contains("iqoo") -> OemKeepAliveVendor.VIVO
            token.contains("oppo") || token.contains("oneplus") ||
                token.contains("realme") -> OemKeepAliveVendor.OPPO
            token.contains("samsung") -> OemKeepAliveVendor.SAMSUNG
            else -> OemKeepAliveVendor.GENERIC
        }
    }

    /**
     * 按厂商构建「应用启动管理 / 自启动 / 后台耗电保护」候选显式 Intent 列表，末尾始终以系统「应用详情页」兜底。
     */
    internal fun buildOemStartupIntentCandidates(
        packageName: String,
        vendor: OemKeepAliveVendor
    ): List<Intent> {
        val list = mutableListOf<Intent>()
        fun addComponent(pkg: String, cls: String, extras: (Intent.() -> Unit)? = null) {
            val intent = Intent().apply {
                component = ComponentName(pkg, cls)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                extras?.invoke(this)
            }
            list.add(intent)
        }

        when (vendor) {
            OemKeepAliveVendor.HONOR -> {
                addComponent(
                    "com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                )
                addComponent(
                    "com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity"
                )
                addComponent(
                    "com.hihonor.systemmanager",
                    "com.hihonor.systemmanager.optimize.process.ProtectActivity"
                )
                // 兼容早期荣耀机型沿用的华为管家包名
                addComponent(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                )
            }

            OemKeepAliveVendor.HUAWEI -> {
                addComponent(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                )
                addComponent(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
                )
                addComponent(
                    "com.huawei.systemmanager",
                    "com.huawei.systemmanager.optimize.process.ProtectActivity"
                )
            }

            OemKeepAliveVendor.XIAOMI -> {
                addComponent(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                ) {
                    putExtra("extra_pkgname", packageName)
                }
                addComponent(
                    "com.miui.powerkeeper",
                    "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                ) {
                    putExtra("package_name", packageName)
                }
            }

            OemKeepAliveVendor.VIVO -> {
                addComponent(
                    "com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
                )
                addComponent(
                    "com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                )
                addComponent(
                    "com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
                )
            }

            OemKeepAliveVendor.OPPO -> {
                addComponent(
                    "com.oplus.battery",
                    "com.oplus.powermanager.fuelgaue.PowerConsumptionActivity"
                )
                addComponent(
                    "com.coloros.safecenter",
                    "com.coloros.safecenter.startupapp.StartupAppListActivity"
                )
                addComponent(
                    "com.coloros.safecenter",
                    "com.coloros.privacypermissionsentry.PermissionTopActivity"
                )
                addComponent(
                    "com.oppo.safe",
                    "com.oppo.safe.permission.startup.StartupAppListActivity"
                )
            }

            OemKeepAliveVendor.SAMSUNG -> {
                addComponent(
                    "com.samsung.android.lool",
                    "com.samsung.android.sm.battery.ui.BatteryActivity"
                )
                addComponent(
                    "com.samsung.android.sm_cn",
                    "com.samsung.android.sm.ui.ram.AutoRunActivity"
                )
            }

            OemKeepAliveVendor.GENERIC -> Unit
        }

        list.add(buildAppDetailsIntent(packageName))
        return list
    }

    /**
     * 尝试依次拉起当前厂商的「应用启动管理 / 自启动」页面；
     * 若无专属管家页面（如原生 Pixel / 模拟器或厂商改版路径），平滑兜底打开本应用的系统「应用信息」详情页。
     *
     * @return `true` 表示成功命中厂商专属管家页，`false` 表示已兜底打开系统应用详情页。
     */
    fun openOemStartupOrAppDetails(
        context: Context,
        vendor: OemKeepAliveVendor = resolveVendor()
    ): Boolean {
        val candidates = buildOemStartupIntentCandidates(context.packageName, vendor)
        for ((index, intent) in candidates.withIndex()) {
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) {
                return index < candidates.lastIndex
            }
        }
        return false
    }

    fun buildAppDetailsIntent(packageName: String): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
