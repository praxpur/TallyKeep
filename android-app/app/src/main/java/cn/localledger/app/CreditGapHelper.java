package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** Phase 4D helpers for credit installment adjustments, effective-dated policy versions, and transfer-out checks. */
public final class CreditGapHelper {
  private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999999.99");
  private static final String POLICY_VERSIONS_SQL =
      "CREATE TABLE IF NOT EXISTS credit_cycle_policy_versions("
          + "account_id TEXT NOT NULL,"
          + "policy_version INTEGER NOT NULL,"
          + "effective_at INTEGER NOT NULL,"
          + "created_at INTEGER NOT NULL,"
          + "anchor_at INTEGER NOT NULL,"
          + "billing_day INTEGER NOT NULL,"
          + "same_day INTEGER NOT NULL,"
          + "repay_mode TEXT NOT NULL,"
          + "repay_value INTEGER NOT NULL,"
          + "zone TEXT NOT NULL,"
          + "allocation TEXT NOT NULL,"
          + "reason TEXT NOT NULL DEFAULT '',"
          + "PRIMARY KEY(account_id,policy_version))";

  private CreditGapHelper() {}

  private static boolean alive(Activity a) {
    return a != null && !a.isFinishing() && !a.isDestroyed();
  }

  private static List<BigDecimal> splitCents(BigDecimal total, int count) {
    List<BigDecimal> parts = new ArrayList<>(count);
    if (count <= 0) return parts;
    BigInteger cents = total.setScale(2, RoundingMode.HALF_UP).movePointRight(2).toBigIntegerExact();
    BigInteger[] qr = cents.divideAndRemainder(BigInteger.valueOf(count));
    int rem = qr[1].intValue();
    for (int i = 0; i < count; i++) {
      BigInteger share = qr[0].add(i < rem ? BigInteger.ONE : BigInteger.ZERO);
      parts.add(new BigDecimal(share, 2));
    }
    return parts;
  }

