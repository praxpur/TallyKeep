package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** Full-screen window host for all secondary Settings screens and editors. */
public final class SettingsDetailActivity extends Activity {
  public static final String EXTRA_SCREEN = "screen";
  public static final String EXTRA_CATEGORY_ID = "category_id";
  public static final String EXTRA_DIRECTION = "direction";
  public static final String EXTRA_PARENT_PICKER = "parent_picker";
  public static final String EXTRA_PRESET_PARENT = "preset_parent";

  public static final String SCREEN_APPEARANCE = "appearance";
  public static final String SCREEN_HOME_CUSTOMIZATION = "home_customization";
  public static final String SCREEN_DISPLAY_PREFERENCES = "display_preferences";
  public static final String SCREEN_ENTRY_OPTIONS = "entry_options";
  public static final String SCREEN_MANUAL_ENTRY = "manual_entry";
  public static final String SCREEN_REMARK_HISTORY = "remark_history";
  public static final String SCREEN_ACTION_BAR_ORDER = "action_bar_order";
  public static final String SCREEN_REPORT_SETTINGS = "report_settings";
  public static final String SCREEN_BACKUP_REMINDERS = "backup_reminders";
  public static final String SCREEN_AUTO_SETTINGS = "auto_settings";
  public static final String SCREEN_SMS_CAPTURE = "sms_capture";
  public static final String SCREEN_APP_LOCK = "app_lock";
  public static final String SCREEN_WIDGET_DATA = "widget_data";
  public static final String SCREEN_ABOUT = "about";
  public static final String SCREEN_CUSTOM_CATEGORY = "custom_category";
  public static final String SCREEN_CATEGORY_RULES = "category_rules";
  public static final String SCREEN_REIMBURSEMENT = "reimbursement";

  private SettingsUi ui;
  private LinearLayout toolbarBar;
  private ScrollView scroll;
  private LinearLayout body;
  private String screen = SCREEN_ABOUT;
  private String categoryId = "";
  private String initialDirection = "expenses";
  private boolean parentPicker;
  private String presetParentId = "";
  private boolean pausedSinceCreate;

  public static void start(Context context, String screen) {
    if (context == null || screen == null) return;
    Intent intent = new Intent(context, SettingsDetailActivity.class).putExtra(EXTRA_SCREEN, screen);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  public static void startCustomCategory(
      Context context, String categoryId, String initialDirection) {
    startCategoryEditor(context, categoryId, initialDirection, false, "");
  }

  /** Opens the full-screen category editor, optionally with a top-level parent picker. */
  public static void startCategoryEditor(
      Context context,
      String categoryId,
      String initialDirection,
      boolean parentPicker,
      String presetParentId) {
    if (context == null) return;
    Intent intent =
        new Intent(context, SettingsDetailActivity.class)
            .putExtra(EXTRA_SCREEN, SCREEN_CUSTOM_CATEGORY)
            .putExtra(EXTRA_CATEGORY_ID, categoryId == null ? "" : categoryId)
            .putExtra(
                EXTRA_DIRECTION,
                initialDirection == null || initialDirection.isEmpty()
                    ? "expenses"
                    : initialDirection)
            .putExtra(EXTRA_PARENT_PICKER, parentPicker)
            .putExtra(EXTRA_PRESET_PARENT, presetParentId == null ? "" : presetParentId);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    resolveIntent(getIntent());

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    toolbarBar = ui.toolbar("", this::finish);
    root.addView(toolbarBar);

    scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.setFillViewport(false);
    scroll.setClipToPadding(false);
    body = ui.col();
    ui.pad(body, 16, 8, 16, 28);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(root);

    render();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    resolveIntent(intent);
    render();
  }

  @Override
  protected void onPause() {
    pausedSinceCreate = true;
    super.onPause();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (pausedSinceCreate) {
      pausedSinceCreate = false;
      if (SCREEN_ENTRY_OPTIONS.equals(screen)
          || SCREEN_APP_LOCK.equals(screen)
          || SCREEN_CATEGORY_RULES.equals(screen)
          || SCREEN_APPEARANCE.equals(screen)) {
        render();
      }
    }
  }

  @Override
  public void onRequestPermissionsResult(
      int requestCode, String[] permissions, int[] grantResults) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    if (requestCode == BackupReminders.REQUEST) {
      BackupReminders.onPermissionResult(this, requestCode, grantResults);
      if (!isFinishing()) finish();
      return;
    }
    if (requestCode == SmsCapture.REQUEST_SMS) {
      SmsCapture.onPermissionResult(this, requestCode, grantResults);
      if (!isFinishing()) render();
    }
  }

