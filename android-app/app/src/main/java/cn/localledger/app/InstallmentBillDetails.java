package cn.localledger.app;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.Date;
import org.json.*;

final class InstallmentBillDetails {
  private InstallmentBillDetails() {}
  static JSONObject read(Activity activity, String id) throws Exception {
    try (Ledger ledger = new Ledger(activity); Cursor cursor = ledger.getReadableDatabase().rawQuery(
        "SELECT raw FROM bills WHERE id=?", new String[]{id})) {
      if (!cursor.moveToFirst()) throw new IllegalStateException("明细已归档或不存在，请返回分期管理核对");
      JSONObject bill = new JSONObject(cursor.getString(0));
      if (bill.optString("creditInstallmentId").isEmpty()) throw new IllegalArgumentException("这不是分期明细");
      return bill;
    }
  }
  static void list(Activity activity, String plan, Runnable refreshed) { list(activity,plan,-1,refreshed); }
  static void list(Activity activity, String plan, int period, Runnable refreshed) {
    ArrayList<String> ids = new ArrayList<>(), labels = new ArrayList<>();
    try (Ledger ledger = new Ledger(activity); Cursor cursor = ledger.getReadableDatabase().rawQuery(
        "SELECT id,raw FROM bills ORDER BY transaction_time,id", null)) {
      while (cursor.moveToNext()) {
        JSONObject bill = new JSONObject(cursor.getString(1));
        if (!plan.equals(bill.optString("creditInstallmentId"))) continue;
        if (period>=0 && period!=bill.optInt("creditInstallmentPeriod",-1)) continue;
        ids.add(cursor.getString(0));
        labels.add(label(bill) + " · ¥" + bill.optString("amount") + "\n" + bill.optString("remarks"));
      }
      if (ids.isEmpty()) { Toast.makeText(activity,"尚无已入账明细",Toast.LENGTH_SHORT).show(); return; }
      SettingsUi ui = SettingsUi.create(activity);
      showTinted(
          new MaterialAlertDialogBuilder(activity).setTitle("分期生成明细")
              .setItems(labels.toArray(new String[0]),(d,i)->show(activity,ids.get(i),refreshed))
              .setNegativeButton("关闭",null),
          ui);
    } catch (Exception e) { error(activity,e); }
  }
  static String label(JSONObject bill) {
    String role=bill.optString("creditInstallmentRole");
    if (role.equals("adjustment")) return "原账期本金抵扣";
    if (role.equals("settlement_principal")) return "提前结清本金";
    if (role.equals("settlement_fee")) return "提前结清费用";
    return "第"+bill.optInt("creditInstallmentPeriod")+"期"+(role.equals("fee")?"手续费":"本金");
  }
  static void show(Activity activity, String id, Runnable refreshed) {
    try {
      JSONObject bill=read(activity,id);
      SettingsUi ui = SettingsUi.create(activity);
      LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);
      int pad=Math.round(20*activity.getResources().getDisplayMetrics().density);body.setPadding(pad,0,pad,pad);
      TextView text=new TextView(activity);
      text.setTextColor(ui.text);
      String categoryLabel = CategoryNames.display(bill.optString("category"));
      try (Ledger db = new Ledger(activity)) {
        categoryLabel = CategoryStore.displayName(
            CategoryStore.byId(db.getReadableDatabase()), bill.optString("category"));
      } catch (Exception ignored) {}
      text.setText(label(bill)+" · ¥"+bill.optString("amount")+"\n"+
          java.text.DateFormat.getDateTimeInstance().format(new Date(bill.getLong("transactionTime")))+
          "\n分类："+categoryLabel+"\n商户："+bill.optString("merchant_name")+
          "\n备注："+bill.optString("remarks")+
          "\n\n金额、日期、账户及期次由分期管理维护。归档、恢复和删除需整组操作。");
      text.setTextIsSelectable(true);body.addView(text);
      if (InstallmentRefundPolicy.eligible(bill)) {
        MaterialButton refund = new MaterialButton(activity);
        refund.setText("退回本笔已入账金额");
        BudgetUiKit.styleOutlinedButton(refund, ui, ui.accent, BudgetUiKit.outlineVariantColor(ui));
        refund.setCornerRadius(ui.dp(20));
        refund.setOnClickListener(v -> Refunds.create(activity, bill, refreshed));
        LinearLayout.LayoutParams refundLp = new LinearLayout.LayoutParams(-1, -2);
        refundLp.topMargin = ui.dp(12);
        body.addView(refund, refundLp);

        MaterialButton records = new MaterialButton(activity);
        records.setText("本笔退款记录");
        BudgetUiKit.styleOutlinedButton(records, ui, ui.accent, BudgetUiKit.outlineVariantColor(ui));
        records.setCornerRadius(ui.dp(20));
        records.setOnClickListener(v -> Refunds.list(activity, bill, refreshed));
        LinearLayout.LayoutParams recordsLp = new LinearLayout.LayoutParams(-1, -2);
        recordsLp.topMargin = ui.dp(8);
        body.addView(records, recordsLp);
      }
      ScrollView scroll=new ScrollView(activity);scroll.addView(body);
      showTinted(
          new MaterialAlertDialogBuilder(activity).setTitle("分期明细").setView(scroll)
              .setPositiveButton("编辑描述",(d,w)->EditBillDialog.show(activity,bill,refreshed))
              .setNeutralButton("分期管理",(d,w)->activity.startActivity(new Intent(activity,CreditInstallmentsActivity.class)
                  .putExtra("account_id",bill.optString("accountId")).putExtra("plan_id",bill.optString("creditInstallmentId"))))
              .setNegativeButton("关闭",null),
          ui);
    } catch (Exception e) { error(activity,e); }
  }
  private static void showTinted(MaterialAlertDialogBuilder builder, SettingsUi ui) {
    AlertDialog dialog = builder.create();
    dialog.setOnShowListener(d -> {
      Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
      if (pos != null) pos.setTextColor(ui.accent);
      Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
      if (neg != null) neg.setTextColor(ui.muted);
      Button neu = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
      if (neu != null) neu.setTextColor(ui.accent);
    });
    dialog.show();
  }
  private static void error(Activity activity,Exception error) { Toast.makeText(activity,error.getMessage(),Toast.LENGTH_LONG).show(); }
}
