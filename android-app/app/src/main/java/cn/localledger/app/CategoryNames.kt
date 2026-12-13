package cn.localledger.app

/** Display names for Xiaobu's system category codes. Stored identifiers stay unchanged. */
object CategoryNames {
    @JvmStatic
    fun display(code: String?): String {
        if (code.isNullOrEmpty()) return "其他"
        return when (code) {
            "meals" -> "餐饮"
            "snacks" -> "零食"
            "transportation" -> "交通"
            "dailyNecessities" -> "日用品"
            "entertainment" -> "娱乐"
            "sports" -> "运动"
            "clothing" -> "服饰"
            "homeFurnishing" -> "家居"
            "telecommunication" -> "通讯"
            "tobacco&alcohol" -> "烟酒"
            "housing" -> "住房"
            "billsPayment" -> "缴费"
            "socialRelations" -> "人情"
            "education" -> "教育"
            "medical" -> "医疗"
            "digital" -> "数码"
            "beauty" -> "美容"
            "makeup" -> "美妆"
            "insurance" -> "保险"
            "pet" -> "宠物"
            "travel" -> "旅行"
            "transfer" -> "转账"
            "investment" -> "投资"
            "shopping" -> "购物"
            "service" -> "服务"
            "charity" -> "公益"
            "childrearing" -> "养娃"
            "other" -> "其他"
            "salary" -> "工资"
            "bonus" -> "奖金"
            "part-timeIncome" -> "兼职"
            "business" -> "生意"
            "financialManagement" -> "理财"
            "livingExpenses" -> "生活费"
            "secondHandTrading" -> "二手交易"
            else -> code
        }
    }
}
