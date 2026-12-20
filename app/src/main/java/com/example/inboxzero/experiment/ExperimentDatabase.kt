package com.example.inboxzero.experiment

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import android.content.Context

/**
 * 工业级单表只追加实验黑匣子事件实体 (`experiment_events`)
 *
 * 架构准则：
 * 1. 瘦客户端单表事件流（Single Append-Only Event Log）：所有实验动作（阶段切换、系统通知到达/状态栏移除、看板进出批次、
 *    卡片双态停留与跳转锚点、`UsageStats` 全机 `Package + Activity` 生命周期、日汇总与存活心跳）统一以原子事件落入本表；
 * 2. 物理分库零业务污染：独立存储于 `inboxzero_experiment.db`，与产品业务库 `inboxzero_db` 彻底解耦，增改任何 `payloadJson`
 *    键值对均无需改动表结构或执行数据库迁移；
 * 3. 出厂自带阶段快照与双时钟：每行在发生瞬间自动盖上 [stageSnapshot]（`STAGE_A / STAGE_B / STAGE_C / CUSTOM`）、[flagsMask]、
 *    自然墙钟 [timestampMs] 与硬件单调时钟 [elapsedRealtimeMs]；
 * 4. 零明文隐私：本表永不写入任何通知标题、聊天正文、AI 摘要、人名或验证码明文数字。
 */
@Entity(
    tableName = "experiment_events",
    indices = [
        Index(value = ["timestampMs"]),
        Index(value = ["eventType", "timestampMs"]),
        Index(value = ["dedupKey"], unique = true)
    ]
)
data class ExperimentEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val timestampMs: Long,
    val elapsedRealtimeMs: Long,
    val stageSnapshot: String,
    val flagsMask: Int,
    val eventType: String,
    val packageName: String? = null,
    val sessionToken: String? = null,
    val dedupKey: String? = null,
    val payloadJson: String = "{}"
)

object ExperimentEventType {
    const val STAGE_SWITCH = "STAGE_SWITCH"
    const val NOTIF_POSTED = "NOTIF_POSTED"
    const val NOTIF_REMOVED = "NOTIF_REMOVED"
    const val INBOX_VISIT_OPEN = "INBOX_VISIT_OPEN"
    const val INBOX_VISIT_CLOSE = "INBOX_VISIT_CLOSE"
    const val CARD_DWELL = "CARD_DWELL"
    const val CARD_ACTION = "CARD_ACTION"
    const val USAGE_EVENT = "USAGE_EVENT"
    const val DAILY_USAGE_STAT = "DAILY_USAGE_STAT"
    const val COLLECTOR_HEALTH = "COLLECTOR_HEALTH"
}

/**
 * 系统状态栏通知移除原因归一化编码（兼容 Android `NotificationListenerService.REASON_*` 并隔离本应用模式 C 自动消除）
 */
object OsRemoveReasonCode {
    const val REASON_CLICK = 1                   // 用户直接在原生下拉通知栏/锁屏点击打开（旁路点击）
    const val REASON_CANCEL = 2                  // 用户在原生通知栏手动单条划掉
    const val REASON_CANCEL_ALL = 3              // 用户在原生通知栏点击“全部清除”
    const val REASON_APP_CANCEL = 8              // 源应用（如微信内打开聊天框已读）主动撤消该通知
    const val REASON_APP_CANCEL_ALL = 9          // 源应用批量撤消全部通知
    const val REASON_LISTENER_CANCEL_OS = 10     // NotificationListenerService 调用 cancelNotification 的系统原始码
    const val INBOXZERO_AUTO_SUPPRESSED = 100    // 本应用在阶段 C 自动折叠后静默清除状态栏低优杂音（防自激专属码）

    fun resolveEffectiveReason(rawOsReason: Int, wasMarkedAutoSuppressed: Boolean): Int {
        return if (wasMarkedAutoSuppressed || rawOsReason == REASON_LISTENER_CANCEL_OS) {
            INBOXZERO_AUTO_SUPPRESSED
        } else {
            rawOsReason
        }
    }

