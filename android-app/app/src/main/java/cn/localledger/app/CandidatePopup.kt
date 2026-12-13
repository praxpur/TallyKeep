package cn.localledger.app

import android.app.KeyguardManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Half-screen floating confirmation sheet shown after payment/notification capture. */
object CandidatePopup {
    private val MAIN = Handler(Looper.getMainLooper())
    private var manager: WindowManager? = null
    private var active: View? = null
    private var owner: Context? = null

    private fun dp(c: Context, n: Int): Int =
        (n * c.resources.displayMetrics.density).roundToInt()

    private fun rounded(color: Int, radiusPx: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = radiusPx.toFloat()
        return d
    }

    private fun sheetBackground(color: Int, topRadiusPx: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        val r = topRadiusPx.toFloat()
        d.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        return d
    }

    private fun outlinedRounded(
        fillColor: Int,
        strokeColor: Int,
        strokePx: Int,
        radiusPx: Int
    ): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(fillColor)
        d.setStroke(strokePx, strokeColor)
        d.cornerRadius = radiusPx.toFloat()
        return d
    }

    private fun text(c: Context, value: String, size: Int, color: Int, bold: Boolean): TextView {
        val t = TextView(c)
        t.text = value
        t.textSize = size.toFloat()
        t.setTextColor(color)
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.isSingleLine = true
        t.ellipsize = TextUtils.TruncateAt.END
        return t
    }

    @JvmStatic
    fun show(c: Context?, accessibility: Boolean, id: String?) {
        if (c == null || id == null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post { show(c, accessibility, id) }
            return
        }
        val keyguard = c.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if ((keyguard != null && keyguard.isKeyguardLocked) || AppLock.isLocked()) return
        if (!accessibility && !Settings.canDrawOverlays(c)) return

        val amount: String
        val direction: String
        val status: String
        val source: String
        val merchant: String
        val categoryId: String
        val categoryReason: String
        val paymentMethod: String
        val duplicate: String
        val txTime: Long
        val categories: List<CategoryStore.Category>
        val categoryMap: Map<String, CategoryStore.Category>
        val accounts: List<AccountMatcher.AccountOption>
        val matchedAccountId: String
        val remarkSuggestions: List<String>

        val db = Ledger(c)
        try {
            val rdb = db.readableDatabase
            rdb.rawQuery(
                "SELECT amount,direction,status,source,merchant,category,category_reason,payment_method,possible_duplicate,time FROM candidates WHERE id=?",
                arrayOf(id)
            ).use { cur ->
                if (!cur.moveToFirst()) return
                amount = cur.getString(0)
                direction = cur.getString(1)
                status = cur.getString(2) ?: ""
                source = cur.getString(3) ?: ""
                merchant = cur.getString(4) ?: ""
                categoryId = cur.getString(5) ?: "other"
                categoryReason = cur.getString(6) ?: ""
                paymentMethod = cur.getString(7) ?: ""
                duplicate = cur.getString(8) ?: ""
                txTime = cur.getLong(9)
            }
            val incoming = "income" == direction
            categories = CategoryStore.list(rdb, if (incoming) "income" else "expenses")
            categoryMap = CategoryStore.byId(rdb)
            accounts = AccountMatcher.loadCnyAccounts(rdb)
            matchedAccountId = AccountMatcher.resolveAccountId(c, rdb, paymentMethod, source)
            remarkSuggestions = RemarkHistoryHelper.querySuggestions(rdb, "", 6)
        } catch (_: Exception) {
            return
        } finally {
            db.close()
        }

        dismiss()

        val dark =
            (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val incoming = "income" == direction

        val sheetBg = if (dark) 0xFF101418.toInt() else 0xFFF8F9FF.toInt()
        val cardBg = if (dark) 0xFF191C20.toInt() else 0xFFF2F3F9.toInt()
        val chipBg = if (dark) 0xFF272A2F.toInt() else 0xFFE6E8EE.toInt()
        val stroke = if (dark) 0xFF42474E.toInt() else 0xFFC3C7CF.toInt()
        val divider = if (dark) 0xFF2F3237.toInt() else 0xFFE1E2E8.toInt()
        val ink = if (dark) 0xFFE1E2E8.toInt() else 0xFF191C20.toInt()
        val muted = if (dark) 0xFFC3C7CF.toInt() else 0xFF42474E.toInt()
        val accent = if (dark) 0xFFA0CAFD.toInt() else 0xFF35618E.toInt()
        val onAccent = if (dark) 0xFF003258.toInt() else 0xFFFFFFFF.toInt()
        val primaryContainer = if (dark) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()
        val onPrimaryContainer = if (dark) 0xFFD1E4FF.toInt() else 0xFF184974.toInt()
        val amountColor =
            if (incoming) {
                if (dark) 0xFF5DD4B1.toInt() else 0xFF0D7A5F.toInt()
            } else {
                if (dark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()
            }
        val badgeBg =
            if (incoming) {
                if (dark) 0xFF005049.toInt() else 0xFFD6EEEB.toInt()
            } else {
                if (dark) 0xFF8C1D18.toInt() else 0xFFF9DEDC.toInt()
            }
        val badgeFg =
            if (incoming) {
                if (dark) 0xFF4DDAC8.toInt() else 0xFF006A60.toInt()
            } else {
                if (dark) 0xFFF2B8B5.toInt() else 0xFFB3261E.toInt()
            }

        val initialCatId = if (categoryId.isEmpty()) "other" else categoryId
        val initialCatName = CategoryStore.displayName(categoryMap, initialCatId)
        val selectedCategory = arrayOf(initialCatId)
        val selectedAccountId = arrayOf(matchedAccountId)

        val dm = c.resources.displayMetrics

        val overlayRoot = object : FrameLayout(c) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismiss()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        overlayRoot.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                dismiss()
                true
            } else {
                if (event.action == MotionEvent.ACTION_UP) v.performClick()
                false
            }
        }

        val sheet = LinearLayout(c)
        sheet.orientation = LinearLayout.VERTICAL
        sheet.background = sheetBackground(sheetBg, dp(c, 28))
        sheet.elevation = dp(c, 16).toFloat()
        sheet.contentDescription = "拾账：半屏记账确认面板"

        // Drag handle
        val handle = View(c)
        handle.background = rounded(stroke, dp(c, 2))
        val hlp = LinearLayout.LayoutParams(dp(c, 32), dp(c, 4))
        hlp.gravity = Gravity.CENTER_HORIZONTAL
        hlp.topMargin = dp(c, 10)
        hlp.bottomMargin = dp(c, 6)
        sheet.addView(handle, hlp)

        // Header row: category icon + merchant/meta + amount + close
        val header = LinearLayout(c)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(c, 18), dp(c, 4), dp(c, 14), dp(c, 12))

        val icon = ImageView(c)
        icon.setImageResource(CategoryStore.iconResource(categoryMap, initialCatId, incoming))
        icon.imageTintList = ColorStateList.valueOf(badgeFg)
        icon.background = rounded(badgeBg, dp(c, 19))
        icon.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8))
        header.addView(icon, LinearLayout.LayoutParams(dp(c, 38), dp(c, 38)))

        val titleCol = LinearLayout(c)
        titleCol.orientation = LinearLayout.VERTICAL
        val titleStr =
            if (merchant.isNotEmpty()) merchant else "$source · ${if (incoming) "收入" else "支出"}"
        val titleView = text(c, titleStr, 16, ink, true)
        titleCol.addView(titleView)

        val dateStr = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(txTime))
        val subStr =
            "$source · " +
                (if (status.isEmpty()) (if (incoming) "收入" else "支出") else status) +
                " · $dateStr" +
                (if (duplicate.isEmpty()) "" else " · ⚠ 疑似重复")
        val subView = text(c, subStr, 12, if (duplicate.isEmpty()) muted else amountColor, false)
        val slp = LinearLayout.LayoutParams(-1, -2)
        slp.topMargin = dp(c, 2)
        titleCol.addView(subView, slp)

        val tclp = LinearLayout.LayoutParams(0, -2, 1f)
        tclp.leftMargin = dp(c, 12)
        tclp.rightMargin = dp(c, 8)
        header.addView(titleCol, tclp)

        val amountView = text(c, (if (incoming) "+" else "−") + "¥$amount", 20, amountColor, true)
        header.addView(amountView)

        val closeBtn = text(c, "×", 22, muted, false)
        closeBtn.gravity = Gravity.CENTER
        closeBtn.setPadding(dp(c, 10), dp(c, 4), dp(c, 4), dp(c, 4))
        closeBtn.contentDescription = "关闭面板"
        closeBtn.setOnClickListener { dismiss() }
        header.addView(closeBtn)
        sheet.addView(header)

        val topDivider = View(c)
        topDivider.setBackgroundColor(divider)
        sheet.addView(topDivider, LinearLayout.LayoutParams(-1, max(1, dp(c, 1) / 2)))

        // Scrollable body
        val scroll = ScrollView(c)
        scroll.isVerticalScrollBarEnabled = false
        val body = LinearLayout(c)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 12))

        // Category label + reason
        val catTitleRow = LinearLayout(c)
        catTitleRow.orientation = LinearLayout.HORIZONTAL
        catTitleRow.gravity = Gravity.CENTER_VERTICAL
        val catHeader = text(c, "分类：$initialCatName", 13, accent, true)
        catTitleRow.addView(catHeader, LinearLayout.LayoutParams(-2, -2))
        if (categoryReason.isNotEmpty()) {
            val reasonView = text(c, "  ($categoryReason)", 11, muted, false)
            catTitleRow.addView(reasonView, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val cthp = LinearLayout.LayoutParams(-1, -2)
        cthp.bottomMargin = dp(c, 6)
        body.addView(catTitleRow, cthp)

        // Category 4-column grid (pure LinearLayout, safe in Service WindowManager)
        val catCard = LinearLayout(c)
        catCard.orientation = LinearLayout.VERTICAL
        catCard.background = rounded(cardBg, dp(c, 16))
        catCard.setPadding(dp(c, 6), dp(c, 6), dp(c, 6), dp(c, 6))
        catCard.addView(
            CategoryPicker.createCategoryGrid(
                c,
                categories,
                initialCatId,
                incoming,
                4
            ) { cat ->
                selectedCategory[0] = cat.id
                catHeader.text = "分类：${cat.name}"
                icon.setImageResource(
                    ReferenceCategoryIcon.resource(cat.iconKey, cat.name, incoming)
                )
            }
        )
        body.addView(catCard)

        // Account selector row + inline expandable list
        val accountCard = LinearLayout(c)
        accountCard.orientation = LinearLayout.VERTICAL
        accountCard.background = rounded(cardBg, dp(c, 16))
        val aclp = LinearLayout.LayoutParams(-1, -2)
        aclp.topMargin = dp(c, 10)

        val accountRow = LinearLayout(c)
        accountRow.orientation = LinearLayout.HORIZONTAL
        accountRow.gravity = Gravity.CENTER_VERTICAL
        accountRow.minimumHeight = dp(c, 48)
        accountRow.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10))
        accountRow.addView(
            text(c, if (incoming) "收款账户" else "付款账户", 13, muted, false),
            LinearLayout.LayoutParams(-2, -2)
        )
        val accountValue = text(c, "", 14, ink, false)
        accountValue.gravity = Gravity.END
        accountRow.addView(accountValue, LinearLayout.LayoutParams(0, -2, 1f))
        accountCard.addView(accountRow)

        val accountList = LinearLayout(c)
        accountList.orientation = LinearLayout.VERTICAL
        accountList.visibility = View.GONE
        accountList.setPadding(dp(c, 10), 0, dp(c, 10), dp(c, 8))
        accountCard.addView(accountList)

        val rememberAccount = CheckBox(c)
        rememberAccount.text = "记住此支付方式的关联账户（$paymentMethod）"
        rememberAccount.textSize = 12f
        rememberAccount.setTextColor(muted)
        rememberAccount.buttonTintList = ColorStateList.valueOf(accent)

        val refreshAccountUi = Runnable {
            val opt = AccountMatcher.findById(accounts, selectedAccountId[0])
            accountValue.text = if (opt != null) "${opt.displayLabel()}  ▾" else "不关联账户  ▾"
            rememberAccount.isEnabled = paymentMethod.isNotEmpty() && opt != null
            if (opt == null) rememberAccount.isChecked = false
        }
        refreshAccountUi.run()

        val buildAccountList = arrayOfNulls<Runnable>(1)
        buildAccountList[0] = Runnable {
            accountList.removeAllViews()
            addInlineAccountChoice(
                c,
                accountList,
                "不关联账户",
                selectedAccountId[0].isEmpty(),
                ink,
                primaryContainer,
                onPrimaryContainer
            ) {
                selectedAccountId[0] = ""
                refreshAccountUi.run()
                accountList.visibility = View.GONE
            }
            for (opt in accounts) {
                addInlineAccountChoice(
                    c,
                    accountList,
                    opt.displayLabel(),
                    opt.id == selectedAccountId[0],
                    ink,
                    primaryContainer,
                    onPrimaryContainer
                ) {
                    selectedAccountId[0] = opt.id
                    refreshAccountUi.run()
                    accountList.visibility = View.GONE
                }
            }
        }

        accountRow.setOnClickListener {
            if (accountList.visibility == View.VISIBLE) {
                accountList.visibility = View.GONE
            } else {
                buildAccountList[0]?.run()
                accountList.visibility = View.VISIBLE
            }
        }
        body.addView(accountCard, aclp)

        // Remark input
        val remarkBox = LinearLayout(c)
        remarkBox.orientation = LinearLayout.VERTICAL
        remarkBox.background = rounded(cardBg, dp(c, 16))
        remarkBox.setPadding(dp(c, 14), dp(c, 4), dp(c, 14), dp(c, 4))
        val remarkInput = EditText(c)
        remarkInput.background = null
        remarkInput.hint = "添加账单备注（选填）..."
        remarkInput.setHintTextColor(muted)
        remarkInput.setTextColor(ink)
        remarkInput.textSize = 14f
        remarkInput.inputType = InputType.TYPE_CLASS_TEXT
        remarkInput.isSingleLine = true
        remarkBox.addView(remarkInput, LinearLayout.LayoutParams(-1, dp(c, 42)))
        val rbp = LinearLayout.LayoutParams(-1, -2)
        rbp.topMargin = dp(c, 10)
        body.addView(remarkBox, rbp)

        if (remarkSuggestions.isNotEmpty()) {
            val suggestScroll = HorizontalScrollView(c)
            suggestScroll.isHorizontalScrollBarEnabled = false
            val chipsRow = LinearLayout(c)
            chipsRow.orientation = LinearLayout.HORIZONTAL
            for (i in remarkSuggestions.indices) {
                val s = remarkSuggestions[i]
                val chip = text(c, s, 12, muted, false)
                chip.background = rounded(chipBg, dp(c, 14))
                chip.setPadding(dp(c, 10), dp(c, 5), dp(c, 10), dp(c, 5))
                chip.setOnClickListener {
                    remarkInput.setText(s)
                    remarkInput.setSelection(s.length)
                }
                val cp = LinearLayout.LayoutParams(-2, -2)
                if (i > 0) cp.leftMargin = dp(c, 6)
                chipsRow.addView(chip, cp)
            }
            suggestScroll.addView(chipsRow)
            val ssp = LinearLayout.LayoutParams(-1, -2)
            ssp.topMargin = dp(c, 8)
            body.addView(suggestScroll, ssp)
        }

        // Remember options
        val rememberCategory = CheckBox(c)
        rememberCategory.text = "记住此商户分类" + (if (merchant.isEmpty()) "" else "（$merchant）")
        rememberCategory.textSize = 12f
        rememberCategory.setTextColor(muted)
        rememberCategory.buttonTintList = ColorStateList.valueOf(accent)
        rememberCategory.isEnabled = merchant.isNotEmpty() && !status.contains("退款")
        val rcp = LinearLayout.LayoutParams(-1, -2)
        rcp.topMargin = dp(c, 6)
        body.addView(rememberCategory, rcp)

        if (paymentMethod.isNotEmpty()) {
            val rap = LinearLayout.LayoutParams(-1, -2)
            rap.topMargin = dp(c, 2)
            body.addView(rememberAccount, rap)
        }

        scroll.addView(body)
        val maxBodyHeight = max(dp(c, 220), (dm.heightPixels * 0.42f).roundToInt())
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, maxBodyHeight))

        // Bottom action bar
        val botDivider = View(c)
        botDivider.setBackgroundColor(divider)
        sheet.addView(botDivider, LinearLayout.LayoutParams(-1, max(1, dp(c, 1) / 2)))

        val footer = LinearLayout(c)
        footer.orientation = LinearLayout.HORIZONTAL
        footer.gravity = Gravity.CENTER_VERTICAL
        footer.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 16))

        val discardBtn = text(c, "忽略", 14, badgeFg, true)
        discardBtn.gravity = Gravity.CENTER
        discardBtn.background = outlinedRounded(sheetBg, stroke, dp(c, 1), dp(c, 22))
        discardBtn.setPadding(dp(c, 14), dp(c, 11), dp(c, 14), dp(c, 11))
        discardBtn.setOnClickListener {
            val l = Ledger(c)
            try {
                l.writableDatabase.delete("candidates", "id=?", arrayOf(id))
            } catch (_: Exception) {
            } finally {
                l.close()
            }
            dismiss()
        }
        footer.addView(discardBtn, LinearLayout.LayoutParams(0, -2, 0.8f))

        val laterBtn = text(c, "稍后", 14, muted, true)
        laterBtn.gravity = Gravity.CENTER
        laterBtn.background = rounded(chipBg, dp(c, 22))
        laterBtn.setPadding(dp(c, 14), dp(c, 11), dp(c, 14), dp(c, 11))
        laterBtn.setOnClickListener { dismiss() }
        val lbp = LinearLayout.LayoutParams(0, -2, 0.8f)
        lbp.leftMargin = dp(c, 8)
        footer.addView(laterBtn, lbp)

        val confirmBtn = text(c, "确认入账", 14, onAccent, true)
        confirmBtn.gravity = Gravity.CENTER
        confirmBtn.background = rounded(accent, dp(c, 22))
        confirmBtn.setPadding(dp(c, 16), dp(c, 11), dp(c, 16), dp(c, 11))
        confirmBtn.setOnClickListener {
            val l = Ledger(c)
            try {
                l.confirm(
                    id,
                    selectedCategory[0],
                    rememberCategory.isChecked,
                    selectedAccountId[0],
                    remarkInput.text.toString(),
                    rememberAccount.isChecked
                )
                LedgerWidgets.refreshAllAsync(c)
                Toast.makeText(c, "已入账 ¥$amount", Toast.LENGTH_SHORT).show()
                dismiss()
            } catch (e: Exception) {
                Toast.makeText(c, "入账失败：${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                l.close()
            }
        }
        val cbp = LinearLayout.LayoutParams(0, -2, 1.4f)
        cbp.leftMargin = dp(c, 8)
        footer.addView(confirmBtn, cbp)

        sheet.addView(footer)
        overlayRoot.addView(sheet, FrameLayout.LayoutParams(-1, -2))

        try {
            val wm = c.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
            val type =
                if (accessibility) {
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                } else {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                }
            var flags =
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_DIM_BEHIND
            if (AppLock.isEnabled(c)) flags = flags or WindowManager.LayoutParams.FLAG_SECURE

            val width = min(dm.widthPixels, dp(c, 520))
            val p = WindowManager.LayoutParams(
                width,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                flags,
                PixelFormat.TRANSLUCENT
            )
            p.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            p.dimAmount = 0.45f
            @Suppress("DEPRECATION")
            p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            p.windowAnimations = android.R.style.Animation_InputMethod
            wm.addView(overlayRoot, p)
            manager = wm
            active = overlayRoot
            owner = c
        } catch (error: RuntimeException) {
            Log.w("PaymentCapture", "popup failed", error)
            dismiss()
        }
    }

    private fun addInlineAccountChoice(
        c: Context,
        container: LinearLayout,
        label: String,
        selected: Boolean,
        ink: Int,
        selectedBg: Int,
        selectedFg: Int,
        onClick: Runnable
    ) {
        val row = text(
            c,
            (if (selected) "✓  " else "    ") + label,
            13,
            if (selected) selectedFg else ink,
            selected
        )
        row.setPadding(dp(c, 12), dp(c, 9), dp(c, 12), dp(c, 9))
        if (selected) {
            row.background = rounded(selectedBg, dp(c, 10))
        }
        row.setOnClickListener { onClick.run() }
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.topMargin = dp(c, 2)
        container.addView(row, lp)
    }

    @JvmStatic
    fun dismissOwned(c: Context) {
        if (owner === c) dismiss()
    }

    private fun dismiss() {
        val v = active
        val wm = manager
        if (v != null && wm != null) {
            try {
                wm.removeView(v)
            } catch (_: RuntimeException) {
            }
        }
        active = null
        manager = null
        owner = null
    }
}
