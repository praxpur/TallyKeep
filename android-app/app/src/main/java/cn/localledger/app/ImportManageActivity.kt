@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen management activity for third-party bill import mappings (account & category)
 * and WeChat / Alipay CSV file preview & one-tap import.
 */
class ImportManageActivity : Activity() {

    private class AccountOption(val id: String, val name: String, val group: String) {
        override fun toString(): String = if (group.isEmpty()) name else "$name ($group)"
    }

    private var ui: SettingsUi? = null
    private var ledger: Ledger? = null
    private var tab = TAB_IMPORT_CSV
    private var scroll: ScrollView? = null
    private lateinit var body: LinearLayout
    private val tabViews = arrayOfNulls<TextView>(3)
    private var pausedSinceCreate = false

    private var lastParse: BillImportMapper.ParseResult? = null
    private var lastFileName = ""
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        ledger = Ledger(this)
        tab = savedInstanceState?.getInt(EXTRA_TAB, TAB_IMPORT_CSV)
            ?: intent.getIntExtra(EXTRA_TAB, TAB_IMPORT_CSV)
        if (tab < TAB_ACCOUNTS || tab > TAB_IMPORT_CSV) tab = TAB_IMPORT_CSV
        initShell()
        renderContent(0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(EXTRA_TAB, tab)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        pausedSinceCreate = true
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (pausedSinceCreate) {
            pausedSinceCreate = false
            renderContent(0)
        }
    }

