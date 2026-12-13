package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Full-screen member & role manager using Material 3 segmented list styling. */
class MembersActivity : Activity() {
    companion object {
        @JvmStatic
        fun start(context: Context) {
            context.startActivity(Intent(context, MembersActivity::class.java))
        }
    }

    private var ui: SettingsUi? = null
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        val settingsUi = SettingsUi.create(this)
        ui = settingsUi
        val root = settingsUi.applyWindow()
        setContentView(root)

        val bar = settingsUi.toolbar("成员管理") { finish() }
        val addBtn = settingsUi.label("+ 新增", 13, onPrimaryContainer(), true).apply {
            background = settingsUi.shape(primaryContainer(), 18f)
            setOnClickListener { showMemberDialog(null) }
        }
        settingsUi.pad(addBtn, 14, 7, 14, 7)
        val addLp = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = settingsUi.dp(16f) }
        bar.addView(addBtn, addLp)
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this).apply { isFillViewport = true }
        listContainer = settingsUi.col()
        settingsUi.pad(listContainer, 12, 8, 12, 16)
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        render()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (ui != null) render()
    }

    private fun render() {
        val settingsUi = ui ?: return
        listContainer.removeAllViews()

        val members: List<MemberStore.Member>
        val ledger = Ledger(this)
        try {
            members = MemberStore.list(ledger.readableDatabase)
        } finally {
            ledger.close()
        }

        if (members.isEmpty()) {
            val empty = settingsUi.col().apply { gravity = Gravity.CENTER_HORIZONTAL }
            settingsUi.pad(empty, 24, 64, 24, 48)
            val lottie = LottieAnimationView(this).apply {
                setAnimation("reference_dragon.json")
                repeatCount = LottieDrawable.INFINITE
                playAnimation()
            }
            empty.addView(lottie, LinearLayout.LayoutParams(settingsUi.dp(180f), settingsUi.dp(180f)))
            settingsUi.gap(empty, 12)
            val emptyTv = settingsUi.label("暂无成员", 13, settingsUi.muted, false).apply {
                gravity = Gravity.CENTER
            }
            empty.addView(emptyTv)
            settingsUi.gap(empty, 14)
            val createBtn = settingsUi.label("新增成员", 13, onPrimaryContainer(), true).apply {
                background = settingsUi.shape(primaryContainer(), 18f)
                setOnClickListener { showMemberDialog(null) }
            }
            settingsUi.pad(createBtn, 16, 8, 16, 8)
            empty.addView(createBtn, LinearLayout.LayoutParams(-2, -2))
            listContainer.addView(empty, LinearLayout.LayoutParams(-1, -2))
            return
        }

        for (i in members.indices) {
            val member = members[i]
            val mode = if (members.size == 1) 3 else if (i == 0) 0 else if (i == members.size - 1) 2 else 1
            listContainer.addView(buildMemberRow(member, members, i, mode), LinearLayout.LayoutParams(-1, -2))
            if (i < members.size - 1) {
                settingsUi.gap(listContainer, 2)
            }
        }
    }

    private fun buildMemberRow(
        member: MemberStore.Member,
        all: List<MemberStore.Member>,
        index: Int,
        mode: Int
    ): View {
        val settingsUi = ui!!
        val r = settingsUi.row().apply {
            minimumHeight = settingsUi.dp(56f)
            background = settingsUi.segmentedShape(settingsUi.surface, mode)
        }
        settingsUi.pad(r, 16, 12, 10, 12)

        val avatarBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(primaryContainer())
        }
        val avatar = TextView(this).apply {
            text = if (member.name.isEmpty()) "成" else member.name.substring(0, 1)
            textSize = 13f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(onPrimaryContainer())
            gravity = Gravity.CENTER
            background = avatarBg
        }
        val avLp = LinearLayout.LayoutParams(settingsUi.dp(28f), settingsUi.dp(28f)).apply {
            rightMargin = settingsUi.dp(14f)
        }
        r.addView(avatar, avLp)

        val textCol = settingsUi.col()
        val nameTv = settingsUi.label(member.name, 16, settingsUi.text, true).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(nameTv)

        if (!member.roleNote.isNullOrEmpty()) {
            val roleTv = settingsUi.label(member.roleNote, 12, settingsUi.muted, false)
            settingsUi.pad(roleTv, 0, 2, 0, 0)
            textCol.addView(roleTv)
        }
        r.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

        val up = settingsUi.label("↑", 16, if (index > 0) settingsUi.accent else settingsUi.muted, true)
        settingsUi.pad(up, 10, 6, 8, 6)
        if (index > 0) {
            up.setOnClickListener { swapOrder(all, index, index - 1) }
        }
        r.addView(up)

        val down = settingsUi.label("↓", 16, if (index < all.size - 1) settingsUi.accent else settingsUi.muted, true)
        settingsUi.pad(down, 8, 6, 8, 6)
        if (index < all.size - 1) {
            down.setOnClickListener { swapOrder(all, index, index + 1) }
        }
        r.addView(down)

        r.setOnClickListener { showMemberDialog(member) }
        return r
    }

    private fun swapOrder(all: List<MemberStore.Member>, from: Int, to: Int) {
        val ids = ArrayList<String>(all.size)
        for (m in all) ids.add(m.id)
        val moved = ids[from]
        ids[from] = ids[to]
        ids[to] = moved

        val ledger = Ledger(this)
        try {
            MemberStore.reorder(ledger.writableDatabase, ids)
        } finally {
            ledger.close()
        }
        render()
    }

    private fun showMemberDialog(existing: MemberStore.Member?) {
        val settingsUi = ui ?: return
        val form = settingsUi.col()
        settingsUi.pad(form, 20, 8, 20, 4)

        form.addView(settingsUi.label("成员名称", 13, settingsUi.muted, false))
        val nameInput = EditText(this).apply {
            hint = "例如：本人、配偶、父母"
            isSingleLine = true
            if (existing != null) {
                setText(existing.name)
                setSelection(length())
            }
        }
        form.addView(nameInput)

        settingsUi.gap(form, 10)
        form.addView(settingsUi.label("角色说明（选填）", 13, settingsUi.muted, false))
        val roleInput = EditText(this).apply {
            hint = "例如：家庭公用、公司报销"
            isSingleLine = true
            if (existing != null) {
                setText(existing.roleNote)
            }
        }
        form.addView(roleInput)

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "新增成员" else "编辑成员")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)

        if (existing != null) {
            builder.setNeutralButton("删除") { _, _ -> confirmDeleteMember(existing) }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val role = roleInput.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, "请输入成员名称", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val ledger = Ledger(this)
                try {
                    MemberStore.save(ledger.writableDatabase, existing?.id, name, role)
                    dialog.dismiss()
                    render()
                } catch (e: Exception) {
                    Toast.makeText(this, e.message ?: "保存失败", Toast.LENGTH_SHORT).show()
                } finally {
                    ledger.close()
                }
            }
        }
        dialog.show()
    }

    private fun primaryContainer(): Int = Color.parseColor(if (ui?.dark == true) "#184974" else "#D1E4FF")

    private fun onPrimaryContainer(): Int = Color.parseColor(if (ui?.dark == true) "#D1E4FF" else "#184974")

    private fun confirmDeleteMember(member: MemberStore.Member) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除成员")
            .setMessage("确定删除成员“${member.name}”？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                val ledger = Ledger(this)
                try {
                    MemberStore.delete(ledger.writableDatabase, member.id)
                } finally {
                    ledger.close()
                }
                render()
            }
            .show()
    }
}
