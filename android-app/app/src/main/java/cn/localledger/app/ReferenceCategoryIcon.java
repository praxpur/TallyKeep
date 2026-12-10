package cn.localledger.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Resolves a distinct vector icon for every built-in and custom bill category. */
public final class ReferenceCategoryIcon {
  public static final class IconChoice {
    public final String key;
    public final int resId;

    IconChoice(String key, int resId) {
      this.key = key;
      this.resId = resId;
    }
  }

  private static final Map<String, Integer> BY_KEY = new HashMap<>();
  private static final Map<String, Integer> BY_LOWER_KEY = new HashMap<>();
  private static final List<IconChoice> CUSTOM_CHOICES = new ArrayList<>();

  static {
    BY_KEY.put("meals", R.drawable.category_ref_ic_food_wucan);
    BY_KEY.put("snacks", R.drawable.category_ref_ic_food_linshi);
    BY_KEY.put("shopping", R.drawable.category_ref_ic_type_shopping);
    BY_KEY.put("transportation", R.drawable.category_ref_ic_type_car);
    BY_KEY.put("dailyNecessities", R.drawable.category_ref_ic_shop_shyp);
    BY_KEY.put("entertainment", R.drawable.category_ref_ic_type_play);
    BY_KEY.put("sports", R.drawable.category_ref_ic_play_ydjs);
    BY_KEY.put("clothing", R.drawable.category_ref_ic_shop_fsxb);
    BY_KEY.put("homeFurnishing", R.drawable.category_ref_ic_shop_jjbh);
    BY_KEY.put("telecommunication", R.drawable.category_ref_ic_home_hf);
    BY_KEY.put("tobacco&alcohol", R.drawable.category_ref_ic_food_jiushui);
    BY_KEY.put("housing", R.drawable.category_ref_ic_type_home);
    BY_KEY.put("billsPayment", R.drawable.category_ref_ic_home_sdrq);
    BY_KEY.put("socialRelations", R.drawable.category_ref_ic_rq_rqhb);
    BY_KEY.put("education", R.drawable.category_ref_ic_yj_pxks);
    BY_KEY.put("medical", R.drawable.category_ref_ic_type_medical);
    BY_KEY.put("digital", R.drawable.category_ref_ic_shop_dzsm);
    BY_KEY.put("beauty", R.drawable.category_ref_ic_home_mfmr);
    BY_KEY.put("makeup", R.drawable.category_ref_ic_shop_hzhf);
    BY_KEY.put("insurance", R.drawable.category_ref_ic_bx);
    BY_KEY.put("pet", R.drawable.category_ref_ic_play_hncw);
    BY_KEY.put("travel", R.drawable.category_ref_ic_play_lydj);
    BY_KEY.put("transfer", R.drawable.category_ref_ic_type_transfer);
    BY_KEY.put("investment", R.drawable.category_ref_ic_tz_gp);
    BY_KEY.put("service", R.drawable.category_ref_ic_home_wyf);
    BY_KEY.put("charity", R.drawable.category_ref_ic_rq_gy);
    BY_KEY.put("childrearing", R.drawable.category_ref_ic_type_baby);
    BY_KEY.put("other", R.drawable.category_ref_ic_action_more);

    BY_KEY.put("salary", R.drawable.category_ref_ic_income_gzsl);
    BY_KEY.put("bonus", R.drawable.category_ref_ic_income_ljk);
    BY_KEY.put("part-timeIncome", R.drawable.category_ref_ic_sy_rgzc);
    BY_KEY.put("business", R.drawable.category_ref_ic_sy_zcdj);
    BY_KEY.put("financialManagement", R.drawable.category_ref_ic_tz_lccp);
    BY_KEY.put("livingExpenses", R.drawable.category_ref_ic_rq_xj);
    BY_KEY.put("secondHandTrading", R.drawable.category_ref_ic_shop_jjjf);

    BY_KEY.put("tea", R.drawable.category_ref_ic_food_xiawucha);
    BY_KEY.put("subway", R.drawable.category_ref_ic_car_ditie);
    BY_KEY.put("movie", R.drawable.category_ref_ic_play_dy);
    BY_KEY.put("books", R.drawable.category_ref_ic_shop_bksj);
    BY_KEY.put("drink", R.drawable.category_ref_ic_food_yingliao);
    BY_KEY.put("fruit", R.drawable.category_ref_ic_food_shuiguo);
    BY_KEY.put("breakfast", R.drawable.category_ref_ic_food_zaocan);
    BY_KEY.put("dinner", R.drawable.category_ref_ic_food_wancan);
    BY_KEY.put("supper", R.drawable.category_ref_ic_food_yexiao);

    int[] customIds = new int[]{
        R.drawable.category_custom_1, R.drawable.category_custom_2, R.drawable.category_custom_3,
        R.drawable.category_custom_4, R.drawable.category_custom_5, R.drawable.category_custom_6,
        R.drawable.category_custom_7, R.drawable.category_custom_8, R.drawable.category_custom_9,
        R.drawable.category_custom_10, R.drawable.category_custom_11, R.drawable.category_custom_12,
        R.drawable.category_custom_13, R.drawable.category_custom_14, R.drawable.category_custom_15,
        R.drawable.category_custom_16, R.drawable.category_custom_17, R.drawable.category_custom_18,
        R.drawable.category_custom_19, R.drawable.category_custom_20, R.drawable.category_custom_21,
        R.drawable.category_custom_22, R.drawable.category_custom_23, R.drawable.category_custom_24,
        R.drawable.category_custom_25, R.drawable.category_custom_26, R.drawable.category_custom_27,
        R.drawable.category_custom_28, R.drawable.category_custom_29, R.drawable.category_custom_30,
        R.drawable.category_custom_31, R.drawable.category_custom_32, R.drawable.category_custom_33,
        R.drawable.category_custom_34, R.drawable.category_custom_35, R.drawable.category_custom_36,
        R.drawable.category_custom_37, R.drawable.category_custom_38, R.drawable.category_custom_39,
        R.drawable.category_custom_40, R.drawable.category_custom_41, R.drawable.category_custom_42,
        R.drawable.category_custom_43, R.drawable.category_custom_44, R.drawable.category_custom_45,
        R.drawable.category_custom_46, R.drawable.category_custom_47, R.drawable.category_custom_48
    };
    for (int i = 0; i < customIds.length; i++) {
      String key = "custom_" + (i + 1);
      BY_KEY.put(key, customIds[i]);
    }

    String[] preferredKeys = new String[]{
        "breakfast", "dinner", "drink", "fruit", "tea", "subway", "movie", "books",
        "meals", "snacks", "shopping", "transportation", "dailyNecessities", "entertainment",
        "sports", "clothing", "homeFurnishing", "telecommunication", "tobacco&alcohol",
        "housing", "billsPayment", "socialRelations", "education", "medical", "digital",
        "beauty", "makeup", "insurance", "pet", "travel", "investment", "service",
        "charity", "childrearing", "salary", "bonus", "part-timeIncome", "business",
        "financialManagement", "livingExpenses", "secondHandTrading"
    };
    for (String k : preferredKeys) {
      Integer res = BY_KEY.get(k);
      if (res != null) CUSTOM_CHOICES.add(new IconChoice(k, res));
    }
    for (int i = 0; i < customIds.length; i++) {
      CUSTOM_CHOICES.add(new IconChoice("custom_" + (i + 1), customIds[i]));
    }
    for (Map.Entry<String, Integer> entry : BY_KEY.entrySet()) {
      BY_LOWER_KEY.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
    }
  }

