package com.example.inboxzero.data.model

import java.util.Locale

/**
 * 跨层统一的消息语义四分类枚举（MECE 不重不漏：聊天 | 办公 | 服务 | 动态）
 *
 * 物理存储与界面映射解耦：
 * - [code]: 数据库物理列存储值（1=聊天, 2=办公, 4=服务, 3=动态），100% 兼容既有持久化记录；
 * - [tabIndex]: 首页看板与归档页顶部分类胶囊顺序（0=全部, 1=聊天, 2=办公, 3=服务, 4=动态）。
 *
 * 严格保持纯 Kotlin 定义，零 Android / UI 依赖，支持纯 JVM 单元测试。
 */
enum class AppCategory(val code: Int, val tabIndex: Int) {
    /** 1. 聊天：亲友、同学、邻居的一对一私聊与日常兴趣/生活群聊 */
    CHAT(code = 1, tabIndex = 1),

    /** 2. 办公：职场协作、门店排班、项目报账、学业课程与家校集体事务（含微信/QQ 内的工作与学业群） */
    WORK(code = 2, tabIndex = 2),

    /** 3. 服务：银行账务、医疗医院、物业水电、政务医保、车票航班、快递外卖履约及安全验证码（含微信服务号） */
    SERVICE(code = 4, tabIndex = 3),

    /** 4. 动态：社交媒体互动、短视频/影音/资讯更新、公众号推文及各类商业打折领券推广 */
    FEED(code = 3, tabIndex = 4);

