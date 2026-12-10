package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Two-level category hierarchy management (大类 -> 小类) and custom category recycle bin. */
public final class CategoryManageActivity extends Activity {
  private static final int TAB_EXPENSES = 0;
  private static final int TAB_INCOME = 1;
  private static final int TAB_TRASH = 2;

  private static final class HierarchyNode {
    final CategoryStore.Category category;
    final String parentId;
    final int sortOrder;
    final boolean hidden;
    final boolean deleted;
    final long deletedAt;

    HierarchyNode(
        CategoryStore.Category category,
        String parentId,
        int sortOrder,
        boolean hidden,
        boolean deleted,
        long deletedAt) {
      this.category = category;
      this.parentId = parentId == null ? "" : parentId;
      this.sortOrder = sortOrder;
      this.hidden = hidden;
      this.deleted = deleted;
      this.deletedAt = deletedAt;
    }
  }

  public static void start(Context context) {
    Intent intent = new Intent(context, CategoryManageActivity.class);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  /** Ensures the category_hierarchy table exists and is seeded from CategoryStore.all(db). */
  public static void ensure(SQLiteDatabase db) {
    if (db == null) return;
    if (db.isReadOnly()) return;
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS category_hierarchy("
            + "category_id TEXT PRIMARY KEY,"
            + "parent_id TEXT NOT NULL DEFAULT '',"
            + "sort_order INTEGER NOT NULL DEFAULT 0,"
            + "is_hidden INTEGER NOT NULL DEFAULT 0,"
            + "is_deleted INTEGER NOT NULL DEFAULT 0,"
            + "deleted_at INTEGER NOT NULL DEFAULT 0)");

    List<CategoryStore.Category> all = CategoryStore.all(db);
    db.beginTransaction();
    try {
      for (int i = 0; i < all.size(); i++) {
        CategoryStore.Category c = all.get(i);
        ContentValues v = new ContentValues();
        v.put("category_id", c.id);
        v.put("parent_id", "");
        v.put("sort_order", c.sortOrder != 0 ? c.sortOrder : (i + 1));
        v.put("is_hidden", 0);
        v.put("is_deleted", 0);
        v.put("deleted_at", 0);
        db.insertWithOnConflict("category_hierarchy", null, v, SQLiteDatabase.CONFLICT_IGNORE);
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  /** Returns the display name of the parent category, or empty string if top-level/not found. */
  public static String parentNameOf(SQLiteDatabase db, String categoryId) {
    if (db == null || categoryId == null || categoryId.isEmpty()) return "";
    if (!hasHierarchyTable(db)) return "";
    String parentId = "";
    try (Cursor cur =
        db.rawQuery(
            "SELECT parent_id FROM category_hierarchy WHERE category_id=? AND is_deleted=0",
            new String[]{categoryId})) {
      if (cur.moveToFirst()) {
        parentId = cur.getString(0);
      }
    }
    if (parentId == null || parentId.isEmpty()) return "";
    Map<String, CategoryStore.Category> lookup = CategoryStore.byId(db);
    return CategoryStore.displayName(lookup, parentId);
  }

  /** Returns true if the category is hidden or moved to trash in category_hierarchy. */
  public static boolean isHidden(SQLiteDatabase db, String categoryId) {
    if (db == null || categoryId == null || categoryId.isEmpty()) return false;
    if (!hasHierarchyTable(db)) return false;
    try (Cursor cur =
        db.rawQuery(
            "SELECT is_hidden, is_deleted FROM category_hierarchy WHERE category_id=?",
            new String[]{categoryId})) {
      if (cur.moveToFirst()) {
        return cur.getInt(0) != 0 || cur.getInt(1) != 0;
      }
    }
    return false;
  }

  /** Exports all category_hierarchy rows as a JSONArray for backup. */
  public static JSONArray exportJson(SQLiteDatabase db) {
    JSONArray arr = new JSONArray();
    if (db == null) return arr;
    if (!db.isReadOnly()) ensure(db);
    else if (!hasHierarchyTable(db)) return arr;

    try (Cursor cur =
        db.rawQuery(
            "SELECT category_id, parent_id, sort_order, is_hidden, is_deleted, deleted_at "
                + "FROM category_hierarchy ORDER BY sort_order ASC, category_id ASC",
            null)) {
      while (cur.moveToNext()) {
        JSONObject o = new JSONObject();
        o.put("categoryId", cur.getString(0));
        o.put("parentId", cur.getString(1));
        o.put("sortOrder", cur.getInt(2));
        o.put("isHidden", cur.getInt(3) != 0);
        o.put("isDeleted", cur.getInt(4) != 0);
        o.put("deletedAt", cur.getLong(5));
        arr.put(o);
      }
    } catch (JSONException ignored) {
    }
    return arr;
  }

  /** Imports category_hierarchy rows from a JSONArray backup. */
  public static void importJson(SQLiteDatabase db, JSONArray arr) {
    if (db == null || arr == null || db.isReadOnly()) return;
    ensure(db);
    db.beginTransaction();
    try {
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.optJSONObject(i);
        if (o == null) continue;
        String categoryId = o.optString("categoryId", "").trim();
        if (categoryId.isEmpty()) continue;
        String parentId = o.optString("parentId", "").trim();
        if (categoryId.equals(parentId)) parentId = "";
        int sortOrder = o.optInt("sortOrder", i + 1);
        boolean hidden = o.optBoolean("isHidden", o.optInt("isHidden", 0) != 0);
        boolean deleted = o.optBoolean("isDeleted", o.optInt("isDeleted", 0) != 0);
        long deletedAt = o.optLong("deletedAt", 0);

        ContentValues v = new ContentValues();
        v.put("category_id", categoryId);
        v.put("parent_id", parentId);
        v.put("sort_order", sortOrder);
        v.put("is_hidden", hidden ? 1 : 0);
        v.put("is_deleted", deleted ? 1 : 0);
        v.put("deleted_at", deleted ? deletedAt : 0);
        db.insertWithOnConflict("category_hierarchy", null, v, SQLiteDatabase.CONFLICT_REPLACE);
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  private static boolean hasHierarchyTable(SQLiteDatabase db) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='category_hierarchy'",
            null)) {
      return c.moveToFirst();
    }
  }

  private static final String STATE_TAB = "currentTab";

  private SettingsUi ui;
  private Ledger ledger;
  private int currentTab = TAB_EXPENSES;
  private LinearLayout tabBar;
  private LinearLayout listContainer;
  private ImageButton addButton;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    if (savedInstanceState != null) {
      int restored = savedInstanceState.getInt(STATE_TAB, TAB_EXPENSES);
      if (restored >= TAB_EXPENSES && restored <= TAB_TRASH) {
        currentTab = restored;
      }
    }
    ledger = new Ledger(this);
    ui = SettingsUi.create(this);

    LinearLayout root = ui.applyWindow();

    LinearLayout bar = ui.toolbar("分类管理", this::finish);
    addButton = new ImageButton(this);
    addButton.setImageResource(R.drawable.reference_ic_action_add);
    addButton.setImageTintList(ColorStateList.valueOf(ui.text));
    addButton.setBackgroundColor(Color.TRANSPARENT);
    addButton.setScaleType(ImageView.ScaleType.CENTER);
    addButton.setContentDescription("添加分类");
    addButton.setOnClickListener(v -> openAddCategoryScreen(""));
    bar.addView(addButton, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(56)));
    root.addView(bar);

    tabBar = ui.row();
    ui.pad(tabBar, 12, 6, 12, 8);
    root.addView(tabBar, new LinearLayout.LayoutParams(-1, -2));

    ScrollView scroll = new ScrollView(this);
    listContainer = ui.col();
    ui.pad(listContainer, 12, 4, 12, 24);
    scroll.addView(listContainer, new LinearLayout.LayoutParams(-1, -2));
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(root);

    renderTabs();
    reload();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    reload();
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    outState.putInt(STATE_TAB, currentTab);
    super.onSaveInstanceState(outState);
  }

  @Override
  protected void onDestroy() {
    if (ledger != null) ledger.close();
    super.onDestroy();
  }

  private void renderTabs() {
    tabBar.removeAllViews();
    String[] titles = {"支出分类", "收入分类", "分类回收站"};
    for (int i = 0; i < titles.length; i++) {
      final int tabIndex = i;
      boolean active = currentTab == tabIndex;
      TextView tab = ui.label(titles[i], 13, active ? ui.accent : ui.text, active);
      tab.setGravity(Gravity.CENTER);
      ui.pad(tab, 8, 0, 8, 0);
      GradientDrawable bg = ui.shape(active ? ui.accentSoft : ui.surface, 8f);
      if (!active) {
        bg.setStroke(ui.dp(1), BudgetUiKit.outlineVariantColor(ui));
      }
      tab.setBackground(bg);
      tab.setOnClickListener(
          v -> {
            if (currentTab != tabIndex) {
              currentTab = tabIndex;
              renderTabs();
              reload();
            }
          });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(32), 1);
      if (i > 0) lp.leftMargin = ui.dp(8);
      tabBar.addView(tab, lp);
    }
    addButton.setVisibility(currentTab == TAB_TRASH ? View.GONE : View.VISIBLE);
  }

