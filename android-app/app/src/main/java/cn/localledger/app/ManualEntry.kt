@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.Fragment
import android.app.TimePickerDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.TextViewCompat
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Manual entry, using the same bill format as imported and recognized records. */
object ManualEntry {
    private const val PICKER_FRAGMENT_TAG = "manual_entry_image_picker"
    private const val REQ_PICK_IMAGES = 4107

    private fun dp(a: Activity, n: Int): Int =
        (n * a.resources.displayMetrics.density).roundToInt()

    private fun dpf(a: Activity, n: Float): Float =
        n * a.resources.displayMetrics.density

    private fun text(a: Activity, s: String, size: Int): TextView {
        val t = TextView(a)
        t.text = s
        t.textSize = size.toFloat()
        t.gravity = Gravity.CENTER
        return t
    }

    @JvmStatic
    fun show(a: Activity?, changed: Runnable?) {
        if (a == null || a.isFinishing || a.isDestroyed) return
        Editor(a, changed).show()
    }

    /** 从应收应付页进入：直接落在应收（income）或应付（expenses）并预先勾选该状态。 */
    @JvmStatic
    fun showPre(a: Activity?, changed: Runnable?, payable: Boolean) {
        if (a == null || a.isFinishing || a.isDestroyed) return
        val editor = Editor(a, changed)
        editor.show()
        editor.selectedDirection = if (payable) 0 else 1
        editor.prePending = true
        if (!editor.categoryAvailable(editor.selectedCategory)) {
            editor.selectedCategory = editor.firstAvailableCategory()
        }
        editor.refreshTabs()
        editor.setCategoryTitleText(editor.selectedCategoryName())
        editor.renderCategories()
        editor.refreshCategoryIcon()
    }

    /** Headless fragment attached to host Activity to receive photo picker results without changing Activity subclasses. */
    class ImagePickerFragment : Fragment() {
        internal interface Callback {
            fun onPicked(uris: List<String>)
        }

        private var callback: Callback? = null

        internal fun launch(callback: Callback) {
            this.callback = callback
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            startActivityForResult(intent, REQ_PICK_IMAGES)
        }

