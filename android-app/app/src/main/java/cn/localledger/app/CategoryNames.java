package cn.localledger.app;

/** Display names for Xiaobu's system category codes. Stored identifiers stay unchanged. */
public final class CategoryNames {
    private CategoryNames() {}

    public static String display(String code) {
        if (code == null || code.isEmpty()) return "其他";
        switch (code) {
            case "meals": return "餐饮";
            case "snacks": return "零食";
            case "transportation": return "交通";
            case "dailyNecessities": return "日用品";
            case "entertainment": return "娱乐";
            case "sports": return "运动";
            case "clothing": return "服饰";
            case "homeFurnishing": return "家居";
            case "telecommunication": return "通讯";
            case "tobacco&alcohol": return "烟酒";
            case "housing": return "住房";
            case "billsPayment": return "缴费";
            case "socialRelations": return "人情";
            case "education": return "教育";
            case "medical": return "医疗";
            case "digital": return "数码";
            case "beauty": return "美容";
            case "makeup": return "美妆";
            case "insurance": return "保险";
            case "pet": return "宠物";
            case "travel": return "旅行";
            case "transfer": return "转账";
            case "investment": return "投资";
            case "shopping": return "购物";
            case "service": return "服务";
            case "charity": return "公益";
            case "childrearing": return "养娃";
            case "other": return "其他";
            case "salary": return "工资";
            case "bonus": return "奖金";
            case "part-timeIncome": return "兼职";
            case "business": return "生意";
            case "financialManagement": return "理财";
            case "livingExpenses": return "生活费";
            case "secondHandTrading": return "二手交易";
            default: return code;
        }
    }
}
