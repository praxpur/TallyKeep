package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Helper for reading, writing, validating, and editing extended bill JSON fields. */
public final class BillExtras {
  public static final String KEY_TAGS = "tags";
  public static final String KEY_MEMBER_ID = "memberId";
  public static final String KEY_LOCATION = "location";
  public static final String KEY_PREFERENTIAL_AMOUNT = "preferentialAmount";
  public static final String KEY_HANDLING_FEE = "handlingFee";
  public static final String KEY_INTEREST = "interest";
  public static final String KEY_IMAGE_ATTACHMENTS = "imageAttachments";

  private BillExtras() {}

  public static List<String> getTagIds(JSONObject bill) {
    if (bill == null) return Collections.emptyList();
    JSONArray arr = bill.optJSONArray(KEY_TAGS);
    if (arr == null || arr.length() == 0) return Collections.emptyList();
    ArrayList<String> out = new ArrayList<>();
    for (int i = 0; i < arr.length(); i++) {
      String id = arr.optString(i, "").trim();
      if (!id.isEmpty() && !out.contains(id)) {
        out.add(id);
      }
    }
    return out;
  }

  public static void setTagIds(JSONObject bill, List<String> tagIds) throws JSONException {
    if (bill == null) return;
    if (tagIds == null || tagIds.isEmpty()) {
      bill.remove(KEY_TAGS);
      return;
    }
    JSONArray arr = new JSONArray();
    for (String id : tagIds) {
      if (id != null && !id.trim().isEmpty()) {
        arr.put(id.trim());
      }
    }
    if (arr.length() == 0) {
      bill.remove(KEY_TAGS);
    } else {
      bill.put(KEY_TAGS, arr);
    }
  }

  public static String getMemberId(JSONObject bill) {
    return bill == null ? "" : bill.optString(KEY_MEMBER_ID, "").trim();
  }

  public static void setMemberId(JSONObject bill, String memberId) throws JSONException {
    if (bill == null) return;
    String clean = memberId == null ? "" : memberId.trim();
    if (clean.isEmpty()) {
      bill.remove(KEY_MEMBER_ID);
    } else {
      bill.put(KEY_MEMBER_ID, clean);
    }
  }

  public static String getLocation(JSONObject bill) {
    return bill == null ? "" : bill.optString(KEY_LOCATION, "").trim();
  }

  public static void setLocation(JSONObject bill, String location) throws JSONException {
    if (bill == null) return;
    String clean = location == null ? "" : location.trim();
    if (clean.isEmpty()) {
      bill.remove(KEY_LOCATION);
    } else {
      bill.put(KEY_LOCATION, clean);
    }
  }

  public static String getPreferentialAmount(JSONObject bill) {
    return bill == null ? "" : bill.optString(KEY_PREFERENTIAL_AMOUNT, "").trim();
  }

  public static void setPreferentialAmount(JSONObject bill, String amount) throws JSONException {
    setOptionalAmount(bill, KEY_PREFERENTIAL_AMOUNT, amount);
  }

  public static String getHandlingFee(JSONObject bill) {
    return bill == null ? "" : bill.optString(KEY_HANDLING_FEE, "").trim();
  }

  public static void setHandlingFee(JSONObject bill, String amount) throws JSONException {
    setOptionalAmount(bill, KEY_HANDLING_FEE, amount);
  }

  public static String getInterest(JSONObject bill) {
    return bill == null ? "" : bill.optString(KEY_INTEREST, "").trim();
  }

  public static void setInterest(JSONObject bill, String amount) throws JSONException {
    setOptionalAmount(bill, KEY_INTEREST, amount);
  }

  public static List<String> getImageAttachments(JSONObject bill) {
    if (bill == null) return Collections.emptyList();
    JSONArray arr = bill.optJSONArray(KEY_IMAGE_ATTACHMENTS);
    if (arr == null || arr.length() == 0) return Collections.emptyList();
    ArrayList<String> out = new ArrayList<>();
    for (int i = 0; i < arr.length(); i++) {
      String path = arr.optString(i, "").trim();
      if (!path.isEmpty() && !out.contains(path)) {
        out.add(path);
      }
    }
    return out;
  }

