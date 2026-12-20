package com.example.inboxzero.experiment

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AppCatalogEntry(
    val packageName: String,
    val appDisplayName: String,
    val osCategoryCode: Int,
    val osCategoryLabel: String,
    val isSystemApp: Boolean,
    val isUpdatedSystemApp: Boolean,
    val isLauncher: Boolean,
    val isIme: Boolean
)

data class DeviceEnvironmentSnapshot(
    val bootCount: Int,
    val audioMode: Int,
    val isMusicActive: Boolean,
    val isCharging: Boolean,
    val isScreenInteractive: Boolean,
    val isDeviceUnlocked: Boolean
)

/**
 * 零轮询「捎带式」全手机 `Package + Activity` 生命周期采集与本机应用目录提取器
 *
 * 七大防污染硬核保障：
 * 1. 0 AI 开销、0 硬编码裁剪：原样落盘 `UsageStatsManager.queryEvents()` 的 `packageName` 与 `className`
 *    （物理区分微信聊天 `LauncherUI` vs 视频号 `plugin.finder.*` vs 朋友圈 `ImproveSnsTimelineUI` vs 小程序 `AppBrandUI*`）；
 * 2. 首次授权历史回溯：点亮 `PACKAGE_USAGE_STATS` 瞬间回溯拉取近 10 天 `queryEvents` 与近 14 天 `INTERVAL_DAILY`；
 * 3. 3 小时冷却 + 5 分钟重叠回看 + `dedupKey` 唯一索引幂等去重：突破系统 7 天环形缓冲区覆盖上限，确保阶段 A 连续 5 天不打开 App 界面也零断档；
 * 4. Direct Boot 未解锁防护：开机尚未输入锁屏密码 (`!UserManager.isUserUnlocked`) 时跳过同步，绝不因空返回误推进游标；
 * 5. 双表对账与存活覆盖窗口：每次成功同步均更新 `DAILY_USAGE_STAT` 并在 `COLLECTOR_HEALTH` 记录 `[syncStart, syncEnd, fetched]`
 *    与音频通话/充电快照，根治“掉线断档冒充深度专注”与“语音通话挂机误算刷微信”。
 */
object UsageStatsCollector {

    private const val TAG = "InboxZero_UsageSync"
    private const val PREFS_NAME = "inboxzero_experiment_sync_prefs"
    private const val KEY_LAST_USAGE_SYNC_MS = "last_usage_events_sync_wall_ms"
    private const val KEY_INITIAL_BACKFILL_DONE = "initial_usage_backfill_done"

    internal const val PIGGYBACK_SYNC_COOLDOWN_MS = 3L * 3_600_000L       // 3 小时冷却
    private const val OVERLAP_LOOKBACK_MS = 5L * 60_000L                  // 5 分钟重叠回看防边界漏采
    private const val INITIAL_EVENTS_BACKFILL_WINDOW_MS = 10L * 86_400_000L // 首日回溯近 10 天细粒度事件
    private const val DAILY_STATS_LOOKBACK_WINDOW_MS = 14L * 86_400_000L  // 近 14 天系统日汇总对账
    private const val RECENT_DAILY_REFRESH_WINDOW_MS = 3L * 86_400_000L   // 常规增量同步刷新最近 3 天日桶
    private const val BATCH_INSERT_CHUNK_SIZE = 350

    private val syncMutex = Mutex()

    @Volatile
    private var lastAttemptElapsedMs: Long = 0L

    @Volatile
    private var lastMissingPermLogElapsedMs: Long = 0L