  private ReferenceCategoryIcon() {}

  public static List<IconChoice> customChoices() {
    return Collections.unmodifiableList(CUSTOM_CHOICES);
  }

  public static int resource(String key, String name, boolean income) {
    if (key != null) {
      String trimmedKey = key.trim();
      Integer exact = BY_KEY.get(trimmedKey);
      if (exact != null) return exact;
      Integer lower = BY_LOWER_KEY.get(trimmedKey.toLowerCase(Locale.ROOT));
      if (lower != null) return lower;
    }
    if (name != null) {
      String trimmedName = name.trim();
      Integer exactName = BY_KEY.get(trimmedName);
      if (exactName != null) return exactName;
      Integer lowerName = BY_LOWER_KEY.get(trimmedName.toLowerCase(Locale.ROOT));
      if (lowerName != null) return lowerName;
    }
    String value = ((key == null ? "" : key) + " " + (name == null ? "" : name)).toLowerCase(Locale.ROOT);
    if (value.contains("早餐")) return R.drawable.category_ref_ic_food_zaocan;
    if (value.contains("午餐")) return R.drawable.category_ref_ic_food_wucan;
    if (value.contains("晚餐")) return R.drawable.category_ref_ic_food_wancan;
    if (value.contains("夜宵")) return R.drawable.category_ref_ic_food_yexiao;
    if (value.contains("下午茶") || value.contains("奶茶") || value.contains("咖啡")) return R.drawable.category_ref_ic_food_xiawucha;
    if (value.contains("饮料") || value.contains("饮品")) return R.drawable.category_ref_ic_food_yingliao;
    if (value.contains("水果")) return R.drawable.category_ref_ic_food_shuiguo;
    if (value.contains("meals") || value.contains("餐饮") || value.contains("三餐") || value.contains("外卖")) return R.drawable.category_ref_ic_food_wucan;
    if (value.contains("snacks") || value.contains("零食")) return R.drawable.category_ref_ic_food_linshi;
    if (value.contains("subway") || value.contains("地铁")) return R.drawable.category_ref_ic_car_ditie;
    if (value.contains("movie") || value.contains("电影")) return R.drawable.category_ref_ic_play_dy;
    if (value.contains("books") || value.contains("书")) return R.drawable.category_ref_ic_shop_bksj;
    if (value.contains("dailynecessities") || value.contains("日用")) return R.drawable.category_ref_ic_shop_shyp;
    if (value.contains("sports") || value.contains("运动") || value.contains("健身")) return R.drawable.category_ref_ic_play_ydjs;
    if (value.contains("clothing") || value.contains("服饰") || value.contains("衣服")) return R.drawable.category_ref_ic_shop_fsxb;
    if (value.contains("homefurnishing") || value.contains("家居")) return R.drawable.category_ref_ic_shop_jjbh;
    if (value.contains("telecommunication") || value.contains("通讯") || value.contains("话费")) return R.drawable.category_ref_ic_home_hf;
    if (value.contains("tobacco") || value.contains("烟酒")) return R.drawable.category_ref_ic_food_jiushui;
    if (value.contains("billspayment") || value.contains("缴费") || value.contains("水电")) return R.drawable.category_ref_ic_home_sdrq;
    if (value.contains("socialrelations") || value.contains("人情") || value.contains("红包")) return R.drawable.category_ref_ic_rq_rqhb;
    if (value.contains("education") || value.contains("学习") || value.contains("教育")) return R.drawable.category_ref_ic_yj_pxks;
    if (value.contains("digital") || value.contains("数码") || value.contains("电子")) return R.drawable.category_ref_ic_shop_dzsm;
    if (value.contains("beauty") || value.contains("美容")) return R.drawable.category_ref_ic_home_mfmr;
    if (value.contains("makeup") || value.contains("美妆") || value.contains("化妆")) return R.drawable.category_ref_ic_shop_hzhf;
    if (value.contains("insurance") || value.contains("保险")) return R.drawable.category_ref_ic_bx;
    if (value.contains("pet") || value.contains("宠物")) return R.drawable.category_ref_ic_play_hncw;
    if (value.contains("travel") || value.contains("旅行") || value.contains("旅游")) return R.drawable.category_ref_ic_play_lydj;
    if (value.contains("investment") || value.contains("投资")) return R.drawable.category_ref_ic_tz_gp;
    if (value.contains("service") || value.contains("服务")) return R.drawable.category_ref_ic_home_wyf;
    if (value.contains("charity") || value.contains("公益")) return R.drawable.category_ref_ic_rq_gy;
    if (value.contains("transportation") || value.contains("交通") || value.contains("打车")) return R.drawable.category_ref_ic_type_car;
    if (value.contains("housing") || value.contains("居家") || value.contains("住房") || value.contains("房租")) return R.drawable.category_ref_ic_type_home;
    if (value.contains("shopping") || value.contains("购物")) return R.drawable.category_ref_ic_type_shopping;
    if (value.contains("entertainment") || value.contains("娱乐")) return R.drawable.category_ref_ic_type_play;
    if (value.contains("medical") || value.contains("医疗") || value.contains("看病")) return R.drawable.category_ref_ic_type_medical;
    if (value.contains("childrearing") || value.contains("育儿")) return R.drawable.category_ref_ic_type_baby;
    if (value.contains("transfer") || value.contains("转账")) return R.drawable.category_ref_ic_type_transfer;
    if (value.contains("salary") || value.contains("工资")) return R.drawable.category_ref_ic_income_gzsl;
    if (value.contains("bonus") || value.contains("奖金")) return R.drawable.category_ref_ic_income_ljk;
    if (value.contains("part-time") || value.contains("兼职")) return R.drawable.category_ref_ic_sy_rgzc;
    if (value.contains("business") || value.contains("经营")) return R.drawable.category_ref_ic_sy_zcdj;
    if (value.contains("financialmanagement") || value.contains("理财")) return R.drawable.category_ref_ic_tz_lccp;
    if (value.contains("livingexpenses") || value.contains("生活费")) return R.drawable.category_ref_ic_rq_xj;
    if (value.contains("secondhand") || value.contains("闲置")) return R.drawable.category_ref_ic_shop_jjjf;
    if (value.contains("other") || value.contains("其他")) return R.drawable.category_ref_ic_action_more;
    return income ? R.drawable.category_ref_ic_income_gzsl : R.drawable.category_ref_ic_action_more;
  }
}