        override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
            super.onActivityResult(requestCode, resultCode, data)
            if (requestCode != REQ_PICK_IMAGES) return
            val picked = ArrayList<String>()
            if (resultCode == Activity.RESULT_OK && data != null) {
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        val uri = clip.getItemAt(i).uri
                        if (uri != null) {
                            persistReadPermission(uri)
                            picked.add(uri.toString())
                        }
                    }
                } else if (data.data != null) {
                    val uri = data.data
                    if (uri != null) {
                        persistReadPermission(uri)
                        picked.add(uri.toString())
                    }
                }
            }
            callback?.onPicked(picked)
            val fm = fragmentManager
            if (fm != null) {
                try {
                    fm.beginTransaction().remove(this).commitAllowingStateLoss()
                } catch (_: Exception) {
                }
            }
        }

        private fun persistReadPermission(uri: Uri) {
            val host = activity ?: return
            try {
                host.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
    }

    /** Vector-accurate outline camera icon matching Xiaoxing's ic_camera drawable. */
    private class CameraIconDrawable(private var tintColor: Int) : Drawable() {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = tintColor
        }
        private val bodyPath = Path()
        private val tmpRect = android.graphics.RectF()

        @Suppress("unused")
        fun setTintColor(color: Int) {
            tintColor = color
            stroke.color = color
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val size = min(b.width(), b.height()).toFloat()
            if (size <= 0f) return
            val s = size / 24f
            val ox = b.left + (b.width() - size) / 2f
            val oy = b.top + (b.height() - size) / 2f

            stroke.strokeWidth = 2.0f * s
            bodyPath.reset()
            bodyPath.moveTo(ox + 9.2f * s, oy + 3.2f * s)
            bodyPath.lineTo(ox + 14.8f * s, oy + 3.2f * s)
            bodyPath.lineTo(ox + 16.5f * s, oy + 5.2f * s)
            bodyPath.lineTo(ox + 19.8f * s, oy + 5.2f * s)
            bodyPath.quadTo(ox + 21.0f * s, oy + 5.2f * s, ox + 21.0f * s, oy + 6.4f * s)
            bodyPath.lineTo(ox + 21.0f * s, oy + 18.0f * s)
            bodyPath.quadTo(ox + 21.0f * s, oy + 19.2f * s, ox + 19.8f * s, oy + 19.2f * s)
            bodyPath.lineTo(ox + 4.2f * s, oy + 19.2f * s)
            bodyPath.quadTo(ox + 3.0f * s, oy + 19.2f * s, ox + 3.0f * s, oy + 18.0f * s)
            bodyPath.lineTo(ox + 3.0f * s, oy + 6.4f * s)
            bodyPath.quadTo(ox + 3.0f * s, oy + 5.2f * s, ox + 4.2f * s, oy + 5.2f * s)
            bodyPath.lineTo(ox + 7.5f * s, oy + 5.2f * s)
            bodyPath.close()
            canvas.drawPath(bodyPath, stroke)

            tmpRect.set(ox + 8.2f * s, oy + 8.4f * s, ox + 15.8f * s, oy + 16.0f * s)
            canvas.drawOval(tmpRect, stroke)
        }

        override fun setAlpha(alpha: Int) {
            stroke.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            stroke.colorFilter = colorFilter
        }

        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun getIntrinsicWidth(): Int = -1

        override fun getIntrinsicHeight(): Int = -1
    }

    private class Editor(val a: Activity, val changed: Runnable?) {
        val date: Calendar = Calendar.getInstance()
        val ids = ArrayList<String>()
        val names = ArrayList<String>()
        val categoryDirections = ArrayList<String>()
        val iconKeys = ArrayList<String>()
        val loadedCategories = ArrayList<CategoryStore.Category>()
        var layout: LinearLayout? = null
        var keys: LinearLayout? = null
        var quickCategories: LinearLayout? = null
        var tabs: LinearLayout? = null
        var accountRow: LinearLayout? = null
        var transferRow: LinearLayout? = null
        var remarkSuggestionsRow: LinearLayout? = null
        var chips: LinearLayout? = null
        var chips2: LinearLayout? = null
        var chipsScroll: HorizontalScrollView? = null
        var chips2Scroll: HorizontalScrollView? = null
        val tabTexts = ArrayList<TextView>()
        val tabIndicators = ArrayList<View>()
        var titleView: TextView? = null
        lateinit var amount: TextView
        var currencyLabel: TextView? = null
        lateinit var dateButton: TextView
        lateinit var timeButton: TextView
        lateinit var commonRemarkButton: TextView
        var categoryTitle: TextView? = null
        var shopButton: TextView? = null
        var tagButton: TextView? = null
        var memberButton: TextView? = null
        var locationButton: TextView? = null
        var preferentialButton: TextView? = null
        var feeButton: TextView? = null
        var currencyButton: TextView? = null
        var reimburseButton: TextView? = null
        var preButton: TextView? = null
        var accountLabel: TextView? = null
        var accountButton: TextView? = null
        var transferFrom: TextView? = null
        var transferTo: TextView? = null
        var transferNote: TextView? = null
        var photoBadge: TextView? = null
        var categoryIcon: ImageView? = null
        var accountIcon: ImageView? = null
        var transferFromIcon: ImageView? = null
        var transferToIcon: ImageView? = null
        var cameraIcon: ImageView? = null
        lateinit var note: EditText
        lateinit var merchant: EditText
        var selectedCategory = 0
        var selectedDirection = 0
        var value = ""
        var calculationOperator = ""
        var selectedAccountId = ""
        var transferFromId = ""
        var transferToId = ""
        var selectedMemberId = ""
        var locationText = ""
        var preferentialAmount = ""
        var handlingFee = ""
        var selectedCurrency: String = CurrencyStore.getBaseCurrency(a)
        val selectedTags = ArrayList<String>()
        val selectedAttachments = ArrayList<String>()
        var reimbursePending = false
        var prePending = false
        var calculationLeft: BigDecimal? = null
        var replaceOnDigit = false
        var operatorColumn: LinearLayout? = null
        var templateList: LinearLayout? = null
        var saveKey: TextView? = null
        var dialog: Dialog? = null
        var templatesDialog: AlertDialog? = null

        private fun isDark(): Boolean =
            (a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

        private fun ink(): Int = if (isDark()) 0xFFE1E2E8.toInt() else 0xFF191C20.toInt()
        private fun muted(): Int = if (isDark()) 0xFFC3C7CF.toInt() else 0xFF42474E.toInt()
        private fun surfaceLow(): Int = if (isDark()) 0xFF191C20.toInt() else 0xFFF2F3F9.toInt()
        private fun surfaceLowest(): Int = if (isDark()) 0xFF1D2024.toInt() else 0xFFFFFFFF.toInt()
        private fun surface(): Int = if (isDark()) 0xFF101418.toInt() else 0xFFF8F9FF.toInt()
        private fun surfaceHigh(): Int = if (isDark()) 0xFF272A2F.toInt() else 0xFFE6E8EE.toInt()
        private fun dividerColor(): Int = if (isDark()) 0xFF2F3237.toInt() else 0xFFE5E5E5.toInt()
        private fun primaryColor(): Int = if (isDark()) 0xFFA0CAFD.toInt() else 0xFF35618E.toInt()
        private fun onPrimaryColor(): Int = if (isDark()) 0xFF003258.toInt() else 0xFFFFFFFF.toInt()
        private fun primaryContainer(): Int = if (isDark()) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()
        private fun onPrimaryContainer(): Int = if (isDark()) 0xFFD1E4FF.toInt() else 0xFF001D35.toInt()
        private fun secondaryColor(): Int = if (isDark()) 0xFFBAC8DB.toInt() else 0xFF535F70.toInt()
        private fun onSecondaryColor(): Int = if (isDark()) 0xFF253140.toInt() else 0xFFFFFFFF.toInt()
        private fun tertiaryContainer(): Int = if (isDark()) 0xFF52405F.toInt() else 0xFFF2DAFF.toInt()
        private fun onTertiaryContainer(): Int = if (isDark()) 0xFFF2DAFF.toInt() else 0xFF251432.toInt()
        private fun expenseRed(): Int = if (isDark()) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()
        private fun incomeGreen(): Int = if (isDark()) 0xFF5DD4B1.toInt() else 0xFF0D7A5F.toInt()
        private fun rippleTint(): Int = if (isDark()) 0x26FFFFFF else 0x1A000000

        private fun rounded(color: Int, radius: Int): GradientDrawable {
            val d = GradientDrawable()
            d.setColor(color)
            d.cornerRadius = dp(a, radius).toFloat()
            return d
        }

        private fun pillRipple(bgColor: Int, radiusDp: Int): Drawable =
            RippleDrawable(ColorStateList.valueOf(rippleTint()), rounded(bgColor, radiusDp), null)

        private fun selectableRipple(radiusDp: Int): Drawable {
            val mask = rounded(Color.WHITE, radiusDp)
            return RippleDrawable(ColorStateList.valueOf(rippleTint()), null, mask)
        }

        private fun button(label: String, size: Int, color: Int, bg: Int, radius: Int): TextView {
            val t = text(a, label, size)
            t.setTextColor(color)
            t.background = pillRipple(bg, radius)
            return t
        }

        private fun chipView(label: String, color: Int, bg: Int): TextView {
            val t = text(a, label, 13)
            t.setTextColor(color)
            t.setSingleLine(true)
            t.ellipsize = TextUtils.TruncateAt.END
            t.minHeight = dp(a, 32)
            t.setPadding(dp(a, 12), 0, dp(a, 12), 0)
            t.background = pillRipple(bg, 16)
            return t
        }

        private fun dividerLine(): View {
            val line = View(a)
            line.setBackgroundColor(dividerColor())
            line.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                max(1, dpf(a, 0.5f).roundToInt())
            )
            return line
        }

        private fun icon(view: TextView, resource: Int, color: Int) {
            var d = ContextCompat.getDrawable(a, resource)
            if (d != null) {
                d = d.mutate()
                d.setTint(color)
                view.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null)
            }
        }

        private fun selectedCategoryId(): String =
            if (selectedCategory in 0 until ids.size) ids[selectedCategory] else "other"

        fun selectedCategoryName(): String =
            if (selectedCategory in 0 until names.size) names[selectedCategory] else "其他"

        fun setCategoryTitleText(name: String) {
            val ct = categoryTitle ?: return
            ct.text = name
            var arrow = ContextCompat.getDrawable(a, R.drawable.refund_ic_arrow_right_small)
            if (arrow != null) {
                arrow = arrow.mutate()
                arrow.setTint(muted())
            }
            ct.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null)
            ct.compoundDrawablePadding = dp(a, 2)
        }

        fun show() {
            val fg = ink()
            val low = surfaceLow()
            val blue = primaryColor()
            loadCategories()

            val rootLayout = LinearLayout(a)
            layout = rootLayout
            rootLayout.orientation = LinearLayout.VERTICAL
            rootLayout.setBackgroundColor(surface())

            val appBar = LinearLayout(a)
            appBar.orientation = LinearLayout.VERTICAL
            appBar.setBackgroundColor(low)

            val toolbar = LinearLayout(a)
            toolbar.gravity = Gravity.CENTER_VERTICAL
            val back = ImageView(a)
            back.setImageResource(R.drawable.manual_entry_back)
            back.imageTintList = ColorStateList.valueOf(fg)
            back.setPadding(dp(a, 16), dp(a, 16), dp(a, 16), dp(a, 16))
            back.background = selectableRipple(28)
            back.contentDescription = "返回"
            back.setOnClickListener { dialog?.dismiss() }
            toolbar.addView(back, LinearLayout.LayoutParams(dp(a, 56), dp(a, 56)))

            val tvTitle = text(a, "", 19)
            titleView = tvTitle
            tvTitle.setTextColor(fg)
            tvTitle.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            tvTitle.setSingleLine(true)
            tvTitle.ellipsize = TextUtils.TruncateAt.END
            tvTitle.compoundDrawablePadding = dp(a, 4)
            var down = ContextCompat.getDrawable(a, R.drawable.reference_ic_menu_down)
            if (down != null) {
                down = down.mutate()
                down.setTint(fg)
                tvTitle.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, down, null)
            }
            tvTitle.background = selectableRipple(12)
            tvTitle.setPadding(dp(a, 4), 0, dp(a, 8), 0)
            tvTitle.contentDescription = "当前账本"
            refreshBookTitle()
            tvTitle.setOnClickListener { BooksActivity.start(a) }
            toolbar.addView(tvTitle, LinearLayout.LayoutParams(-2, dp(a, 48)))
            toolbar.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
            rootLayout.viewTreeObserver.addOnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) refreshBookTitle()
            }

            val template = ImageView(a)
            template.setImageResource(R.drawable.manual_entry_template)
            template.imageTintList = ColorStateList.valueOf(fg)
            template.setPadding(dp(a, 12), dp(a, 16), dp(a, 12), dp(a, 16))
            template.background = selectableRipple(24)
            template.contentDescription = "模板"
            template.setOnClickListener { showTemplates() }
            toolbar.addView(template, LinearLayout.LayoutParams(dp(a, 48), dp(a, 56)))

            val settings = ImageView(a)
            settings.setImageResource(R.drawable.reference_ic_menu_setting)
            settings.imageTintList = ColorStateList.valueOf(fg)
            settings.setPadding(dp(a, 12), dp(a, 16), dp(a, 12), dp(a, 16))
            settings.background = selectableRipple(24)
            settings.contentDescription = "记账设置"
            settings.setOnClickListener { ManualEntrySettings.show(a) }
            toolbar.addView(settings, LinearLayout.LayoutParams(dp(a, 48), dp(a, 56)))
            appBar.addView(toolbar)

            val tabRow = LinearLayout(a)
            tabs = tabRow
            val tabBarParams = LinearLayout.LayoutParams(-1, dp(a, 44))
            tabBarParams.topMargin = dp(a, -4)
            val tabLabels = arrayOf("支出", "收入", "转账", "借贷")
            for (i in tabLabels.indices) {
                val column = LinearLayout(a)
                column.orientation = LinearLayout.VERTICAL
                column.gravity = Gravity.CENTER_HORIZONTAL
                column.background = selectableRipple(0)
                val tab = text(a, tabLabels[i], 14)
                tab.setTextColor(if (i == 0) blue else muted())
                tab.setTypeface(Typeface.DEFAULT, if (i == 0) Typeface.BOLD else Typeface.NORMAL)
                tabTexts.add(tab)
                column.addView(tab, LinearLayout.LayoutParams(-1, dp(a, 41)))

                val indicatorBg = GradientDrawable()
                indicatorBg.setColor(blue)
                val indRadius = dpf(a, 2f)
                indicatorBg.cornerRadii = floatArrayOf(indRadius, indRadius, indRadius, indRadius, 0f, 0f, 0f, 0f)
                val marker = View(a)
                marker.background = indicatorBg
                marker.visibility = if (i == 0) View.VISIBLE else View.INVISIBLE
                tabIndicators.add(marker)
                column.addView(marker, LinearLayout.LayoutParams(dp(a, 24), dp(a, 3)))
                tabRow.addView(column, LinearLayout.LayoutParams(0, dp(a, 44), 1f))
                column.setOnClickListener {
                    if (i == 3) {
                        dialog?.dismiss()
                        LoansActivity.start(a)
                        return@setOnClickListener
                    }
                    selectedDirection = i
                    if (i != 2 && !categoryAvailable(selectedCategory)) {
                        selectedCategory = firstAvailableCategory()
                    }
                    setCategoryTitleText(if (i == 2) "账户互转" else selectedCategoryName())
                    renderCategories()
                    refreshTabs()
                    refreshCategoryIcon()
                }
            }
            appBar.addView(tabRow, tabBarParams)
            rootLayout.addView(appBar)

            val card = MaterialCardView(a)
            card.setCardBackgroundColor(surfaceLowest())
            card.radius = dp(a, 16).toFloat()
            card.cardElevation = 0f
            card.strokeWidth = 0
            card.preventCornerOverlap = false

            val scroll = ScrollView(a)
            scroll.isVerticalScrollBarEnabled = false
            scroll.isFillViewport = false
            val content = LinearLayout(a)
            content.orientation = LinearLayout.VERTICAL
            content.setPadding(0, 0, 0, dp(a, 8))
            scroll.addView(content)
            card.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            rootLayout.addView(card, LinearLayout.LayoutParams(-1, 0, 1f))

            val top = LinearLayout(a)
            top.gravity = Gravity.CENTER_VERTICAL
            top.isBaselineAligned = false
            val typeBox = LinearLayout(a)
            typeBox.orientation = LinearLayout.HORIZONTAL
            typeBox.gravity = Gravity.CENTER_VERTICAL
            typeBox.setPadding(dp(a, 16), 0, dp(a, 12), 0)
            typeBox.background = selectableRipple(12)
            typeBox.setOnClickListener {
                if (selectedDirection != 2) chooseCategory()
            }

            val catIcon = ImageView(a)
            categoryIcon = catIcon
            catIcon.setPadding(dp(a, 5), dp(a, 5), dp(a, 5), dp(a, 5))
            typeBox.addView(catIcon, LinearLayout.LayoutParams(dp(a, 28), dp(a, 28)))
            refreshCategoryIcon()

            val catTitle = text(a, "", 20)
            categoryTitle = catTitle
            catTitle.setTextColor(fg)
            catTitle.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            catTitle.maxWidth = dp(a, 160)
            catTitle.maxLines = 1
            catTitle.ellipsize = TextUtils.TruncateAt.END
            val titleParams = LinearLayout.LayoutParams(-2, -2)
            titleParams.leftMargin = dp(a, 8)
            typeBox.addView(catTitle, titleParams)

            val typeBoxParams = LinearLayout.LayoutParams(-2, dp(a, 60))
            typeBoxParams.topMargin = dp(a, 4)
            typeBoxParams.bottomMargin = dp(a, 4)
            top.addView(typeBox, typeBoxParams)

            val amountBox = LinearLayout(a)
            amountBox.orientation = LinearLayout.VERTICAL
            amountBox.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            amountBox.setPadding(dp(a, 8), 0, dp(a, 16), 0)

            amount = text(a, "0.00", 24)
            amount.typeface = ResourcesCompat.getFont(a, R.font.manual_entry_number_light)
            amount.setTextColor(expenseRed())
            amount.maxLines = 1
            amount.ellipsize = TextUtils.TruncateAt.END
            amount.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                amount, 8, 24, 1, TypedValue.COMPLEX_UNIT_SP
            )
            amountBox.addView(amount, LinearLayout.LayoutParams(-1, -2))

            val curLabel = text(a, "", 10)
            currencyLabel = curLabel
            curLabel.setTextColor(muted())
            curLabel.gravity = Gravity.END
            curLabel.setSingleLine(true)
            curLabel.visibility = View.GONE
            amountBox.addView(curLabel, LinearLayout.LayoutParams(-2, -2))

            val amountBoxParams = LinearLayout.LayoutParams(0, dp(a, 60), 1f)
            amountBoxParams.topMargin = dp(a, 4)
            amountBoxParams.bottomMargin = dp(a, 4)
            top.addView(amountBox, amountBoxParams)
            content.addView(top, LinearLayout.LayoutParams(-1, dp(a, 68)))

            val qc = LinearLayout(a)
            quickCategories = qc
            qc.orientation = LinearLayout.VERTICAL
            val quickParams = LinearLayout.LayoutParams(-1, -2)
            quickParams.topMargin = dp(a, 8)
            content.addView(qc, quickParams)
            renderCategories()

            val accRow = LinearLayout(a)
            accountRow = accRow
            accRow.gravity = Gravity.CENTER_VERTICAL
            accRow.minimumHeight = dp(a, 54)
            accRow.setPadding(0, 0, dp(a, 16), 0)
            accRow.background = selectableRipple(0)
            val accLabel = text(a, "付款账户", 14)
            accountLabel = accLabel
            accLabel.setTextColor(fg)
            accLabel.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            accLabel.setPadding(dp(a, 16), dp(a, 16), dp(a, 16), dp(a, 16))
            accLabel.setSingleLine(true)
            accRow.addView(accLabel, LinearLayout.LayoutParams(-2, -2))

            val accountRight = LinearLayout(a)
            accountRight.orientation = LinearLayout.HORIZONTAL
            accountRight.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            val accIcon = ImageView(a)
            accountIcon = accIcon
            val accIconParams = LinearLayout.LayoutParams(dp(a, 24), dp(a, 24))
            accIconParams.rightMargin = dp(a, 6)
            accIcon.visibility = View.GONE
            accountRight.addView(accIcon, accIconParams)

            val accBtn = text(a, "不关联账户", 14)
            accountButton = accBtn
            accBtn.setTextColor(fg)
            accBtn.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            accBtn.setSingleLine(true)
            accBtn.ellipsize = TextUtils.TruncateAt.END
            accountRight.addView(accBtn, LinearLayout.LayoutParams(-2, -2))

            val accRightParams = LinearLayout.LayoutParams(0, -2, 1f)
            accRightParams.leftMargin = dp(a, 16)
            accRow.addView(accountRight, accRightParams)
            accRow.setOnClickListener { chooseAccount() }
            val accRowParams = LinearLayout.LayoutParams(-1, -2)
            accRowParams.topMargin = dp(a, 12)
            content.addView(accRow, accRowParams)

            val trRow = LinearLayout(a)
            transferRow = trRow
            trRow.orientation = LinearLayout.VERTICAL
            val pair = LinearLayout(a)
            pair.gravity = Gravity.CENTER_VERTICAL
            pair.minimumHeight = dp(a, 54)

            val fromBox = LinearLayout(a)
            fromBox.orientation = LinearLayout.HORIZONTAL
            fromBox.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            fromBox.setPadding(dp(a, 16), dp(a, 14), dp(a, 8), dp(a, 14))
            fromBox.background = selectableRipple(0)
            val tFromIcon = ImageView(a)
            transferFromIcon = tFromIcon
            val fromIconParams = LinearLayout.LayoutParams(dp(a, 24), dp(a, 24))
            fromIconParams.rightMargin = dp(a, 6)
            tFromIcon.visibility = View.GONE
            fromBox.addView(tFromIcon, fromIconParams)
            val tFrom = text(a, "选择转出账户", 14)
            transferFrom = tFrom
            tFrom.setTextColor(fg)
            tFrom.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            tFrom.setSingleLine(true)
            tFrom.ellipsize = TextUtils.TruncateAt.END
            fromBox.addView(tFrom, LinearLayout.LayoutParams(-2, -2))
            fromBox.setOnClickListener { chooseTransferAccount(true) }
            pair.addView(fromBox, LinearLayout.LayoutParams(0, -2, 1f))

            val swap = ImageView(a)
            swap.setImageResource(R.drawable.budget_ic_swap_arrow)
            swap.imageTintList = ColorStateList.valueOf(muted())
            swap.setPadding(dp(a, 8), dp(a, 8), dp(a, 8), dp(a, 8))
            swap.background = selectableRipple(20)
            swap.contentDescription = "交换账户"
            swap.setOnClickListener {
                val old = transferFromId
                transferFromId = transferToId
                transferToId = old
                refreshTransferAccounts()
            }
            pair.addView(swap, LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)))

            val toBox = LinearLayout(a)
            toBox.orientation = LinearLayout.HORIZONTAL
            toBox.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            toBox.setPadding(dp(a, 8), dp(a, 14), dp(a, 16), dp(a, 14))
            toBox.background = selectableRipple(0)
            val tToIcon = ImageView(a)
            transferToIcon = tToIcon
            val toIconParams = LinearLayout.LayoutParams(dp(a, 24), dp(a, 24))
            toIconParams.rightMargin = dp(a, 6)
            tToIcon.visibility = View.GONE
            toBox.addView(tToIcon, toIconParams)
            val tTo = text(a, "选择转入账户", 14)
            transferTo = tTo
            tTo.setTextColor(fg)
            tTo.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            tTo.setSingleLine(true)
            tTo.ellipsize = TextUtils.TruncateAt.END
            toBox.addView(tTo, LinearLayout.LayoutParams(-2, -2))
            toBox.setOnClickListener { chooseTransferAccount(false) }
            pair.addView(toBox, LinearLayout.LayoutParams(0, -2, 1f))
            trRow.addView(pair)

            val tNote = text(a, "仅支持人民币普通账户同额互转，不含手续费", 11)
            transferNote = tNote
            tNote.setTextColor(muted())
            tNote.gravity = Gravity.START
            tNote.setPadding(dp(a, 16), 0, dp(a, 16), dp(a, 8))
            trRow.addView(tNote)
            trRow.visibility = View.GONE
            val transferRowParams = LinearLayout.LayoutParams(-1, -2)
            transferRowParams.topMargin = dp(a, 16)
            content.addView(trRow, transferRowParams)

            content.addView(dividerLine())

            val remarkRow = LinearLayout(a)
            remarkRow.orientation = LinearLayout.HORIZONTAL
            remarkRow.gravity = Gravity.CENTER_VERTICAL

            note = EditText(a)
            note.setSingleLine(true)
            note.textSize = 14f
            note.setTextColor(fg)
            note.hint = "备注..."
            note.setHintTextColor(muted())
            note.setBackgroundColor(Color.TRANSPARENT)
            note.minHeight = dp(a, 54)
            note.setPadding(dp(a, 16), dp(a, 14), 0, dp(a, 14))
            remarkRow.addView(note, LinearLayout.LayoutParams(0, -2, 1f))

            val cameraBox = FrameLayout(a)
            cameraBox.background = selectableRipple(0)
            val camIcon = ImageView(a)
            cameraIcon = camIcon
            camIcon.setImageDrawable(CameraIconDrawable(muted()))
            camIcon.setPadding(dp(a, 16), dp(a, 15), dp(a, 16), dp(a, 15))
            camIcon.contentDescription = "添加照片"
            cameraBox.addView(camIcon, FrameLayout.LayoutParams(dp(a, 56), dp(a, 54)))

            val pBadge = TextView(a)
            photoBadge = pBadge
            pBadge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9f)
            pBadge.setTextColor(onSecondaryColor())
            pBadge.gravity = Gravity.CENTER
            pBadge.background = rounded(secondaryColor(), 8)
            pBadge.visibility = View.GONE
            val badgeParams = FrameLayout.LayoutParams(dp(a, 16), dp(a, 16))
            badgeParams.gravity = Gravity.TOP or Gravity.END
            badgeParams.topMargin = dp(a, 10)
            badgeParams.rightMargin = dp(a, 10)
            cameraBox.addView(pBadge, badgeParams)
            cameraBox.setOnClickListener { onCameraClicked() }
            remarkRow.addView(cameraBox, LinearLayout.LayoutParams(dp(a, 56), dp(a, 54)))
            content.addView(remarkRow)

            content.addView(dividerLine())

            val suggestScroll = HorizontalScrollView(a)
            suggestScroll.isHorizontalScrollBarEnabled = false
            val rsRow = LinearLayout(a)
            remarkSuggestionsRow = rsRow
            rsRow.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), 0)
            suggestScroll.addView(rsRow)
            suggestScroll.visibility = View.GONE
            content.addView(suggestScroll)
            wireRemarkSuggestions(suggestScroll)

            merchant = EditText(a)
            merchant.setSingleLine(true)

            val cs1 = HorizontalScrollView(a)
            chipsScroll = cs1
            cs1.isHorizontalScrollBarEnabled = false
            cs1.clipToPadding = false
            cs1.setPadding(dp(a, 16), 0, dp(a, 16), 0)
            val ch1 = LinearLayout(a)
            chips = ch1
            ch1.orientation = LinearLayout.HORIZONTAL
            cs1.addView(ch1)
            val chipsScrollParams = LinearLayout.LayoutParams(-1, -2)
            chipsScrollParams.topMargin = dp(a, 12)
            content.addView(cs1, chipsScrollParams)

            val cs2 = HorizontalScrollView(a)
            chips2Scroll = cs2
            cs2.isHorizontalScrollBarEnabled = false
            cs2.clipToPadding = false
            cs2.setPadding(dp(a, 16), 0, dp(a, 16), 0)
            val ch2 = LinearLayout(a)
            chips2 = ch2
            ch2.orientation = LinearLayout.HORIZONTAL
            cs2.addView(ch2)
            val chips2ScrollParams = LinearLayout.LayoutParams(-1, -2)
            chips2ScrollParams.topMargin = dp(a, 8)
            content.addView(cs2, chips2ScrollParams)

            val chipBg = surfaceHigh()
            val chipFg = muted()
            dateButton = chipView("", chipFg, chipBg)
            updateDate()
            dateButton.setOnClickListener {
                DatePickerDialog(
                    a,
                    { _, y, m, d ->
                        date.set(Calendar.DAY_OF_MONTH, 1)
                        date.set(Calendar.YEAR, y)
                        date.set(Calendar.MONTH, m)
                        date.set(Calendar.DAY_OF_MONTH, d)
                        updateDate()
                    },
                    date.get(Calendar.YEAR),
                    date.get(Calendar.MONTH),
                    date.get(Calendar.DAY_OF_MONTH)
                ).show()
            }

            timeButton = chipView(SimpleDateFormat("HH:mm", Locale.CHINA).format(date.time), chipFg, chipBg)
            timeButton.setOnClickListener {
                TimePickerDialog(
                    a,
                    { _, h, m ->
                        date.set(Calendar.HOUR_OF_DAY, h)
                        date.set(Calendar.MINUTE, m)
                        timeButton.text = String.format(Locale.CHINA, "%02d:%02d", h, m)
                    },
                    date.get(Calendar.HOUR_OF_DAY),
                    date.get(Calendar.MINUTE),
                    true
                ).show()
            }

            commonRemarkButton = chipView("常用备注", chipFg, chipBg)
            commonRemarkButton.setOnClickListener { CommonRemarks.choose(a, note) }

            val sBtn = chipView("无商家", chipFg, chipBg)
            shopButton = sBtn
            sBtn.setOnClickListener {
                val input = EditText(a)
                input.setSingleLine(true)
                input.setText(merchant.text)
                input.setSelection(input.length())
                MaterialAlertDialogBuilder(a)
                    .setTitle("商户")
                    .setView(input)
                    .setPositiveButton("确定") { _, _ ->
                        merchant.setText(input.text.toString())
                        refreshShop()
                        refreshExtraChips()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }

            val tBtn = chipView("无标签", chipFg, chipBg)
            tagButton = tBtn
            tBtn.setOnClickListener {
                TagStore.choose(a, selectedTags) { tags ->
                    selectedTags.clear()
                    selectedTags.addAll(tags)
                    refreshExtraChips()
                }
            }

            val mBtn = chipView("成员", chipFg, chipBg)
            memberButton = mBtn
            mBtn.setOnClickListener {
                MemberStore.choose(a, selectedMemberId) { id ->
                    selectedMemberId = id
                    refreshExtraChips()
                }
            }

            val lBtn = chipView("地点", chipFg, chipBg)
            locationButton = lBtn
            lBtn.setOnClickListener {
                BillExtras.showLocationDialog(a, locationText) { loc ->
                    locationText = loc
                    refreshExtraChips()
                }
            }

            val pBtn = chipView("优惠", chipFg, chipBg)
            preferentialButton = pBtn
            pBtn.setOnClickListener {
                BillExtras.showPreferentialDialog(a, preferentialAmount) { valueStr ->
                    preferentialAmount = valueStr
                    refreshExtraChips()
                }
            }

            val fBtn = chipView("手续费", chipFg, chipBg)
            feeButton = fBtn
            fBtn.setOnClickListener {
                BillExtras.showHandlingFeeDialog(a, handlingFee) { valueStr ->
                    handlingFee = valueStr
                    refreshExtraChips()
                }
            }

            val curBtn = chipView("币种", chipFg, chipBg)
            currencyButton = curBtn
            curBtn.setOnClickListener { chooseCurrency() }

            val rBtn = chipView("待报销", chipFg, chipBg)
            reimburseButton = rBtn
            rBtn.setOnClickListener {
                reimbursePending = !reimbursePending
                refreshExtraChips()
            }

            val preBtn = chipView("应付款", chipFg, chipBg)
            preButton = preBtn
            preBtn.setOnClickListener {
                prePending = !prePending
                refreshExtraChips()
            }

            rebuildChipRows()
            refreshExtraChips()
            refreshShop()

            val keysRow = LinearLayout(a)
            keys = keysRow
            keysRow.orientation = LinearLayout.HORIZONTAL
            keysRow.setPadding(0, dp(a, 8), 0, dp(a, 8))
            keysRow.setBackgroundColor(surface())
            keysRow.isBaselineAligned = false

            val digits = LinearLayout(a)
            digits.orientation = LinearLayout.VERTICAL
            digits.setPadding(dp(a, 8), 0, dp(a, 8), 0)
            val numberFont = ResourcesCompat.getFont(a, R.font.manual_entry_number)
            val rows = arrayOf(
                arrayOf("1", "2", "3"),
                arrayOf("4", "5", "6"),
                arrayOf("7", "8", "9"),
                arrayOf("计算", "0", ".")
            )
            for (row in rows) {
                val line = LinearLayout(a)
                line.orientation = LinearLayout.HORIZONTAL
                for (c in row.indices) {
                    val key = row[c]
                    val calc = "计算" == key
                    val b = text(a, if (calc) "" else key, 20)
                    b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
                    b.setTextColor(fg)
                    b.background = keyBackground(low, 30)
                    if (!calc && numberFont != null) {
                        b.typeface = numberFont
                    }
                    if (calc) {
                        setCenteredKeyIcon(b, R.drawable.manual_entry_calculate, fg)
                        b.contentDescription = "计算器"
                    }
                    val bp = LinearLayout.LayoutParams(0, -1, 1f)
                    if (c == 1) {
                        bp.leftMargin = dp(a, 8)
                        bp.rightMargin = dp(a, 8)
                    }
                    line.addView(b, bp)
                    b.setOnClickListener {
                        if (calc) toggleCalculator() else press(key)
                    }
                }
                digits.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            keysRow.addView(digits, LinearLayout.LayoutParams(0, -1, 1f))

            val opCol = LinearLayout(a)
            operatorColumn = opCol
            opCol.orientation = LinearLayout.VERTICAL
            opCol.visibility = View.GONE
            val operators = arrayOf("+", "−", "×", "÷")
            for (op in operators) {
                val b = text(a, op, 20)
                b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
                b.setTextColor(fg)
                b.background = keyBackground(low, 30)
                opCol.addView(b, LinearLayout.LayoutParams(-1, 0, 1f))
                b.setOnClickListener { operator(op) }
            }
            val opColParams = LinearLayout.LayoutParams(dp(a, 48), -1)
            opColParams.rightMargin = dp(a, 8)
            keysRow.addView(opCol, opColParams)

            val right = LinearLayout(a)
            right.orientation = LinearLayout.VERTICAL

            val clearKey = text(a, "", 16)
            clearKey.background = keyBackground(tertiaryContainer(), 30)
            setCenteredKeyIcon(clearKey, R.drawable.manual_entry_backspace, onTertiaryContainer())
            clearKey.contentDescription = "删除"
            clearKey.setOnClickListener { press("⌫") }
            clearKey.setOnLongClickListener {
                resetCalculation()
                press("清空")
                true
            }
            right.addView(clearKey, LinearLayout.LayoutParams(-1, 0, 1f))

            val againKey = text(a, "再记", 14)
            againKey.setTextColor(onPrimaryContainer())
            againKey.background = keyBackground(primaryContainer(), 30)
            againKey.setOnClickListener { press("保存并继续") }
            right.addView(againKey, LinearLayout.LayoutParams(-1, 0, 1f))

            val sKey = text(a, "保存", 16)
            saveKey = sKey
            sKey.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            sKey.setTextColor(onPrimaryContainer())
            sKey.background = keyBackground(primaryContainer(), 16)
            sKey.setOnClickListener {
                if (opCol.visibility == View.VISIBLE) {
                    if (finishCalculation()) toggleCalculator()
                } else {
                    press("保存")
                }
            }
            right.addView(sKey, LinearLayout.LayoutParams(-1, 0, 2f))

            val rightColParams = LinearLayout.LayoutParams(dp(a, 68), -1)
            rightColParams.rightMargin = dp(a, 8)
            keysRow.addView(right, rightColParams)

            val navSpacer = View(a)
            navSpacer.setBackgroundColor(surface())

            rootLayout.addView(keysRow, LinearLayout.LayoutParams(-1, dp(a, 240)))
            rootLayout.addView(navSpacer, LinearLayout.LayoutParams(-1, 0))

            ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
                val bottom = max(bars.bottom, ime.bottom)
                appBar.setPadding(bars.left, bars.top, bars.right, 0)
                val cardParams = card.layoutParams
                if (cardParams is LinearLayout.LayoutParams) {
                    cardParams.leftMargin = bars.left
                    cardParams.rightMargin = bars.right
                }
                keysRow.setPadding(bars.left, dp(a, 8), bars.right, dp(a, 8))
                val navParams = navSpacer.layoutParams
                if (navParams != null && navParams.height != bottom) {
                    navParams.height = bottom
                    navSpacer.layoutParams = navParams
                }
                insets
            }
            ViewCompat.requestApplyInsets(rootLayout)

            val dlg = Dialog(a, R.style.AppTheme)
            dialog = dlg
            dlg.setContentView(rootLayout)
            dlg.setOnShowListener {
                val w = dlg.window
                if (w != null) {
                    w.setBackgroundDrawableResource(android.R.color.transparent)
                    w.setLayout(-1, -1)
                    w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                    w.statusBarColor = surfaceLow()
                    w.navigationBarColor = surface()
                    val controller = WindowInsetsControllerCompat(w, w.decorView)
                    controller.isAppearanceLightStatusBars = !isDark()
                    controller.isAppearanceLightNavigationBars = !isDark()
                }
            }
            if (a.isFinishing || a.isDestroyed) return
            dlg.show()
            setCategoryTitleText(selectedCategoryName())
        }

        private fun keyBackground(color: Int, radiusDp: Int): Drawable {
            val inset = InsetDrawable(rounded(color, radiusDp), 0, dp(a, 4), 0, dp(a, 4))
            val mask = InsetDrawable(rounded(Color.WHITE, radiusDp), 0, dp(a, 4), 0, dp(a, 4))
            return RippleDrawable(ColorStateList.valueOf(rippleTint()), inset, mask)
        }

        private fun setCenteredKeyIcon(view: TextView, resId: Int, tint: Int) {
            var d = ContextCompat.getDrawable(a, resId) ?: return
            d = d.mutate()
            d.setTint(tint)
            val size = dp(a, 24)
            d.setBounds(0, 0, size, size)
            view.setCompoundDrawables(null, d, null, null)
            view.compoundDrawablePadding = 0
            view.setPadding(0, dp(a, 14), 0, 0)
        }

        private fun rebuildChipRows() {
            val ch1 = chips ?: return
            val ch2 = chips2 ?: return
            ch1.removeAllViews()
            ch2.removeAllViews()
            val visible = ArrayList<TextView>()
            for (action in ActionBarOrder.getOrderedActions(a)) {
                if (!ActionBarOrder.isEnabled(a, action)) continue
                when (action) {
                    ActionBarOrder.ACTION_DATE -> visible.add(dateButton)
                    ActionBarOrder.ACTION_TIME -> visible.add(timeButton)
                    ActionBarOrder.ACTION_COMMON_REMARK -> visible.add(commonRemarkButton)
                    ActionBarOrder.ACTION_MERCHANT -> if (selectedDirection != 2) shopButton?.let { visible.add(it) }
                    ActionBarOrder.ACTION_TAG -> tagButton?.let { visible.add(it) }
                    ActionBarOrder.ACTION_MEMBER -> memberButton?.let { visible.add(it) }
                    ActionBarOrder.ACTION_LOCATION -> locationButton?.let { visible.add(it) }
                    ActionBarOrder.ACTION_FEE -> feeButton?.let { visible.add(it) }
                    ActionBarOrder.ACTION_PREFERENTIAL -> if (selectedDirection != 2) preferentialButton?.let { visible.add(it) }
                }
            }
            if (selectedDirection != 2) currencyButton?.let { visible.add(it) }
            if (selectedDirection != 2) preButton?.let { visible.add(it) }
            if (selectedDirection == 0) reimburseButton?.let { visible.add(it) }

            val firstRowLimit = 5
            for (i in visible.indices) {
                val item = visible[i]
                (item.parent as? ViewGroup)?.removeView(item)
                item.visibility = View.VISIBLE
                val rowTwo = i >= firstRowLimit
                val target = if (rowTwo) ch2 else ch1
                chip(target, item, target.childCount > 0)
            }
            chips2Scroll?.visibility = if (ch2.childCount > 0) View.VISIBLE else View.GONE
        }

        fun refreshPhotoBadge() {
            val badge = photoBadge ?: return
            if (selectedAttachments.isEmpty()) {
                badge.visibility = View.GONE
            } else {
                badge.text = selectedAttachments.size.toString()
                badge.visibility = View.VISIBLE
            }
        }

        fun onCameraClicked() {
            if (selectedAttachments.isEmpty()) {
                launchImagePicker()
                return
            }
            showAttachmentsDialog()
        }

        private fun launchImagePicker() {
            if (a.isFinishing || a.isDestroyed) return
            try {
                val fm = a.fragmentManager
                val existing = fm.findFragmentByTag(PICKER_FRAGMENT_TAG)
                if (existing != null) {
                    fm.beginTransaction().remove(existing).commitAllowingStateLoss()
                }
                val picker = ImagePickerFragment()
                fm.beginTransaction().add(picker, PICKER_FRAGMENT_TAG).commitAllowingStateLoss()
                fm.executePendingTransactions()
                picker.launch(object : ImagePickerFragment.Callback {
                    override fun onPicked(uris: List<String>) {
                        if (uris.isNotEmpty()) {
                            for (u in uris) {
                                if (selectedAttachments.size >= 20) break
                                if (!selectedAttachments.contains(u)) {
                                    selectedAttachments.add(u)
                                }
                            }
                            refreshPhotoBadge()
                        }
                    }
                })
            } catch (_: Exception) {
                Toast.makeText(a, "无法打开图片选择器", Toast.LENGTH_SHORT).show()
            }
        }

        private fun showAttachmentsDialog() {
            val body = LinearLayout(a)
            body.orientation = LinearLayout.VERTICAL
            body.setPadding(dp(a, 20), dp(a, 8), dp(a, 20), 0)
            val holder = arrayOfNulls<AlertDialog>(1)

            val render = arrayOfNulls<Runnable>(1)
            render[0] = Runnable {
                body.removeAllViews()
                if (selectedAttachments.isEmpty()) {
                    val empty = text(a, "暂无图片附件", 14)
                    empty.setTextColor(muted())
                    empty.setPadding(0, dp(a, 12), 0, dp(a, 12))
                    body.addView(empty)
                    return@Runnable
                }
                for (i in selectedAttachments.indices) {
                    val uriStr = selectedAttachments[i]
                    val row = LinearLayout(a)
                    row.orientation = LinearLayout.HORIZONTAL
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.minimumHeight = dp(a, 44)

                    val label = text(a, "图片附件 ${i + 1}", 14)
                    label.setTextColor(ink())
                    label.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    label.setSingleLine(true)
                    label.ellipsize = TextUtils.TruncateAt.END
                    label.setOnClickListener {
                        try {
                            val target = Uri.parse(uriStr)
                            a.startActivity(
                                Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(target, "image/*")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            )
                        } catch (_: Exception) {
                            Toast.makeText(a, "无法预览该图片", Toast.LENGTH_SHORT).show()
                        }
                    }
                    row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))

                    val remove = chipView("移除", expenseRed(), surfaceHigh())
                    remove.setOnClickListener {
                        selectedAttachments.removeAt(i)
                        refreshPhotoBadge()
                        if (selectedAttachments.isEmpty() && holder[0] != null) {
                            holder[0]?.dismiss()
                        } else {
                            render[0]?.run()
                        }
                    }
                    row.addView(remove, LinearLayout.LayoutParams(-2, dp(a, 32)))
                    body.addView(row)
                }
            }
            render[0]?.run()

            val scroll = ScrollView(a)
            scroll.addView(body)
            holder[0] = MaterialAlertDialogBuilder(a)
                .setTitle("照片附件 (${selectedAttachments.size})")
                .setView(scroll)
                .setNeutralButton("添加图片") { _, _ -> launchImagePicker() }
                .setNegativeButton("清空") { _, _ ->
                    selectedAttachments.clear()
                    refreshPhotoBadge()
                }
                .setPositiveButton("确定", null)
                .create()
            holder[0]?.show()
        }

        fun refreshCategoryIcon() {
            val iconView = categoryIcon ?: return
            val transfer = selectedDirection == 2
            val incoming = selectedDirection == 1
            val dark = isDark()
            val iconKey = if (selectedCategory in 0 until iconKeys.size) iconKeys[selectedCategory] else "other"
            val name = if (selectedCategory in 0 until names.size) names[selectedCategory] else "其他"
            iconView.setImageResource(
                if (transfer) R.drawable.category_ref_ic_type_transfer
                else ReferenceCategoryIcon.resource(iconKey, name, incoming)
            )
            val tint = if (transfer) {
                muted()
            } else if (incoming) {
                if (dark) 0xFF4DDAC8.toInt() else 0xFF006A60.toInt()
            } else {
                if (dark) 0xFFF2B8B5.toInt() else 0xFFB3261E.toInt()
            }
            val bg = if (transfer) {
                if (dark) 0xFF32353A.toInt() else 0xFFDFE2EB.toInt()
            } else if (incoming) {
                if (dark) 0xFF005049.toInt() else 0xFFD6EEEB.toInt()
            } else {
                if (dark) 0xFF8C1D18.toInt() else 0xFFF9DEDC.toInt()
            }
            iconView.imageTintList = ColorStateList.valueOf(tint)
            iconView.background = rounded(bg, 14)
            iconView.contentDescription = if (transfer) "账户互转" else name
        }

        private fun resolveAccountIconRes(db: SQLiteDatabase, icon: String?, accountGroup: String?): Int {
            var res = AccountOverviewController.accountIconResource(icon)
            if (res != 0) return res
            val spec = AccountTypes.resolveByName(db, accountGroup)
            res = AccountOverviewController.accountIconResource(spec.iconKey)
            return if (res != 0) res else R.drawable.account_choice_ic_account_cash
        }

        fun chooseAccount() {
            val accountIds = ArrayList<String>()
            val labels = ArrayList<String>()
            accountIds.add("")
            labels.add("不关联账户")
            val db = Ledger(a)
            try {
                db.readableDatabase.rawQuery(
                    "SELECT id,name,account_group FROM asset_accounts ORDER BY sort_order,rowid", null
                ).use { c ->
                    while (c.moveToNext()) {
                        accountIds.add(c.getString(0))
                        labels.add(c.getString(1) + " · " + c.getString(2))
                    }
                }
            } finally {
                db.close()
            }
            MaterialAlertDialogBuilder(a)
                .setTitle(if (selectedDirection == 0) "选择付款账户" else "选择收款账户")
                .setSingleChoiceItems(
                    labels.toTypedArray(),
                    max(0, accountIds.indexOf(selectedAccountId))
                ) { d, index ->
                    selectedAccountId = accountIds[index]
                    refreshAccount()
                    d.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        fun refreshAccount() {
            val accBtn = accountButton ?: return
            if (selectedAccountId.isEmpty()) {
                accountIcon?.visibility = View.GONE
                accBtn.text = "不关联账户"
                return
            }
            val db = Ledger(a)
            try {
                db.readableDatabase.rawQuery(
                    "SELECT name,icon,account_group FROM asset_accounts WHERE id=?",
                    arrayOf(selectedAccountId)
                ).use { c ->
                    if (c.moveToFirst()) {
                        accountIcon?.let { iconView ->
                            iconView.setImageResource(
                                resolveAccountIconRes(db.readableDatabase, c.getString(1), c.getString(2))
                            )
                            iconView.visibility = View.VISIBLE
                        }
                        accBtn.text = c.getString(0)
                        return
                    }
                }
            } finally {
                db.close()
            }
            selectedAccountId = ""
            accountIcon?.visibility = View.GONE
            accBtn.text = "不关联账户"
            Toast.makeText(a, "模板中的账户不存在，请重新选择", Toast.LENGTH_LONG).show()
        }

        fun chooseTransferAccount(from: Boolean) {
            val accountIds = ArrayList<String>()
            val labels = ArrayList<String>()
            val ledger = Ledger(a)
            try {
                val db = ledger.writableDatabase
                AccountProfiles.ensure(db)
                db.rawQuery(
                    "SELECT a.id,a.name,a.account_group FROM asset_accounts a " +
                        "JOIN account_profiles p ON p.account_id=a.id " +
                        "WHERE p.account_type=? AND p.currency=? ORDER BY a.sort_order,a.rowid",
                    arrayOf("normal", "CNY")
                ).use { c ->
                    while (c.moveToNext()) {
                        accountIds.add(c.getString(0))
                        labels.add(c.getString(1) + " · " + c.getString(2))
                    }
                }
            } finally {
                ledger.close()
            }
            if (accountIds.isEmpty()) {
                Toast.makeText(a, "请先在账户编辑中将普通账户币种设置为人民币", Toast.LENGTH_LONG).show()
                return
            }
            MaterialAlertDialogBuilder(a)
                .setTitle(if (from) "选择转出账户" else "选择转入账户")
                .setItems(labels.toTypedArray()) { _, index ->
                    if (from) transferFromId = accountIds[index] else transferToId = accountIds[index]
                    refreshTransferAccounts()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        fun refreshTransferAccounts() {
            val tf = transferFrom ?: return
            val tt = transferTo ?: return
            applyTransferAccountSide(transferFromId, "选择转出账户", tf, transferFromIcon)
            applyTransferAccountSide(transferToId, "选择转入账户", tt, transferToIcon)
        }

        private fun applyTransferAccountSide(
            id: String,
            fallback: String,
            labelView: TextView,
            iconView: ImageView?
        ) {
            if (id.isEmpty()) {
                iconView?.visibility = View.GONE
                labelView.text = fallback
                return
            }
            val ledger = Ledger(a)
            try {
                ledger.readableDatabase.rawQuery(
                    "SELECT name,icon,account_group FROM asset_accounts WHERE id=?", arrayOf(id)
                ).use { c ->
                    if (c.moveToFirst()) {
                        if (iconView != null) {
                            iconView.setImageResource(
                                resolveAccountIconRes(ledger.readableDatabase, c.getString(1), c.getString(2))
                            )
                            iconView.visibility = View.VISIBLE
                        }
                        labelView.text = c.getString(0)
                        return
                    }
                }
            } finally {
                ledger.close()
            }
            iconView?.visibility = View.GONE
            labelView.text = "账户不存在，请重新选择"
        }

        fun transferAccountName(id: String, fallback: String): String {
            if (id.isEmpty()) return fallback
            val ledger = Ledger(a)
            try {
                ledger.readableDatabase.rawQuery(
                    "SELECT name FROM asset_accounts WHERE id=?", arrayOf(id)
                ).use { c ->
                    if (c.moveToFirst()) return c.getString(0)
                }
            } finally {
                ledger.close()
            }
            return "账户不存在，请重新选择"
        }

        fun refreshBookTitle() {
            val tv = titleView ?: return
            val db = Ledger(a)
            try {
                tv.text = BookStore.getActiveBook(a, db.readableDatabase).name
            } catch (_: Exception) {
                tv.text = BookStore.DEFAULT_BOOK_NAME
            } finally {
                db.close()
            }
        }

        fun refreshExtraChips() {
            val fg = muted()
            val chipBg = surfaceHigh()
            val activeBg = primaryContainer()
            val activeFg = onPrimaryContainer()
            tagButton?.let { btn ->
                btn.text = if (selectedTags.isEmpty()) "无标签" else "标签(${selectedTags.size})"
                btn.background = pillRipple(if (selectedTags.isEmpty()) chipBg else activeBg, 16)
                btn.setTextColor(if (selectedTags.isEmpty()) fg else activeFg)
            }
            memberButton?.let { btn ->
                var label = "成员"
                if (selectedMemberId.isNotEmpty()) {
                    val db = Ledger(a)
                    try {
                        val m = MemberStore.findById(db.readableDatabase, selectedMemberId)
                        label = m?.name ?: "成员"
                    } finally {
                        db.close()
                    }
                }
                btn.text = label
                btn.background = pillRipple(if (selectedMemberId.isEmpty()) chipBg else activeBg, 16)
                btn.setTextColor(if (selectedMemberId.isEmpty()) fg else activeFg)
            }
            locationButton?.let { btn ->
                btn.text = if (locationText.isEmpty()) {
                    "地点"
                } else if (locationText.length > 8) {
                    locationText.substring(0, 8) + "…"
                } else {
                    locationText
                }
                btn.background = pillRipple(if (locationText.isEmpty()) chipBg else activeBg, 16)
                btn.setTextColor(if (locationText.isEmpty()) fg else activeFg)
            }
            preferentialButton?.let { btn ->
                btn.text = if (preferentialAmount.isEmpty()) "优惠" else "优惠 ¥$preferentialAmount"
                btn.background = pillRipple(if (preferentialAmount.isEmpty()) chipBg else activeBg, 16)
                btn.setTextColor(if (preferentialAmount.isEmpty()) fg else activeFg)
            }
            feeButton?.let { btn ->
                btn.text = if (handlingFee.isEmpty()) "手续费" else "手续费 ¥$handlingFee"
                btn.background = pillRipple(if (handlingFee.isEmpty()) chipBg else activeBg, 16)
                btn.setTextColor(if (handlingFee.isEmpty()) fg else activeFg)
            }
            currencyButton?.let { btn ->
                val base = CurrencyStore.getBaseCurrency(a)
                if (selectedCurrency.isEmpty()) selectedCurrency = base
                val nonBase = selectedCurrency != base
                btn.text = "币种 $selectedCurrency"
                btn.background = pillRipple(if (nonBase) activeBg else chipBg, 16)
                btn.setTextColor(if (nonBase) activeFg else fg)
                currencyLabel?.let { lbl ->
                    lbl.text = selectedCurrency
                    lbl.visibility = if (nonBase && selectedDirection != 2) View.VISIBLE else View.GONE
                }
            }
            reimburseButton?.let { btn ->
                btn.text = if (reimbursePending) "✓ 待报销" else "待报销"
                btn.background = pillRipple(if (reimbursePending) activeBg else chipBg, 16)
                btn.setTextColor(if (reimbursePending) activeFg else fg)
            }
            preButton?.let { btn ->
                val income = selectedDirection == 1
                val pendingText = if (income) "应收款" else "应付款"
                val settledText = if (income) "已收款" else "已付款"
                btn.text = if (prePending) pendingText else settledText
                btn.background = pillRipple(if (prePending) activeBg else chipBg, 16)
                btn.setTextColor(if (prePending) activeFg else fg)
            }
        }

        fun chooseCurrency() {
            val list: List<CurrencyStore.Currency>
            val db = Ledger(a)
            try {
                list = CurrencyStore.list(db.writableDatabase, true)
            } finally {
                db.close()
            }
            if (list.isEmpty()) {
                Toast.makeText(a, "暂无可用币种", Toast.LENGTH_SHORT).show()
                return
            }
            val labels = Array(list.size) { i ->
                val c = list[i]
                "${c.code} · ${c.name} (${c.symbol})"
            }
            var checked = -1
            for (i in list.indices) {
                if (list[i].code == selectedCurrency) {
                    checked = i
                    break
                }
            }
            MaterialAlertDialogBuilder(a)
                .setTitle("选择币种")
                .setSingleChoiceItems(labels, checked) { d, index ->
                    selectedCurrency = list[index].code
                    refreshExtraChips()
                    d.dismiss()
                }
                .setNeutralButton("管理币种") { _, _ ->
                    dialog?.dismiss()
                    CurrenciesActivity.start(a)
                }
                .setNegativeButton("取消", null)
                .show()
        }

        fun wireRemarkSuggestions(suggestScroll: HorizontalScrollView) {
            val update = Runnable {
                val rsRow = remarkSuggestionsRow ?: return@Runnable
                if (!RemarkHistoryHelper.isHistorySuggestEnabled(a)) {
                    suggestScroll.visibility = View.GONE
                    return@Runnable
                }
                val prefix = note.text?.toString()?.trim() ?: ""
                if (prefix.isEmpty() && !RemarkHistoryHelper.isAutoShowOnFocus(a)) {
                    suggestScroll.visibility = View.GONE
                    return@Runnable
                }
                val items: List<String>
                val db = Ledger(a)
                try {
                    items = RemarkHistoryHelper.querySuggestions(
                        db.readableDatabase, prefix, RemarkHistoryHelper.getMaxSuggestions(a)
                    )
                } catch (_: Exception) {
                    suggestScroll.visibility = View.GONE
                    return@Runnable
                } finally {
                    db.close()
                }
                rsRow.removeAllViews()
                if (items.isEmpty()) {
                    suggestScroll.visibility = View.GONE
                    return@Runnable
                }
                val fg = muted()
                val bg = surfaceHigh()
                for (i in items.indices) {
                    val s = items[i]
                    val item = chipView(s, fg, bg)
                    item.setOnClickListener {
                        note.setText(s)
                        note.setSelection(s.length)
                        suggestScroll.visibility = View.GONE
                    }
                    chip(rsRow, item, i > 0)
                }
                suggestScroll.visibility = View.VISIBLE
            }
            note.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) update.run() else suggestScroll.visibility = View.GONE
            }
            note.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable) {
                    if (note.hasFocus()) update.run()
                }
            })
        }

        fun refreshShop() {
            val sBtn = shopButton ?: return
            val name = merchant.text.toString().trim()
            val hasShop = name.isNotEmpty()
            sBtn.text = if (hasShop) name else "无商家"
            sBtn.background = pillRipple(if (hasShop) primaryContainer() else surfaceHigh(), 16)
            sBtn.setTextColor(if (hasShop) onPrimaryContainer() else muted())
        }

        fun resetCalculation() {
            calculationLeft = null
            calculationOperator = ""
            replaceOnDigit = false
            operatorColumn?.visibility = View.GONE
            saveKey?.text = "保存"
        }

        fun chip(parent: LinearLayout, view: TextView, addLeftGap: Boolean) {
            val p = LinearLayout.LayoutParams(-2, dp(a, 32))
            if (addLeftGap) p.leftMargin = dp(a, 8)
            view.minHeight = dp(a, 32)
            view.setPadding(dp(a, 12), 0, dp(a, 12), 0)
            parent.addView(view, p)
        }

        fun refreshTabs() {
            accountLabel?.text = if (selectedDirection == 0) "付款账户" else "收款账户"
            accountRow?.visibility = if (selectedDirection == 2) View.GONE else View.VISIBLE
            transferRow?.visibility = if (selectedDirection == 2) View.VISIBLE else View.GONE
            rebuildChipRows()
            refreshExtraChips()
            val blue = primaryColor()
            val idle = muted()
            for (i in tabTexts.indices) {
                val active = i == selectedDirection
                tabTexts[i].setTextColor(if (active) blue else idle)
                tabTexts[i].setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
                tabIndicators[i].visibility = if (active) View.VISIBLE else View.INVISIBLE
            }
            amount.setTextColor(
                when (selectedDirection) {
                    2 -> ink()
                    0 -> expenseRed()
                    else -> incomeGreen()
                }
            )
        }

        fun categoryAvailable(index: Int): Boolean {
            if (index !in 0 until categoryDirections.size) return false
            val kind = categoryDirections[index]
            return kind.isEmpty() || "all" == kind || kind == (if (selectedDirection == 0) "expenses" else "income")
        }

        @Suppress("unused")
        fun visibleCategories(): ArrayList<Int> {
            val visible = ArrayList<Int>()
            for (i in ids.indices) if (categoryAvailable(i)) visible.add(i)
            return visible
        }

        fun firstAvailableCategory(): Int {
            for (i in ids.indices) if (categoryAvailable(i)) return i
            return 0
        }

        fun visibleCategoryObjects(): List<CategoryStore.Category> {
            val visible = ArrayList<CategoryStore.Category>()
            val dir = if (selectedDirection == 1) "income" else "expenses"
            for (cat in loadedCategories) {
                if (cat.matchesDirection(dir)) visible.add(cat)
            }
            return visible
        }

        fun chooseCategory() {
            val available = visibleCategoryObjects()
            val holder = arrayOfNulls<AlertDialog>(1)
            val pager = CategoryPicker.createCategoryPager(
                a, available, selectedCategoryId(), selectedDirection == 1, 4, 3
            ) { cat ->
                val idx = ids.indexOf(cat.id)
                if (idx >= 0) {
                    selectedCategory = idx
                    setCategoryTitleText(selectedCategoryName())
                    renderCategories()
                    refreshCategoryIcon()
                }
                holder[0]?.dismiss()
            }
            val box = LinearLayout(a)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding(dp(a, 12), dp(a, 8), dp(a, 12), 0)
            box.addView(pager)
            holder[0] = MaterialAlertDialogBuilder(a)
                .setTitle("选择分类")
                .setView(box)
                .setNeutralButton("自定义分类") { _, _ ->
                    dialog?.dismiss()
                    SettingsActivity.start(a, SettingsActivity.PAGE_CATEGORIES)
                }
                .setNegativeButton("取消", null)
                .create()
            if (!a.isFinishing && !a.isDestroyed) holder[0]?.show()
        }

        fun renderCategories() {
            val qc = quickCategories ?: return
            qc.removeAllViews()
            if (selectedDirection == 2) {
                val transferRowGrid = LinearLayout(a)
                transferRowGrid.orientation = LinearLayout.HORIZONTAL
                transferRowGrid.setPadding(dp(a, 16), 0, dp(a, 16), 0)
                val pill = text(a, "账户互转", 13)
                pill.setTextColor(onPrimaryColor())
                pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                pill.setSingleLine(true)
                pill.ellipsize = TextUtils.TruncateAt.END
                pill.background = pillRipple(primaryColor(), 18)
                val lp = LinearLayout.LayoutParams(0, dp(a, 34), 1f)
                transferRowGrid.addView(pill, lp)
                for (s in 1 until 4) {
                    val spacer = LinearLayout.LayoutParams(0, dp(a, 34), 1f)
                    spacer.leftMargin = dp(a, 8)
                    transferRowGrid.addView(View(a), spacer)
                }
                qc.addView(transferRowGrid, LinearLayout.LayoutParams(-1, -2))
                return
            }
            val available = visibleCategoryObjects()
            val pager = CategoryPicker.createPillCategoryPager(
                a, available, selectedCategoryId(), 4, 3
            ) { cat ->
                val idx = ids.indexOf(cat.id)
                if (idx >= 0) {
                    selectedCategory = idx
                    setCategoryTitleText(selectedCategoryName())
                    refreshCategoryIcon()
                }
            }
            qc.addView(pager, LinearLayout.LayoutParams(-1, -2))
        }

        fun toggleCalculator() {
            val opCol = operatorColumn ?: return
            val sKey = saveKey ?: return
            if (opCol.visibility == View.VISIBLE) {
                if (!finishCalculation()) return
                opCol.visibility = View.GONE
                sKey.text = "保存"
            } else {
                opCol.visibility = View.VISIBLE
                sKey.text = "="
            }
        }

        fun operator(op: String) {
            try {
                if (value.isEmpty()) throw IllegalArgumentException("请先输入金额")
                if (calculationOperator.isNotEmpty() && !replaceOnDigit) {
                    if (!finishCalculation()) return
                }
                calculationLeft = BigDecimal(value)
                calculationOperator = op
                replaceOnDigit = true
            } catch (_: Exception) {
                Toast.makeText(a, "请先输入金额", Toast.LENGTH_SHORT).show()
            }
        }

        fun finishCalculation(): Boolean {
            if (calculationOperator.isEmpty()) return true
            if (replaceOnDigit) {
                Toast.makeText(a, "请输入运算金额", Toast.LENGTH_SHORT).show()
                return false
            }
            return try {
                val left = calculationLeft ?: BigDecimal.ZERO
                val right = BigDecimal(value)
                var result: BigDecimal = when (calculationOperator) {
                    "+" -> left.add(right)
                    "−" -> left.subtract(right)
                    "×" -> left.multiply(right)
                    "÷" -> {
                        if (right.signum() == 0) throw IllegalArgumentException("除数不能为零")
                        left.divide(right, 2, RoundingMode.HALF_UP)
                    }
                    else -> throw IllegalArgumentException("未知运算")
                }
                if (result.signum() < 0) throw IllegalArgumentException("金额不能为负数")
                if (result.scale() > 2) result = result.setScale(2, RoundingMode.HALF_UP)
                val rendered = result.stripTrailingZeros().toPlainString()
                if (rendered.length > 12) throw IllegalArgumentException("金额过大")
                value = rendered
                calculationLeft = null
                calculationOperator = ""
                replaceOnDigit = false
                amount.text = value
                true
            } catch (e: Exception) {
                Toast.makeText(a, e.message ?: "计算失败", Toast.LENGTH_SHORT).show()
                false
            }
        }

        fun updateDate() {
            val weekday = SimpleDateFormat("E", Locale.CHINA).format(date.time)
            dateButton.text = if (DateUtils.isToday(date.timeInMillis)) {
                "今天 $weekday"
            } else {
                SimpleDateFormat("M月d日 E", Locale.CHINA).format(date.time)
            }
        }

        fun loadCategories() {
            ids.clear()
            names.clear()
            categoryDirections.clear()
            iconKeys.clear()
            loadedCategories.clear()
            val db = Ledger(a)
            try {
                for (cat in CategoryStore.list(db.readableDatabase, "all")) {
                    loadedCategories.add(cat)
                    ids.add(cat.id)
                    names.add(cat.name)
                    categoryDirections.add(cat.direction)
                    iconKeys.add(cat.iconKey)
                }
            } finally {
                db.close()
            }
            selectedCategory = firstAvailableCategory()
        }

        fun press(key: String) {
            if (key == "保存" || key == "保存并继续") {
                if (!finishCalculation()) return
                save(key == "保存并继续")
                return
            }
            if (replaceOnDigit && key == "⌫") {
                calculationOperator = ""
                calculationLeft = null
                replaceOnDigit = false
                return
            }
            if (replaceOnDigit) {
                value = ""
                replaceOnDigit = false
            }
            when (key) {
                "清空" -> value = ""
                "⌫" -> if (value.isNotEmpty()) value = value.substring(0, value.length - 1)
                "." -> if (!value.contains(".")) value = if (value.isEmpty()) "0." else "$value."
                else -> {
                    val next = value + key
                    val dot = next.indexOf('.')
                    if (next.length <= 12 && (dot < 0 || next.length - dot - 1 <= 2)) value = next
                }
            }
            amount.text = value.ifEmpty { "0.00" }
        }

        fun save(again: Boolean) {
            try {
                if (selectedDirection != 2 && !categoryAvailable(selectedCategory)) {
                    throw IllegalArgumentException("请为当前收支类型选择分类")
                }
                val n = BigDecimal(value)
                if (n.signum() <= 0 || n.scale() > 2) {
                    throw IllegalArgumentException("请输入大于零的金额")
                }
                val b = JSONObject()
                b.put("billId", UUID.randomUUID().toString())
                b.put("transactionTime", date.timeInMillis)
                b.put("amount", n)
                b.put("remarks", note.text.toString().trim())
                b.put("isDuplicate", false)
                b.put("bookId", BookStore.getActiveBookId(a))
                BillExtras.setTagIds(b, selectedTags)
                BillExtras.setMemberId(b, selectedMemberId)
                BillExtras.setLocation(b, locationText)
                BillExtras.setHandlingFee(b, handlingFee)
                BillExtras.setImageAttachments(b, selectedAttachments)
                if (selectedDirection == 2) {
                    if (transferFromId.isEmpty() || transferToId.isEmpty() || transferFromId == transferToId) {
                        throw IllegalArgumentException("请选择两个不同的人民币普通账户")
                    }
                    b.put("transactionType", "transfer")
                    b.put("category", "transfer")
                    b.put("type", "manual_transfer")
                    b.put("transferKind", "account_transfer")
                    b.put("currency", "CNY")
                    b.put("fromAccountId", transferFromId)
                    b.put("toAccountId", transferToId)
                    b.put("accountPostingVersion", 2)
                } else {
                    val currencyCode = selectedCurrency.ifEmpty { CurrencyStore.getBaseCurrency(a) }
                    b.put("transactionType", if (selectedDirection == 0) "expenses" else "income")
                    b.put("category", selectedCategoryId())
                    b.put("merchant_name", merchant.text.toString().trim())
                    b.put("type", "manual_bill")
                    b.put("currency", currencyCode)
                    BillExtras.setPreferentialAmount(b, preferentialAmount)
                    if (selectedDirection == 0 && reimbursePending) {
                        b.put("reimburseStatus", ReimbursementStore.STATUS_PENDING)
                    }
                    if (selectedAccountId.isNotEmpty()) {
                        b.put("accountId", selectedAccountId)
                        b.put("accountPostingVersion", 1)
                    }
                }
                val toPre = prePending && selectedDirection != 2
                val db = Ledger(a)
                try {
                    if (toPre) {
                        PreStore.insert(db.writableDatabase, b)
                    } else {
                        db.insertManualBill(b)
                    }
                } finally {
                    db.close()
                }
                if (toPre && !again) {
                    Toast.makeText(
                        a,
                        if (selectedDirection == 1) "已保存至【应收款】" else "已保存至【应付款】",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                Toast.makeText(
                    a,
                    "保存失败：" + (if (value.isEmpty()) "请输入金额" else e.message),
                    Toast.LENGTH_LONG
                ).show()
                return
            }
            if (again) {
                resetCalculation()
                selectedTags.clear()
                selectedMemberId = ""
                locationText = ""
                preferentialAmount = ""
                handlingFee = ""
                reimbursePending = false
                prePending = false
                selectedAttachments.clear()
                refreshPhotoBadge()
                selectedCurrency = CurrencyStore.getBaseCurrency(a)
                refreshExtraChips()
                if (ManualEntrySettings.reset(a, "amount")) {
                    value = ""
                    amount.text = "0.00"
                }
                if (ManualEntrySettings.reset(a, "remarks")) note.setText("")
                if (ManualEntrySettings.reset(a, "merchant")) {
                    merchant.setText("")
                    refreshShop()
                }
                if (ManualEntrySettings.reset(a, "category")) {
                    selectedCategory = firstAvailableCategory()
                    setCategoryTitleText(if (selectedDirection == 2) "账户互转" else selectedCategoryName())
                    renderCategories()
                    refreshCategoryIcon()
                }
                if (ManualEntrySettings.reset(a, "accounts")) {
                    selectedAccountId = ""
                    transferFromId = ""
                    transferToId = ""
                    refreshAccount()
                    refreshTransferAccounts()
                }
                if (ManualEntrySettings.reset(a, "datetime")) {
                    date.timeInMillis = System.currentTimeMillis()
                    updateDate()
                    timeButton.text = SimpleDateFormat("HH:mm", Locale.CHINA).format(date.time)
                }
                Toast.makeText(a, "已保存", Toast.LENGTH_SHORT).show()
            } else {
                dialog?.dismiss()
            }
            try {
                changed?.run()
            } catch (_: Exception) {
                Toast.makeText(a, "账单已保存，页面刷新失败", Toast.LENGTH_LONG).show()
            }
        }

        @Throws(JSONException::class)
        fun currentTemplate(): JSONObject {
            if (value.length > 12) throw JSONException("模板金额超过记账键盘范围，请先调整金额")
            if (selectedDirection == 2 && transferFromId.isNotEmpty() && transferFromId == transferToId) {
                throw JSONException("转入和转出账户不能相同")
            }
            val t = JSONObject()
            t.put("direction", selectedDirection)
            t.put("category", selectedCategoryId())
            t.put("amount", value)
            t.put("merchant", merchant.text.toString())
            t.put("note", note.text.toString())
            t.put("accountId", selectedAccountId)
            t.put("currency", selectedCurrency)
            if (selectedDirection == 2) {
                t.put("templateVersion", 2)
                t.put("category", "transfer")
                t.put("accountId", "")
                t.put("fromAccountId", transferFromId)
                t.put("toAccountId", transferToId)
            }
            return t
        }

        fun saveTemplate() {
            if (!finishCalculation()) return
            val name = EditText(a)
            name.setSingleLine(true)
            name.hint = "模板名称"
            val prompt = MaterialAlertDialogBuilder(a)
                .setTitle("保存账单模板")
                .setView(name)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null)
                .create()
            prompt.setOnShowListener {
                prompt.getButton(-1).setOnClickListener {
                    val key = name.text.toString().trim()
                    if (key.isEmpty()) {
                        name.error = "请输入模板名称"
                        return@setOnClickListener
                    }
                    try {
                        val t = currentTemplate()
                        val prefs = a.getSharedPreferences("manual_templates", 0)
                        if (prefs.contains(key)) {
                            name.error = "名称已存在，请更换名称或编辑已有模板"
                            return@setOnClickListener
                        }
                        if (!prefs.edit().putString(key, t.toString()).commit()) {
                            throw IllegalStateException("保存失败")
                        }
                        prompt.dismiss()
                        renderTemplates()
                    } catch (e: Exception) {
                        Toast.makeText(a, "模板保存失败：" + e.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            prompt.show()
        }

        fun showTemplates() {
            val root = LinearLayout(a)
            root.orientation = LinearLayout.VERTICAL
            root.setBackgroundColor(surface())
            SystemBars.apply(root)

            val header = LinearLayout(a)
            header.gravity = Gravity.CENTER_VERTICAL
            val back = text(a, "", 20)
            icon(back, R.drawable.manual_entry_back, ink())
            back.contentDescription = "返回记账"
            back.setOnClickListener { templatesDialog?.dismiss() }
            header.addView(back, LinearLayout.LayoutParams(dp(a, 56), dp(a, 56)))
            val title = text(a, "模板", 18)
            title.setTextColor(ink())
            title.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            header.addView(title, LinearLayout.LayoutParams(0, dp(a, 56), 1f))
            val add = text(a, "＋", 28)
            add.setTextColor(ink())
            add.contentDescription = "新增模板"
            add.setOnClickListener { saveTemplate() }
            header.addView(add, LinearLayout.LayoutParams(dp(a, 48), dp(a, 56)))
            root.addView(header)

            val scroll = ScrollView(a)
            scroll.isFillViewport = true
            val tList = LinearLayout(a)
            templateList = tList
            tList.orientation = LinearLayout.VERTICAL
            tList.setPadding(dp(a, 8), dp(a, 8), dp(a, 8), dp(a, 16))
            scroll.addView(tList)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

            val tDlg = MaterialAlertDialogBuilder(a).create()
            templatesDialog = tDlg
            tDlg.setView(root, 0, 0, 0, 0)
            tDlg.setOnShowListener {
                val w = tDlg.window
                if (w != null) {
                    w.setBackgroundDrawableResource(android.R.color.transparent)
                    w.setLayout(-1, -1)
                }
            }
            renderTemplates()
            if (!a.isFinishing && !a.isDestroyed) tDlg.show()
        }

        fun renderTemplates() {
            val tList = templateList ?: return
            tList.removeAllViews()
            val all = a.getSharedPreferences("manual_templates", 0).all
            val keys = ArrayList<String>()
            for ((k, v) in all) {
                if (v is String) keys.add(k)
            }
            keys.sort()
            if (keys.isEmpty()) {
                val empty = LinearLayout(a)
                empty.orientation = LinearLayout.VERTICAL
                empty.gravity = Gravity.CENTER
                empty.setPadding(dp(a, 16), dp(a, 48), dp(a, 16), dp(a, 48))
                val image = LottieAnimationView(a)
                image.setAnimation("reference_puzzle.json")
                image.repeatCount = LottieDrawable.INFINITE
                empty.addView(image, LinearLayout.LayoutParams(dp(a, 180), dp(a, 180)))
                image.playAnimation()
                val message = text(a, "日常交易可以通过模板来快捷记账哦", 13)
                message.setTextColor(muted())
                empty.addView(message)
                tList.addView(empty)
                return
            }
            for (key in keys) {
                val t: JSONObject = try {
                    JSONObject(all[key] as String)
                } catch (_: Exception) {
                    continue
                }
                val row = LinearLayout(a)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), dp(a, 8))
                row.minimumHeight = dp(a, 56)
                row.background = pillRipple(surfaceLow(), 16)
                val info = LinearLayout(a)
                info.orientation = LinearLayout.VERTICAL
                val name = text(a, key, 14)
                name.setTextColor(ink())
                name.gravity = Gravity.START
                info.addView(name)
                val categoryIndex = ids.indexOf(t.optString("category"))
                var subtitle = if (t.optInt("direction") == 2) {
                    "转账 · " + transferAccountName(t.optString("fromAccountId"), "待选择") +
                        " → " + transferAccountName(t.optString("toAccountId"), "待选择")
                } else {
                    (if (t.optInt("direction") == 1) "收入" else "支出") + " · " +
                        (if (categoryIndex >= 0) names[categoryIndex] else "其他")
                }
                subtitle += if (t.optString("amount").isEmpty()) "" else " · " + t.optString("amount")
                val sub = text(a, subtitle, 12)
                sub.gravity = Gravity.START
                sub.setTextColor(muted())
                info.addView(sub)
                row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

                val edit = button("编辑", 13, primaryColor(), surfaceHigh(), 20)
                edit.setPadding(dp(a, 12), 0, dp(a, 12), 0)
                edit.setOnClickListener { editTemplate(key) }
                row.addView(edit, LinearLayout.LayoutParams(-2, dp(a, 36)))

                row.setOnClickListener {
                    try {
                        loadTemplate(
                            JSONObject(a.getSharedPreferences("manual_templates", 0).all[key] as String)
                        )
                        templatesDialog?.dismiss()
                    } catch (_: Exception) {
                        Toast.makeText(a, "模板读取失败", Toast.LENGTH_SHORT).show()
                    }
                }
                val rp = LinearLayout.LayoutParams(-1, -2)
                rp.bottomMargin = dp(a, 4)
                tList.addView(row, rp)
            }
        }

        fun loadTemplate(t: JSONObject) {
            val mode = BigDecimal(t.optString("direction", "-1")).intValueExact()
            if (mode !in 0..2) throw IllegalArgumentException("模板类型不受支持")
            if (mode == 2 && t.optInt("templateVersion", -1) != 2) {
                throw IllegalArgumentException("转账模板版本不受支持")
            }
            val templateAmount = t.optString("amount")
            if (templateAmount.isNotEmpty() &&
                (templateAmount.length > 12 || !templateAmount.matches(Regex("[0-9]{1,10}(\\.[0-9]{0,2})?")))
            ) {
                throw IllegalArgumentException("模板金额格式无效")
            }
            resetCalculation()
            selectedDirection = mode
            refreshTabs()
            val idx = ids.indexOf(t.optString("category"))
            selectedCategory = max(0, idx)
            if (mode != 2 && (idx < 0 || !categoryAvailable(selectedCategory))) {
                selectedCategory = firstAvailableCategory()
                Toast.makeText(a, "模板原分类不存在或不适用于当前类型，已选择其他", Toast.LENGTH_LONG).show()
            }
            setCategoryTitleText(if (mode == 2) "账户互转" else selectedCategoryName())
            renderCategories()
            refreshCategoryIcon()
            selectedAccountId = t.optString("accountId", "")
            refreshAccount()
            transferFromId = t.optString("fromAccountId", "")
            transferToId = t.optString("toAccountId", "")
            refreshTransferAccounts()
            val templateCurrency = t.optString("currency", "")
            selectedCurrency = templateCurrency.ifEmpty { CurrencyStore.getBaseCurrency(a) }
            selectedAttachments.clear()
            refreshPhotoBadge()
            refreshExtraChips()
            value = templateAmount
            amount.text = value.ifEmpty { "0.00" }
            merchant.setText(t.optString("merchant"))
            refreshShop()
            note.setText(t.optString("note"))
        }

        fun editTemplate(original: String) {
            val prefs = a.getSharedPreferences("manual_templates", 0)
            val data: JSONObject = try {
                JSONObject(prefs.getString(original, "") ?: "")
            } catch (_: Exception) {
                Toast.makeText(a, "模板读取失败", Toast.LENGTH_SHORT).show()
                return
            }
            if (data.optInt("direction", -1) == 2) {
                editTransferTemplate(original, data)
                return
            }
            val form = LinearLayout(a)
            form.orientation = LinearLayout.VERTICAL
            form.setPadding(dp(a, 20), 0, dp(a, 20), 0)
            val name = EditText(a)
            val amountInput = EditText(a)
            val merchantInput = EditText(a)
            val remarkInput = EditText(a)
            name.setSingleLine(true)
            name.hint = "模板名称"
            name.setText(original)
            amountInput.setSingleLine(true)
            amountInput.hint = "金额（可留空）"
            amountInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            amountInput.setText(data.optString("amount"))
            merchantInput.setSingleLine(true)
            merchantInput.hint = "商户"
            merchantInput.setText(data.optString("merchant"))
            remarkInput.setSingleLine(true)
            remarkInput.hint = "备注"
            remarkInput.setText(data.optString("note"))
            form.addView(name)

            val directionField = Spinner(a)
            directionField.adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, arrayOf("支出", "收入"))
            directionField.setSelection(if (data.optInt("direction") == 1) 1 else 0)
            form.addView(directionField)

            val categoryLabels = ArrayList(names)
            val categoryIds = ArrayList(ids)
            val originalCategory = data.optString("category", "other")
            var initialCategory = categoryIds.indexOf(originalCategory)
            if (initialCategory < 0) {
                categoryIds.add(originalCategory)
                categoryLabels.add("原分类：$originalCategory")
                initialCategory = categoryIds.size - 1
            }
            val categoryField = Spinner(a)
            categoryField.adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, categoryLabels)
            categoryField.setSelection(initialCategory)
            form.addView(categoryField)
            form.addView(amountInput)
            form.addView(merchantInput)
            form.addView(remarkInput)
            val formScroll = ScrollView(a)
            formScroll.addView(form)

            val edit = MaterialAlertDialogBuilder(a)
                .setTitle("编辑模板")
                .setView(formScroll)
                .setNegativeButton("取消", null)
                .setNeutralButton("删除", null)
                .setPositiveButton("保存", null)
                .create()
            edit.setOnShowListener {
                edit.getButton(-3).setOnClickListener {
                    MaterialAlertDialogBuilder(a)
                        .setMessage("删除这个模板？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除") { _, _ ->
                            if (prefs.edit().remove(original).commit()) {
                                edit.dismiss()
                                renderTemplates()
                            } else {
                                Toast.makeText(a, "删除失败", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                }
                edit.getButton(-1).setOnClickListener {
                    try {
                        val key = name.text.toString().trim()
                        val amountText = amountInput.text.toString().trim()
                        if (key.isEmpty()) {
                            name.error = "请输入模板名称"
                            return@setOnClickListener
                        }
                        if (key != original && prefs.contains(key)) {
                            name.error = "名称已存在"
                            return@setOnClickListener
                        }
                        if (amountText.isNotEmpty()) {
                            val amountValue = BigDecimal(amountText)
                            if (amountValue.signum() < 0 || amountValue.scale() > 2 || amountText.length > 12) {
                                throw IllegalArgumentException("金额需为非负数，最多两位小数")
                            }
                        }
                        val categoryIndex = categoryField.selectedItemPosition
                        val directionIndex = directionField.selectedItemPosition
                        if (categoryIndex < 0 || categoryIndex >= categoryIds.size) {
                            throw IllegalArgumentException("请选择分类")
                        }
                        if (categoryIndex < categoryDirections.size) {
                            val kind = categoryDirections[categoryIndex]
                            val direction = if (directionIndex == 1) "income" else "expenses"
                            if (kind.isNotEmpty() && kind != "all" && kind != direction) {
                                throw IllegalArgumentException("分类不适用于所选收支类型")
                            }
                        }
                        data.put("direction", if (directionIndex == 1) 1 else 0)
                        data.put("category", categoryIds[categoryIndex])
                        data.put("amount", amountText)
                        data.put("merchant", merchantInput.text.toString())
                        data.put("note", remarkInput.text.toString())
                        val writer = prefs.edit().putString(key, data.toString())
                        if (key != original) writer.remove(original)
                        if (!writer.commit()) throw IllegalStateException("保存失败")
                        edit.dismiss()
                        renderTemplates()
                    } catch (e: Exception) {
                        Toast.makeText(a, "模板保存失败：" + e.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            edit.show()
        }

        fun editTransferTemplate(original: String, data: JSONObject) {
            val prefs = a.getSharedPreferences("manual_templates", 0)
            val form = LinearLayout(a)
            form.orientation = LinearLayout.VERTICAL
            form.setPadding(dp(a, 20), 0, dp(a, 20), 0)

            val name = EditText(a)
            val amountInput = EditText(a)
            val remark = EditText(a)
            name.setSingleLine(true)
            name.hint = "模板名称"
            name.setText(original)
            amountInput.setSingleLine(true)
            amountInput.hint = "转账金额（可留空）"
            amountInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            amountInput.setText(data.optString("amount"))
            remark.setSingleLine(true)
            remark.hint = "备注"
            remark.setText(data.optString("note"))
            form.addView(name)
            form.addView(amountInput)

            val selected = arrayOf(data.optString("fromAccountId"), data.optString("toAccountId"))
            val from = text(a, "", 14)
            val to = text(a, "", 14)
            from.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            to.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            val refresh = Runnable {
                from.text = "转出账户  " + transferAccountName(selected[0], "每次选择") + "  ›"
                to.text = "转入账户  " + transferAccountName(selected[1], "每次选择") + "  ›"
            }
            refresh.run()
            form.addView(from, LinearLayout.LayoutParams(-1, dp(a, 52)))
            form.addView(to, LinearLayout.LayoutParams(-1, dp(a, 52)))

            for (side in 0 until 2) {
                (if (side == 0) from else to).setOnClickListener {
                    val accountIds = ArrayList<String>()
                    val labels = ArrayList<String>()
                    accountIds.add("")
                    labels.add("每次选择")
                    val ledger = Ledger(a)
                    try {
                        val db = ledger.writableDatabase
                        AccountProfiles.ensure(db)
                        db.rawQuery(
                            "SELECT a.id,a.name FROM asset_accounts a " +
                                "JOIN account_profiles p ON p.account_id=a.id " +
                                "WHERE p.account_type='normal' AND p.currency='CNY' ORDER BY a.sort_order,a.rowid",
                            null
                        ).use { c ->
                            while (c.moveToNext()) {
                                accountIds.add(c.getString(0))
                                labels.add(c.getString(1))
                            }
                        }
                    } catch (_: Exception) {
                        Toast.makeText(a, "账户读取失败", Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    } finally {
                        ledger.close()
                    }
                    MaterialAlertDialogBuilder(a)
                        .setTitle(if (side == 0) "模板转出账户" else "模板转入账户")
                        .setSingleChoiceItems(
                            labels.toTypedArray(),
                            max(0, accountIds.indexOf(selected[side]))
                        ) { d, i ->
                            selected[side] = accountIds[i]
                            refresh.run()
                            d.dismiss()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            }
            form.addView(remark)
            val tip = text(a, "模板不会立即转账；使用时仍需核对两个不同的人民币普通账户和金额。", 12)
            form.addView(tip)
            val scroll = ScrollView(a)
            scroll.addView(form)

            val edit = MaterialAlertDialogBuilder(a)
                .setTitle("编辑转账模板")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .setNeutralButton("删除", null)
                .setPositiveButton("保存", null)
                .create()
            edit.setOnShowListener {
                edit.getButton(-3).setOnClickListener {
                    MaterialAlertDialogBuilder(a)
                        .setMessage("删除这个模板？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除") { _, _ ->
                            if (prefs.edit().remove(original).commit()) {
                                edit.dismiss()
                                renderTemplates()
                            } else {
                                Toast.makeText(a, "删除失败", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                }
                edit.getButton(-1).setOnClickListener {
                    try {
                        val key = name.text.toString().trim()
                        val valueStr = amountInput.text.toString().trim()
                        if (key.isEmpty() || key.length > 100) {
                            throw IllegalArgumentException("模板名称须为1–100字")
                        }
                        if (key != original && prefs.contains(key)) {
                            throw IllegalArgumentException("模板名称已存在")
                        }
                        if (valueStr.isNotEmpty() &&
                            (!valueStr.matches(Regex("[0-9]{1,10}(\\.[0-9]{0,2})?")) || valueStr.length > 12)
                        ) {
                            throw IllegalArgumentException("金额最多两位小数，不能超过记账键盘范围")
                        }
                        if (selected[0].isNotEmpty() && selected[0] == selected[1]) {
                            throw IllegalArgumentException("转入和转出账户不能相同")
                        }
                        data.put("templateVersion", 2)
                            .put("direction", 2)
                            .put("category", "transfer")
                            .put("amount", valueStr)
                            .put("fromAccountId", selected[0])
                            .put("toAccountId", selected[1])
                            .put("note", remark.text.toString())
                        val writer = prefs.edit().putString(key, data.toString())
                        if (key != original) writer.remove(original)
                        if (!writer.commit()) throw IllegalStateException("模板保存失败")
                        edit.dismiss()
                        renderTemplates()
                    } catch (error: Exception) {
                        Toast.makeText(a, error.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            edit.show()
        }
    }
}
