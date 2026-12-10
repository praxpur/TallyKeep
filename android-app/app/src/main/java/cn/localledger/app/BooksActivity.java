package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Multi-book (多账本) management screen: switch active book, create from templates, edit, and recycle bin. */
public final class BooksActivity extends Activity {
  private static final class TemplatePreset {
    final String type;
    final String label;
    final int defaultColor;

    TemplatePreset(String type, String label, int defaultColor) {
      this.type = type;
      this.label = label;
      this.defaultColor = defaultColor;
    }
  }

  private static final TemplatePreset[] PRESETS = {
    new TemplatePreset(BookStore.TEMPLATE_DAILY, "日常账本", 0xFF35618E),
    new TemplatePreset(BookStore.TEMPLATE_TRAVEL, "旅行账本", 0xFF00897B),
    new TemplatePreset(BookStore.TEMPLATE_RENOVATION, "装修账本", 0xFFE65100),
    new TemplatePreset(BookStore.TEMPLATE_BUSINESS, "生意账本", 0xFF5E35B1),
    new TemplatePreset(BookStore.TEMPLATE_BABY, "宝宝账本", 0xFFD81B60),
    new TemplatePreset(BookStore.TEMPLATE_CUSTOM, "自定义", 0xFF546E7A)
  };

  private static final int[] COVER_COLORS = {
    0xFF35618E,
    0xFF00897B,
    0xFFE65100,
    0xFF5E35B1,
    0xFFD81B60,
    0xFF2E7D32,
    0xFFC62828,
    0xFF546E7A
  };

  private static final String[] CURRENCIES = {"CNY", "USD", "HKD", "EUR", "JPY", "GBP"};

  private SettingsUi ui;
  private LinearLayout listContainer;
  private TextView trashHeaderBtn;

  public static void start(Context context) {
    if (context == null) return;
    Intent intent = new Intent(context, BooksActivity.class);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();

    LinearLayout bar = ui.toolbar("多账本管理", this::finish);
    trashHeaderBtn = ui.label("回收站", 14, ui.accent, true);
    ui.pad(trashHeaderBtn, 12, 10, 16, 10);
    trashHeaderBtn.setOnClickListener(v -> showTrashDialog());
    bar.addView(trashHeaderBtn, new LinearLayout.LayoutParams(-2, -2));
    root.addView(bar);

    FrameLayout stage = new FrameLayout(this);
    root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    listContainer = ui.col();
    ui.pad(listContainer, 12, 8, 12, 88);
    scroll.addView(listContainer);
    stage.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

    int primaryContainer = Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
    int onPrimaryContainer = Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
    ExtendedFloatingActionButton fab = new ExtendedFloatingActionButton(this);
    fab.setText("新建账本");
    fab.setIconResource(R.drawable.reference_ic_action_add);
    fab.setIconTint(ColorStateList.valueOf(onPrimaryContainer));
    fab.setTextColor(onPrimaryContainer);
    fab.setBackgroundTintList(ColorStateList.valueOf(primaryContainer));
    fab.setRippleColor(ColorStateList.valueOf((ui.accent & 0x00FFFFFF) | (30 << 24)));
    fab.setOnClickListener(v -> showCreateDialog());
    FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(-2, -2);
    fabLp.gravity = Gravity.BOTTOM | Gravity.END;
    fabLp.setMargins(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
    stage.addView(fab, fabLp);

    setContentView(root);

    reload();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    reload();
  }

  private void reload() {
    if (listContainer == null) return;
    listContainer.removeAllViews();

    List<BookStore.Book> activeBooks = new ArrayList<>();
    List<BookStore.Book> trashedBooks = new ArrayList<>();
    Map<String, Integer> billCounts;
    String activeBookId;

    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      BookStore.ensure(db);
      activeBookId = BookStore.getActiveBook(this, db).id;
      for (BookStore.Book b : BookStore.list(db, true)) {
        if (b.isDeleted) trashedBooks.add(b);
        else activeBooks.add(b);
      }
      billCounts = BookStore.countBillsByBook(db);
    }

    if (trashHeaderBtn != null) {
      trashHeaderBtn.setText(trashedBooks.isEmpty() ? "回收站" : "回收站 (" + trashedBooks.size() + ")");
    }

    if (activeBooks.isEmpty()) {
      LinearLayout empty = ui.col();
      empty.setGravity(Gravity.CENTER_HORIZONTAL);
      ui.pad(empty, 24, 64, 24, 48);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_puzzle.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      empty.addView(lottie, new LinearLayout.LayoutParams(ui.dp(180), ui.dp(180)));
      ui.gap(empty, 12);
      TextView emptyTv = ui.label("暂无账本", 13, ui.muted, false);
      emptyTv.setGravity(Gravity.CENTER);
      empty.addView(emptyTv);
      listContainer.addView(empty, new LinearLayout.LayoutParams(-1, -2));
      return;
    }

    int count = activeBooks.size();
    for (int i = 0; i < count; i++) {
      BookStore.Book book = activeBooks.get(i);
      int bills = billCounts.getOrDefault(book.id, 0);
      boolean isActive = book.id.equals(activeBookId);
      listContainer.addView(
          buildBookCard(book, bills, isActive, count > 1),
          new LinearLayout.LayoutParams(-1, -2));
      if (i < count - 1) ui.gap(listContainer, 12);
    }
  }

