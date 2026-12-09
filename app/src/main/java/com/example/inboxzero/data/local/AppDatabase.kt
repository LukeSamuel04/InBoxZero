package com.example.inboxzero.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.inboxzero.data.local.messages.MessageDao
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.rawlogs.NotificationRawLogEntity
import com.example.inboxzero.data.local.rawlogs.RawLogDao
import com.example.inboxzero.data.local.rules.InterceptRuleEntity
import com.example.inboxzero.data.local.rules.RuleDao

@Database(
    entities = [
        MessageEntity::class,
        NotificationRawLogEntity::class,
        InterceptRuleEntity::class
    ],
    version = 9, // v9：会话聚合主键统一升级为去拓扑化 conv/push/sc/mail 四轨契约（自动愈合并合存量裂卡）
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao

    abstract fun rawLogDao(): RawLogDao

    abstract fun ruleDao(): RuleDao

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

        fun getDatabase(context: Context): AppDatabase {
            val appContext = context.applicationContext
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    "inboxzero_db"
                )
                    .addMigrations(MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()

                INSTANCE = instance
                instance
            }
        }
    }
}
