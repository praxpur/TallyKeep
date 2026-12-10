package cn.localledger.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/** Half-screen bottom sheet presenting bill details and quick actions from the home list. */
final class BillDetailSheet {
  private static final class DetailEntry {
    final String title;
    final String value;

    DetailEntry(String title, String value) {
      this.title = title;
      this.value = value;
    }
  }

  private BillDetailSheet() {}

  static BottomSheetDialog show(
      Activity activity, JSONObject bill, Runnable onDelete, Runnable onChanged) {
    if (activity == null || bill == null || activity.isFinishing() || activity.isDestroyed()) {
      return null;
    }
    if (!bill.optString("creditInstallmentId", "").isEmpty()) {
      return showInstallment(activity, bill.optString("billId"), onChanged);
    }
    if ("transfer".equals(bill.optString("transactionType"))) {
      if ("credit_repayment".equals(bill.optString("transferKind"))) {
        return showCreditRepayment(activity, bill, onDelete);
      }
      return showTransfer(activity, bill, onDelete, onChanged);
    }
    return showStandardBill(activity, bill, onDelete, onChanged);
  }

  private static BottomSheetDialog showStandardBill(
      Activity activity, JSONObject bill, Runnable onDelete, Runnable onChanged) {
    SettingsUi ui = SettingsUi.create(activity);
    boolean incoming = "income".equals(bill.optString("transactionType"));
    boolean isRefund = BillAccounting.refund(bill);

    String code = bill.optString("category");
    String categoryName;
    String iconKey;
    String accountName = "";
    String extrasSummary;
    try (Ledger db = new Ledger(activity)) {
      Map<String, CategoryStore.Category> catMap = CategoryStore.byId(db.getReadableDatabase());
      CategoryStore.Category catObj = catMap.get(code);
      categoryName = CategoryStore.displayName(catMap, code);
      iconKey = catObj != null ? catObj.iconKey : code;
      String accountId = bill.optString("accountId", "");
      if (!accountId.isEmpty()) {
        try (Cursor c =
            db.getReadableDatabase()
                .rawQuery("SELECT name FROM asset_accounts WHERE id=?", new String[] {accountId})) {
          if (c.moveToFirst()) accountName = c.getString(0);
        }
      }
      extrasSummary = BillExtras.formatSummary(db.getReadableDatabase(), bill);
    }

    String title = bill.optString("merchant_name");
    if (title.isEmpty()) title = bill.optString("product_name");
    if (title.isEmpty()) title = categoryName;
    if (isRefund) title = "退款 · " + title;

    String timeText = formatDate(bill.optLong("transactionTime"));
    String amountText = (incoming ? "+" : "−") + "¥" + bill.optString("amount");
    int amountColor = incoming ? BudgetUiKit.okColor(ui) : BudgetUiKit.errorColor(ui);
    int iconRes = ReferenceCategoryIcon.resource(iconKey, categoryName, incoming);
    int iconBg =
        incoming
            ? (ui.dark ? 0xff005049 : 0xffd6eeeb)
            : (ui.dark ? 0xff8c1d18 : 0xfff9dedc);
    int iconTint =
        incoming
            ? (ui.dark ? 0xff4ddac8 : 0xff006a60)
            : (ui.dark ? 0xfff2b8b5 : 0xffb3261e);

    String reimburseStatus = bill.optString("reimburseStatus", ReimbursementStore.STATUS_NONE);
    String reimburseText =
        ReimbursementStore.STATUS_PENDING.equals(reimburseStatus)
            ? "待报销"
            : (ReimbursementStore.STATUS_DONE.equals(reimburseStatus) ? "已报销" : "");

    List<DetailEntry> entries = new ArrayList<>();
    addEntry(
        entries,
        "收支类型",
        isRefund ? (incoming ? "支出退款" : "收入退款") : (incoming ? "收入" : "支出"));
    addEntry(entries, "分类", categoryName);
    addEntry(entries, "交易时间", timeText);
    addEntry(entries, "账户", accountName);
    addEntry(entries, "商户", bill.optString("merchant_name"));
    addEntry(entries, "商品", bill.optString("product_name"));
    addEntry(entries, "支付来源", bill.optString("paymentSource"));
    addEntry(entries, "支付方式", bill.optString("paymentMethod"));
    addEntry(entries, "交易状态", bill.optString("transactionStatus"));
    addEntry(entries, "订单号", bill.optString("orderNumber"));
    addEntry(entries, "备注", bill.optString("remarks"));
    addEntry(entries, "扩展信息", extrasSummary);
    addEntry(entries, "报销状态", reimburseText);
    if (bill.optBoolean("isDuplicate")) {
      addEntry(entries, "记录提示", "疑似重复，请核对");
    }

    BottomSheetDialog dialog = new BottomSheetDialog(activity);
    List<Chip> chips = new ArrayList<>();
    if (!ReimbursementStore.STATUS_DONE.equals(reimburseStatus)) {
      boolean pending = ReimbursementStore.STATUS_PENDING.equals(reimburseStatus);
      chips.add(
          actionChip(
              ui,
              pending ? "取消待报销" : "标记待报销",
              pending,
              () -> {
                try (Ledger db = new Ledger(activity)) {
                  ReimbursementStore.markPending(
                      db.getWritableDatabase(), bill.optString("billId"), !pending);
                  dialog.dismiss();
                  if (onChanged != null) onChanged.run();
                  Toast.makeText(
                          activity,
                          pending ? "已取消待报销" : "已标记为待报销",
                          Toast.LENGTH_SHORT)
                      .show();
                } catch (Exception e) {
                  new MaterialAlertDialogBuilder(activity)
                      .setMessage(e.getMessage() == null ? "操作失败，请重试。" : e.getMessage())
                      .setPositiveButton("知道了", null)
                      .show();
                }
              }));
    }
    if (!incoming && !isRefund) {
      chips.add(
          actionChip(
              ui,
              "转为信用消费分期",
              false,
              () -> {
                dialog.dismiss();
                CreditInstallmentsActivity.startConversion(activity, bill);
              }));
    }
    chips.add(
        actionChip(
            ui,
            "拆分账单",
            false,
            () -> {
              dialog.dismiss();
              BillRelations.split(activity, bill, onChanged);
            }));
    chips.add(
        actionChip(
            ui,
            "关联账单",
            false,
            () -> {
              dialog.dismiss();
              BillRelations.links(activity, bill, onChanged);
            }));
    if (!isRefund) {
      chips.add(
          actionChip(
              ui,
              incoming ? "退回收入" : "创建退款",
              false,
              () -> {
                dialog.dismiss();
                Refunds.create(activity, bill, onChanged);
              }));
      chips.add(
          actionChip(
              ui,
              "退款记录",
              false,
              () -> {
                dialog.dismiss();
                Refunds.list(activity, bill, onChanged);
              }));
    }

    MaterialButton deleteBtn =
        outlinedActionButton(
            ui,
            "删除",
            BudgetUiKit.errorColor(ui),
            BudgetUiKit.outlineVariantColor(ui),
            () -> {
              dialog.dismiss();
              if (onDelete != null) onDelete.run();
            });
    MaterialButton editBtn =
        primaryActionButton(
            ui,
            "编辑",
            () -> {
              dialog.dismiss();
              EditBillDialog.show(activity, bill, onChanged);
            });

    return presentSheet(
        activity,
        dialog,
        ui,
        iconRes,
        iconBg,
        iconTint,
        title,
        categoryName + " · " + timeText,
        amountText,
        amountColor,
        entries,
        null,
        chips,
        deleteBtn,
        editBtn);
  }

