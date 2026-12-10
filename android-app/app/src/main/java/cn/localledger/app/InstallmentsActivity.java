package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.ContentValues;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONObject;

/** Installments require explicit confirmation; the unique entry key prevents duplicate posting. */
public final class InstallmentsActivity extends Activity {
  private static final int TAB_ALL = 0;
  private static final int TAB_ACTIVE = 1;
  private static final int TAB_SETTLED = 2;

  private static final class PlanRow {
    final String id, name;
    final BigInteger total;
    final int count, posted;
    final long first;

    PlanRow(String id, String name, BigInteger total, int count, int posted, long first) {
      this.id = id;
      this.name = name;
      this.total = total;
      this.count = count;
      this.posted = posted;
      this.first = first;
    }
  }

  private SettingsUi ui;
  private LinearLayout body;
  private int bg, ink, muted, surface, surfaceContainer, accent;
  private int primaryContainer, onPrimaryContainer, amountGreen, amountRed;
  private int selectedTab = TAB_ALL;
  private String currentPlanId;

  static void createTables(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS installment_plans(id TEXT PRIMARY KEY,name TEXT NOT NULL,total_cents TEXT NOT NULL,period_count INTEGER NOT NULL,first_time INTEGER NOT NULL)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS installment_entries(plan_id TEXT NOT NULL,period INTEGER NOT NULL,bill_id TEXT NOT NULL UNIQUE,PRIMARY KEY(plan_id,period))");
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private LinearLayout col() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  private int withAlpha(int color, int alpha) {
    return (color & 0x00FFFFFF) | (alpha << 24);
  }

  @Override
  protected void onCreate(Bundle b) {
    AppearanceSettings.apply(this);
    super.onCreate(b);
    if (b != null) {
      selectedTab = b.getInt("selectedTab", TAB_ALL);
      currentPlanId = b.getString("currentPlanId");
    }
    if (currentPlanId != null) showPeriods(currentPlanId);
    else showPlans();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (body != null) {
      if (currentPlanId != null) showPeriods(currentPlanId);
      else showPlans();
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    b.putInt("selectedTab", selectedTab);
    b.putString("currentPlanId", currentPlanId);
    super.onSaveInstanceState(b);
  }

  @Override
  public void onBackPressed() {
    if (currentPlanId != null) {
      currentPlanId = null;
      showPlans();
    } else {
      super.onBackPressed();
    }
  }

  private void screen(String title, boolean showFab) {
    ui = SettingsUi.create(this);
    bg = ui.background;
    surface = ui.surface;
    surfaceContainer = Color.parseColor(ui.dark ? "#1D2024" : "#ECEEF4");
    ink = ui.text;
    muted = ui.muted;
    accent = ui.accent;
    primaryContainer = Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
    onPrimaryContainer = Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
    amountGreen = Color.parseColor(ui.dark ? "#5DD4B1" : "#0D7A5F");
    amountRed = Color.parseColor(ui.dark ? "#FFB4AB" : "#BA1A1A");

    LinearLayout root = ui.applyWindow();
    setContentView(root);
    root.addView(ui.toolbar(title, this::onBackPressed));

    FrameLayout stage = new FrameLayout(this);
    root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

    ScrollView scroll = new ScrollView(this);
    scroll.setClipToPadding(false);
    body = col();
    body.setPadding(dp(12), dp(8), dp(12), dp(showFab ? 88 : 24));
    scroll.addView(body);
    stage.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

    if (showFab) {
      ExtendedFloatingActionButton fab = new ExtendedFloatingActionButton(this);
      fab.setText("新增分期");
      fab.setIconResource(R.drawable.reference_ic_action_add);
      fab.setIconTint(ColorStateList.valueOf(onPrimaryContainer));
      fab.setTextColor(onPrimaryContainer);
      fab.setBackgroundTintList(ColorStateList.valueOf(primaryContainer));
      fab.setRippleColor(ColorStateList.valueOf(withAlpha(accent, 30)));
      fab.setOnClickListener(v -> newPlan());
      FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(-2, -2);
      fabLp.gravity = Gravity.BOTTOM | Gravity.END;
      fabLp.setMargins(dp(16), dp(16), dp(16), dp(16));
      stage.addView(fab, fabLp);
    }
  }

  private String date(long time) {
    return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(time));
  }

  private String money(BigInteger cents) {
    return new BigDecimal(cents, 2).setScale(2, RoundingMode.UNNECESSARY).toPlainString();
  }

  private BigInteger periodCents(BigInteger total, int count, int period) {
    BigInteger[] qr = total.divideAndRemainder(BigInteger.valueOf(count));
    return qr[0].add(period <= qr[1].intValue() ? BigInteger.ONE : BigInteger.ZERO);
  }

  private long periodDate(long first, int period) {
    Calendar c = Calendar.getInstance();
    c.setTimeInMillis(first);
    c.add(Calendar.MONTH, period - 1);
    return c.getTimeInMillis();
  }

  private void showPlans() {
    currentPlanId = null;
    screen("分期管理", true);

    // 32dp height filter chips (13sp)
    LinearLayout chips = ui.row();
    String[] labels = {"全部", "进行中", "已结清"};
    for (int i = 0; i < labels.length; i++) {
      final int tab = i;
      boolean active = selectedTab == tab;
      TextView chip = ui.label(labels[i], 13, active ? onPrimaryContainer : muted, active);
      chip.setGravity(Gravity.CENTER);
      chip.setBackground(ui.shape(active ? primaryContainer : surfaceContainer, 16f));
      ui.pad(chip, 16, 0, 16, 0);
      chip.setOnClickListener(
          v -> {
            if (selectedTab != tab) {
              selectedTab = tab;
              showPlans();
            }
          });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(32), 1);
      if (i + 1 < labels.length) lp.rightMargin = dp(8);
      chips.addView(chip, lp);
    }
    LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(-1, -2);
    chipsLp.bottomMargin = dp(12);
    body.addView(chips, chipsLp);

    List<PlanRow> plans = new ArrayList<>();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      createTables(db);
      try (Cursor c =
          db.rawQuery(
              "SELECT p.id,p.name,p.total_cents,p.period_count,p.first_time,(SELECT COUNT(*) FROM installment_entries e WHERE e.plan_id=p.id) FROM installment_plans p ORDER BY p.rowid DESC",
              null)) {
        while (c.moveToNext()) {
          int count = c.getInt(3), posted = c.getInt(5);
          boolean settled = posted >= count;
          if (selectedTab == TAB_ACTIVE && settled) continue;
          if (selectedTab == TAB_SETTLED && !settled) continue;
          plans.add(
              new PlanRow(
                  c.getString(0),
                  c.getString(1),
                  new BigInteger(c.getString(2)),
                  count,
                  posted,
                  c.getLong(4)));
        }
      }
    }

