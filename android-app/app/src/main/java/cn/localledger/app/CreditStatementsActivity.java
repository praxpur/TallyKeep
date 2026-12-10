package cn.localledger.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.math.BigDecimal;

/** Account-local statement calculation; it never claims to read a bank's current bill. */
public final class CreditStatementsActivity extends Activity {
  private SettingsUi ui;
  private String account;
  private LinearLayout body;
  private int ink, muted, surface, primaryContainer, onPrimaryContainer, amountGreen, amountRed;

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private LinearLayout col() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  private String money(BigDecimal n) {
    return n.setScale(2).toPlainString();
  }

  private int withAlpha(int color, int alpha) {
    return (color & 0x00FFFFFF) | (alpha << 24);
  }

  @Override
  public void onCreate(Bundle state) {
    AppearanceSettings.apply(this);
    super.onCreate(state);
    account = getIntent().getStringExtra("account_id");
    show();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (body != null) show();
  }

  private void segmentedCard(String title, String note, int mode, int gapDp, Runnable action) {
    LinearLayout box = col();
    box.setPadding(dp(16), dp(14), dp(16), dp(14));
    box.setBackground(ui.segmentedShape(surface, mode));
    LinearLayout row = ui.row();
    LinearLayout textCol = col();
    textCol.addView(ui.label(title, 15, ink, true));
    if (note != null && !note.isEmpty()) {
      TextView description = ui.label(note, 12, muted, false);
      description.setPadding(0, dp(4), 0, 0);
      textCol.addView(description);
    }
    row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));
    if (action != null) {
      row.addView(ui.label("›", 22, muted, false));
      box.setClickable(true);
      box.setFocusable(true);
      box.setOnClickListener(v -> action.run());
    }
    box.addView(row);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(gapDp);
    body.addView(box, lp);
  }

  private void show() {
    ui = SettingsUi.create(this);
    ink = ui.text;
    muted = ui.muted;
    surface = ui.surface;
    primaryContainer = Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
    onPrimaryContainer = Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
    amountGreen = Color.parseColor(ui.dark ? "#5DD4B1" : "#0D7A5F");
    amountRed = Color.parseColor(ui.dark ? "#FFB4AB" : "#BA1A1A");

    LinearLayout root = ui.applyWindow();
    setContentView(root);
    root.addView(ui.toolbar("信用账期", this::finish));

    FrameLayout stage = new FrameLayout(this);
    root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

    ScrollView scroll = new ScrollView(this);
    scroll.setClipToPadding(false);
    body = col();
    body.setPadding(dp(12), dp(8), dp(12), dp(88));
    scroll.addView(body);
    stage.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

    boolean canRepay = false;
    try (Ledger ledger = new Ledger(this)) {
      CreditLedgerView.State state =
          CreditLedgerView.load(ledger.getWritableDatabase(), account);

      LinearLayout hero = col();
      ui.pad(hero, 16, 16, 16, 16);
      hero.setBackground(ui.segmentedShape(primaryContainer, 3));
      hero.addView(ui.label("账户当前账内余额", 12, onPrimaryContainer, false));
      TextView balTv = ui.label("¥" + money(state.actualBalance), 24, onPrimaryContainer, true);
      balTv.setPadding(0, dp(4), 0, dp(4));
      hero.addView(balTv);
      hero.addView(ui.label("负数表示欠款；不是银行实时数据。", 11, onPrimaryContainer, false));

      org.json.JSONObject creditInfo =
          AccountCreditSettings.read(ledger.getWritableDatabase(), account);
      String configuredLimit = creditInfo.optString("credit_limit", "");
      if (!configuredLimit.isEmpty() && state.pending.isEmpty()) {
        BigDecimal limit = MoneyValues.parse(configuredLimit, false);
        BigDecimal reserved = CreditInstallmentStore.pendingReserved(ledger.getWritableDatabase(), account);
        TextView availTv =
            ui.label(
                "账内可用额度估算 ¥"
                    + money(limit.add(state.actualBalance).subtract(reserved))
                    + "（设置额度 ¥"
                    + money(limit)
                    + "，未入账分期占额 ¥"
                    + money(reserved)
                    + "）",
                11,
                onPrimaryContainer,
                false);
        availTv.setPadding(0, dp(6), 0, 0);
        hero.addView(availTv);
      }
      LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(-1, -2);
      heroLp.bottomMargin = dp(10);
      body.addView(hero, heroLp);

      body.addView(ui.sectionTitle("账期设置与工具"));
      segmentedCard("信用期初", "查看或确认开账时的欠款与溢缴构成。", 0, 2, () -> CreditOpening.configure(this, account, this::show));
      segmentedCard("账期规则", "确认账单日、当天归属、时区与入款分配顺序。", 1, 2, () -> CreditPolicy.configure(this, account, this::show));
      segmentedCard(
          "更新账期规则版本",
          "仅对生效日期起的新账期生效，不回溯修改已出账快照。",
          1,
          2,
          () -> {
            try {
              CreditGapHelper.showEditPolicyVersionDialog(this, account, this::show);
            } catch (Exception error) {
              Toast.makeText(
                      this,
                      error.getMessage() == null ? "请先确认信用期初与初始账期规则" : error.getMessage(),
                      Toast.LENGTH_LONG)
                  .show();
            }
          });
      segmentedCard("还款提醒", "选择提前提醒与到期当天提醒；仅使用可核对的账内应还。", 1, 2, () -> CreditDueReminders.show(this, account, this::show));
      segmentedCard(
          "年费管理",
          "设置门槛并选择符合银行条件的交易，核对账内达标进度。",
          1,
          2,
          () ->
              startActivity(
                  new android.content.Intent(this, AnnualFeeActivity.class)
                      .putExtra("account_id", account)));
      segmentedCard(
          "信用分期",
          "消费分期、账单分期和未入账占额预览。",
          2,
          10,
          () ->
              startActivity(
                  new android.content.Intent(this, CreditInstallmentsActivity.class)
                      .putExtra("account_id", account)));

      if (!state.pending.isEmpty()) {
        body.addView(ui.sectionTitle("待核对事项"));
        int pCount = state.pending.size();
        segmentedCard("账期尚待核对", "记录不足或发生历史变更，暂不显示可直接用于还款的金额。", 0, 2, null);
        for (int i = 0; i < pCount; i++) {
          int mode = (!state.closingChanges.isEmpty() || i + 1 < pCount) ? 1 : 2;
          segmentedCard("待核对", state.pending.get(i), mode, mode == 2 ? 10 : 2, null);
        }
        if (!state.closingChanges.isEmpty()) {
          segmentedCard(
              "复核历史更正",
              "保留原出账快照，追加更正版本；不修改账户余额。",
              2,
              10,
              () -> reviewClosings(state.closingChanges));
        }
      } else {
        canRepay = true;
        CreditStatementEngine.Result result = state.result;
        BigDecimal billed = BigDecimal.ZERO, unbilled = BigDecimal.ZERO;
        for (CreditStatementEngine.Bucket bucket : result.buckets) {
          if (bucket.closed) billed = billed.add(bucket.remaining);
          else unbilled = unbilled.add(bucket.remaining);
        }

        body.addView(ui.sectionTitle("账期应还明细"));
        LinearLayout billedCard = ui.row();
        ui.pad(billedCard, 16, 14, 16, 14);
        billedCard.setBackground(ui.segmentedShape(surface, result.buckets.isEmpty() ? 3 : 0));
        LinearLayout bLeft = col();
        bLeft.addView(ui.label("账内已出账未还", 14, ink, true));
        TextView bSub =
            ui.label(
                "待出账欠款 ¥" + money(unbilled) + " · 溢缴款 ¥" + money(result.overpayment),
                12,
                muted,
                false);
        bSub.setPadding(0, dp(4), 0, 0);
        bLeft.addView(bSub);
        billedCard.addView(bLeft, new LinearLayout.LayoutParams(0, -2, 1));
        billedCard.addView(
            ui.label("¥" + money(billed), 16, billed.signum() > 0 ? amountRed : amountGreen, true));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
        bLp.bottomMargin = dp(result.buckets.isEmpty() ? 10 : 2);
        body.addView(billedCard, bLp);

        if (result.buckets.isEmpty()) {
          LinearLayout empty = col();
          empty.setGravity(Gravity.CENTER_HORIZONTAL);
          ui.pad(empty, 24, 24, 24, 24);
          LottieAnimationView lottie = new LottieAnimationView(this);
          lottie.setAnimation("reference_puzzle.json");
          lottie.setRepeatCount(LottieDrawable.INFINITE);
          lottie.playAnimation();
          empty.addView(lottie, new LinearLayout.LayoutParams(dp(150), dp(150)));
          ui.gap(empty, 8);
          TextView emptyTv = ui.label("暂无账期欠款明细", 13, muted, false);
          emptyTv.setGravity(Gravity.CENTER);
          empty.addView(emptyTv);
          body.addView(empty);
        } else {
          int bCount = result.buckets.size();
          for (int i = 0; i < bCount; i++) {
            CreditStatementEngine.Bucket bucket = result.buckets.get(i);
            int mode = i == bCount - 1 ? 2 : 1;
            String title =
                bucket.statementDate == null ? "开账前已出账合计" : bucket.statementDate + " 出账";
            String issued =
                bucket.grossKnown && bucket.issued != null
                    ? (bucket.closed ? "已出账金额 ¥" : "本期待出账净额 ¥") + money(bucket.issued)
                    : "原始出账额未确认，仅保留期初净欠款";
            String note =
                issued
                    + (bucket.repaymentDate == null
                        ? "\n开账前欠款的原银行还款日未确认"
                        : "\n还款日 " + bucket.repaymentDate)
                    + (bucket.closed ? " · 已到出账日" : " · 尚未出账");

            LinearLayout bucketCard = ui.row();
            ui.pad(bucketCard, 16, 12, 16, 12);
            bucketCard.setBackground(ui.segmentedShape(surface, mode));
            LinearLayout bl = col();
            bl.addView(ui.label(title, 15, ink, true));
            TextView bn = ui.label(note, 12, muted, false);
            bn.setPadding(0, dp(4), 0, 0);
            bl.addView(bn);
            bucketCard.addView(bl, new LinearLayout.LayoutParams(0, -2, 1));
            bucketCard.addView(
                ui.label(
                    "¥" + money(bucket.remaining),
                    15,
                    bucket.remaining.signum() > 0 ? amountRed : amountGreen,
                    true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(i + 1 < bCount ? 2 : 10);
            body.addView(bucketCard, lp);
          }
        }

        body.addView(ui.sectionTitle("记录与说明"));
        StringBuilder history = new StringBuilder();
        for (String row : CreditClosings.history(ledger.getWritableDatabase(), account)) {
          if (history.length() > 0) history.append("\n");
          history.append(row);
        }
        segmentedCard(
            "账内出账与更正记录",
            history.length() == 0 ? "尚无已确认的完整账期快照" : history.toString(),
            0,
            2,
            null);
        segmentedCard(
            "统计口径",
            "已到出账日的完整账期保留账内快照，历史消费变更需复核更正。本页不连接银行，不代替银行账单。",
            2,
            0,
            null);
      }
    } catch (Exception error) {
      segmentedCard(
          "尚不能计算账期",
          error.getMessage() == null ? "请先核对期初和账期规则。" : error.getMessage(),
          3,
          0,
          null);
    }

    if (canRepay) {
      ExtendedFloatingActionButton fab = new ExtendedFloatingActionButton(this);
      fab.setText("信用还款");
      fab.setIconResource(R.drawable.reference_ic_action_add);
      fab.setIconTint(ColorStateList.valueOf(onPrimaryContainer));
      fab.setTextColor(onPrimaryContainer);
      fab.setBackgroundTintList(ColorStateList.valueOf(primaryContainer));
      fab.setRippleColor(ColorStateList.valueOf(withAlpha(ui.accent, 30)));
      fab.setOnClickListener(v -> CreditRepayments.create(this, account, this::show));
      FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(-2, -2);
      fabLp.gravity = Gravity.BOTTOM | Gravity.END;
      fabLp.setMargins(dp(16), dp(16), dp(16), dp(16));
      stage.addView(fab, fabLp);
    }
  }
 private void reviewClosings(java.util.List<CreditClosings.Change> expected){LinearLayout form=col();form.setPadding(dp(20),0,dp(20),0);StringBuilder explanation=new StringBuilder("以下为账内历史记录更正，银行原账单不会被修改。原快照将保留，不影响账户余额。\n");for(CreditClosings.Change change:expected)explanation.append(change.statementDate).append("：¥").append(change.oldIssued).append(" → ¥").append(change.newIssued).append("\n");TextView summary=new TextView(this);summary.setText(explanation.toString());form.addView(summary);EditText reason=new EditText(this);reason.setHint("更正原因（必填，最多300字）");form.addView(reason);ScrollView scroll=new ScrollView(this);scroll.addView(form);androidx.appcompat.app.AlertDialog dialog=new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("复核账内出账更正").setView(scroll).setNegativeButton("取消",null).setPositiveButton("确认追加更正",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{String note=reason.getText().toString().trim();if(note.isEmpty()||note.length()>300){reason.setError("请填写1–300字原因");return;}try(Ledger ledger=new Ledger(this)){android.database.sqlite.SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();try{CreditLedgerView.State current=CreditLedgerView.load(db,account);if(current.closingChanges.size()!=expected.size()||current.pending.size()!=current.closingChanges.size())throw new IllegalStateException("账期状态已变化，请重新查看");for(CreditClosings.Change change:expected){boolean match=false;for(CreditClosings.Change actual:current.closingChanges)if(actual.bucketId.equals(change.bucketId)&&actual.oldVersion==change.oldVersion&&actual.newHash.equals(change.newHash)&&actual.newIssued.equals(change.newIssued))match=true;if(!match)throw new IllegalStateException("出账记录已变化，请重新复核");}CreditClosings.accept(db,account,current.closingChanges,note);db.setTransactionSuccessful();}finally{db.endTransaction();}}catch(Exception error){Toast.makeText(this,"更正未保存："+error.getMessage(),Toast.LENGTH_LONG).show();return;}dialog.dismiss();CreditDueReminders.requestCheck(this);show();}));dialog.show();}

 @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);for(String permission:permissions)if(android.Manifest.permission.POST_NOTIFICATIONS.equals(permission))CreditDueReminders.requestCheck(this);}

}
