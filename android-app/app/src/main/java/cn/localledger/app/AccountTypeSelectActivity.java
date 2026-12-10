package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.List;

/** Full-screen account type selection page aligned 1:1 with the reference Add Account screen. */
public final class AccountTypeSelectActivity extends Activity {
  static final String EXTRA_PICK_ONLY = "pick_only";
  static final String EXTRA_TYPE_NAME = "type_name";

  private static final int REQ_CREATE_ACCOUNT = 1001;
  private static final int REQ_CUSTOM_TYPE = 1002;

  static void startForCreate(Context context) {
    Intent intent = new Intent(context, AccountTypeSelectActivity.class);
    context.startActivity(intent);
  }

  private SettingsUi ui;
  private LinearLayout listContainer;
  private boolean pickOnly;
  private boolean pausedSinceCreate;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    pickOnly = getIntent() != null && getIntent().getBooleanExtra(EXTRA_PICK_ONLY, false);
    ui = SettingsUi.create(this);

    LinearLayout root = ui.applyWindow();

    LinearLayout bar = ui.row();
    ImageButton back = new ImageButton(this);
    back.setImageResource(R.drawable.account_ref_back);
    back.setImageTintList(ColorStateList.valueOf(ui.text));
    back.setBackgroundColor(Color.TRANSPARENT);
    back.setContentDescription("返回");
    back.setOnClickListener(v -> finish());
    bar.addView(back, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));

    TextView title = ui.label(pickOnly ? "选择账户类型" : "添加账户", 18, ui.text, false);
    title.setGravity(Gravity.CENTER_VERTICAL);
    bar.addView(title, new LinearLayout.LayoutParams(0, ui.dp(56), 1));

    if (!pickOnly) {
      ImageButton addTypeBtn = new ImageButton(this);
      addTypeBtn.setImageResource(R.drawable.account_ref_add);
      addTypeBtn.setImageTintList(ColorStateList.valueOf(ui.text));
      addTypeBtn.setBackgroundColor(Color.TRANSPARENT);
      addTypeBtn.setContentDescription("新增类型");
      addTypeBtn.setOnClickListener(v -> openCustomTypeCreator(null));
      bar.addView(addTypeBtn, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));
    }
    root.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(56)));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setClipToPadding(false);

    listContainer = ui.col();
    ui.pad(listContainer, 8, 8, 8, 16);
    scroll.addView(listContainer, new LinearLayout.LayoutParams(-1, -2));
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    setContentView(root);
    renderTypeList();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (pausedSinceCreate) {
      pausedSinceCreate = false;
      renderTypeList();
    }
  }

  @Override
  protected void onPause() {
    pausedSinceCreate = true;
    super.onPause();
  }

  private void renderTypeList() {
    if (listContainer == null) return;
    listContainer.removeAllViews();

    List<AccountTypes.Spec> types;
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      types = AccountTypes.listAll(db);
    }

    int count = types.size();
    for (int i = 0; i < count; i++) {
      if (i > 0) ui.gap(listContainer, 2);
      AccountTypes.Spec spec = types.get(i);
      int mode = count == 1 ? 3 : (i == 0 ? 0 : (i == count - 1 ? 2 : 1));
      listContainer.addView(buildTypeRow(spec, mode));
    }
  }

  private View buildTypeRow(AccountTypes.Spec spec, int mode) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(60));
    ui.pad(row, 16, 12, 16, 12);
    row.setBackground(ui.segmentedShape(ui.surface, mode));

    ImageView icon = new ImageView(this);
    int iconRes = AccountOverviewController.accountIconResource(spec.iconKey);
    icon.setImageResource(iconRes == 0 ? R.drawable.account_choice_ic_account_custom : iconRes);
    row.addView(icon, new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));

    LinearLayout textCol = ui.col();
    textCol.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(0, -2, 1);
    colParams.leftMargin = ui.dp(16);

    TextView nameView = ui.label(spec.name, 14, ui.text, false);
    nameView.setSingleLine(true);
    nameView.setEllipsize(TextUtils.TruncateAt.END);
    textCol.addView(nameView);

    if (spec.subtitle != null && !spec.subtitle.isEmpty()) {
      TextView subView = ui.label(spec.subtitle, 11, ui.muted, false);
      subView.setSingleLine(true);
      subView.setEllipsize(TextUtils.TruncateAt.END);
      ui.pad(subView, 0, 2, 0, 0);
      textCol.addView(subView);
    }
    row.addView(textCol, colParams);

    row.setOnClickListener(v -> onTypeSelected(spec));
    row.setOnLongClickListener(v -> {
      onTypeLongPressed(spec);
      return true;
    });
    return row;
  }

  private void onTypeSelected(AccountTypes.Spec spec) {
    if (pickOnly) {
      Intent data = new Intent().putExtra(EXTRA_TYPE_NAME, spec.name);
      setResult(RESULT_OK, data);
      finish();
      return;
    }
    Intent intent = new Intent(this, AccountCreateActivity.class)
        .putExtra(AccountCreateActivity.EXTRA_TYPE_NAME, spec.name);
    startActivityForResult(intent, REQ_CREATE_ACCOUNT);
  }

  private void onTypeLongPressed(AccountTypes.Spec spec) {
    if (spec.builtIn) {
      Toast.makeText(this, "内置类型不支持编辑", Toast.LENGTH_SHORT).show();
      return;
    }
    new MaterialAlertDialogBuilder(this)
        .setTitle(spec.name)
        .setItems(new String[]{"编辑", "删除"}, (dialog, which) -> {
          if (which == 0) {
            openCustomTypeCreator(spec.id);
          } else {
            confirmDeleteCustomType(spec);
          }
        })
        .show();
  }

  private void confirmDeleteCustomType(AccountTypes.Spec spec) {
    new MaterialAlertDialogBuilder(this)
        .setTitle("删除类型")
        .setMessage("确定要删除类型“" + spec.name + "”吗？")
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          try (Ledger ledger = new Ledger(this)) {
            AccountTypes.deleteCustom(ledger.getWritableDatabase(), spec.id);
            renderTypeList();
          } catch (Exception e) {
            new MaterialAlertDialogBuilder(this)
                .setTitle("无法删除")
                .setMessage(e.getMessage())
                .setPositiveButton("确定", null)
                .show();
          }
        })
        .show();
  }

  private void openCustomTypeCreator(String customTypeId) {
    Intent intent = new Intent(this, AccountTypeCreateActivity.class);
    if (customTypeId != null) {
      intent.putExtra(AccountTypeCreateActivity.EXTRA_CUSTOM_TYPE_ID, customTypeId);
    }
    startActivityForResult(intent, REQ_CUSTOM_TYPE);
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode == REQ_CREATE_ACCOUNT && resultCode == RESULT_OK) {
      setResult(RESULT_OK, data);
      finish();
    } else if (requestCode == REQ_CUSTOM_TYPE && resultCode == RESULT_OK) {
      renderTypeList();
    }
  }
}
