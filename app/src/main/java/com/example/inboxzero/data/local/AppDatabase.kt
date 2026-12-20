package com.example.inboxzero.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.messages.MessageDao
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.local.rawlogs.RawLogDao
import com.example.inboxzero.data.local.rules.InterceptRuleEntity
import com.example.inboxzero.data.local.rules.RuleDao
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogDao
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogEntity
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.RuleRepository
import java.util.Locale

@Database(
    entities = [
        MessageEntity::class,
        NotificationRawLogEntity::class,
        InterceptRuleEntity::class,
        CapabilitySwitchLogEntity::class
    ],
    version = 13, // v13：冷表 notification_raw_logs 升级为独立自增主键 rawLogId（支持收件箱休眠期全量独立抓包与 30 天留存）
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao

    abstract fun rawLogDao(): RawLogDao

    abstract fun ruleDao(): RuleDao

    abstract fun capabilitySwitchLogDao(): CapabilitySwitchLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `intercept_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `actionType` INTEGER NOT NULL,
                        `targetType` INTEGER NOT NULL,
                        `matchValue` TEXT NOT NULL,
                        `normalizedMatchKey` TEXT NOT NULL,
                        `displayLabel` TEXT NOT NULL,
                        `scopePackageName` TEXT,
                        `isEnabled` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_intercept_rules_targetType_normalizedMatchKey` ON `intercept_rules` (`targetType`, `normalizedMatchKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_intercept_rules_actionType_isEnabled` ON `intercept_rules` (`actionType`, `isEnabled`)"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `spamConfidence` REAL")
            }
        }

        /**
         * v8 -> v9 存量数据库无损自愈迁移：
         * 1. 修正钉钉 `dt_ding` 回执与离线泛化标题下的 `[DING确认]` / `发来DING消息` 统一归入 `钉钉 · DING提醒`；
         * 2. 自愈存量无冒号群事件（`在群组里发了` / `在群聊中@了你`）为群聊拓扑 (`messageType = 2`)，以及企微/微信内置公告通道为单向拓扑 (`messageType = 3`)；
         * 3. 通用化自愈 v1.2 早期入库的未归一端口短信（按标准前缀 `【签名】` 自动提取机构名并剥除伪签名）及锁屏隐私遮罩短信；
         * 4. 修正单向服务轨品牌尾缀切片（如 ` · 网`）与电量提醒动态标题；
         * 5. 将资讯与促销折叠轨统一升级至 `<pkg>|push|<桶名>`，并将所有旧版 `|group|<X>` / `|direct|<X>` 原地统一改写为 `<pkg>|conv|<X>`。
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1a. 钉钉前台 dt_ding "接收人已读" 回执纠偏
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `messageType` = 3,
                        `groupName` = NULL,
                        `title` = '钉钉 · DING提醒',
                        `senderName` = '钉钉 · DING提醒',
                        `senderId` = 'DT_SYSTEM_CHANNEL',
                        `content` = CASE
                            WHEN `content` LIKE '【接收人已读】%' THEN `content`
                            ELSE '【接收人已读】' || `content`
                        END,
                        `sessionId` = `packageName` || '|conv|钉钉 · DING提醒'
                    WHERE `packageName` = 'com.alibaba.android.rimet'
                      AND `title` = '接收人已读'
                    """.trimIndent()
                )
                // 1b. 钉钉离线泛化标题下的 DING 消息与 DING 确认回执统一并入 "钉钉 · DING提醒"
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `messageType` = 3,
                        `groupName` = NULL,
                        `title` = '钉钉 · DING提醒',
                        `senderName` = '钉钉 · DING提醒',
                        `senderId` = 'DT_SYSTEM_CHANNEL',
                        `sessionId` = `packageName` || '|conv|钉钉 · DING提醒'
                    WHERE `packageName` = 'com.alibaba.android.rimet'
                      AND `title` IN ('钉钉', '钉钉系统通知')
                      AND (`content` LIKE '[DING确认]%' OR `content` LIKE '[DING]%' OR `content` LIKE '%发来DING消息%')
                    """.trimIndent()
                )
                // 2a. 钉钉 / 微信 / QQ 存量无冒号群动作句式拓扑自愈 (messageType: 1 -> 2)
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `messageType` = 2,
                        `groupName` = COALESCE(`groupName`, `title`),
                        `senderId` = CASE
                            WHEN `packageName` = 'com.alibaba.android.rimet' THEN 'DT_GROUP_CONFIRMED'
                            ELSE `senderId`
                        END
                    WHERE `messageType` = 1
                      AND (
                          (`packageName` = 'com.alibaba.android.rimet' AND (`content` LIKE '%在群组里发了%' OR `content` LIKE '[钉钉文档]%'))
                          OR (`packageName` IN ('com.tencent.mm', 'com.tencent.wechat', 'com.tencent.mobileqq') AND `content` LIKE '%在群聊中@了你%')
                      )
                    """.trimIndent()
                )
                // 2b. 微信内置企业微信插件与企业微信内置单向频道拓扑纠偏 (messageType: 1 -> 3)
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `messageType` = 3,
                        `groupName` = NULL
                    WHERE `messageType` = 1
                      AND (
                          (`packageName` IN ('com.tencent.mm', 'com.tencent.wechat') AND (`title` = '新闻公告' OR `content` LIKE '%请在企业微信中查看%'))
                          OR (`packageName` LIKE '%wework%' AND (`title` IN ('通勤提醒', '新闻公告', '企业公告', '考勤打卡') OR `content` LIKE '[行业资讯]%'))
                      )
                    """.trimIndent()
                )
                // 3a. 早期 v1.2 遗留系统短信隐私遮罩行归一 ("信息" -> "短信 · 隐私保护通知")
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `messageType` = 3,
                        `groupName` = NULL,
                        `appCategory` = 3,
                        `senderName` = '短信 · 隐私保护通知',
                        `senderId` = 'PRIVACY_BLIND_BOX',
                        `sessionId` = `packageName` || '|conv|短信 · 隐私保护通知'
                    WHERE (`packageName` LIKE '%.mms' OR `packageName` LIKE '%messaging%')
                      AND `title` IN ('信息', '短信', 'Messages')
                      AND (`content` LIKE '%敏感数据已隐藏%' OR `content` LIKE '%隐藏敏感通知内容%')
                    """.trimIndent()
                )
                // 3b. 早期 v1.2 遗留未解析【机构签名】端口短信通用归一（严守伪签名熔断护栏，零硬编码）
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `messageType` = 3,
                        `groupName` = NULL,
                        `senderName` = CASE
                            WHEN (
                                ((`content` LIKE '%拒收请回复%' OR `content` LIKE '%退订%') AND `content` NOT LIKE '%账单已送达%')
                                OR `content` LIKE '%开奖号码%'
                                OR (`content` LIKE '%销售点%' AND `content` LIKE '%单注奖金%')
                            ) THEN SUBSTR(`content`, 2, INSTR(`content`, '】') - 2) || '的推送短信'
                            ELSE SUBSTR(`content`, 2, INSTR(`content`, '】') - 2)
                        END,
                        `senderId` = CASE
                            WHEN (
                                ((`content` LIKE '%拒收请回复%' OR `content` LIKE '%退订%') AND `content` NOT LIKE '%账单已送达%')
                                OR `content` LIKE '%开奖号码%'
                                OR (`content` LIKE '%销售点%' AND `content` LIKE '%单注奖金%')
                            ) THEN 'SMS_PROMO_PUSH_TRACK'
                            ELSE 'SMS_SERVICE_TRACK'
                        END,
                        `appCategory` = CASE
                            WHEN (
                                ((`content` LIKE '%拒收请回复%' OR `content` LIKE '%退订%') AND `content` NOT LIKE '%账单已送达%')
                                OR `content` LIKE '%开奖号码%'
                                OR (`content` LIKE '%销售点%' AND `content` LIKE '%单注奖金%')
                            ) THEN 4
                            ELSE 3
                        END,
                        `content` = LTRIM(SUBSTR(`content`, INSTR(`content`, '】') + 1))
                    WHERE (`packageName` LIKE '%.mms' OR `packageName` LIKE '%messaging%')
                      AND `messageType` = 1
                      AND INSTR(`content`, '【') = 1
                      AND INSTR(`content`, '】') BETWEEN 3 AND 16
                      AND SUBSTR(`content`, 2, INSTR(`content`, '】') - 2) NOT LIKE '%提醒'
                      AND SUBSTR(`content`, 2, INSTR(`content`, '】') - 2) NOT LIKE '%通知'
                      AND SUBSTR(`content`, 2, INSTR(`content`, '】') - 2) NOT LIKE '%提示'
                      AND SUBSTR(`content`, 2, INSTR(`content`, '】') - 2) NOT LIKE '%福利'
                      AND SUBSTR(`content`, 2, INSTR(`content`, '】') - 2) NOT LIKE '%特惠'
                      AND SUBSTR(`content`, 2, INSTR(`content`, '】') - 2) NOT LIKE '%专享'
                      AND SUBSTR(`content`, 2, INSTR(`content`, '】') - 2) NOT LIKE '%活动'
                    """.trimIndent()
                )
                // 3c. v1.3 存量短信补充纠偏：月度账单送达豁免回服务轨、销售点一等奖播报统一进推送短信轨
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `senderName` = SUBSTR(`senderName`, 1, LENGTH(`senderName`) - 5),
                        `senderId` = 'SMS_SERVICE_TRACK',
                        `appCategory` = 3,
                        `sessionId` = `packageName` || '|conv|' || SUBSTR(`senderName`, 1, LENGTH(`senderName`) - 5)
                    WHERE (`packageName` LIKE '%.mms' OR `packageName` LIKE '%messaging%')
                      AND `senderName` LIKE '%的推送短信'
                      AND `content` LIKE '%账单已送达%'
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `senderName` = `senderName` || '的推送短信',
                        `senderId` = 'SMS_PROMO_PUSH_TRACK',
                        `appCategory` = 4,
                        `sessionId` = `packageName` || '|push|' || `senderName` || '的推送短信'
                    WHERE (`packageName` LIKE '%.mms' OR `packageName` LIKE '%messaging%')
                      AND `senderId` = 'SMS_SERVICE_TRACK'
                      AND `senderName` NOT LIKE '%的推送短信'
                      AND `content` LIKE '%销售点%'
                      AND `content` LIKE '%单注奖金%'
                    """.trimIndent()
                )
                // 4. 单向服务轨品牌尾缀 " · 网" 与电量提醒动态标题自愈
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `senderName` = SUBSTR(`senderName`, 1, LENGTH(`senderName`) - 4),
                        `sessionId` = `packageName` || '|conv|' || SUBSTR(`senderName`, 1, LENGTH(`senderName`) - 4)
                    WHERE `messageType` = 3
                      AND `senderName` LIKE '% · 网'
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `senderName` = REPLACE(REPLACE(`senderName`, ' · 电量很低', ' · 电量提醒'), ' · 电量低', ' · 电量提醒'),
                        `sessionId` = `packageName` || '|conv|' || REPLACE(REPLACE(`senderName`, ' · 电量很低', ' · 电量提醒'), ' · 电量低', ' · 电量提醒')
                    WHERE `messageType` = 3
                      AND (`senderName` LIKE '% · 电量低' OR `senderName` LIKE '% · 电量很低')
                    """.trimIndent()
                )
                // 5. 推送折叠轨与去拓扑化 conv 主键统一改写
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `sessionId` = `packageName` || '|push|' || TRIM(`senderName`)
                    WHERE (`senderId` LIKE 'FEED_PUSH_TRACK%' OR `senderId` LIKE 'SMS_PROMO_PUSH%')
                      AND `sessionId` NOT LIKE '%|mail|%'
                    """.trimIndent()
                )
                // 5b. 已由 3b 升级为 SMS_SERVICE_TRACK 的旧端口号码会话主键同步对齐至规范品牌名
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `sessionId` = `packageName` || '|conv|' || TRIM(`senderName`)
                    WHERE (`packageName` LIKE '%.mms' OR `packageName` LIKE '%messaging%')
                      AND `senderId` = 'SMS_SERVICE_TRACK'
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE `messages`
                    SET `sessionId` = CASE
                        WHEN `sessionId` LIKE (`packageName` || '|group|%')
                            THEN `packageName` || '|conv|' || SUBSTR(`sessionId`, LENGTH(`packageName`) + 8)
                        WHEN `sessionId` LIKE (`packageName` || '|direct|%')
                            THEN `packageName` || '|conv|' || SUBSTR(`sessionId`, LENGTH(`packageName`) + 9)
                        ELSE `sessionId`
                    END
                    WHERE (`sessionId` LIKE '%|group|%' OR `sessionId` LIKE '%|direct|%')
                      AND `sessionId` NOT LIKE '%|mail|%'
                      AND `sessionId` NOT LIKE '%|push|%'
                    """.trimIndent()
                )
            }
        }

        /**
         * v9 -> v10 黑名单作用域包名隔离与旧版单篇资讯标题规则自愈迁移：
         * 1. 为所有带 `scopePackageName` 的 `SESSION_SOURCE` 规则升级包名作用域唯一键 (`<pkg>::<key>`)，彻底杜绝同名频道（如微信“服务通知”与建行“服务通知”）跨 App 串扰；
         * 2. 将早期 v1.2 按单篇资讯/营销标题保存的失效 `SESSION_SOURCE` 黑名单自动收敛并去重为 `<App>的推送通知` 规则；
         * 3. 将收敛后的应用推送黑名单即时应用至存量推送桶消息（稳定压降至 10 分折叠，消除单篇命中导致的 10/30 分反复横跳）。
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val knownSessionNamesByPkg = HashMap<String, MutableSet<String>>()
                val latestPushBucketByPkg = HashMap<String, String>()
                db.query(
                    """
                    SELECT `packageName`, `senderName`, `groupName`, `senderId`
                    FROM `messages`
                    ORDER BY `postTime` ASC, `id` ASC
                    """.trimIndent()
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val pkgLower = cursor.getString(0)?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        if (pkgLower.isEmpty()) continue
                        val senderName = cursor.getString(1)?.trim().orEmpty()
                        val groupName = cursor.getString(2)?.trim().orEmpty()
                        val senderId = cursor.getString(3)?.trim().orEmpty()

                        val nameSet = knownSessionNamesByPkg.getOrPut(pkgLower) { HashSet() }
                        if (senderName.isNotEmpty()) {
                            nameSet.add(senderName.lowercase(Locale.ROOT))
                        }
                        if (groupName.isNotEmpty()) {
                            nameSet.add(groupName.lowercase(Locale.ROOT))
                        }
                        if (senderName.isNotEmpty() &&
                            (FeedAndServiceParser.isFeedPushTrack(senderId) ||
                                RuleRepository.isFeedPushBucketTitle(senderName))
                        ) {
                            latestPushBucketByPkg[pkgLower] = senderName
                        }
                    }
                }

                data class RawRuleRow(
                    val id: Long,
                    val actionType: Int,
                    val targetType: Int,
                    val matchValue: String,
                    val displayLabel: String,
                    val scopePackageName: String?,
                    val isEnabled: Boolean,
                    val createdAt: Long
                )

                val existingRows = ArrayList<RawRuleRow>()
                db.query(
                    """
                    SELECT `id`, `actionType`, `targetType`, `matchValue`, `displayLabel`,
                           `scopePackageName`, `isEnabled`, `createdAt`
                    FROM `intercept_rules`
                    ORDER BY `id` ASC
                    """.trimIndent()
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        existingRows.add(
                            RawRuleRow(
                                id = cursor.getLong(0),
                                actionType = cursor.getInt(1),
                                targetType = cursor.getInt(2),
                                matchValue = cursor.getString(3).orEmpty(),
                                displayLabel = cursor.getString(4).orEmpty(),
                                scopePackageName = cursor.getString(5)?.trim()?.ifEmpty { null },
                                isEnabled = cursor.getInt(6) != 0,
                                createdAt = cursor.getLong(7)
                            )
                        )
                    }
                }

                if (existingRows.isEmpty()) return

                data class MigratedRuleRecord(
                    val keepId: Long,
                    val actionType: Int,
                    val targetType: Int,
                    val matchValue: String,
                    val normalizedMatchKey: String,
                    val displayLabel: String,
                    val scopePackageName: String?,
                    val isEnabled: Boolean,
                    val createdAt: Long
                )

                val mergedByCompositeKey = LinkedHashMap<String, MigratedRuleRecord>()
                val newlyMutedPushPackages = HashSet<String>()

                for (row in existingRows) {
                    val cleanMatch = row.matchValue.trim()
                    if (cleanMatch.isEmpty()) continue
                    val scopePkg = row.scopePackageName
                    val pkgLower = scopePkg?.lowercase(Locale.ROOT).orEmpty()

                    var resolvedMatchValue = cleanMatch
                    var resolvedDisplayLabel = row.displayLabel.trim().ifEmpty { cleanMatch }

                    if (row.targetType == RuleTargetType.SESSION_SOURCE.code &&
                        row.actionType == RuleActionType.BLACKLIST.code &&
                        pkgLower.isNotEmpty() &&
                        !FeedAndServiceParser.isProtectedCommunicationPackage(pkgLower) &&
                        !RuleRepository.isFeedPushBucketTitle(cleanMatch) &&
                        !cleanMatch.contains(" · ")
                    ) {
                        val fallbackAppName = FeedAndServiceParser.resolveFallbackAppDisplayName(pkgLower)
                        val knownSessionNames = knownSessionNamesByPkg[pkgLower].orEmpty()
                        val matchesKnownContainer = cleanMatch.lowercase(Locale.ROOT) in knownSessionNames ||
                            cleanMatch.equals(fallbackAppName, ignoreCase = true)

                        if (!matchesKnownContainer) {
                            val canonicalPushBucket = latestPushBucketByPkg[pkgLower]
                                ?: "${fallbackAppName}的推送通知"
                            resolvedMatchValue = canonicalPushBucket
                            resolvedDisplayLabel = canonicalPushBucket
                        }
                    }

                    val newNormalizedKey = RuleRepository.buildNormalizedRuleKey(
                        targetTypeCode = row.targetType,
                        rawMatchValue = resolvedMatchValue,
                        scopePackageName = scopePkg
                    )
                    val dedupeKey = "${row.targetType}|$newNormalizedKey"

                    val previous = mergedByCompositeKey[dedupeKey]
                    if (previous == null) {
                        mergedByCompositeKey[dedupeKey] = MigratedRuleRecord(
                            keepId = row.id,
                            actionType = row.actionType,
                            targetType = row.targetType,
                            matchValue = resolvedMatchValue,
                            normalizedMatchKey = newNormalizedKey,
                            displayLabel = resolvedDisplayLabel,
                            scopePackageName = scopePkg,
                            isEnabled = row.isEnabled,
                            createdAt = row.createdAt
                        )
                    } else {
                        mergedByCompositeKey[dedupeKey] = previous.copy(
                            actionType = row.actionType,
                            matchValue = resolvedMatchValue,
                            displayLabel = resolvedDisplayLabel,
                            isEnabled = previous.isEnabled || row.isEnabled,
                            createdAt = maxOf(previous.createdAt, row.createdAt)
                        )
                    }
                }

                db.execSQL("DELETE FROM `intercept_rules`")
                for (record in mergedByCompositeKey.values) {
                    val cv = ContentValues().apply {
                        put("id", record.keepId)
                        put("actionType", record.actionType)
                        put("targetType", record.targetType)
                        put("matchValue", record.matchValue)
                        put("normalizedMatchKey", record.normalizedMatchKey)
                        put("displayLabel", record.displayLabel)
                        if (record.scopePackageName != null) {
                            put("scopePackageName", record.scopePackageName)
                        } else {
                            putNull("scopePackageName")
                        }
                        put("isEnabled", if (record.isEnabled) 1 else 0)
                        put("createdAt", record.createdAt)
                    }
                    db.insert("intercept_rules", SQLiteDatabase.CONFLICT_REPLACE, cv)

                    if (record.isEnabled &&
                        record.targetType == RuleTargetType.SESSION_SOURCE.code &&
                        record.actionType == RuleActionType.BLACKLIST.code &&
                        !record.scopePackageName.isNullOrBlank() &&
                        RuleRepository.isFeedPushBucketTitle(record.matchValue)
                    ) {
                        newlyMutedPushPackages.add(record.scopePackageName.lowercase(Locale.ROOT))
                    }
                }

                for (mutedPkgLower in newlyMutedPushPackages) {
                    db.execSQL(
                        """
                        UPDATE `messages`
                        SET `urgencyScore` = 10,
                            `ruleScore` = 10,
                            `aiProcessStatus` = CASE
                                WHEN `aiScore` IS NOT NULL THEN `aiProcessStatus`
                                ELSE 2
                            END
                        WHERE LOWER(TRIM(`packageName`)) = ?
                          AND `senderId` LIKE 'FEED_PUSH_TRACK%'
                          AND `userFeedbackState` != 2
                          AND NOT (`isTimeSensitive` = 1 AND `isExpiredDemoted` = 0)
                        """.trimIndent(),
                        arrayOf<Any>(mutedPkgLower)
                    )
                }
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `messages` ADD COLUMN `archiveMethod` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `capability_switch_logs` (
                        `segmentId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `switchedAt` INTEGER NOT NULL,
                        `usageTrackingEnabled` INTEGER NOT NULL,
                        `messageListeningEnabled` INTEGER NOT NULL,
                        `aiEngineEnabled` INTEGER NOT NULL,
                        `triggerSource` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_capability_switch_logs_switchedAt` ON `capability_switch_logs` (`switchedAt`)"
                )
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notification_raw_logs_new` (
                        `rawLogId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `messageId` INTEGER,
                        `packageName` TEXT NOT NULL,
                        `postTime` INTEGER NOT NULL,
                        `rawDataLog` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `notification_raw_logs_new` (`messageId`, `packageName`, `postTime`, `rawDataLog`)
                    SELECT `messageId`, `packageName`, `postTime`, `rawDataLog`
                    FROM `notification_raw_logs`
                    ORDER BY `postTime` ASC, `messageId` ASC
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `notification_raw_logs`")
                db.execSQL("ALTER TABLE `notification_raw_logs_new` RENAME TO `notification_raw_logs`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notification_raw_logs_messageId` ON `notification_raw_logs` (`messageId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notification_raw_logs_postTime` ON `notification_raw_logs` (`postTime`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notification_raw_logs_packageName_postTime` ON `notification_raw_logs` (`packageName`, `postTime`)"
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            val appContext = context.applicationContext
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    "inboxzero_db"
                )
                    .addMigrations(
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13
                    )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()

                INSTANCE = instance
                instance
            }
        }
    }
}
