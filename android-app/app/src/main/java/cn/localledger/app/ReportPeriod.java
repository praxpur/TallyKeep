package cn.localledger.app;

import java.util.Calendar;

/** Six whole local calendar months ending with the selected month. */
final class ReportPeriod {
  private final Calendar first;
  private final Calendar afterLast;
  ReportPeriod(Calendar selected) {
    first = (Calendar) selected.clone();
    first.set(Calendar.DAY_OF_MONTH, 1);
    first.set(Calendar.HOUR_OF_DAY, 0);
    first.set(Calendar.MINUTE, 0);
    first.set(Calendar.SECOND, 0);
    first.set(Calendar.MILLISECOND, 0);
    first.add(Calendar.MONTH, -5);
    afterLast = (Calendar) first.clone();
    afterLast.add(Calendar.MONTH, 6);
  }
  long startMillis() { return first.getTimeInMillis(); }
  long endMillis() { return afterLast.getTimeInMillis(); }
  int index(long time) {
    if (time < startMillis() || time >= endMillis()) return -1;
    Calendar day = (Calendar) first.clone();
    day.setTimeInMillis(time);
    int index = (day.get(Calendar.YEAR) - first.get(Calendar.YEAR)) * 12
        + day.get(Calendar.MONTH) - first.get(Calendar.MONTH);
    return index >= 0 && index < 6 ? index : -1;
  }
  String[] monthLabels() {
    String[] labels = new String[6];
    for (int i = 0; i < labels.length; i++) {
      Calendar month = (Calendar) first.clone();
      month.add(Calendar.MONTH, i);
      labels[i] = (month.get(Calendar.MONTH) + 1) + "月";
    }
    return labels;
  }
}