    if (plans.isEmpty()) {
      LinearLayout empty = col();
      empty.setGravity(Gravity.CENTER_HORIZONTAL);
      ui.pad(empty, 24, 36, 24, 36);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_puzzle.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      empty.addView(lottie, new LinearLayout.LayoutParams(dp(180), dp(180)));
      ui.gap(empty, 12);
      TextView emptyTitle = ui.label("暂无分期计划", 14, muted, false);
      emptyTitle.setGravity(Gravity.CENTER);
      empty.addView(emptyTitle);
      ui.gap(empty, 4);
      TextView emptySub = ui.label("按总金额和期数拆分，点击右下角「新增分期」创建", 12, muted, false);
      emptySub.setGravity(Gravity.CENTER);
      empty.addView(emptySub);
      body.addView(empty);
      return;
    }

    int total = plans.size();
    for (int i = 0; i < total; i++) {
      PlanRow plan = plans.get(i);
      int mode = total == 1 ? 3 : (i == 0 ? 0 : (i == total - 1 ? 2 : 1));
      boolean settled = plan.posted >= plan.count;

      LinearLayout card = ui.row();
      ui.pad(card, 16, 14, 16, 14);
      card.setBackground(ui.segmentedShape(surface, mode));
      card.setClickable(true);
      card.setFocusable(true);
      card.setOnClickListener(v -> showPeriods(plan.id));

      LinearLayout left = col();
      LinearLayout titleLine = ui.row();
      TextView nameTv = ui.label(plan.name, 15, ink, true);
      nameTv.setSingleLine(true);
      nameTv.setEllipsize(TextUtils.TruncateAt.END);
      titleLine.addView(nameTv, new LinearLayout.LayoutParams(-2, -2));

      TextView badge =
          ui.label(settled ? "已结清" : "进行中", 10, settled ? amountGreen : onPrimaryContainer, true);
      badge.setBackground(
          ui.shape(settled ? withAlpha(amountGreen, 28) : primaryContainer, 8f));
      ui.pad(badge, 6, 2, 6, 2);
      LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-2, -2);
      bLp.leftMargin = dp(6);
      titleLine.addView(badge, bLp);
      left.addView(titleLine);

