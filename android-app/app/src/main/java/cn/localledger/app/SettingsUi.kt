package cn.localledger.app

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.radiobutton.MaterialRadioButton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Shared Material 3 segmented list styling for Settings and Backup/Import-Export screens. */
class SettingsUi private constructor(@JvmField val activity: Activity) {
    @JvmField val dark: Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    @JvmField val background: Int = Color.parseColor(if (dark) "#101418" else "#F8F9FF")
    @JvmField val surface: Int = Color.parseColor(if (dark) "#191C20" else "#F2F3F9")
    @JvmField val text: Int = Color.parseColor(if (dark) "#E1E2E8" else "#191C20")
    @JvmField val muted: Int = Color.parseColor(if (dark) "#C3C7CF" else "#42474E")
    @JvmField val accent: Int = Color.parseColor(if (dark) "#A0CAFD" else "#35618E")
    @JvmField val accentSoft: Int = Color.parseColor(if (dark) "#184974" else "#D6E4F7")

    fun dp(n: Float): Int {
        return (n * activity.resources.displayMetrics.density).roundToInt()
    }

    @Suppress("DEPRECATION")
    fun applyWindow(): LinearLayout {
        val window = activity.window
        if (window != null) {
            window.statusBarColor = background
            window.navigationBarColor = background
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
        val root = col()
        root.setBackgroundColor(background)
        SystemBars.apply(root)
        return root
    }

    fun col(): LinearLayout {
        val l = LinearLayout(activity)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    fun row(): LinearLayout {
        val l = LinearLayout(activity)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    fun pad(v: View, l: Int, t: Int, r: Int, b: Int) {
        v.setPadding(dp(l.toFloat()), dp(t.toFloat()), dp(r.toFloat()), dp(b.toFloat()))
    }

    fun gap(l: LinearLayout, height: Int) {
        l.addView(View(activity), LinearLayout.LayoutParams(1, dp(height.toFloat())))
    }

    fun label(s: String?, size: Int, color: Int, bold: Boolean): TextView {
        val t = TextView(activity)
        t.text = s
        t.textSize = size.toFloat()
        t.setTextColor(color)
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.includeFontPadding = true
        return t
    }

    fun shape(color: Int, radiusDp: Float): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(radiusDp).toFloat()
        return d
    }

    fun shape(color: Int, radiusDp: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(radiusDp.toFloat()).toFloat()
        return d
    }

    /** mode: 0 = top (16/4), 1 = center (4/4), 2 = bottom (4/16), 3 = single (16/16). */
    fun segmentedShape(color: Int, mode: Int): GradientDrawable {
        val big = dp(16f).toFloat()
        val small = dp(4f).toFloat()
        val topR = if (mode == 0 || mode == 3) big else small
        val botR = if (mode == 2 || mode == 3) big else small
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
        return d
    }

    private fun rippleColor(baseColor: Int): Int {
        return Color.argb(if (dark) 48 else 34, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
    }

    fun segmentedRipple(fillColor: Int, mode: Int): Drawable {
        val content = segmentedShape(fillColor, mode)
        val mask = segmentedShape(Color.WHITE, mode)
        return RippleDrawable(ColorStateList.valueOf(rippleColor(accent)), content, mask)
    }

    fun toolbar(title: String?, onBack: Runnable?): LinearLayout {
        val bar = row()
        bar.minimumHeight = dp(56f)
        val back = ImageButton(activity)
        back.setImageResource(R.drawable.setting_ref_ic_action_back)
        back.imageTintList = ColorStateList.valueOf(text)
        back.scaleType = ImageView.ScaleType.CENTER
        back.background = RippleDrawable(ColorStateList.valueOf(rippleColor(text)), null, null)
        back.contentDescription = "返回"
        back.setOnClickListener { onBack?.run() }
        bar.addView(back, LinearLayout.LayoutParams(dp(56f), dp(56f)))
        val heading = label(title, 18, text, false)
        heading.gravity = Gravity.CENTER_VERTICAL
        heading.isSingleLine = true
        heading.ellipsize = TextUtils.TruncateAt.END
        heading.setPadding(dp(4f), 0, dp(16f), 0)
        bar.addView(heading, LinearLayout.LayoutParams(0, dp(56f), 1f))
        return bar
    }

    fun setToolbarTitle(bar: LinearLayout?, title: String?) {
        if (bar != null && bar.childCount > 1 && bar.getChildAt(1) is TextView) {
            (bar.getChildAt(1) as TextView).text = title
        }
    }

    fun sectionTitle(title: String?): TextView {
        val t = label(title, 14, accent, true)
        t.isSingleLine = true
        t.ellipsize = TextUtils.TruncateAt.END
        pad(t, 8, 20, 8, 8)
        return t
    }

    fun segmentedAction(title: String?, detail: String?, mode: Int, click: Runnable?): View {
        return segmentedAction(0, title, detail, mode, click)
    }

    fun segmentedAction(iconRes: Int, title: String?, detail: String?, mode: Int, click: Runnable?): View {
        val r = row()
        r.minimumHeight = dp(56f)
        pad(r, 16, 12, 14, 12)
        r.background = if (click != null) segmentedRipple(surface, mode) else segmentedShape(surface, mode)
        if (iconRes != 0) {
            val icon = ImageView(activity)
            icon.setImageResource(iconRes)
            icon.imageTintList = ColorStateList.valueOf(text)
            val ip = LinearLayout.LayoutParams(dp(24f), dp(24f))
            ip.rightMargin = dp(16f)
            r.addView(icon, ip)
        }
        val c = col()
        c.addView(label(title, 16, text, iconRes == 0))
        if (detail != null && detail.isNotEmpty()) {
            val sub = label(detail, 12, muted, false)
            pad(sub, 0, 2, 0, 0)
            c.addView(sub)
        }
        r.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        val chevron = ImageView(activity)
        chevron.setImageResource(R.drawable.refund_ic_arrow_right_small)
        chevron.imageTintList = ColorStateList.valueOf(muted)
        val clp = LinearLayout.LayoutParams(dp(16f), dp(16f))
        clp.leftMargin = dp(8f)
        r.addView(chevron, clp)
        if (click != null) r.setOnClickListener { click.run() }
        return r
    }

    fun switchRow(
        parent: LinearLayout,
        title: String?,
        subtitle: String?,
        checked: Boolean,
        mode: Int
    ): MaterialSwitch {
        val row = row()
        row.minimumHeight = dp(56f)
        pad(row, 16, 12, 14, 12)
        row.background = segmentedRipple(surface, mode)

        val c = col()
        c.addView(label(title, 15, text, false))
        if (subtitle != null && subtitle.isNotEmpty()) {
            val sub = label(subtitle, 12, muted, false)
            pad(sub, 0, 2, 0, 0)
            c.addView(sub)
        }
        row.addView(c, LinearLayout.LayoutParams(0, -2, 1f))

        val sw = MaterialSwitch(activity)
        BudgetUiKit.styleSwitch(sw, this)
        sw.isChecked = checked
        val slp = LinearLayout.LayoutParams(-2, -2)
        slp.leftMargin = dp(12f)
        row.addView(sw, slp)
        row.setOnClickListener { sw.toggle() }
        parent.addView(row)
        return sw
    }

    fun radioGroup(
        labels: Array<String>,
        subLabels: Array<String?>?,
        initialIndex: Int,
        selectedHolder: IntArray
    ): LinearLayout {
        val group = col()
        val radios = arrayOfNulls<MaterialRadioButton>(labels.size)
        val tint = BudgetUiKit.checkTintList(this)
        val clampedInit = max(0, min(labels.size - 1, initialIndex))
        selectedHolder[0] = clampedInit
        for (i in labels.indices) {
            val mode = when {
                labels.size == 1 -> 3
                i == 0 -> 0
                i == labels.size - 1 -> 2
                else -> 1
            }
            val r = row()
            r.minimumHeight = dp(54f)
            pad(r, 14, 10, 16, 10)
            r.background = segmentedRipple(surface, mode)

            val rb = MaterialRadioButton(activity)
            rb.buttonTintList = tint
            rb.isChecked = i == clampedInit
            rb.isClickable = false
            rb.isFocusable = false
            radios[i] = rb
            r.addView(rb, LinearLayout.LayoutParams(-2, -2))

            val c = col()
            pad(c, 8, 0, 0, 0)
            c.addView(label(labels[i], 15, text, false))
            if (subLabels != null && i < subLabels.size && !subLabels[i].isNullOrEmpty()) {
                val sub = label(subLabels[i], 12, muted, false)
                pad(sub, 0, 2, 0, 0)
                c.addView(sub)
            }
            r.addView(c, LinearLayout.LayoutParams(0, -2, 1f))

            r.setOnClickListener {
                selectedHolder[0] = i
                for (j in radios.indices) {
                    radios[j]?.isChecked = j == i
                }
            }
            group.addView(r)
            if (i < labels.size - 1) gap(group, 2)
        }
        return group
    }

    fun toggleGroup(labels: Array<String>, initialIndex: Int, selectedHolder: IntArray): MaterialButtonToggleGroup {
        val group = MaterialButtonToggleGroup(activity)
        group.isSingleSelection = true
        group.isSelectionRequired = true
        val btnIds = IntArray(labels.size)
        val clampedInit = max(0, min(labels.size - 1, initialIndex))
        selectedHolder[0] = clampedInit
        for (i in labels.indices) {
            btnIds[i] = View.generateViewId()
            val btn = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            btn.id = btnIds[i]
            btn.text = labels[i]
            btn.textSize = 13f
            btn.insetTop = 0
            btn.insetBottom = 0
            btn.minimumWidth = 0
            btn.setPadding(dp(8f), 0, dp(8f), 0)
            btn.minimumHeight = dp(42f)
            BudgetUiKit.styleToggleButton(btn, this)
            group.addView(btn, LinearLayout.LayoutParams(0, dp(42f), 1f))
        }
        group.check(btnIds[clampedInit])
        group.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            for (i in btnIds.indices) {
                if (btnIds[i] == checkedId) {
                    selectedHolder[0] = i
                    break
                }
            }
        }
        return group
    }

    fun primaryButton(title: String?, onClick: Runnable?): MaterialButton {
        val btn = MaterialButton(activity)
        btn.text = title
        btn.textSize = 15f
        btn.isAllCaps = false
        btn.cornerRadius = dp(24f)
        btn.minimumHeight = dp(50f)
        btn.backgroundTintList = ColorStateList.valueOf(accent)
        btn.setTextColor(BudgetUiKit.onPrimaryColor(this))
        btn.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(accent, dark))
        btn.elevation = 0f
        if (onClick != null) btn.setOnClickListener { onClick.run() }
        return btn
    }

    fun outlinedButton(title: String?, onClick: Runnable?): MaterialButton {
        val btn = MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        btn.text = title
        btn.textSize = 14f
        btn.isAllCaps = false
        btn.cornerRadius = dp(24f)
        btn.minimumHeight = dp(46f)
        BudgetUiKit.styleOutlinedButton(btn, this, accent, BudgetUiKit.outlineVariantColor(this))
        if (onClick != null) btn.setOnClickListener { onClick.run() }
        return btn
    }

    fun infoCard(iconRes: Int, title: String?, message: String?): LinearLayout {
        val card = row()
        card.minimumHeight = dp(56f)
        pad(card, 16, 14, 16, 14)
        card.background = segmentedShape(surface, 3)
        if (iconRes != 0) {
            val primaryContainer = if (dark) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()
            val onPrimaryContainer = if (dark) 0xFFD1E4FF.toInt() else 0xFF184974.toInt()
            val badge = ImageView(activity)
            badge.setImageResource(iconRes)
            badge.imageTintList = ColorStateList.valueOf(onPrimaryContainer)
            badge.background = shape(primaryContainer, 18f)
            val bp = dp(8f)
            badge.setPadding(bp, bp, bp, bp)
            val blp = LinearLayout.LayoutParams(dp(36f), dp(36f))
            blp.rightMargin = dp(14f)
            card.addView(badge, blp)
        }
        val c = col()
        if (!title.isNullOrEmpty()) {
            c.addView(label(title, 15, text, true))
            if (!message.isNullOrEmpty()) gap(c, 4)
        }
        if (!message.isNullOrEmpty()) {
            c.addView(label(message, 13, muted, false))
        }
        card.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        return card
    }

    fun notice(s: String?) {
        MaterialAlertDialogBuilder(activity).setMessage(s).setPositiveButton("知道了", null).show()
    }

    companion object {
        @JvmStatic
        fun create(activity: Activity): SettingsUi {
            return SettingsUi(activity)
        }
    }
}