  private static BottomSheetDialog showTransfer(
      Activity activity, JSONObject bill, Runnable onDelete, Runnable onChanged) {
    SettingsUi ui = SettingsUi.create(activity);
    String from = TransferDetails.account(activity, bill.optString("fromAccountId"));
    String to = TransferDetails.account(activity, bill.optString("toAccountId"));
    String timeText = formatDate(bill.optLong("transactionTime"));

    List<DetailEntry> entries = new ArrayList<>();
    addEntry(entries, "收支类型", "账户互转");
    addEntry(entries, "转出账户", from);
    addEntry(entries, "转入账户", to);
    addEntry(entries, "交易时间", timeText);
    addEntry(entries, "备注", bill.optString("remarks"));

    BottomSheetDialog dialog = new BottomSheetDialog(activity);
    MaterialButton deleteBtn =
        outlinedActionButton(
            ui,
            "删除",
            BudgetUiKit.errorColor(ui),
            BudgetUiKit.outlineVariantColor(ui),
            () -> {
              dialog.dismiss();
              if (onDelete != null) onDelete.run();
            });
    MaterialButton editBtn =
        primaryActionButton(
            ui,
            "编辑",
            () -> {
              dialog.dismiss();
              TransferDetails.edit(activity, bill, onChanged);
            });

    return presentSheet(
        activity,
        dialog,
        ui,
        ReferenceCategoryIcon.resource("transfer", "账户互转", false),
        ui.dark ? 0xff42474e : 0xffdfe2eb,
        ui.dark ? 0xffc3c7cf : 0xff42474e,
        "账户互转",
        timeText,
        "↔¥" + bill.optString("amount"),
        ui.text,
        entries,
        "仅支持人民币同额互转，不计手续费。",
        null,
        deleteBtn,
        editBtn);
  }

