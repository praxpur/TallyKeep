package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** Recurring definitions, explicit execution and opt-in automatic catch-up. */
public final class RecurringActivity extends Activity {
  private SettingsUi ui;
  private LinearLayout body;
  private ExtendedFloatingActionButton fab;
  private String detailId;
  private boolean endedTab;
  private int background, surface, surfaceContainer, ink, muted, accent;
  private int primaryContainer, onPrimaryContainer, amountGreen, amountRed;
  private static final DateTimeFormatter DATE_TIME =
      DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.CHINA)
          .withResolverStyle(ResolverStyle.STRICT);
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.CHINA)
          .withResolverStyle(ResolverStyle.STRICT);

  private int dp(int value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  private LinearLayout column() {
    LinearLayout view = new LinearLayout(this);
    view.setOrientation(LinearLayout.VERTICAL);
    return view;
  }

  private TextView text(String value, int size, int color) {
    TextView view = new TextView(this);
    view.setText(value);
    view.setTextSize(size);
    view.setTextColor(color);
    return view;
  }

  private int withAlpha(int color, int alpha) {
    return (color & 0x00FFFFFF) | (alpha << 24);
  }

  @Override
  protected void onCreate(Bundle state) {
    AppearanceSettings.apply(this);
    super.onCreate(state);
    if (state != null) {
      detailId = state.getString("recurringDetail");
      endedTab = state.getBoolean("recurringEnded");
    }
    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    render();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    state.putString("recurringDetail", detailId);
    state.putBoolean("recurringEnded", endedTab);
    super.onSaveInstanceState(state);
  }

  @Override
  public void onBackPressed() {
    if (detailId != null) {
      detailId = null;
      showList();
    } else {
      super.onBackPressed();
    }
  }

  private void render() {
    if (detailId == null) showList();
    else showDetail(detailId);
  }

  private void screen(String title, boolean showFab) {
    ui = SettingsUi.create(this);
    background = ui.background;
    surface = ui.surface;
    surfaceContainer = Color.parseColor(ui.dark ? "#1D2024" : "#ECEEF4");
    ink = ui.text;
    muted = ui.muted;
    accent = ui.accent;
    primaryContainer = Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
    onPrimaryContainer = Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
    amountGreen = Color.parseColor(ui.dark ? "#5DD4B1" : "#0D7A5F");
    amountRed = Color.parseColor(ui.dark ? "#FFB4AB" : "#BA1A1A");

    LinearLayout root = ui.applyWindow();
    setContentView(root);
    root.addView(ui.toolbar(title, this::onBackPressed));

    FrameLayout stage = new FrameLayout(this);
    root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

    ScrollView scroll = new ScrollView(this);
    scroll.setClipToPadding(false);
    body = column();
    body.setPadding(dp(12), dp(8), dp(12), dp(showFab ? 88 : 24));
    scroll.addView(body);
    stage.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

    if (showFab) {
      fab = new ExtendedFloatingActionButton(this);
      fab.setText("创建任务");
      fab.setIconResource(R.drawable.reference_ic_action_add);
      fab.setIconTint(ColorStateList.valueOf(onPrimaryContainer));
      fab.setTextColor(onPrimaryContainer);
      fab.setBackgroundTintList(ColorStateList.valueOf(primaryContainer));
      fab.setRippleColor(ColorStateList.valueOf(withAlpha(accent, 30)));
      fab.setOnClickListener(v -> createForm());
      FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(-2, -2);
      fabLp.gravity = Gravity.BOTTOM | Gravity.END;
      fabLp.setMargins(dp(16), dp(16), dp(16), dp(16));
      stage.addView(fab, fabLp);
    } else {
      fab = null;
    }
  }

  private void segmentedCard(String title, String subtitle, int mode, int bottomGapDp, Runnable click) {
    LinearLayout box = column();
    box.setPadding(dp(16), dp(14), dp(16), dp(14));
    box.setBackground(ui.segmentedShape(surface, mode));
    LinearLayout row = ui.row();
    LinearLayout col = column();
    col.addView(ui.label(title, 15, ink, true));
    if (subtitle != null && !subtitle.isEmpty()) {
      TextView note = ui.label(subtitle, 12, muted, false);
      note.setPadding(0, dp(4), 0, 0);
      col.addView(note);
    }
    row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
    if (click != null) {
      row.addView(ui.label("›", 22, muted, false));
      box.setClickable(true);
      box.setFocusable(true);
      box.setOnClickListener(v -> click.run());
    }
    box.addView(row);
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
    params.bottomMargin = dp(bottomGapDp);
    body.addView(box, params);
  }

  private void error(Exception error) {
    Toast.makeText(
            this,
            error.getMessage() == null ? "操作未完成，请重试" : error.getMessage(),
            Toast.LENGTH_LONG)
        .show();
  }

  private String date(long millis, String zone) {
    return DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.of(zone)));
  }

  private String direction(RecurringStore.Task task) {
    return "income".equals(task.direction) ? "收入" : "支出";
  }

  private String state(RecurringStore.Task task) {
    return task.ended
        ? "已结束"
        : task.paused ? "已暂停" : task.automatic ? "自动执行" : "手动执行";
  }

  private String dueDescription(RecurringStore.Task task) {
    if (task.ended) return "任务已结束";
    try {
      return "下一期 " + date(RecurringStore.due(task), task.zone);
    } catch (Exception e) {
      return "下一期日期无法计算，请核对任务";
    }
  }

  private void taskCard(
      RecurringStore.Task task,
      List<RecurringStore.Task> visibleTasks,
      java.util.Map<String, CategoryStore.Category> categoryMap,
      int index,
      int mode) {
    LinearLayout box = column();
    box.setPadding(dp(16), dp(14), dp(16), dp(14));
    box.setBackground(ui.segmentedShape(surface, mode));

    boolean incoming = "income".equals(task.direction);
    int amtColor = incoming ? amountGreen : amountRed;

    LinearLayout topRow = ui.row();
    ImageView icon = new ImageView(this);
    icon.setImageResource(CategoryStore.iconResource(categoryMap, task.category, incoming));
    int iconTint = incoming
        ? Color.parseColor(ui.dark ? "#4DDAC8" : "#006A60")
        : Color.parseColor(ui.dark ? "#F2B8B5" : "#B3261E");
    int iconBg = incoming
        ? Color.parseColor(ui.dark ? "#005049" : "#D6EEEB")
        : Color.parseColor(ui.dark ? "#8C1D18" : "#F9DEDC");
    icon.setImageTintList(ColorStateList.valueOf(iconTint));
    icon.setBackground(ui.shape(iconBg, 14f));
    ui.pad(icon, 5, 5, 5, 5);
    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(28), dp(28));
    iconLp.rightMargin = dp(12);
    topRow.addView(icon, iconLp);

    LinearLayout info = column();
    LinearLayout titleLine = ui.row();
    TextView nameTv = ui.label(task.name, 15, ink, true);
    nameTv.setSingleLine(true);
    nameTv.setEllipsize(TextUtils.TruncateAt.END);
    titleLine.addView(nameTv, new LinearLayout.LayoutParams(-2, -2));

    TextView stateBadge = ui.label(state(task), 10, task.paused || task.ended ? muted : onPrimaryContainer, true);
    stateBadge.setBackground(ui.shape(task.paused || task.ended ? surfaceContainer : primaryContainer, 8f));
    ui.pad(stateBadge, 6, 2, 6, 2);
    LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(-2, -2);
    sbLp.leftMargin = dp(6);
    titleLine.addView(stateBadge, sbLp);

    titleLine.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
    TextView amtTv = ui.label((incoming ? "+" : "−") + "¥" + task.amount, 15, amtColor, true);
    amtTv.setSingleLine(true);
    titleLine.addView(amtTv);
    info.addView(titleLine);

    String subtitle =
        direction(task)
            + " · "
            + RecurringStore.frequency(task)
            + (task.ended ? "" : " · " + dueDescription(task))
            + (task.lastError.isEmpty() ? "" : "\n上次未完成：" + task.lastError);
    TextView note = ui.label(subtitle, 12, muted, false);
    note.setPadding(0, dp(4), 0, 0);
    info.addView(note);

    topRow.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
    topRow.setClickable(true);
    topRow.setFocusable(true);
    topRow.setOnClickListener(v -> showDetail(task.id));
    box.addView(topRow);

    if (visibleTasks.size() > 1) {
      LinearLayout orderRow = new LinearLayout(this);
      orderRow.setOrientation(LinearLayout.HORIZONTAL);
      orderRow.setPadding(dp(40), dp(8), 0, 0);
      if (index > 0) {
        TextView up = ui.label("上移", 12, accent, true);
        up.setPadding(0, dp(2), dp(16), dp(2));
        up.setOnClickListener(
            v -> {
              if (RecurringEnhancements.moveTaskOrder(this, visibleTasks, task.id, -1)) {
                showList();
              }
            });
        orderRow.addView(up);
      }
      if (index < visibleTasks.size() - 1) {
        TextView down = ui.label("下移", 12, accent, true);
        down.setPadding(0, dp(2), dp(16), dp(2));
        down.setOnClickListener(
            v -> {
              if (RecurringEnhancements.moveTaskOrder(this, visibleTasks, task.id, 1)) {
                showList();
              }
            });
        orderRow.addView(down);
      }
      if (orderRow.getChildCount() > 0) box.addView(orderRow);
    }

    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
    params.bottomMargin = dp(index + 1 < visibleTasks.size() ? 2 : 12);
    body.addView(box, params);
  }

  private void confirmMoveToTrash(RecurringStore.Task task) {
    new MaterialAlertDialogBuilder(this)
        .setTitle("移入回收站？")
        .setMessage("「" + task.name + "」将移入任务回收站并暂停后续执行，可随时在回收站中恢复。")
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "移入回收站",
            (dialog, which) -> {
              try {
                RecurringEnhancements.moveToTrash(this, task.id);
                Toast.makeText(this, "已移入回收站", Toast.LENGTH_SHORT).show();
                detailId = null;
                showList();
              } catch (Exception e) {
                error(e);
              }
            })
        .show();
  }

  private void showList() {
    detailId = null;
    screen("周期记账", true);

    // 32dp height filter chips (13sp)
    LinearLayout chips = ui.row();
    String[] names = {"进行中", "已结束"};
    for (int i = 0; i < 2; i++) {
      final boolean ended = i == 1;
      boolean active = endedTab == ended;
      TextView chip = ui.label(names[i], 13, active ? onPrimaryContainer : muted, active);
      chip.setGravity(Gravity.CENTER);
      chip.setBackground(ui.shape(active ? primaryContainer : surfaceContainer, 16f));
      ui.pad(chip, 16, 0, 16, 0);
      chip.setOnClickListener(
          v -> {
            if (endedTab != ended) {
              endedTab = ended;
              showList();
            }
          });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(32), 1);
      if (i == 0) lp.rightMargin = dp(8);
      chips.addView(chip, lp);
    }
    LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(-1, -2);
    chipsLp.bottomMargin = dp(12);
    body.addView(chips, chipsLp);

    List<RecurringStore.Task> visibleTasks = new ArrayList<>();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      RecurringStore.ensure(db);
      RecurringEnhancements.ensure(db);
      List<RecurringStore.Task> sorted =
          RecurringEnhancements.sortTasks(this, RecurringStore.list(db));
      for (RecurringStore.Task task : sorted) {
        if (task.ended == endedTab) visibleTasks.add(task);
      }
      java.util.Map<String, CategoryStore.Category> categoryMap = CategoryStore.byId(db);
      int count = visibleTasks.size();
      for (int i = 0; i < count; i++) {
        int mode = count == 1 ? 3 : (i == 0 ? 0 : (i == count - 1 ? 2 : 1));
        taskCard(visibleTasks.get(i), visibleTasks, categoryMap, i, mode);
      }
    } catch (Exception e) {
      error(e);
      segmentedCard("读取任务未完成", "请返回后重试", 3, 12, null);
    }

    if (visibleTasks.isEmpty()) {
      LinearLayout empty = column();
      empty.setGravity(Gravity.CENTER_HORIZONTAL);
      ui.pad(empty, 24, 28, 24, 28);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_puzzle.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      empty.addView(lottie, new LinearLayout.LayoutParams(dp(180), dp(180)));
      ui.gap(empty, 12);
      TextView emptyTitle = ui.label(endedTab ? "暂无已结束任务" : "暂无进行中任务", 14, muted, false);
      emptyTitle.setGravity(Gravity.CENTER);
      empty.addView(emptyTitle);
      ui.gap(empty, 4);
      TextView emptySub = ui.label("点击右下角「创建任务」添加周期记账", 12, muted, false);
      emptySub.setGravity(Gravity.CENTER);
      empty.addView(emptySub);
      body.addView(empty);
    }

    body.addView(ui.sectionTitle("周期工具"));
    segmentedCard(
        "信用卡分期",
        "消费分期、账单分期与未入账占额。",
        0,
        2,
        () -> CreditInstallmentsActivity.openChooser(this));
    segmentedCard(
        "任务回收站",
        "查看、恢复或彻底删除已移入回收站的周期任务。",
        1,
        2,
        () -> RecurringEnhancements.showTrashDialog(this, this::showList));
    segmentedCard(
        "执行说明",
        "自动执行仅在你开启后生效；应用启动或后台检查时补记已到期明细，系统限制可能延迟检查。提前执行将立即生成下一期明细，使用当前时间，不会再重复生成同一期。",
        2,
        12,
        null);
  }

  private void showDetail(String id) {
    detailId = id;
    screen("周期任务详情", false);
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      RecurringEnhancements.ensure(db);
      RecurringStore.Task task = RecurringStore.read(db, id);
      segmentedCard(
          task.name + "  ¥" + task.amount,
          direction(task)
              + " · "
              + RecurringStore.frequency(task)
              + "\n"
              + state(task)
              + " · 时区 "
              + task.zone,
          3,
          10,
          null);
      segmentedCard(
          "执行计划",
          "首次 "
              + date(task.anchor, task.zone)
              + "\n"
              + dueDescription(task)
              + "\n已处理期数 "
              + task.nextIndex
              + (task.maxCount > 0 ? " / " + task.maxCount : "")
              + (task.endAt > 0 ? "\n截止 " + date(task.endAt, task.zone) : ""),
          0,
          2,
          null);
      segmentedCard(
          "账单资料",
          "分类 "
              + categoryName(db, task.category)
              + "\n账户 "
              + accountName(db, task.account)
              + (task.remarks.isEmpty() ? "" : "\n备注 " + task.remarks),
          2,
          10,
          null);
      if (!task.lastError.isEmpty()) segmentedCard("上次执行未完成", task.lastError, 3, 10, null);
      if (!task.ended) {
        body.addView(ui.sectionTitle("任务操作"));
        segmentedCard("编辑后续账单", "修改名称、金额和备注，从尚未执行的下一期起生效。", 0, 2, () -> editForm(task));
        segmentedCard(
            task.paused ? "恢复任务" : "暂停任务",
            task.paused ? "恢复后仍按原计划继续；自动任务会补记已到期明细。" : "暂停期间不生成明细。",
            1,
            2,
            () -> changeFlags(task, !task.paused, task.automatic, false));
        segmentedCard(
            task.automatic ? "关闭自动执行" : "开启自动执行",
            task.automatic ? "保留任务，后续由你手动执行。" : "确认后允许自动生成已到期账单，并更新所选账户余额。",
            1,
            2,
            () -> changeFlags(task, task.paused, !task.automatic, false));
        if (!task.paused) {
          segmentedCard("执行下一期", "到期时按计划时间入账；尚未到期时可选择提前执行。", 1, 2, () -> execute(task));
        }
        segmentedCard("终止任务", "停止后续执行，保留已生成的账单和执行记录。", 1, 2, () -> changeFlags(task, task.paused, false, true));
        segmentedCard("移入回收站", "暂不使用的周期任务可移入回收站，随时可恢复或彻底删除。", 2, 10, () -> confirmMoveToTrash(task));
      } else {
        segmentedCard("移入回收站", "暂不使用的周期任务可移入回收站，随时可恢复或彻底删除。", 3, 10, () -> confirmMoveToTrash(task));
      }
      List<String> history = RecurringStore.history(db, id);
      StringBuilder records = new StringBuilder();
      for (String line : history) {
        if (records.length() > 0) records.append('\n');
        records.append(line);
      }
      segmentedCard("执行记录", records.length() == 0 ? "尚无执行记录" : records.toString(), 3, 0, null);
    } catch (Exception e) {
      error(e);
      segmentedCard("任务读取未完成", "任务可能已变化，请返回列表后重试。", 3, 0, null);
    }
  }
  private String categoryName(SQLiteDatabase db,String id){return CategoryStore.displayName(CategoryStore.byId(db),id);}
  private String accountName(SQLiteDatabase db,String id){if(id==null||id.isEmpty())return "不关联账户";try(Cursor c=db.rawQuery("SELECT name FROM asset_accounts WHERE id=?",new String[]{id})){return c.moveToFirst()?c.getString(0):"原账户不存在或已回收";}}
  private void editForm(RecurringStore.Task task){
    LinearLayout form=form();EditText name=field(form,"名称",task.name,false),amount=field(form,"后续每期金额（人民币）",task.amount,true),remarks=field(form,"备注（选填）",task.remarks,false);TextView note=text("仅修改尚未执行的后续账单。频率、首期日期、类别和账户保持不变，已经生成的账单不会修改。",12,muted);note.setPadding(0,dp(12),0,dp(8));form.addView(note);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("编辑后续账单").setView(scroll(form)).setNegativeButton("取消",null).setPositiveButton("下一步",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{String nextName=name.getText().toString().trim(),nextAmount=amount.getText().toString().trim(),nextRemarks=remarks.getText().toString().trim();if(nextName.isEmpty()){name.setError("请输入名称");return;}try{java.math.BigDecimal money=new java.math.BigDecimal(nextAmount);if(money.signum()<=0||money.scale()>2||money.precision()>18||money.compareTo(new java.math.BigDecimal("9999999999999999.99"))>0)throw new IllegalArgumentException("金额须大于零且最多两位小数");nextAmount=money.toPlainString();}catch(Exception e){amount.setError("请输入大于零且最多两位小数的有效金额");return;}final String savedAmount=nextAmount;new MaterialAlertDialogBuilder(this).setTitle("确认修改后续账单？").setMessage(task.name+" → "+nextName+"\n每期 ¥"+task.amount+" → ¥"+savedAmount+"\n"+(task.account.isEmpty()?"后续生成账单时不关联账户。":"后续生成账单时，所选账户将按新金额更新余额。")+"\n已经生成的账单和历史记录保持不变。").setNegativeButton("取消",null).setPositiveButton("确认修改",(confirm,which)->{try{RecurringStore.edit(this,task,nextName,savedAmount,nextRemarks);}catch(Exception e){error(e);return;}dialog.dismiss();showDetail(task.id);}).show();}));dialog.show();
  }
  private void changeFlags(RecurringStore.Task task,boolean paused,boolean automatic,boolean ended){String title=ended?"终止任务？":paused!=task.paused?(paused?"暂停任务？":"恢复任务？"):(automatic?"开启自动执行？":"关闭自动执行？");String message=ended?"后续不再生成，已生成的账单和执行记录会保留。":automatic&&!paused?"将按原计划补记已到期明细；每期都会生成正式账单"+(task.account.isEmpty()?"。":"并更新所选账户余额。")+"\n请先核对金额、起始日期和账户。":"任务状态将按选择更新，已有账单不变。";new MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message).setNegativeButton("取消",null).setPositiveButton("确认",(dialog,which)->{try{RecurringStore.setFlags(this,task,paused,automatic,ended);}catch(Exception e){error(e);return;}showDetail(task.id);}).show();}
  private void execute(RecurringStore.Task task){final long due;try{due=RecurringStore.due(task);}catch(Exception e){error(e);return;}boolean early=due>System.currentTimeMillis();new MaterialAlertDialogBuilder(this).setTitle(early?"提前执行下一期？":"生成下一期账单？").setMessage("第 "+(task.nextIndex+1)+" 期 · "+direction(task)+" ¥"+task.amount+"\n计划 "+date(due,task.zone)+"\n"+(early?"立即按当前时间生成，并将这一期标记已执行。":"按计划日期和时间生成这一期明细。")+(task.account.isEmpty()?"":"\n所选账户余额也会更新。")).setNegativeButton("取消",null).setPositiveButton(early?"提前执行":"确认生成",(dialog,which)->{try{RecurringStore.execute(this,task,early);}catch(Exception e){error(e);return;}showDetail(task.id);}).show();}
  private LinearLayout form(){LinearLayout form=column();form.setPadding(dp(20),0,dp(20),0);return form;}
  private EditText field(LinearLayout form,String hint,String value,boolean number){EditText input=new EditText(this);input.setSingleLine(true);input.setHint(hint);input.setText(value);if(number)input.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);form.addView(input);return input;}
  private Spinner choices(LinearLayout form,String title,List<String> labels){TextView label=text(title,13,muted);label.setPadding(0,dp(10),0,dp(2));form.addView(label);Spinner spinner=new Spinner(this);spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));form.addView(spinner);return spinner;}
  private ScrollView scroll(LinearLayout form){ScrollView scroll=new ScrollView(this);scroll.addView(form);return scroll;}
  private void createForm(){
    LinearLayout form=form();EditText name=field(form,"名称","",false),amount=field(form,"金额（人民币）","",true);Spinner direction=choices(form,"收支类型",java.util.Arrays.asList("支出","收入")),unit=choices(form,"周期",java.util.Arrays.asList("每天","每周","每月","每季度","每年"));EditText interval=field(form,"间隔数量","1",true);interval.setInputType(InputType.TYPE_CLASS_NUMBER);ZoneId zone=ZoneId.systemDefault();final LocalDateTime[] chosen={LocalDateTime.now(zone).withSecond(0).withNano(0)};TextView start=text("首次 "+DATE_TIME.format(chosen[0])+"  ›",14,accent);start.setPadding(0,dp(12),0,dp(12));form.addView(start);start.setOnClickListener(v->new DatePickerDialog(this,(picker,y,m,d)->{chosen[0]=LocalDateTime.of(LocalDate.of(y,m+1,d),chosen[0].toLocalTime());start.setText("首次 "+DATE_TIME.format(chosen[0])+"  ›");new TimePickerDialog(this,(clock,h,minute)->{chosen[0]=chosen[0].withHour(h).withMinute(minute);start.setText("首次 "+DATE_TIME.format(chosen[0])+"  ›");},chosen[0].getHour(),chosen[0].getMinute(),true).show();},chosen[0].getYear(),chosen[0].getMonthValue()-1,chosen[0].getDayOfMonth()).show());
    ArrayList<String> categoryIds=new ArrayList<>(),categoryNames=new ArrayList<>(),categoryKinds=new ArrayList<>(),accountIds=new ArrayList<>(),accountNames=new ArrayList<>();categoryIds.add("other");categoryNames.add("其他");categoryKinds.add("all");accountIds.add("");accountNames.add("不关联账户");try(Ledger ledger=new Ledger(this)){SQLiteDatabase db=ledger.getWritableDatabase();AccountProfiles.ensure(db);for(CategoryStore.Category cat:CategoryStore.list(db,"all")){if(!categoryIds.contains(cat.id)){categoryIds.add(cat.id);categoryNames.add(cat.name);categoryKinds.add(cat.direction);}}try(Cursor c=db.rawQuery("SELECT a.id,a.name FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id WHERE p.account_type='normal' AND p.currency='CNY' ORDER BY a.sort_order,a.rowid",null)){while(c.moveToNext()){accountIds.add(c.getString(0));accountNames.add(c.getString(1));}}}catch(Exception e){error(e);return;}
    ArrayList<String> visibleIds=new ArrayList<>(),visibleNames=new ArrayList<>();Spinner category=choices(form,"分类",java.util.Collections.singletonList("其他")),account=choices(form,"普通人民币账户",accountNames);Runnable refresh=()->{String expected=direction.getSelectedItemPosition()==1?"income":"expenses";visibleIds.clear();visibleNames.clear();for(int i=0;i<categoryIds.size();i++){String kind=categoryKinds.get(i);if(kind.isEmpty()||kind.equals("all")||kind.equals(expected)){visibleIds.add(categoryIds.get(i));visibleNames.add(categoryNames.get(i));}}category.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,visibleNames));};direction.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(android.widget.AdapterView<?> parent,View view,int position,long id){refresh.run();}public void onNothingSelected(android.widget.AdapterView<?> parent){}});refresh.run();
    EditText remarks=field(form,"备注（选填）","",false),maxCount=field(form,"最多期数（0 表示不限）","0",true),end=field(form,"截止日期（可空，yyyy-MM-dd，含当天）","",false);maxCount.setInputType(InputType.TYPE_CLASS_NUMBER);TextView explanation=text("默认手动执行。保存后可在任务详情中开启自动执行。任务固定使用时区 "+zone.getId()+"；未关联账户时只生成账单。",12,muted);explanation.setPadding(0,dp(12),0,dp(8));form.addView(explanation);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("创建周期任务").setView(scroll(form)).setNegativeButton("取消",null).setPositiveButton("保存",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{String created;try{if(zone.getRules().getValidOffsets(chosen[0]).size()!=1)throw new IllegalArgumentException("所选时刻处于夏令时切换，请选择明确存在且唯一的时间");int every=Integer.parseInt(interval.getText().toString().trim()),count=Integer.parseInt(maxCount.getText().toString().trim());String endText=end.getText().toString().trim();long cutoff=endText.isEmpty()?0:LocalDate.parse(endText,DATE).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()-1;String[] units={"day","week","month","quarter","year"};created=RecurringStore.create(this,name.getText().toString(),amount.getText().toString(),direction.getSelectedItemPosition()==1?"income":"expenses",visibleIds.get(category.getSelectedItemPosition()),accountIds.get(account.getSelectedItemPosition()),remarks.getText().toString(),units[unit.getSelectedItemPosition()],every,chosen[0].atZone(zone).toInstant().toEpochMilli(),zone.getId(),count,cutoff);}catch(Exception e){error(e);return;}dialog.dismiss();showDetail(created);}));dialog.show();
  }
}