      TextView sub =
          ui.label(
              "已入账 " + plan.posted + " / " + plan.count + " 期 · 首期 " + date(plan.first),
              12,
              muted,
              false);
      sub.setPadding(0, dp(4), 0, 0);
      left.addView(sub);
      card.addView(left, new LinearLayout.LayoutParams(0, -2, 1));

      TextView amt = ui.label("¥" + money(plan.total), 15, settled ? amountGreen : ink, true);
      amt.setSingleLine(true);
      LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-2, -2);
      aLp.leftMargin = dp(8);
      card.addView(amt, aLp);

      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
      if (i + 1 < total) lp.bottomMargin = dp(2);
      body.addView(card, lp);
    }
  }

  private EditText field(LinearLayout form, String hint, String value, boolean number) {
    EditText e = new EditText(this);
    e.setSingleLine(true);
    e.setHint(hint);
    e.setText(value);
    if (number) e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    form.addView(e);
    return e;
  }

  private void newPlan() {
    LinearLayout form = col();
    form.setPadding(dp(22), 0, dp(22), 0);
    EditText name = field(form, "名称", "", false),
        amount = field(form, "总金额", "", true),
        count = field(form, "期数", "", true);
    Calendar first = Calendar.getInstance();
    android.widget.Button date = new android.widget.Button(this);
    date.setText(date(first.getTimeInMillis()));
    date.setOnClickListener(
        v ->
            new DatePickerDialog(
                    this,
                    (picker, y, m, d) -> {
                      first.set(y, m, d);
                      date.setText(date(first.getTimeInMillis()));
                    },
                    first.get(Calendar.YEAR),
                    first.get(Calendar.MONTH),
                    first.get(Calendar.DAY_OF_MONTH))
                .show());
    form.addView(date);
    androidx.appcompat.app.AlertDialog dialog =
        new MaterialAlertDialogBuilder(this)
            .setTitle("新增分期")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create();
    dialog.setOnShowListener(
        v ->
            dialog
                .getButton(-1)
                .setOnClickListener(
                    w -> {
                      try {
                        String n = name.getText().toString().trim();
                        BigDecimal total = new BigDecimal(amount.getText().toString().trim());
                        int periods = Integer.parseInt(count.getText().toString().trim());
                        if (n.isEmpty()
                            || total.signum() <= 0
                            || total.scale() > 2
                            || periods < 1
                            || periods > 120) {
                          throw new IllegalArgumentException("请填写名称、有效金额和 1–120 期");
                        }
                        BigInteger cents = total.movePointRight(2).toBigIntegerExact();
                        if (cents.compareTo(BigInteger.valueOf(periods)) < 0) {
                          throw new IllegalArgumentException("总金额不足以为每期分配一分钱");
                        }
                        ContentValues row = new ContentValues();
                        row.put("id", UUID.randomUUID().toString());
                        row.put("name", n);
                        row.put("total_cents", cents.toString());
                        row.put("period_count", periods);
                        row.put("first_time", first.getTimeInMillis());
                        try (Ledger ledger = new Ledger(this)) {
                          SQLiteDatabase db = ledger.getWritableDatabase();
                          createTables(db);
                          db.insertOrThrow("installment_plans", null, row);
                        }
                        dialog.dismiss();
                        showPlans();
                      } catch (Exception ex) {
                        Toast.makeText(this, "保存失败：" + ex.getMessage(), Toast.LENGTH_LONG)
                            .show();
                      }
                    }));
    dialog.show();
  }

  private void showPeriods(String id) {
    currentPlanId = id;
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      createTables(db);
      try (Cursor plan =
          db.rawQuery(
              "SELECT name,total_cents,period_count,first_time FROM installment_plans WHERE id=?",
              new String[] {id})) {
        if (!plan.moveToFirst()) {
          showPlans();
          return;
        }
        String name = plan.getString(0);
        BigInteger total = new BigInteger(plan.getString(1));
        int count = plan.getInt(2);
        long first = plan.getLong(3);
        screen(name, false);

        java.util.HashSet<Integer> posted = new java.util.HashSet<>();
        try (Cursor c =
            db.rawQuery(
                "SELECT period FROM installment_entries WHERE plan_id=?", new String[] {id})) {
          while (c.moveToNext()) posted.add(c.getInt(0));
        }

        // Header summary card (installment_item_header)
        LinearLayout headerCard = col();
        ui.pad(headerCard, 16, 14, 16, 14);
        headerCard.setBackground(ui.segmentedShape(primaryContainer, 3));
        headerCard.addView(
            ui.label("总金额 ¥" + money(total), 18, onPrimaryContainer, true));
        TextView hSub =
            ui.label(
                "已入账 " + posted.size() + " / " + count + " 期 · 首期 " + date(first) + "\n每期确认一次，入账后可在账单中查看",
                12,
                onPrimaryContainer,
                false);
        hSub.setPadding(0, dp(4), 0, 0);
        headerCard.addView(hSub);
        body.addView(headerCard);

        body.addView(ui.sectionTitle("分期明细"));

        for (int i = 1; i <= count; i++) {
          final int period = i;
          BigInteger cents = periodCents(total, count, i);
          long due = periodDate(first, i);
          boolean done = posted.contains(i);
          int mode = count == 1 ? 3 : (i == 1 ? 0 : (i == count ? 2 : 1));

          LinearLayout row = ui.row();
          ui.pad(row, 16, 12, 16, 12);
          row.setBackground(ui.segmentedShape(surface, mode));
          if (!done) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> confirm(id, period));
          }

          LinearLayout left = col();
          left.addView(ui.label("第 " + i + " / " + count + " 期", 15, ink, false));
          TextView dateTv = ui.label(date(due), 12, muted, false);
          dateTv.setPadding(0, dp(4), 0, 0);
          left.addView(dateTv);
          row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));

          LinearLayout right = col();
          right.setGravity(Gravity.END);
          TextView amtTv =
              ui.label("¥" + money(cents), 15, done ? amountGreen : ink, true);
          amtTv.setGravity(Gravity.END);
          right.addView(amtTv);
          TextView statusTv =
              ui.label(
                  done ? "已入账" : "点击入账",
                  11,
                  done ? amountGreen : onPrimaryContainer,
                  true);
          statusTv.setBackground(
              ui.shape(done ? withAlpha(amountGreen, 28) : primaryContainer, 8f));
          ui.pad(statusTv, 6, 2, 6, 2);
          LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-2, -2);
          sLp.topMargin = dp(4);
          right.addView(statusTv, sLp);
          row.addView(right);

          LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
          if (i < count) lp.bottomMargin = dp(2);
          body.addView(row, lp);
        }
      }
    }
  }

  private void confirm(String id, int period) {
    new MaterialAlertDialogBuilder(this)
        .setTitle("确认入账？")
        .setMessage("确认后会生成一笔支出账单。")
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "确认",
            (dialog, w) -> {
              try (Ledger ledger = new Ledger(this)) {
                SQLiteDatabase db = ledger.getWritableDatabase();
                createTables(db);
                db.beginTransaction();
                try (Cursor plan =
                    db.rawQuery(
                        "SELECT name,total_cents,period_count,first_time FROM installment_plans WHERE id=?",
                        new String[] {id})) {
                  if (!plan.moveToFirst()) throw new IllegalStateException("分期计划不存在");
                  int count = plan.getInt(2);
                  if (period < 1 || period > count) throw new IllegalArgumentException("期数无效");
                  String billId = UUID.randomUUID().toString();
                  ContentValues entry = new ContentValues();
                  entry.put("plan_id", id);
                  entry.put("period", period);
                  entry.put("bill_id", billId);
                  db.insertOrThrow("installment_entries", null, entry);
                  long time = periodDate(plan.getLong(3), period);
                  JSONObject bill = new JSONObject();
                  bill.put("billId", billId);
                  bill.put("transactionTime", time);
                  bill.put(
                      "amount",
                      new BigDecimal(
                          periodCents(new BigInteger(plan.getString(1)), count, period), 2));
                  bill.put("transactionType", "expenses");
                  bill.put("category", "other");
                  bill.put("merchant_name", plan.getString(0));
                  bill.put("type", "installment_bill");
                  bill.put("installmentPlanId", id);
                  bill.put("installmentPeriod", period);
                  bill.put("isDuplicate", false);
                  ContentValues row = new ContentValues();
                  row.put("id", billId);
                  row.put("transaction_time", time);
                  row.put("raw", bill.toString());
                  db.insertOrThrow("bills", null, row);
                  db.setTransactionSuccessful();
                } finally {
                  db.endTransaction();
                }
                Toast.makeText(this, "已入账", Toast.LENGTH_SHORT).show();
                showPeriods(id);
              } catch (Exception ex) {
                Toast.makeText(this, "入账失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
              }
            })
        .show();
  }
}


