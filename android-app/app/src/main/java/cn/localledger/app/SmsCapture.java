package cn.localledger.app;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.sqlite.SQLiteDatabase;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Opt-in receiver for narrowly matched bank transaction SMS. Never stores SMS text. */
public final class SmsCapture extends BroadcastReceiver {
  static final int REQUEST_SMS = 481;
  private static final String PREFS = "sms_capture";
  private static final String NUM =
      "((?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,9})(?:\\.[0-9]{1,2})?)(?![0-9]|,[0-9]|\\.[0-9])";
  private static final Pattern EXPENSE = Pattern.compile(
      "(?:消费|支出|支付|扣款|转出)[\\s:：]*(?:(?:人民币|RMB|¥|￥)\\s*" + NUM + "|" + NUM + "\\s*元)",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern INCOME = Pattern.compile(
      "(?:收入|入账|转入|收款|退款)[\\s:：]*(?:(?:人民币|RMB|¥|￥)\\s*" + NUM + "|" + NUM + "\\s*元)",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern NON_TRANSACTION_SMS = Pattern.compile(
      "验证码|动态码|校验码|短信码|授权码|确认码|失败|未成功|余额不足|撤销|冲正|预授权|"
          + "已取消|交易关闭|已关闭|待支付|待付款|应还|最低还款|还款提醒|账单日|到期提醒|"
          + "提升额度|调整额度|临时额度|固定额度|申请额度|授信|最高可借|最高返|"
          + "满\\s*[0-9]+\\s*(?:元)?\\s*[减返]|立减金|优惠券");

  static final class Parsed {
    final String amount;
    final String direction;

    Parsed(String amount, String direction) {
      this.amount = amount;
      this.direction = direction;
    }
  }

  static void showSettings(Activity activity) {
    SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_SMS_CAPTURE);
  }

  static void renderPage(Activity activity, SettingsUi ui, LinearLayout body) {
    android.content.SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    body.addView(ui.infoCard(
        R.drawable.setting_ref_ic_bell_outline,
        "短信识别说明",
        "仅处理允许号码发来的新短信；只识别格式明确的收支金额，结果进入待确认记录，不会直接入账。系统会请求接收短信权限。"));

    body.addView(ui.sectionTitle("识别开关"));
    LinearLayout switchCard = ui.col();
    MaterialSwitch enable = ui.switchRow(
        switchCard,
        "启用短信识别",
        "开启后自动解析来自以下号码的银行收支短信",
        prefs.getBoolean("enabled", false),
        3);
    body.addView(switchCard);

    body.addView(ui.sectionTitle("允许的银行短信号码"));
    LinearLayout box = ui.col();
    box.setBackground(ui.segmentedShape(BudgetUiKit.surfaceHighColor(ui), 3));
    ui.pad(box, 16, 12, 16, 12);
    EditText senders = new EditText(activity);
    senders.setHint("每行一个号码，如 95588、95555");
    senders.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    senders.setGravity(Gravity.TOP | Gravity.START);
    senders.setBackground(null);
    senders.setTextSize(15);
    senders.setTextColor(ui.text);
    senders.setHintTextColor(ui.muted);
    senders.setMinLines(4);
    senders.setText(prefs.getString("senders", ""));
    box.addView(senders, new LinearLayout.LayoutParams(-1, -2));
    body.addView(box);

    ui.gap(body, 20);
    body.addView(ui.primaryButton("保存", () -> {
      StringBuilder normalized = new StringBuilder();
      for (String line : senders.getText().toString().split("[\\r\\n,，;；]+")) {
        String value = line.trim();
        if (value.isEmpty()) continue;
        if (!value.matches("\\+?[0-9]{3,20}")) {
          senders.setError("请输入完整的数字短信号码，每行一个");
          senders.requestFocus();
          return;
        }
        if (normalized.length() > 0) normalized.append('\n');
        normalized.append(value);
      }
      if (enable.isChecked() && normalized.length() == 0) {
        senders.setError("请至少填写一个允许号码");
        senders.requestFocus();
        return;
      }
      if (enable.isChecked()
          && activity.checkSelfPermission(Manifest.permission.RECEIVE_SMS)
              != PackageManager.PERMISSION_GRANTED) {
        prefs.edit().putBoolean("enabled", false).putString("senders", normalized.toString()).apply();
        activity.requestPermissions(new String[]{Manifest.permission.RECEIVE_SMS}, REQUEST_SMS);
        return;
      }
      prefs.edit().putString("senders", normalized.toString()).putBoolean("enabled", enable.isChecked()).apply();
      activity.finish();
    }), new LinearLayout.LayoutParams(-1, -2));
  }

  static void onPermissionResult(Activity activity, int request, int[] results) {
    if (request != REQUEST_SMS) return;
    boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
    if (granted) {
      android.content.SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
      if (!prefs.getString("senders", "").trim().isEmpty()) {
        prefs.edit().putBoolean("enabled", true).apply();
        Toast.makeText(activity, "已授予短信权限并开启短信自动记账", Toast.LENGTH_SHORT).show();
        if (activity instanceof SettingsDetailActivity) {
          activity.finish();
        }
        return;
      }
    }
    String message = granted
        ? "权限已授予。请填写允许号码并开启识别。"
        : "未授予短信权限，短信识别保持关闭。";
    Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
  }

  static boolean isSenderAllowed(String sendersPref, String rawSender) {
    if (sendersPref == null || rawSender == null) return false;
    String sender = rawSender.trim();
    if (sender.isEmpty()) return false;
    for (String value : sendersPref.split("\\r?\\n")) {
      String trimmed = value.trim();
      if (!trimmed.isEmpty() && trimmed.equals(sender)) {
        return true;
      }
    }
    return false;
  }

  static Parsed parseBody(CharSequence text) {
    if (text == null) return null;
    if (NON_TRANSACTION_SMS.matcher(text).find()) return null;
    Matcher expense = EXPENSE.matcher(text), income = INCOME.matcher(text);
    boolean hasExpense = expense.find(), hasIncome = income.find();
    if (hasExpense == hasIncome) return null;
    Matcher match = hasExpense ? expense : income;
    String rawAmount = match.group(1) != null ? match.group(1) : match.group(2);
    if (rawAmount == null || match.find()) return null;
    String amount = rawAmount.replace(",", "");
    try {
      if (new BigDecimal(amount).signum() <= 0) return null;
    } catch (NumberFormatException ignored) {
      return null;
    }
    return new Parsed(amount, hasExpense ? "expenses" : "income");
  }

  @Override public void onReceive(Context context, Intent intent) {
    if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction()) ||
        !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false) ||
        context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) return;
    try {
      SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
      if (parts == null || parts.length == 0 || parts.length > 20) return;
      String rawSender = parts[0].getOriginatingAddress();
      if (rawSender == null) return;
      String sender = rawSender.trim();
      String sendersPref = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("senders", "");
      if (!isSenderAllowed(sendersPref, sender)) return;
      StringBuilder text = new StringBuilder();
      for (SmsMessage part : parts) {
        if (part == null) return;
        String partSender = part.getOriginatingAddress();
        if (partSender == null || !sender.equals(partSender.trim())) return;
        String partText = part.getMessageBody(); if (partText == null) return;
        text.append(partText); if (text.length() > 8192) return;
      }
      Parsed parsed = parseBody(text);
      if (parsed == null) return;
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest((sender + "\n" + text).getBytes(StandardCharsets.UTF_8));
      StringBuilder key = new StringBuilder(); for (byte b : hash) key.append(String.format(Locale.ROOT, "%02x", b & 255));
      try (Ledger ledger = new Ledger(context)) {
        SQLiteDatabase db = ledger.getWritableDatabase();
        db.execSQL("CREATE TABLE IF NOT EXISTS seen_sms(hash TEXT PRIMARY KEY, seen_at INTEGER NOT NULL)");
        db.beginTransaction();
        try {
          ContentValues seen = new ContentValues(); seen.put("hash", key.toString()); seen.put("seen_at", System.currentTimeMillis());
          if (db.insertWithOnConflict("seen_sms", null, seen, SQLiteDatabase.CONFLICT_IGNORE) == -1) return;
          ledger.candidate(parsed.amount, parsed.direction, "银行短信识别", "短信", "", new AutoCategory.Suggestion("other", "银行短信待核对分类"));
          db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
      }
    } catch (Exception ignored) {
      // Unreadable or ambiguous messages do not create entries.
    }
  }
}
