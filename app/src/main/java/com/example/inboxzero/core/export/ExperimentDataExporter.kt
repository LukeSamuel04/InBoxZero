package com.example.inboxzero.core.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.inboxzero.BuildConfig
import com.example.inboxzero.InboxZeroApplication
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.core.system.BackgroundKeepAliveHelper
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.ArchiveMethodCode
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.rules.InterceptRuleEntity
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogEntity
import com.example.inboxzero.data.local.switches.CapabilityTimelineResolver
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.RuleRepository
import com.example.inboxzero.experiment.CompactJsonBuilder
import com.example.inboxzero.experiment.EventTypeCountTuple
import com.example.inboxzero.experiment.ExperimentDatabase
import com.example.inboxzero.experiment.ExperimentEventDao
import com.example.inboxzero.experiment.ExperimentTelemetry
import com.example.inboxzero.experiment.UsageStatsCollector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 实验数据导出隐私级别（支持分阶段科研部署）：
 * - [DIAGNOSTIC_RAW]（第一步：熟人内测与 Parser 验真期）：全量不脱敏导出热表、冷库原始通知 Bundle、黑白名单规则及 SQLite 快照；
 * - [STUDY_ANONYMIZED]（第二步：N=24 正式野外实验预留槽位）：强脱敏加盐哈希与纯结构代理特征导出。
 */
enum class ExportPrivacyMode {
    DIAGNOSTIC_RAW,
    STUDY_ANONYMIZED
}

data class ExportedDiagnosticArchive(
    val zipFile: File,
    val totalMessages: Int,
    val activeMessages: Int,
    val archivedMessages: Int,
    val realDeviceMessages: Int,
    val seedSimulatedMessages: Int,
    val totalRawLogs: Int,
    val totalInterceptRules: Int,
    val dbSnapshotIncluded: Boolean,
    val privacyMode: ExportPrivacyMode = ExportPrivacyMode.DIAGNOSTIC_RAW,
    val totalExperimentEvents: Int = 0
)

/**
 * InboxZero 实验数据全量流式打包导出器
 *
 * 核心工程保障：
 * 1. 游标小批量流式写出：对 `messages` (250条/页) 与 `notification_raw_logs` (80条/页) 采用主键游标流式扫描，
 *    直接写入 `ZipOutputStream`，彻底免疫 Android 2MB `CursorWindow` 溢出与长周期实验下的 OOM；
 * 2. WAL 完整落盘检查点：复制 SQLite 二进制快照前主动执行 `PRAGMA wal_checkpoint(FULL)`，确保最新未合并帧 100% 落入单文件 `.sqlite`；
 * 3. 零存储权限沙盒共享：产物位于应用私有 `cacheDir/exports/` 并自动清理历史残留包，通过 `FileProvider` 安全调起微信/邮件原生分享。
 */
object ExperimentDataExporter {

    private const val EXPORT_SUBDIR = "exports"
    private const val DB_NAME = "inboxzero_db"
    private const val MESSAGE_PAGE_SIZE = 250
    private const val RAW_LOG_PAGE_SIZE = 80
    private const val EXPERIMENT_EVENT_PAGE_SIZE = 400

    private const val ENTRY_MANIFEST = "01_device_manifest.json"
    private const val ENTRY_MESSAGES_CSV = "02_messages_diagnostic.csv"
    private const val ENTRY_RAW_LOGS_JSONL = "03_raw_notification_logs.jsonl"
    private const val ENTRY_RAW_READABLE_MD = "04_raw_notifications_readable.md"
    private const val ENTRY_RULES_CSV = "05_intercept_rules.csv"
    private const val ENTRY_DB_SNAPSHOT = "06_inboxzero_db_snapshot.sqlite"
    private const val ENTRY_DIAG_TIMELINE_CSV = "07_capability_timeline.csv"
    private const val ENTRY_DIAG_EVENTS_JSONL = "08_experiment_events.jsonl"
    private const val ENTRY_DIAG_APP_CATALOG_CSV = "09_app_catalog.csv"
    private const val ENTRY_DIAG_EXPERIMENT_DB_SNAPSHOT = "10_inboxzero_experiment_db_snapshot.sqlite"

    private const val ENTRY_STUDY_MANIFEST = "01_study_manifest.json"
    private const val ENTRY_STUDY_MESSAGES_CSV = "02_messages_anonymized.csv"
    private const val ENTRY_STUDY_RULES_CSV = "03_rules_anonymized.csv"
    private const val ENTRY_STUDY_TIMELINE_CSV = "04_capability_timeline.csv"
    private const val ENTRY_STUDY_EVENTS_JSONL = "05_experiment_events.jsonl"
    private const val ENTRY_STUDY_APP_CATALOG_CSV = "06_app_catalog.csv"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val HEX_CHARS = "0123456789abcdef"

    /**
     * 正式用户实验默认安全导出 (`STUDY_ANONYMIZED`)：
     * - 使用仅驻留本机的 256-bit 随机盐对会话/发送者/群组/规则标识做不可逆 `HMAC-SHA256` 令牌化；
     * - 物理剥离所有通知标题、正文、AI 摘要、验证码数字、冷库原始抓包与 SQLite 数据库文件；
     * - 完整保留字数长度代理特征 (`titleCharCount` / `contentCharCount` / `summaryCharCount`)、评分全链路与毫秒级停留遥测。
     */
    suspend fun exportStudyAnonymizedZip(
        context: Context,
        outputDirectoryOverride: File? = null
    ): ExportedDiagnosticArchive = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? InboxZeroApplication
            ?: throw IllegalStateException("InboxZeroApplication context unavailable")

        ExperimentTelemetry.forceFlushBeforeExport()

        val exportDir = outputDirectoryOverride ?: File(app.cacheDir, EXPORT_SUBDIR)
        if (!exportDir.exists()) {
            exportDir.mkdirs()
        }
        cleanupPreviousExports(exportDir)

        val salt = app.userPreferenceSettings.getOrCreateStudyAnonymizationSalt()
        val nowMillis = System.currentTimeMillis()
        val fullTimeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val isoOffsetFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
        val fileDateFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val fileStampFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

        val tempZipFile = File(exportDir, "study_export_building_$nowMillis.zip.part")

        var totalMessages = 0
        var activeMessages = 0
        var archivedMessages = 0
        var realDeviceMessages = 0
        var seedSimulatedMessages = 0
        var explicitFeedbackMessages = 0
        var earliestPostTime: Long? = null
        var latestPostTime: Long? = null
        val distinctSessions = HashSet<String>()
        val countByPackage = LinkedHashMap<String, Int>()
        val observedPackages = LinkedHashSet<String>()
        var totalRules = 0
        var totalExperimentEvents = 0
        var totalCatalogApps = 0
        var earliestEventTime: Long? = null
        var latestEventTime: Long? = null

        val messageDao = app.database.messageDao()
        val ruleDao = app.database.ruleDao()
        val experimentDb = ExperimentDatabase.getDatabase(app)
        val experimentEventDao = experimentDb.experimentEventDao()
        val repository = app.repository
        val timelineLogs = loadOrFallbackCapabilityTimelineLogs(app, nowMillis)
        val actualRoomVersion = runCatching {
            app.database.openHelper.readableDatabase.version
        }.getOrDefault(13)

