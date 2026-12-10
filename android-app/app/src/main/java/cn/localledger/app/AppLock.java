package cn.localledger.app;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.RequiresApi;
import androidx.core.view.WindowInsetsControllerCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** Protects the activity stack after the app has gone to the background. */
public final class AppLock implements Application.ActivityLifecycleCallbacks {
  private static final String PREFS = "app_lock";
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static AppLock instance;

  private final Context appContext;
  private final Set<Activity> trackedActivities = Collections.newSetFromMap(new WeakHashMap<>());
  private final List<Runnable> pendingUnlockActions = new ArrayList<>();
  private int started;
  private boolean locked = true;
  private boolean prompting;
  private int promptToken;
  private CancellationSignal activeCancellation;
  private WeakReference<Activity> promptActivityRef;
  private Dialog cover;
  private WeakReference<Activity> coveredActivityRef;

  private AppLock(Application application) {
    Context base = application.getApplicationContext();
    this.appContext = base != null ? base : application;
  }

  static void install(Application application) {
    if (application == null || instance != null) return;
    instance = new AppLock(application);
    application.registerActivityLifecycleCallbacks(instance);
  }

  public static boolean isEnabled(Context context) {
    if (context == null) return false;
    Context app = context.getApplicationContext();
    Context target = app != null ? app : context;
    return target.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false);
  }

  public static boolean isLocked() {
    return instance != null && isEnabled(instance.appContext) && instance.locked;
  }

  public static void onUnlocked(Runnable action) {
    if (action == null) return;
    if (!isLocked()) {
      action.run();
      return;
    }
    instance.pendingUnlockActions.add(action);
  }

  private static boolean supported(Activity a) {
    if (a == null || Build.VERSION.SDK_INT < 29) return false;
    KeyguardManager manager = (KeyguardManager) a.getSystemService(Context.KEYGUARD_SERVICE);
    return manager != null && manager.isDeviceSecure();
  }

  private static void updateSecureFlag(Activity activity, boolean secure) {
    if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
    Window window = activity.getWindow();
    if (window == null) return;
    if (secure) {
      window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    } else {
      window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
  }

  private void applySecureFlagToAll(boolean secure) {
    for (Activity tracked : new ArrayList<>(trackedActivities)) {
      updateSecureFlag(tracked, secure);
    }
  }

  private void flushUnlockActions() {
    if (pendingUnlockActions.isEmpty()) return;
    List<Runnable> actions = new ArrayList<>(pendingUnlockActions);
    pendingUnlockActions.clear();
    Runnable runAll = () -> {
      for (Runnable action : actions) {
        if (action != null) action.run();
      }
    };
    if (Looper.myLooper() == Looper.getMainLooper()) {
      runAll.run();
    } else {
      MAIN.post(runAll);
    }
  }

  private void cancelActivePrompt() {
    promptToken++;
    CancellationSignal signal = activeCancellation;
    activeCancellation = null;
    promptActivityRef = null;
    prompting = false;
    if (signal != null) {
      try {
        signal.cancel();
      } catch (RuntimeException ignored) {
      }
    }
  }

  private void dismissCover() {
    Dialog current = cover;
    cover = null;
    coveredActivityRef = null;
    if (current != null) {
      try {
        if (current.isShowing()) current.dismiss();
      } catch (RuntimeException ignored) {
      }
    }
  }

  static void showSettings(Activity activity) {
    SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_APP_LOCK);
  }

  static void renderPage(Activity activity, SettingsUi ui, LinearLayout body, Runnable refresh) {
    boolean active = isEnabled(activity);
    if (!supported(activity)) {
      body.addView(ui.infoCard(
          R.drawable.setting_ref_ic_shield_lock_outline,
          "设备暂不支持应用锁",
          "此功能需要 Android 10 或更高版本，并需先在系统设置中设置锁屏密码。"));
      return;
    }
    body.addView(ui.infoCard(
        R.drawable.setting_ref_ic_shield_lock_outline,
        active ? "应用锁已开启" : "应用锁未开启",
        active
            ? "返回应用时需要通过指纹或系统锁屏验证，并已开启防截屏保护。"
            : "开启后，应用切换到后台再返回时需通过指纹或系统锁屏验证，并启用防截屏保护。"));
    ui.gap(body, 20);
    body.addView(ui.primaryButton(active ? "关闭应用锁" : "开启应用锁", () -> {
      if (instance != null && instance.prompting) return;
      if (instance != null) instance.prompting = true;
      authenticate(activity, () -> {
        boolean nextEnabled = !active;
        Context app = activity.getApplicationContext();
        Context target = app != null ? app : activity;
        target.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", nextEnabled).apply();
        updateSecureFlag(activity, nextEnabled);
        if (instance != null) {
          instance.prompting = false;
          instance.locked = false;
          instance.activeCancellation = null;
          instance.promptActivityRef = null;
          instance.applySecureFlagToAll(nextEnabled);
          instance.flushUnlockActions();
        }
        LedgerWidgets.refreshAllAsync(target);
        if (!activity.isFinishing() && !activity.isDestroyed()) {
          Toast.makeText(activity, active ? "应用锁已关闭" : "应用锁已开启", Toast.LENGTH_SHORT).show();
          if (refresh != null) refresh.run();
        }
      }, message -> {
        if (instance != null) {
          instance.prompting = false;
          instance.activeCancellation = null;
          instance.promptActivityRef = null;
        }
        if (!activity.isFinishing() && !activity.isDestroyed()) {
          new MaterialAlertDialogBuilder(activity).setMessage("验证未完成，设置没有更改。" + message)
              .setPositiveButton("知道了", null).show();
        }
      });
    }), new LinearLayout.LayoutParams(-1, -2));
  }

  private interface Failed { void onError(String message); }

  private static void authenticate(Activity a, Runnable success, Failed failed) {
    if (Build.VERSION.SDK_INT < 29 || !supported(a)) {
      failed.onError("请检查系统锁屏设置。");
      return;
    }
    authenticateApi29(a, success, failed);
  }

  @RequiresApi(29)
  @SuppressWarnings("deprecation")
  private static void authenticateApi29(Activity a, Runnable success, Failed failed) {
    final int token;
    final CancellationSignal signal = new CancellationSignal();
    if (instance != null) {
      token = ++instance.promptToken;
      instance.activeCancellation = signal;
      instance.promptActivityRef = new WeakReference<>(a);
    } else {
      token = 0;
    }
    try {
      BiometricPrompt prompt = new BiometricPrompt.Builder(a).setTitle("验证身份")
          .setSubtitle("使用指纹或系统锁屏验证")
          .setDeviceCredentialAllowed(true).build();
      prompt.authenticate(signal, a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
          if (instance != null && token != instance.promptToken) return;
          success.run();
        }
        @Override public void onAuthenticationError(int code, CharSequence error) {
          if (instance != null && token != instance.promptToken) return;
          failed.onError(error == null ? "" : "\n" + error);
        }
      });
    } catch (Exception error) {
      if (instance != null && token != instance.promptToken) return;
      failed.onError("验证界面无法打开：" + error.getMessage());
    }
  }

  @Override public void onActivityStarted(Activity activity) {
    trackedActivities.add(activity);
    started++;
  }

  @Override public void onActivityStopped(Activity activity) {
    started = Math.max(0, started - 1);
    if (started == 0 && isEnabled(activity)) {
      locked = true;
      pendingUnlockActions.clear();
    }
  }

  @Override public void onActivityResumed(Activity activity) {
    trackedActivities.add(activity);
    boolean enabled = isEnabled(activity);
    updateSecureFlag(activity, enabled);
    if (!enabled || !locked) return;
    if (activity.isFinishing() || activity.isDestroyed()) return;
    if (!supported(activity)) {
      Context app = activity.getApplicationContext();
      Context target = app != null ? app : activity;
      target.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", false).apply();
      locked = false;
      cancelActivePrompt();
      dismissCover();
      applySecureFlagToAll(false);
      LedgerWidgets.refreshAllAsync(target);
      flushUnlockActions();
      new MaterialAlertDialogBuilder(activity).setTitle("应用锁已关闭")
          .setMessage("系统锁屏已关闭，无法继续验证。请重新设置系统锁屏后再启用应用锁。")
          .setPositiveButton("知道了", null).show();
      return;
    }
    Activity covered = coveredActivityRef != null ? coveredActivityRef.get() : null;
    if (cover != null && covered == activity && cover.isShowing()) {
      return;
    }
    cancelActivePrompt();
    dismissCover();

    SettingsUi ui = SettingsUi.create(activity);
    LinearLayout root = ui.col();
    root.setBackgroundColor(ui.background);
    root.setGravity(Gravity.CENTER);
    ui.pad(root, 32, 32, 32, 32);
    SystemBars.apply(root);

    ImageView badge = new ImageView(activity);
    badge.setImageResource(R.drawable.setting_ref_ic_shield_lock_outline);
    badge.setImageTintList(ColorStateList.valueOf(BudgetUiKit.fabContentColor(ui)));
    badge.setBackground(ui.shape(BudgetUiKit.fabContainerColor(ui), 28));
    ui.pad(badge, 16, 16, 16, 16);
    root.addView(badge, new LinearLayout.LayoutParams(ui.dp(60), ui.dp(60)));

    ui.gap(root, 18);
    TextView title = ui.label("应用已锁定", 20, ui.text, true);
    title.setGravity(Gravity.CENTER);
    root.addView(title);

    ui.gap(root, 8);
    TextView message = ui.label("请验证身份以查看账本。", 14, ui.muted, false);
    message.setGravity(Gravity.CENTER);
    root.addView(message);

    ui.gap(root, 24);
    MaterialButton retry = new MaterialButton(activity);
    retry.setText("验证身份");
    retry.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    retry.setTextColor(BudgetUiKit.onPrimaryColor(ui));
    retry.setCornerRadius(ui.dp(20));
    root.addView(retry, new LinearLayout.LayoutParams(-1, -2));

    ui.gap(root, 10);
    MaterialButton exit = new MaterialButton(activity);
    exit.setText("退出应用");
    BudgetUiKit.styleOutlinedButton(exit, ui, ui.muted, BudgetUiKit.outlineVariantColor(ui));
    exit.setCornerRadius(ui.dp(20));
    root.addView(exit, new LinearLayout.LayoutParams(-1, -2));

    Dialog dialog = new Dialog(activity, R.style.AppTheme);
    dialog.setContentView(root);
    dialog.setCancelable(false);
    dialog.setCanceledOnTouchOutside(false);
    cover = dialog;
    coveredActivityRef = new WeakReference<>(activity);
    dialog.setOnDismissListener(d -> {
      if (cover == d) {
        cover = null;
        coveredActivityRef = null;
      }
    });
    retry.setOnClickListener(v -> unlock(activity, message));
    exit.setOnClickListener(v -> {
      pendingUnlockActions.clear();
      cancelActivePrompt();
      dismissCover();
      activity.finishAffinity();
    });
    dialog.show();
    Window window = dialog.getWindow();
    if (window != null) {
      window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
      window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(ui.background));
      window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
      window.setStatusBarColor(ui.background);
      window.setNavigationBarColor(ui.background);
      WindowInsetsControllerCompat bars = new WindowInsetsControllerCompat(window, window.getDecorView());
      bars.setAppearanceLightStatusBars(!ui.dark);
      bars.setAppearanceLightNavigationBars(!ui.dark);
    }
    unlock(activity, message);
  }

  private void unlock(Activity activity, TextView message) {
    if (prompting || activity.isFinishing() || activity.isDestroyed()) return;
    prompting = true;
    authenticate(activity, () -> {
      prompting = false;
      locked = false;
      activeCancellation = null;
      promptActivityRef = null;
      Activity covered = coveredActivityRef != null ? coveredActivityRef.get() : null;
      if (covered == activity) dismissCover();
      flushUnlockActions();
    }, error -> {
      prompting = false;
      activeCancellation = null;
      promptActivityRef = null;
      if (!activity.isFinishing() && !activity.isDestroyed()) {
        message.setText("验证未完成。" + error + "\n可重新验证或退出应用。");
      }
    });
  }

  @Override public void onActivityCreated(Activity a, Bundle b) {
    trackedActivities.add(a);
    updateSecureFlag(a, isEnabled(a));
  }

  @Override public void onActivityPaused(Activity a) {}
  @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}

  @Override public void onActivityDestroyed(Activity a) {
    trackedActivities.remove(a);
    Activity covered = coveredActivityRef != null ? coveredActivityRef.get() : null;
    if (covered == a) {
      dismissCover();
    }
    Activity promptAct = promptActivityRef != null ? promptActivityRef.get() : null;
    if (promptAct == a) {
      cancelActivePrompt();
    }
  }
}