  private void reload() {
    listContainer.removeAllViews();
    SQLiteDatabase db = ledger.getWritableDatabase();
    ensure(db);

    List<HierarchyNode> nodes = loadNodes(db);
    if (currentTab == TAB_TRASH) {
      renderTrash(db, nodes);
    } else {
      String dir = currentTab == TAB_INCOME ? "income" : "expenses";
      renderHierarchy(db, nodes, dir);
    }
  }

  private List<HierarchyNode> loadNodes(SQLiteDatabase db) {
    Map<String, CategoryStore.Category> byId = CategoryStore.byId(db);
    List<HierarchyNode> list = new ArrayList<>();
    try (Cursor cur =
        db.rawQuery(
            "SELECT category_id, parent_id, sort_order, is_hidden, is_deleted, deleted_at "
                + "FROM category_hierarchy ORDER BY sort_order ASC, category_id ASC",
            null)) {
      while (cur.moveToNext()) {
        String id = cur.getString(0);
        CategoryStore.Category cat = byId.get(id);
        if (cat == null) continue;
        list.add(
            new HierarchyNode(
                cat,
                cur.getString(1),
                cur.getInt(2),
                cur.getInt(3) != 0,
                cur.getInt(4) != 0,
                cur.getLong(5)));
      }
    }
    return list;
  }