  private static BottomSheetDialog showCreditRepayment(
      Activity activity, JSONObject bill, Runnable onDelete) {
    SettingsUi ui = SettingsUi.create(activity);
    String from = CreditRepayments.accountName(activity, bill.optString("fromAccountId"));
    String to = CreditRepayments.accountName(activity, bill.optString("toAccountId"));
    String timeText = formatDate(bill.optLong("transactionTime"));

    List<DetailEntry> entries = new ArrayList<>();
    addEntry(entries, "收支类型", "信用还款");
    addEntry(entries, "付款账户", from);
    addEntry(entries, "信用账户", to);
    addEntry(entries, "交易时间", timeText);
    addEntry(entries, "备注", bill.optString("remarks"));

    BottomSheetDialog dialog = new BottomSheetDialog(activity);
    MaterialButton trashBtn =
        outlinedActionButton(
            ui,
            "移入回收站",
            BudgetUiKit.errorColor(ui),
            BudgetUiKit.outlineVariantColor(ui),
            () -> {
              dialog.dismiss();
              if (onDelete != null) onDelete.run();
            });
    MaterialButton closeBtn = primaryActionButton(ui, "关闭", dialog::dismiss);

    return presentSheet(
        activity,
        dialog,
        ui,
        ReferenceCategoryIcon.resource("transfer", "信用还款", false),
        ui.dark ? 0xff42474e : 0xffdfe2eb,
        ui.dark ? 0xffc3c7cf : 0xff42474e,
        "信用还款",
        timeText,
        "↔¥" + bill.optString("amount"),
        ui.text,
        entries,
        "这是已完成还款的账内记录，不是向银行发起扣款。本金不计收支。\n如需更正，请先移入回收站，再重新记录；回收会撤销两边余额变化。",
        null,
        trashBtn,
        closeBtn);
  }

