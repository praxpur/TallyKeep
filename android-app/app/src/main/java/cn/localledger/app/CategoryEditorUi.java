package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.database.sqlite.SQLiteDatabase;
import android.text.TextUtils;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;

/**
 * Shared helpers for saving, resetting, deleting, and migrating category references across the
 * database and preferences. The full-screen editor lives in {@link SettingsDetailActivity}.
 */
public final class CategoryEditorUi {
  private CategoryEditorUi() {}

  /**
   * Saves a new or updated category, prompting the user to migrate incompatible records if an
   * existing category's direction is narrowed or switched.
   */
  public static void saveCategoryWithDirectionCheck(
      Activity activity,
      SettingsUi ui,
      CategoryStore.Category existing,
      String name,
      String chosenDir,
      String iconKey,
      String parentIdOrNull,
      Runnable onSaved) {
    String trimmed = name == null ? "" : name.trim();
    if (trimmed.isEmpty()) {
      showError(activity, ui, "分类名称不能为空");
      return;
    }

    if (existing != null) {
      String droppedDir = droppedDirection(existing.direction, chosenDir);
      if (!droppedDir.isEmpty()) {
        CategoryMigration.Impact impact;
        try (Ledger ledger = new Ledger(activity)) {
          impact =
              CategoryMigration.inspect(
                  activity, ledger.getReadableDatabase(), existing.id, droppedDir);
        }
        if (impact.countForDirection(droppedDir) > 0) {
          showDirectionMigrationDialog(
              activity,
              ui,
              existing,
              trimmed,
              chosenDir,
              iconKey,
              parentIdOrNull,
              droppedDir,
              impact,
              onSaved);
          return;
        }
      }
    }

    try (Ledger ledger = new Ledger(activity)) {
      String targetId;
      if (existing == null) {
        targetId = CategoryStore.addCustomCategory(ledger, trimmed, chosenDir, iconKey);
      } else {
        targetId = existing.id;
        CategoryStore.updateCategory(ledger, existing.id, trimmed, chosenDir, iconKey);
      }
      if (parentIdOrNull != null) {
        updateParentId(ledger.getWritableDatabase(), targetId, parentIdOrNull);
      }
      Toast.makeText(activity, existing == null ? "分类已保存" : "分类已更新", Toast.LENGTH_SHORT).show();
      if (onSaved != null) onSaved.run();
    } catch (Exception e) {
      showError(activity, ui, "保存失败：" + e.getMessage());
    }
  }

  /** Opens a dialog allowing the user to migrate all references of {@code source} to another category. */
  public static void showMigrateDialog(
      Activity activity, SettingsUi ui, CategoryStore.Category source, Runnable onDone) {
    if (source == null) return;
    CategoryMigration.Impact impact;
    List<CategoryStore.Category> targets;
    try (Ledger ledger = new Ledger(activity)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      impact = CategoryMigration.inspect(activity, db, source.id);
      targets = loadMigrationTargets(db, source.id, source.direction);
    }
    if (targets.isEmpty()) {
      showError(activity, ui, "没有可用的目标分类");
      return;
    }

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);
    form.addView(
        ui.label(
            "将「" + source.name + "」关联的账单、预算、规则与快捷配置统一迁移至目标分类。\n当前关联："
                + impact.describe(),
            13,
            ui.muted,
            false));

    ui.gap(form, 12);
    form.addView(ui.label("目标分类", 13, ui.muted, true));
    ui.gap(form, 4);
    Spinner spinner = createTargetSpinner(activity, targets, "other");
    form.addView(spinner, new LinearLayout.LayoutParams(-1, -2));

    CheckBox afterCheck = null;
    if (source.custom || !"other".equals(source.id)) {
      ui.gap(form, 8);
      afterCheck = new CheckBox(activity);
      afterCheck.setText(source.custom ? "迁移后同时删除原分类" : "迁移后同时隐藏原分类");
      afterCheck.setTextColor(ui.text);
      afterCheck.setTextSize(13);
      form.addView(afterCheck);
    }
    final CheckBox finalAfterCheck = afterCheck;

