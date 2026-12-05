package com.example.inboxzero.core.notificationlistening.parser

import com.example.inboxzero.core.notificationlistening.parser.implementations.DefaultParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.QqParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.WeChatParser
import java.util.Locale

/**
 * 分发工厂：路由枢纽
 * 负责根据通知的精确包名，将原始通知分发给对应的专职解析器（兼容应用分身）。
 */
object ParserFactory {
    // 预先实例化各个解析器，避免每次收到通知都重复创建对象，节省内存
    private val weChatParser = WeChatParser()
    private val qqParser = QqParser()
    private val dingTalkParser = DingTalkParser()
    private val emailParser = EmailParser()
    private val smsParser = SmsParser()
    private val defaultParser = DefaultParser()

    fun getParser(packageName: String): NotificationParser {
        val pkg = packageName.lowercase(Locale.ROOT).trim()
        return when {
            pkg == "com.tencent.mm" || pkg == "com.tencent.wechat" -> weChatParser

            pkg == "com.tencent.mobileqq" || pkg == "com.tencent.tim" || pkg == "com.tencent.qqlite" -> qqParser

            DingTalkParser.isDingTalkPackage(pkg) -> dingTalkParser

            EmailParser.isEmailPackage(pkg) -> emailParser

            SmsParser.isSmsPackage(pkg) -> smsParser

            else -> defaultParser
        }
    }
}
