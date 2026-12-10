package cn.localledger.app;

import android.app.Activity;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Local monthly calendar. Raw transaction amounts are shown with no implicit refund adjustments. */
public final class LedgerCalendar {
    private LedgerCalendar() {}

    public interface BillFilter { boolean matches(JSONObject bill); }
    public interface DaySelected { void onDaySelected(Calendar day); }
    public interface MonthChanged { void onMonthChanged(Calendar month); }

    private static int dp(Activity activity, int n) {
        return Math.round(n * activity.getResources().getDisplayMetrics().density);
    }

    /** Color the daily summary amounts without changing its caller-supplied totals. */
    public static void colorDailyAmounts(View view, boolean dark) {
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            String value = text.getText().toString();
            int income = value.indexOf("收 ");
            int expense = value.indexOf("支 ");
            if (income >= 0 && expense > income) {
                SpannableString colored = new SpannableString(value);
                int green = dark ? 0xff5dd4b1 : 0xff0d7a5f;
                int red = dark ? 0xffffb4ab : 0xffba1a1a;
                colored.setSpan(new ForegroundColorSpan(green), income, expense,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                colored.setSpan(new ForegroundColorSpan(red), expense, value.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setText(colored);
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) colorDailyAmounts(group.getChildAt(i), dark);
        }
    }

    public static View create(Activity activity, Calendar initialMonth, BillFilter filter,
                              DaySelected onDaySelected, MonthChanged monthChanged,
                              int textColor, int mutedColor, int accentColor,
                              int surfaceColor, boolean dark) {
        return create(activity, initialMonth, filter, onDaySelected, monthChanged,
                textColor, mutedColor, accentColor, surfaceColor, dark, new int[]{0});
    }

    public static View create(Activity activity, Calendar initialMonth, BillFilter filter,
                              DaySelected onDaySelected, MonthChanged monthChanged,
                              int textColor, int mutedColor, int accentColor,
                              int surfaceColor, boolean dark, int[] heatState) {
        Calendar month = (Calendar) initialMonth.clone();
        month.set(Calendar.DAY_OF_MONTH, 1);
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        int horizontal = dp(activity, 12);
        container.setPadding(horizontal, 0, horizontal, dp(activity, 8));
        final int[] heatMode = heatState != null && heatState.length > 0 ? heatState : new int[]{0};
        Runnable render = new Runnable() {
            @Override public void run() {
                container.removeAllViews();
                Calendar start = (Calendar) month.clone();
                start.set(Calendar.DAY_OF_MONTH, 1);
                start.set(Calendar.HOUR_OF_DAY, 0);
                start.set(Calendar.MINUTE, 0);
                start.set(Calendar.SECOND, 0);
                start.set(Calendar.MILLISECOND, 0);
                Calendar end = (Calendar) start.clone();
                end.add(Calendar.MONTH, 1);
                int count = start.getActualMaximum(Calendar.DAY_OF_MONTH);
                BigDecimal[] income = new BigDecimal[count];
                BigDecimal[] expense = new BigDecimal[count];
                java.util.Arrays.fill(income, BigDecimal.ZERO);
                java.util.Arrays.fill(expense, BigDecimal.ZERO);
                CurrencyStore.getBaseCurrency(activity);
                String activeBookId = BookStore.getActiveBookId(activity);
                try (Ledger ledger = new Ledger(activity)) {
                  SQLiteDatabase db = ledger.getReadableDatabase();
                  boolean hasCurrencies = hasTable(db, "currencies");
                  try (Cursor cursor = db.rawQuery(
                      "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",
                      new String[]{String.valueOf(start.getTimeInMillis()), String.valueOf(end.getTimeInMillis())})) {
                    while (cursor.moveToNext()) {
                        try {
                            JSONObject bill = new JSONObject(cursor.getString(0));
                            if (!BookStore.billMatchesBook(bill, activeBookId)) continue;
                            if (filter != null && !filter.matches(bill)) continue;
                            Calendar day = Calendar.getInstance();
                            day.setTimeInMillis(bill.getLong("transactionTime"));
                            int index = day.get(Calendar.DAY_OF_MONTH) - 1;
                            if (index < 0 || index >= count) continue;
                            BigDecimal inc = BillAccounting.income(bill);
                            BigDecimal exp = BillAccounting.expense(bill);
                            String billCurrency = bill.optString("currency", "").trim();
                            if (hasCurrencies) {
                              if (inc.signum() != 0) inc = CurrencyStore.convertToBase(db, inc, billCurrency);
                              if (exp.signum() != 0) exp = CurrencyStore.convertToBase(db, exp, billCurrency);
                            }
                            income[index] = income[index].add(inc);
                            expense[index] = expense[index].add(exp);
                        } catch (Exception ignored) {
                            // Malformed records are not added to a total.
                        }
                    }
                  }
                }
                LinearLayout nav = new LinearLayout(activity);
                nav.setGravity(Gravity.CENTER_VERTICAL);
                TextView previous = navButton(activity, "‹", accentColor);
                previous.setContentDescription("上个月");
                previous.setOnClickListener(v -> { month.add(Calendar.MONTH, -1); monthChanged.onMonthChanged((Calendar) month.clone()); run(); });
                nav.addView(previous, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
                TextView heading = new TextView(activity);
                heading.setText(new SimpleDateFormat("yyyy年 M月", Locale.CHINA).format(start.getTime()));
                heading.setTextColor(textColor);
                heading.setTextSize(17);
                heading.setGravity(Gravity.CENTER);
                nav.addView(heading, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
                TextView next = navButton(activity, "›", accentColor);
                next.setContentDescription("下个月");
                next.setOnClickListener(v -> { month.add(Calendar.MONTH, 1); monthChanged.onMonthChanged((Calendar) month.clone()); run(); });
                nav.addView(next, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
                container.addView(nav);
                TextView note = new TextView(activity);
                note.setText("按当前筛选统计；"+BillAccounting.POLICY_NOTE);
                note.setTextSize(11);
                note.setTextColor(mutedColor);
                note.setGravity(Gravity.CENTER);
                note.setPadding(0, dp(activity, 3), 0, dp(activity, 8));
                container.addView(note);
                LinearLayout modes = new LinearLayout(activity);
                modes.setGravity(Gravity.CENTER);
                String[] modeNames = {"普通", "支出", "收入", "结余"};
                for (int mode = 0; mode < modeNames.length; mode++) {
                    final int selectedMode = mode;
                    TextView option = new TextView(activity);
                    option.setText(modeNames[mode]);
                    option.setTextSize(12);
                    option.setTextColor(mode == heatMode[0] ? accentColor : mutedColor);
                    option.setGravity(Gravity.CENTER);
                    option.setContentDescription(modeNames[mode] + "热力显示");
                    option.setOnClickListener(v -> { heatMode[0] = selectedMode; run(); });
                    modes.addView(option, new LinearLayout.LayoutParams(0, dp(activity, 38), 1));
                }
                container.addView(modes);
                BigDecimal peak = BigDecimal.ZERO;
                for (int i = 0; i < count; i++) {
                    BigDecimal value = heatMode[0] == 1 ? expense[i]
                            : heatMode[0] == 2 ? income[i] : income[i].subtract(expense[i]).abs();
                    if (value.abs().compareTo(peak) > 0) peak = value.abs();
                }
                final BigDecimal maxHeat = peak;
                TableLayout table = new TableLayout(activity);
                table.setStretchAllColumns(true);
                String[] weekdays = {"一", "二", "三", "四", "五", "六", "日"};
                TableRow header = new TableRow(activity);
                for (String weekday : weekdays) {
                    TextView label = new TextView(activity);
                    label.setText(weekday);
                    label.setTextColor(mutedColor);
                    label.setTextSize(12);
                    label.setGravity(Gravity.CENTER);
                    header.addView(label, new TableRow.LayoutParams(0, dp(activity, 32), 1));
                }
                table.addView(header);
                int prefix = (start.get(Calendar.DAY_OF_WEEK) + 5) % 7;
                int cells = prefix + count;
                int green = dark ? 0xff5dd4b1 : 0xff0d7a5f;
                int red = dark ? 0xffffb4ab : 0xffba1a1a;
                for (int rowIndex = 0; rowIndex < (cells + 6) / 7; rowIndex++) {
                    TableRow row = new TableRow(activity);
                    for (int column = 0; column < 7; column++) {
                        int dayNumber = rowIndex * 7 + column - prefix + 1;
                        LinearLayout cell = new LinearLayout(activity);
                        cell.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
                        cell.setOrientation(LinearLayout.VERTICAL);
                        if (dayNumber > 0 && dayNumber <= count) {
                            android.graphics.drawable.GradientDrawable tile = new android.graphics.drawable.GradientDrawable();
                            tile.setColor(surfaceColor);
                            tile.setCornerRadius(dp(activity, 12));
                            cell.setBackground(tile);
                            cell.setPadding(dp(activity, 1), dp(activity, 2), dp(activity, 1), dp(activity, 2));
                            if (heatMode[0] != 0 && maxHeat.signum() > 0) {
                                BigDecimal value = heatMode[0] == 1 ? expense[dayNumber - 1]
                                        : heatMode[0] == 2 ? income[dayNumber - 1]
                                        : income[dayNumber - 1].subtract(expense[dayNumber - 1]);
                                if (value.signum() != 0) {
                                    int tint = heatMode[0] == 1 || (heatMode[0] == 3 && value.signum() < 0) ? red : green;
                                    float intensity = value.abs().divide(maxHeat, 4, RoundingMode.HALF_UP).floatValue();
                                    android.graphics.drawable.GradientDrawable heat = new android.graphics.drawable.GradientDrawable();
                                    heat.setColor(androidx.core.graphics.ColorUtils.blendARGB(surfaceColor, tint, 0.10f + 0.30f * intensity));
                                    heat.setCornerRadius(dp(activity, 10));
                                    cell.setBackground(heat);
                                }
                            }
                            TextView number = new TextView(activity);
                            number.setText(String.valueOf(dayNumber));
                            number.setTextColor(textColor);
                            number.setTextSize(14);
                            number.setGravity(Gravity.CENTER);
                            cell.addView(number, new LinearLayout.LayoutParams(-1, dp(activity, 18)));
                            addAmount(activity, cell, income[dayNumber - 1], green, "+");
                            addAmount(activity, cell, expense[dayNumber - 1], red, "−");
                            cell.setContentDescription(dayNumber + "日，收入" + format(income[dayNumber - 1])
                                    + "元，支出" + format(expense[dayNumber - 1]) + "元，点击查看账单");
                            cell.setOnClickListener(v -> {
                                Calendar selected = (Calendar) start.clone();
                                selected.set(Calendar.DAY_OF_MONTH, dayNumber);
                                onDaySelected.onDaySelected(selected);
                            });
                        }
                        TableRow.LayoutParams cellParams = new TableRow.LayoutParams(0, dp(activity, 56), 1);
                        cellParams.setMargins(dp(activity, 1), dp(activity, 1), dp(activity, 1), dp(activity, 1));
                        row.addView(cell, cellParams);
                    }
                    table.addView(row);
                }
                container.addView(table);
            }
        };
        render.run();
        return container;
    }

    private static boolean hasTable(SQLiteDatabase db, String table) {
        try (Cursor c = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                new String[]{table})) {
            return c.moveToFirst();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static TextView navButton(Activity activity, String label, int color) {
        TextView button = new TextView(activity);
        button.setText(label);
        button.setTextSize(30);
        button.setTextColor(color);
        button.setGravity(Gravity.CENTER);
        return button;
    }

    private static String format(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static void addAmount(Activity activity, LinearLayout cell, BigDecimal amount,
                                  int color, String sign) {
        if (amount.signum() == 0) return;
        TextView value = new TextView(activity);
        value.setText((amount.signum()<0 ? ("−".equals(sign)?"+":"−") : sign) + format(amount.abs()));
        value.setTextColor(color);
        value.setTextSize(9);
        value.setAutoSizeTextTypeUniformWithConfiguration(6, 9, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        value.setSingleLine(true);
        value.setAutoSizeTextTypeUniformWithConfiguration(6, 9, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        value.setGravity(Gravity.CENTER);
        cell.addView(value, new LinearLayout.LayoutParams(-1, dp(activity, 15)));
    }
}