    AlertDialog dialog =
        new MaterialAlertDialogBuilder(activity)
            .setTitle("迁移分类数据")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "开始迁移",
                (d, w) -> {
                  CategoryStore.Category target = targets.get(spinner.getSelectedItemPosition());
                  boolean removeAfter = finalAfterCheck != null && finalAfterCheck.isChecked();
                  try (Ledger ledger = new Ledger(activity)) {
                    CategoryMigration.Result res =
                        CategoryStore.migrateCategory(activity, ledger, source.id, target.id);
                    if (removeAfter) {
                      if (source.custom) {
                        CategoryStore.deleteCustomCategory(
                            activity, ledger, source.id, target.id);
                      } else {
                        setCategoryHidden(ledger.getWritableDatabase(), source.id, true);
                      }
                    }
                    Toast.makeText(
                            activity,
                            "已迁移 " + res.total() + " 项至「" + target.name + "」",
                            Toast.LENGTH_SHORT)
                        .show();
                    if (onDone != null) onDone.run();
                  } catch (Exception e) {
                    showError(activity, ui, "迁移失败：" + e.getMessage());
                  }
                })
            .create();
    dialog.setOnShowListener(d -> styleDialogButtons(dialog, ui, false));
    dialog.show();
  }

  /**
   * Confirms moving a custom category to trash (optional migration) or permanently deleting it
   * (mandatory migration to a selected target category, defaulting to {@code other}).
   */
  public static void confirmDeleteOrTrash(
      Activity activity,
      SettingsUi ui,
      CategoryStore.Category cat,
      boolean moveToTrashOnly,
      Runnable onDone) {
    if (cat == null) return;
    if (!cat.custom) {
      showError(activity, ui, "系统内置分类不可删除，您可以编辑其名称/图标或将其隐藏");
      return;
    }

    CategoryMigration.Impact impact;
    List<CategoryStore.Category> targets;
    try (Ledger ledger = new Ledger(activity)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      impact = CategoryMigration.inspect(activity, db, cat.id);
      targets = loadMigrationTargets(db, cat.id, cat.direction);
    }

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);
    String summary =
        impact.totalCount() > 0
            ? "当前有 " + impact.describe() + " 使用「" + cat.name + "」。"
            : "当前暂无账单或配置使用「" + cat.name + "」。";
    form.addView(ui.label(summary, 13, ui.muted, false));

    final boolean hasImpact = impact.totalCount() > 0 && !targets.isEmpty();
    final Spinner spinner;
    if (hasImpact) {
      ui.gap(form, 12);
      if (moveToTrashOnly) {
        form.addView(ui.label("关联数据迁移（可选）", 13, ui.muted, true));
        ui.gap(form, 4);
        List<String> labels = new ArrayList<>();
        labels.add("不迁移，保留原有分类关联");
        for (CategoryStore.Category t : targets) labels.add("迁移至：" + t.name);
        spinner = new Spinner(activity);
        spinner.setAdapter(
            new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item, labels));
      } else {
        form.addView(ui.label("将关联账单与配置迁移至", 13, ui.muted, true));
        ui.gap(form, 4);
        spinner = createTargetSpinner(activity, targets, "other");
      }
      form.addView(spinner, new LinearLayout.LayoutParams(-1, -2));
    } else {
      spinner = null;
    }

    String title = moveToTrashOnly ? "移入分类回收站？" : "永久删除自定义分类？";
    String posLabel = moveToTrashOnly ? "移入回收站" : "删除并迁移";
    AlertDialog dialog =
        new MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton(
                posLabel,
                (d, w) -> {
                  try (Ledger ledger = new Ledger(activity)) {
                    SQLiteDatabase db = ledger.getWritableDatabase();
                    if (moveToTrashOnly) {
                      if (spinner != null && spinner.getSelectedItemPosition() > 0) {
                        CategoryStore.Category target =
                            targets.get(spinner.getSelectedItemPosition() - 1);
                        CategoryStore.migrateCategory(activity, ledger, cat.id, target.id);
                      }
                      moveCategoryToTrash(db, cat.id);
                      Toast.makeText(
                              activity, "已将「" + cat.name + "」移入回收站", Toast.LENGTH_SHORT)
                          .show();
                    } else {
                      String targetId = "other";
                      if (spinner != null && !targets.isEmpty()) {
                        targetId = targets.get(spinner.getSelectedItemPosition()).id;
                      }
                      CategoryStore.deleteCustomCategory(activity, ledger, cat.id, targetId);
                      Toast.makeText(activity, "已删除分类：" + cat.name, Toast.LENGTH_SHORT).show();
                    }
                    if (onDone != null) onDone.run();
                  } catch (Exception e) {
                    showError(activity, ui, "操作失败：" + e.getMessage());
                  }
                })
            .create();
    dialog.setOnShowListener(d -> styleDialogButtons(dialog, ui, true));
    dialog.show();
  }

  /** Prompts confirmation and resets a customized system category back to its built-in defaults. */
  public static void confirmResetSystemCategory(
      Activity activity, SettingsUi ui, CategoryStore.Category cat, Runnable onDone) {
    if (cat == null || !CategoryStore.isBuiltin(cat.id)) return;
    AlertDialog dialog =
        new MaterialAlertDialogBuilder(activity)
            .setTitle("恢复系统默认？")
            .setMessage("将「" + cat.name + "」的名称、图标与收支方向恢复为系统默认设置，已有账单保持不变。")
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "恢复默认",
                (d, w) -> {
                  try (Ledger ledger = new Ledger(activity)) {
                    CategoryStore.resetSystemCategory(ledger, cat.id);
                    Toast.makeText(activity, "已恢复系统默认分类", Toast.LENGTH_SHORT).show();
                    if (onDone != null) onDone.run();
                  } catch (Exception e) {
                    showError(activity, ui, "恢复失败：" + e.getMessage());
                  }
                })
            .create();
    dialog.setOnShowListener(d -> styleDialogButtons(dialog, ui, false));
    dialog.show();
  }

  /** Updates {@code category_hierarchy.is_hidden} for the given category id. */
  public static void setCategoryHidden(SQLiteDatabase db, String categoryId, boolean hidden) {
    if (db == null || TextUtils.isEmpty(categoryId)) return;
    CategoryManageActivity.ensure(db);
    ContentValues v = new ContentValues();
    v.put("is_hidden", hidden ? 1 : 0);
    db.update("category_hierarchy", v, "category_id=?", new String[] {categoryId});
  }

  private static void showDirectionMigrationDialog(
      Activity activity,
      SettingsUi ui,
      CategoryStore.Category existing,
      String newName,
      String newDir,
      String iconKey,
      String parentIdOrNull,
      String droppedDir,
      CategoryMigration.Impact impact,
      Runnable onSaved) {
    List<CategoryStore.Category> targets;
    try (Ledger ledger = new Ledger(activity)) {
      targets = loadMigrationTargets(ledger.getReadableDatabase(), existing.id, droppedDir);
    }

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);
    String droppedLabel = "income".equals(droppedDir) ? "收入" : "支出";
    String newLabel = "income".equals(newDir) ? "收入" : "支出";
    form.addView(
        ui.label(
            "分类「"
                + existing.name
                + "」下仍有 "
                + impact.countForDirection(droppedDir)
                + " 项"
                + droppedLabel
                + "关联数据（"
                + impact.describe()
                + "）。改为仅适用「"
                + newLabel
                + "」前，建议迁移原"
                + droppedLabel
                + "数据或将分类保持为「通用」。",
            13,
            ui.muted,
            false));

    final Spinner spinner = targets.isEmpty() ? null : createTargetSpinner(activity, targets, "other");
    if (spinner != null) {
      ui.gap(form, 12);
      form.addView(ui.label("将原" + droppedLabel + "数据迁移至", 13, ui.muted, true));
      ui.gap(form, 4);
      form.addView(spinner, new LinearLayout.LayoutParams(-1, -2));
    }

    AlertDialog dialog =
        new MaterialAlertDialogBuilder(activity)
            .setTitle("迁移旧方向关联数据")
            .setView(form)
            .setNegativeButton("取消", null)
            .setNeutralButton(
                "设为通用",
                (d, w) -> {
                  try (Ledger ledger = new Ledger(activity)) {
                    CategoryStore.updateCategory(ledger, existing.id, newName, "all", iconKey);
                    if (parentIdOrNull != null) {
                      updateParentId(ledger.getWritableDatabase(), existing.id, parentIdOrNull);
                    }
                    Toast.makeText(activity, "已保存为通用分类", Toast.LENGTH_SHORT).show();
                    if (onSaved != null) onSaved.run();
                  } catch (Exception e) {
                    showError(activity, ui, "保存失败：" + e.getMessage());
                  }
                })
            .setPositiveButton(
                "迁移并保存",
                (d, w) -> {
                  String targetId =
                      (spinner != null && !targets.isEmpty())
                          ? targets.get(spinner.getSelectedItemPosition()).id
                          : "other";
                  try (Ledger ledger = new Ledger(activity)) {
                    SQLiteDatabase db = ledger.getWritableDatabase();
                    db.beginTransaction();
                    try {
                      CategoryMigration.migrate(null, db, existing.id, targetId, droppedDir);
                      CategoryStore.updateCategory(ledger, existing.id, newName, newDir, iconKey);
                      if (parentIdOrNull != null) {
                        updateParentId(db, existing.id, parentIdOrNull);
                      }
                      db.setTransactionSuccessful();
                    } finally {
                      db.endTransaction();
                    }
                    CategoryMigration.migratePreferences(activity, existing.id, targetId, droppedDir);
                    Toast.makeText(activity, "已迁移旧数据并保存分类", Toast.LENGTH_SHORT).show();
                    if (onSaved != null) onSaved.run();
                  } catch (Exception e) {
                    showError(activity, ui, "迁移失败：" + e.getMessage());
                  }
                })
            .create();
    dialog.setOnShowListener(d -> styleDialogButtons(dialog, ui, false));
    dialog.show();
  }

  private static String droppedDirection(String oldDir, String newDir) {
    if ("all".equals(newDir) || TextUtils.equals(oldDir, newDir)) return "";
    if ("all".equals(oldDir)) return "income".equals(newDir) ? "expenses" : "income";
    if ("expenses".equals(oldDir) && "income".equals(newDir)) return "expenses";
    if ("income".equals(oldDir) && "expenses".equals(newDir)) return "income";
    return "";
  }

  private static List<CategoryStore.Category> loadMigrationTargets(
      SQLiteDatabase db, String excludeId, String preferredDir) {
    List<CategoryStore.Category> preferred = new ArrayList<>();
    List<CategoryStore.Category> fallback = new ArrayList<>();
    for (CategoryStore.Category cat : CategoryStore.list(db, "all")) {
      if (excludeId.equals(cat.id)) continue;
      if (TextUtils.isEmpty(preferredDir) || "all".equals(preferredDir) || cat.matchesDirection(preferredDir)) {
        preferred.add(cat);
      } else {
        fallback.add(cat);
      }
    }
    preferred.addAll(fallback);
    if (preferred.isEmpty()) {
      for (CategoryStore.Category cat : CategoryStore.all(db)) {
        if (!excludeId.equals(cat.id)) preferred.add(cat);
      }
    }
    return preferred;
  }

  private static Spinner createTargetSpinner(
      Activity activity, List<CategoryStore.Category> targets, String defaultTargetId) {
    List<String> names = new ArrayList<>(targets.size());
    int defaultIdx = 0;
    for (int i = 0; i < targets.size(); i++) {
      CategoryStore.Category cat = targets.get(i);
      String dirTag = "all".equals(cat.direction) ? "通用" : ("income".equals(cat.direction) ? "收入" : "支出");
      names.add(cat.name + "（" + dirTag + "）");
      if (defaultTargetId.equals(cat.id)) defaultIdx = i;
    }
    Spinner spinner = new Spinner(activity);
    spinner.setAdapter(
        new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item, names));
    spinner.setSelection(defaultIdx);
    return spinner;
  }

  static String queryParentId(SQLiteDatabase db, String categoryId) {
    try (android.database.Cursor c =
        db.rawQuery(
            "SELECT parent_id FROM category_hierarchy WHERE category_id=?",
            new String[] {categoryId})) {
      if (c.moveToFirst() && c.getString(0) != null) return c.getString(0);
    }
    return "";
  }

  private static void updateParentId(SQLiteDatabase db, String categoryId, String parentId) {
    CategoryManageActivity.ensure(db);
    String current = queryParentId(db, categoryId);
    String target = parentId == null ? "" : parentId;
    ContentValues v = new ContentValues();
    v.put("parent_id", target);
    db.update("category_hierarchy", v, "category_id=?", new String[] {categoryId});
    // Keep hierarchy strictly two-level: a category that becomes a child promotes its own children.
    if (!target.isEmpty()) {
      ContentValues promote = new ContentValues();
      promote.put("parent_id", "");
      db.update("category_hierarchy", promote, "parent_id=?", new String[] {categoryId});
    }
    if (!target.equals(current)) {
      CategoryStore.placeAtEndOfGroup(db, categoryId, target);
    }
  }

  private static void moveCategoryToTrash(SQLiteDatabase db, String categoryId) {
    CategoryManageActivity.ensure(db);
    db.beginTransaction();
    try {
      ContentValues promote = new ContentValues();
      promote.put("parent_id", "");
      db.update("category_hierarchy", promote, "parent_id=?", new String[] {categoryId});

      ContentValues v = new ContentValues();
      v.put("is_deleted", 1);
      v.put("deleted_at", System.currentTimeMillis());
      v.put("parent_id", "");
      db.update("category_hierarchy", v, "category_id=?", new String[] {categoryId});
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  private static void styleDialogButtons(
      AlertDialog dialog, SettingsUi ui, boolean positiveDestructive) {
    Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
    if (pos != null) {
      pos.setTextColor(positiveDestructive ? BudgetUiKit.errorColor(ui) : ui.accent);
    }
    Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
    if (neg != null) neg.setTextColor(ui.muted);
    Button neu = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
    if (neu != null) neu.setTextColor(ui.accent);
  }

  private static void showError(Activity activity, SettingsUi ui, String message) {
    AlertDialog dialog =
        new MaterialAlertDialogBuilder(activity)
            .setMessage(message)
            .setPositiveButton("知道了", null)
            .create();
    dialog.setOnShowListener(d -> styleDialogButtons(dialog, ui, false));
    dialog.show();
  }
}