  private static BottomSheetDialog showInstallment(
      Activity activity, String id, Runnable onChanged) {
    JSONObject bill;
    try {
      bill = InstallmentBillDetails.read(activity, id);
    } catch (Exception e) {
      Toast.makeText(activity, e.getMessage(), Toast.LENGTH_LONG).show();
      return null;
    }
    SettingsUi ui = SettingsUi.create(activity);
    boolean incoming = "income".equals(bill.optString("transactionType"));
    String periodLabel = InstallmentBillDetails.label(bill);
    String rawCat = bill.optString("category");
    String categoryName = CategoryNames.display(rawCat);
    int iconRes = ReferenceCategoryIcon.resource(rawCat, categoryName, incoming);
    try (Ledger db = new Ledger(activity)) {
      Map<String, CategoryStore.Category> catMap = CategoryStore.byId(db.getReadableDatabase());
      categoryName = CategoryStore.displayName(catMap, rawCat);
      iconRes = CategoryStore.iconResource(catMap, rawCat, incoming);
    } catch (Exception ignored) {}
    String timeText = formatDate(bill.optLong("transactionTime"));

    List<DetailEntry> entries = new ArrayList<>();
    addEntry(entries, "分期期次", periodLabel);
    addEntry(entries, "分类", categoryName);
    addEntry(entries, "交易时间", timeText);
    addEntry(entries, "商户", bill.optString("merchant_name"));
    addEntry(entries, "备注", bill.optString("remarks"));

    BottomSheetDialog dialog = new BottomSheetDialog(activity);
    List<Chip> chips = new ArrayList<>();
    if (InstallmentRefundPolicy.eligible(bill)) {
      chips.add(
          actionChip(
              ui,
              "退回本笔已入账金额",
              false,
              () -> {
                dialog.dismiss();
                Refunds.create(activity, bill, onChanged);
              }));
      chips.add(
          actionChip(
              ui,
              "本笔退款记录",
              false,
              () -> {
                dialog.dismiss();
                Refunds.list(activity, bill, onChanged);
              }));
    }

    MaterialButton manageBtn =
        outlinedActionButton(
            ui,
            "分期管理",
            ui.accent,
            BudgetUiKit.outlineVariantColor(ui),
            () -> {
              dialog.dismiss();
              activity.startActivity(
                  new Intent(activity, CreditInstallmentsActivity.class)
                      .putExtra("account_id", bill.optString("accountId"))
                      .putExtra("plan_id", bill.optString("creditInstallmentId")));
            });
    MaterialButton editBtn =
        primaryActionButton(
            ui,
            "编辑描述",
            () -> {
              dialog.dismiss();
              EditBillDialog.show(activity, bill, onChanged);
            });

    return presentSheet(
        activity,
        dialog,
        ui,
        iconRes,
        incoming ? (ui.dark ? 0xff005049 : 0xffd6eeeb) : (ui.dark ? 0xff8c1d18 : 0xfff9dedc),
        incoming ? (ui.dark ? 0xff4ddac8 : 0xff006a60) : (ui.dark ? 0xfff2b8b5 : 0xffb3261e),
        periodLabel,
        categoryName + " · " + timeText,
        (incoming ? "+" : "−") + "¥" + bill.optString("amount"),
        incoming ? BudgetUiKit.okColor(ui) : BudgetUiKit.errorColor(ui),
        entries,
        "金额、日期、账户及期次由分期管理维护。归档、恢复和删除需整组操作。",
        chips,
        manageBtn,
        editBtn);
  }

  private static BottomSheetDialog presentSheet(
      Activity activity,
      BottomSheetDialog dialog,
      SettingsUi ui,
      int iconRes,
      int iconBgColor,
      int iconTintColor,
      String title,
      String subtitle,
      String amountText,
      int amountColor,
      List<DetailEntry> entries,
      String noteText,
      List<Chip> actionChips,
      MaterialButton leftBtn,
      MaterialButton rightBtn) {
    int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
    int baseSheetHeight =
        Math.min(
            screenHeight - ui.dp(48),
            Math.max(Math.round(screenHeight * 0.55f), ui.dp(260)));

    LinearLayout root = ui.col();
    GradientDrawable sheetBg = new GradientDrawable();
    sheetBg.setColor(ui.background);
    float topRadius = ui.dp(28);
    sheetBg.setCornerRadii(new float[] {topRadius, topRadius, topRadius, topRadius, 0, 0, 0, 0});
    root.setBackground(sheetBg);

    // Top drag handle
    View handle = new View(activity);
    handle.setBackground(ui.shape(BudgetUiKit.outlineVariantColor(ui), 2f));
    LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(ui.dp(32), ui.dp(4));
    handleLp.gravity = Gravity.CENTER_HORIZONTAL;
    handleLp.topMargin = ui.dp(10);
    handleLp.bottomMargin = ui.dp(6);
    root.addView(handle, handleLp);

    // Fixed header: category icon + title/subtitle + signed amount
    LinearLayout header = ui.row();
    ui.pad(header, 20, 6, 20, 14);
    ImageView icon = new ImageView(activity);
    icon.setImageResource(iconRes);
    icon.setImageTintList(ColorStateList.valueOf(iconTintColor));
    icon.setBackground(ui.shape(iconBgColor, 18f));
    ui.pad(icon, 8, 8, 8, 8);
    header.addView(icon, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));