        ZipOutputStream(BufferedOutputStream(FileOutputStream(tempZipFile))).use { zipOut ->
            zipOut.setLevel(Deflater.BEST_SPEED)
            val writer = BufferedWriter(OutputStreamWriter(zipOut, StandardCharsets.UTF_8))

            // 1. 02_messages_anonymized.csv (零原文、零姓名、零提取码)
            zipOut.putNextEntry(ZipEntry(ENTRY_STUDY_MESSAGES_CSV))
            writer.write("\uFEFF")
            writer.write(ANONYMIZED_MESSAGES_CSV_HEADER)
            writer.write("\r\n")

            var lastMsgId = 0L
            while (true) {
                val page = messageDao.getMessagesPageByIdAsc(afterId = lastMsgId, limit = MESSAGE_PAGE_SIZE)
                if (page.isEmpty()) break

                for (entity in page) {
                    lastMsgId = entity.id
                    totalMessages++
                    if (entity.interactionState.isArchived) archivedMessages++ else activeMessages++

                    val isSimulated = isSimulatedSystemKey(entity.systemKey)
                    if (isSimulated) seedSimulatedMessages++ else realDeviceMessages++

                    if (entity.feedbackRecord.userFeedbackState != 0) {
                        explicitFeedbackMessages++
                    }
                    distinctSessions.add(entity.sessionId)
                    countByPackage[entity.packageName] = (countByPackage[entity.packageName] ?: 0) + 1
                    observedPackages.add(entity.packageName)

                    earliestPostTime = earliestPostTime?.let { minOf(it, entity.postTime) } ?: entity.postTime
                    latestPostTime = latestPostTime?.let { maxOf(it, entity.postTime) } ?: entity.postTime

                    val appDisplayName = repository.resolveAppDisplayName(entity.packageName)
                    val cols = buildAnonymizedMessageCsvColumns(
                        e = entity,
                        appDisplayName = appDisplayName,
                        isRealNotification = !isSimulated,
                        salt = salt,
                        fmt = fullTimeFmt,
                        timelineLogsAsc = timelineLogs
                    )
                    writeCsvColumns(writer, cols)
                }
            }
            writer.flush()
            zipOut.closeEntry()

            // 2. 03_rules_anonymized.csv (联系人/群组/关键词/话题规则词条均经加盐 HMAC 脱敏)
            val allRules = ruleDao.getAllRulesSnapshot()
            totalRules = allRules.size
            zipOut.putNextEntry(ZipEntry(ENTRY_STUDY_RULES_CSV))
            writer.write("\uFEFF")
            writer.write(ANONYMIZED_RULES_CSV_HEADER)
            writer.write("\r\n")
            for (rule in allRules) {
                val cols = buildAnonymizedRuleCsvColumns(
                    r = rule,
                    salt = salt,
                    fmt = fullTimeFmt
                )
                writeCsvColumns(writer, cols)
            }
            writer.flush()
            zipOut.closeEntry()

            // 3. 04_capability_timeline.csv (三项正交开关切换时间轴与阶段区间对照表)
            zipOut.putNextEntry(ZipEntry(ENTRY_STUDY_TIMELINE_CSV))
            writer.write("\uFEFF")
            writer.write(CAPABILITY_TIMELINE_CSV_HEADER)
            writer.write("\r\n")
            for (idx in timelineLogs.indices) {
                val cols = buildCapabilityTimelineCsvColumns(
                    logsAsc = timelineLogs,
                    index = idx,
                    exportNowMillis = nowMillis,
                    fmt = fullTimeFmt
                )
                writeCsvColumns(writer, cols)
            }
            writer.flush()
            zipOut.closeEntry()

            // 4. 05_experiment_events.jsonl (唯一单表追加式实验黑匣子事件流，100% 零文本原文)
            zipOut.putNextEntry(ZipEntry(ENTRY_STUDY_EVENTS_JSONL))
            val eventStreamSummary = streamExperimentEventsJsonl(
                writer = writer,
                experimentEventDao = experimentEventDao,
                fullTimeFmt = fullTimeFmt,
                timelineLogsAsc = timelineLogs,
                observedPackagesOut = observedPackages
            )
            totalExperimentEvents = eventStreamSummary.totalEvents
            earliestEventTime = eventStreamSummary.earliestTimestampMs
            latestEventTime = eventStreamSummary.latestTimestampMs
            writer.flush()
            zipOut.closeEntry()

            // 5. 06_app_catalog.csv (本机观测应用、桌面 Launcher 与输入法 IME 元数据字典)
            zipOut.putNextEntry(ZipEntry(ENTRY_STUDY_APP_CATALOG_CSV))
            totalCatalogApps = writeAppCatalogCsv(
                writer = writer,
                app = app,
                observedPackages = observedPackages
            )
            writer.flush()
            zipOut.closeEntry()

            val eventCountsByType = runCatching {
                experimentEventDao.getEventCountsByType()
            }.getOrDefault(emptyList())

            // 6. 01_study_manifest.json
            val manifestJson = buildDeviceManifestJson(
                app = app,
                privacyMode = ExportPrivacyMode.STUDY_ANONYMIZED,
                roomDatabaseVersion = actualRoomVersion,
                nowMillis = nowMillis,
                isoOffsetFmt = isoOffsetFmt,
                fullTimeFmt = fullTimeFmt,
                timelineLogsAsc = timelineLogs,
                totalMessages = totalMessages,
                activeMessages = activeMessages,
                archivedMessages = archivedMessages,
                realDeviceMessages = realDeviceMessages,
                seedSimulatedMessages = seedSimulatedMessages,
                distinctSessionCount = distinctSessions.size,
                explicitFeedbackMessages = explicitFeedbackMessages,
                totalRawLogs = 0,
                totalRules = totalRules,
                totalExperimentEvents = totalExperimentEvents,
                totalCatalogApps = totalCatalogApps,
                eventCountsByType = eventCountsByType,
                earliestPostTime = earliestPostTime ?: earliestEventTime,
                latestPostTime = latestPostTime ?: latestEventTime,
                countByPackage = countByPackage
            )
            zipOut.putNextEntry(ZipEntry(ENTRY_STUDY_MANIFEST))
            writer.write(manifestJson.toString(2))
            writer.write("\n")
            writer.flush()
            zipOut.closeEntry()
        }

        val brandModelSlug = sanitizeFileSegment("${Build.MANUFACTURER}-${Build.MODEL}")
        val effectiveStartMs = earliestPostTime ?: earliestEventTime
        val effectiveEndMs = latestPostTime ?: latestEventTime
        val spanSlug = if (effectiveStartMs != null && effectiveEndMs != null) {
            val startDay = fileDateFmt.format(Date(effectiveStartMs))
            val endDay = fileDateFmt.format(Date(effectiveEndMs))
            if (startDay == endDay) startDay else "${startDay}-${endDay}"
        } else {
            "empty"
        }
        val exportStamp = fileStampFmt.format(Date(nowMillis))
        val finalFileName = "InboxZero_STUDY_v${BuildConfig.VERSION_NAME}_${brandModelSlug}_${spanSlug}_exp${exportStamp}.zip"
        val finalZipFile = File(exportDir, finalFileName)
        if (finalZipFile.exists()) {
            finalZipFile.delete()
        }
        val renamed = tempZipFile.renameTo(finalZipFile)
        val resolvedZip = if (renamed) finalZipFile else tempZipFile

