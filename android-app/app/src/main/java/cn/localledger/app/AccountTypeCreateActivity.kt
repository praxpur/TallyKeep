package cn.localledger.app

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton

/** Full-screen custom account type create/edit page aligned with account_type_create_activity. */
class AccountTypeCreateActivity : Activity() {
    companion object {
        const val EXTRA_CUSTOM_TYPE_ID = "custom_type_id"
        const val EXTRA_SAVED_TYPE_ID = "saved_type_id"
        const val EXTRA_SAVED_TYPE_NAME = "saved_type_name"
    }

    private lateinit var ui: SettingsUi
    private var editingId: String? = null
    private lateinit var nameInput: EditText
    private lateinit var remarkInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        editingId = intent?.getStringExtra(EXTRA_CUSTOM_TYPE_ID)
        ui = SettingsUi.create(this)

        var existing: AccountTypes.Spec? = null
        val targetId = editingId
        if (targetId != null && targetId.trim().isNotEmpty()) {
            val ledger = Ledger(this)
            try {
                existing = AccountTypes.findCustomById(ledger.readableDatabase, targetId)
            } finally {
                ledger.close()
            }
            if (existing == null) {
                Toast.makeText(this, "账户类型不存在", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
        }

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

        val title = ui.label(if (existing == null) "自定义账户类型" else "编辑账户类型", 18, ui.text, false).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        bar.addView(title, LinearLayout.LayoutParams(0, ui.dp(56f), 1f))
        root.addView(bar, LinearLayout.LayoutParams(-1, ui.dp(56f)))

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = ui.col()
        ui.pad(content, 8, 8, 8, 24)

        val nameCard = ui.col()
        ui.pad(nameCard, 16, 12, 16, 12)
        nameCard.background = ui.segmentedShape(ui.surface, 0)
        nameCard.addView(ui.label("类型名称", 12, ui.muted, false))
        ui.gap(nameCard, 4)
        nameInput = EditText(this).apply {
            isSingleLine = true
            textSize = 14f
            hint = "类型名称"
            setTextColor(ui.text)
            setHintTextColor(ui.muted)
            backgroundTintList = ColorStateList.valueOf(ui.accent)
            filters = arrayOf(InputFilter.LengthFilter(30))
            if (existing != null) setText(existing.name)
        }
        nameCard.addView(nameInput, LinearLayout.LayoutParams(-1, -2))
        content.addView(nameCard, LinearLayout.LayoutParams(-1, -2))

        ui.gap(content, 2)

        val remarkCard = ui.col()
        ui.pad(remarkCard, 16, 12, 16, 12)
        remarkCard.background = ui.segmentedShape(ui.surface, 2)
        remarkCard.addView(ui.label("类型说明（选填）", 12, ui.muted, false))
        ui.gap(remarkCard, 4)
        remarkInput = EditText(this).apply {
            isSingleLine = true
            textSize = 14f
            hint = "类型说明（选填）"
            setTextColor(ui.text)
            setHintTextColor(ui.muted)
            backgroundTintList = ColorStateList.valueOf(ui.accent)
            filters = arrayOf(InputFilter.LengthFilter(100))
            if (existing != null) setText(existing.subtitle)
        }
        remarkCard.addView(remarkInput, LinearLayout.LayoutParams(-1, -2))
        content.addView(remarkCard, LinearLayout.LayoutParams(-1, -2))

        ui.gap(content, 32)
        val saveBtn = MaterialButton(this).apply {
            text = "保存"
            textSize = 15f
            cornerRadius = ui.dp(24f)
            backgroundTintList = ColorStateList.valueOf(ui.accent)
            setTextColor(if (ui.dark) Color.parseColor("#003258") else Color.WHITE)
            setOnClickListener { saveCustomType() }
        }
        val btnLp = LinearLayout.LayoutParams(-1, ui.dp(48f)).apply {
            leftMargin = ui.dp(8f)
            rightMargin = ui.dp(8f)
        }
        content.addView(saveBtn, btnLp)

        scroll.addView(content, LinearLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        AppearanceSettings.refreshIfChanged(this)
    }

    private fun saveCustomType() {
        val rawName = nameInput.text.toString().trim()
        val rawRemark = remarkInput.text.toString().trim()
        if (rawName.isEmpty()) {
            Toast.makeText(this, "请输入账户类型名称", Toast.LENGTH_SHORT).show()
            return
        }
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            val id = AccountTypes.saveCustom(db, editingId, rawName, rawRemark)
            LedgerWidgets.refreshAllAsync(this)
            val data = Intent()
                .putExtra(EXTRA_SAVED_TYPE_ID, id)
                .putExtra(EXTRA_SAVED_TYPE_NAME, rawName)
            setResult(RESULT_OK, data)
            finish()
        } catch (e: Exception) {
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        } finally {
            ledger.close()
        }
    }
}