    companion object {
        private val AUTH_EXEMPT_KEYWORDS = listOf(
            "验证码", "动态码", "校验码", "安全码", "登录确认", "授权登录",
            "登录 windows", "登录 mac", "登录 ipad", "二维码已失效", "重新扫码登录",
            "verification code", "security code", "two-factor", "authenticator"
        )

        private val PROMO_AND_FEED_MARKERS = listOf(
            "退订", "回t", "回n", "满减", "限时疯抢", "百亿补贴", "领券", "神券",
            "优惠券", "福利码", "专属福利", "会员日", "折扣特惠", "折起", "戳此",
            "清仓", "秒杀", "内购", "爆款", "助力", "砍一刀", "霸王餐", "免息",
            "表白墙", "吃瓜", "热搜", "热议榜", "正在直播", "发布了新视频",
            "赞了你", "收藏了你", "关注了你", "日推", "雷达歌单", "蚂蚁森林",
            "绿色能量", "金币礼包", "公开课", "特卖", "红包天天领", "福利官", "福利群",
            "置业", "样板间", "续课", "团报补贴价", "unsubscribe", "flash sale"
        )

        private val SERVICE_ENTITY_KEYWORDS = listOf(
            // 医疗健康
            "医院", "门诊", "急诊", "儿科", "内科", "外科", "消化科", "体检", "检验报告", "检查报告", "病理报告", "电子健康卡", "挂号",
            // 银行金融、账号安全与薪酬账单（已排除前序商业分期促销）
            "银行", "动账", "入账", "到账", "实发工资", "代发薪资", "储蓄", "尾号", "活期余额", "还款提醒",
            "微信支付", "微信安全中心", "qq安全中心", "qq钱包",
            "下线通知", "当前设备已下线", "密码可能已经泄露", "异地登录", "另一台设备登录", "账号异常", "帐号异常",
            // 政务、社保、使领馆与车管
            "医保", "社保", "人社", "公积金", "政务", "税务", "使馆", "大使馆", "领事", "居留许可", "生物信息采集", "交管", "12123", "车管",
            // 物业民生与公用事业
            "物业", "工程部", "停水", "停电", "停气", "暂停供水", "暂停供电", "抢修", "供电", "水务", "燃气",
            // 交通出行与物流履约
            "12306", "铁路", "列车", "高铁", "检票口", "航班", "登机口", "值机",
            "顺丰", "菜鸟", "驿站", "快递柜", "丰巢", "取件码", "提货码", "取餐码", "派送中", "冷链包裹",
            // 学校/机构正式资金发放单向通道
            "财务处", "资金发放"
        )

        private val CLASS_OR_GRADE_GROUP_REGEX = Regex("""\d{2,4}级.*班""")

        private val WORK_SESSION_KEYWORDS = listOf(
            // 职场、门店排班与财务协作
            "工作群", "全员群", "部门群", "班组", "门店", "店长", "副店长", "主管",
            "排班", "调班", "顶班", "替班", "早班", "晚班", "考勤", "打卡",
            "报账", "报销", "发票", "会计", "公对公", "尾款", "结算", "合同", "审批",
            "项目", "研发", "运维", "人事", "行政", "招聘", "校招", "hr", "面试", "笔试",
            // 学业、科研与家校沟通
            "学院", "年级", "专业", "班级", "课程群", "课题", "实验室", "实验报告", "论文", "教务", "答辩", "开题",
            "辅导员", "班主任", "学习委员", "家校", "家长", "导师", "教授", "老师", "qq邮箱提醒"
        )

        fun fromCode(code: Int): AppCategory {
            return entries.firstOrNull { it.code == code } ?: SERVICE
        }

        /**
         * 解析大模型返回的分类枚举字符串（大小写容错 + 同义词兼容）
         */
        fun fromLlmLabel(raw: String?): AppCategory? {
            val upper = raw?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
            return when (upper) {
                "CHAT", "PEOPLE", "MESSAGING", "IM" -> CHAT
                "WORK", "OFFICE", "STUDY", "SCHOOL", "BUSINESS" -> WORK
                "SERVICE", "SERVICES", "LIFE", "SYSTEM", "UTILITY", "FINANCE", "MEDICAL" -> SERVICE
                "FEED", "DYNAMIC", "SOCIAL", "MEDIA", "PROMO", "NEWS", "ENTERTAINMENT" -> FEED
                else -> null
            }
        }

        /**
         * 仅提供包名时的静态兜底映射
         */
        fun fromPackageName(packageName: String): AppCategory {
            val pkg = packageName.lowercase(Locale.ROOT)
            return when {
                isDedicatedWorkPackage(pkg) -> WORK
                isDedicatedFeedPackage(pkg) -> FEED
                isDedicatedChatPackage(pkg) -> CHAT
                else -> SERVICE
            }
        }

        /**
         * 是否属于专职办公即时通讯应用（企业微信、钉钉、飞书、Slack、Teams、Zoom）：
         * 其内部双向单聊 (`messageType == 1`) 与群聊 (`messageType == 2`) 100% 锁定为「办公」(`WORK`)，
         * 仅 `messageType == 3` 的单向应用号/运动播报允许分流至 `FEED` 或 `SERVICE`；
         * 显式排除邮箱客户端，以便商业营销邮件与银行账单邮件仍可归入 `FEED` / `SERVICE`。
         */
        fun isDedicatedWorkImPackage(packageName: String): Boolean {
            val pkg = packageName.lowercase(Locale.ROOT)
            if (pkg.contains("mail") || pkg.contains("outlook")) return false
            return pkg.contains("wework") ||
                pkg.contains("rimet") ||
                pkg.contains("dingtalk") ||
                pkg.contains("feishu") ||
                pkg.contains("lark") ||
                pkg.contains("slack") ||
                pkg.contains("teams") ||
                pkg.contains("zoom")
        }

        /**
         * 会话拓扑分类边界硬锁（Stage 1 入库初判、Stage 4 在线仲裁与存量数据库自愈共享）：
         * 1. 专职办公 IM 内的双向单聊/群聊 (`messageType == 1 || 2`) -> 100% 锁定 [WORK]；
         * 2. 所有非内容社区应用的真实群聊容器 (`messageType == 2`)，以及非 106 号段的真人点对点短信 (`isSmsPackage && messageType == 1`) ->
         *    分类定义域严格锁定在 `{CHAT, WORK}`，绝不因群内偶发团购领券、物业通知或验证码讨论而漂移至 [FEED] / [SERVICE]；
         * 3. 个人微信/QQ 的 `messageType == 1` 保持不锁死，允许伪装成单聊的私域导购号/未命名服务号继续穿透至 [FEED] / [SERVICE]。
         */
        fun clampSessionCategoryByTopology(
            packageName: String,
            sessionMessageType: Int,
            candidateCategory: AppCategory,
            title: String = "",
            senderName: String = "",
            groupName: String? = null
        ): AppCategory {
            val pkg = packageName.lowercase(Locale.ROOT)
            if ((sessionMessageType == 1 || sessionMessageType == 2) && isDedicatedWorkImPackage(pkg)) {
                return WORK
            }

            val isRealImGroupChat = sessionMessageType == 2 && !isDedicatedFeedPackage(pkg)
            val isHumanPhoneSms = sessionMessageType == 1 &&
                isSmsPackage(pkg) &&
                !senderName.trim().startsWith("106")

            if (isRealImGroupChat || isHumanPhoneSms) {
                if (candidateCategory == WORK || candidateCategory == CHAT) {
                    return candidateCategory
                }
                val sourceLower = "${groupName.orEmpty()} $senderName $title".lowercase(Locale.ROOT)
                return if (
                    isDedicatedWorkPackage(pkg) ||
                    WORK_SESSION_KEYWORDS.any { sourceLower.contains(it) } ||
                    CLASS_OR_GRADE_GROUP_REGEX.containsMatchIn(sourceLower)
                ) {
                    WORK
                } else {
                    CHAT
                }
            }

            return candidateCategory
        }

        /**
         * 阶段 1（入库 0ms）多特征语义分类器：
         * 穿透微信/QQ/短信/支付宝等超级应用外壳，结合 `messageType`、发送方/群名与正文特征实现精准初判。
         */
        fun inferCategory(
            packageName: String,
            messageType: Int = 1,
            title: String = "",
            senderName: String = "",
            groupName: String? = null,
            content: String = ""
        ): AppCategory {
            val pkg = packageName.lowercase(Locale.ROOT)
            // 拓扑铁律 1：企业微信、钉钉、飞书等专职办公 IM 的双向单聊/群聊 100% 锁定「办公」
            if ((messageType == 1 || messageType == 2) && isDedicatedWorkImPackage(pkg)) {
                return WORK
            }

            val isRealImGroupChat = messageType == 2 && !isDedicatedFeedPackage(pkg)
            val isHumanPhoneSms = messageType == 1 &&
                isSmsPackage(pkg) &&
                !senderName.trim().startsWith("106")
            // 拓扑铁律 2：真实群聊容器与真人手机号短信严格收敛于 {CHAT, WORK}，不进入 SERVICE / FEED
            val isLockedToChatOrWork = isRealImGroupChat || isHumanPhoneSms

            val sourceLower = "${groupName.orEmpty()} $senderName $title".lowercase(Locale.ROOT)
            val fullLower = "$sourceLower $content".lowercase(Locale.ROOT)

            if (!isLockedToChatOrWork) {
                // 0. 短效安全验证码与专职验证器应用 -> 100% 归属「服务」
                if (pkg.contains("authenticator") || AUTH_EXEMPT_KEYWORDS.any { fullLower.contains(it) }) {
                    if (PROMO_AND_FEED_MARKERS.none { fullLower.contains(it) }) {
                        return SERVICE
                    }
                }

                // 1. 显式商业促销、优惠券导流、吃瓜热搜、社媒被动互动 -> 统一归属「动态」(FEED)
                if (PROMO_AND_FEED_MARKERS.any { fullLower.contains(it) }) {
                    return FEED
                }

                // 2. 专职内容社区、短视频、影音、资讯、游戏应用 ->「动态」(FEED)
                if (isDedicatedFeedPackage(pkg)) {
                    return FEED
                }
            }

            // 3. 双向单聊/群聊 (messageType != 3) 若本身就是工作/门店/项目/学院/班级/家校容器，优先归入「办公」(WORK)，
            //    防止工作群里提到“送财务处/顺丰急件/去医院”被误吸进「服务」栏！
            if (messageType != 3 &&
                (isDedicatedWorkPackage(pkg) ||
                    WORK_SESSION_KEYWORDS.any { sourceLower.contains(it) } ||
                    CLASS_OR_GRADE_GROUP_REGEX.containsMatchIn(sourceLower))
            ) {
                return WORK
            }

            // 4. 医疗医院、银行动账、物业停水停电、政务医保、12306出行、快递驿站（含微信公众号/邮件/短信） ->「服务」(SERVICE)
            if (!isLockedToChatOrWork && SERVICE_ENTITY_KEYWORDS.any { fullLower.contains(it) }) {
                return SERVICE
            }

            // 5. 专职办公学业软件的单向通知，或聊天软件中含明确办公排班/报销/结算任务的会话 ->「办公」(WORK)
            if (isDedicatedWorkPackage(pkg) || WORK_SESSION_KEYWORDS.any { sourceLower.contains(it) }) {
                return WORK
            }
            if ((isDedicatedChatPackage(pkg) || isSmsPackage(pkg)) &&
                WORK_SESSION_KEYWORDS.any { fullLower.contains(it) } &&
                (messageType == 2 || fullLower.contains("排班") || fullLower.contains("报销") || fullLower.contains("尾款"))
            ) {
                return WORK
            }

            if (isLockedToChatOrWork) {
                return CHAT
            }

            // 6. 即时通讯与短信兜底分流
            if (isDedicatedChatPackage(pkg)) {
                // 微信/QQ 内未命中民生服务与办公的 messageType=3 公众号推文归入「动态」，真人单聊归入「聊天」
                return if (messageType == 3) FEED else CHAT
            }

            if (isSmsPackage(pkg)) {
                return if (messageType == 1 && !senderName.trim().startsWith("106")) CHAT else SERVICE
            }

            // 7. 电商购物与外卖打车平台：若无取件/派送履约特征而属常规商品降价/推荐推送，归入「动态」；其余工具应用归「服务」
            if (pkg.contains("taobao") || pkg.contains("jingdong") || pkg.contains(".jd.") ||
                pkg.contains("pinduoduo") || pkg.contains("meituan") || pkg.contains("ele") ||
                pkg.contains("hippo")
            ) {
                return FEED
            }

            return SERVICE
        }

        private fun isDedicatedChatPackage(pkg: String): Boolean {
            return pkg.contains("tencent.mm") || pkg.contains("wechat") ||
                pkg.contains("mobileqq") || pkg.contains(".qq") ||
                pkg.contains("whatsapp") || pkg.contains("telegram") ||
                pkg.contains("messenger") || pkg.contains("signal")
        }

        private fun isDedicatedWorkPackage(pkg: String): Boolean {
            return pkg.contains("wework") || pkg.contains("ding") || pkg.contains("rimet") ||
                pkg.contains("feishu") || pkg.contains("lark") ||
                pkg.contains("linkedin") || pkg.contains("canvas") ||
                pkg.contains("instructure") || pkg.contains("outlook") ||
                pkg.contains("mail") || pkg.contains("slack") ||
                pkg.contains("teams") || pkg.contains("zoom") ||
                pkg.contains("notion") || pkg.contains("github")
        }

        private fun isDedicatedFeedPackage(pkg: String): Boolean {
            return pkg.contains("xhs") || pkg.contains("xingin") ||
                pkg.contains("instagram") || pkg.contains("tiktok") ||
                pkg.contains("aweme") || pkg.contains("weibo") ||
                pkg.contains("bili") || pkg.contains("steam") ||
                pkg.contains("zhihu") || pkg.contains("reddit") ||
                pkg.contains("cloudmusic") || pkg.contains("qqmusic") ||
                pkg.contains("hnmusic") || pkg.contains("kugou") ||
                pkg.contains("kuwo") || pkg.contains("ximalaya") ||
                pkg.contains("qiyi") || pkg.contains("gifmaker") ||
                pkg.contains("youku") || pkg.contains("qqlive") ||
                pkg.contains("dianping") || pkg.contains("duapp") ||
                pkg.contains("chaoxing") || pkg.contains("toutiao") ||
                pkg.contains("browser") || pkg.contains("ucmobile") ||
                pkg.contains("tencent.mtt") || pkg.contains("quark")
        }

        private fun isSmsPackage(pkg: String): Boolean {
            return pkg.contains("apps.messaging") ||
                pkg.endsWith(".mms") ||
                pkg.contains("android.mms") ||
                pkg.contains("huawei.message") ||
                pkg.contains("samsung.android.messaging")
        }
    }
}