    fun toLabel(code: Int): String = when (code) {
        REASON_CLICK -> "SHADE_CLICK"
        REASON_CANCEL -> "USER_SWIPE_CANCEL"
        REASON_CANCEL_ALL -> "USER_CANCEL_ALL"
        4 -> "ERROR"
        5 -> "PACKAGE_CHANGED"
        6 -> "USER_STOPPED"
        7 -> "PACKAGE_BANNED"
        REASON_APP_CANCEL -> "SOURCE_APP_CANCEL"
        REASON_APP_CANCEL_ALL -> "SOURCE_APP_CANCEL_ALL"
        REASON_LISTENER_CANCEL_OS -> "LISTENER_CANCEL"
        11 -> "LISTENER_CANCEL_ALL"
        12 -> "GROUP_SUMMARY_CANCELED"
        13 -> "GROUP_OPTIMIZATION"
        17 -> "CHANNEL_BANNED"
        18 -> "SNOOZED"
        19 -> "TIMEOUT"
        INBOXZERO_AUTO_SUPPRESSED -> "INBOXZERO_AUTO_SUPPRESSED"
        else -> "OS_REASON_$code"
    }
}

/**
 * 纯 Kotlin 零依赖轻量 JSON 构造器（兼容 JVM 单元测试，无需依赖 Android `org.json` 桩类）
 */
internal class CompactJsonBuilder {
    private val parts = ArrayList<String>(12)

    fun putString(key: String, value: String?): CompactJsonBuilder {
        if (value != null) {
            parts.add("\"${escapeJson(key)}\":\"${escapeJson(value)}\"")
        }
        return this
    }

    fun putLong(key: String, value: Long?): CompactJsonBuilder {
        if (value != null) {
            parts.add("\"${escapeJson(key)}\":$value")
        }
        return this
    }

    fun putInt(key: String, value: Int?): CompactJsonBuilder {
        if (value != null) {
            parts.add("\"${escapeJson(key)}\":$value")
        }
        return this
    }

    fun putBoolAsDigit(key: String, value: Boolean?): CompactJsonBuilder {
        if (value != null) {
            parts.add("\"${escapeJson(key)}\":${if (value) 1 else 0}")
        }
        return this
    }

    fun build(): String = parts.joinToString(separator = ",", prefix = "{", postfix = "}")

    companion object {
        fun escapeJson(raw: String): String = buildString(raw.length + 4) {
            for (ch in raw) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append(' ') else append(ch)
                }
            }
        }
    }
}

data class EventTypeCountTuple(
    val eventType: String,
    val cnt: Int
)

@Dao
interface ExperimentEventDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvent(event: ExperimentEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEventsIgnoreDuplicates(events: List<ExperimentEventEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEventsReplaceByDedupKey(events: List<ExperimentEventEntity>): List<Long>

    @Query("SELECT * FROM experiment_events WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getEventsPageByIdAsc(afterId: Long, limit: Int = 400): List<ExperimentEventEntity>

    @Query("SELECT COUNT(*) FROM experiment_events")
    suspend fun getTotalEventCount(): Int

    @Query("SELECT eventType, COUNT(*) AS cnt FROM experiment_events GROUP BY eventType")
    suspend fun getEventCountsByType(): List<EventTypeCountTuple>

    @Query("SELECT DISTINCT packageName FROM experiment_events WHERE packageName IS NOT NULL AND packageName != ''")
    suspend fun getDistinctPackagesInEvents(): List<String>

    @Query(
        """
        SELECT * FROM experiment_events
        WHERE timestampMs >= :sinceMillis
          AND eventType IN ('USAGE_EVENT', 'INBOX_VISIT_CLOSE', 'CARD_ACTION', 'NOTIF_REMOVED')
        ORDER BY timestampMs ASC, id ASC
        """
    )
    fun observeAnalyticsEventsSince(sinceMillis: Long): kotlinx.coroutines.flow.Flow<List<ExperimentEventEntity>>

    @Query("DELETE FROM experiment_events")
    suspend fun clearAllExperimentEvents()
}

@Database(
    entities = [ExperimentEventEntity::class],
    version = 1,
    exportSchema = false
)
abstract class ExperimentDatabase : RoomDatabase() {

    abstract fun experimentEventDao(): ExperimentEventDao

    companion object {
        const val DB_NAME = "inboxzero_experiment.db"

        @Volatile
        private var INSTANCE: ExperimentDatabase? = null

        fun getDatabase(context: Context): ExperimentDatabase {
            val appContext = context.applicationContext
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    appContext,
                    ExperimentDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