  private View buildBookCard(
      BookStore.Book book, int billCount, boolean isActive, boolean canTrash) {
    int outlineColor = Color.parseColor(ui.dark ? "#42474E" : "#C3C7CF");
    MaterialCardView card = new MaterialCardView(this);
    card.setRadius(ui.dp(12));
    card.setCardElevation(0f);
    card.setCardBackgroundColor(ui.surface);
    card.setStrokeWidth(ui.dp(1));
    card.setStrokeColor(outlineColor);

    LinearLayout layout = ui.col();

    MaterialCardView coverCard = new MaterialCardView(this);
    coverCard.setRadius(ui.dp(12));
    coverCard.setCardElevation(0f);
    coverCard.setStrokeWidth(0);

    FrameLayout coverBox = new FrameLayout(this);
    GradientDrawable coverBg =
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {book.coverColor, darkenColor(book.coverColor, 0.72f)});
    coverBg.setCornerRadius(ui.dp(12));
    coverBox.setBackground(coverBg);

    View mask = new View(this);
    mask.setBackgroundColor(Color.parseColor(ui.dark ? "#55000000" : "#26000000"));
    coverBox.addView(mask, new FrameLayout.LayoutParams(-1, -1));

    if (isActive) {
      LinearLayout badge = ui.row();
      badge.setBackground(ui.shape(Color.parseColor("#4D000000"), 8f));
      ui.pad(badge, 6, 2, 6, 2);

      View dot = new View(this);
      GradientDrawable dotBg = new GradientDrawable();
      dotBg.setShape(GradientDrawable.OVAL);
      dotBg.setColor(Color.parseColor("#CCFFFFFF"));
      dot.setBackground(dotBg);
      LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.dp(6), ui.dp(6));
      dotLp.rightMargin = ui.dp(4);
      badge.addView(dot, dotLp);

      TextView tvUse = ui.label("当前使用", 12, Color.parseColor("#E5FFFFFF"), false);
      badge.addView(tvUse);

      FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(-2, -2);
      badgeLp.gravity = Gravity.TOP | Gravity.START;
      badgeLp.setMargins(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
      coverBox.addView(badge, badgeLp);
    } else if (book.isDefault) {
      TextView defaultBadge = ui.label("默认账本", 11, Color.parseColor("#E5FFFFFF"), false);
      defaultBadge.setBackground(ui.shape(Color.parseColor("#4D000000"), 8f));
      ui.pad(defaultBadge, 6, 2, 6, 2);
      FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(-2, -2);
      badgeLp.gravity = Gravity.TOP | Gravity.START;
      badgeLp.setMargins(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
      coverBox.addView(defaultBadge, badgeLp);
    }

    coverCard.addView(coverBox, new FrameLayout.LayoutParams(-1, ui.dp(150)));
    layout.addView(coverCard, new LinearLayout.LayoutParams(-1, ui.dp(150)));

    LinearLayout bottomRow = ui.row();
    LinearLayout.LayoutParams infoRowLp = new LinearLayout.LayoutParams(-1, -2);
    infoRowLp.leftMargin = ui.dp(12);
    infoRowLp.rightMargin = ui.dp(4);

    LinearLayout info = ui.col();
    TextView nameTv = ui.label(book.name, 15, ui.text, false);
    nameTv.setSingleLine(true);
    nameTv.setEllipsize(TextUtils.TruncateAt.END);
    info.addView(nameTv);

    StringBuilder sub = new StringBuilder();
    sub.append(BookStore.templateLabel(book.templateType))
        .append(" · ")
        .append(book.currencyCode)
        .append(" · ")
        .append(billCount)
        .append(" 笔账单");
    if (!book.note.isEmpty()) {
      sub.append(" · ").append(book.note);
    }
    TextView subTv = ui.label(sub.toString(), 11, ui.muted, false);
    subTv.setSingleLine(true);
    subTv.setEllipsize(TextUtils.TruncateAt.END);
    ui.pad(subTv, 0, 2, 0, 0);
    info.addView(subTv);

    LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, -2, 1);
    infoLp.topMargin = ui.dp(8);
    infoLp.bottomMargin = ui.dp(8);
    bottomRow.addView(info, infoLp);

