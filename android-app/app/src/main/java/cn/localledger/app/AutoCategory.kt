package cn.localledger.app

import java.util.Locale
import java.util.regex.Pattern

/** Classifies auto-captured transactions by merchant name, product/context keywords, and direction. */
object AutoCategory {

    class Suggestion(
        @JvmField val category: String,
        @JvmField val reason: String
    )

    private val ALIPAY = Pattern.compile("在([^\\n\\r]{1,40}?)有一笔")
    private val WECHAT = Pattern.compile("(?:收款方|商户名称|商户全称|收款商户)[：:\\s]+([^\\n\\r]{1,40})")
    private val PURE_NUMBER_OR_AMOUNT = Pattern.compile(
        "^(?:[+-]?\\s*(?:人民币|RMB|CNY|[¥￥])?\\s*(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]+)?\\s*(?:元|CNY|RMB)?|.*[¥￥].*)$",
        Pattern.CASE_INSENSITIVE
    )

    @JvmStatic
    fun merchant(source: String?, text: String?): String {
        if (text == null) return ""
        val m = (if ("支付宝" == source) ALIPAY else WECHAT).matcher(text)
        if (!m.find()) return ""
        val value = m.group(1)?.trim() ?: ""
        if (value.isEmpty() || value.length > 40 || PURE_NUMBER_OR_AMOUNT.matcher(value).matches()) {
            return ""
        }
        return value
    }

    @JvmStatic
    fun suggest(direction: String?, status: String?, merchant: String?): Suggestion {
        return suggest(direction, status, merchant, "")
    }

    @JvmStatic
    fun suggest(
        direction: String?,
        status: String?,
        merchant: String?,
        contextText: String?
    ): Suggestion {
        val m = merchant?.trim() ?: ""
        val ctx = contextText?.trim() ?: ""
        val mLower = m.lowercase(Locale.ROOT)
        val combined = "$m\n$ctx".lowercase(Locale.ROOT)

        val isRefund = (status != null && status.contains("退款")) ||
            mLower.contains("退款") ||
            containsAny(combined, "退款成功", "已收到退款", "你收到一笔")

        if ("income" == direction) {
            if (isRefund) {
                var inferred = matchExpenseText(mLower, false)
                if (inferred == null && ctx.isNotEmpty()) {
                    inferred = matchExpenseText(combined, true)
                }
                if (inferred != null) {
                    return Suggestion(inferred.category, "退款记录，按消费类别建议分类")
                }
                return Suggestion("other", "退款记录，请手动核对分类")
            }
            if (containsAny(combined, "微信红包", "支付宝红包", "普通红包", "拼手气红包", "的红包", "红包")) {
                return Suggestion("socialRelations", "根据红包信息建议人情")
            }
            if (containsAny(combined, "工资", "薪资", "薪酬", "薪水", "发薪", "代发工资")) {
                return Suggestion("salary", "根据入账关键词建议工资")
            }
            if (containsAny(combined, "奖金", "年终奖", "全勤奖", "绩效", "奖学金", "津贴", "补贴")) {
                return Suggestion("bonus", "根据入账关键词建议奖金")
            }
            if (containsAny(combined, "兼职", "劳务费", "稿费", "外快")) {
                return Suggestion("part-timeIncome", "根据入账关键词建议兼职")
            }
            if (containsAny(combined, "余额宝", "理财", "收益发放", "基金", "利息", "分红")) {
                return Suggestion("financialManagement", "根据入账关键词建议理财")
            }
            if (containsAny(combined, "闲鱼", "转转", "爱回收", "二手")) {
                return Suggestion("secondHandTrading", "根据平台/关键词建议二手交易")
            }
            if (containsAny(combined, "生活费", "零花钱")) {
                return Suggestion("livingExpenses", "根据入账关键词建议生活费")
            }
            if (containsAny(combined, "收款码收款", "经营码", "货款", "营业款", "商家收款")) {
                return Suggestion("business", "根据收款类型建议生意")
            }
            if (containsAny(combined, "微信转账", "转账-来自", "群收款", "转账收款", "已收钱")) {
                return Suggestion("transfer", "根据转账信息建议转账")
            }
            return Suggestion("other", "收入类别不明确，请手动选择")
        }

        if ("expenses" != direction) {
            return Suggestion("other", "非普通支出，请手动选择分类")
        }

        if (mLower.isEmpty() && ctx.isEmpty()) {
            return Suggestion("other", "未识别到明确商户")
        }

        // 1. Match explicit merchant first for highest precision.
        if (mLower.isNotEmpty()) {
            val byMerchant = matchExpenseText(mLower, false)
            if (byMerchant != null) return byMerchant
        }

        // 2. Fallback to merchant + page/notification context (e.g. product description, remarks).
        if (ctx.isNotEmpty()) {
            val byContext = matchExpenseText(combined, true)
            if (byContext != null) return byContext
        }

        return Suggestion("other", if (mLower.isEmpty()) "未识别到明确商户" else "商户类别不明确，请手动选择")
    }