  private void renderHierarchy(SQLiteDatabase db, List<HierarchyNode> allNodes, String dir) {
    List<HierarchyNode> active = new ArrayList<>();
    Map<String, HierarchyNode> activeById = new LinkedHashMap<>();
    for (HierarchyNode n : allNodes) {
      if (!n.deleted && n.category.matchesDirection(dir)) {
        active.add(n);
        activeById.put(n.category.id, n);
      }
    }

    List<HierarchyNode> parents = new ArrayList<>();
    Map<String, List<HierarchyNode>> childrenMap = new LinkedHashMap<>();
    for (HierarchyNode n : active) {
      if (n.parentId.isEmpty() || !activeById.containsKey(n.parentId)) {
        parents.add(n);
      } else {
        childrenMap.computeIfAbsent(n.parentId, k -> new ArrayList<>()).add(n);
      }
    }

    if (parents.isEmpty()) {
      TextView empty = ui.label("暂无分类，点击右上角 + 添加。", 14, ui.muted, false);
      empty.setGravity(Gravity.CENTER);
      ui.pad(empty, 16, 32, 16, 32);
      listContainer.addView(empty);
      return;
    }

    TextView tip =
        ui.label("点击分类可编辑、改所属大类、隐藏或移入回收站；点击 ↑ ↓ 调整同级顺序", 12, ui.muted, false);
    ui.pad(tip, 4, 4, 4, 10);
    listContainer.addView(tip);

    boolean isIncome = "income".equals(dir);
    for (int pIdx = 0; pIdx < parents.size(); pIdx++) {
      HierarchyNode parent = parents.get(pIdx);
      List<HierarchyNode> children = childrenMap.get(parent.category.id);
      if (children == null) children = new ArrayList<>();

      int parentMode = children.isEmpty() ? 3 : 0;
      listContainer.addView(
          buildCategoryRow(db, parent, false, pIdx, parents, children.size(), isIncome, parentMode));

      for (int cIdx = 0; cIdx < children.size(); cIdx++) {
        HierarchyNode child = children.get(cIdx);
        int childMode = (cIdx == children.size() - 1) ? 2 : 1;
        ui.gap(listContainer, 2);
        listContainer.addView(
            buildCategoryRow(db, child, true, cIdx, children, 0, isIncome, childMode));
      }
      ui.gap(listContainer, 10);
    }
  }