    fun hasUsageStatsPermission(context: Context): Boolean {
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            when (mode) {
                AppOpsManager.MODE_ALLOWED -> true
                AppOpsManager.MODE_DEFAULT -> {
                    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                    val now = System.currentTimeMillis()
                    !usm?.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 86_400_000L, now)
                        .isNullOrEmpty()
                }
                else -> false
            }
        }.getOrDefault(false)
    }

    fun buildUsageAccessSettingsIntent(context: Context): Intent {
        val pm = context.packageManager
        val deepLinkIntent = Intent(
            Settings.ACTION_USAGE_ACCESS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (deepLinkIntent.resolveActivity(pm) != null) {
            return deepLinkIntent
        }
        return Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun captureEnvironmentSnapshot(context: Context): DeviceEnvironmentSnapshot {
        val bootCount = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)

        val audioManager = runCatching {
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull()
        val audioMode = runCatching { audioManager?.mode ?: AudioManager.MODE_NORMAL }
            .getOrDefault(AudioManager.MODE_NORMAL)
        val isMusicActive = runCatching { audioManager?.isMusicActive == true }.getOrDefault(false)

        val isCharging = runCatching {
            val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val plugged = batteryStatus?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0
        }.getOrDefault(false)

        val powerManager = runCatching {
            context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }.getOrNull()
        val isScreenOn = runCatching { powerManager?.isInteractive == true }.getOrDefault(false)

        val keyguardManager = runCatching {
            context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        }.getOrNull()
        val isDeviceUnlocked = isScreenOn && runCatching {
            keyguardManager?.isKeyguardLocked == false
        }.getOrDefault(false)

        return DeviceEnvironmentSnapshot(
            bootCount = bootCount,
            audioMode = audioMode,
            isMusicActive = isMusicActive,
            isCharging = isCharging,
            isScreenInteractive = isScreenOn,
            isDeviceUnlocked = isDeviceUnlocked
        )
    }

    internal fun isTargetUsageEventType(eventType: Int): Boolean {
        return when (eventType) {
            1,  // ACTIVITY_RESUMED (MOVE_TO_FOREGROUND)
            2,  // ACTIVITY_PAUSED (MOVE_TO_BACKGROUND)
            5,  // CONFIGURATION_CHANGED (屏幕旋转横竖屏)
            7,  // USER_INTERACTION (系统级实质触控打点)
            15, // SCREEN_INTERACTIVE (亮屏)
            16, // SCREEN_NON_INTERACTIVE (息屏)
            17, // KEYGUARD_SHOWN (锁屏盖上)
            18, // KEYGUARD_HIDDEN (指纹/人脸/密码真解锁完成)
            19, // FOREGROUND_SERVICE_START
            20, // FOREGROUND_SERVICE_STOP
            23, // ACTIVITY_STOPPED
            26, // DEVICE_SHUTDOWN
            27  // DEVICE_STARTUP
                -> true
            else -> false
        }
    }

    internal fun usageEventTypeLabel(eventType: Int): String = when (eventType) {
        1 -> "ACTIVITY_RESUMED"
        2 -> "ACTIVITY_PAUSED"
        5 -> "CONFIGURATION_CHANGED"
        7 -> "USER_INTERACTION"
        15 -> "SCREEN_INTERACTIVE"
        16 -> "SCREEN_NON_INTERACTIVE"
        17 -> "KEYGUARD_SHOWN"
        18 -> "KEYGUARD_HIDDEN"
        19 -> "FOREGROUND_SERVICE_START"
        20 -> "FOREGROUND_SERVICE_STOP"
        23 -> "ACTIVITY_STOPPED"
        26 -> "DEVICE_SHUTDOWN"
        27 -> "DEVICE_STARTUP"
        else -> "EVENT_$eventType"
    }

    fun isQuickCooldownActive(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val last = lastAttemptElapsedMs
        return last > 0L && (nowElapsedMs - last) < PIGGYBACK_SYNC_COOLDOWN_MS
    }

    suspend fun syncIncrementalIfDue(
        context: Context,
        dao: ExperimentEventDao,
        stageSnapshot: String,
        flagsMask: Int,
        triggerReason: String,
        force: Boolean = false
    ) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!force && isQuickCooldownActive(nowElapsed)) return

        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            return
        }

        syncMutex.withLock {
            val recheckedElapsed = SystemClock.elapsedRealtime()
            if (!force && lastAttemptElapsedMs > 0L &&
                (recheckedElapsed - lastAttemptElapsedMs) < PIGGYBACK_SYNC_COOLDOWN_MS
            ) {
                return
            }

            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val nowWallMs = System.currentTimeMillis()
            val lastSavedWallMs = prefs.getLong(KEY_LAST_USAGE_SYNC_MS, 0L)
            val initialDone = prefs.getBoolean(KEY_INITIAL_BACKFILL_DONE, false)

            if (!force && initialDone && lastSavedWallMs > 0L &&
                (nowWallMs - lastSavedWallMs) < PIGGYBACK_SYNC_COOLDOWN_MS
            ) {
                lastAttemptElapsedMs = recheckedElapsed
                return
            }

            val env = captureEnvironmentSnapshot(context)
            if (!hasUsageStatsPermission(context)) {
                if (force || lastMissingPermLogElapsedMs == 0L ||
                    (recheckedElapsed - lastMissingPermLogElapsedMs) >= PIGGYBACK_SYNC_COOLDOWN_MS
                ) {
                    lastMissingPermLogElapsedMs = recheckedElapsed
                    dao.insertEvent(
                        buildHealthEventEntity(
                            nowWallMs = nowWallMs,
                            nowElapsedMs = recheckedElapsed,
                            stageSnapshot = stageSnapshot,
                            flagsMask = flagsMask,
                            kind = "USAGE_PERMISSION_MISSING",
                            trigger = triggerReason,
                            env = env
                        )
                    )
                }
                return
            }

            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return

            val firstInstallTimeMs = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(
                        context.packageName,
                        PackageManager.PackageInfoFlags.of(0)
                    ).firstInstallTime
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
                }
            }.getOrDefault(0L)

            val queryStartMs = if (!initialDone || lastSavedWallMs <= 0L) {
                (nowWallMs - INITIAL_EVENTS_BACKFILL_WINDOW_MS).coerceAtLeast(1L)
            } else {
                // 若异常长断档超过 10 天，最多向前拉取 10 天；常规情况向前重叠回看 5 分钟
                val rawLookback = lastSavedWallMs - OVERLAP_LOOKBACK_MS
                maxOf(rawLookback, nowWallMs - INITIAL_EVENTS_BACKFILL_WINDOW_MS).coerceAtLeast(1L)
            }
            val queryEndMs = nowWallMs

            var totalEventsScanned = 0
            var targetEventsAccepted = 0
            val eventBuffer = ArrayList<ExperimentEventEntity>(BATCH_INSERT_CHUNK_SIZE)

            runCatching {
                val usageEvents = usm.queryEvents(queryStartMs, queryEndMs)
                if (usageEvents != null) {
                    val reusableEvent = UsageEvents.Event()
                    while (usageEvents.hasNextEvent()) {
                        usageEvents.getNextEvent(reusableEvent)
                        totalEventsScanned++
                        val code = reusableEvent.eventType
                        if (!isTargetUsageEventType(code)) continue

                        val ts = reusableEvent.timeStamp
                        val pkg = reusableEvent.packageName?.trim().orEmpty()
                        val cls = reusableEvent.className?.trim().orEmpty()
                        val extra = if (code == UsageEvents.Event.CONFIGURATION_CHANGE) {
                            when (reusableEvent.configuration?.orientation) {
                                Configuration.ORIENTATION_LANDSCAPE -> "LANDSCAPE"
                                Configuration.ORIENTATION_PORTRAIT -> "PORTRAIT"
                                else -> ""
                            }
                        } else {
                            ""
                        }
                        val isPreInstall = firstInstallTimeMs > 0L && ts < firstInstallTimeMs
                        val dedup = "ue|$ts|$code|$pkg|$cls"
                        val payload = CompactJsonBuilder()
                            .putInt("code", code)
                            .putString("label", usageEventTypeLabel(code))
                            .putString("class", cls.takeIf { it.isNotEmpty() })
                            .putString("extra", extra.takeIf { it.isNotEmpty() })
                            .putBoolAsDigit("preInstall", if (isPreInstall) true else null)
                            .build()

                        eventBuffer.add(
                            ExperimentEventEntity(
                                timestampMs = ts,
                                elapsedRealtimeMs = recheckedElapsed,
                                stageSnapshot = if (isPreInstall) "PRE_INSTALL" else stageSnapshot,
                                flagsMask = flagsMask,
                                eventType = ExperimentEventType.USAGE_EVENT,
                                packageName = pkg.ifEmpty { null },
                                sessionToken = null,
                                dedupKey = dedup,
                                payloadJson = payload
                            )
                        )
                        targetEventsAccepted++

                        if (eventBuffer.size >= BATCH_INSERT_CHUNK_SIZE) {
                            dao.insertEventsIgnoreDuplicates(eventBuffer)
                            eventBuffer.clear()
                        }
                    }
                }
                if (eventBuffer.isNotEmpty()) {
                    dao.insertEventsIgnoreDuplicates(eventBuffer)
                    eventBuffer.clear()
                }
            }.onFailure { err ->
                Log.w(TAG, "增量拉取 UsageEvents 异常: ${err.message}")
            }

            // 同步更新官方 INTERVAL_DAILY 日度包名汇总对账账本（首次回溯 14 天，日常刷新近 3 天）
            val dailyStartMs = if (!initialDone) {
                (nowWallMs - DAILY_STATS_LOOKBACK_WINDOW_MS).coerceAtLeast(1L)
            } else {
                (nowWallMs - RECENT_DAILY_REFRESH_WINDOW_MS).coerceAtLeast(1L)
            }
            var dailyBucketsSynced = 0
            runCatching {
                val statsList = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY,
                    dailyStartMs,
                    queryEndMs
                ).orEmpty()
                val dailyEntities = ArrayList<ExperimentEventEntity>(statsList.size.coerceAtMost(BATCH_INSERT_CHUNK_SIZE))

                for (stat in statsList) {
                    val pkg = stat.packageName?.trim().orEmpty()
                    if (pkg.isEmpty()) continue
                    val fgMs = stat.totalTimeInForeground
                    val visibleMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        stat.totalTimeVisible
                    } else {
                        fgMs
                    }
                    if (fgMs <= 0L && visibleMs <= 0L) continue

                    val bucketStart = stat.firstTimeStamp
                    val bucketEnd = stat.lastTimeStamp
                    val isPreInstall = firstInstallTimeMs > 0L && bucketEnd < firstInstallTimeMs
                    val dedup = "du|$bucketStart|$pkg"
                    val payload = CompactJsonBuilder()
                        .putLong("bucketStart", bucketStart)
                        .putLong("bucketEnd", bucketEnd)
                        .putLong("foregroundMs", fgMs)
                        .putLong("visibleMs", visibleMs)
                        .putLong("lastUsedMs", stat.lastTimeUsed)
                        .putBoolAsDigit("preInstall", if (isPreInstall) true else null)
                        .build()

                    dailyEntities.add(
                        ExperimentEventEntity(
                            timestampMs = bucketStart,
                            elapsedRealtimeMs = recheckedElapsed,
                            stageSnapshot = if (isPreInstall) "PRE_INSTALL" else stageSnapshot,
                            flagsMask = flagsMask,
                            eventType = ExperimentEventType.DAILY_USAGE_STAT,
                            packageName = pkg,
                            sessionToken = null,
                            dedupKey = dedup,
                            payloadJson = payload
                        )
                    )
                    dailyBucketsSynced++

                    if (dailyEntities.size >= BATCH_INSERT_CHUNK_SIZE) {
                        dao.upsertEventsReplaceByDedupKey(dailyEntities)
                        dailyEntities.clear()
                    }
                }
                if (dailyEntities.isNotEmpty()) {
                    dao.upsertEventsReplaceByDedupKey(dailyEntities)
                    dailyEntities.clear()
                }
            }.onFailure { err ->
                Log.w(TAG, "同步 INTERVAL_DAILY 汇总账本异常: ${err.message}")
            }

            dao.insertEvent(
                buildHealthEventEntity(
                    nowWallMs = nowWallMs,
                    nowElapsedMs = recheckedElapsed,
                    stageSnapshot = stageSnapshot,
                    flagsMask = flagsMask,
                    kind = if (!initialDone) "INITIAL_BACKFILL_OK" else "USAGE_SYNC_OK",
                    trigger = triggerReason,
                    env = env,
                    syncStartMs = queryStartMs,
                    syncEndMs = queryEndMs,
                    eventsFetched = targetEventsAccepted,
                    dailyBuckets = dailyBucketsSynced
                )
            )

            prefs.edit()
                .putLong(KEY_LAST_USAGE_SYNC_MS, queryEndMs)
                .putBoolean(KEY_INITIAL_BACKFILL_DONE, true)
                .apply()
            lastAttemptElapsedMs = recheckedElapsed

            Log.i(
                TAG,
                "✅ UsageStats 增量落盘完成 (trigger=$triggerReason, scanned=$totalEventsScanned, savedEvents=$targetEventsAccepted, dailyBuckets=$dailyBucketsSynced)"
            )
        }
    }

    internal fun buildHealthEventEntity(
        nowWallMs: Long,
        nowElapsedMs: Long,
        stageSnapshot: String,
        flagsMask: Int,
        kind: String,
        trigger: String,
        env: DeviceEnvironmentSnapshot,
        syncStartMs: Long? = null,
        syncEndMs: Long? = null,
        eventsFetched: Int? = null,
        dailyBuckets: Int? = null
    ): ExperimentEventEntity {
        val payload = CompactJsonBuilder()
            .putString("kind", kind)
            .putString("trigger", trigger)
            .putLong("syncStart", syncStartMs)
            .putLong("syncEnd", syncEndMs)
            .putInt("fetched", eventsFetched)
            .putInt("dailyBuckets", dailyBuckets)
            .putInt("bootCount", env.bootCount)
            .putInt("audioMode", env.audioMode)
            .putBoolAsDigit("music", env.isMusicActive)
            .putBoolAsDigit("charging", env.isCharging)
            .putBoolAsDigit("screenOn", env.isScreenInteractive)
            .putBoolAsDigit("unlocked", env.isDeviceUnlocked)
            .build()

        return ExperimentEventEntity(
            timestampMs = nowWallMs,
            elapsedRealtimeMs = nowElapsedMs,
            stageSnapshot = stageSnapshot,
            flagsMask = flagsMask,
            eventType = ExperimentEventType.COLLECTOR_HEALTH,
            packageName = null,
            sessionToken = null,
            dedupKey = null,
            payloadJson = payload
        )
    }

    /**
     * 动态生成本机应用元数据字典（配合 AndroidManifest `<queries>` 精确识别真机桌面 `CATEGORY_HOME` 与输入法 `InputMethod`）
     */
    fun collectAppCatalogEntries(
        context: Context,
        observedPackages: Set<String>
    ): List<AppCatalogEntry> {
        val pm = context.packageManager
        val homePackages = runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    homeIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            resolves.mapNotNull { it.activityInfo?.packageName?.trim() }.filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())

        val imePackages = runCatching {
            val fromImm = (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.inputMethodList
                ?.mapNotNull { it.packageName?.trim() }
                .orEmpty()
            val imeIntent = Intent("android.view.InputMethod")
            val fromPm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(imeIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(imeIntent, 0)
            }.mapNotNull { it.serviceInfo?.packageName?.trim() }
            (fromImm + fromPm).filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())

        val launcherPackages = runCatching {
            val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launchIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launchIntent, 0)
            }
            resolves.mapNotNull { it.activityInfo?.packageName?.trim() }.filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())

        val allPackages = LinkedHashSet<String>().apply {
            add(context.packageName)
            addAll(homePackages)
            addAll(imePackages)
            addAll(observedPackages.map { it.trim() }.filter { it.isNotEmpty() })
            addAll(launcherPackages)
        }

        return allPackages
            .sorted()
            .map { pkg ->
                val appInfo = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(pkg, 0)
                    }
                }.getOrNull()

                val label = runCatching {
                    appInfo?.let { pm.getApplicationLabel(it)?.toString()?.trim() }
                }.getOrNull()
                    ?.takeIf { it.isNotEmpty() && !it.equals(pkg, ignoreCase = true) }
                    ?: FeedAndServiceParser.resolveFallbackAppDisplayName(pkg)

                val osCat = appInfo?.category ?: ApplicationInfo.CATEGORY_UNDEFINED
                val flags = appInfo?.flags ?: 0
                val isSys = (flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSys = (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

                AppCatalogEntry(
                    packageName = pkg,
                    appDisplayName = label,
                    osCategoryCode = osCat,
                    osCategoryLabel = osApplicationCategoryLabel(osCat),
                    isSystemApp = isSys,
                    isUpdatedSystemApp = isUpdatedSys,
                    isLauncher = pkg in homePackages,
                    isIme = pkg in imePackages
                )
            }
    }

    internal fun osApplicationCategoryLabel(categoryCode: Int): String = when (categoryCode) {
        ApplicationInfo.CATEGORY_GAME -> "GAME"
        ApplicationInfo.CATEGORY_AUDIO -> "AUDIO"
        ApplicationInfo.CATEGORY_VIDEO -> "VIDEO"
        ApplicationInfo.CATEGORY_IMAGE -> "IMAGE"
        ApplicationInfo.CATEGORY_SOCIAL -> "SOCIAL"
        ApplicationInfo.CATEGORY_NEWS -> "NEWS"
        ApplicationInfo.CATEGORY_MAPS -> "MAPS"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "PRODUCTIVITY"
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> "ACCESSIBILITY"
        else -> "UNDEFINED"
    }
}
