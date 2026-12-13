package cn.localledger.app

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.app.KeyguardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.max

/** Protects the activity stack after the app has gone to the background. */
class AppLock private constructor(application: Application) : Application.ActivityLifecycleCallbacks {
    private val appContext: Context = application.applicationContext ?: application
    private val trackedActivities = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
    private val pendingUnlockActions = ArrayList<Runnable>()
    private var started = 0
    private var locked = true
    private var prompting = false
    private var promptToken = 0
    private var activeCancellation: CancellationSignal? = null
    private var promptActivityRef: WeakReference<Activity>? = null
    private var cover: Dialog? = null
    private var coveredActivityRef: WeakReference<Activity>? = null

    private fun applySecureFlagToAll(secure: Boolean) {
        for (tracked in ArrayList(trackedActivities)) {
            updateSecureFlag(tracked, secure)
        }
    }

    private fun flushUnlockActions() {
        if (pendingUnlockActions.isEmpty()) return
        val actions = ArrayList(pendingUnlockActions)
        pendingUnlockActions.clear()
        val runAll = Runnable {
            for (action in actions) {
                action.run()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runAll.run()
        } else {
            MAIN.post(runAll)
        }
    }

    private fun cancelActivePrompt() {
        promptToken++
        val signal = activeCancellation
        activeCancellation = null
        promptActivityRef = null
        prompting = false
        if (signal != null) {
            try {
                signal.cancel()
            } catch (_: RuntimeException) {
            }
        }
    }

    private fun dismissCover() {
        val current = cover
        cover = null
        coveredActivityRef = null
        if (current != null) {
            try {
                if (current.isShowing) current.dismiss()
            } catch (_: RuntimeException) {
            }
        }
    }

    private fun interface Failed {
        fun onError(message: String)
    }

    override fun onActivityStarted(activity: Activity) {
        trackedActivities.add(activity)
        started++
    }

    override fun onActivityStopped(activity: Activity) {
        started = max(0, started - 1)
        if (started == 0 && !activity.isChangingConfigurations && isEnabled(activity)) {
            locked = true
            pendingUnlockActions.clear()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResumed(activity: Activity) {
        trackedActivities.add(activity)
        val enabled = isEnabled(activity)
        updateSecureFlag(activity, enabled)
        if (!enabled || !locked) return
        if (activity.isFinishing || activity.isDestroyed) return
        if (!supported(activity)) {
            val target = activity.applicationContext ?: activity
            target.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", false).apply()
            locked = false
            cancelActivePrompt()
            dismissCover()
            applySecureFlagToAll(false)
            LedgerWidgets.refreshAllAsync(target)
            flushUnlockActions()
            MaterialAlertDialogBuilder(activity)
                .setTitle("应用锁已关闭")
                .setMessage("系统锁屏已关闭，无法继续验证。请重新设置系统锁屏后再启用应用锁。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val covered = coveredActivityRef?.get()
        if (cover != null && covered === activity && cover!!.isShowing) {
            return
        }
        cancelActivePrompt()
        dismissCover()

        val ui = SettingsUi.create(activity)
        val root = ui.col()
        root.setBackgroundColor(ui.background)
        root.gravity = Gravity.CENTER
        ui.pad(root, 32, 32, 32, 32)
        SystemBars.apply(root)

        val badge = ImageView(activity)
        badge.setImageResource(R.drawable.setting_ref_ic_shield_lock_outline)
        badge.imageTintList = ColorStateList.valueOf(BudgetUiKit.fabContentColor(ui))
        badge.background = ui.shape(BudgetUiKit.fabContainerColor(ui), 28f)
        ui.pad(badge, 16, 16, 16, 16)
        root.addView(badge, LinearLayout.LayoutParams(ui.dp(60f), ui.dp(60f)))

        ui.gap(root, 18)
        val title = ui.label("应用已锁定", 20, ui.text, true)
        title.gravity = Gravity.CENTER
        root.addView(title)

        ui.gap(root, 8)
        val message = ui.label("请验证身份以查看账本。", 14, ui.muted, false)
        message.gravity = Gravity.CENTER
        root.addView(message)

        ui.gap(root, 24)
        val retry = MaterialButton(activity)
        retry.text = "验证身份"
        retry.backgroundTintList = ColorStateList.valueOf(ui.accent)
        retry.setTextColor(BudgetUiKit.onPrimaryColor(ui))
        retry.cornerRadius = ui.dp(20f)
        root.addView(retry, LinearLayout.LayoutParams(-1, -2))

        ui.gap(root, 10)
        val exit = MaterialButton(activity)
        exit.text = "退出应用"
        BudgetUiKit.styleOutlinedButton(exit, ui, ui.muted, BudgetUiKit.outlineVariantColor(ui))
        exit.cornerRadius = ui.dp(20f)
        root.addView(exit, LinearLayout.LayoutParams(-1, -2))

        val dialog = Dialog(activity, R.style.AppTheme)
        dialog.setContentView(root)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        cover = dialog
        coveredActivityRef = WeakReference(activity)
        dialog.setOnDismissListener { d ->
            if (cover === d) {
                cover = null
                coveredActivityRef = null
            }
        }
        retry.setOnClickListener { unlock(activity, message) }
        exit.setOnClickListener {
            pendingUnlockActions.clear()
            cancelActivePrompt()
            dismissCover()
            activity.finishAffinity()
        }
        dialog.show()
        val window = dialog.window
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            window.setBackgroundDrawable(ColorDrawable(ui.background))
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            window.statusBarColor = ui.background
            window.navigationBarColor = ui.background
            val bars = WindowInsetsControllerCompat(window, window.decorView)
            bars.isAppearanceLightStatusBars = !ui.dark
            bars.isAppearanceLightNavigationBars = !ui.dark
        }
        unlock(activity, message)
    }

    private fun unlock(activity: Activity, message: TextView) {
        if (prompting || activity.isFinishing || activity.isDestroyed) return
        prompting = true
        authenticate(
            activity,
            {
                prompting = false
                locked = false
                activeCancellation = null
                promptActivityRef = null
                val covered = coveredActivityRef?.get()
                if (covered === activity) dismissCover()
                flushUnlockActions()
            },
            Failed { error ->
                prompting = false
                activeCancellation = null
                promptActivityRef = null
                if (!activity.isFinishing && !activity.isDestroyed) {
                    message.text = "验证未完成。$error\n可重新验证或退出应用。"
                }
            }
        )
    }

    override fun onActivityCreated(a: Activity, b: Bundle?) {
        trackedActivities.add(a)
        updateSecureFlag(a, isEnabled(a))
    }

    override fun onActivityPaused(a: Activity) {}

    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}

    override fun onActivityDestroyed(a: Activity) {
        trackedActivities.remove(a)
        val covered = coveredActivityRef?.get()
        if (covered === a) {
            dismissCover()
        }
        val promptAct = promptActivityRef?.get()
        if (promptAct === a) {
            cancelActivePrompt()
        }
    }

    companion object {
        private const val PREFS = "app_lock"
        private val MAIN = Handler(Looper.getMainLooper())
        private var instance: AppLock? = null

        @JvmStatic
        fun install(application: Application?) {
            if (application == null || instance != null) return
            val created = AppLock(application)
            instance = created
            application.registerActivityLifecycleCallbacks(created)
        }

        @JvmStatic
        fun isEnabled(context: Context?): Boolean {
            if (context == null) return false
            val target = context.applicationContext ?: context
            return target.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false)
        }

        @JvmStatic
        fun isLocked(): Boolean {
            val inst = instance ?: return false
            return isEnabled(inst.appContext) && inst.locked
        }

        @JvmStatic
        fun onUnlocked(action: Runnable?) {
            if (action == null) return
            if (!isLocked()) {
                action.run()
                return
            }
            instance?.pendingUnlockActions?.add(action)
        }

        private fun supported(a: Activity?): Boolean {
            if (a == null || Build.VERSION.SDK_INT < 29) return false
            val manager = a.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            return manager != null && manager.isDeviceSecure
        }

        private fun updateSecureFlag(activity: Activity?, secure: Boolean) {
            if (activity == null || activity.isFinishing || activity.isDestroyed) return
            val window = activity.window ?: return
            if (secure) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }

        @JvmStatic
        fun showSettings(activity: Activity) {
            SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_APP_LOCK)
        }

        @JvmStatic
        fun renderPage(activity: Activity, ui: SettingsUi, body: LinearLayout, refresh: Runnable?) {
            val active = isEnabled(activity)
            if (!supported(activity)) {
                body.addView(
                    ui.infoCard(
                        R.drawable.setting_ref_ic_shield_lock_outline,
                        "设备暂不支持应用锁",
                        "此功能需要 Android 10 或更高版本，并需先在系统设置中设置锁屏密码。"
                    )
                )
                return
            }
            body.addView(
                ui.infoCard(
                    R.drawable.setting_ref_ic_shield_lock_outline,
                    if (active) "应用锁已开启" else "应用锁未开启",
                    if (active) {
                        "返回应用时需要通过指纹或系统锁屏验证，并已开启防截屏保护。"
                    } else {
                        "开启后，应用切换到后台再返回时需通过指纹或系统锁屏验证，并启用防截屏保护。"
                    }
                )
            )
            ui.gap(body, 20)
            body.addView(
                ui.primaryButton(if (active) "关闭应用锁" else "开启应用锁") {
                    val inst = instance
                    if (inst != null && inst.prompting) return@primaryButton
                    if (inst != null) inst.prompting = true
                    authenticate(
                        activity,
                        {
                            val nextEnabled = !active
                            val target = activity.applicationContext ?: activity
                            target.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", nextEnabled).apply()
                            updateSecureFlag(activity, nextEnabled)
                            val currentInst = instance
                            if (currentInst != null) {
                                currentInst.prompting = false
                                currentInst.locked = false
                                currentInst.activeCancellation = null
                                currentInst.promptActivityRef = null
                                currentInst.applySecureFlagToAll(nextEnabled)
                                currentInst.flushUnlockActions()
                            }
                            LedgerWidgets.refreshAllAsync(target)
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                Toast.makeText(activity, if (active) "应用锁已关闭" else "应用锁已开启", Toast.LENGTH_SHORT).show()
                                refresh?.run()
                            }
                        },
                        Failed { message ->
                            val currentInst = instance
                            if (currentInst != null) {
                                currentInst.prompting = false
                                currentInst.activeCancellation = null
                                currentInst.promptActivityRef = null
                            }
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                MaterialAlertDialogBuilder(activity)
                                    .setMessage("验证未完成，设置没有更改。$message")
                                    .setPositiveButton("知道了", null)
                                    .show()
                            }
                        }
                    )
                },
                LinearLayout.LayoutParams(-1, -2)
            )
        }

