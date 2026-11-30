package com.example.inboxzero.core.notificationlistening.parser

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.inboxzero.BuildConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 深度系统通知结构拆包器 (Deep Recursive SBN & RemoteInput Inspector)
 *
 * 专用于真机联调阶段逆向检视各第三方应用（微信、QQ、钉钉、飞书、Gmail、Outlook、QQ邮箱、短信、政务/银行推送等）
 * 的真实系统通知报文结构：
 * 1. 完整采集外层信封元数据：`sbn.key/tag/groupKey`、`channelId`、`shortcutId`、`category`、`flags`、`tickerText`；
 * 2. 完整拆解快捷动作与内联回复句柄：`notification.actions`、`semanticAction`、`RemoteInput.resultKey`；
 * 3. 递归展开深层嵌套结构：`EXTRA_BIG_TEXT`（邮件长正文）、`EXTRA_TEXT_LINES`（多行折叠数组）、
 *    `EXTRA_MESSAGES` / `EXTRA_HISTORIC_MESSAGES`（MessagingStyle 子 Bundle 与 Person 对象）。
 */
object NotificationRawInspector {

    private const val LOG_TAG = "InboxZero_RawSniffer"
    private const val MAX_RECURSION_DEPTH = 4
    private const val MAX_SINGLE_TEXT_CHARS = 4000
    private const val LOGCAT_CHUNK_SIZE = 3000

    @Suppress("DEPRECATION")
    private val HIGHLIGHT_EXTRA_KEYS = listOf(
        Notification.EXTRA_TEMPLATE,
        Notification.EXTRA_TITLE,
        Notification.EXTRA_TITLE_BIG,
        Notification.EXTRA_CONVERSATION_TITLE,
        Notification.EXTRA_IS_GROUP_CONVERSATION,
        Notification.EXTRA_SELF_DISPLAY_NAME,
        Notification.EXTRA_SUB_TEXT,
        Notification.EXTRA_SUMMARY_TEXT,
        Notification.EXTRA_INFO_TEXT,
        Notification.EXTRA_TEXT,
        Notification.EXTRA_BIG_TEXT
    )

    fun inspect(sbn: StatusBarNotification): String {
        val notification = sbn.notification
        val extras = notification.extras ?: Bundle.EMPTY
        val timeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            .format(Date(sbn.postTime))

        val report = buildString(2048) {
            appendLine("=== [SBN 深度抓包快照 | ${sbn.packageName}] ===")
            appendLine("[Envelope]")
            appendLine("  postTime         : $timeText (${sbn.postTime})")
            appendLine("  sbn.key          : ${sbn.key}")
            appendLine("  sbn.id / tag     : id=${sbn.id}, tag=${sbn.tag ?: "null"}")
            appendLine("  groupKey         : ${sbn.groupKey ?: "null"} (override=${sbn.overrideGroupKey ?: "null"}, isGroup=${sbn.isGroup})")
            appendLine("  channelId        : ${notification.channelId ?: "null"}")
            appendLine("  shortcutId       : ${notification.shortcutId ?: "null"}")
            appendLine("  category         : ${notification.category ?: "null"}")
            appendLine("  flags            : 0x${notification.flags.toString(16)} (${decodeFlags(notification.flags)})")
            appendLine("  visibility/prio  : visibility=${notification.visibility}, number=${notification.number}, isClearable=${sbn.isClearable}")
            appendLine("  hasContentIntent : ${notification.contentIntent != null}")
            appendLine("  tickerText       : ${formatScalarText(notification.tickerText)}")

            appendLine("[Core Semantic Highlights]")
            for (key in HIGHLIGHT_EXTRA_KEYS) {
                if (extras.containsKey(key)) {
                    @Suppress("DEPRECATION")
                    val rawVal = extras.get(key)
                    appendLine("  $key = ${formatValue(rawVal, depth = 1, indent = "  ")}")
                }
            }

            appendLine("[Actions & RemoteInputs]")
            val actions = notification.actions
            if (actions.isNullOrEmpty()) {
                appendLine("  (无快捷 Action 按钮)")
            } else {
                actions.forEachIndexed { idx, action ->
                    val semantic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        decodeSemanticAction(action.semanticAction)
                    } else {
                        "N/A"
                    }
                    val contextual = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        action.isContextual.toString()
                    } else {
                        "N/A"
                    }
                    appendLine(
                        "  Action[$idx]: title=${formatScalarText(action.title)}, " +
                            "semantic=$semantic, contextual=$contextual, hasIntent=${action.actionIntent != null}"
                    )
                    val remoteInputs = action.remoteInputs
                    if (!remoteInputs.isNullOrEmpty()) {
                        remoteInputs.forEachIndexed { rIdx, ri ->
                            appendLine("    -> RemoteInput[$rIdx]: ${formatRemoteInput(ri)}")
                        }
                    }
                }
            }