    LinearLayout titleCol = ui.col();
    TextView titleView = ui.label(title, 17, ui.text, true);
    titleView.setSingleLine(true);
    titleView.setEllipsize(TextUtils.TruncateAt.END);
    titleCol.addView(titleView);

    if (subtitle != null && !subtitle.isEmpty()) {
      TextView subView = ui.label(subtitle, 12, ui.muted, false);
      subView.setSingleLine(true);
      subView.setEllipsize(TextUtils.TruncateAt.END);
      LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
      subLp.topMargin = ui.dp(2);
      titleCol.addView(subView, subLp);
    }
    LinearLayout.LayoutParams titleColLp = new LinearLayout.LayoutParams(0, -2, 1f);
    titleColLp.leftMargin = ui.dp(12);
    titleColLp.rightMargin = ui.dp(12);
    header.addView(titleCol, titleColLp);

    TextView amountView = ui.label(amountText, 22, amountColor, true);
    amountView.setSingleLine(true);
    header.addView(amountView);
    root.addView(header);
    root.addView(fullDivider(ui));

    // Scrollable detail fields + optional note + quick action chips
    NestedScrollView scroll = new NestedScrollView(activity);
    scroll.setFillViewport(false);
    scroll.setClipToPadding(false);
    LinearLayout body = ui.col();
    ui.pad(body, 16, 12, 16, 16);

    if (!entries.isEmpty()) {
      LinearLayout card = ui.col();
      card.setBackground(ui.segmentedShape(ui.surface, 3));
      for (int i = 0; i < entries.size(); i++) {
        if (i > 0) card.addView(insetDivider(ui));
        DetailEntry entry = entries.get(i);
        card.addView(detailRow(ui, entry.title, entry.value));
      }
      body.addView(card);
    }

    if (noteText != null && !noteText.isEmpty()) {
      TextView noteView = ui.label(noteText, 12, ui.muted, false);
      ui.pad(noteView, 4, 10, 4, 0);
      body.addView(noteView);
    }