  private void resolveIntent(Intent intent) {
    if (intent == null) return;
    String nextScreen = intent.getStringExtra(EXTRA_SCREEN);
    if (nextScreen != null && !nextScreen.isEmpty()) {
      screen = nextScreen;
    }
    String nextCat = intent.getStringExtra(EXTRA_CATEGORY_ID);
    categoryId = nextCat == null ? "" : nextCat;
    String nextDir = intent.getStringExtra(EXTRA_DIRECTION);
    initialDirection = nextDir == null || nextDir.isEmpty() ? "expenses" : nextDir;
    parentPicker = intent.getBooleanExtra(EXTRA_PARENT_PICKER, false);
    String nextParent = intent.getStringExtra(EXTRA_PRESET_PARENT);
    presetParentId = nextParent == null ? "" : nextParent;
  }

  void refresh() {
    render();
  }

  private void setTitleText(String title) {
    ui.setToolbarTitle(toolbarBar, title);
  }

  private void render() {
    body.removeAllViews();
    scroll.scrollTo(0, 0);

    if (SCREEN_APPEARANCE.equals(screen)) {
      setTitleText("主题与显示");
      AppearanceSettings.renderPage(this, ui, body);
    } else if (SCREEN_HOME_CUSTOMIZATION.equals(screen)) {
      setTitleText("首页定制");
      HomeCustomization.renderPage(this, ui, body);
    } else if (SCREEN_DISPLAY_PREFERENCES.equals(screen)) {
      setTitleText("底栏与明细样式");
      DisplayPreferences.renderPage(this, ui, body);
    } else if (SCREEN_ENTRY_OPTIONS.equals(screen)) {
      setTitleText("记账选项");
      renderEntryOptions();
    } else if (SCREEN_MANUAL_ENTRY.equals(screen)) {
      setTitleText("再记重置项");
      ManualEntrySettings.renderPage(this, ui, body);
    } else if (SCREEN_REMARK_HISTORY.equals(screen)) {
      setTitleText("历史备注联想");
      RemarkHistoryHelper.renderPage(this, ui, body);
    } else if (SCREEN_ACTION_BAR_ORDER.equals(screen)) {
      setTitleText("操作栏排序");
      ActionBarOrder.renderPage(this, ui, body);
    } else if (SCREEN_REPORT_SETTINGS.equals(screen)) {
      setTitleText("报表设置");
      ReportSettings.renderPage(this, ui, body);
    } else if (SCREEN_BACKUP_REMINDERS.equals(screen)) {
      setTitleText("备份提醒");
      BackupReminders.renderPage(this, ui, body);
    } else if (SCREEN_AUTO_SETTINGS.equals(screen)) {
      setTitleText("自动记账设置");
      AutoSettings.renderPage(this, ui, body);
    } else if (SCREEN_SMS_CAPTURE.equals(screen)) {
      setTitleText("短信自动记账");
      SmsCapture.renderPage(this, ui, body);
    } else if (SCREEN_APP_LOCK.equals(screen)) {
      setTitleText("应用锁");
      AppLock.renderPage(this, ui, body, this::render);
    } else if (SCREEN_WIDGET_DATA.equals(screen)) {
      setTitleText("桌面小组件数据配置");
      WidgetDataConfig.renderPage(this, ui, body);
    } else if (SCREEN_CUSTOM_CATEGORY.equals(screen)) {
      renderCustomCategory();
    } else if (SCREEN_CATEGORY_RULES.equals(screen)) {
      setTitleText("商户分类规则");
      renderCategoryRules();
    } else if (SCREEN_REIMBURSEMENT.equals(screen)) {
      setTitleText("报销设置");
      ReimbursementSettings.renderPage(this, ui, body);
    } else {
      setTitleText("关于拾账");
      renderAbout();
    }
  }