  public static void setImageAttachments(JSONObject bill, List<String> paths) throws JSONException {
    if (bill == null) return;
    if (paths == null || paths.isEmpty()) {
      bill.remove(KEY_IMAGE_ATTACHMENTS);
      return;
    }
    JSONArray arr = new JSONArray();
    for (String path : paths) {
      if (path != null && !path.trim().isEmpty()) {
        arr.put(path.trim());
      }
    }
    if (arr.length() == 0) {
      bill.remove(KEY_IMAGE_ATTACHMENTS);
    } else {
      bill.put(KEY_IMAGE_ATTACHMENTS, arr);
    }
  }

  public static String normalizeAmountOrEmpty(String raw) {
    if (raw == null || raw.trim().isEmpty()) return "";
    BigDecimal val = MoneyValues.parse(raw, false);
    if (val.signum() == 0) return "";
    return val.toPlainString();
  }

  public static void validate(JSONObject bill) throws JSONException {
    if (bill == null) return;
    validateStringArrayField(bill, KEY_TAGS, 50, 100);
    validateStringField(bill, KEY_MEMBER_ID, 100);
    validateStringField(bill, KEY_LOCATION, 500);
    validateAmountField(bill, KEY_PREFERENTIAL_AMOUNT);
    validateAmountField(bill, KEY_HANDLING_FEE);
    validateAmountField(bill, KEY_INTEREST);
    validateStringArrayField(bill, KEY_IMAGE_ATTACHMENTS, 20, 1000);
  }

  public static String formatSummary(Context context, JSONObject bill) {
    if (bill == null || context == null) return "";
    try (Ledger ledger = new Ledger(context)) {
      return formatSummary(ledger.getReadableDatabase(), bill);
    }
  }

  public static String formatSummary(SQLiteDatabase db, JSONObject bill) {
    if (bill == null) return "";
    ArrayList<String> parts = new ArrayList<>();

    List<String> tagIds = getTagIds(bill);
    if (!tagIds.isEmpty()) {
      Map<String, String> tagNames = new LinkedHashMap<>();
      if (db != null) {
        for (TagStore.Tag t : TagStore.list(db)) {
          tagNames.put(t.id, t.name);
        }
      }
      ArrayList<String> resolved = new ArrayList<>();
      for (String id : tagIds) {
        String name = tagNames.get(id);
        resolved.add(name != null ? name : id);
      }
      parts.add("标签: " + String.join("、", resolved));
    }

    String memberId = getMemberId(bill);
    if (!memberId.isEmpty()) {
      MemberStore.Member member = db == null ? null : MemberStore.findById(db, memberId);
      parts.add("成员: " + (member != null ? member.name : memberId));
    }

    String location = getLocation(bill);
    if (!location.isEmpty()) {
      parts.add("地点: " + location);
    }

    String preferential = getPreferentialAmount(bill);
    if (!preferential.isEmpty()) {
      parts.add("优惠: ¥" + preferential);
    }

    String fee = getHandlingFee(bill);
    if (!fee.isEmpty()) {
      parts.add("手续费: ¥" + fee);
    }

    String interest = getInterest(bill);
    if (!interest.isEmpty()) {
      parts.add("利息: ¥" + interest);
    }

    List<String> attachments = getImageAttachments(bill);
    if (!attachments.isEmpty()) {
      parts.add("附件: " + attachments.size() + "张");
    }

    return String.join(" · ", parts);
  }

