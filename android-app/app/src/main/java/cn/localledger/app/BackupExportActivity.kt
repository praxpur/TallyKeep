@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Dedicated strictly-local backup, restore, bill import/export, and recycle bin activity. */
class BackupExportActivity : Activity() {
    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_BACKUP = 0
        const val TAB_IMPORT_EXPORT = 1

        private const val IMPORT = 11
        private const val EXPORT = 12
        private const val IMPORT_MEMORY = 13
        private const val IMPORT_ATTACH = 14

        @JvmStatic
        fun start(context: Context, initialTab: Int) {
            context.startActivity(Intent(context, BackupExportActivity::class.java).putExtra(EXTRA_TAB, initialTab))
        }
    }

    private lateinit var ui: SettingsUi
    private var tab = TAB_BACKUP
    private var scroll: ScrollView? = null
    private lateinit var body: LinearLayout
    private val tabViews = arrayOfNulls<TextView>(2)
    private var pausedSinceCreate = false

    override fun onCreate(b: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(b)
        tab = b?.getInt(EXTRA_TAB, TAB_BACKUP) ?: intent.getIntExtra(EXTRA_TAB, TAB_BACKUP)
        if (tab != TAB_IMPORT_EXPORT) tab = TAB_BACKUP
        initShell()
        renderContent(0)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(EXTRA_TAB)) {
            val next = if (intent.getIntExtra(EXTRA_TAB, TAB_BACKUP) == TAB_IMPORT_EXPORT) TAB_IMPORT_EXPORT else TAB_BACKUP
            val dir = next.compareTo(tab)
            tab = next
            updateTabStyles()
            renderContent(dir)
        }
    }

    override fun onSaveInstanceState(state: Bundle) {
        state.putInt(EXTRA_TAB, tab)
        super.onSaveInstanceState(state)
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

    private fun initShell() {
        ui = SettingsUi.create(this)
        val root = ui.applyWindow()
        setContentView(root)
        root.addView(ui.toolbar("备份与导入导出") { finish() })

        val tabHost = tabBar()
        val tp = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(ui.dp(16f), ui.dp(4f), ui.dp(16f), ui.dp(8f))
        }
        root.addView(tabHost, tp)

        val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        body = ui.col()
        ui.pad(body, 16, 4, 16, 24)
        sv.addView(body)
        scroll = sv
        root.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun show() {
        renderContent(0)
    }

    private fun renderContent(transitionDirection: Int) {
        if (scroll == null) initShell()
        updateTabStyles()
        body.removeAllViews()
        scroll?.scrollTo(0, 0)

        if (tab == TAB_BACKUP) showBackupTab()
        else showImportExportTab()

        ui.gap(body, 12)
        val hint = ui.label(
            "全部数据仅保存在本机。导出的 JSON 未加密且不包含附件文件，请另行妥善保存原始附件包。重复导入按 ID 跳过已有记录。",
            12,
            ui.muted,
            false
        )
        ui.pad(hint, 8, 0, 8, 0)
        body.addView(hint)
        UiTransitions.playSlideTransition(scroll, transitionDirection)
    }

    private fun tabBar(): LinearLayout {
        val holder = ui.row()
        val bg = GradientDrawable().apply {
            setColor(ui.surface)
            cornerRadius = ui.dp(24f).toFloat()
        }
        holder.background = bg
        ui.pad(holder, 4, 4, 4, 4)

        val titles = arrayOf("备份与恢复", "导入与导出")
        for (i in titles.indices) {
            val target = i
            val item = ui.label(titles[i], 14, ui.muted, false).apply {
                gravity = Gravity.CENTER
                setOnClickListener {
                    if (tab != target) {
                        val dir = if (target > tab) 1 else -1
                        tab = target
                        renderContent(dir)
                    }
                }
            }
            ui.pad(item, 12, 10, 12, 10)
            tabViews[i] = item
            holder.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        updateTabStyles()
        return holder
    }

    private fun primaryContainer(): Int = if (ui.dark) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()

    private fun onPrimaryContainer(): Int = if (ui.dark) 0xFFD1E4FF.toInt() else 0xFF184974.toInt()

    private fun segmentedRipple(fillColor: Int, mode: Int): Drawable {
        val content = ui.segmentedShape(fillColor, mode)
        val mask = ui.segmentedShape(Color.WHITE, mode)
        return RippleDrawable(
            ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)),
            content,
            mask
        )
    }

    private fun settingRow(iconRes: Int, title: String, detail: String?, mode: Int, click: (() -> Unit)?): View {
        val r = ui.row().apply {
            minimumHeight = ui.dp(56f)
            background = segmentedRipple(ui.surface, mode)
        }
        ui.pad(r, 16, 10, 14, 10)
        if (iconRes != 0) {
            val icon = ImageView(this).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(ui.muted)
            }
            val ip = LinearLayout.LayoutParams(ui.dp(24f), ui.dp(24f)).apply { rightMargin = ui.dp(16f) }
            r.addView(icon, ip)
        }
        val c = ui.col()
        c.addView(ui.label(title, 15, ui.text, false))
        if (!detail.isNullOrEmpty()) {
            val sub = ui.label(detail, 12, ui.muted, false)
            ui.pad(sub, 0, 2, 0, 0)
            c.addView(sub)
        }
        r.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        val chevron = ImageView(this).apply {
            setImageResource(R.drawable.refund_ic_arrow_right_small)
            imageTintList = ColorStateList.valueOf(ui.muted)
        }
        val clp = LinearLayout.LayoutParams(ui.dp(18f), ui.dp(18f)).apply { leftMargin = ui.dp(8f) }
        r.addView(chevron, clp)
        if (click != null) r.setOnClickListener { click() }
        return r
    }

    private fun notice(msg: String) {
        val dialog = MaterialAlertDialogBuilder(this)
            .setMessage(msg)
            .setPositiveButton("知道了", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(ui.accent)
        }
        dialog.show()
    }

    private fun updateTabStyles() {
        for (i in tabViews.indices) {
            val item = tabViews[i] ?: continue
            val active = tab == i
            item.setTextColor(if (active) onPrimaryContainer() else ui.muted)
            item.setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
            if (active) {
                val pill = GradientDrawable().apply {
                    setColor(primaryContainer())
                    cornerRadius = ui.dp(20f).toFloat()
                }
                item.background = pill
            } else {
                item.setBackgroundColor(Color.TRANSPARENT)
            }
        }
    }

    private fun showBackupTab() {
        val counts = readCounts()
        val summary = ui.row().apply {
            minimumHeight = ui.dp(56f)
            background = ui.segmentedShape(ui.surface, 3)
        }
        ui.pad(summary, 16, 14, 16, 14)
        val bp = ui.dp(8f)
        val badge = ImageView(this).apply {
            setImageResource(R.drawable.reference_ic_local_export)
            imageTintList = ColorStateList.valueOf(onPrimaryContainer())
            background = ui.shape(primaryContainer(), 18f)
            setPadding(bp, bp, bp, bp)
        }
        val blp = LinearLayout.LayoutParams(ui.dp(36f), ui.dp(36f)).apply { rightMargin = ui.dp(14f) }
        summary.addView(badge, blp)

        val summaryCol = ui.col()
        summaryCol.addView(ui.label("本机账本备份概览", 15, ui.text, true))
        ui.gap(summaryCol, 3)
        summaryCol.addView(
            ui.label(
                "账单 ${counts[0]} 笔 · 账户 ${counts[1]} 个\n上次备份：${BackupReminders.lastBackupText(this)}",
                12,
                ui.muted,
                false
            )
        )
        summary.addView(summaryCol, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(summary)

        body.addView(ui.sectionTitle("本地备份与恢复"))
        body.addView(
            settingRow(
                R.drawable.reference_ic_local_export,
                "导出本地备份",
                "导出 拾账备份.json（含账单、账户、分类规则、待确认记录与记忆文字）",
                0
            ) { LocalBackupFiles.launchCreateBackup(this, EXPORT) }
        )
        ui.gap(body, 2)
        body.addView(
            settingRow(
                R.drawable.reference_ic_menu_import,
                "从本地备份恢复",
                "选择本应用备份或小布账单 JSON 合并恢复（按 ID 去重）",
                1
            ) { LocalBackupFiles.launchOpenDocument(this, IMPORT, "*/*") }
        )
        ui.gap(body, 2)
        body.addView(
            settingRow(
                R.drawable.setting_ref_ic_bell_outline,
                "备份提醒",
                BackupReminders.intervalSummary(this),
                2
            ) { BackupReminders.show(this) { show() } }
        )

        body.addView(ui.sectionTitle("分期归档"))
        body.addView(
            settingRow(
                R.drawable.reference_ic_menu_cycle,
                "分期组回收站",
                "整组恢复或删除归档的分期记录",
                0
            ) { CreditInstallmentGroups.showTrash(this, null, null) }
        )
    }

    private fun showImportExportTab() {
        body.addView(ui.sectionTitle("账单导入与导出"))
        body.addView(
            settingRow(
                R.drawable.reference_ic_menu_import,
                "导入账单 JSON",
                "选择小布账单 JSON 或拾账备份文件合并导入",
                0
            ) { LocalBackupFiles.launchOpenDocument(this, IMPORT, "*/*") }
        )
        ui.gap(body, 2)
        body.addView(
            settingRow(
                R.drawable.setting_ref_ic_widgets_outline,
                "微信/支付宝账单导入与映射",
                "导入微信/支付宝账单并配置分类与账户映射",
                1
            ) { ImportManageActivity.start(this) }
        )
        ui.gap(body, 2)
        body.addView(
            settingRow(
                R.drawable.reference_ic_local_export,
                "导出账单备份 JSON",
                "导出未加密 拾账备份.json，包含账单、分类规则与记忆文字（不含附件）",
                2
            ) { LocalBackupFiles.launchCreateBackup(this, EXPORT) }
        )

        body.addView(ui.sectionTitle("记忆与附件"))
        body.addView(
            settingRow(
                R.drawable.reference_ic_menu_import,
                "导入历史记忆文字",
                "选择历史记忆 JSON 导入文字记录（重复记录自动跳过）",
                0
            ) { LocalBackupFiles.launchOpenDocument(this, IMPORT_MEMORY, "*/*") }
        )
        ui.gap(body, 2)
        body.addView(
            settingRow(
                R.drawable.reference_ic_menu_down,
                "导入原始附件压缩包",
                "导入记忆对应的 ZIP 附件包（上限 256 MB）",
                2
            ) { LocalBackupFiles.launchOpenDocument(this, IMPORT_ATTACH, "*/*") }
        )
    }

    private fun readCounts(): LongArray {
        var bills = 0L
        var accounts = 0L
        val ledger = Ledger(this)
        try {
            ledger.readableDatabase.rawQuery("SELECT count(*) FROM bills", null).use { c ->
                if (c.moveToFirst()) bills = c.getLong(0)
            }
            ledger.readableDatabase.rawQuery("SELECT count(*) FROM asset_accounts", null).use { c ->
                if (c.moveToFirst()) accounts = c.getLong(0)
            }
        } catch (_: RuntimeException) {
            // Keep zero counts on UI if database cannot be queried cleanly.
        } finally {
            ledger.close()
        }
        return longArrayOf(bills, accounts)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            IMPORT -> {
                try {
                    val counts = LocalBackupFiles.importLedger(this, uri)
                    LedgerWidgets.refreshAllAsync(this)
                    show()
                    notice(
                        "导入完成：新增 ${counts[0]} 条，跳过重复或账户冲突记录 ${counts[1]} 条。已有账户的新关联记录不会自动合并，请对照原数据核验。"
                    )
                } catch (e: Exception) {
                    notice("导入失败，所有更改已回滚：${e.message}")
                }
            }
            EXPORT -> {
                try {
                    LocalBackupFiles.exportLedger(this, uri)
                    show()
                    notice("导出完成。包含账单和记忆文字，不包含附件文件，请同时保存原附件包。")
                } catch (e: Exception) {
                    notice("导出失败：${e.message}")
                }
            }
            IMPORT_MEMORY -> {
                try {
                    val counts = LocalBackupFiles.importMemories(this, uri)
                    show()
                    notice("记忆导入完成：新增 ${counts[0]} 条，跳过 ${counts[1]} 条。附件需单独导入。")
                } catch (e: Exception) {
                    notice("记忆导入失败，已回滚：${e.message}")
                }
            }
            IMPORT_ATTACH -> {
                MemoryAttachments.importZip(this, uri) { show() }
            }
        }
    }
}