  /**
   * Recalculates unposted future installment principal/fee rows in credit_installment_periods
   * (or marks them cancelled if fully refunded) in a single database transaction.
   */
  public static void recalculateFutureInstallmentsAfterRefund(
      SQLiteDatabase db, String groupId, BigDecimal refundPrincipal, long refundTime) {
    if (db == null) throw new IllegalArgumentException("数据库实例不能为空");
    if (groupId == null || groupId.trim().isEmpty()) {
      throw new IllegalArgumentException("分期计划标识无效");
    }
    if (refundPrincipal == null || refundPrincipal.signum() <= 0 || refundPrincipal.scale() > 2) {
      throw new IllegalArgumentException("退款本金须大于零且最多两位小数");
    }

    CreditInstallmentStore.ensure(db);
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      long revision;
      try (Cursor planCursor = db.rawQuery(
          "SELECT revision FROM credit_installment_plans WHERE id=?", new String[]{groupId})) {
        if (!planCursor.moveToFirst()) {
          throw new IllegalStateException("分期计划不存在");
        }
        revision = planCursor.getLong(0);
      }

      List<Integer> indexes = new ArrayList<>();
      BigDecimal totalPendingPrincipal = BigDecimal.ZERO;
      BigDecimal totalPendingFee = BigDecimal.ZERO;
      try (Cursor c = db.rawQuery(
          "SELECT period_index, principal, fee FROM credit_installment_periods "
              + "WHERE plan_id=? AND status='pending' AND due_at>=? ORDER BY period_index ASC",
          new String[]{groupId, Long.toString(refundTime)})) {
        while (c.moveToNext()) {
          indexes.add(c.getInt(0));
          totalPendingPrincipal = totalPendingPrincipal.add(MoneyValues.parse(c.getString(1), false));
          totalPendingFee = totalPendingFee.add(MoneyValues.parse(c.getString(2), false));
        }
      }

      if (indexes.isEmpty()) {
        if (ownTx) db.setTransactionSuccessful();
        return;
      }

      if (refundPrincipal.compareTo(totalPendingPrincipal) >= 0) {
        for (int idx : indexes) {
          ContentValues cv = new ContentValues();
          cv.put("principal", "0.00");
          cv.put("fee", "0.00");
          cv.put("status", "cancelled");
          db.update(
              "credit_installment_periods",
              cv,
              "plan_id=? AND period_index=? AND status='pending'",
              new String[]{groupId, Integer.toString(idx)});
        }
      } else {
        BigDecimal remainingPrincipal =
            totalPendingPrincipal.subtract(refundPrincipal).setScale(2, RoundingMode.HALF_UP);
        BigDecimal remainingFee = totalPendingPrincipal.signum() > 0 && totalPendingFee.signum() > 0
            ? totalPendingFee.multiply(remainingPrincipal)
                .divide(totalPendingPrincipal, 2, RoundingMode.HALF_UP)
            : new BigDecimal("0.00");
        List<BigDecimal> principalShares = splitCents(remainingPrincipal, indexes.size());
        List<BigDecimal> feeShares = splitCents(remainingFee, indexes.size());
        for (int i = 0; i < indexes.size(); i++) {
          ContentValues cv = new ContentValues();
          cv.put("principal", principalShares.get(i).toPlainString());
          cv.put("fee", feeShares.get(i).toPlainString());
          db.update(
              "credit_installment_periods",
              cv,
              "plan_id=? AND period_index=? AND status='pending'",
              new String[]{groupId, Integer.toString(indexes.get(i))});
        }
      }

      boolean hasPending;
      try (Cursor pending = db.rawQuery(
          "SELECT 1 FROM credit_installment_periods WHERE plan_id=? AND status='pending' LIMIT 1",
          new String[]{groupId})) {
        hasPending = pending.moveToFirst();
      }

      ContentValues planUpdate = new ContentValues();
      planUpdate.put("revision", revision + 1);
      planUpdate.put("last_error", "");
      if (!hasPending) {
        planUpdate.put("ended", 1);
        planUpdate.put("automatic", 0);
      }
      db.update(
          "credit_installment_plans",
          planUpdate,
          "id=? AND revision=?",
          new String[]{groupId, Long.toString(revision)});

      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  /** Shows a dialog to edit a future installment plan's note, remaining fee, and auto-execute flag. */
  public static void showEditInstallmentPlanDialog(Activity a, String groupId, Runnable onSaved) {
    if (!alive(a) || groupId == null || groupId.trim().isEmpty()) return;

    final String planName;
    final String currentRemarks;
    final boolean currentAutomatic;
    final boolean ended;
    final BigDecimal pendingFeeTotal;
    final int pendingCount;
    try (Ledger ledger = new Ledger(a)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      CreditInstallmentStore.ensure(db);
      try (Cursor c = db.rawQuery(
          "SELECT definition, automatic, ended FROM credit_installment_plans WHERE id=?",
          new String[]{groupId})) {
        if (!c.moveToFirst()) {
          Toast.makeText(a, "分期计划不存在", Toast.LENGTH_LONG).show();
          return;
        }
        JSONObject def = new JSONObject(c.getString(0));
        planName = def.optString("name", "分期计划");
        currentRemarks = def.optString("remarks", "");
        currentAutomatic = c.getInt(1) == 1;
        ended = c.getInt(2) == 1;
      }
      BigDecimal feeSum = BigDecimal.ZERO;
      int count = 0;
      try (Cursor c = db.rawQuery(
          "SELECT fee FROM credit_installment_periods WHERE plan_id=? AND status='pending'",
          new String[]{groupId})) {
        while (c.moveToNext()) {
          feeSum = feeSum.add(MoneyValues.parse(c.getString(0), false));
          count++;
        }
      }
      pendingFeeTotal = feeSum.setScale(2, RoundingMode.HALF_UP);
      pendingCount = count;
    } catch (Exception e) {
      Toast.makeText(a, "读取分期失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
      return;
    }

    SettingsUi ui = SettingsUi.create(a);
    if (ended || pendingCount == 0) {
      androidx.appcompat.app.AlertDialog notice =
          new MaterialAlertDialogBuilder(a)
              .setTitle(planName)
              .setMessage("该分期计划已结束或无待执行期次，无法修改后续计划。")
              .setPositiveButton("知道了", null)
              .create();
      notice.setOnShowListener(d -> tintDialogButtons(notice, ui));
      notice.show();
      return;
    }

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);

    form.addView(ui.label("计划名称", 13, ui.muted, false));
    EditText nameInput = new EditText(a);
    nameInput.setSingleLine(true);
    nameInput.setText(planName);
    nameInput.setHint("1–120 字");
    BudgetUiKit.styleEditText(nameInput, ui);
    form.addView(nameInput);

    ui.gap(form, 10);
    form.addView(ui.label("备注说明", 13, ui.muted, false));
    EditText noteInput = new EditText(a);
    noteInput.setText(currentRemarks);
    noteInput.setHint("最多 500 字");
    noteInput.setMaxLines(3);
    BudgetUiKit.styleEditText(noteInput, ui);
    form.addView(noteInput);

    ui.gap(form, 10);
    form.addView(ui.label("剩余 " + pendingCount + " 期总手续费（将均摊至待执行期次）", 13, ui.muted, false));
    EditText feeInput = new EditText(a);
    feeInput.setSingleLine(true);
    feeInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    feeInput.setText(pendingFeeTotal.toPlainString());
    BudgetUiKit.styleEditText(feeInput, ui);
    form.addView(feeInput);

    ui.gap(form, 10);
    CheckBox autoCheck = new CheckBox(a);
    autoCheck.setText("到期自动执行入账");
    autoCheck.setTextColor(ui.text);
    autoCheck.setButtonTintList(BudgetUiKit.checkTintList(ui));
    autoCheck.setChecked(currentAutomatic);
    form.addView(autoCheck);

    ScrollView scroll = new ScrollView(a);
    scroll.addView(form);

    androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(a)
        .setTitle("编辑分期计划 · " + planName)
        .setView(scroll)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", null)
        .create();

    dialog.setOnShowListener(d -> {
      tintDialogButtons(dialog, ui);
      dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(v -> {
          try {
            String newName = nameInput.getText().toString().trim();
            if (newName.isEmpty() || newName.length() > 120) {
              throw new IllegalArgumentException("计划名称须为 1–120 字");
            }
            String note = noteInput.getText().toString().trim();
            if (note.length() > 500) {
              throw new IllegalArgumentException("备注不能超过 500 字");
            }
            BigDecimal newFeeTotal = MoneyValues.parse(feeInput.getText().toString().trim(), false);
            if (newFeeTotal.compareTo(MAX_MONEY) > 0) {
              throw new IllegalArgumentException("手续费金额超出支持范围");
            }
            boolean auto = autoCheck.isChecked();

            try (Ledger ledger = new Ledger(a)) {
              SQLiteDatabase db = ledger.getWritableDatabase();
              CreditInstallmentStore.ensure(db);
              db.beginTransaction();
              try {
                try (Cursor arch = db.rawQuery(
                    "SELECT 1 FROM credit_installment_archives WHERE plan_id=? AND restored_at=0 LIMIT 1",
                    new String[]{groupId})) {
                  if (arch.moveToFirst()) {
                    throw new IllegalStateException("已归档分期计划不能修改");
                  }
                }
                JSONObject def;
                long revision;
                int isEnded;
                try (Cursor c = db.rawQuery(
                    "SELECT definition, revision, ended FROM credit_installment_plans WHERE id=?",
                    new String[]{groupId})) {
                  if (!c.moveToFirst()) throw new IllegalStateException("分期计划不存在");
                  def = new JSONObject(c.getString(0));
                  revision = c.getLong(1);
                  isEnded = c.getInt(2);
                }
                if (isEnded == 1) throw new IllegalStateException("分期计划已结束");

                List<Integer> pendingIndexes = new ArrayList<>();
                try (Cursor c = db.rawQuery(
                    "SELECT period_index FROM credit_installment_periods "
                        + "WHERE plan_id=? AND status='pending' ORDER BY period_index ASC",
                    new String[]{groupId})) {
                  while (c.moveToNext()) pendingIndexes.add(c.getInt(0));
                }
                if (pendingIndexes.isEmpty()) {
                  throw new IllegalStateException("没有可调整的待执行期次");
                }

                List<BigDecimal> feeShares = splitCents(newFeeTotal, pendingIndexes.size());
                for (int i = 0; i < pendingIndexes.size(); i++) {
                  ContentValues pv = new ContentValues();
                  pv.put("fee", feeShares.get(i).toPlainString());
                  db.update(
                      "credit_installment_periods",
                      pv,
                      "plan_id=? AND period_index=? AND status='pending'",
                      new String[]{groupId, Integer.toString(pendingIndexes.get(i))});
                }

                BigDecimal totalPlanFee = BigDecimal.ZERO;
                try (Cursor fc = db.rawQuery(
                    "SELECT fee FROM credit_installment_periods WHERE plan_id=?",
                    new String[]{groupId})) {
                  while (fc.moveToNext()) {
                    totalPlanFee = totalPlanFee.add(MoneyValues.parse(fc.getString(0), false));
                  }
                }
                totalPlanFee = totalPlanFee.setScale(2, RoundingMode.HALF_UP);
                if (totalPlanFee.compareTo(MAX_MONEY) > 0) {
                  throw new IllegalArgumentException("手续费金额超出支持范围");
                }

                def.put("name", newName);
                def.put("remarks", note);
                def.put("fee", totalPlanFee.toPlainString());

                BigDecimal planTotal = MoneyValues.parse(def.getString("total"), false);
                List<CreditInstallmentMath.Period> baseSchedule = CreditInstallmentMath.preview(
                    planTotal,
                    totalPlanFee,
                    def.getInt("count"),
                    def.getInt("already"),
                    def.getLong("firstTime"),
                    def.getString("zone"),
                    def.getString("feeMode"),
                    def.getString("remainder"));
                java.util.Map<Integer, CreditInstallmentMath.Amounts> overrides = new java.util.HashMap<>();
                for (CreditInstallmentStore.Item periodItem : CreditInstallmentStore.periods(db, groupId)) {
                  overrides.put(
                      periodItem.index,
                      new CreditInstallmentMath.Amounts(periodItem.principal, periodItem.fee));
                }
                CreditInstallmentMath.override(baseSchedule, overrides, planTotal, totalPlanFee);

                ContentValues planCv = new ContentValues();
                planCv.put("definition", def.toString());
                planCv.put("automatic", auto ? 1 : 0);
                planCv.put("revision", revision + 1);
                planCv.put("last_error", "");
                if (db.update(
                    "credit_installment_plans",
                    planCv,
                    "id=? AND revision=?",
                    new String[]{groupId, Long.toString(revision)}) != 1) {
                  throw new IllegalStateException("分期计划已变化，请重试");
                }
                db.setTransactionSuccessful();
              } finally {
                db.endTransaction();
              }
            }

            CreditInstallmentStore.afterCommit(a);
            dialog.dismiss();
            Toast.makeText(a, "分期计划已更新", Toast.LENGTH_SHORT).show();
            if (onSaved != null) onSaved.run();
          } catch (Exception e) {
            Toast.makeText(a, e.getMessage() == null ? "保存失败" : e.getMessage(), Toast.LENGTH_LONG).show();
          }
        });
    });
    dialog.show();
  }

  /**
   * Shows a dialog to create a new effective-dated CreditPolicy version without mutating
   * historical closed statements.
   */
  public static void showEditPolicyVersionDialog(Activity a, String accountId, Runnable onSaved) {
    if (!alive(a) || accountId == null || accountId.trim().isEmpty()) return;

    final long anchorAt;
    final JSONObject existingPolicy;
    final LocalDate minEffectiveDate;
    try (Ledger ledger = new Ledger(a)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      CreditOpening.ensure(db);
      CreditPolicy.ensure(db);
      CreditClosings.ensure(db);
      db.execSQL(POLICY_VERSIONS_SQL);

      JSONObject profile = AccountProfiles.read(db, accountId);
      if (!"credit".equals(profile.optString("account_type"))
          || !"CNY".equals(profile.optString("currency"))) {
        throw new IllegalArgumentException("仅支持明确为人民币的信用账户");
      }
      try (Cursor c = db.rawQuery(
          "SELECT anchor_at FROM credit_opening_anchors WHERE account_id=?",
          new String[]{accountId})) {
        if (!c.moveToFirst()) throw new IllegalStateException("请先确认信用期初构成");
        anchorAt = c.getLong(0);
      }
      existingPolicy = CreditPolicy.read(db, accountId);
      if (existingPolicy == null) {
        throw new IllegalStateException("请先确认初始信用账期规则");
      }

      String zoneId = existingPolicy.optString("zone", ZoneId.systemDefault().getId());
      LocalDate anchorDate = Instant.ofEpochMilli(anchorAt).atZone(ZoneId.of(zoneId)).toLocalDate();
      LocalDate latestClosed = null;
      try (Cursor c = db.rawQuery(
          "SELECT MAX(statement_date) FROM credit_statement_versions WHERE account_id=?",
          new String[]{accountId})) {
        if (c.moveToFirst() && !c.isNull(0) && !c.getString(0).isEmpty()) {
          latestClosed = LocalDate.parse(c.getString(0));
        }
      }
      minEffectiveDate = latestClosed != null && !latestClosed.isBefore(anchorDate)
          ? latestClosed.plusDays(1)
          : anchorDate.plusDays(1);
    } catch (Exception e) {
      Toast.makeText(a, e.getMessage(), Toast.LENGTH_LONG).show();
      return;
    }

    SettingsUi ui = SettingsUi.create(a);
    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);

    String initialZone = existingPolicy.optString("zone", ZoneId.systemDefault().getId());
    LocalDate today = LocalDate.now(ZoneId.of(initialZone));
    final LocalDate[] effectiveDate = new LocalDate[]{
        today.isBefore(minEffectiveDate) ? minEffectiveDate : today
    };

    form.addView(ui.label("新版本生效日期（不改写历史已出账单）", 13, ui.muted, false));
    ui.gap(form, 4);
    MaterialButton dateButton = new MaterialButton(a);
    dateButton.setText(effectiveDate[0].toString());
    BudgetUiKit.styleOutlinedButton(
        dateButton, ui, ui.accent, BudgetUiKit.outlineVariantColor(ui));
    dateButton.setCornerRadius(ui.dp(20));
    dateButton.setOnClickListener(v -> new DatePickerDialog(
        a,
        (picker, y, m, d) -> {
          effectiveDate[0] = LocalDate.of(y, m + 1, d);
          dateButton.setText(effectiveDate[0].toString());
        },
        effectiveDate[0].getYear(),
        effectiveDate[0].getMonthValue() - 1,
        effectiveDate[0].getDayOfMonth()).show());
    form.addView(dateButton);

    ui.gap(form, 6);
    form.addView(ui.label("账单日 1–31", 13, ui.muted, false));
    EditText billingInput = new EditText(a);
    billingInput.setSingleLine(true);
    billingInput.setInputType(InputType.TYPE_CLASS_NUMBER);
    billingInput.setText(Integer.toString(existingPolicy.optInt("billing_day", 1)));
    BudgetUiKit.styleEditText(billingInput, ui);
    form.addView(billingInput);

    CheckBox sameDayCheck = new CheckBox(a);
    sameDayCheck.setText("账单日当天消费计入本期");
    sameDayCheck.setTextColor(ui.text);
    sameDayCheck.setButtonTintList(BudgetUiKit.checkTintList(ui));
    sameDayCheck.setChecked(existingPolicy.optInt("same_day", 0) == 1);
    form.addView(sameDayCheck);

    Spinner modeSpinner = new Spinner(a);
    modeSpinner.setAdapter(new ArrayAdapter<>(
        a,
        android.R.layout.simple_spinner_dropdown_item,
        new String[]{"固定还款日", "账单日后若干天"}));
    modeSpinner.setSelection("offset".equals(existingPolicy.optString("repay_mode")) ? 1 : 0);
    form.addView(modeSpinner);

    ui.gap(form, 6);
    form.addView(ui.label("还款日 1–31 ／ 间隔 1–60 天", 13, ui.muted, false));
    EditText repayInput = new EditText(a);
    repayInput.setSingleLine(true);
    repayInput.setInputType(InputType.TYPE_CLASS_NUMBER);
    repayInput.setText(Integer.toString(existingPolicy.optInt("repay_value", 20)));
    BudgetUiKit.styleEditText(repayInput, ui);
    form.addView(repayInput);

    ui.gap(form, 6);
    form.addView(ui.label("账期时区", 13, ui.muted, false));
    EditText zoneInput = new EditText(a);
    zoneInput.setSingleLine(true);
    zoneInput.setText(initialZone);
    BudgetUiKit.styleEditText(zoneInput, ui);
    form.addView(zoneInput);

    ui.gap(form, 6);
    form.addView(ui.label("变更原因", 13, ui.muted, false));
    EditText reasonInput = new EditText(a);
    reasonInput.setSingleLine(true);
    reasonInput.setText("调整账单日/还款日规则");
    BudgetUiKit.styleEditText(reasonInput, ui);
    form.addView(reasonInput);

    ScrollView scroll = new ScrollView(a);
    scroll.addView(form);

    androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(a)
        .setTitle("新增生效版本账期规则")
        .setView(scroll)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存新版本", null)
        .create();

    dialog.setOnShowListener(d -> {
      tintDialogButtons(dialog, ui);
      dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(v -> {
          try {
            int billingDay = Integer.parseInt(billingInput.getText().toString().trim());
            boolean sameDay = sameDayCheck.isChecked();
            String repayMode = modeSpinner.getSelectedItemPosition() == 1 ? "offset" : "fixed";
            int repayValue = Integer.parseInt(repayInput.getText().toString().trim());
            ZoneId zone = ZoneId.of(zoneInput.getText().toString().trim());
            String reason = reasonInput.getText().toString().trim();
            if (reason.isEmpty() || reason.length() > 200) {
              throw new IllegalArgumentException("请填写 1–200 字的变更原因");
            }
            if (effectiveDate[0].isBefore(minEffectiveDate)) {
              throw new IllegalArgumentException(
                  "生效日期须晚于历史已出账单及信用期初（不早于 " + minEffectiveDate + "）");
            }
            CreditCycleDates.forDate(
                effectiveDate[0], billingDay, sameDay, repayMode, repayValue, zone);
            long effectiveAt = effectiveDate[0].atStartOfDay(zone).toInstant().toEpochMilli();
            long now = System.currentTimeMillis();

            try (Ledger ledger = new Ledger(a)) {
              SQLiteDatabase db = ledger.getWritableDatabase();
              CreditPolicy.ensure(db);
              CreditClosings.ensure(db);
              db.execSQL(POLICY_VERSIONS_SQL);
              db.beginTransaction();
              try {
                int existingVersions = 0;
                int maxVersion = 0;
                try (Cursor c = db.rawQuery(
                    "SELECT COUNT(*), COALESCE(MAX(policy_version), 0) FROM credit_cycle_policy_versions WHERE account_id=?",
                    new String[]{accountId})) {
                  if (c.moveToFirst()) {
                    existingVersions = c.getInt(0);
                    maxVersion = c.getInt(1);
                  }
                }
                if (existingVersions == 0) {
                  ContentValues base = new ContentValues();
                  base.put("account_id", accountId);
                  base.put("policy_version", existingPolicy.optInt("policy_version", 1));
                  base.put("effective_at", existingPolicy.getLong("anchor_at"));
                  base.put("created_at", existingPolicy.getLong("created_at"));
                  base.put("anchor_at", existingPolicy.getLong("anchor_at"));
                  base.put("billing_day", existingPolicy.getInt("billing_day"));
                  base.put("same_day", existingPolicy.getInt("same_day"));
                  base.put("repay_mode", existingPolicy.getString("repay_mode"));
                  base.put("repay_value", existingPolicy.getInt("repay_value"));
                  base.put("zone", existingPolicy.getString("zone"));
                  base.put("allocation", existingPolicy.getString("allocation"));
                  base.put("reason", "初始已确认规则");
                  db.insertOrThrow("credit_cycle_policy_versions", null, base);
                  maxVersion = Math.max(maxVersion, existingPolicy.optInt("policy_version", 1));
                }

                int nextVersion = maxVersion + 1;
                ContentValues next = new ContentValues();
                next.put("account_id", accountId);
                next.put("policy_version", nextVersion);
                next.put("effective_at", effectiveAt);
                next.put("created_at", now);
                next.put("anchor_at", anchorAt);
                next.put("billing_day", billingDay);
                next.put("same_day", sameDay ? 1 : 0);
                next.put("repay_mode", repayMode);
                next.put("repay_value", repayValue);
                next.put("zone", zone.getId());
                next.put("allocation", "oldest_billed_then_unbilled");
                next.put("reason", reason);
                db.insertOrThrow("credit_cycle_policy_versions", null, next);

                boolean hasClosedStatements;
                try (Cursor c = db.rawQuery(
                    "SELECT 1 FROM credit_statement_versions WHERE account_id=? LIMIT 1",
                    new String[]{accountId})) {
                  hasClosedStatements = c.moveToFirst();
                }
                if (!hasClosedStatements) {
                  ContentValues active = new ContentValues();
                  active.put("billing_day", billingDay);
                  active.put("same_day", sameDay ? 1 : 0);
                  active.put("repay_mode", repayMode);
                  active.put("repay_value", repayValue);
                  active.put("zone", zone.getId());
                  db.update("credit_cycle_policies", active, "account_id=?", new String[]{accountId});
                }

                db.setTransactionSuccessful();
              } finally {
                db.endTransaction();
              }
            }

            dialog.dismiss();
            Toast.makeText(
                a,
                String.format(Locale.CHINA, "已保存新账期规则版本（生效日 %s）", effectiveDate[0]),
                Toast.LENGTH_LONG).show();
            if (onSaved != null) onSaved.run();
          } catch (Exception e) {
            Toast.makeText(a, e.getMessage() == null ? "规则格式无效" : e.getMessage(), Toast.LENGTH_LONG).show();
          }
        });
    });
    dialog.show();
  }