            appendLine("[All Extras Bundle (${extras.keySet().size} keys)]")
            val sortedKeys = extras.keySet().sorted()
            for (key in sortedKeys) {
                val formatted = runCatching {
                    @Suppress("DEPRECATION")
                    val value = extras.get(key)
                    formatValue(value, depth = 1, indent = "  ")
                }.getOrElse { err -> "<UnpackError: ${err.javaClass.simpleName}: ${err.message}>" }
                appendLine("  $key -> $formatted")
            }
        }

        if (BuildConfig.DEBUG) {
            logChunked(sbn.packageName, report)
        }

        return report
    }

    private fun formatRemoteInput(ri: RemoteInput): String {
        val choicesText = ri.choices?.joinToString(", ") { it.toString() } ?: "[]"
        return "resultKey=\"${ri.resultKey}\", label=${formatScalarText(ri.label)}, " +
            "allowFreeForm=${ri.allowFreeFormInput}, choices=[$choicesText]"
    }

    private fun formatValue(value: Any?, depth: Int, indent: String): String {
        if (value == null) return "null"
        if (depth > MAX_RECURSION_DEPTH) return "<MaxDepth:${value.javaClass.simpleName}>"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && value is Person) {
            return "Person(name=${formatScalarText(value.name)}, key=${value.key ?: "null"}, " +
                "uri=${value.uri ?: "null"}, isBot=${value.isBot}, isImportant=${value.isImportant})"
        }

        return when (value) {
            is CharSequence -> formatScalarText(value)
            is Number, is Boolean -> value.toString()
            is Bitmap -> "Bitmap(${value.width}x${value.height}, config=${value.config})"
            is Icon -> "Icon($value)"
            is PendingIntent -> "PendingIntent(creator=${value.creatorPackage})"
            is Bundle -> formatNestedBundle(value, depth, indent)
            is Array<*> -> formatArray(value.toList(), value.javaClass.componentType?.simpleName ?: "Any", depth, indent)
            is Iterable<*> -> formatArray(value.toList(), "List", depth, indent)
            is IntArray -> value.joinToString(prefix = "IntArray[", postfix = "]")
            is LongArray -> value.joinToString(prefix = "LongArray[", postfix = "]")
            is BooleanArray -> value.joinToString(prefix = "BooleanArray[", postfix = "]")
            is Parcelable -> "${value.javaClass.name}($value)"
            else -> "${value.javaClass.simpleName}($value)"
        }
    }

    private fun formatNestedBundle(bundle: Bundle, depth: Int, indent: String): String {
        val keys = runCatching { bundle.keySet().sorted() }.getOrElse {
            return "Bundle(<UnreadableParcelable: ${it.message}>)"
        }
        if (keys.isEmpty()) return "Bundle{}"
        val nextIndent = "$indent  "
        return buildString {
            appendLine("Bundle(${keys.size} keys) {")
            for (k in keys) {
                val sub = runCatching {
                    @Suppress("DEPRECATION")
                    formatValue(bundle.get(k), depth + 1, nextIndent)
                }.getOrElse { "<Err: ${it.message}>" }
                appendLine("$nextIndent$k: $sub")
            }
            append("$indent}")
        }
    }

    private fun formatArray(items: List<*>, typeLabel: String, depth: Int, indent: String): String {
        if (items.isEmpty()) return "$typeLabel[0][]"
        val nextIndent = "$indent  "
        return buildString {
            appendLine("$typeLabel[${items.size}] [")
            items.forEachIndexed { idx, elem ->
                val rendered = formatValue(elem, depth + 1, nextIndent)
                appendLine("$nextIndent[$idx] $rendered")
            }
            append("$indent]")
        }
    }

    private fun formatScalarText(cs: CharSequence?): String {
        if (cs == null) return "null"
        val raw = cs.toString()
        val clipped = if (raw.length > MAX_SINGLE_TEXT_CHARS) {
            raw.take(MAX_SINGLE_TEXT_CHARS) + "...<truncated ${raw.length - MAX_SINGLE_TEXT_CHARS} chars>"
        } else {
            raw
        }
        val escaped = clipped
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")
        return "\"$escaped\" (len=${raw.length})"
    }

    @Suppress("DEPRECATION")
    private fun decodeFlags(flags: Int): String {
        val names = mutableListOf<String>()
        if ((flags and Notification.FLAG_SHOW_LIGHTS) != 0) names += "SHOW_LIGHTS"
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) names += "ONGOING_EVENT"
        if ((flags and Notification.FLAG_INSISTENT) != 0) names += "INSISTENT"
        if ((flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0) names += "ONLY_ALERT_ONCE"
        if ((flags and Notification.FLAG_AUTO_CANCEL) != 0) names += "AUTO_CANCEL"
        if ((flags and Notification.FLAG_NO_CLEAR) != 0) names += "NO_CLEAR"
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) names += "FOREGROUND_SERVICE"
        if ((flags and Notification.FLAG_HIGH_PRIORITY) != 0) names += "HIGH_PRIORITY"
        if ((flags and Notification.FLAG_LOCAL_ONLY) != 0) names += "LOCAL_ONLY"
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) names += "GROUP_SUMMARY"
        if ((flags and Notification.FLAG_BUBBLE) != 0) names += "BUBBLE"
        return if (names.isEmpty()) "NONE" else names.joinToString("|")
    }

    private fun decodeSemanticAction(semanticAction: Int): String {
        return when (semanticAction) {
            Notification.Action.SEMANTIC_ACTION_NONE -> "NONE"
            Notification.Action.SEMANTIC_ACTION_REPLY -> "REPLY"
            Notification.Action.SEMANTIC_ACTION_MARK_AS_READ -> "MARK_AS_READ"
            Notification.Action.SEMANTIC_ACTION_MARK_AS_UNREAD -> "MARK_AS_UNREAD"
            Notification.Action.SEMANTIC_ACTION_DELETE -> "DELETE"
            Notification.Action.SEMANTIC_ACTION_ARCHIVE -> "ARCHIVE"
            Notification.Action.SEMANTIC_ACTION_MUTE -> "MUTE"
            Notification.Action.SEMANTIC_ACTION_UNMUTE -> "UNMUTE"
            Notification.Action.SEMANTIC_ACTION_THUMBS_UP -> "THUMBS_UP"
            Notification.Action.SEMANTIC_ACTION_THUMBS_DOWN -> "THUMBS_DOWN"
            Notification.Action.SEMANTIC_ACTION_CALL -> "CALL"
            else -> "CODE_$semanticAction"
        }
    }

    private fun logChunked(packageName: String, content: String) {
        if (content.length <= LOGCAT_CHUNK_SIZE) {
            Log.d(LOG_TAG, content)
            return
        }
        val totalChunks = (content.length + LOGCAT_CHUNK_SIZE - 1) / LOGCAT_CHUNK_SIZE
        var offset = 0
        var chunkIndex = 1
        while (offset < content.length) {
            val end = (offset + LOGCAT_CHUNK_SIZE).coerceAtMost(content.length)
            Log.d(
                LOG_TAG,
                "[$packageName 抓包分片 $chunkIndex/$totalChunks]\n${content.substring(offset, end)}"
            )
            offset = end
            chunkIndex++
        }
    }
}