        private fun authenticate(a: Activity, success: Runnable, failed: Failed) {
            if (Build.VERSION.SDK_INT < 29 || !supported(a)) {
                failed.onError("请检查系统锁屏设置。")
                return
            }
            authenticateApi29(a, success, failed)
        }

        @RequiresApi(29)
        @Suppress("DEPRECATION")
        private fun authenticateApi29(a: Activity, success: Runnable, failed: Failed) {
            val token: Int
            val signal = CancellationSignal()
            val inst = instance
            if (inst != null) {
                token = ++inst.promptToken
                inst.activeCancellation = signal
                inst.promptActivityRef = WeakReference(a)
            } else {
                token = 0
            }
            try {
                val prompt = BiometricPrompt.Builder(a)
                    .setTitle("验证身份")
                    .setSubtitle("使用指纹或系统锁屏验证")
                    .setDeviceCredentialAllowed(true)
                    .build()
                prompt.authenticate(signal, a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val currentInst = instance
                        if (currentInst != null && token != currentInst.promptToken) return
                        success.run()
                    }

                    override fun onAuthenticationError(code: Int, error: CharSequence?) {
                        val currentInst = instance
                        if (currentInst != null && token != currentInst.promptToken) return
                        failed.onError(if (error == null) "" else "\n$error")
                    }
                })
            } catch (error: Exception) {
                val currentInst = instance
                if (currentInst != null && token != currentInst.promptToken) return
                failed.onError("验证界面无法打开：${error.message}")
            }
        }
    }
}
