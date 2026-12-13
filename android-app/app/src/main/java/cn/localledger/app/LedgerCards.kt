package cn.localledger.app

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.card.MaterialCardView
import kotlin.math.roundToInt

/** Reusable Material 3 bookkeeping cards; callers own all calculations and actions. */
object LedgerCards {
    private fun dp(c: Context, value: Int): Int =
        (value * c.resources.displayMetrics.density).roundToInt()

    private fun text(c: Context, value: String?, sp: Int, color: Int, bold: Boolean): TextView {
        val v = TextView(c)
        v.text = value
        v.textSize = sp.toFloat()
        v.setTextColor(color)
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        return v
    }

    private fun column(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    private fun row(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    private fun card(c: Context, color: Int, radius: Int): MaterialCardView {
        val view = MaterialCardView(c)
        view.setCardBackgroundColor(color)
        view.cardElevation = 0f
        view.strokeWidth = 0
        view.radius = dp(c, radius).toFloat()
        return view
    }

    private fun padding(c: Context, view: View, left: Int, top: Int, right: Int, bottom: Int) {
        view.setPadding(dp(c, left), dp(c, top), dp(c, right), dp(c, bottom))
    }

    private fun gap(c: Context, l: LinearLayout, height: Int) {
        l.addView(View(c), LinearLayout.LayoutParams(1, dp(c, height)))
    }

    private fun shape(c: Context, color: Int, radius: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(c, radius).toFloat()
        return d
    }

    /** Monthly figures must already include any desired duplicate/refund policy. */
    @JvmStatic
    fun monthSummary(
        c: Context,
        background: Int,
        @Suppress("UNUSED_PARAMETER") foreground: Int,
        balance: String,
        income: String,
        expense: String,
        @Suppress("UNUSED_PARAMETER") note: String?
    ): View {
        val result = card(c, background, 24)
        result.layoutParams = LinearLayout.LayoutParams(-1, dp(c, 135))
        val frame = FrameLayout(c)
        result.addView(frame, FrameLayout.LayoutParams(-1, -1))
        val image = ImageView(c)
        image.setImageResource(R.drawable.reference_home0)
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        frame.addView(image, FrameLayout.LayoutParams(-1, -1))
        val dark =
            (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val mask = View(c)
        mask.setBackgroundColor(if (dark) 0x55000000 else 0x26000000)
        frame.addView(mask, FrameLayout.LayoutParams(-1, -1))
        val titleColor = if (dark) 0xccffffff.toInt() else 0xe5ffffff.toInt()
        val valueColor = if (dark) 0xe5ffffff.toInt() else Color.WHITE
        val content = column(c)
        padding(c, content, 16, 12, 16, 12)
        frame.addView(content, FrameLayout.LayoutParams(-1, -1))
        val balanceArea = column(c)
        balanceArea.gravity = Gravity.BOTTOM
        content.addView(balanceArea, LinearLayout.LayoutParams(-1, 0, 1f))
        balanceArea.addView(text(c, "本月结余", 12, titleColor, false))
        val value = balance.replace("¥", "")
        val point = value.lastIndexOf('.')
        val whole = if (point < 0) value else value.substring(0, point)
        val fraction = if (point < 0) "" else value.substring(point)
        val amountLine = row(c)
        amountLine.gravity = Gravity.BOTTOM
        val integer = text(c, whole, 26, valueColor, true)
        integer.isSingleLine = true
        integer.ellipsize = TextUtils.TruncateAt.END
        amountLine.addView(integer)
        val decimals = text(c, fraction, 14, valueColor, false)
        amountLine.addView(decimals)
        balanceArea.addView(amountLine)
        gap(c, content, 16)
        val metrics = row(c)
        val it = text(c, "本月收入", 12, titleColor, false)
        metrics.addView(it)
        val iv = text(c, income.replace("¥", ""), 14, valueColor, true)
        val ip = LinearLayout.LayoutParams(-2, -2)
        ip.leftMargin = dp(c, 8)
        metrics.addView(iv, ip)
        val et = text(c, "本月支出", 12, titleColor, false)
        val ep = LinearLayout.LayoutParams(-2, -2)
        ep.leftMargin = dp(c, 20)
        metrics.addView(et, ep)
        val ev = text(c, expense.replace("¥", ""), 14, valueColor, true)
        val vp = LinearLayout.LayoutParams(-2, -2)
        vp.leftMargin = dp(c, 8)
        metrics.addView(ev, vp)
        content.addView(metrics)
        return result
    }

    /** A daily header, with values supplied by the caller rather than recomputed from a partial page. */
    @JvmStatic
    fun daySummary(
        c: Context,
        background: Int,
        @Suppress("UNUSED_PARAMETER") foreground: Int,
        muted: Int,
        @Suppress("UNUSED_PARAMETER") accentSoft: Int,
        @Suppress("UNUSED_PARAMETER") accent: Int,
        date: String?,
        income: String,
        expense: String,
        hasBills: Boolean
    ): View {
        val result = card(c, background, 16)
        val content = row(c)
        content.minimumHeight = dp(c, 60)
        padding(c, content, 16, 8, 16, 8)
        result.addView(content)
        val dark =
            (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val icon = ImageView(c)
        icon.setImageResource(if (hasBills) R.drawable.reference_ic_today else R.drawable.reference_ic_today_empty)
        icon.imageTintList = ColorStateList.valueOf(if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt())
        icon.background = shape(c, if (dark) 0xff42474e.toInt() else 0xffdfe2eb.toInt(), 28)
        padding(c, icon, 5, 5, 5, 5)
        content.addView(icon, LinearLayout.LayoutParams(dp(c, 28), dp(c, 28)))
        val title = text(c, date, 14, if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt(), false)
        padding(c, title, 12, 0, 4, 0)
        title.isSingleLine = true
        title.ellipsize = TextUtils.TruncateAt.END
        content.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val incomeLabel = text(c, "收", 12, muted, false)
        content.addView(incomeLabel)
        val incomeValue = text(c, income.replace("¥", ""), 14, if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt(), false)
        val ip = LinearLayout.LayoutParams(-2, -2)
        ip.leftMargin = dp(c, 4)
        content.addView(incomeValue, ip)
        val expenseLabel = text(c, "支", 12, muted, false)
        val ep = LinearLayout.LayoutParams(-2, -2)
        ep.leftMargin = dp(c, 8)
        content.addView(expenseLabel, ep)
        val expenseValue = text(c, expense.replace("¥", ""), 14, if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt(), false)
        val vp = LinearLayout.LayoutParams(-2, -2)
        vp.leftMargin = dp(c, 4)
        content.addView(expenseValue, vp)
        return result
    }

    /** Home shows a compact group of recent bills, matching the original list hierarchy. */
    @JvmStatic
    fun homeBillRow(
        c: Context,
        background: Int,
        foreground: Int,
        muted: Int,
        categoryId: String?,
        categoryName: String?,
        title: String?,
        time: String?,
        account: String?,
        amount: String,
        first: Boolean,
        open: Runnable?
    ): View {
        val result = card(c, background, 4)
        val top = dp(c, if (first) 16 else 4).toFloat()
        val bottom = dp(c, 4).toFloat()
        result.shapeAppearanceModel = result.shapeAppearanceModel.toBuilder()
            .setTopLeftCornerSize(top)
            .setTopRightCornerSize(top)
            .setBottomLeftCornerSize(bottom)
            .setBottomRightCornerSize(bottom)
            .build()
        result.isClickable = true
        result.isFocusable = true
        val content = row(c)
        content.minimumHeight = dp(c, 60)
        padding(c, content, 0, 12, 16, 12)
        result.addView(content)
        val dark =
            (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val incoming = amount.startsWith("+")
        val transfer = amount.startsWith("↔")
        val iconArea = FrameLayout(c)
        content.addView(iconArea, LinearLayout.LayoutParams(dp(c, 56), dp(c, 36)))
        val icon = ImageView(c)
        icon.setImageResource(ReferenceCategoryIcon.resource(categoryId, categoryName, incoming))
        icon.imageTintList = ColorStateList.valueOf(
            when {
                transfer -> if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
                incoming -> if (dark) 0xff4ddac8.toInt() else 0xff006a60.toInt()
                else -> if (dark) 0xfff2b8b5.toInt() else 0xffb3261e.toInt()
            }
        )
        icon.background = shape(
            c,
            when {
                transfer -> if (dark) 0xff42474e.toInt() else 0xffdfe2eb.toInt()
                incoming -> if (dark) 0xff005049.toInt() else 0xffd6eeeb.toInt()
                else -> if (dark) 0xff8c1d18.toInt() else 0xfff9dedc.toInt()
            },
            28
        )
        padding(c, icon, 5, 5, 5, 5)
        val iconParams = FrameLayout.LayoutParams(dp(c, 28), dp(c, 28), Gravity.CENTER_VERTICAL)
        iconParams.leftMargin = dp(c, 16)
        iconArea.addView(icon, iconParams)
        val info = column(c)
        content.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        val firstLine = row(c)
        val name = text(c, title, 14, foreground, false)
        name.isSingleLine = true
        name.ellipsize = TextUtils.TruncateAt.END
        firstLine.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        val amountColor = when {
            transfer -> foreground
            incoming -> if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
            else -> if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt()
        }
        val number = text(c, amount, 14, amountColor, true)
        number.isSingleLine = true
        firstLine.addView(number)
        info.addView(firstLine)
        val second = row(c)
        val secondParams = LinearLayout.LayoutParams(-1, -2)
        secondParams.topMargin = dp(c, 4)
        info.addView(second, secondParams)
        val date = text(c, time, 12, muted, false)
        date.isSingleLine = true
        date.ellipsize = TextUtils.TruncateAt.END
        second.addView(date, LinearLayout.LayoutParams(0, -2, 1f))
        if (!account.isNullOrEmpty()) {
            val accountText = text(c, account, 10, muted, false)
            accountText.isSingleLine = true
            accountText.ellipsize = TextUtils.TruncateAt.END
            accountText.maxWidth = dp(c, 110)
            val ap = LinearLayout.LayoutParams(-2, -2)
            ap.leftMargin = dp(c, 8)
            second.addView(accountText, ap)
        }
        result.contentDescription = "$title，$time，$account，$amount"
        if (open != null) result.setOnClickListener { open.run() }
        return result
    }

    /** One record; content descriptions and action belong to the actual underlying item. */
    @JvmStatic
    fun billRow(
        c: Context,
        background: Int,
        foreground: Int,
        muted: Int,
        @Suppress("UNUSED_PARAMETER") badgeBackground: Int,
        @Suppress("UNUSED_PARAMETER") accent: Int,
        categoryId: String?,
        categoryName: String?,
        title: String?,
        description: String?,
        amount: String,
        open: Runnable?
    ): View {
        val result = card(c, background, 16)
        result.isClickable = true
        result.isFocusable = true
        val content = row(c)
        content.minimumHeight = dp(c, 60)
        padding(c, content, 0, 12, 16, 12)
        result.addView(content)
        val dark =
            (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val incoming = amount.startsWith("+")
        val transfer = amount.startsWith("↔")
        val iconArea = FrameLayout(c)
        content.addView(iconArea, LinearLayout.LayoutParams(dp(c, 56), dp(c, 36)))
        val icon = ImageView(c)
        icon.setImageResource(ReferenceCategoryIcon.resource(categoryId, categoryName, incoming))
        icon.imageTintList = ColorStateList.valueOf(
            when {
                transfer -> if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
                incoming -> if (dark) 0xff4ddac8.toInt() else 0xff006a60.toInt()
                else -> if (dark) 0xfff2b8b5.toInt() else 0xffb3261e.toInt()
            }
        )
        icon.background = shape(
            c,
            when {
                transfer -> if (dark) 0xff42474e.toInt() else 0xffdfe2eb.toInt()
                incoming -> if (dark) 0xff005049.toInt() else 0xffd6eeeb.toInt()
                else -> if (dark) 0xff8c1d18.toInt() else 0xfff9dedc.toInt()
            },
            28
        )
        padding(c, icon, 5, 5, 5, 5)
        val iconParams = FrameLayout.LayoutParams(dp(c, 28), dp(c, 28), Gravity.CENTER_VERTICAL)
        iconParams.leftMargin = dp(c, 16)
        iconArea.addView(icon, iconParams)
        val info = column(c)
        content.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        val first = row(c)
        val name = text(c, title, 14, foreground, false)
        name.isSingleLine = true
        name.ellipsize = TextUtils.TruncateAt.END
        first.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        val amountColor = when {
            transfer -> foreground
            incoming -> if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
            else -> if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt()
        }
        val number = text(c, amount, 14, amountColor, false)
        number.isSingleLine = true
        first.addView(number)
        info.addView(first)
        val sub = text(c, description, 12, muted, false)
        sub.isSingleLine = true
        sub.ellipsize = TextUtils.TruncateAt.END
        val subParams = LinearLayout.LayoutParams(-1, -2)
        subParams.topMargin = dp(c, 4)
        info.addView(sub, subParams)
        result.contentDescription = "$title，$description，$amount"
        if (open != null) result.setOnClickListener { open.run() }
        return result
    }
}
