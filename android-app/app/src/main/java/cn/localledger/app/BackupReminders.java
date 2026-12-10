package cn.localledger.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.TimeUnit;

/** User-enabled, inexact reminders. This class never reads bill data or uploads a backup. */
public final class BackupReminders extends BroadcastReceiver {
  private static final String PREFS = "backup_reminders";
  private static final String CHANNEL = "backup_reminders";
  private static final String ACTION = "cn.localledger.app.BACKUP_REMINDER";
  private static final String TAG = "backup-reminder";
  static final int REQUEST = 4541;
  private static final int[] DAYS = {1, 3, 7, 14, 30};
  private static final long DAY = TimeUnit.DAYS.toMillis(1);

  private static SharedPreferences preferences(Context context) {
    return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  private static int validDays(int value) {
    for (int days : DAYS) if (days == value) return days;
    return 7;
  }

  private static PendingIntent alarm(Context context) {
    Intent intent = new Intent(context, BackupReminders.class).setAction(ACTION);
    return PendingIntent.getBroadcast(context, REQUEST, intent,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private static void cancel(Context context) {
    AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
    if (manager != null) manager.cancel(alarm(context));
    NotificationManager notifications = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    if (notifications != null) notifications.cancel(TAG, REQUEST);
  }

  private static long baseline(SharedPreferences prefs, long now) {
    long value = prefs.getLong("baseline", 0);
    if (value <= 0) value = prefs.getLong("last_success", 0);
    if (value <= 0) value = prefs.getLong("enabled_at", 0);
    if (value <= 0 || value > now) value = now;
    if (prefs.getLong("baseline", 0) != value) {
      // Reschedule after clock changes without erasing the historical successful-backup timestamp.
      prefs.edit().putLong("baseline", value).apply();
    }
    return value;
  }

  /** Call at app startup and after boot, clock changes, or package replacement. */
  public static synchronized void schedule(Context context) {
    try {
      SharedPreferences prefs = preferences(context);
      if (!prefs.getBoolean("enabled", false)) { cancel(context); return; }
      long now = System.currentTimeMillis();
      long interval = validDays(prefs.getInt("days", 7)) * DAY;
      long baseline = baseline(prefs, now);
      long notified = prefs.getLong("last_notified", 0);
      long attempted = prefs.getLong("last_attempt", 0);
      if (notified > now || attempted > now) {
        prefs.edit().putLong("last_notified", 0).putLong("last_attempt", 0).apply();
        notified = 0; attempted = 0;
      }
      long due = Math.max(baseline + interval, notified > 0 ? notified + interval : 0);
      // A denied notification permission must not create a rapid rescheduling loop.
      if (due <= now && attempted > 0) due = Math.max(due, attempted + DAY);
      due = Math.max(due, now + TimeUnit.MINUTES.toMillis(1));
      AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
      if (manager != null) {
        manager.setWindow(AlarmManager.RTC_WAKEUP, due, TimeUnit.HOURS.toMillis(1), alarm(context));
      }
    } catch (RuntimeException ignored) {
      // Reminder scheduling failure does not change the outcome of a successful backup.
    }
  }

  /** Invoke only after the local backup's output stream has finished successfully. */
  public static synchronized void markSuccessful(Context context) {
    try {
      long now = System.currentTimeMillis();
      preferences(context).edit().putLong("last_success", now).putLong("baseline", now)
          .putLong("last_notified", 0).putLong("last_attempt", 0).apply();
      NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
      if (manager != null) manager.cancel(TAG, REQUEST);
      schedule(context);
    } catch (RuntimeException ignored) {
      // Never report an already completed backup as failed because its reminder could not reset.
    }
  }

  static String lastBackupText(Context context) {
    long success = preferences(context).getLong("last_success", 0);
    return success > 0
        ? DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(success))
        : "尚无成功备份记录";
  }

  static String intervalSummary(Context context) {
    SharedPreferences prefs = preferences(context);
    if (!prefs.getBoolean("enabled", false)) return "未开启提醒（按天本地通知）";
    int days = validDays(prefs.getInt("days", 7));
    return "已开启 · 每 " + days + " 天提醒（上次：" + lastBackupText(context) + "）";
  }

  public static void show(Activity activity) {
    show(activity, null);
  }

  public static void show(Activity activity, Runnable onChanged) {
    SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_BACKUP_REMINDERS);
  }

  static void renderPage(Activity activity, SettingsUi ui, LinearLayout body) {
    SharedPreferences prefs = preferences(activity);
    int selected = 0;
    int days = validDays(prefs.getInt("days", 7));
    if (prefs.getBoolean("enabled", false)) {
      for (int i = 0; i < DAYS.length; i++) if (DAYS[i] == days) selected = i + 1;
    }
    final int[] choice = {selected};
    long success = prefs.getLong("last_success", 0);
    String previous = success > 0
        ? DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(success))
        : "尚无成功备份记录";

    body.addView(ui.infoCard(
        R.drawable.setting_ref_ic_bell_outline,
        "上次成功备份：" + previous,
        "达到所选间隔后通过系统通知提醒。系统省电或后台限制可能延迟提醒。此设置不会自动导出或发送数据。\n再次开启时从上次成功备份计算；尚无成功记录则从开启时计算。"));

    body.addView(ui.sectionTitle("提醒周期"));
    String[] labels = {"关闭", "每 1 天", "每 3 天", "每 7 天", "每 14 天", "每 30 天"};
    body.addView(ui.radioGroup(labels, null, selected, choice));

    ui.gap(body, 20);
    body.addView(
        ui.primaryButton(
            "保存",
            () -> {
              try {
                boolean enabled = choice[0] > 0;
                boolean wasEnabled = prefs.getBoolean("enabled", false);
                SharedPreferences.Editor edit = prefs.edit().putBoolean("enabled", enabled);
                if (enabled) edit.putInt("days", DAYS[choice[0] - 1]);
                if (enabled && !wasEnabled) {
                  long now = System.currentTimeMillis();
                  long lastSuccess = prefs.getLong("last_success", 0);
                  edit.putLong("enabled_at", now)
                      .putLong("last_attempt", 0)
                      .putLong("last_notified", 0)
                      .putLong("baseline", lastSuccess > 0 ? Math.min(lastSuccess, now) : now);
                }
                edit.apply();
                schedule(activity);
                if (enabled
                    && Build.VERSION.SDK_INT >= 33
                    && ContextCompat.checkSelfPermission(
                            activity, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                  activity.requestPermissions(
                      new String[] {Manifest.permission.POST_NOTIFICATIONS}, REQUEST);
                  return;
                }
                if (enabled && !NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
                  Toast.makeText(activity, "请在系统设置中允许通知，否则无法收到备份提醒", Toast.LENGTH_LONG).show();
                }
                activity.finish();
              } catch (RuntimeException error) {
                Toast.makeText(activity, "提醒设置未完成，请重试", Toast.LENGTH_LONG).show();
              }
            }),
        new LinearLayout.LayoutParams(-1, -2));
  }

  static void onPermissionResult(Activity activity, int request, int[] results) {
    if (request != REQUEST) return;
    boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
    if (!granted || !NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
      Toast.makeText(activity, "请在系统设置中允许通知，否则无法收到备份提醒", Toast.LENGTH_LONG).show();
    }
  }

  @Override public void onReceive(Context context, Intent intent) {
    if (intent == null) return;
    String action = intent.getAction();
    if (ACTION.equals(action)) {
      synchronized (BackupReminders.class) {
        try {
          SharedPreferences prefs = preferences(context);
          if (!prefs.getBoolean("enabled", false)) { cancel(context); return; }
          long now = System.currentTimeMillis();
          long baseline = baseline(prefs, now);
          long interval = validDays(prefs.getInt("days", 7)) * DAY;
          long notified = prefs.getLong("last_notified", 0);
          if (baseline <= now && now - baseline >= interval
              && (notified <= 0 || (notified <= now && now - notified >= interval))) {
            prefs.edit().putLong("last_attempt", now).apply();
            if (notifyReminder(context)) prefs.edit().putLong("last_notified", now).apply();
          }
        } catch (RuntimeException ignored) {
          // A best-effort notification must not crash the receiving process.
        }
      }
      schedule(context);
    } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)
        || Intent.ACTION_TIME_CHANGED.equals(action)
        || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
        || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
      schedule(context);
    }
  }

  private static boolean notifyReminder(Context context) {
    if (Build.VERSION.SDK_INT >= 33
        && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return false;
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false;
    NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    if (manager == null) return false;
    manager.createNotificationChannel(new NotificationChannel(CHANNEL, "备份提醒", NotificationManager.IMPORTANCE_DEFAULT));
    NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
    if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
    Intent open = new Intent(context, BackupExportActivity.class)
        .putExtra(BackupExportActivity.EXTRA_TAB, BackupExportActivity.TAB_BACKUP)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
    PendingIntent action = PendingIntent.getActivity(context, REQUEST, open,
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    manager.notify(TAG, REQUEST, new NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_menu_save).setContentTitle("该备份账本了")
        .setContentText("点击打开备份与导入导出，选择本地导出备份。")
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(action)
        .setAutoCancel(true).build());
    return true;
  }
}
