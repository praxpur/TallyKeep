package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.util.Collections

/**
 * Full-screen Activity for reordering asset accounts (DB sort_order) and account groups
 * (SharedPreferences "account_group_order").
 */
class AccountSortActivity : Activity() {
    companion object {
        private const val PREFS_GROUP_ORDER = "account_group_order"
        private const val KEY_ORDER = "order"

        private const val TAB_ACCOUNTS = 0
        private const val TAB_GROUPS = 1

        @JvmStatic
        fun start(context: Context) {
            context.startActivity(Intent(context, AccountSortActivity::class.java))
        }

        @JvmStatic
        fun readSavedGroupOrder(context: Context?): List<String> {
            val out = ArrayList<String>()
            if (context == null) return out
            val prefs = context.applicationContext.getSharedPreferences(PREFS_GROUP_ORDER, MODE_PRIVATE)
            val raw = prefs.getString(KEY_ORDER, "")
            if (raw.isNullOrEmpty()) return out
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "").trim()
                    if (item.isNotEmpty() && !out.contains(item)) {
                        out.add(item)
                    }
                }
            } catch (_: Exception) {
            }
            return out
        }

        @JvmStatic
        fun saveGroupOrder(context: Context?, order: List<String>?) {
            if (context == null || order == null) return
            val arr = JSONArray()
            for (g in order) {
                val clean = g.trim()
                if (clean.isNotEmpty()) arr.put(clean)
            }
            context.applicationContext
                .getSharedPreferences(PREFS_GROUP_ORDER, MODE_PRIVATE)
                .edit()
                .putString(KEY_ORDER, arr.toString())
                .apply()
        }

        private fun formatBalance(raw: String?): String = try {
            val valBd = MoneyValues.parse(raw, true).setScale(2, RoundingMode.HALF_UP)
            DecimalFormat("#,##0.00").format(valBd)
        } catch (_: Exception) {
            raw ?: "0.00"
        }
    }

    private class AccountRow(
        val id: String,
        val name: String,
        val group: String,
        val balance: String,
        val icon: String
    )

    private class GroupRow(
        val name: String,
        val count: Int
    )

    private lateinit var ui: SettingsUi
    private lateinit var tabBar: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var saveButton: TextView
    private var activeTab = TAB_ACCOUNTS
    private var accountsDirty = false
    private var groupsDirty = false

    private val accounts = ArrayList<AccountRow>()
    private val groups = ArrayList<GroupRow>()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            activeTab = savedInstanceState.getInt("activeTab", TAB_ACCOUNTS)
        }

        ui = SettingsUi.create(this)
        val root = ui.applyWindow()
        root.addView(ui.toolbar("账户与分组排序") { finish() }, LinearLayout.LayoutParams(-1, ui.dp(56f)))

        tabBar = ui.row()
        ui.pad(tabBar, 8, 8, 8, 8)
        root.addView(tabBar)

        val scroll = ScrollView(this)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        listContainer = ui.col()
        ui.pad(listContainer, 8, 4, 8, 16)
        scroll.addView(listContainer)

        val footer = ui.col()
        ui.pad(footer, 16, 8, 16, 16)
        saveButton = ui.label("保存排序", 15, if (ui.dark) 0xFF003258.toInt() else Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = ui.shape(ui.accent, 24f)
            setOnClickListener { saveCurrentAndDirty() }
        }
        ui.pad(saveButton, 0, 14, 0, 14)
        footer.addView(saveButton, LinearLayout.LayoutParams(-1, -2))
        root.addView(footer)

        setContentView(root)
        loadData()
        renderAll()
    }

    override fun onResume() {
        super.onResume()
        AppearanceSettings.refreshIfChanged(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("activeTab", activeTab)
    }

    private fun loadData() {
        accounts.clear()
        groups.clear()
        val groupCounts = LinkedHashMap<String, Int>()

        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            AccountOverviewController.initTables(db)
            db.rawQuery(
                "SELECT id, name, account_group, balance, icon FROM asset_accounts ORDER BY sort_order, rowid",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    var group = c.getString(2)
                    if (group == null || group.trim().isEmpty()) group = "默认分组"
                    val bal = formatBalance(c.getString(3))
                    val icon = c.getString(4) ?: ""
                    accounts.add(AccountRow(id, name, group, bal, icon))
                    groupCounts[group] = (groupCounts[group] ?: 0) + 1
                }
            }
        } finally {
            ledger.close()
        }

        val savedOrder = readSavedGroupOrder(this)
        for (g in savedOrder) {
            val count = groupCounts.remove(g)
            if (count != null) {
                groups.add(GroupRow(g, count))
            }
        }
        for ((key, value) in groupCounts) {
            groups.add(GroupRow(key, value))
        }
        accountsDirty = false
        groupsDirty = false
    }

    private fun renderAll() {
        renderTabs()
        renderList()
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        tabBar.addView(tabButton("账户排序", TAB_ACCOUNTS), LinearLayout.LayoutParams(0, -2, 1f))
        val spacer = View(this)
        tabBar.addView(spacer, LinearLayout.LayoutParams(ui.dp(10f), 1))
        tabBar.addView(tabButton("分组排序", TAB_GROUPS), LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun tabButton(title: String, tabIndex: Int): View {
        val selected = activeTab == tabIndex
        val selectedText = if (ui.dark) 0xFF003258.toInt() else Color.WHITE
        val tv = ui.label(title, 14, if (selected) selectedText else ui.text, selected).apply {
            gravity = Gravity.CENTER
            background = ui.shape(if (selected) ui.accent else ui.surface, 20f)
            setOnClickListener {
                if (activeTab != tabIndex) {
                    activeTab = tabIndex
                    renderAll()
                }
            }
        }
        ui.pad(tv, 0, 10, 0, 10)
        return tv
    }

    private fun renderList() {
        listContainer.removeAllViews()
        if (activeTab == TAB_ACCOUNTS) {
            if (accounts.isEmpty()) {
                val empty = ui.label("暂无账户可排序", 14, ui.muted, false).apply { gravity = Gravity.CENTER }
                ui.pad(empty, 0, 48, 0, 0)
                listContainer.addView(empty)
                return
            }
            val n = accounts.size
            for (idx in 0 until n) {
                val row = accounts[idx]
                val mode = if (n == 1) 3 else if (idx == 0) 0 else if (idx == n - 1) 2 else 1
                listContainer.addView(
                    buildSortRow(
                        idx,
                        n,
                        row.icon,
                        "${idx + 1}. ${row.name}",
                        "${row.group} · ¥${row.balance}",
                        mode,
                        { moveAccount(idx, 0) },
                        { moveAccount(idx, idx - 1) },
                        { moveAccount(idx, idx + 1) }
                    )
                )
                if (idx < n - 1) ui.gap(listContainer, 2)
            }
        } else {
            if (groups.isEmpty()) {
                val empty = ui.label("暂无分组可排序", 14, ui.muted, false).apply { gravity = Gravity.CENTER }
                ui.pad(empty, 0, 48, 0, 0)
                listContainer.addView(empty)
                return
            }
            val n = groups.size
            for (idx in 0 until n) {
                val row = groups[idx]
                val mode = if (n == 1) 3 else if (idx == 0) 0 else if (idx == n - 1) 2 else 1
                listContainer.addView(
                    buildSortRow(
                        idx,
                        n,
                        "@account:custom",
                        "${idx + 1}. ${row.name}",
                        "${row.count} 个账户",
                        mode,
                        { moveGroup(idx, 0) },
                        { moveGroup(idx, idx - 1) },
                        { moveGroup(idx, idx + 1) }
                    )
                )
                if (idx < n - 1) ui.gap(listContainer, 2)
            }
        }
    }

    private fun buildSortRow(
        index: Int,
        total: Int,
        iconKey: String?,
        title: String,
        subtitle: String,
        segmentMode: Int,
        onTop: () -> Unit,
        onUp: () -> Unit,
        onDown: () -> Unit
    ): View {
        val row = ui.row().apply {
            minimumHeight = ui.dp(60f)
            background = ui.segmentedShape(ui.surface, segmentMode)
        }
        ui.pad(row, 16, 12, 12, 12)

        val iconRes = AccountOverviewController.accountIconResource(iconKey)
        if (iconKey.isNullOrEmpty() || iconRes != 0) {
            val iconView = ImageView(this).apply {
                setImageResource(if (iconRes == 0) R.drawable.account_ref_cash else iconRes)
            }
            val ip = LinearLayout.LayoutParams(ui.dp(24f), ui.dp(24f)).apply { rightMargin = ui.dp(12f) }
            row.addView(iconView, ip)
        } else {
            val iconBadge = ui.label(iconKey, 14, ui.accent, true).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
            }
            val ip = LinearLayout.LayoutParams(ui.dp(24f), ui.dp(24f)).apply { rightMargin = ui.dp(12f) }
            row.addView(iconBadge, ip)
        }

        val info = ui.col()
        val titleView = ui.label(title, 14, ui.text, false).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        info.addView(titleView)
        val sub = ui.label(subtitle, 11, ui.muted, false).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        ui.pad(sub, 0, 2, 0, 0)
        info.addView(sub)
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

        val canUp = index > 0
        val canDown = index < total - 1
        row.addView(controlChip("置顶", canUp, onTop))
        row.addView(spacer(4))
        row.addView(controlChip("↑", canUp, onUp))
        row.addView(spacer(4))
        row.addView(controlChip("↓", canDown, onDown))

        val dragHandle = ImageView(this).apply {
            setImageResource(R.drawable.account_ref_sort)
            setColorFilter(ui.muted)
        }
        val hp = LinearLayout.LayoutParams(ui.dp(20f), ui.dp(20f)).apply { leftMargin = ui.dp(8f) }
        row.addView(dragHandle, hp)
        return row
    }

    private fun controlChip(label: String, enabled: Boolean, action: () -> Unit): View {
        val tv = ui.label(label, 11, if (enabled) ui.accent else ui.muted, enabled).apply {
            gravity = Gravity.CENTER
            background = ui.shape(if (enabled) ui.accentSoft else ui.background, 12f)
            alpha = if (enabled) 1f else 0.45f
            if (enabled) setOnClickListener { action() }
        }
        ui.pad(tv, 8, 5, 8, 5)
        return tv
    }

    private fun spacer(dpWidth: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(ui.dp(dpWidth.toFloat()), 1)
    }

    private fun moveAccount(from: Int, to: Int) {
        if (from == to || to < 0 || to >= accounts.size) return
        if (to == 0) {
            val item = accounts.removeAt(from)
            accounts.add(0, item)
        } else {
            Collections.swap(accounts, from, to)
        }
        accountsDirty = true
        renderList()
    }

    private fun moveGroup(from: Int, to: Int) {
        if (from == to || to < 0 || to >= groups.size) return
        if (to == 0) {
            val item = groups.removeAt(from)
            groups.add(0, item)
        } else {
            Collections.swap(groups, from, to)
        }
        groupsDirty = true
        renderList()
    }

    private fun saveCurrentAndDirty() {
        val saveAccounts = accountsDirty || activeTab == TAB_ACCOUNTS
        val saveGroups = groupsDirty || activeTab == TAB_GROUPS

        if (saveAccounts && accounts.isNotEmpty()) {
            val ledger = Ledger(this)
            try {
                val db = ledger.writableDatabase
                db.beginTransaction()
                try {
                    for (i in accounts.indices) {
                        val cv = ContentValues().apply { put("sort_order", i) }
                        db.update("asset_accounts", cv, "id=?", arrayOf(accounts[i].id))
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                accountsDirty = false
            } catch (e: Exception) {
                Toast.makeText(this, "保存账户排序失败：${e.message}", Toast.LENGTH_LONG).show()
                return
            } finally {
                ledger.close()
            }
        }

        if (saveGroups && groups.isNotEmpty()) {
            val order = ArrayList<String>(groups.size)
            for (g in groups) order.add(g.name)
            saveGroupOrder(this, order)
            groupsDirty = false
        }

        Toast.makeText(this, "排序已保存", Toast.LENGTH_SHORT).show()
        finish()
    }
}