  private View buildCategoryRow(
      SQLiteDatabase db,
      HierarchyNode node,
      boolean isChild,
      int index,
      List<HierarchyNode> siblings,
      int childCount,
      boolean isIncome,
      int mode) {
    LinearLayout row = ui.row();
    ui.pad(row, isChild ? 28 : 14, 12, 10, 12);
    row.setBackground(ui.segmentedShape(ui.surface, mode));

    if (isChild) {
      TextView treeMark = ui.label("└", 14, ui.muted, false);
      LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
      tp.rightMargin = ui.dp(8);
      row.addView(treeMark, tp);
    }

    int iconRes = ReferenceCategoryIcon.resource(node.category.iconKey, node.category.name, isIncome);
    int iconBgColor = BudgetUiKit.resolveIconColor(Math.abs(node.category.name.hashCode()));
    View iconCircle = BudgetUiKit.makeCircleIcon(this, iconRes, iconBgColor, ui);
    if (node.hidden) iconCircle.setAlpha(0.45f);
    LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28));
    ip.rightMargin = ui.dp(12);
    row.addView(iconCircle, ip);

    LinearLayout info = ui.col();
    LinearLayout titleLine = ui.row();
    TextView name =
        ui.label(node.category.name, isChild ? 15 : 16, node.hidden ? ui.muted : ui.text, !isChild);
    name.setSingleLine(true);
    name.setEllipsize(TextUtils.TruncateAt.END);
    titleLine.addView(name);

    if (node.hidden) {
      titleLine.addView(badgeView("已隐藏", ui.muted));
    } else if (node.category.custom) {
      titleLine.addView(badgeView("自定义", ui.accent));
    }
    info.addView(titleLine);

    if (!isChild && childCount > 0) {
      TextView sub = ui.label(childCount + " 个小类", 11, ui.muted, false);
      ui.pad(sub, 0, 2, 0, 0);
      info.addView(sub);
    }
    row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

    row.addView(moveButton("↑", index > 0, () -> swapOrder(db, siblings, index, index - 1)));
    row.addView(
        moveButton("↓", index < siblings.size() - 1, () -> swapOrder(db, siblings, index, index + 1)));

    row.setOnClickListener(v -> showNodeActionsDialog(db, node, isChild, siblings, index));
    return row;
  }

  private TextView badgeView(String text, int color) {
    TextView badge = ui.label(text, 10, color, true);
    ui.pad(badge, 6, 2, 6, 2);
    badge.setBackground(ui.shape(ui.dark ? 0x33FFFFFF : 0x18000000, 6));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
    lp.leftMargin = ui.dp(8);
    badge.setLayoutParams(lp);
    return badge;
  }

  private TextView moveButton(String label, boolean enabled, Runnable onClick) {
    TextView btn = ui.label(label, 15, enabled ? ui.accent : ui.muted, true);
    btn.setGravity(Gravity.CENTER);
    btn.setAlpha(enabled ? 1f : 0.3f);
    ui.pad(btn, 8, 6, 8, 6);
    if (enabled) btn.setOnClickListener(v -> onClick.run());
    return btn;
  }

  private void renderTrash(SQLiteDatabase db, List<HierarchyNode> allNodes) {
    List<HierarchyNode> deleted = new ArrayList<>();
    for (HierarchyNode n : allNodes) {
      if (n.deleted) deleted.add(n);
    }
    deleted.sort((a, b) -> Long.compare(b.deletedAt, a.deletedAt));

    if (deleted.isEmpty()) {
      TextView empty = ui.label("分类回收站为空。", 14, ui.muted, false);
      empty.setGravity(Gravity.CENTER);
      ui.pad(empty, 16, 40, 16, 40);
      listContainer.addView(empty);
      return;
    }

    SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
    for (int i = 0; i < deleted.size(); i++) {
      HierarchyNode node = deleted.get(i);
      int mode = deleted.size() == 1 ? 3 : (i == 0 ? 0 : (i == deleted.size() - 1 ? 2 : 1));
      LinearLayout row = ui.row();
      ui.pad(row, 16, 14, 16, 14);
      row.setBackground(ui.segmentedShape(ui.surface, mode));

      boolean isIncome = "income".equals(node.category.direction);
      ImageView icon = new ImageView(this);
      icon.setImageResource(
          ReferenceCategoryIcon.resource(node.category.iconKey, node.category.name, isIncome));
      androidx.core.widget.ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(ui.text));
      LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
      ip.rightMargin = ui.dp(12);
      row.addView(icon, ip);

      LinearLayout info = ui.col();
      info.addView(ui.label(node.category.name, 16, ui.text, true));
      String dirLabel =
          "income".equals(node.category.direction)
              ? "收入"
              : ("expenses".equals(node.category.direction) ? "支出" : "通用");
      String timeLabel = node.deletedAt > 0 ? fmt.format(new Date(node.deletedAt)) : "未知时间";
      TextView sub = ui.label(dirLabel + " · 删除于 " + timeLabel, 12, ui.muted, false);
      ui.pad(sub, 0, 3, 0, 0);
      info.addView(sub);

      row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
      row.addView(ui.label("›", 22, ui.muted, false));
      row.setOnClickListener(v -> showTrashItemDialog(db, node));

      listContainer.addView(row);
      if (i < deleted.size() - 1) ui.gap(listContainer, 2);
    }
  }

  private void showNodeActionsDialog(
      SQLiteDatabase db,
      HierarchyNode node,
      boolean isChild,
      List<HierarchyNode> siblings,
      int index) {
    List<String> labels = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    if (!isChild) {
      labels.add("添加小类");
      actions.add(() -> openAddCategoryScreen(node.category.id));
    }
    labels.add("编辑名称、方向与图标");
    actions.add(() -> openEditCategoryScreen(node.category));
    if (CategoryStore.isSystemCustomized(db, node.category.id)) {
      labels.add("恢复系统默认");
      actions.add(
          () -> CategoryEditorUi.confirmResetSystemCategory(this, ui, node.category, this::reload));
    }
    labels.add("更改所属大类");
    actions.add(() -> showMoveParentDialog(db, node));

    if (index > 0) {
      labels.add("置顶");
      actions.add(() -> moveToTop(db, siblings, index));
      labels.add("上移");
      actions.add(() -> swapOrder(db, siblings, index, index - 1));
    }
    if (index < siblings.size() - 1) {
      labels.add("下移");
      actions.add(() -> swapOrder(db, siblings, index, index + 1));
    }

    labels.add("迁移原分类数据到其他分类...");
    actions.add(() -> CategoryEditorUi.showMigrateDialog(this, ui, node.category, this::reload));

    if (!"other".equals(node.category.id)) {
      labels.add(node.hidden ? "取消隐藏" : "隐藏分类");
      actions.add(() -> setHidden(db, node.category.id, !node.hidden));
    }

    if (node.category.custom) {
      labels.add("移入回收站");
      actions.add(
          () ->
              CategoryEditorUi.confirmDeleteOrTrash(this, ui, node.category, true, this::reload));
    }

    new MaterialAlertDialogBuilder(this)
        .setTitle(node.category.name)
        .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
        .setNegativeButton("取消", null)
        .show();
  }

  private void openAddCategoryScreen(String presetParentId) {
    String dir = currentTab == TAB_INCOME ? "income" : "expenses";
    SettingsDetailActivity.startCategoryEditor(this, null, dir, true, presetParentId);
  }

  private void openEditCategoryScreen(CategoryStore.Category cat) {
    String dir = currentTab == TAB_INCOME ? "income" : "expenses";
    SettingsDetailActivity.startCategoryEditor(this, cat.id, dir, true, null);
  }

  private void showMoveParentDialog(SQLiteDatabase db, HierarchyNode node) {
    String dir = currentTab == TAB_INCOME ? "income" : "expenses";
    List<HierarchyNode> parents = loadTopLevelParents(db, dir);
    List<String> targetIds = new ArrayList<>();
    List<String> targetNames = new ArrayList<>();
    targetIds.add("");
    targetNames.add("设为大类（顶级分类）");

    for (HierarchyNode p : parents) {
      if (p.category.id.equals(node.category.id)) continue;
      targetIds.add(p.category.id);
      targetNames.add("归入「" + p.category.name + "」下");
    }

    new MaterialAlertDialogBuilder(this)
        .setTitle("更改所属大类")
        .setItems(
            targetNames.toArray(new String[0]),
            (d, which) -> {
              String newParentId = targetIds.get(which);
              db.beginTransaction();
              try {
                ContentValues v = new ContentValues();
                v.put("parent_id", newParentId);
                db.update(
                    "category_hierarchy", v, "category_id=?", new String[]{node.category.id});
                // Keep hierarchy strictly two-level: promote any children of node to top-level.
                if (!newParentId.isEmpty()) {
                  ContentValues promote = new ContentValues();
                  promote.put("parent_id", "");
                  db.update(
                      "category_hierarchy", promote, "parent_id=?", new String[]{node.category.id});
                }
                db.setTransactionSuccessful();
              } finally {
                db.endTransaction();
              }
              CategoryStore.placeAtEndOfGroup(
                  db, node.category.id, newParentId);
              reload();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private void swapOrder(
      SQLiteDatabase db, List<HierarchyNode> siblings, int indexA, int indexB) {
    if (indexA < 0 || indexB < 0 || indexA >= siblings.size() || indexB >= siblings.size()) return;
    ArrayList<String> orderedIds = new ArrayList<>(siblings.size());
    for (HierarchyNode node : siblings) {
      orderedIds.add(node.category.id);
    }
    String moved = orderedIds.get(indexA);
    orderedIds.set(indexA, orderedIds.get(indexB));
    orderedIds.set(indexB, moved);
    CategoryStore.reorderSiblings(db, orderedIds);
    reload();
  }

  private void moveToTop(SQLiteDatabase db, List<HierarchyNode> siblings, int index) {
    if (index <= 0 || index >= siblings.size()) return;
    ArrayList<String> orderedIds = new ArrayList<>(siblings.size());
    for (HierarchyNode node : siblings) {
      orderedIds.add(node.category.id);
    }
    String moved = orderedIds.remove(index);
    orderedIds.add(0, moved);
    CategoryStore.reorderSiblings(db, orderedIds);
    reload();
  }

  private void setHidden(SQLiteDatabase db, String categoryId, boolean hidden) {
    CategoryEditorUi.setCategoryHidden(db, categoryId, hidden);
    reload();
  }

  private void showTrashItemDialog(SQLiteDatabase db, HierarchyNode node) {
    new MaterialAlertDialogBuilder(this)
        .setTitle(node.category.name)
        .setMessage("可选择恢复该分类，或将其永久删除并自选迁移目标分类。")
        .setPositiveButton("恢复", (d, w) -> restoreFromTrash(db, node))
        .setNeutralButton(
            "永久删除",
            (d, w) ->
                CategoryEditorUi.confirmDeleteOrTrash(
                    this, ui, node.category, false, this::reload))
        .setNegativeButton("取消", null)
        .show();
  }

  private void restoreFromTrash(SQLiteDatabase db, HierarchyNode node) {
    String parentId = node.parentId;
    if (!parentId.isEmpty()) {
      try (Cursor c =
          db.rawQuery(
              "SELECT is_deleted FROM category_hierarchy WHERE category_id=?",
              new String[]{parentId})) {
        if (!c.moveToFirst() || c.getInt(0) != 0) {
          parentId = "";
        }
      }
    }
    ContentValues v = new ContentValues();
    v.put("is_deleted", 0);
    v.put("deleted_at", 0);
    v.put("parent_id", parentId);
    db.update("category_hierarchy", v, "category_id=?", new String[]{node.category.id});
    Toast.makeText(this, "分类已恢复", Toast.LENGTH_SHORT).show();
    reload();
  }

  private List<HierarchyNode> loadTopLevelParents(SQLiteDatabase db, String dir) {
    List<HierarchyNode> result = new ArrayList<>();
    for (HierarchyNode n : loadNodes(db)) {
      if (!n.deleted && n.parentId.isEmpty() && n.category.matchesDirection(dir)) {
        result.add(n);
      }
    }
    return result;
  }
}