        ExportedDiagnosticArchive(
            zipFile = resolvedZip,
            totalMessages = totalMessages,
            activeMessages = activeMessages,
            archivedMessages = archivedMessages,
            realDeviceMessages = realDeviceMessages,
            seedSimulatedMessages = seedSimulatedMessages,
            totalRawLogs = 0,
            totalInterceptRules = totalRules,
            dbSnapshotIncluded = false,
            privacyMode = ExportPrivacyMode.STUDY_ANONYMIZED,
            totalExperimentEvents = totalExperimentEvents
        )
    }

    suspend fun exportDiagnosticZip(
        context: Context,
        outputDirectoryOverride: File? = null,
        allowBypassDeveloperGateForDebugReceiver: Boolean = false
    ): ExportedDiagnosticArchive = withContext(Dispatchers.IO) {
        val app = context.applicationContext as? InboxZeroApplication
            ?: throw IllegalStateException("InboxZeroApplication context unavailable")

        if (!allowBypassDeveloperGateForDebugReceiver &&
            !app.userPreferenceSettings.isDeveloperModeEnabled.value
        ) {
            throw SecurityException("开发者模式未开启，禁止导出包含个人通知原文的诊断数据包")
        }

        ExperimentTelemetry.forceFlushBeforeExport()

        val exportDir = outputDirectoryOverride ?: File(app.cacheDir, EXPORT_SUBDIR)
        if (!exportDir.exists()) {
            exportDir.mkdirs()
        }
        cleanupPreviousExports(exportDir)

        val nowMillis = System.currentTimeMillis()
        val fullTimeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val isoOffsetFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
        val fileDateFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val fileStampFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

        val tempZipFile = File(exportDir, "export_building_$nowMillis.zip.part")

        var totalMessages = 0
        var activeMessages = 0
        var archivedMessages = 0
        var realDeviceMessages = 0
        var seedSimulatedMessages = 0
        var explicitFeedbackMessages = 0
        var earliestPostTime: Long? = null
        var latestPostTime: Long? = null
        val distinctSessions = HashSet<String>()
        val countByPackage = LinkedHashMap<String, Int>()
        val observedPackages = LinkedHashSet<String>()

        var totalRawLogs = 0
        var totalRules = 0
        var totalExperimentEvents = 0
        var totalCatalogApps = 0
        var earliestEventTime: Long? = null
        var latestEventTime: Long? = null
        var dbSnapshotIncluded = false

        val experimentDb = ExperimentDatabase.getDatabase(app)
        val experimentEventDao = experimentDb.experimentEventDao()

        // 预先推进 SQLite WAL 检查点（注意 Android SQLiteCursor 为惰性求值，必须调用 moveToFirst 才会真正执行 PRAGMA）
        runCatching {
            app.database.openHelper.writableDatabase
                .query("PRAGMA wal_checkpoint(FULL)")
                .use { cursor -> cursor.moveToFirst() }
        }
        runCatching {
            experimentDb.openHelper.writableDatabase
                .query("PRAGMA wal_checkpoint(FULL)")
                .use { cursor -> cursor.moveToFirst() }
        }

        val messageDao = app.database.messageDao()
        val rawLogDao = app.database.rawLogDao()
        val ruleDao = app.database.ruleDao()
        val repository = app.repository
        val timelineLogs = loadOrFallbackCapabilityTimelineLogs(app, nowMillis)

        ZipOutputStream(BufferedOutputStream(FileOutputStream(tempZipFile))).use { zipOut ->
            zipOut.setLevel(Deflater.BEST_SPEED)
            val writer = BufferedWriter(OutputStreamWriter(zipOut, StandardCharsets.UTF_8))

            // -----------------------------------------------------------------
            // 1. 02_messages_diagnostic.csv (UTF-8 with BOM，Excel 双击直开零乱码)
            // -----------------------------------------------------------------
            zipOut.putNextEntry(ZipEntry(ENTRY_MESSAGES_CSV))
            writer.write("\uFEFF")
            writer.write(MESSAGES_CSV_HEADER)
            writer.write("\r\n")

            var lastMsgId = 0L
            while (true) {
                val page = messageDao.getMessagesPageByIdAsc(afterId = lastMsgId, limit = MESSAGE_PAGE_SIZE)
                if (page.isEmpty()) break

                for (entity in page) {
                    lastMsgId = entity.id
                    totalMessages++
                    if (entity.interactionState.isArchived) archivedMessages++ else activeMessages++

                    val isSimulated = isSimulatedSystemKey(entity.systemKey)
                    if (isSimulated) seedSimulatedMessages++ else realDeviceMessages++

                    if (entity.feedbackRecord.userFeedbackState != 0) {
                        explicitFeedbackMessages++
                    }
                    distinctSessions.add(entity.sessionId)
                    countByPackage[entity.packageName] = (countByPackage[entity.packageName] ?: 0) + 1
                    observedPackages.add(entity.packageName)

                    earliestPostTime = earliestPostTime?.let { minOf(it, entity.postTime) } ?: entity.postTime
                    latestPostTime = latestPostTime?.let { maxOf(it, entity.postTime) } ?: entity.postTime

                    val appDisplayName = repository.resolveAppDisplayName(entity.packageName)
                    writeMessageCsvRow(writer, entity, appDisplayName, !isSimulated, fullTimeFmt, timelineLogs)
                }
            }
            writer.flush()
            zipOut.closeEntry()

            // -----------------------------------------------------------------
            // 2. 03_raw_notification_logs.jsonl (全量 30 天解绑冷库原始 Notification.extras)
            // -----------------------------------------------------------------
            zipOut.putNextEntry(ZipEntry(ENTRY_RAW_LOGS_JSONL))
            var lastRawId = 0L
            while (true) {
                val rawPage = rawLogDao.getRawLogsPageByIdAsc(afterRawLogId = lastRawId, limit = RAW_LOG_PAGE_SIZE)
                if (rawPage.isEmpty()) break

                for (rawLog in rawPage) {
                    lastRawId = rawLog.rawLogId
                    totalRawLogs++
                    observedPackages.add(rawLog.packageName)
                    val appDisplayName = repository.resolveAppDisplayName(rawLog.packageName)
                    val rowJson = JSONObject().apply {
                        put("rawLogId", rawLog.rawLogId)
                        put("messageId", rawLog.messageId ?: JSONObject.NULL)
                        put("postTimeLocal", formatMillisOrEmpty(rawLog.postTime, fullTimeFmt))
                        put("postTime", rawLog.postTime)
                        put("packageName", rawLog.packageName)
                        put("appDisplayName", appDisplayName)
                        put("rawDataLog", rawLog.rawDataLog)
                    }
                    writer.write(rowJson.toString())
                    writer.write("\n")
                }
            }
            writer.flush()
            zipOut.closeEntry()

            // -----------------------------------------------------------------
            // 3. 04_raw_notifications_readable.md (解析清洗结果 vs 系统原始抓包逐条对照报告)
            // -----------------------------------------------------------------
            zipOut.putNextEntry(ZipEntry(ENTRY_RAW_READABLE_MD))
            writer.write("# InboxZero 全量通知解析对照诊断报告\n\n")
            writer.write("- **导出时间**: ${fullTimeFmt.format(Date(nowMillis))}\n")
            writer.write("- **设备型号**: `${Build.MANUFACTURER} ${Build.MODEL}` (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT}, `${Build.DISPLAY}`)\n")
            writer.write("- **App 版本**: `v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})`\n")
            writer.write("- **消息总数**: `$totalMessages` 条（真机实收 `$realDeviceMessages` 条 / 模拟种子 `$seedSimulatedMessages` 条）\n")
            writer.write("- **原始抓包数**: `$totalRawLogs` 条\n\n---\n\n")

            if (totalRawLogs == 0) {
                writer.write("> 当前数据库 `notification_raw_logs` 冷库表暂无原始抓包记录（或仅含未附带抓包的记录，请直接查阅 `02_messages_diagnostic.csv`）。\n")
            } else {
                var mdCursorId = 0L
                while (true) {
                    val rawPage = rawLogDao.getRawLogsPageByIdAsc(afterRawLogId = mdCursorId, limit = RAW_LOG_PAGE_SIZE)
                    if (rawPage.isEmpty()) break

                    val linkedMessageIds = rawPage.mapNotNull { it.messageId }
                    val msgMap = if (linkedMessageIds.isNotEmpty()) {
                        messageDao.getMessagesByIds(linkedMessageIds).associateBy { it.id }
                    } else {
                        emptyMap()
                    }

                    for (rawLog in rawPage) {
                        mdCursorId = rawLog.rawLogId
                        val msg = rawLog.messageId?.let { msgMap[it] }
                        val appLabel = repository.resolveAppDisplayName(rawLog.packageName)
                        val timeText = formatMillisOrEmpty(rawLog.postTime, fullTimeFmt)
                        val idLabel = if (rawLog.messageId != null) {
                            "#${rawLog.messageId} (raw#${rawLog.rawLogId})"
                        } else {
                            "#raw_${rawLog.rawLogId} (Stage A 独立冷库抓包)"
                        }

                        writer.write("## $idLabel · $appLabel (`${rawLog.packageName}`) · $timeText\n\n")
                        if (msg != null) {
                            val typeLabel = formatMessageTypeLabel(msg.senderInfo.messageType)
                            val catLabel = formatCategoryLabel(msg.appCategory)
                            val archiveFlag = if (msg.interactionState.isArchived) "已归档" else "活跃看板"
                            writer.write("- **会话键 (`sessionId`)**: `${msg.sessionId}` ($archiveFlag · $catLabel · $typeLabel)\n")
                            writer.write("- **清洗群组 / 发送者**: group=`${msg.senderInfo.groupName ?: "-"}` | sender=`${msg.senderInfo.senderName}` | senderId=`${msg.senderInfo.senderId ?: "-"}` | @提及=`${msg.senderInfo.isMentioned}`\n")
                            writer.write("- **清洗标题 (`title`)**: ${msg.title.replace("\n", " ⏎ ")}\n")
                            writer.write("- **清洗正文 (`content`)**:\n")
                            writer.write("```text\n${msg.content}\n```\n")
                            val spamText = msg.aiMetadata.spamConfidence?.let { String.format(Locale.US, "%.2f", it) } ?: "-"
                            writer.write("- **AI 评分与摘要**: urgency=`${msg.aiMetadata.urgencyScore ?: "-"}` (ai=`${msg.aiMetadata.aiScore ?: "-"}`, spam=`$spamText`, rule=`${msg.aiMetadata.ruleScore ?: "-"}`, status=`${msg.aiMetadata.aiProcessStatus}`) | 摘要=`${msg.aiMetadata.aiSummary ?: "-"}`\n")
                            if (msg.feedbackRecord.userFeedbackState != 0) {
                                writer.write("- **用户显式反馈**: `${formatFeedbackLabel(msg.feedbackRecord.userFeedbackState)}` (targetTier=`${msg.feedbackRecord.userTargetTier ?: "-"}`)\n")
                            }
                            writer.write("\n")
                        }
                        writer.write("<details open><summary>原始 Notification.extras 抓包快照</summary>\n\n")
                        writer.write("````text\n")
                        writer.write(rawLog.rawDataLog.replace("````", "'''"))
                        writer.write("\n````\n</details>\n\n---\n\n")
                    }
                }
            }
            writer.flush()
            zipOut.closeEntry()

            // -----------------------------------------------------------------
            // 4. 05_intercept_rules.csv (黑白名单与关注话题规则快照)
            // -----------------------------------------------------------------
            val allRules = ruleDao.getAllRulesSnapshot()
            totalRules = allRules.size
            zipOut.putNextEntry(ZipEntry(ENTRY_RULES_CSV))
            writer.write("\uFEFF")
            writer.write(RULES_CSV_HEADER)
            writer.write("\r\n")
            for (rule in allRules) {
                writeRuleCsvRow(writer, rule, fullTimeFmt)
            }
            writer.flush()
            zipOut.closeEntry()

            // -----------------------------------------------------------------
            // 4b. 07_capability_timeline.csv (三项正交能力开关时间轴对照表)
            // -----------------------------------------------------------------
            zipOut.putNextEntry(ZipEntry(ENTRY_DIAG_TIMELINE_CSV))
            writer.write("\uFEFF")
            writer.write(CAPABILITY_TIMELINE_CSV_HEADER)
            writer.write("\r\n")
            for (idx in timelineLogs.indices) {
                val cols = buildCapabilityTimelineCsvColumns(
                    logsAsc = timelineLogs,
                    index = idx,
                    exportNowMillis = nowMillis,
                    fmt = fullTimeFmt
                )
                writeCsvColumns(writer, cols)
            }
            writer.flush()
            zipOut.closeEntry()

            // -----------------------------------------------------------------
            // 4c. 08_experiment_events.jsonl & 09_app_catalog.csv
            // -----------------------------------------------------------------
            zipOut.putNextEntry(ZipEntry(ENTRY_DIAG_EVENTS_JSONL))
            val eventStreamSummary = streamExperimentEventsJsonl(
                writer = writer,
                experimentEventDao = experimentEventDao,
                fullTimeFmt = fullTimeFmt,
                timelineLogsAsc = timelineLogs,
                observedPackagesOut = observedPackages
            )
            totalExperimentEvents = eventStreamSummary.totalEvents
            earliestEventTime = eventStreamSummary.earliestTimestampMs
            latestEventTime = eventStreamSummary.latestTimestampMs
            writer.flush()
            zipOut.closeEntry()

            zipOut.putNextEntry(ZipEntry(ENTRY_DIAG_APP_CATALOG_CSV))
            totalCatalogApps = writeAppCatalogCsv(
                writer = writer,
                app = app,
                observedPackages = observedPackages
            )
            writer.flush()
            zipOut.closeEntry()

            val eventCountsByType = runCatching {
                experimentEventDao.getEventCountsByType()
            }.getOrDefault(emptyList())

            // -----------------------------------------------------------------
            // 5. 01_device_manifest.json (设备系统环境、权限状态与分应用统计摘要)
            // -----------------------------------------------------------------
            val actualRoomVersion = runCatching {
                app.database.openHelper.readableDatabase.version
            }.getOrDefault(13)
            val manifestJson = buildDeviceManifestJson(
                app = app,
                privacyMode = ExportPrivacyMode.DIAGNOSTIC_RAW,
                roomDatabaseVersion = actualRoomVersion,
                nowMillis = nowMillis,
                isoOffsetFmt = isoOffsetFmt,
                fullTimeFmt = fullTimeFmt,
                timelineLogsAsc = timelineLogs,
                totalMessages = totalMessages,
                activeMessages = activeMessages,
                archivedMessages = archivedMessages,
                realDeviceMessages = realDeviceMessages,
                seedSimulatedMessages = seedSimulatedMessages,
                distinctSessionCount = distinctSessions.size,
                explicitFeedbackMessages = explicitFeedbackMessages,
                totalRawLogs = totalRawLogs,
                totalRules = totalRules,
                totalExperimentEvents = totalExperimentEvents,
                totalCatalogApps = totalCatalogApps,
                eventCountsByType = eventCountsByType,
                earliestPostTime = earliestPostTime ?: earliestEventTime,
                latestPostTime = latestPostTime ?: latestEventTime,
                countByPackage = countByPackage
            )
            zipOut.putNextEntry(ZipEntry(ENTRY_MANIFEST))
            writer.write(manifestJson.toString(2))
            writer.write("\n")
            writer.flush()
            zipOut.closeEntry()

            // -----------------------------------------------------------------
            // 6. 06_inboxzero_db_snapshot.sqlite (原汁原味 Room SQLite 单文件完整快照)
            //    优先使用 SQLite 3.27+ (Android 11+) 原生 `VACUUM INTO` 热备指令：
            //    可穿透前台活跃 Flow 持有的 WAL 读游标，输出 100% 合并最新一帧的独立单文件快照。
            // -----------------------------------------------------------------
            val snapshotTempFile = File(exportDir, "db_vacuum_snapshot_$nowMillis.sqlite")
            try {
                if (snapshotTempFile.exists()) {
                    snapshotTempFile.delete()
                }
                val vacuumSucceeded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching {
                        val escapedPath = snapshotTempFile.absolutePath.replace("'", "''")
                        app.database.openHelper.writableDatabase.execSQL("VACUUM INTO '$escapedPath'")
                        snapshotTempFile.exists() && snapshotTempFile.length() > 0L
                    }.getOrDefault(false)
                } else {
                    false
                }

                val sourceDbFile = if (vacuumSucceeded) {
                    snapshotTempFile
                } else {
                    app.getDatabasePath(DB_NAME)
                }

                if (sourceDbFile.exists() && sourceDbFile.length() > 0L) {
                    zipOut.putNextEntry(ZipEntry(ENTRY_DB_SNAPSHOT))
                    BufferedInputStream(FileInputStream(sourceDbFile)).use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val readBytes = input.read(buffer)
                            if (readBytes <= 0) break
                            zipOut.write(buffer, 0, readBytes)
                        }
                    }
                    zipOut.closeEntry()
                    dbSnapshotIncluded = true
                }
            } finally {
                if (snapshotTempFile.exists()) {
                    runCatching { snapshotTempFile.delete() }
                }
            }

            // -----------------------------------------------------------------
            // 7. 10_inboxzero_experiment_db_snapshot.sqlite (实验黑匣子数据库单文件快照)
            // -----------------------------------------------------------------
            val expSnapshotTempFile = File(exportDir, "exp_db_vacuum_snapshot_$nowMillis.sqlite")
            try {
                if (expSnapshotTempFile.exists()) {
                    expSnapshotTempFile.delete()
                }
                val expVacuumOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching {
                        val escapedPath = expSnapshotTempFile.absolutePath.replace("'", "''")
                        experimentDb.openHelper.writableDatabase.execSQL("VACUUM INTO '$escapedPath'")
                        expSnapshotTempFile.exists() && expSnapshotTempFile.length() > 0L
                    }.getOrDefault(false)
                } else {
                    false
                }
                val expSourceDbFile = if (expVacuumOk) {
                    expSnapshotTempFile
                } else {
                    app.getDatabasePath(ExperimentDatabase.DB_NAME)
                }
                if (expSourceDbFile.exists() && expSourceDbFile.length() > 0L) {
                    zipOut.putNextEntry(ZipEntry(ENTRY_DIAG_EXPERIMENT_DB_SNAPSHOT))
                    BufferedInputStream(FileInputStream(expSourceDbFile)).use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val readBytes = input.read(buffer)
                            if (readBytes <= 0) break
                            zipOut.write(buffer, 0, readBytes)
                        }
                    }
                    zipOut.closeEntry()
                }
            } finally {
                if (expSnapshotTempFile.exists()) {
                    runCatching { expSnapshotTempFile.delete() }
                }
            }
        }

        val brandModelSlug = sanitizeFileSegment("${Build.MANUFACTURER}-${Build.MODEL}")
        val effectiveStartMs = earliestPostTime ?: earliestEventTime
        val effectiveEndMs = latestPostTime ?: latestEventTime
        val spanSlug = if (effectiveStartMs != null && effectiveEndMs != null) {
            val startDay = fileDateFmt.format(Date(effectiveStartMs))
            val endDay = fileDateFmt.format(Date(effectiveEndMs))
            if (startDay == endDay) startDay else "${startDay}-${endDay}"
        } else {
            "empty"
        }
        val exportStamp = fileStampFmt.format(Date(nowMillis))
        val finalFileName = "InboxZero_DIAG_v${BuildConfig.VERSION_NAME}_${brandModelSlug}_${spanSlug}_exp${exportStamp}.zip"
        val finalZipFile = File(exportDir, finalFileName)
        if (finalZipFile.exists()) {
            finalZipFile.delete()
        }
        val renamed = tempZipFile.renameTo(finalZipFile)
        val resolvedZip = if (renamed) finalZipFile else tempZipFile

        ExportedDiagnosticArchive(
            zipFile = resolvedZip,
            totalMessages = totalMessages,
            activeMessages = activeMessages,
            archivedMessages = archivedMessages,
            realDeviceMessages = realDeviceMessages,
            seedSimulatedMessages = seedSimulatedMessages,
            totalRawLogs = totalRawLogs,
            totalInterceptRules = totalRules,
            dbSnapshotIncluded = dbSnapshotIncluded,
            privacyMode = ExportPrivacyMode.DIAGNOSTIC_RAW,
            totalExperimentEvents = totalExperimentEvents
        )
    }

    fun createShareChooserIntent(
        context: Context,
        archive: ExportedDiagnosticArchive,
        chooserTitle: String
    ): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, archive.zipFile)

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, archive.zipFile.nameWithoutExtension)
            clipData = ClipData.newRawUri(archive.zipFile.name, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun buildDeviceManifestJson(
        app: InboxZeroApplication,
        privacyMode: ExportPrivacyMode,
        roomDatabaseVersion: Int,
        nowMillis: Long,
        isoOffsetFmt: SimpleDateFormat,
        fullTimeFmt: SimpleDateFormat,
        timelineLogsAsc: List<CapabilitySwitchLogEntity>,
        totalMessages: Int,
        activeMessages: Int,
        archivedMessages: Int,
        realDeviceMessages: Int,
        seedSimulatedMessages: Int,
        distinctSessionCount: Int,
        explicitFeedbackMessages: Int,
        totalRawLogs: Int,
        totalRules: Int,
        totalExperimentEvents: Int,
        totalCatalogApps: Int,
        eventCountsByType: List<EventTypeCountTuple>,
        earliestPostTime: Long?,
        latestPostTime: Long?,
        countByPackage: Map<String, Int>
    ): JSONObject {
        val prefs = app.userPreferenceSettings
        val isAnonymized = (privacyMode == ExportPrivacyMode.STUDY_ANONYMIZED)
        val activeChannel = prefs.selectedEndpointChannel.value
        val activeModelSummary = when (activeChannel) {
            AiEndpointChannel.CLOUD_API -> {
                val cloud = prefs.getActiveCloudProfile()
                if (cloud != null) "${cloud.provider.name}:${cloud.modelName}" else "unconfigured_cloud"
            }
            AiEndpointChannel.LAN_WIFI -> prefs.selectedLanModel.value
            else -> prefs.selectedAiModel.value
        }

        val listenerEnabled = runCatching {
            val enabledListeners = Settings.Secure.getString(
                app.contentResolver,
                "enabled_notification_listeners"
            )
            enabledListeners?.contains(app.packageName) == true
        }.getOrDefault(false)

        val appBreakdownArray = JSONArray()
        countByPackage.entries
            .sortedByDescending { it.value }
            .forEach { (pkg, count) ->
                appBreakdownArray.put(
                    JSONObject().apply {
                        put("packageName", pkg)
                        put("appDisplayName", app.repository.resolveAppDisplayName(pkg))
                        put("messageCount", count)
                    }
                )
            }

        return JSONObject().apply {
            put("exportMode", privacyMode.name)
            if (isAnonymized) {
                put(
                    "privacyGuarantee",
                    "Salted HMAC-SHA256 one-way tokens (256-bit local-only key). Zero raw titles, bodies, summaries, names, codes, raw extras, or SQLite snapshot included."
                )
            }
            put("exportedAtMillis", nowMillis)
            put("exportedAtIso", isoOffsetFmt.format(Date(nowMillis)))
            put(
                "app",
                JSONObject().apply {
                    put("packageName", app.packageName)
                    put("versionName", BuildConfig.VERSION_NAME)
                    put("versionCode", BuildConfig.VERSION_CODE)
                    put("buildType", BuildConfig.BUILD_TYPE)
                    put("roomDatabaseVersion", roomDatabaseVersion)
                    put("isNotificationListenerEnabled", listenerEnabled)
                    put(
                        "isUsageStatsPermissionGranted",
                        UsageStatsCollector.hasUsageStatsPermission(app)
                    )
                    put(
                        "isBatteryOptimizationIgnored",
                        BackgroundKeepAliveHelper.isIgnoringBatteryOptimizations(app)
                    )
                    put("isKeepAliveGuideConfirmed", prefs.isKeepAliveGuideConfirmed.value)
                    put("isDeveloperModeEnabled", prefs.isDeveloperModeEnabled.value)
                }
            )
            put(
                "device",
                JSONObject().apply {
                    put("manufacturer", Build.MANUFACTURER)
                    put("brand", Build.BRAND)
                    put("model", Build.MODEL)
                    if (!isAnonymized) {
                        put("device", Build.DEVICE)
                        put("product", Build.PRODUCT)
                        put("romDisplay", Build.DISPLAY)
                    }
                    put("androidRelease", Build.VERSION.RELEASE)
                    put("sdkInt", Build.VERSION.SDK_INT)
                    put("locale", Locale.getDefault().toLanguageTag())
                    val tz = TimeZone.getDefault()
                    put("timezoneId", tz.id)
                    put("utcOffsetMinutes", tz.getOffset(nowMillis) / 60_000)
                }
            )
            put(
                "experimentSettings",
                JSONObject().apply {
                    put("isUsageTrackingEnabled", prefs.isUsageTrackingEnabled.value)
                    put("isMessageListeningEnabled", prefs.isMessageListeningEnabled.value)
                    put("isAiEngineEnabled", prefs.isAiEngineEnabled.value)
                    put(
                        "capabilitySwitchHistory",
                        buildTimelineJsonArray(timelineLogsAsc, isoOffsetFmt)
                    )
                    put("selectedEndpointChannel", activeChannel.name)
                    put("activeModel", activeModelSummary)
                    put("offlineFallbackMode", prefs.offlineFallbackMode.value.name)
                    put("degradedRecoveryWindowHours", prefs.degradedRecoveryWindow.value.hours)
                    put("degradedRecoveryBatchLimit", prefs.degradedRecoveryBatchLimit.value.limit)
                    put("isAutoFoldNoise", prefs.isAutoFoldNoise.value)
                    put("foldIntensityIndex", prefs.thresholdIndex.value)
                    put("foldIntensityLevel", UserPreferenceSettings.foldIntensityKeyForIndex(prefs.thresholdIndex.value))
                    put("spamFoldThreshold", String.format(Locale.US, "%.2f", prefs.getCurrentSpamFoldThreshold()).toDouble())
                    put("thresholdScore", prefs.getCurrentThresholdScore())
                    put("uiLanguage", prefs.language.value.name)
                    put("fontScaleIndex", prefs.fontScaleIndex.value)
                }
            )
            put(
                "summaryCounts",
                JSONObject().apply {
                    put("totalMessages", totalMessages)
                    put("activeMessages", activeMessages)
                    put("archivedMessages", archivedMessages)
                    put("realDeviceMessages", realDeviceMessages)
                    put("seedSimulatedMessages", seedSimulatedMessages)
                    put("distinctSessions", distinctSessionCount)
                    put("explicitFeedbackMessages", explicitFeedbackMessages)
                    put("totalRawLogs", totalRawLogs)
                    put("totalInterceptRules", totalRules)
                    put("totalCapabilitySwitchSegments", timelineLogsAsc.size)
                    put("totalExperimentEvents", totalExperimentEvents)
                    put("totalAppCatalogEntries", totalCatalogApps)
                    put(
                        "experimentEventsByType",
                        JSONObject().apply {
                            eventCountsByType.forEach { tuple ->
                                put(tuple.eventType, tuple.cnt)
                            }
                        }
                    )
                    put("earliestPostTimeMillis", earliestPostTime ?: JSONObject.NULL)
                    put(
                        "earliestPostTimeLocal",
                        earliestPostTime?.let { fullTimeFmt.format(Date(it)) } ?: JSONObject.NULL
                    )
                    put("latestPostTimeMillis", latestPostTime ?: JSONObject.NULL)
                    put(
                        "latestPostTimeLocal",
                        latestPostTime?.let { fullTimeFmt.format(Date(it)) } ?: JSONObject.NULL
                    )
                    put("messagesByApp", appBreakdownArray)
                }
            )
        }
    }

    private suspend fun loadOrFallbackCapabilityTimelineLogs(
        app: InboxZeroApplication,
        nowMillis: Long
    ): List<CapabilitySwitchLogEntity> {
        val dbRows = app.database.capabilitySwitchLogDao().getAllSwitchLogsAsc()
        if (dbRows.isNotEmpty()) return dbRows

        val prefRows = app.userPreferenceSettings.getParsedSwitchHistoryEntries()
        if (prefRows.isNotEmpty()) {
            return prefRows.mapIndexed { index, item ->
                CapabilitySwitchLogEntity(
                    segmentId = (index + 1).toLong(),
                    switchedAt = item.timestampMs,
                    usageTrackingEnabled = item.usageTracking,
                    messageListeningEnabled = item.messageListening,
                    aiEngineEnabled = item.messageListening && item.aiEnabled,
                    triggerSource = item.trigger
                )
            }
        }

        val prefs = app.userPreferenceSettings
        return listOf(
            CapabilitySwitchLogEntity(
                segmentId = 1L,
                switchedAt = nowMillis,
                usageTrackingEnabled = prefs.isUsageTrackingEnabled.value,
                messageListeningEnabled = prefs.isMessageListeningEnabled.value,
                aiEngineEnabled = prefs.isAiEngineEnabled.value,
                triggerSource = "EXPORT_FALLBACK_SNAPSHOT"
            )
        )
    }

    private fun buildTimelineJsonArray(
        logsAsc: List<CapabilitySwitchLogEntity>,
        isoOffsetFmt: SimpleDateFormat
    ): JSONArray {
        val arr = JSONArray()
        for (i in logsAsc.indices) {
            val item = logsAsc[i]
            val nextStart = logsAsc.getOrNull(i + 1)?.switchedAt
            arr.put(
                JSONObject().apply {
                    put("segmentId", item.segmentId)
                    put("timestampMs", item.switchedAt)
                    put("isoTime", isoOffsetFmt.format(Date(item.switchedAt)))
                    put("endTimeMs", nextStart ?: JSONObject.NULL)
                    put("usageTracking", item.usageTrackingEnabled)
                    put("messageListening", item.messageListeningEnabled)
                    put("aiEnabled", item.aiEngineEnabled)
                    put(
                        "mappedStage",
                        CapabilityTimelineResolver.resolveMappedStageLabel(
                            usageTracking = item.usageTrackingEnabled,
                            messageListening = item.messageListeningEnabled,
                            aiEnabled = item.aiEngineEnabled
                        )
                    )
                    put("trigger", item.triggerSource)
                }
            )
        }
        return arr
    }

    internal fun buildCapabilityTimelineCsvColumns(
        logsAsc: List<CapabilitySwitchLogEntity>,
        index: Int,
        exportNowMillis: Long,
        fmt: SimpleDateFormat
    ): Array<String> {
        val row = logsAsc[index]
        val nextRow = logsAsc.getOrNull(index + 1)
        val endMs = nextRow?.switchedAt
        val effectiveEndForDuration = (endMs ?: exportNowMillis).coerceAtLeast(row.switchedAt)
        val durationSec = (effectiveEndForDuration - row.switchedAt) / 1000.0
        val mappedStage = CapabilityTimelineResolver.resolveMappedStageLabel(
            usageTracking = row.usageTrackingEnabled,
            messageListening = row.messageListeningEnabled,
            aiEnabled = row.aiEngineEnabled
        )

        return arrayOf(
            row.segmentId.toString(),
            formatMillisOrEmpty(row.switchedAt, fmt),
            row.switchedAt.toString(),
            formatMillisOrEmpty(endMs, fmt),
            endMs?.toString().orEmpty(),
            String.format(Locale.US, "%.1f", durationSec),
            boolToDigit(nextRow == null),
            boolToDigit(row.usageTrackingEnabled),
            boolToDigit(row.messageListeningEnabled),
            boolToDigit(row.aiEngineEnabled),
            mappedStage,
            row.triggerSource
        )
    }

    private fun resolveStagePairForTimestamp(
        timelineLogsAsc: List<CapabilitySwitchLogEntity>,
        timestampMs: Long?,
        fallbackFromSnapshotEntity: MessageEntity? = null
    ): Pair<String, String> {
        if (timestampMs == null || timestampMs <= 0L) return "" to ""
        val matched = CapabilityTimelineResolver.findActiveSegmentAt(timelineLogsAsc, timestampMs)
        if (matched != null) {
            val label = CapabilityTimelineResolver.resolveMappedStageLabel(
                usageTracking = matched.usageTrackingEnabled,
                messageListening = matched.messageListeningEnabled,
                aiEnabled = matched.aiEngineEnabled
            )
            return matched.segmentId.toString() to label
        }
        if (fallbackFromSnapshotEntity != null) {
            val preLabel = if (fallbackFromSnapshotEntity.interactionState.isBaselineSnapshot) {
                "PRE_TIMELINE_NO_AI"
            } else {
                "PRE_TIMELINE_AI"
            }
            return "" to preLabel
        }
        return "" to ""
    }

    private fun writeMessageCsvRow(
        writer: BufferedWriter,
        e: MessageEntity,
        appDisplayName: String,
        isRealNotification: Boolean,
        fmt: SimpleDateFormat,
        timelineLogsAsc: List<CapabilitySwitchLogEntity>
    ) {
        val (arrivalSegId, arrivalStage) = resolveStagePairForTimestamp(
            timelineLogsAsc = timelineLogsAsc,
            timestampMs = e.postTime,
            fallbackFromSnapshotEntity = e
        )
        val (readSegId, readStage) = if (e.interactionState.isRead) {
            resolveStagePairForTimestamp(timelineLogsAsc, e.interactionState.readAt)
        } else {
            "" to ""
        }
        val (archivedSegId, archivedStage) = if (e.interactionState.isArchived) {
            resolveStagePairForTimestamp(timelineLogsAsc, e.interactionState.archivedAt)
        } else {
            "" to ""
        }

        val cols = arrayOf(
            e.id.toString(),
            if (isRealNotification) "1" else "0",
            formatMillisOrEmpty(e.postTime, fmt),
            e.postTime.toString(),
            arrivalSegId,
            arrivalStage,
            e.packageName,
            appDisplayName,
            e.appCategory.toString(),
            formatCategoryLabel(e.appCategory),
            e.senderInfo.messageType.toString(),
            formatMessageTypeLabel(e.senderInfo.messageType),
            e.sessionId,
            e.dedupKey,
            e.systemKey,
            e.senderInfo.groupName.orEmpty(),
            e.senderInfo.senderName,
            e.senderInfo.senderId.orEmpty(),
            boolToDigit(e.senderInfo.isMentioned),
            e.attachmentType.toString(),
            e.aiMetadata.extractedCode.orEmpty(),
            e.title,
            e.content,
            e.aiMetadata.aiProcessStatus.toString(),
            e.aiMetadata.urgencyScore?.toString().orEmpty(),
            e.aiMetadata.aiScore?.toString().orEmpty(),
            e.aiMetadata.spamConfidence?.let { String.format(Locale.US, "%.3f", it) }.orEmpty(),
            e.aiMetadata.ruleScore?.toString().orEmpty(),
            e.aiMetadata.poissonScore?.toString().orEmpty(),
            boolToDigit(e.aiMetadata.aiInitialIsAuth),
            boolToDigit(e.aiMetadata.isTimeSensitive),
            e.aiMetadata.expireAt?.toString().orEmpty(),
            boolToDigit(e.aiMetadata.isExpiredDemoted),
            e.aiMetadata.aiSummary.orEmpty(),
            e.aiMetadata.smartRepliesRaw.orEmpty(),
            boolToDigit(e.interactionState.isBaselineSnapshot),
            e.interactionState.thresholdSnapshot.toString(),
            boolToDigit(e.interactionState.isRead),
            formatMillisOrEmpty(e.interactionState.readAt, fmt),
            e.interactionState.readAt?.toString().orEmpty(),
            readSegId,
            readStage,
            e.interactionState.viewDurationMs.toString(),
            boolToDigit(e.interactionState.isArchived),
            formatMillisOrEmpty(e.interactionState.archivedAt, fmt),
            e.interactionState.archivedAt?.toString().orEmpty(),
            archivedSegId,
            archivedStage,
            e.interactionState.archiveMethod.toString(),
            ArchiveMethodCode.toLabel(e.interactionState.archiveMethod),
            boolToDigit(e.interactionState.isStarred),
            boolToDigit(e.interactionState.isUserPromoted),
            boolToDigit(e.interactionState.isReplied),
            formatMillisOrEmpty(e.interactionState.repliedAt, fmt),
            e.interactionState.repliedAt?.toString().orEmpty(),
            e.feedbackRecord.userFeedbackState.toString(),
            formatFeedbackLabel(e.feedbackRecord.userFeedbackState),
            e.feedbackRecord.userTargetTier?.toString().orEmpty(),
            formatMillisOrEmpty(e.feedbackRecord.feedbackAt, fmt),
            e.feedbackRecord.feedbackAt?.toString().orEmpty()
        )
        writeCsvColumns(writer, cols)
    }

    private fun writeRuleCsvRow(
        writer: BufferedWriter,
        r: InterceptRuleEntity,
        fmt: SimpleDateFormat
    ) {
        val actionLabel = when (r.actionType) {
            1 -> "WHITELIST"
            2 -> "BLACKLIST"
            else -> "UNKNOWN_${r.actionType}"
        }
        val targetLabel = when (r.targetType) {
            1 -> "SESSION_SOURCE"
            2 -> "KEYWORD"
            3 -> "APP_PACKAGE"
            4 -> "FOCUS_TOPIC"
            else -> "UNKNOWN_${r.targetType}"
        }
        val cols = arrayOf(
            r.id.toString(),
            formatMillisOrEmpty(r.createdAt, fmt),
            r.createdAt.toString(),
            boolToDigit(r.isEnabled),
            r.actionType.toString(),
            actionLabel,
            r.targetType.toString(),
            targetLabel,
            r.matchValue,
            r.normalizedMatchKey,
            r.displayLabel,
            r.scopePackageName.orEmpty()
        )
        writeCsvColumns(writer, cols)
    }

    private fun writeCsvColumns(writer: BufferedWriter, cols: Array<String>) {
        for (i in cols.indices) {
            if (i > 0) writer.write(",")
            writer.write(escapeCsvCell(cols[i]))
        }
        writer.write("\r\n")
    }

    /**
     * 标准 RFC 4180 CSV 单元格转义 + 防电子表格公式注入 (`=`, `+`, `-`, `@` 开头内容安全包裹)
     */
    internal fun escapeCsvCell(raw: String): String {
        if (raw.isEmpty()) return ""
        val needsQuoting = raw.any { it == ',' || it == '"' || it == '\n' || it == '\r' } ||
            raw.first() == ' ' || raw.last() == ' '
        if (!needsQuoting) return raw
        return buildString(raw.length + 8) {
            append('"')
            for (ch in raw) {
                if (ch == '"') append("\"\"") else append(ch)
            }
            append('"')
        }
    }

    private fun cleanupPreviousExports(exportDir: File) {
        exportDir.listFiles()?.forEach { file ->
            if (
                file.isFile &&
                (file.name.endsWith(".zip") || file.name.endsWith(".part") || file.name.endsWith(".sqlite"))
            ) {
                runCatching { file.delete() }
            }
        }
    }

    private fun sanitizeFileSegment(raw: String): String {
        return raw.trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .trim('-')
            .ifEmpty { "AndroidDevice" }
            .take(36)
    }

    private fun isSimulatedSystemKey(systemKey: String): Boolean {
        return systemKey.startsWith("sim_") || systemKey.startsWith("key_")
    }

    private fun boolToDigit(value: Boolean): String = if (value) "1" else "0"

    private fun formatMillisOrEmpty(millis: Long?, fmt: SimpleDateFormat): String {
        if (millis == null || millis <= 0L) return ""
        return runCatching { fmt.format(Date(millis)) }.getOrDefault("")
    }

    private fun formatCategoryLabel(code: Int): String {
        return AppCategory.fromCode(code).name
    }

    private fun formatMessageTypeLabel(type: Int): String = when (type) {
        1 -> "PRIVATE"
        2 -> "GROUP"
        3 -> "SYSTEM"
        else -> "UNKNOWN_$type"
    }

    private fun formatFeedbackLabel(state: Int): String = when (state) {
        1 -> "ACCURATE"
        2 -> "CORRECTED"
        else -> "NONE"
    }

    internal fun computeHmacToken(
        salt: ByteArray,
        domain: String,
        rawValue: String,
        tokenPrefix: String
    ): String {
        val clean = rawValue.trim()
        if (clean.isEmpty()) return ""
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(salt, HMAC_ALGORITHM))
        val digest = mac.doFinal("$domain|$clean".toByteArray(StandardCharsets.UTF_8))
        val hex12 = buildString(12) {
            for (i in 0 until 6) {
                val v = digest[i].toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
        return "${tokenPrefix}_$hex12"
    }

    internal fun classifyMessageTrackType(e: MessageEntity): String {
        if (PrivacyRedactionDetector.isRedactedEntity(e)) return "PRIVACY_REDACTED"
        val marker = e.senderInfo.senderId.orEmpty()
        return when {
            FeedAndServiceParser.isFeedPushTrack(marker) -> "FEED_PUSH"
            SmsParser.isSmsPromoPushTrack(marker) -> "SMS_PROMO_PUSH"
            EmailParser.isEmailPackage(e.packageName) ||
                marker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
                marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX) -> "MAIL_THREAD"
            else -> "CONV"
        }
    }

    internal fun buildAnonymizedMessageCsvColumns(
        e: MessageEntity,
        appDisplayName: String,
        isRealNotification: Boolean,
        salt: ByteArray,
        fmt: SimpleDateFormat,
        timelineLogsAsc: List<CapabilitySwitchLogEntity> = emptyList()
    ): Array<String> {
        val (arrivalSegId, arrivalStage) = resolveStagePairForTimestamp(
            timelineLogsAsc = timelineLogsAsc,
            timestampMs = e.postTime,
            fallbackFromSnapshotEntity = e
        )
        val (readSegId, readStage) = if (e.interactionState.isRead) {
            resolveStagePairForTimestamp(timelineLogsAsc, e.interactionState.readAt)
        } else {
            "" to ""
        }
        val (archivedSegId, archivedStage) = if (e.interactionState.isArchived) {
            resolveStagePairForTimestamp(timelineLogsAsc, e.interactionState.archivedAt)
        } else {
            "" to ""
        }
        val isRedacted = PrivacyRedactionDetector.isRedactedEntity(e)
        val hasExtractedCode = !e.aiMetadata.extractedCode.isNullOrBlank()
        val titleChars = if (isRedacted) 0 else e.title.trim().length
        val contentChars = if (isRedacted) 0 else e.content.trim().length
        val summaryChars = e.aiMetadata.aiSummary?.trim()?.length ?: 0

        val sessionToken = computeHmacToken(
            salt = salt,
            domain = "SESSION",
            rawValue = e.sessionId,
            tokenPrefix = "SES"
        )
        val groupToken = e.senderInfo.groupName
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { g ->
                computeHmacToken(
                    salt = salt,
                    domain = "GROUP",
                    rawValue = "${e.packageName.lowercase(Locale.ROOT)}::${g.lowercase(Locale.ROOT)}",
                    tokenPrefix = "GRP"
                )
            }
            .orEmpty()
        val senderToken = e.senderInfo.senderName
            .trim()
            .takeIf { it.isNotEmpty() }
            ?.let { s ->
                computeHmacToken(
                    salt = salt,
                    domain = "SENDER",
                    rawValue = "${e.packageName.lowercase(Locale.ROOT)}::${s.lowercase(Locale.ROOT)}",
                    tokenPrefix = "SND"
                )
            }
            .orEmpty()

        return arrayOf(
            e.id.toString(),
            if (isRealNotification) "1" else "0",
            formatMillisOrEmpty(e.postTime, fmt),
            e.postTime.toString(),
            arrivalSegId,
            arrivalStage,
            e.packageName,
            appDisplayName,
            e.appCategory.toString(),
            formatCategoryLabel(e.appCategory),
            e.senderInfo.messageType.toString(),
            formatMessageTypeLabel(e.senderInfo.messageType),
            classifyMessageTrackType(e),
            sessionToken,
            groupToken,
            senderToken,
            boolToDigit(e.senderInfo.isMentioned),
            e.attachmentType.toString(),
            boolToDigit(hasExtractedCode),
            boolToDigit(isRedacted),
            titleChars.toString(),
            contentChars.toString(),
            summaryChars.toString(),
            e.aiMetadata.aiProcessStatus.toString(),
            e.aiMetadata.urgencyScore?.toString().orEmpty(),
            e.aiMetadata.aiScore?.toString().orEmpty(),
            e.aiMetadata.spamConfidence?.let { String.format(Locale.US, "%.3f", it) }.orEmpty(),
            e.aiMetadata.ruleScore?.toString().orEmpty(),
            e.aiMetadata.poissonScore?.toString().orEmpty(),
            boolToDigit(e.aiMetadata.aiInitialIsAuth),
            boolToDigit(e.aiMetadata.isTimeSensitive),
            e.aiMetadata.expireAt?.toString().orEmpty(),
            boolToDigit(e.aiMetadata.isExpiredDemoted),
            boolToDigit(e.interactionState.isBaselineSnapshot),
            e.interactionState.thresholdSnapshot.toString(),
            boolToDigit(e.interactionState.isRead),
            formatMillisOrEmpty(e.interactionState.readAt, fmt),
            e.interactionState.readAt?.toString().orEmpty(),
            readSegId,
            readStage,
            e.interactionState.viewDurationMs.toString(),
            boolToDigit(e.interactionState.isArchived),
            formatMillisOrEmpty(e.interactionState.archivedAt, fmt),
            e.interactionState.archivedAt?.toString().orEmpty(),
            archivedSegId,
            archivedStage,
            e.interactionState.archiveMethod.toString(),
            ArchiveMethodCode.toLabel(e.interactionState.archiveMethod),
            boolToDigit(e.interactionState.isStarred),
            boolToDigit(e.interactionState.isUserPromoted),
            e.feedbackRecord.userFeedbackState.toString(),
            formatFeedbackLabel(e.feedbackRecord.userFeedbackState),
            e.feedbackRecord.userTargetTier?.toString().orEmpty(),
            formatMillisOrEmpty(e.feedbackRecord.feedbackAt, fmt),
            e.feedbackRecord.feedbackAt?.toString().orEmpty()
        )
    }

    internal fun buildAnonymizedRuleCsvColumns(
        r: InterceptRuleEntity,
        salt: ByteArray,
        fmt: SimpleDateFormat
    ): Array<String> {
        val actionLabel = when (r.actionType) {
            1 -> "WHITELIST"
            2 -> "BLACKLIST"
            else -> "UNKNOWN_${r.actionType}"
        }
        val targetLabel = when (r.targetType) {
            1 -> "SESSION_SOURCE"
            2 -> "KEYWORD"
            3 -> "APP_PACKAGE"
            4 -> "FOCUS_TOPIC"
            else -> "UNKNOWN_${r.targetType}"
        }
        val isPushBucket = RuleRepository.isFeedPushBucketTitle(r.matchValue)
        val matchToken = if (r.targetType == RuleTargetType.APP_PACKAGE.code) {
            r.matchValue.trim()
        } else {
            computeHmacToken(
                salt = salt,
                domain = "RULE_${r.targetType}",
                rawValue = "${r.scopePackageName?.lowercase(Locale.ROOT).orEmpty()}::${r.matchValue.trim().lowercase(Locale.ROOT)}",
                tokenPrefix = "RUL"
            )
        }

        return arrayOf(
            r.id.toString(),
            formatMillisOrEmpty(r.createdAt, fmt),
            r.createdAt.toString(),
            boolToDigit(r.isEnabled),
            r.actionType.toString(),
            actionLabel,
            r.targetType.toString(),
            targetLabel,
            matchToken,
            boolToDigit(isPushBucket),
            r.scopePackageName.orEmpty()
        )
    }

    internal val ANONYMIZED_MESSAGES_CSV_HEADER_LIST = listOf(
        "id",
        "isRealNotification",
        "postTimeLocal",
        "postTime",
        "arrivalSegmentId",
        "arrivalStage",
        "packageName",
        "appDisplayName",
        "appCategory",
        "appCategoryLabel",
        "messageType",
        "messageTypeLabel",
        "trackType",
        "sessionToken",
        "groupToken",
        "senderToken",
        "isMentioned",
        "attachmentType",
        "hasExtractedCode",
        "isPrivacyRedacted",
        "titleCharCount",
        "contentCharCount",
        "summaryCharCount",
        "aiProcessStatus",
        "urgencyScore",
        "aiScore",
        "spamConfidence",
        "ruleScore",
        "poissonScore",
        "aiInitialIsAuth",
        "isTimeSensitive",
        "expireAt",
        "isExpiredDemoted",
        "isBaselineSnapshot",
        "thresholdSnapshot",
        "isRead",
        "readAtLocal",
        "readAt",
        "readSegmentId",
        "readStage",
        "viewDurationMs",
        "isArchived",
        "archivedAtLocal",
        "archivedAt",
        "archivedSegmentId",
        "archivedStage",
        "archiveMethod",
        "archiveMethodLabel",
        "isStarred",
        "isUserPromoted",
        "userFeedbackState",
        "userFeedbackLabel",
        "userTargetTier",
        "feedbackAtLocal",
        "feedbackAt"
    )
    private val ANONYMIZED_MESSAGES_CSV_HEADER = ANONYMIZED_MESSAGES_CSV_HEADER_LIST.joinToString(",")

    internal val ANONYMIZED_RULES_CSV_HEADER_LIST = listOf(
        "id",
        "createdAtLocal",
        "createdAt",
        "isEnabled",
        "actionType",
        "actionLabel",
        "targetType",
        "targetLabel",
        "matchToken",
        "isPushBucketRule",
        "scopePackageName"
    )
    private val ANONYMIZED_RULES_CSV_HEADER = ANONYMIZED_RULES_CSV_HEADER_LIST.joinToString(",")

    internal val CAPABILITY_TIMELINE_CSV_HEADER_LIST = listOf(
        "segmentId",
        "startTimeLocal",
        "startTimeMs",
        "endTimeLocal",
        "endTimeMs",
        "durationSeconds",
        "isOngoing",
        "usageTrackingEnabled",
        "messageListeningEnabled",
        "aiEngineEnabled",
        "mappedStage",
        "triggerSource"
    )
    private val CAPABILITY_TIMELINE_CSV_HEADER = CAPABILITY_TIMELINE_CSV_HEADER_LIST.joinToString(",")

    private val MESSAGES_CSV_HEADER = listOf(
        "id",
        "isRealNotification",
        "postTimeLocal",
        "postTime",
        "arrivalSegmentId",
        "arrivalStage",
        "packageName",
        "appDisplayName",
        "appCategory",
        "appCategoryLabel",
        "messageType",
        "messageTypeLabel",
        "sessionId",
        "dedupKey",
        "systemKey",
        "groupName",
        "senderName",
        "senderId",
        "isMentioned",
        "attachmentType",
        "extractedCode",
        "title",
        "content",
        "aiProcessStatus",
        "urgencyScore",
        "aiScore",
        "spamConfidence",
        "ruleScore",
        "poissonScore",
        "aiInitialIsAuth",
        "isTimeSensitive",
        "expireAt",
        "isExpiredDemoted",
        "aiSummary",
        "smartRepliesRaw",
        "isBaselineSnapshot",
        "thresholdSnapshot",
        "isRead",
        "readAtLocal",
        "readAt",
        "readSegmentId",
        "readStage",
        "viewDurationMs",
        "isArchived",
        "archivedAtLocal",
        "archivedAt",
        "archivedSegmentId",
        "archivedStage",
        "archiveMethod",
        "archiveMethodLabel",
        "isStarred",
        "isUserPromoted",
        "isReplied",
        "repliedAtLocal",
        "repliedAt",
        "userFeedbackState",
        "userFeedbackLabel",
        "userTargetTier",
        "feedbackAtLocal",
        "feedbackAt"
    ).joinToString(",")

    private data class EventStreamSummary(
        val totalEvents: Int,
        val earliestTimestampMs: Long?,
        val latestTimestampMs: Long?
    )

    private suspend fun streamExperimentEventsJsonl(
        writer: BufferedWriter,
        experimentEventDao: ExperimentEventDao,
        fullTimeFmt: SimpleDateFormat,
        timelineLogsAsc: List<CapabilitySwitchLogEntity>,
        observedPackagesOut: MutableSet<String>
    ): EventStreamSummary {
        var totalEvents = 0
        var earliestTs: Long? = null
        var latestTs: Long? = null
        var lastEventId = 0L
        val lineBuilder = StringBuilder(256)

        while (true) {
            val page = experimentEventDao.getEventsPageByIdAsc(
                afterId = lastEventId,
                limit = EXPERIMENT_EVENT_PAGE_SIZE
            )
            if (page.isEmpty()) break

            for (ev in page) {
                lastEventId = ev.id
                totalEvents++
                if (ev.timestampMs > 0L) {
                    earliestTs = earliestTs?.let { minOf(it, ev.timestampMs) } ?: ev.timestampMs
                    latestTs = latestTs?.let { maxOf(it, ev.timestampMs) } ?: ev.timestampMs
                }
                ev.packageName?.trim()?.takeIf { it.isNotEmpty() }?.let { observedPackagesOut.add(it) }

                val (segId, timelineStage) = resolveStagePairForTimestamp(timelineLogsAsc, ev.timestampMs)
                val effectiveStage = when {
                    ev.stageSnapshot == "PRE_INSTALL" -> "PRE_INSTALL"
                    timelineStage.isNotEmpty() -> timelineStage
                    else -> ev.stageSnapshot
                }

                lineBuilder.setLength(0)
                lineBuilder.append("{\"id\":").append(ev.id)
                lineBuilder.append(",\"timestampMs\":").append(ev.timestampMs)
                lineBuilder.append(",\"timeLocal\":\"")
                    .append(CompactJsonBuilder.escapeJson(formatMillisOrEmpty(ev.timestampMs, fullTimeFmt)))
                    .append('"')
                lineBuilder.append(",\"elapsedRealtimeMs\":").append(ev.elapsedRealtimeMs)
                if (segId.isNotEmpty()) {
                    lineBuilder.append(",\"segmentId\":").append(segId)
                }
                lineBuilder.append(",\"stage\":\"")
                    .append(CompactJsonBuilder.escapeJson(effectiveStage))
                    .append('"')
                lineBuilder.append(",\"stageSnapshot\":\"")
                    .append(CompactJsonBuilder.escapeJson(ev.stageSnapshot))
                    .append('"')
                lineBuilder.append(",\"flagsMask\":").append(ev.flagsMask)
                lineBuilder.append(",\"eventType\":\"")
                    .append(CompactJsonBuilder.escapeJson(ev.eventType))
                    .append('"')
                if (!ev.packageName.isNullOrBlank()) {
                    lineBuilder.append(",\"packageName\":\"")
                        .append(CompactJsonBuilder.escapeJson(ev.packageName))
                        .append('"')
                }
                if (!ev.sessionToken.isNullOrBlank()) {
                    lineBuilder.append(",\"sessionToken\":\"")
                        .append(CompactJsonBuilder.escapeJson(ev.sessionToken))
                        .append('"')
                }
                val payloadText = ev.payloadJson.trim().ifEmpty { "{}" }
                lineBuilder.append(",\"payload\":").append(payloadText)
                lineBuilder.append("}\n")
                writer.write(lineBuilder.toString())
            }
        }

        return EventStreamSummary(
            totalEvents = totalEvents,
            earliestTimestampMs = earliestTs,
            latestTimestampMs = latestTs
        )
    }

    private fun writeAppCatalogCsv(
        writer: BufferedWriter,
        app: InboxZeroApplication,
        observedPackages: Set<String>
    ): Int {
        writer.write("\uFEFF")
        writer.write(APP_CATALOG_CSV_HEADER)
        writer.write("\r\n")
        val catalogEntries = UsageStatsCollector.collectAppCatalogEntries(
            context = app,
            observedPackages = observedPackages
        )
        for (entry in catalogEntries) {
            val inferredCat = AppCategory.fromPackageName(entry.packageName)
            val cols = arrayOf(
                entry.packageName,
                entry.appDisplayName,
                inferredCat.code.toString(),
                formatCategoryLabel(inferredCat.code),
                entry.osCategoryCode.toString(),
                entry.osCategoryLabel,
                boolToDigit(entry.isSystemApp),
                boolToDigit(entry.isUpdatedSystemApp),
                boolToDigit(entry.isLauncher),
                boolToDigit(entry.isIme)
            )
            writeCsvColumns(writer, cols)
        }
        return catalogEntries.size
    }

    private val APP_CATALOG_CSV_HEADER = listOf(
        "packageName",
        "appDisplayName",
        "inferredInboxCategory",
        "inferredInboxCategoryLabel",
        "osCategoryCode",
        "osCategoryLabel",
        "isSystemApp",
        "isUpdatedSystemApp",
        "isLauncher",
        "isIme"
    ).joinToString(",")

    private val RULES_CSV_HEADER = listOf(
        "id",
        "createdAtLocal",
        "createdAt",
        "isEnabled",
        "actionType",
        "actionLabel",
        "targetType",
        "targetLabel",
        "matchValue",
        "normalizedMatchKey",
        "displayLabel",
        "scopePackageName"
    ).joinToString(",")
}