    private fun matchExpenseText(s: String?, fromContext: Boolean): Suggestion? {
        if (s == null || s.isEmpty()) return null
        val prefix = if (fromContext) "根据交易内容建议" else "根据商户名称建议"

        // Social relations / red packets
        if (containsAny(s, "微信红包", "支付宝红包", "转账红包", "普通红包", "拼手气红包", "礼金", "份子钱", "亲友代付")) {
            return Suggestion("socialRelations", "${prefix}人情")
        }
        // Transfers
        if (containsAny(s, "微信转账", "转账-转给", "转账给", "群收款", "aa收款")) {
            return Suggestion("transfer", "${prefix}转账")
        }
        // Transportation
        if (containsAny(
                s,
                "滴滴出行", "滴滴", "高德打车", "曹操出行", "t3出行", "花小猪",
                "铁路12306", "12306", "铁路", "火车票", "高铁", "动车", "航空", "机票",
                "地铁", "公交", "公共交通", "客运", "出租车", "网约车",
                "7ma", "柒玛", "哈啰", "青桔", "青奇", "美团单车", "骑行", "单车",
                "市政出行", "交发出行", "智慧行", "交出行", "小电牛",
                "中石化", "中石油", "壳牌", "加油站", "加油", "高速", "etc", "停车", "泊车"
            )
        ) {
            return Suggestion("transportation", "${prefix}交通")
        }
        // Telecommunication
        if (containsAny(s, "中国移动", "中国联通", "中国电信", "联通", "话费", "流量包", "宽带", "机场订阅")) {
            return Suggestion("telecommunication", "${prefix}通讯")
        }
        // Bills & utilities
        if (containsAny(s, "电费", "水费", "燃气费", "煤气费", "暖气费", "空调电费", "空调费", "饮水充值", "物业费", "国家电网", "南方电网", "自来水", "热力")) {
            return Suggestion("billsPayment", "${prefix}缴费")
        }
        // Medical
        if (containsAny(s, "医院", "诊所", "卫生院", "大药房", "药房", "药店", "医药", "体检", "挂号", "牙科", "口腔", "眼科", "维生素", "阿里健康", "京东健康")) {
            return Suggestion("medical", "${prefix}医疗")
        }
        // Beauty & hair
        if (containsAny(s, "理发", "剪发", "烫发", "染发", "造型", "美发", "美容", "美甲", "足疗", "按摩", "spa")) {
            return Suggestion("beauty", "${prefix}美容")
        }
        // Makeup
        if (containsAny(s, "美妆", "化妆品", "口红", "粉底", "防晒", "面膜", "精华", "洗面奶", "丝芙兰", "完美日记", "花西子")) {
            return Suggestion("makeup", "${prefix}美妆")
        }
        // Clothing & laundry
        if (containsAny(
                s,
                "服饰", "服装", "衣服", "裤子", "鞋子", "外套", "羽绒服", "卫衣", "衬衫", "裙子",
                "优衣库", "李宁", "安踏", "耐克", "阿迪达斯", "洗衣", "干洗", "单脱水", "标准洗", "烘干"
            )
        ) {
            return Suggestion("clothing", "${prefix}服饰")
        }
        // Digital
        if (containsAny(s, "数码", "耳机", "键盘", "鼠标", "充电器", "数据线", "贴膜", "手写笔", "手环", "apple", "罗技")) {
            return Suggestion("digital", "${prefix}数码")
        }
        // Education & printing & stationery
        if (containsAny(s, "学费", "书店", "图书", "教材", "教辅", "笔记本", "文具", "云打印", "打印费", "复印", "培训", "课程", "考研", "四六级", "蓝桥")) {
            return Suggestion("education", "${prefix}教育")
        }
        // Sports
        if (containsAny(s, "羽毛球", "篮球场", "足球场", "网球", "乒乓球", "游泳馆", "健身房", "瑜伽", "球馆", "迪卡侬")) {
            return Suggestion("sports", "${prefix}运动")
        }
        // Entertainment
        if (containsAny(
                s,
                "电影", "影院", "猫眼", "淘票票", "万达影城", "steam", "哔哩哔哩", "网易云音乐", "qq音乐",
                "爱奇艺", "腾讯视频", "优酷", "芒果tv", "ktv", "网吧", "电竞", "密室", "剧本杀", "游乐场"
            )
        ) {
            return Suggestion("entertainment", "${prefix}娱乐")
        }
        // Travel
        if (containsAny(s, "酒店", "民宿", "旅馆", "携程", "去哪儿", "飞猪", "同程", "旅服", "景区", "旅游")) {
            return Suggestion("travel", "${prefix}旅行")
        }
        // Pet
        if (containsAny(s, "宠物", "猫粮", "狗粮", "猫砂", "兽医")) {
            return Suggestion("pet", "${prefix}宠物")
        }
        // Childrearing
        if (containsAny(s, "母婴", "奶粉", "尿不湿", "纸尿裤", "婴儿", "孩子王")) {
            return Suggestion("childrearing", "${prefix}养娃")
        }
        // Insurance
        if (containsAny(s, "保险", "车险", "意外险", "重疾险", "医疗险", "太平洋保险", "平安保险", "中国人保")) {
            return Suggestion("insurance", "${prefix}保险")
        }
        // Investment
        if (containsAny(s, "基金", "证券", "期货", "股票")) {
            return Suggestion("investment", "${prefix}投资")
        }
        // Tobacco & alcohol
        if (containsAny(s, "香烟", "卷烟", "白酒", "啤酒", "红酒", "茅台", "五粮液", "烟酒")) {
            return Suggestion("tobacco&alcohol", "${prefix}烟酒")
        }
        // Housing
        if (containsAny(s, "房租", "租金", "房贷", "按揭", "住宿费", "公寓", "自如", "链家", "贝壳")) {
            return Suggestion("housing", "${prefix}住房")
        }
        // Home furnishing
        if (containsAny(s, "家具", "家居", "宜家", "床垫", "被子", "四件套", "台灯", "厨具", "锅具")) {
            return Suggestion("homeFurnishing", "${prefix}家居")
        }
        // Daily necessities
        if (containsAny(s, "日用品", "纸巾", "抽纸", "卷纸", "洗衣液", "洗洁精", "牙膏", "牙刷", "洗发水", "沐浴露", "垃圾袋", "挂钩", "剪刀", "雨伞", "毛巾")) {
            return Suggestion("dailyNecessities", "${prefix}日用品")
        }
        // Service
        if (containsAny(s, "快递", "顺丰", "菜鸟", "中通", "圆通", "申通", "韵达", "邮政", "跑腿", "维修", "开锁", "办理身份证", "打印服务")) {
            return Suggestion("service", "${prefix}服务")
        }
        // Charity
        if (containsAny(s, "公益", "捐款", "捐赠", "慈善", "水滴筹", "腾讯公益", "支付宝公益")) {
            return Suggestion("charity", "${prefix}公益")
        }
        // Snacks & drinks (checked before meals for tea/snack brands)
        if (containsAny(
                s,
                "零食", "水果", "水果捞", "蛋糕", "面包", "烘焙", "甜品", "冰淇淋",
                "奶茶", "饮品", "饮料", "可乐", "蜜雪冰城", "霸王茶姬", "喜茶", "奈雪", "古茗", "茶百道", "沪上阿姨", "一点点", "coco",
                "绝味", "周黑鸭", "良品铺子", "三只松鼠", "好利来", "鲍师傅"
            )
        ) {
            return Suggestion("snacks", "${prefix}零食")
        }
        // Meals & dining & delivery
        if (containsAny(
                s,
                "美团外卖", "饿了么", "外卖", "麦当劳", "肯德基", "必胜客", "汉堡王", "塔斯汀", "华莱士",
                "瑞幸", "星巴克", "库迪", "幸运咖", "海底捞", "呷哺", "烤肉", "火锅", "烧烤", "麻辣烫",
                "米线", "拉面", "饸饹面", "拌面", "盖饭", "炒鸡", "排骨米饭", "饺子", "包子", "早餐", "午餐", "晚餐",
                "食堂", "餐厅", "饭店", "小厨", "快餐", "便当", "餐饮", "美食", "沙县", "黄焖鸡", "猪脚饭",
                "烤面筋", "烤串", "炸鸡", "汉堡", "寿司", "日料", "一卡通消费"
            )
        ) {
            return Suggestion("meals", "${prefix}餐饮")
        }
        // Shopping & supermarkets & e-commerce
        if (s == "淘宝" || s == "京东" || s == "拼多多" ||
            containsAny(
                s,
                "淘宝平台商户", "京东平台商户", "拼多多平台商户", "天猫", "唯品会", "得物", "闲鱼", "抖音商城",
                "超市", "便利店", "7-11", "711", "全家", "罗森", "美宜佳", "盒马", "永辉", "大润发", "沃尔玛", "山姆",
                "屈臣氏", "名创优品", "百货", "商城", "旗舰店", "专营店"
            )
        ) {
            return Suggestion("shopping", "${prefix}购物")
        }
        return null
    }

    private fun containsAny(haystack: String, vararg needles: String): Boolean {
        for (needle in needles) {
            if (haystack.contains(needle)) return true
        }
        return false
    }
}
