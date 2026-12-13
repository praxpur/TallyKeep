@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Full-screen account type selection page aligned 1:1 with the reference Add Account screen. */
class AccountTypeSelectActivity : Activity() {
    companion object {
        const val EXTRA_PICK_ONLY = "pick_only"
        const val EXTRA_TYPE_NAME = "type_name"

        private const val REQ_CREATE_ACCOUNT = 1001
        private const val REQ_CUSTOM_TYPE = 1002

        @JvmStatic
        fun startForCreate(context: Context) {
            context.startActivity(Intent(context, AccountTypeSelectActivity::class.java))
        }
    }

    private lateinit var ui: SettingsUi
    private var listContainer: LinearLayout? = null
    private var pickOnly = false
    private var pausedSinceCreate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        pickOnly = intent?.getBooleanExtra(EXTRA_PICK_ONLY, false) == true
        ui = SettingsUi.create(this)

        val root = ui.applyWindow()

        val bar = ui.row()
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.account_ref_back)
            imageTintList = ColorStateList.valueOf(ui.text)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "返回"
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(ui.dp(56f), ui.dp(56f)))

        val title = ui.label(if (pickOnly) "选择账户类型" else "添加账户", 18, ui.text, false).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        bar.addView(title, LinearLayout.LayoutParams(0, ui.dp(56f), 1f))

        if (!pickOnly) {
            val addTypeBtn = ImageButton(this).apply {
                setImageResource(R.drawable.account_ref_add)
                imageTintList = ColorStateList.valueOf(ui.text)
                setBackgroundColor(Color.TRANSPARENT)
                contentDescription = "新增类型"
                setOnClickListener { openCustomTypeCreator(null) }
            }
            bar.addView(addTypeBtn, LinearLayout.LayoutParams(ui.dp(56f), ui.dp(56f)))
        }
        root.addView(bar, LinearLayout.LayoutParams(-1, ui.dp(56f)))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }

        val container = ui.col()
        ui.pad(container, 8, 8, 8, 16)
        listContainer = container
        scroll.addView(container, LinearLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
        renderTypeList()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (pausedSinceCreate) {
            pausedSinceCreate = false
            renderTypeList()
        }
    }

    override fun onPause() {
        pausedSinceCreate = true
        super.onPause()
    }

    private fun renderTypeList() {
        val container = listContainer ?: return
        container.removeAllViews()

        val types: List<AccountTypes.Spec>
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            types = AccountTypes.listAll(db)
        } finally {
            ledger.close()
        }

        val count = types.size
        for (i in 0 until count) {
            if (i > 0) ui.gap(container, 2)
            val spec = types[i]
            val mode = if (count == 1) 3 else if (i == 0) 0 else if (i == count - 1) 2 else 1
            container.addView(buildTypeRow(spec, mode))
        }
    }

    private fun buildTypeRow(spec: AccountTypes.Spec, mode: Int): View {
        val row = ui.row().apply {
            minimumHeight = ui.dp(60f)
            background = ui.segmentedShape(ui.surface, mode)
        }
        ui.pad(row, 16, 12, 16, 12)

        val icon = ImageView(this)
        val iconRes = AccountOverviewController.accountIconResource(spec.iconKey)
        icon.setImageResource(if (iconRes == 0) R.drawable.account_choice_ic_account_custom else iconRes)
        row.addView(icon, LinearLayout.LayoutParams(ui.dp(24f), ui.dp(24f)))

        val textCol = ui.col().apply { gravity = Gravity.CENTER_VERTICAL }
        val colParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = ui.dp(16f) }

        val nameView = ui.label(spec.name, 14, ui.text, false).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(nameView)

        if (!spec.subtitle.isNullOrEmpty()) {
            val subView = ui.label(spec.subtitle, 11, ui.muted, false).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            ui.pad(subView, 0, 2, 0, 0)
            textCol.addView(subView)
        }
        row.addView(textCol, colParams)

        if (!spec.builtIn) {
            val more = ImageButton(this).apply {
                setImageResource(R.drawable.category_ref_ic_action_more)
                imageTintList = ColorStateList.valueOf(ui.muted)
                setBackgroundColor(Color.TRANSPARENT)
                contentDescription = "管理自定义类型"
                setOnClickListener { onTypeLongPressed(spec) }
            }
            row.addView(more, LinearLayout.LayoutParams(ui.dp(40f), ui.dp(40f)))
        }

        row.setOnClickListener { onTypeSelected(spec) }
        row.setOnLongClickListener {
            onTypeLongPressed(spec)
            true
        }
        return row
    }

    private fun onTypeSelected(spec: AccountTypes.Spec) {
        if (pickOnly) {
            val data = Intent().putExtra(EXTRA_TYPE_NAME, spec.name)
            setResult(RESULT_OK, data)
            finish()
            return
        }
        val intent = Intent(this, AccountCreateActivity::class.java)
            .putExtra(AccountCreateActivity.EXTRA_TYPE_NAME, spec.name)
        startActivityForResult(intent, REQ_CREATE_ACCOUNT)
    }

    private fun onTypeLongPressed(spec: AccountTypes.Spec) {
        if (spec.builtIn) {
            Toast.makeText(this, "内置类型不支持编辑", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(spec.name)
            .setItems(arrayOf("编辑", "删除")) { _, which ->
                if (which == 0) {
                    openCustomTypeCreator(spec.id)
                } else {
                    confirmDeleteCustomType(spec)
                }
            }
            .show()
    }

    private fun confirmDeleteCustomType(spec: AccountTypes.Spec) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除类型")
            .setMessage("确定要删除类型“${spec.name}”吗？")
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val ledger = Ledger(this)
                try {
                    AccountTypes.deleteCustom(ledger.writableDatabase, spec.id)
                    renderTypeList()
                } catch (e: Exception) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("无法删除")
                        .setMessage(e.message)
                        .setPositiveButton("确定", null)
                        .show()
                } finally {
                    ledger.close()
                }
            }
            .show()
    }

    private fun openCustomTypeCreator(customTypeId: String?) {
        val intent = Intent(this, AccountTypeCreateActivity::class.java)
        if (customTypeId != null) {
            intent.putExtra(AccountTypeCreateActivity.EXTRA_CUSTOM_TYPE_ID, customTypeId)
        }
        startActivityForResult(intent, REQ_CUSTOM_TYPE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CREATE_ACCOUNT && resultCode == RESULT_OK) {
            setResult(RESULT_OK, data)
            finish()
        } else if (requestCode == REQ_CUSTOM_TYPE && resultCode == RESULT_OK) {
            renderTypeList()
        }
    }
}