  private void renderEntryOptions() {
    body.addView(ui.sectionTitle("手动记账偏好"));
    body.addView(
        ui.segmentedAction(
            R.drawable.setting_ref_ic_pencil_outline,
            "再记重置项",
            "设置点击「再记」后需要清空或保留的数据字段",
            0,
            () -> ManualEntrySettings.show(this)));
    ui.gap(body, 2);
    body.addView(
        ui.segmentedAction(
            R.drawable.setting_ref_ic_information_outline,
            "历史备注联想",
            "配置输入备注时的历史匹配与常用备注预设",
            1,
            () -> RemarkHistoryHelper.showSettings(this, null)));
    ui.gap(body, 2);
    body.addView(
        ui.segmentedAction(
            R.drawable.setting_ref_ic_widgets_outline,
            "操作栏排序",
            "自定义手动记账底部操作按钮的顺序与显示状态",
            1,
            () -> ActionBarOrder.showSettings(this, null)));
    ui.gap(body, 2);
    body.addView(
        ui.segmentedAction(
            R.drawable.reference_ic_action_add,
            "快捷记账配置",
            "配置首页快捷记账入口的默认收支类型、分类与金额",
            2,
            () -> QuickEntryActivity.start(this)));
  }

  private void renderAbout() {
    body.addView(
        ui.infoCard(
            R.drawable.setting_ref_ic_information_outline,
            getString(R.string.brand_about_title),
            "版本 0.1.0 · 本地离线记账。账单、账户、分类规则和附件保存在本机。"));
    ui.gap(body, 10);
    body.addView(
        ui.infoCard(
            R.drawable.setting_ref_ic_shield_lock_outline,
            "隐私与本地存储",
            "所有记账记录、预算目标、分期账单与自定义分类均存储于本地 SQLite 与应用私有目录，支持随时导出本地 JSON 备份。"));
  }

  private void populateParentChoices(
      SQLiteDatabase rdb,
      String dirFilter,
      String excludeId,
      String preferredParentId,
      List<String> parentIds,
      List<String> parentNames,
      int[] selectedParentIdx) {
    parentIds.clear();
    parentNames.clear();
    selectedParentIdx[0] = 0;
    parentIds.add("");
    parentNames.add("作为大类（顶级分类）");
    CategoryManageActivity.ensure(rdb);
    String normalizedDir =
        "income".equals(dirFilter)
            ? "income"
            : ("all".equals(dirFilter) ? "all" : "expenses");
    for (CategoryStore.Category cat : CategoryStore.list(rdb, normalizedDir)) {
      if (excludeId != null && excludeId.equals(cat.id)) continue;
      if (CategoryEditorUi.queryParentId(rdb, cat.id).isEmpty()) {
        parentIds.add(cat.id);
        parentNames.add(cat.name);
        if (cat.id.equals(preferredParentId)) selectedParentIdx[0] = parentIds.size() - 1;
      }
    }
  }