    override fun onDestroy() {
        ledger?.close()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_OPEN_CSV && resultCode == RESULT_OK && data?.data != null) {
            parseCsvUri(data.data!!)
        }
    }

    private fun initShell() {
        val sUi = SettingsUi.create(this)
        ui = sUi
        val root = sUi.applyWindow()
        setContentView(root)
        root.addView(sUi.toolbar("第三方账单导入") { finish() })

        val tabHost = tabBar()
        val tp = LinearLayout.LayoutParams(-1, -2)
        tp.setMargins(sUi.dp(12f), sUi.dp(6f), sUi.dp(12f), sUi.dp(8f))
        root.addView(tabHost, tp)

        val sc = ScrollView(this)
        scroll = sc
        body = sUi.col()
        sUi.pad(body, 12, 4, 12, 24)
        sc.addView(body)
        root.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun tabBar(): LinearLayout {
        val sUi = ui!!
        val holder = sUi.row()
        val bg = GradientDrawable()
        bg.setColor(sUi.surface)
        bg.cornerRadius = sUi.dp(20f).toFloat()
        holder.background = bg
        sUi.pad(holder, 4, 4, 4, 4)

        val titles = arrayOf("账户映射", "分类映射", "账单文件导入")
        for (i in titles.indices) {
            val target = i
            val item = sUi.label(titles[i], 13, sUi.muted, false)
            item.gravity = Gravity.CENTER
            sUi.pad(item, 8, 0, 8, 0)
            item.setOnClickListener {
                if (tab != target) {
                    val dir = if (target > tab) 1 else -1
                    tab = target
                    renderContent(dir)
                }
            }
            tabViews[i] = item
            holder.addView(item, LinearLayout.LayoutParams(0, sUi.dp(32f), 1f))
        }
        updateTabStyles()
        return holder
    }

    private fun updateTabStyles() {
        val sUi = ui!!
        for (i in tabViews.indices) {
            val item = tabViews[i] ?: continue
            val active = tab == i
            item.setTextColor(if (active) sUi.accent else sUi.muted)
            item.setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
            if (active) {
                val pill = GradientDrawable()
                pill.setColor(sUi.accentSoft)
                pill.cornerRadius = sUi.dp(16f).toFloat()
                item.background = pill
            } else {
                item.setBackgroundColor(Color.TRANSPARENT)
            }
        }
    }

    private fun renderContent(transitionDirection: Int) {
        if (scroll == null) initShell()
        updateTabStyles()
        body.removeAllViews()
        scroll?.scrollTo(0, 0)

        when (tab) {
            TAB_ACCOUNTS -> showAccountMappingsTab()
            TAB_CATEGORIES -> showCategoryMappingsTab()
            else -> showImportCsvTab()
        }

        UiTransitions.playSlideTransition(scroll, transitionDirection)
    }

    private fun showAccountMappingsTab() {
        val sUi = ui!!
        body.addView(
            sUi.segmentedAction(
                "添加账户映射",
                "将微信/支付宝支付方式（如 零钱、花呗）关联到本机资产账户",
                3
            ) { showAccountMappingDialog(null, null) }
        )

        val accounts = loadAccounts()
        val accountById = LinkedHashMap<String, AccountOption>()
        for (a in accounts) accountById[a.id] = a

        val mappings = BillImportMapper.getAccountMappings(this)

        val parse = lastParse
        if (parse != null && parse.discoveredPaymentMethods.isNotEmpty()) {
            val unmapped = ArrayList<String>()
            for (pm in parse.discoveredPaymentMethods) {
                if (BillImportMapper.resolveAccountId(this, pm) == null) {
                    unmapped.add(pm)
                }
            }
            if (unmapped.isNotEmpty()) {
                body.addView(sUi.sectionTitle("当前账单未映射的支付方式"))
                for (i in unmapped.indices) {
                    val pm = unmapped[i]
                    val mode = segMode(i, unmapped.size)
                    body.addView(
                        sUi.segmentedAction(pm, "点击选择本机资产账户", mode) {
                            showAccountMappingDialog(pm, null)
                        }
                    )
                    if (i + 1 < unmapped.size) sUi.gap(body, 2)
                }
            }
        }

        body.addView(sUi.sectionTitle("已配置的账户映射 (${mappings.size})"))
        if (mappings.isEmpty()) {
            body.addView(emptyCard("暂无账户映射。未映射的账单仍可导入，但不会自动扣减或增加账户余额。"))
            return
        }

        val entries = ArrayList(mappings.entries)
        for (i in entries.indices) {
            val entry = entries[i]
            val opt = accountById[entry.value]
            val targetLabel = opt?.toString() ?: "未知账户 (${entry.value})"
            val mode = segMode(i, entries.size)
            body.addView(
                sUi.segmentedAction(
                    entry.key,
                    "映射至：$targetLabel",
                    mode
                ) { showAccountMappingOptions(entry.key, entry.value) }
            )
            if (i + 1 < entries.size) sUi.gap(body, 2)
        }
    }

    private fun showCategoryMappingsTab() {
        val sUi = ui!!
        body.addView(
            sUi.segmentedAction(
                "添加分类映射",
                "将第三方账单分类（如 餐饮美食、交通出行）关联到本机分类",
                3
            ) { showCategoryMappingDialog(null, null) }
        )

        val db = ledger!!.readableDatabase
        val catById = CategoryStore.byId(db)
        val mappings = BillImportMapper.getCategoryMappings(this)

        val parse = lastParse
        if (parse != null && parse.discoveredCategories.isNotEmpty()) {
            val unmapped = ArrayList<String>()
            for (rawCat in parse.discoveredCategories) {
                if (!mappings.containsKey(rawCat)) {
                    unmapped.add(rawCat)
                }
            }
            if (unmapped.isNotEmpty()) {
                body.addView(sUi.sectionTitle("当前账单发现的分类"))
                for (i in unmapped.indices) {
                    val rc = unmapped[i]
                    val autoId = BillImportMapper.resolveCategoryId(this, db, rc, "all")
                    val autoName = CategoryStore.displayName(catById, autoId)
                    val mode = segMode(i, unmapped.size)
                    body.addView(
                        sUi.segmentedAction(rc, "默认匹配：${autoName}（点击自定义）", mode) {
                            showCategoryMappingDialog(rc, autoId)
                        }
                    )
                    if (i + 1 < unmapped.size) sUi.gap(body, 2)
                }
            }
        }

        body.addView(sUi.sectionTitle("已配置的分类映射 (${mappings.size})"))
        if (mappings.isEmpty()) {
            body.addView(emptyCard("暂无自定义分类映射。系统将自动根据常见微信/支付宝分类名称进行智能匹配。"))
            return
        }

        val entries = ArrayList(mappings.entries)
        for (i in entries.indices) {
            val entry = entries[i]
            val targetName = CategoryStore.displayName(catById, entry.value)
            val mode = segMode(i, entries.size)
            body.addView(
                sUi.segmentedAction(
                    entry.key,
                    "映射至：$targetName",
                    mode
                ) { showCategoryMappingOptions(entry.key, entry.value) }
            )
            if (i + 1 < entries.size) sUi.gap(body, 2)
        }
    }

    private fun showImportCsvTab() {
        val sUi = ui!!
        body.addView(
            sUi.segmentedAction(
                if (busy) "正在处理..." else "选择微信 / 支付宝 CSV 账单文件",
                "支持 UTF-8 (含 BOM) 与 GBK 编码，自动识别表头并去重",
                3
            ) { if (!busy) launchCsvPicker() }
        )

        val parse = lastParse
        if (parse == null) {
            sUi.gap(body, 12)
            body.addView(
                emptyCard(
                    "请先从微信支付或支付宝导出 CSV 账单文件，然后点击上方按钮选择文件进行预览和导入。\n\n导入前可在「账户映射」和「分类映射」标签页配置对应关系，以自动关联账户余额与记账分类。"
                )
            )
            return
        }

        body.addView(sUi.sectionTitle("解析预览"))
        val summary = sUi.col()
        sUi.pad(summary, 16, 14, 16, 14)
        summary.background = sUi.segmentedShape(sUi.surface, 3)
        summary.addView(
            sUi.label(
                "${if (lastFileName.isEmpty()) "已选择文件" else lastFileName} · ${parse.sourceLabel()}",
                15, sUi.text, true
            )
        )
        sUi.gap(summary, 6)
        summary.addView(
            sUi.label(
                "共解析 ${parse.allRows.size} 条记录\n" +
                    "可导入新账单：${parse.newRows.size} 笔\n" +
                    "重复跳过：${parse.duplicateRows.size} 笔\n" +
                    "忽略（不计收支/已关闭）：${parse.ignoredRows.size} 笔" +
                    if (parse.errorCount > 0) "\n格式异常行：${parse.errorCount} 行" else "",
                13, sUi.muted, false
            )
        )

        if (parse.newRows.isNotEmpty()) {
            sUi.gap(summary, 12)
            val importBtn = sUi.label(
                if (busy) "正在导入..." else "一键导入 ${parse.newRows.size} 笔新账单",
                14,
                BudgetUiKit.onPrimaryColor(sUi),
                true
            )
            importBtn.gravity = Gravity.CENTER
            sUi.pad(importBtn, 16, 12, 16, 12)
            importBtn.background = sUi.shape(sUi.accent, 22f)
            importBtn.setOnClickListener {
                if (!busy) runImport()
            }
            summary.addView(importBtn, LinearLayout.LayoutParams(-1, -2))
        }
        body.addView(summary)

        if (parse.newRows.isNotEmpty()) {
            val limit = minOf(15, parse.newRows.size)
            body.addView(sUi.sectionTitle("待导入明细预览（前 $limit 笔）"))
            val db = ledger!!.readableDatabase
            val catById = CategoryStore.byId(db)
            val accById = LinkedHashMap<String, AccountOption>()
            for (a in loadAccounts()) accById[a.id] = a
            val sdf = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)

            for (i in 0 until limit) {
                val row = parse.newRows[i]
                val catId = BillImportMapper.resolveCategoryId(this, db, row.rawCategory, row.direction)
                val catName = CategoryStore.displayName(catById, catId)
                val accId = BillImportMapper.resolveAccountId(this, row.paymentMethod)
                val acc = if (accId != null) accById[accId] else null
                val accLabel = acc?.name ?: if (row.paymentMethod.isEmpty()) "未关联账户" else "${row.paymentMethod}(未映射)"
                val title = if (row.counterparty.isEmpty()) {
                    if (row.commodity.isEmpty()) "第三方账单" else row.commodity
                } else {
                    row.counterparty
                }
                val isIncome = "income" == row.direction
                val sign = if (isIncome) "+" else "-"
                val detail = "${sdf.format(Date(row.transactionTime))} · $catName · $accLabel"

                val item = sUi.row()
                item.gravity = Gravity.CENTER_VERTICAL
                sUi.pad(item, 14, 12, 14, 12)
                item.background = sUi.segmentedShape(sUi.surface, segMode(i, limit))

                val left = sUi.col()
                val titleTv = sUi.label(title, 15, sUi.text, true)
                titleTv.isSingleLine = true
                titleTv.ellipsize = TextUtils.TruncateAt.END
                left.addView(titleTv)
                sUi.gap(left, 2)
                val detailTv = sUi.label(detail, 12, sUi.muted, false)
                detailTv.isSingleLine = true
                detailTv.ellipsize = TextUtils.TruncateAt.END
                left.addView(detailTv)
                item.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

                val amtColor = if (isIncome) BudgetUiKit.okColor(sUi) else BudgetUiKit.errorColor(sUi)
                val amtTv = sUi.label("$sign¥${row.amount}", 14, amtColor, true)
                sUi.pad(amtTv, 10, 0, 0, 0)
                item.addView(amtTv)

                body.addView(item)
                if (i + 1 < limit) sUi.gap(body, 2)
            }
        }
    }

    private fun launchCsvPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        intent.putExtra(
            Intent.EXTRA_MIME_TYPES,
            arrayOf("text/csv", "text/comma-separated-values", "application/csv", "text/plain", "*/*")
        )
        startActivityForResult(intent, REQ_OPEN_CSV)
    }

    private fun parseCsvUri(uri: Uri) {
        busy = true
        val name = queryDisplayName(uri)
        renderContent(0)
        val appContext = applicationContext
        Thread {
            val workerLedger = Ledger(appContext)
            try {
                contentResolver.openInputStream(uri).use { inp ->
                    if (inp == null) throw IllegalStateException("无法读取所选文件")
                    val result = BillImportMapper.parseCsv(appContext, workerLedger, inp)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        busy = false
                        lastFileName = name
                        lastParse = result
                        renderContent(0)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    busy = false
                    renderContent(0)
                    ui?.notice("解析 CSV 失败：${e.message ?: "文件格式不支持"}")
                }
            } finally {
                workerLedger.close()
            }
        }.start()
    }

    private fun runImport() {
        val target = lastParse ?: return
        if (target.newRows.isEmpty()) return
        val appContext = applicationContext
        busy = true
        renderContent(0)
        Thread {
            val workerLedger = Ledger(appContext)
            try {
                val res = BillImportMapper.importParsed(appContext, workerLedger, target)
                if (res.imported > 0) LedgerWidgets.refreshAllAsync(appContext)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    busy = false
                    lastParse = null
                    renderContent(0)
                    ui?.notice(
                        "导入完成\n" +
                            "成功导入：${res.imported} 笔\n" +
                            "重复跳过：${res.skippedDuplicates} 笔\n" +
                            "忽略记录：${res.skippedIgnored} 笔" +
                            if (res.failed > 0) "\n失败：${res.failed} 笔" else ""
                    )
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    busy = false
                    renderContent(0)
                    ui?.notice("导入失败：${e.message ?: "未知错误"}")
                }
            } finally {
                workerLedger.close()
            }
        }.start()
    }

    private fun showAccountMappingOptions(rawMethod: String, currentAccountId: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(rawMethod)
            .setItems(arrayOf("修改映射账户", "删除此映射")) { _, which ->
                if (which == 0) {
                    showAccountMappingDialog(rawMethod, currentAccountId)
                } else {
                    BillImportMapper.removeAccountMapping(this, rawMethod)
                    renderContent(0)
                }
            }
            .show()
    }

    private fun showAccountMappingDialog(presetMethod: String?, presetAccountId: String?) {
        val sUi = ui!!
        val accounts = loadAccounts()
        if (accounts.isEmpty()) {
            sUi.notice("本机暂无资产账户，请先在资产页创建账户后再配置映射。")
            return
        }

        val form = sUi.col()
        sUi.pad(form, 20, 8, 20, 0)
        form.addView(sUi.label("第三方支付方式名称（如 零钱、花呗）", 12, sUi.muted, false))
        val input = EditText(this)
        input.hint = "例如：零钱"
        BudgetUiKit.styleEditText(input, sUi)
        if (presetMethod != null) {
            input.setText(presetMethod)
            input.setSelection(presetMethod.length)
        }
        form.addView(input)

        sUi.gap(form, 12)
        form.addView(sUi.label("对应本机资产账户", 12, sUi.muted, false))
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, accounts)
        if (presetAccountId != null) {
            for (i in accounts.indices) {
                if (accounts[i].id == presetAccountId) {
                    spinner.setSelection(i)
                    break
                }
            }
        }
        form.addView(spinner)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (presetMethod == null) "添加账户映射" else "编辑账户映射")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) {
                    sUi.notice("请输入第三方支付方式名称")
                    return@setOnClickListener
                }
                val chosen = spinner.selectedItem as? AccountOption
                if (chosen != null) {
                    BillImportMapper.setAccountMapping(this, raw, chosen.id)
                    dialog.dismiss()
                    renderContent(0)
                }
            }
        }
        dialog.show()
    }

    private fun showCategoryMappingOptions(rawCat: String, currentCatId: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(rawCat)
            .setItems(arrayOf("修改映射分类", "删除此映射")) { _, which ->
                if (which == 0) {
                    showCategoryMappingDialog(rawCat, currentCatId)
                } else {
                    BillImportMapper.removeCategoryMapping(this, rawCat)
                    renderContent(0)
                }
            }
            .show()
    }

    private fun showCategoryMappingDialog(presetRawCat: String?, presetCategoryId: String?) {
        val sUi = ui!!
        val categories = CategoryStore.list(ledger!!.readableDatabase, "all")
        if (categories.isEmpty()) return

        val labels = ArrayList<String>(categories.size)
        for (c in categories) {
            val dirTag = if ("income" == c.direction) "收入" else if ("expenses" == c.direction) "支出" else "通用"
            labels.add("${c.name} [$dirTag]")
        }

        val form = sUi.col()
        sUi.pad(form, 20, 8, 20, 0)
        form.addView(sUi.label("第三方账单分类名称（如 餐饮美食、交通出行）", 12, sUi.muted, false))
        val input = EditText(this)
        input.hint = "例如：餐饮美食"
        BudgetUiKit.styleEditText(input, sUi)
        if (presetRawCat != null) {
            input.setText(presetRawCat)
            input.setSelection(presetRawCat.length)
        }
        form.addView(input)

        sUi.gap(form, 12)
        form.addView(sUi.label("对应本机记账分类", 12, sUi.muted, false))
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        if (presetCategoryId != null) {
            for (i in categories.indices) {
                if (categories[i].id == presetCategoryId) {
                    spinner.setSelection(i)
                    break
                }
            }
        }
        form.addView(spinner)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (presetRawCat == null) "添加分类映射" else "编辑分类映射")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) {
                    sUi.notice("请输入第三方分类名称")
                    return@setOnClickListener
                }
                val pos = spinner.selectedItemPosition
                if (pos >= 0 && pos < categories.size) {
                    BillImportMapper.setCategoryMapping(this, raw, categories[pos].id)
                    dialog.dismiss()
                    renderContent(0)
                }
            }
        }
        dialog.show()
    }

    private fun loadAccounts(): List<AccountOption> {
        val list = ArrayList<AccountOption>()
        ledger!!.readableDatabase.rawQuery(
            "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, name", null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(AccountOption(c.getString(0), c.getString(1), c.getString(2)))
            }
        }
        return list
    }

    private fun queryDisplayName(uri: Uri?): String {
        if (uri == null) return ""
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!TextUtils.isEmpty(name)) return name
                }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: ""
    }

    private fun emptyCard(message: String): View {
        val sUi = ui!!
        val box = sUi.col()
        sUi.pad(box, 16, 16, 16, 16)
        box.background = sUi.segmentedShape(sUi.surface, 3)
        box.addView(sUi.label(message, 13, sUi.muted, false))
        return box
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_ACCOUNTS = 0
        const val TAB_CATEGORIES = 1
        const val TAB_IMPORT_CSV = 2
        private const val REQ_OPEN_CSV = 201

        @JvmStatic
        fun start(context: Context) {
            start(context, TAB_IMPORT_CSV)
        }

        @JvmStatic
        fun start(context: Context, initialTab: Int) {
            context.startActivity(Intent(context, ImportManageActivity::class.java).putExtra(EXTRA_TAB, initialTab))
        }

        private fun segMode(index: Int, size: Int): Int {
            if (size <= 1) return 3
            if (index == 0) return 0
            if (index == size - 1) return 2
            return 1
        }
    }
}
