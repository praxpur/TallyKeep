package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Full-screen tag and tag-group manager using Material 3 segmented list styling. */
public final class TagsActivity extends Activity {
  private static final String[] PALETTE = {
      "#35618E", "#2E7D32", "#C62828", "#EF6C00",
      "#6A1B9A", "#00838F", "#AD1457", "#5D4037",
      "#455A64", "#F9A825"
  };

  public static void start(Context context) {
    context.startActivity(new Intent(context, TagsActivity.class));
  }

  private SettingsUi ui;
  private LinearLayout root;
  private LinearLayout contentArea;
  private String selectedGroup = TagStore.DEFAULT_GROUP;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);

    ui = SettingsUi.create(this);
    root = ui.applyWindow();
    setContentView(root);

    LinearLayout bar = ui.toolbar("标签管理", this::finish);
    TextView addBtn = ui.label("+ 新增", 13, onPrimaryContainer(), true);
    addBtn.setBackground(ui.shape(primaryContainer(), 18f));
    ui.pad(addBtn, 14, 7, 14, 7);
    addBtn.setOnClickListener(v -> showTagDialog(null));
    LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, -2);
    addLp.rightMargin = ui.dp(16);
    bar.addView(addBtn, addLp);
    root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

    contentArea = ui.col();
    root.addView(contentArea, new LinearLayout.LayoutParams(-1, 0, 1));
    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (ui != null) render();
  }

  private void render() {
    contentArea.removeAllViews();

    List<TagStore.Tag> allTags;
    List<String> groups;
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      allTags = TagStore.list(db);
      groups = TagStore.listGroups(db);
    }

    if (!groups.contains(selectedGroup)) {
      selectedGroup = groups.get(0);
    }

    Map<String, List<TagStore.Tag>> grouped = new LinkedHashMap<>();
    for (String g : groups) {
      grouped.put(g, new ArrayList<>());
    }
    for (TagStore.Tag tag : allTags) {
      grouped.computeIfAbsent(tag.groupName, k -> new ArrayList<>()).add(tag);
    }

    LinearLayout split = ui.row();
    split.setGravity(Gravity.TOP);
    contentArea.addView(split, new LinearLayout.LayoutParams(-1, 0, 1));

    // Left group rail (108dp matching detail_tag_manage_activity.xml)
    ScrollView groupScroll = new ScrollView(this);
    LinearLayout groupCol = ui.col();
    ui.pad(groupCol, 12, 8, 6, 16);
    List<String> groupKeys = new ArrayList<>(grouped.keySet());
    int gCount = groupKeys.size();
    int primaryContainer = primaryContainer();
    int onPrimaryContainer = onPrimaryContainer();
    for (int i = 0; i < gCount; i++) {
      String g = groupKeys.get(i);
      boolean active = g.equals(selectedGroup);
      int gMode = gCount == 1 ? 3 : (i == 0 ? 0 : (i == gCount - 1 ? 2 : 1));
      TextView item = ui.label(g, 14, active ? onPrimaryContainer : ui.text, active);
      item.setMaxLines(2);
      item.setEllipsize(TextUtils.TruncateAt.END);
      ui.pad(item, 12, 12, 12, 12);
      item.setBackground(ui.segmentedShape(active ? primaryContainer : ui.surface, gMode));
      item.setOnClickListener(v -> {
        selectedGroup = g;
        render();
      });
      item.setOnLongClickListener(v -> {
        showRenameGroupDialog(g);
        return true;
      });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
      if (i < gCount - 1) lp.bottomMargin = ui.dp(2);
      groupCol.addView(item, lp);
    }

    ui.gap(groupCol, 10);
    TextView addGroupBtn = ui.label("+ 分组", 13, ui.accent, true);
    addGroupBtn.setGravity(Gravity.CENTER);
    ui.pad(addGroupBtn, 10, 10, 10, 10);
    addGroupBtn.setBackground(ui.segmentedShape(ui.surface, 3));
    addGroupBtn.setOnClickListener(v -> showNewGroupDialog());
    groupCol.addView(addGroupBtn, new LinearLayout.LayoutParams(-1, -2));

    groupScroll.addView(groupCol);
    split.addView(groupScroll, new LinearLayout.LayoutParams(ui.dp(108), -1));

    // Right tag list
    ScrollView itemScroll = new ScrollView(this);
    itemScroll.setFillViewport(true);
    LinearLayout itemCol = ui.col();
    ui.pad(itemCol, 6, 8, 12, 16);

    List<TagStore.Tag> currentTags = grouped.getOrDefault(selectedGroup, new ArrayList<>());
    if (currentTags.isEmpty()) {
      LinearLayout emptyCard = ui.col();
      emptyCard.setGravity(Gravity.CENTER_HORIZONTAL);
      ui.pad(emptyCard, 20, 48, 20, 48);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_puzzle.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      emptyCard.addView(lottie, new LinearLayout.LayoutParams(ui.dp(150), ui.dp(150)));
      ui.gap(emptyCard, 12);
      TextView emptyTv = ui.label("该分组暂无标签", 13, ui.muted, false);
      emptyTv.setGravity(Gravity.CENTER);
      emptyCard.addView(emptyTv);
      ui.gap(emptyCard, 12);
      TextView createBtn = ui.label("添加标签", 13, onPrimaryContainer, true);
      ui.pad(createBtn, 16, 8, 16, 8);
      createBtn.setBackground(ui.shape(primaryContainer, 18f));
      createBtn.setOnClickListener(v -> showTagDialog(null));
      emptyCard.addView(createBtn, new LinearLayout.LayoutParams(-2, -2));
      itemCol.addView(emptyCard, new LinearLayout.LayoutParams(-1, -2));
    } else {
      for (int i = 0; i < currentTags.size(); i++) {
        TagStore.Tag tag = currentTags.get(i);
        int mode = currentTags.size() == 1 ? 3 : (i == 0 ? 0 : (i == currentTags.size() - 1 ? 2 : 1));
        itemCol.addView(buildTagRow(tag, currentTags, i, mode), new LinearLayout.LayoutParams(-1, -2));
        if (i < currentTags.size() - 1) {
          ui.gap(itemCol, 2);
        }
      }
    }

    itemScroll.addView(itemCol);
    split.addView(itemScroll, new LinearLayout.LayoutParams(0, -1, 1));
  }

  private View buildTagRow(TagStore.Tag tag, List<TagStore.Tag> groupTags, int index, int mode) {
    LinearLayout r = ui.row();
    r.setMinimumHeight(ui.dp(56));
    ui.pad(r, 16, 12, 10, 12);
    r.setBackground(ui.segmentedShape(ui.surface, mode));

    View dot = new View(this);
    GradientDrawable dotBg = new GradientDrawable();
    dotBg.setShape(GradientDrawable.OVAL);
    dotBg.setColor(safeColor(tag.color));
    dot.setBackground(dotBg);
    LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.dp(12), ui.dp(12));
    dotLp.rightMargin = ui.dp(12);
    r.addView(dot, dotLp);

    TextView nameTv = ui.label(tag.name, 15, ui.text, true);
    nameTv.setSingleLine(true);
    nameTv.setEllipsize(TextUtils.TruncateAt.END);
    r.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1));

    TextView up = ui.label("↑", 16, index > 0 ? ui.accent : ui.muted, true);
    ui.pad(up, 10, 6, 8, 6);
    if (index > 0) {
      up.setOnClickListener(v -> swapTagOrder(groupTags, index, index - 1));
    }
    r.addView(up);

    TextView down = ui.label("↓", 16, index < groupTags.size() - 1 ? ui.accent : ui.muted, true);
    ui.pad(down, 8, 6, 8, 6);
    if (index < groupTags.size() - 1) {
      down.setOnClickListener(v -> swapTagOrder(groupTags, index, index + 1));
    }
    r.addView(down);

    r.setOnClickListener(v -> showTagDialog(tag));
    return r;
  }

  private void swapTagOrder(List<TagStore.Tag> groupTags, int from, int to) {
    ArrayList<String> ids = new ArrayList<>();
    for (TagStore.Tag t : groupTags) {
      ids.add(t.id);
    }
    String moved = ids.get(from);
    ids.set(from, ids.get(to));
    ids.set(to, moved);

    try (Ledger ledger = new Ledger(this)) {
      TagStore.reorder(ledger.getWritableDatabase(), ids);
    }
    render();
  }

  private void showTagDialog(TagStore.Tag existing) {
    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);

    form.addView(ui.label("所属分组", 13, ui.muted, false));
    EditText groupInput = new EditText(this);
    groupInput.setHint("分组名称");
    groupInput.setSingleLine(true);
    groupInput.setText(existing != null ? existing.groupName : selectedGroup);
    form.addView(groupInput);

    ui.gap(form, 10);
    form.addView(ui.label("标签名称", 13, ui.muted, false));
    EditText nameInput = new EditText(this);
    nameInput.setHint("例如：聚餐、报销、出差");
    nameInput.setSingleLine(true);
    if (existing != null) {
      nameInput.setText(existing.name);
      nameInput.setSelection(nameInput.length());
    }
    form.addView(nameInput);

    ui.gap(form, 12);
    form.addView(ui.label("标签颜色", 13, ui.muted, false));
    ui.gap(form, 6);

    final String[] chosenColor = {existing != null ? existing.color : PALETTE[0]};
    HorizontalScrollView colorScroll = new HorizontalScrollView(this);
    colorScroll.setHorizontalScrollBarEnabled(false);
    LinearLayout colorRow = ui.row();
    List<View> swatches = new ArrayList<>();
    for (String hex : PALETTE) {
      View swatch = new View(this);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(30), ui.dp(30));
      lp.rightMargin = ui.dp(10);
      swatches.add(swatch);
      swatch.setOnClickListener(v -> {
        chosenColor[0] = hex;
        updateSwatches(swatches, chosenColor[0]);
      });
      colorRow.addView(swatch, lp);
    }
    updateSwatches(swatches, chosenColor[0]);
    colorScroll.addView(colorRow);
    form.addView(colorScroll);

    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
        .setTitle(existing == null ? "新增标签" : "编辑标签")
        .setView(form)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String g = groupInput.getText().toString().trim();
          String n = nameInput.getText().toString().trim();
          if (n.isEmpty()) {
            Toast.makeText(this, "请输入标签名称", Toast.LENGTH_SHORT).show();
            return;
          }
          try (Ledger ledger = new Ledger(this)) {
            TagStore.save(
                ledger.getWritableDatabase(),
                existing == null ? null : existing.id,
                g,
                n,
                chosenColor[0]);
            selectedGroup = TagStore.normalizeGroup(g);
          } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
          }
          render();
        });

    if (existing != null) {
      builder.setNeutralButton("删除", (d, w) -> confirmDeleteTag(existing));
    }
    builder.show();
  }

  private void updateSwatches(List<View> swatches, String activeHex) {
    for (int i = 0; i < swatches.size() && i < PALETTE.length; i++) {
      String hex = PALETTE[i];
      GradientDrawable bg = new GradientDrawable();
      bg.setShape(GradientDrawable.OVAL);
      bg.setColor(safeColor(hex));
      if (hex.equalsIgnoreCase(activeHex)) {
        bg.setStroke(ui.dp(3), ui.text);
      }
      swatches.get(i).setBackground(bg);
    }
  }

  private void confirmDeleteTag(TagStore.Tag tag) {
    new MaterialAlertDialogBuilder(this)
        .setTitle("删除标签")
        .setMessage("确定删除标签“" + tag.name + "”？已有账单记录不会被删除。")
        .setNegativeButton("取消", null)
        .setPositiveButton("删除", (d, w) -> {
          try (Ledger ledger = new Ledger(this)) {
            TagStore.delete(ledger.getWritableDatabase(), tag.id);
          }
          render();
        })
        .show();
  }

  private void showNewGroupDialog() {
    EditText input = new EditText(this);
    input.setHint("输入新分组名称");
    input.setSingleLine(true);
    LinearLayout wrap = ui.col();
    ui.pad(wrap, 20, 8, 20, 0);
    wrap.addView(input);

    new MaterialAlertDialogBuilder(this)
        .setTitle("新增分组")
        .setView(wrap)
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          String g = input.getText().toString().trim();
          if (g.isEmpty()) return;
          selectedGroup = g;
          showTagDialog(null);
        })
        .show();
  }

  private void showRenameGroupDialog(String oldGroup) {
    EditText input = new EditText(this);
    input.setText(oldGroup);
    input.setSelection(input.length());
    input.setSingleLine(true);
    LinearLayout wrap = ui.col();
    ui.pad(wrap, 20, 8, 20, 0);
    wrap.addView(input);

    new MaterialAlertDialogBuilder(this)
        .setTitle("重命名分组")
        .setView(wrap)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String next = input.getText().toString().trim();
          if (next.isEmpty()) return;
          try (Ledger ledger = new Ledger(this)) {
            TagStore.renameGroup(ledger.getWritableDatabase(), oldGroup, next);
            selectedGroup = next;
          }
          render();
        })
        .show();
  }

  private int primaryContainer() {
    return Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
  }

  private int onPrimaryContainer() {
    return Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
  }

  private static int safeColor(String hex) {
    try {
      return Color.parseColor(hex);
    } catch (Exception e) {
      return Color.parseColor(TagStore.DEFAULT_COLOR);
    }
  }
}