  private void renderCustomCategory() {
    CategoryStore.Category found = null;
    final List<String> parentIds = new ArrayList<>();
    final List<String> parentNames = new ArrayList<>();
    final int[] selectedParentIdx = {0};
    boolean systemCustomized = false;
    try (Ledger db = new Ledger(this)) {
      SQLiteDatabase rdb = db.getWritableDatabase();
      if (!categoryId.isEmpty()) {
        for (CategoryStore.Category c : CategoryStore.all(rdb)) {
          if (categoryId.equals(c.id)) {
            found = c;
            break;
          }
        }
      }
      if (found != null) {
        systemCustomized = CategoryStore.isSystemCustomized(rdb, found.id);
      }
      if (parentPicker) {
        String currentParent = presetParentId;
        if (found != null && presetParentId.isEmpty()) {
          currentParent = CategoryEditorUi.queryParentId(rdb, found.id);
        }
        populateParentChoices(
            rdb,
            found != null ? found.direction : initialDirection,
            found != null ? found.id : null,
            currentParent,
            parentIds,
            parentNames,
            selectedParentIdx);
      }
    }
    final CategoryStore.Category existing = found;
    final boolean canResetSystem = systemCustomized;
    boolean dirLocked =
        existing != null && ("other".equals(existing.id) || "transfer".equals(existing.id));
    setTitleText(
        existing == null
            ? (presetParentId.isEmpty() ? "新建账单分类" : "添加小类")
            : (existing.custom ? "编辑自定义分类" : "编辑系统分类"));

    int surfaceHigh = BudgetUiKit.surfaceHighColor(ui);
    int onPrimary = BudgetUiKit.onPrimaryColor(ui);

    if (existing != null && !existing.custom) {
      body.addView(
          ui.infoCard(
              R.drawable.setting_ref_ic_information_outline,
              "系统内置分类",
              "可修改名称、图标与收支方向，修改后所有使用原分类的账单与统计将同步更新；系统分类不可删除，如需停用可在列表菜单中隐藏。"));
      ui.gap(body, 4);
    }

    body.addView(ui.sectionTitle("分类名称"));
    LinearLayout nameBox = ui.col();
    nameBox.setMinimumHeight(ui.dp(52));
    nameBox.setGravity(Gravity.CENTER_VERTICAL);
    nameBox.setBackground(ui.shape(surfaceHigh, 14f));
    ui.pad(nameBox, 16, 8, 16, 8);
    EditText name = new EditText(this);
    name.setSingleLine(true);
    name.setBackground(null);
    name.setTextSize(15);
    name.setHint("分类名称（如：奶茶、猫粮、兼职稿费）");
    name.setTextColor(ui.text);
    name.setHintTextColor(ui.muted);
    if (existing != null) {
      name.setText(existing.name);
      name.setSelection(name.getText().length());
    }
    nameBox.addView(name);
    body.addView(nameBox);

    body.addView(ui.sectionTitle("适用收支类型"));
    String[] dirLabels = new String[] {"支出", "收入", "通用"};
    String[] dirValues = new String[] {"expenses", "income", "all"};
    String initDir = existing != null ? existing.direction : initialDirection;
    int initDirIdx = "income".equals(initDir) ? 1 : ("all".equals(initDir) ? 2 : 0);
    final int[] selectedDirIdx = new int[] {initDirIdx};
    final MaterialButtonToggleGroup dirGroup;
    final Spinner parentSpinner;
    final ArrayAdapter<String> parentAdapter;
    if (dirLocked) {
      dirGroup = null;
      body.addView(
          ui.infoCard(
              R.drawable.setting_ref_ic_shield_lock_outline,
              "通用分类",
              "「其他」与「转账」为系统保留分类，收支类型固定为通用。"));
    } else {
      dirGroup = ui.toggleGroup(dirLabels, initDirIdx, selectedDirIdx);
      body.addView(dirGroup, new LinearLayout.LayoutParams(-1, -2));
    }

    if (parentPicker) {
      body.addView(ui.sectionTitle("所属大类"));
      LinearLayout parentBox = ui.col();
      parentBox.setBackground(ui.shape(surfaceHigh, 14f));
      ui.pad(parentBox, 16, 8, 16, 8);
      parentSpinner = new Spinner(this);
      parentAdapter =
          new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, parentNames);
      parentSpinner.setAdapter(parentAdapter);
      parentSpinner.setSelection(selectedParentIdx[0]);
      parentBox.addView(parentSpinner, new LinearLayout.LayoutParams(-1, -2));
      body.addView(parentBox);
      TextView parentHint =
          ui.label("选择「作为大类」则独立展示；归入其他大类后成为其二级小类。", 12, ui.muted, false);
      ui.pad(parentHint, 4, 6, 4, 0);
      body.addView(parentHint);
    } else {
      parentSpinner = null;
      parentAdapter = null;
    }

    body.addView(ui.sectionTitle("分类图标"));
    LinearLayout iconCard = ui.col();
    iconCard.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(iconCard, 12, 14, 12, 10);

    LinearLayout previewRow = ui.row();
    ImageView previewIcon = new ImageView(this);
    int badgePx = ui.dp(40);
    int padPx = ui.dp(9);
    previewIcon.setPadding(padPx, padPx, padPx, padPx);
    previewRow.addView(previewIcon, new LinearLayout.LayoutParams(badgePx, badgePx));
    LinearLayout previewInfo = ui.col();
    ui.pad(previewInfo, 12, 0, 0, 0);
    previewInfo.addView(ui.label("选择分类图标", 15, ui.text, true));
    previewInfo.addView(ui.label("左右滑动翻页挑选专属图标", 12, ui.muted, false));
    previewRow.addView(previewInfo, new LinearLayout.LayoutParams(0, -2, 1f));
    iconCard.addView(previewRow);

