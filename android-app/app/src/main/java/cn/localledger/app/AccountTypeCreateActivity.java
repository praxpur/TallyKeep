package cn.localledger.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.button.MaterialButton;

/** Full-screen custom account type create/edit page aligned with account_type_create_activity. */
public final class AccountTypeCreateActivity extends Activity {
  static final String EXTRA_CUSTOM_TYPE_ID = "custom_type_id";
  static final String EXTRA_SAVED_TYPE_ID = "saved_type_id";
  static final String EXTRA_SAVED_TYPE_NAME = "saved_type_name";

  private SettingsUi ui;
  private String editingId;
  private EditText nameInput;
  private EditText remarkInput;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    editingId = getIntent() != null ? getIntent().getStringExtra(EXTRA_CUSTOM_TYPE_ID) : null;
    ui = SettingsUi.create(this);

    AccountTypes.Spec existing = null;
    if (editingId != null && !editingId.trim().isEmpty()) {
      try (Ledger ledger = new Ledger(this)) {
        existing = AccountTypes.findCustomById(ledger.getReadableDatabase(), editingId);
      }
      if (existing == null) {
        Toast.makeText(this, "账户类型不存在", Toast.LENGTH_SHORT).show();
        finish();
        return;
      }
    }

    LinearLayout root = ui.applyWindow();

    LinearLayout bar = ui.row();
    ImageButton back = new ImageButton(this);
    back.setImageResource(R.drawable.account_ref_back);
    back.setImageTintList(ColorStateList.valueOf(ui.text));
    back.setBackgroundColor(Color.TRANSPARENT);
    back.setContentDescription("返回");
    back.setOnClickListener(v -> finish());
    bar.addView(back, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));

    TextView title = ui.label(existing == null ? "自定义账户类型" : "编辑账户类型", 18, ui.text, false);
    title.setGravity(Gravity.CENTER_VERTICAL);
    bar.addView(title, new LinearLayout.LayoutParams(0, ui.dp(56), 1));
    root.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(56)));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    LinearLayout content = ui.col();
    ui.pad(content, 8, 8, 8, 24);

    LinearLayout nameCard = ui.col();
    ui.pad(nameCard, 16, 12, 16, 12);
    nameCard.setBackground(ui.segmentedShape(ui.surface, 0));
    nameCard.addView(ui.label("类型名称", 12, ui.muted, false));
    ui.gap(nameCard, 4);
    nameInput = new EditText(this);
    nameInput.setSingleLine(true);
    nameInput.setTextSize(14);
    nameInput.setHint("类型名称");
    nameInput.setTextColor(ui.text);
    nameInput.setHintTextColor(ui.muted);
    nameInput.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    nameInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(30)});
    if (existing != null) nameInput.setText(existing.name);
    nameCard.addView(nameInput, new LinearLayout.LayoutParams(-1, -2));
    content.addView(nameCard, new LinearLayout.LayoutParams(-1, -2));

    ui.gap(content, 2);

    LinearLayout remarkCard = ui.col();
    ui.pad(remarkCard, 16, 12, 16, 12);
    remarkCard.setBackground(ui.segmentedShape(ui.surface, 2));
    remarkCard.addView(ui.label("类型说明（选填）", 12, ui.muted, false));
    ui.gap(remarkCard, 4);
    remarkInput = new EditText(this);
    remarkInput.setSingleLine(true);
    remarkInput.setTextSize(14);
    remarkInput.setHint("类型说明（选填）");
    remarkInput.setTextColor(ui.text);
    remarkInput.setHintTextColor(ui.muted);
    remarkInput.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    remarkInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
    if (existing != null) remarkInput.setText(existing.subtitle);
    remarkCard.addView(remarkInput, new LinearLayout.LayoutParams(-1, -2));
    content.addView(remarkCard, new LinearLayout.LayoutParams(-1, -2));

    ui.gap(content, 32);
    MaterialButton saveBtn = new MaterialButton(this);
    saveBtn.setText("保存");
    saveBtn.setTextSize(15);
    saveBtn.setCornerRadius(ui.dp(24));
    saveBtn.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    saveBtn.setTextColor(ui.dark ? Color.parseColor("#003258") : Color.WHITE);
    saveBtn.setOnClickListener(v -> saveCustomType());
    LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-1, ui.dp(48));
    btnLp.leftMargin = ui.dp(8);
    btnLp.rightMargin = ui.dp(8);
    content.addView(saveBtn, btnLp);

    scroll.addView(content, new LinearLayout.LayoutParams(-1, -2));
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    setContentView(root);
  }

  @Override
  protected void onResume() {
    super.onResume();
    AppearanceSettings.refreshIfChanged(this);
  }

  private void saveCustomType() {
    String rawName = nameInput.getText().toString().trim();
    String rawRemark = remarkInput.getText().toString().trim();
    if (rawName.isEmpty()) {
      Toast.makeText(this, "请输入账户类型名称", Toast.LENGTH_SHORT).show();
      return;
    }
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      String id = AccountTypes.saveCustom(db, editingId, rawName, rawRemark);
      LedgerWidgets.refreshAllAsync(this);
      Intent data = new Intent()
          .putExtra(EXTRA_SAVED_TYPE_ID, id)
          .putExtra(EXTRA_SAVED_TYPE_NAME, rawName);
      setResult(RESULT_OK, data);
      finish();
    } catch (Exception e) {
      Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
    }
  }
}