    MaterialButton editBtn =
        new MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle);
    editBtn.setText("编辑");
    editBtn.setTextSize(13f);
    editBtn.setTextColor(ui.accent);
    editBtn.setBackgroundColor(Color.TRANSPARENT);
    editBtn.setRippleColor(ColorStateList.valueOf((ui.accent & 0x00FFFFFF) | (30 << 24)));
    editBtn.setMinWidth(0);
    editBtn.setMinimumWidth(0);
    editBtn.setPadding(ui.dp(12), 0, ui.dp(12), 0);
    editBtn.setOnClickListener(v -> showEditDialog(book, canTrash));
    bottomRow.addView(editBtn, new LinearLayout.LayoutParams(-2, -2));

    layout.addView(bottomRow, infoRowLp);
    card.addView(layout, new FrameLayout.LayoutParams(-1, -2));

    card.setOnClickListener(
        v -> {
          if (!isActive) {
            BookStore.setActiveBookId(this, book.id);
            Toast.makeText(this, "已切换到「" + book.name + "」", Toast.LENGTH_SHORT).show();
            reload();
          } else {
            Toast.makeText(this, "当前已在使用「" + book.name + "」", Toast.LENGTH_SHORT).show();
          }
        });
    card.setOnLongClickListener(
        v -> {
          showBookActions(book, isActive, canTrash);
          return true;
        });

    return card;
  }

  private void showBookActions(BookStore.Book book, boolean isActive, boolean canTrash) {
    List<String> labels = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    if (!isActive) {
      labels.add("设为当前账本");
      actions.add(
          () -> {
            BookStore.setActiveBookId(this, book.id);
            Toast.makeText(this, "已切换到「" + book.name + "」", Toast.LENGTH_SHORT).show();
            reload();
          });
    }

    labels.add("编辑账本");
    actions.add(() -> showEditDialog(book));

    if (!book.isDefault && canTrash) {
      labels.add("移入回收站");
      actions.add(() -> confirmMoveToTrash(book));
    }

    labels.add("打开账本回收站");
    actions.add(this::showTrashDialog);

    new MaterialAlertDialogBuilder(this)
        .setTitle(book.name)
        .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
        .setNegativeButton("取消", null)
        .show();
  }

  private void confirmMoveToTrash(BookStore.Book book) {
    new MaterialAlertDialogBuilder(this)
        .setTitle("移入回收站")
        .setMessage("确定将账本「" + book.name + "」移入回收站吗？账单数据不会被删除，可随时恢复。")
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "移入回收站",
            (d, w) -> {
              boolean ok;
              try (Ledger ledger = new Ledger(this)) {
                SQLiteDatabase db = ledger.getWritableDatabase();
                ok = BookStore.moveToTrash(db, book.id);
              }
              if (ok) {
                if (book.id.equals(BookStore.getActiveBookId(this))) {
                  BookStore.setActiveBookId(this, BookStore.DEFAULT_BOOK_ID);
                }
                Toast.makeText(this, "已移入回收站", Toast.LENGTH_SHORT).show();
                reload();
              } else {
                ui.notice("无法移入回收站（默认账本或最后一个账本不可删除）。");
              }
            })
        .show();
  }

  private void showCreateDialog() {
    showBookFormDialog(null, false);
  }

  private void showEditDialog(BookStore.Book editing) {
    showBookFormDialog(editing, false);
  }

  private void showEditDialog(BookStore.Book editing, boolean canTrash) {
    showBookFormDialog(editing, canTrash);
  }

  private void showBookFormDialog(BookStore.Book editing, boolean canTrash) {
    boolean isCreate = editing == null;
    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);

    final String[] selectedTemplate = {
      isCreate ? PRESETS[0].type : editing.templateType
    };
    final int[] selectedColor = {
      isCreate ? PRESETS[0].defaultColor : editing.coverColor
    };

    EditText nameInput = new EditText(this);
    nameInput.setHint("账本名称（最多 16 字）");
    nameInput.setFilters(new InputFilter[] {new InputFilter.LengthFilter(16)});
    nameInput.setSingleLine(true);
    nameInput.setText(isCreate ? PRESETS[0].label : editing.name);
    if (nameInput.getText() != null) {
      nameInput.setSelection(nameInput.getText().length());
    }

    final boolean[] userEditedName = {!isCreate};

    LinearLayout colorSwatchContainer = ui.row();
    final Runnable[] refreshColors = new Runnable[1];

    if (isCreate) {
      form.addView(ui.label("选择模板", 13, ui.accent, true));
      ui.gap(form, 6);

      LinearLayout presetGrid = ui.col();
      final List<TextView> presetChips = new ArrayList<>();
      final Runnable[] refreshPresets = new Runnable[1];

      for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
        LinearLayout chipRow = ui.row();
        for (int colIdx = 0; colIdx < 3; colIdx++) {
          int idx = rowIdx * 3 + colIdx;
          TemplatePreset preset = PRESETS[idx];
          TextView chip = ui.label(preset.label, 12, ui.text, false);
          chip.setGravity(Gravity.CENTER);
          ui.pad(chip, 8, 8, 8, 8);
          chip.setOnClickListener(
              v -> {
                selectedTemplate[0] = preset.type;
                selectedColor[0] = preset.defaultColor;
                String current = nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
                if (!userEditedName[0] || isPresetDefaultName(current)) {
                  nameInput.setText(preset.label);
                  nameInput.setSelection(preset.label.length());
                  userEditedName[0] = false;
                }
                if (refreshPresets[0] != null) refreshPresets[0].run();
                if (refreshColors[0] != null) refreshColors[0].run();
              });
          presetChips.add(chip);
          LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
          if (colIdx < 2) lp.rightMargin = ui.dp(6);
          chipRow.addView(chip, lp);
        }
        presetGrid.addView(chipRow);
        if (rowIdx == 0) ui.gap(presetGrid, 6);
      }

      refreshPresets[0] =
          () -> {
            for (int i = 0; i < PRESETS.length; i++) {
              boolean active = PRESETS[i].type.equals(selectedTemplate[0]);
              TextView chip = presetChips.get(i);
              chip.setBackground(ui.shape(active ? ui.accentSoft : ui.surface, 10f));
              chip.setTextColor(active ? ui.accent : ui.text);
              chip.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            }
          };
      refreshPresets[0].run();
      form.addView(presetGrid);
      ui.gap(form, 12);
    }

    form.addView(ui.label("账本名称", 13, ui.accent, true));
    form.addView(nameInput);
    ui.gap(form, 10);

    form.addView(ui.label("封面颜色", 13, ui.accent, true));
    ui.gap(form, 6);
    List<TextView> colorDots = new ArrayList<>();
    for (int i = 0; i < COVER_COLORS.length; i++) {
      int color = COVER_COLORS[i];
      TextView dot = new TextView(this);
      dot.setGravity(Gravity.CENTER);
      dot.setTextColor(Color.WHITE);
      dot.setTextSize(14);
      dot.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
      dot.setOnClickListener(
          v -> {
            selectedColor[0] = color;
            if (refreshColors[0] != null) refreshColors[0].run();
          });
      colorDots.add(dot);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(30), ui.dp(30));
      if (i < COVER_COLORS.length - 1) lp.rightMargin = ui.dp(8);
      colorSwatchContainer.addView(dot, lp);
    }
    refreshColors[0] =
        () -> {
          for (int i = 0; i < COVER_COLORS.length; i++) {
            int c = COVER_COLORS[i];
            boolean selected = c == selectedColor[0];
            TextView dot = colorDots.get(i);
            GradientDrawable bg = ui.shape(c, 15f);
            if (selected) {
              bg.setStroke(ui.dp(2), ui.text);
            }
            dot.setBackground(bg);
            dot.setText(selected ? "✓" : "");
          }
        };
    refreshColors[0].run();
    form.addView(colorSwatchContainer);
    ui.gap(form, 12);

    form.addView(ui.label("默认币种", 13, ui.accent, true));
    Spinner currencySpinner = new Spinner(this);
    currencySpinner.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, CURRENCIES));
    if (!isCreate) {
      for (int i = 0; i < CURRENCIES.length; i++) {
        if (CURRENCIES[i].equalsIgnoreCase(editing.currencyCode)) {
          currencySpinner.setSelection(i);
          break;
        }
      }
    }
    form.addView(currencySpinner);
    ui.gap(form, 8);

    form.addView(ui.label("备注（选填）", 13, ui.accent, true));
    EditText noteInput = new EditText(this);
    noteInput.setHint("例如：2026 年日本自由行");
    noteInput.setSingleLine(true);
    if (!isCreate) noteInput.setText(editing.note);
    form.addView(noteInput);

    ScrollView dialogScroll = new ScrollView(this);
    dialogScroll.addView(form);

    MaterialAlertDialogBuilder builder =
        new MaterialAlertDialogBuilder(this)
            .setTitle(isCreate ? "新建账本" : "编辑账本")
            .setView(dialogScroll)
            .setNegativeButton("取消", null)
            .setPositiveButton(
                isCreate ? "创建" : "保存",
                (d, w) -> {
                  String name =
                      nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
                  if (name.isEmpty()) {
                    ui.notice("请输入账本名称。");
                    return;
                  }
                  String currency = CURRENCIES[currencySpinner.getSelectedItemPosition()];
                  String note =
                      noteInput.getText() == null ? "" : noteInput.getText().toString().trim();
                  try (Ledger ledger = new Ledger(this)) {
                    SQLiteDatabase db = ledger.getWritableDatabase();
                    if (isCreate) {
                      BookStore.Book created =
                          BookStore.create(
                              db, name, selectedTemplate[0], selectedColor[0], currency, note);
                      Toast.makeText(
                              this, "已创建账本「" + created.name + "」", Toast.LENGTH_SHORT)
                          .show();
                    } else {
                      BookStore.update(db, editing.id, name, selectedColor[0], currency, note);
                      Toast.makeText(this, "已保存账本设置", Toast.LENGTH_SHORT).show();
                    }
                    reload();
                  } catch (Exception e) {
                    ui.notice("操作失败：" + e.getMessage());
                  }
                });
    if (!isCreate && !editing.isDefault && canTrash) {
      builder.setNeutralButton("移入回收站", (d, w) -> confirmMoveToTrash(editing));
    }
    builder.show();
  }

  private void showTrashDialog() {
    List<BookStore.Book> trashed = new ArrayList<>();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      for (BookStore.Book b : BookStore.list(db, true)) {
        if (b.isDeleted) trashed.add(b);
      }
    }

    if (trashed.isEmpty()) {
      LinearLayout emptyBox = ui.col();
      emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
      ui.pad(emptyBox, 24, 24, 24, 16);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_puzzle.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      emptyBox.addView(lottie, new LinearLayout.LayoutParams(ui.dp(150), ui.dp(150)));
      ui.gap(emptyBox, 10);
      TextView emptyMsg = ui.label("当前没有隐藏或删除的账本", 13, ui.muted, false);
      emptyMsg.setGravity(Gravity.CENTER);
      emptyBox.addView(emptyMsg);
      new MaterialAlertDialogBuilder(this)
          .setTitle("账本回收站")
          .setView(emptyBox)
          .setPositiveButton("知道了", null)
          .show();
      return;
    }

    SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
    String[] items = new String[trashed.size()];
    for (int i = 0; i < trashed.size(); i++) {
      BookStore.Book b = trashed.get(i);
      String timeStr = b.deletedAt > 0 ? fmt.format(new Date(b.deletedAt)) : "未知时间";
      items[i] = b.name + " · " + BookStore.templateLabel(b.templateType) + "\n删除于 " + timeStr;
    }

    new MaterialAlertDialogBuilder(this)
        .setTitle("账本回收站")
        .setItems(
            items,
            (d, index) -> {
              BookStore.Book chosen = trashed.get(index);
              new MaterialAlertDialogBuilder(this)
                  .setTitle(chosen.name)
                  .setMessage(items[index])
                  .setPositiveButton(
                      "恢复",
                      (d2, w) -> {
                        try (Ledger ledger = new Ledger(this)) {
                          BookStore.restore(ledger.getWritableDatabase(), chosen.id);
                        }
                        Toast.makeText(this, "已恢复「" + chosen.name + "」", Toast.LENGTH_SHORT).show();
                        reload();
                      })
                  .setNeutralButton(
                      "永久删除",
                      (d2, w) ->
                          new MaterialAlertDialogBuilder(this)
                              .setTitle("永久删除")
                              .setMessage("永久删除后无法恢复该账本记录，确定删除吗？")
                              .setNegativeButton("取消", null)
                              .setPositiveButton(
                                  "删除",
                                  (d3, w3) -> {
                                    boolean ok;
                                    try (Ledger ledger = new Ledger(this)) {
                                      ok =
                                          BookStore.deletePermanently(
                                              ledger.getWritableDatabase(), chosen.id);
                                    }
                                    if (ok) {
                                      Toast.makeText(this, "已永久删除", Toast.LENGTH_SHORT).show();
                                      reload();
                                    } else {
                                      ui.notice("无法永久删除该账本。");
                                    }
                                  })
                              .show())
                  .setNegativeButton("取消", null)
                  .show();
            })
        .setNegativeButton("关闭", null)
        .show();
  }

  private static int darkenColor(int color, float factor) {
    int a = Color.alpha(color);
    int r = Math.max(0, Math.round(Color.red(color) * factor));
    int g = Math.max(0, Math.round(Color.green(color) * factor));
    int b = Math.max(0, Math.round(Color.blue(color) * factor));
    return Color.argb(a, r, g, b);
  }

  private static boolean isPresetDefaultName(String name) {
    for (TemplatePreset preset : PRESETS) {
      if (preset.label.equals(name)) return true;
    }
    return false;
  }
}