    String initialIcon =
        (existing != null && !existing.iconKey.isEmpty()) ? existing.iconKey : "custom_1";
    final String[] selectedIconKey = new String[] {initialIcon};
    Runnable refreshPreview =
        () -> {
          boolean incomingNow = "income".equals(dirValues[selectedDirIdx[0]]);
          previewIcon.setImageResource(
              ReferenceCategoryIcon.resource(
                  selectedIconKey[0], selectedIconKey[0], incomingNow));
          int badgeBg = incomingNow ? (ui.dark ? 0xFF5DD4B1 : 0xFF0D7A5F) : ui.accent;
          int badgeFg = incomingNow ? (ui.dark ? 0xFF003258 : 0xFFFFFFFF) : onPrimary;
          previewIcon.setImageTintList(ColorStateList.valueOf(badgeFg));
          previewIcon.setBackground(ui.shape(badgeBg, 20f));
        };
    refreshPreview.run();

    ui.gap(iconCard, 10);
    final View[] iconPagerHolder = new View[1];
    iconPagerHolder[0] =
        CategoryPicker.createIconPager(
            this,
            initialIcon,
            "income".equals(dirValues[selectedDirIdx[0]]),
            5,
            3,
            choice -> {
              selectedIconKey[0] = choice.key;
              refreshPreview.run();
            });
    iconCard.addView(iconPagerHolder[0]);
    body.addView(iconCard);

    if (dirGroup != null) {
      dirGroup.addOnButtonCheckedListener(
          (group, checkedId, isChecked) -> {
            if (!isChecked) return;
            String nextDir = dirValues[selectedDirIdx[0]];
            if (parentSpinner != null && parentAdapter != null) {
              int pos = parentSpinner.getSelectedItemPosition();
              String currentSelected =
                  (pos >= 0 && pos < parentIds.size()) ? parentIds.get(pos) : "";
              try (Ledger db = new Ledger(this)) {
                populateParentChoices(
                    db.getWritableDatabase(),
                    nextDir,
                    existing != null ? existing.id : null,
                    currentSelected,
                    parentIds,
                    parentNames,
                    selectedParentIdx);
              }
              parentAdapter.notifyDataSetChanged();
              parentSpinner.setSelection(selectedParentIdx[0]);
            }
            refreshPreview.run();
            if (iconPagerHolder[0] != null) {
              int pagerIdx = iconCard.indexOfChild(iconPagerHolder[0]);
              if (pagerIdx >= 0) {
                View nextPager =
                    CategoryPicker.createIconPager(
                        this,
                        selectedIconKey[0],
                        "income".equals(nextDir),
                        5,
                        3,
                        choice -> {
                          selectedIconKey[0] = choice.key;
                          refreshPreview.run();
                        });
                iconCard.removeViewAt(pagerIdx);
                iconCard.addView(nextPager, pagerIdx);
                iconPagerHolder[0] = nextPager;
              }
            }
          });
    }

    ui.gap(body, 20);
    MaterialButton saveBtn =
        ui.primaryButton(
            "保存",
            () -> {
              String chosenDir = dirLocked ? "all" : dirValues[selectedDirIdx[0]];
              int parentPos = parentSpinner != null ? parentSpinner.getSelectedItemPosition() : -1;
              String chosenParent =
                  (parentSpinner != null && parentPos >= 0 && parentPos < parentIds.size())
                      ? parentIds.get(parentPos)
                      : null;
              CategoryEditorUi.saveCategoryWithDirectionCheck(
                  this,
                  ui,
                  existing,
                  name.getText().toString(),
                  chosenDir,
                  selectedIconKey[0],
                  chosenParent,
                  this::finish);
            });
    body.addView(saveBtn, new LinearLayout.LayoutParams(-1, -2));