  public static void showLocationDialog(
      Activity activity, String currentLocation, Consumer<String> onConfirm) {
    int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
    LinearLayout form = new LinearLayout(activity);
    form.setOrientation(LinearLayout.VERTICAL);
    form.setPadding(pad, Math.round(8 * activity.getResources().getDisplayMetrics().density), pad, 0);

    EditText input = new EditText(activity);
    input.setHint("输入消费地点或商家地址");
    input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
    if (currentLocation != null && !currentLocation.trim().isEmpty()) {
      input.setText(currentLocation.trim());
      input.setSelection(input.length());
    }
    form.addView(input);

    new MaterialAlertDialogBuilder(activity)
        .setTitle("消费地点")
        .setView(form)
        .setNeutralButton("清除", (d, w) -> {
          if (onConfirm != null) onConfirm.accept("");
        })
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          if (onConfirm != null) onConfirm.accept(input.getText().toString().trim());
        })
        .show();
  }

  public static void showPreferentialDialog(
      Activity activity, String currentAmount, Consumer<String> onConfirm) {
    showFeeDialog(
        activity,
        "优惠金额",
        "优惠金额仅作记录与统计参考，不直接改动账户余额",
        currentAmount,
        onConfirm);
  }

  public static void showHandlingFeeDialog(
      Activity activity, String currentAmount, Consumer<String> onConfirm) {
    showFeeDialog(activity, "手续费", "请输入手续费金额", currentAmount, onConfirm);
  }

  public static void showInterestDialog(
      Activity activity, String currentAmount, Consumer<String> onConfirm) {
    showFeeDialog(activity, "利息", "请输入利息金额", currentAmount, onConfirm);
  }

  public static void showFeeDialog(
      Activity activity,
      String title,
      String helperText,
      String currentAmount,
      Consumer<String> onConfirm) {
    float density = activity.getResources().getDisplayMetrics().density;
    int pad = Math.round(20 * density);
    LinearLayout form = new LinearLayout(activity);
    form.setOrientation(LinearLayout.VERTICAL);
    form.setPadding(pad, Math.round(8 * density), pad, 0);

    if (helperText != null && !helperText.trim().isEmpty()) {
      TextView tip = new TextView(activity);
      tip.setText(helperText.trim());
      tip.setTextSize(12);
      tip.setPadding(0, 0, 0, Math.round(8 * density));
      form.addView(tip);
    }

    EditText input = new EditText(activity);
    input.setHint("0.00");
    input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(13)});
    if (currentAmount != null && !currentAmount.trim().isEmpty()) {
      input.setText(currentAmount.trim());
      input.setSelection(input.length());
    }
    form.addView(input);

    new MaterialAlertDialogBuilder(activity)
        .setTitle(title)
        .setView(form)
        .setNeutralButton("清除", (d, w) -> {
          if (onConfirm != null) onConfirm.accept("");
        })
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          try {
            String normalized = normalizeAmountOrEmpty(input.getText().toString());
            if (onConfirm != null) onConfirm.accept(normalized);
          } catch (IllegalArgumentException e) {
            Toast.makeText(activity, e.getMessage(), Toast.LENGTH_SHORT).show();
          }
        })
        .show();
  }

  private static void setOptionalAmount(JSONObject bill, String key, String amount) throws JSONException {
    if (bill == null) return;
    String normalized = normalizeAmountOrEmpty(amount);
    if (normalized.isEmpty()) {
      bill.remove(key);
    } else {
      bill.put(key, normalized);
    }
  }

  private static void validateAmountField(JSONObject bill, String key) throws JSONException {
    if (!bill.has(key)) return;
    Object raw = bill.opt(key);
    if (!(raw instanceof String)) {
      throw new JSONException(key + " 须为金额字符串");
    }
    try {
      MoneyValues.parse((String) raw, false);
    } catch (IllegalArgumentException e) {
      throw new JSONException(key + " 无效：" + e.getMessage());
    }
  }

  private static void validateStringField(JSONObject bill, String key, int maxLen) throws JSONException {
    if (!bill.has(key)) return;
    Object raw = bill.opt(key);
    if (!(raw instanceof String)) {
      throw new JSONException(key + " 须为字符串");
    }
    if (((String) raw).length() > maxLen) {
      throw new JSONException(key + " 长度超出限制");
    }
  }

  private static void validateStringArrayField(
      JSONObject bill, String key, int maxItems, int maxItemLen) throws JSONException {
    if (!bill.has(key)) return;
    JSONArray arr = bill.optJSONArray(key);
    if (arr == null) {
      throw new JSONException(key + " 须为数组");
    }
    if (arr.length() > maxItems) {
      throw new JSONException(key + " 数量超出限制");
    }
    for (int i = 0; i < arr.length(); i++) {
      Object item = arr.opt(i);
      if (!(item instanceof String) || ((String) item).length() > maxItemLen) {
        throw new JSONException(key + " 包含无效条目");
      }
    }
  }
}