    if (actionChips != null && !actionChips.isEmpty()) {
      ChipGroup chipGroup = new ChipGroup(activity);
      chipGroup.setChipSpacingHorizontal(ui.dp(8));
      chipGroup.setChipSpacingVertical(ui.dp(6));
      for (Chip chip : actionChips) {
        chipGroup.addView(chip);
      }
      LinearLayout.LayoutParams cgLp = new LinearLayout.LayoutParams(-1, -2);
      cgLp.topMargin = ui.dp(12);
      body.addView(chipGroup, cgLp);
    }

    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    // Fixed bottom action bar
    root.addView(fullDivider(ui));
    LinearLayout footer = ui.row();
    ui.pad(footer, 16, 10, 16, 14);
    LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, -2, 1f);
    footer.addView(leftBtn, leftLp);
    LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -2, 1f);
    rightLp.leftMargin = ui.dp(10);
    footer.addView(rightBtn, rightLp);
    root.addView(footer);

    dialog.setDismissWithAnimation(true);
    dialog.setContentView(root, new ViewGroup.LayoutParams(-1, baseSheetHeight));

    ViewCompat.setOnApplyWindowInsetsListener(
        root,
        (view, insets) -> {
          Insets bars =
              insets.getInsets(
                  WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
          ui.pad(footer, 16, 10, 16, 14 + bars.bottom);
          int adjustedHeight =
              Math.min(screenHeight - ui.dp(32), baseSheetHeight + bars.bottom);
          ViewGroup.LayoutParams lp = root.getLayoutParams();
          if (lp != null && lp.height != adjustedHeight) {
            lp.height = adjustedHeight;
            root.setLayoutParams(lp);
          }
          FrameLayout sheet =
              dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
          if (sheet != null) {
            BottomSheetBehavior.from(sheet).setPeekHeight(adjustedHeight);
          }
          return insets;
        });

    dialog.setOnShowListener(
        d -> {
          FrameLayout bottomSheet =
              dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
          if (bottomSheet != null) {
            bottomSheet.setBackgroundColor(Color.TRANSPARENT);
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
            int targetHeight =
                root.getLayoutParams() != null && root.getLayoutParams().height > 0
                    ? root.getLayoutParams().height
                    : baseSheetHeight;
            behavior.setPeekHeight(targetHeight);
            behavior.setSkipCollapsed(true);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            behavior.setDraggable(true);
          }
          Window window = dialog.getWindow();
          if (window != null) {
            window.setNavigationBarColor(ui.background);
            WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(window, window.getDecorView());
            controller.setAppearanceLightNavigationBars(!ui.dark);
          }
          ViewCompat.requestApplyInsets(root);
        });

    dialog.show();
    return dialog;
  }

  private static LinearLayout detailRow(SettingsUi ui, String title, String value) {
    LinearLayout line = ui.row();
    line.setGravity(Gravity.TOP);
    ui.pad(line, 16, 11, 16, 11);
    TextView labelView = ui.label(title, 13, ui.muted, false);
    line.addView(labelView, new LinearLayout.LayoutParams(ui.dp(84), -2));
    TextView contentView = ui.label(value, 14, ui.text, false);
    contentView.setTextIsSelectable(true);
    line.addView(contentView, new LinearLayout.LayoutParams(0, -2, 1f));
    return line;
  }

  private static View insetDivider(SettingsUi ui) {
    View v = new View(ui.activity);
    v.setBackgroundColor(BudgetUiKit.surfaceHighestColor(ui));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.5f)));
    lp.leftMargin = ui.dp(16);
    lp.rightMargin = ui.dp(16);
    v.setLayoutParams(lp);
    return v;
  }

  private static View fullDivider(SettingsUi ui) {
    View v = new View(ui.activity);
    v.setBackgroundColor(BudgetUiKit.surfaceHighestColor(ui));
    v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.5f))));
    return v;
  }

  private static Chip actionChip(
      SettingsUi ui, String text, boolean highlighted, Runnable onClick) {
    Chip chip = new Chip(ui.activity);
    chip.setText(text);
    chip.setTextSize(13);
    chip.setChipMinHeight(ui.dp(32));
    chip.setMinHeight(ui.dp(32));
    chip.setEnsureMinTouchTargetSize(false);
    chip.setChipCornerRadius(ui.dp(16));
    chip.setChipStrokeWidth(0f);
    chip.setChipStartPadding(ui.dp(10));
    chip.setChipEndPadding(ui.dp(10));
    int bg = highlighted ? ui.accentSoft : BudgetUiKit.surfaceHighColor(ui);
    int fg = highlighted ? ui.accent : ui.text;
    chip.setChipBackgroundColor(ColorStateList.valueOf(bg));
    chip.setTextColor(fg);
    chip.setOnClickListener(
        v -> {
          if (onClick != null) onClick.run();
        });
    return chip;
  }

  private static MaterialButton outlinedActionButton(
      SettingsUi ui, String text, int textColor, int strokeColor, Runnable onClick) {
    MaterialButton btn =
        new MaterialButton(
            ui.activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
    btn.setText(text);
    btn.setTextSize(14);
    btn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    btn.setInsetTop(0);
    btn.setInsetBottom(0);
    btn.setMinimumHeight(ui.dp(44));
    btn.setCornerRadius(ui.dp(22));
    BudgetUiKit.styleOutlinedButton(btn, ui, textColor, strokeColor);
    btn.setOnClickListener(
        v -> {
          if (onClick != null) onClick.run();
        });
    return btn;
  }

  private static MaterialButton primaryActionButton(
      SettingsUi ui, String text, Runnable onClick) {
    MaterialButton btn = new MaterialButton(ui.activity);
    btn.setText(text);
    btn.setTextSize(14);
    btn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    btn.setInsetTop(0);
    btn.setInsetBottom(0);
    btn.setMinimumHeight(ui.dp(44));
    btn.setCornerRadius(ui.dp(22));
    btn.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    btn.setTextColor(BudgetUiKit.onPrimaryColor(ui));
    btn.setOnClickListener(
        v -> {
          if (onClick != null) onClick.run();
        });
    return btn;
  }

  private static void addEntry(List<DetailEntry> entries, String title, String value) {
    if (value == null || value.trim().isEmpty() || "null".equals(value)) return;
    entries.add(new DetailEntry(title, value));
  }

  private static String formatDate(long timeMs) {
    return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(timeMs));
  }
}