  private static void tintDialogButtons(androidx.appcompat.app.AlertDialog dialog, SettingsUi ui) {
    Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
    if (pos != null) pos.setTextColor(ui.accent);
    Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
    if (neg != null) neg.setTextColor(ui.muted);
    Button neu = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
    if (neu != null) neu.setTextColor(ui.accent);
  }

  /**
   * Validates cash-advance / credit transfer-out against the account's credit limit,
   * current balance, and pending installment reserve.
   */
  public static boolean canCreditTransferOut(SQLiteDatabase db, String accountId, BigDecimal amount) {
    if (db == null || accountId == null || accountId.trim().isEmpty()) return false;
    if (amount == null || amount.signum() <= 0 || amount.scale() > 2) return false;
    try {
      JSONObject profile = AccountProfiles.read(db, accountId);
      if (!"credit".equals(profile.optString("account_type"))) return false;

      BigDecimal currentBalance;
      try (Cursor c = db.rawQuery(
          "SELECT balance FROM asset_accounts WHERE id=?", new String[]{accountId})) {
        if (!c.moveToFirst()) return false;
        currentBalance = MoneyValues.parse(c.getString(0), true);
      }

      JSONObject settings = AccountCreditSettings.read(db, accountId);
      String limitRaw = settings.optString("credit_limit", "").trim();
      if (limitRaw.isEmpty()) return false;

      BigDecimal limit = MoneyValues.parse(limitRaw, false);
      BigDecimal reserved = CreditInstallmentStore.pendingReserved(db, accountId);
      BigDecimal available = limit.add(currentBalance).subtract(reserved);
      return available.compareTo(amount) >= 0;
    } catch (Exception ignored) {
      return false;
    }
  }
}