    if (existing != null && existing.custom) {
      ui.gap(body, 10);
      MaterialButton deleteBtn =
          new MaterialButton(
              this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
      deleteBtn.setText("删除该分类");
      deleteBtn.setTextSize(14);
      deleteBtn.setAllCaps(false);
      deleteBtn.setCornerRadius(ui.dp(24));
      deleteBtn.setMinimumHeight(ui.dp(46));
      int err = BudgetUiKit.errorColor(ui);
      BudgetUiKit.styleOutlinedButton(deleteBtn, ui, err, err);
      deleteBtn.setOnClickListener(
          v -> CategoryEditorUi.confirmDeleteOrTrash(this, ui, existing, false, this::finish));
      body.addView(deleteBtn, new LinearLayout.LayoutParams(-1, -2));
    } else if (canResetSystem) {
      ui.gap(body, 10);
      MaterialButton resetBtn =
          ui.outlinedButton("恢复系统默认", () ->
              CategoryEditorUi.confirmResetSystemCategory(this, ui, existing, this::finish));
      body.addView(resetBtn, new LinearLayout.LayoutParams(-1, -2));
    }
  }

  private void renderCategoryRules() {
    ArrayList<String> sources = new ArrayList<>();
    ArrayList<String> merchants = new ArrayList<>();
    ArrayList<String> directions = new ArrayList<>();
    ArrayList<String> titles = new ArrayList<>();
    ArrayList<String> details = new ArrayList<>();
    try (Ledger db = new Ledger(this);
        Cursor c =
            db.getReadableDatabase()
                .rawQuery(
                    "SELECT source,merchant,direction,category FROM category_rules ORDER BY source,merchant",
                    null)) {
      while (c.moveToNext()) {
        String source = c.getString(0);
        String merchant = c.getString(1);
        String direction = c.getString(2);
        String catName = categoryDisplay(db, c.getString(3));
        sources.add(source);
        merchants.add(merchant);
        directions.add(direction);
        titles.add(merchant.isEmpty() ? source : merchant);
        details.add(
            source + " · " + ("income".equals(direction) ? "收入" : "支出") + " → " + catName);
      }
    }

    if (titles.isEmpty()) {
      body.addView(
          ui.infoCard(
              R.drawable.setting_ref_ic_bookmark_multiple_outline,
              "暂无商户分类规则",
              "在确认自动识别账单时，勾选「记住此商户的分类」即可生成对应规则，后续同商户交易将自动套用。"));
      return;
    }

    body.addView(ui.sectionTitle("已保存规则（点击可删除）"));
    int count = titles.size();
    for (int i = 0; i < count; i++) {
      final int idx = i;
      int mode = count == 1 ? 3 : (i == 0 ? 0 : (i == count - 1 ? 2 : 1));
      body.addView(
          ui.segmentedAction(
              titles.get(i),
              details.get(i),
              mode,
              () ->
                  showStyledDialog(
                      new MaterialAlertDialogBuilder(this)
                          .setTitle("删除此规则？")
                          .setMessage(
                              titles.get(idx)
                                  + "\n"
                                  + details.get(idx)
                                  + "\n\n删除后不再自动套用此规则，已有账单不会改变。")
                          .setPositiveButton(
                              "删除",
                              (d, w) -> {
                                try (Ledger db = new Ledger(this)) {
                                  db.getWritableDatabase()
                                      .delete(
                                          "category_rules",
                                          "source=? AND merchant=? AND direction=?",
                                          new String[] {
                                            sources.get(idx),
                                            merchants.get(idx),
                                            directions.get(idx)
                                          });
                                }
                                Toast.makeText(this, "规则已删除", Toast.LENGTH_SHORT).show();
                                render();
                              })
                          .setNegativeButton("取消", null),
                      true)));
      if (i < count - 1) ui.gap(body, 2);
    }
  }

  private String categoryDisplay(Ledger db, String code) {
    return CategoryStore.displayName(CategoryStore.byId(db.getReadableDatabase()), code);
  }

  private void showStyledDialog(
      MaterialAlertDialogBuilder builder, boolean positiveDestructive) {
    AlertDialog dialog = builder.create();
    dialog.setOnShowListener(
        d -> {
          Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
          if (pos != null) {
            pos.setTextColor(positiveDestructive ? BudgetUiKit.errorColor(ui) : ui.accent);
          }
          Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
          if (neg != null) neg.setTextColor(ui.muted);
        });
    dialog.show();
  }
}
