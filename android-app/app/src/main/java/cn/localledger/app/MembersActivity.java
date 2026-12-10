package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;

/** Full-screen member & role manager using Material 3 segmented list styling. */
public final class MembersActivity extends Activity {
  public static void start(Context context) {
    context.startActivity(new Intent(context, MembersActivity.class));
  }

  private SettingsUi ui;
  private LinearLayout listContainer;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    setContentView(root);

    LinearLayout bar = ui.toolbar("成员管理", this::finish);
    TextView addBtn = ui.label("+ 新增", 13, onPrimaryContainer(), true);
    addBtn.setBackground(ui.shape(primaryContainer(), 18f));
    ui.pad(addBtn, 14, 7, 14, 7);
    addBtn.setOnClickListener(v -> showMemberDialog(null));
    LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, -2);
    addLp.rightMargin = ui.dp(16);
    bar.addView(addBtn, addLp);
    root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    listContainer = ui.col();
    ui.pad(listContainer, 12, 8, 12, 16);
    scroll.addView(listContainer);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (ui != null) render();
  }

  private void render() {
    listContainer.removeAllViews();

    List<MemberStore.Member> members;
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      members = MemberStore.list(db);
    }

    if (members.isEmpty()) {
      LinearLayout empty = ui.col();
      empty.setGravity(Gravity.CENTER_HORIZONTAL);
      ui.pad(empty, 24, 64, 24, 48);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_dragon.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      empty.addView(lottie, new LinearLayout.LayoutParams(ui.dp(180), ui.dp(180)));
      ui.gap(empty, 12);
      TextView emptyTv = ui.label("暂无成员", 13, ui.muted, false);
      emptyTv.setGravity(Gravity.CENTER);
      empty.addView(emptyTv);
      ui.gap(empty, 14);
      TextView createBtn = ui.label("新增成员", 13, onPrimaryContainer(), true);
      ui.pad(createBtn, 16, 8, 16, 8);
      createBtn.setBackground(ui.shape(primaryContainer(), 18f));
      createBtn.setOnClickListener(v -> showMemberDialog(null));
      empty.addView(createBtn, new LinearLayout.LayoutParams(-2, -2));
      listContainer.addView(empty, new LinearLayout.LayoutParams(-1, -2));
      return;
    }

    for (int i = 0; i < members.size(); i++) {
      MemberStore.Member member = members.get(i);
      int mode = members.size() == 1 ? 3 : (i == 0 ? 0 : (i == members.size() - 1 ? 2 : 1));
      listContainer.addView(buildMemberRow(member, members, i, mode), new LinearLayout.LayoutParams(-1, -2));
      if (i < members.size() - 1) {
        ui.gap(listContainer, 2);
      }
    }
  }

  private View buildMemberRow(
      MemberStore.Member member, List<MemberStore.Member> all, int index, int mode) {
    LinearLayout r = ui.row();
    r.setMinimumHeight(ui.dp(56));
    ui.pad(r, 16, 12, 10, 12);
    r.setBackground(ui.segmentedShape(ui.surface, mode));

    TextView avatar = new TextView(this);
    String initial = member.name.isEmpty() ? "成" : member.name.substring(0, 1);
    avatar.setText(initial);
    avatar.setTextSize(13f);
    avatar.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    avatar.setTextColor(onPrimaryContainer());
    avatar.setGravity(Gravity.CENTER);
    GradientDrawable avatarBg = new GradientDrawable();
    avatarBg.setShape(GradientDrawable.OVAL);
    avatarBg.setColor(primaryContainer());
    avatar.setBackground(avatarBg);
    LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28));
    avLp.rightMargin = ui.dp(14);
    r.addView(avatar, avLp);

    LinearLayout textCol = ui.col();
    TextView nameTv = ui.label(member.name, 16, ui.text, true);
    nameTv.setSingleLine(true);
    nameTv.setEllipsize(TextUtils.TruncateAt.END);
    textCol.addView(nameTv);

    if (member.roleNote != null && !member.roleNote.isEmpty()) {
      TextView roleTv = ui.label(member.roleNote, 12, ui.muted, false);
      ui.pad(roleTv, 0, 2, 0, 0);
      textCol.addView(roleTv);
    }
    r.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));

    TextView up = ui.label("↑", 16, index > 0 ? ui.accent : ui.muted, true);
    ui.pad(up, 10, 6, 8, 6);
    if (index > 0) {
      up.setOnClickListener(v -> swapOrder(all, index, index - 1));
    }
    r.addView(up);

    TextView down = ui.label("↓", 16, index < all.size() - 1 ? ui.accent : ui.muted, true);
    ui.pad(down, 8, 6, 8, 6);
    if (index < all.size() - 1) {
      down.setOnClickListener(v -> swapOrder(all, index, index + 1));
    }
    r.addView(down);

    r.setOnClickListener(v -> showMemberDialog(member));
    return r;
  }

  private void swapOrder(List<MemberStore.Member> all, int from, int to) {
    ArrayList<String> ids = new ArrayList<>();
    for (MemberStore.Member m : all) {
      ids.add(m.id);
    }
    String moved = ids.get(from);
    ids.set(from, ids.get(to));
    ids.set(to, moved);

    try (Ledger ledger = new Ledger(this)) {
      MemberStore.reorder(ledger.getWritableDatabase(), ids);
    }
    render();
  }

  private void showMemberDialog(MemberStore.Member existing) {
    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);

    form.addView(ui.label("成员名称", 13, ui.muted, false));
    EditText nameInput = new EditText(this);
    nameInput.setHint("例如：本人、配偶、父母");
    nameInput.setSingleLine(true);
    if (existing != null) {
      nameInput.setText(existing.name);
      nameInput.setSelection(nameInput.length());
    }
    form.addView(nameInput);

    ui.gap(form, 10);
    form.addView(ui.label("角色说明（选填）", 13, ui.muted, false));
    EditText roleInput = new EditText(this);
    roleInput.setHint("例如：家庭公用、公司报销");
    roleInput.setSingleLine(true);
    if (existing != null) {
      roleInput.setText(existing.roleNote);
    }
    form.addView(roleInput);

    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
        .setTitle(existing == null ? "新增成员" : "编辑成员")
        .setView(form)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String name = nameInput.getText().toString().trim();
          String role = roleInput.getText().toString().trim();
          if (name.isEmpty()) {
            Toast.makeText(this, "请输入成员名称", Toast.LENGTH_SHORT).show();
            return;
          }
          try (Ledger ledger = new Ledger(this)) {
            MemberStore.save(
                ledger.getWritableDatabase(),
                existing == null ? null : existing.id,
                name,
                role);
          } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
          }
          render();
        });

    if (existing != null) {
      builder.setNeutralButton("删除", (d, w) -> confirmDeleteMember(existing));
    }
    builder.show();
  }

  private int primaryContainer() {
    return Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
  }

  private int onPrimaryContainer() {
    return Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
  }

  private void confirmDeleteMember(MemberStore.Member member) {
    new MaterialAlertDialogBuilder(this)
        .setTitle("删除成员")
        .setMessage("确定删除成员“" + member.name + "”？")
        .setNegativeButton("取消", null)
        .setPositiveButton("删除", (d, w) -> {
          try (Ledger ledger = new Ledger(this)) {
            MemberStore.delete(ledger.getWritableDatabase(), member.id);
          }
          render();
        })
        .show();
  }
}
