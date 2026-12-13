package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Full-screen tag and tag-group manager using Material 3 segmented list styling. */
class TagsActivity : Activity() {
    companion object {
        private val PALETTE = arrayOf(
            "#35618E", "#2E7D32", "#C62828", "#EF6C00",
            "#6A1B9A", "#00838F", "#AD1457", "#5D4037",
            "#455A64", "#F9A825"
        )

        @JvmStatic
        fun start(context: Context) {
            context.startActivity(Intent(context, TagsActivity::class.java))
        }

        private fun safeColor(hex: String): Int = try {
            Color.parseColor(hex)
        } catch (_: Exception) {
            Color.parseColor(TagStore.DEFAULT_COLOR)
        }
    }

    private var ui: SettingsUi? = null
    private lateinit var root: LinearLayout
    private lateinit var contentArea: LinearLayout
    private var selectedGroup = TagStore.DEFAULT_GROUP

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        val settingsUi = SettingsUi.create(this)
        ui = settingsUi
        root = settingsUi.applyWindow()
        setContentView(root)

        val bar = settingsUi.toolbar("标签管理") { finish() }
        val addBtn = settingsUi.label("+ 新增", 13, onPrimaryContainer(), true).apply {
            background = settingsUi.shape(primaryContainer(), 18f)
            setOnClickListener { showTagDialog(null) }
        }
        settingsUi.pad(addBtn, 14, 7, 14, 7)
        val addLp = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = settingsUi.dp(16f) }
        bar.addView(addBtn, addLp)
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        contentArea = settingsUi.col()
        root.addView(contentArea, LinearLayout.LayoutParams(-1, 0, 1f))
        render()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (ui != null) render()
    }

    private fun render() {
        val settingsUi = ui ?: return
        contentArea.removeAllViews()

        val allTags: List<TagStore.Tag>
        val groups: List<String>
        val ledger = Ledger(this)
        try {
            val db = ledger.readableDatabase
            allTags = TagStore.list(db)
            groups = TagStore.listGroups(db)
        } finally {
            ledger.close()
        }

        if (!groups.contains(selectedGroup)) {
            selectedGroup = groups[0]
        }

        val grouped = LinkedHashMap<String, MutableList<TagStore.Tag>>()
        for (g in groups) grouped[g] = ArrayList()
        for (tag in allTags) {
            grouped.getOrPut(tag.groupName) { ArrayList() }.add(tag)
        }

        val split = settingsUi.row().apply { gravity = Gravity.TOP }
        contentArea.addView(split, LinearLayout.LayoutParams(-1, 0, 1f))

        val groupScroll = ScrollView(this)
        val groupCol = settingsUi.col()
        settingsUi.pad(groupCol, 12, 8, 6, 16)
        val groupKeys = ArrayList(grouped.keys)
        val gCount = groupKeys.size
        val primaryContainer = primaryContainer()
        val onPrimaryContainer = onPrimaryContainer()
        for (i in 0 until gCount) {
            val g = groupKeys[i]
            val active = g == selectedGroup
            val gMode = if (gCount == 1) 3 else if (i == 0) 0 else if (i == gCount - 1) 2 else 1
            val item = settingsUi.label(g, 14, if (active) onPrimaryContainer else settingsUi.text, active).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = settingsUi.segmentedShape(if (active) primaryContainer else settingsUi.surface, gMode)
                setOnClickListener {
                    selectedGroup = g
                    render()
                }
                setOnLongClickListener {
                    showRenameGroupDialog(g)
                    true
                }
            }
            settingsUi.pad(item, 12, 12, 12, 12)
            val lp = LinearLayout.LayoutParams(-1, -2)
            if (i < gCount - 1) lp.bottomMargin = settingsUi.dp(2f)
            groupCol.addView(item, lp)
        }

        settingsUi.gap(groupCol, 10)
        val addGroupBtn = settingsUi.label("+ 分组", 13, settingsUi.accent, true).apply {
            gravity = Gravity.CENTER
            background = settingsUi.segmentedShape(settingsUi.surface, 3)
            setOnClickListener { showNewGroupDialog() }
        }
        settingsUi.pad(addGroupBtn, 10, 10, 10, 10)
        groupCol.addView(addGroupBtn, LinearLayout.LayoutParams(-1, -2))

        groupScroll.addView(groupCol)
        split.addView(groupScroll, LinearLayout.LayoutParams(settingsUi.dp(108f), -1))

        val itemScroll = ScrollView(this).apply { isFillViewport = true }
        val itemCol = settingsUi.col()
        settingsUi.pad(itemCol, 6, 8, 12, 16)

        val currentTags: List<TagStore.Tag> = grouped[selectedGroup] ?: emptyList()
        if (currentTags.isEmpty()) {
            val emptyCard = settingsUi.col().apply { gravity = Gravity.CENTER_HORIZONTAL }
            settingsUi.pad(emptyCard, 20, 48, 20, 48)
            val lottie = LottieAnimationView(this).apply {
                setAnimation("reference_puzzle.json")
                repeatCount = LottieDrawable.INFINITE
                playAnimation()
            }
            emptyCard.addView(lottie, LinearLayout.LayoutParams(settingsUi.dp(150f), settingsUi.dp(150f)))
            settingsUi.gap(emptyCard, 12)
            val emptyTv = settingsUi.label("该分组暂无标签", 13, settingsUi.muted, false).apply {
                gravity = Gravity.CENTER
            }
            emptyCard.addView(emptyTv)
            settingsUi.gap(emptyCard, 12)
            val createBtn = settingsUi.label("添加标签", 13, onPrimaryContainer, true).apply {
                background = settingsUi.shape(primaryContainer, 18f)
                setOnClickListener { showTagDialog(null) }
            }
            settingsUi.pad(createBtn, 16, 8, 16, 8)
            emptyCard.addView(createBtn, LinearLayout.LayoutParams(-2, -2))
            itemCol.addView(emptyCard, LinearLayout.LayoutParams(-1, -2))
        } else {
            for (i in currentTags.indices) {
                val tag = currentTags[i]
                val mode = if (currentTags.size == 1) 3 else if (i == 0) 0 else if (i == currentTags.size - 1) 2 else 1
                itemCol.addView(buildTagRow(tag, currentTags, i, mode), LinearLayout.LayoutParams(-1, -2))
                if (i < currentTags.size - 1) {
                    settingsUi.gap(itemCol, 2)
                }
            }
        }

        itemScroll.addView(itemCol)
        split.addView(itemScroll, LinearLayout.LayoutParams(0, -1, 1f))
    }

    private fun buildTagRow(tag: TagStore.Tag, groupTags: List<TagStore.Tag>, index: Int, mode: Int): View {
        val settingsUi = ui!!
        val r = settingsUi.row().apply {
            minimumHeight = settingsUi.dp(56f)
            background = settingsUi.segmentedShape(settingsUi.surface, mode)
        }
        settingsUi.pad(r, 16, 12, 10, 12)

        val dotBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(safeColor(tag.color))
        }
        val dot = View(this).apply { background = dotBg }
        val dotLp = LinearLayout.LayoutParams(settingsUi.dp(12f), settingsUi.dp(12f)).apply {
            rightMargin = settingsUi.dp(12f)
        }
        r.addView(dot, dotLp)

        val nameTv = settingsUi.label(tag.name, 15, settingsUi.text, true).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        r.addView(nameTv, LinearLayout.LayoutParams(0, -2, 1f))

        val up = settingsUi.label("↑", 16, if (index > 0) settingsUi.accent else settingsUi.muted, true)
        settingsUi.pad(up, 10, 6, 8, 6)
        if (index > 0) {
            up.setOnClickListener { swapTagOrder(groupTags, index, index - 1) }
        }
        r.addView(up)

        val down = settingsUi.label("↓", 16, if (index < groupTags.size - 1) settingsUi.accent else settingsUi.muted, true)
        settingsUi.pad(down, 8, 6, 8, 6)
        if (index < groupTags.size - 1) {
            down.setOnClickListener { swapTagOrder(groupTags, index, index + 1) }
        }
        r.addView(down)

        r.setOnClickListener { showTagDialog(tag) }
        return r
    }

    private fun swapTagOrder(groupTags: List<TagStore.Tag>, from: Int, to: Int) {
        val ids = ArrayList<String>(groupTags.size)
        for (t in groupTags) ids.add(t.id)
        val moved = ids[from]
        ids[from] = ids[to]
        ids[to] = moved

        val ledger = Ledger(this)
        try {
            TagStore.reorder(ledger.writableDatabase, ids)
        } finally {
            ledger.close()
        }
        render()
    }

    private fun showTagDialog(existing: TagStore.Tag?) {
        val settingsUi = ui ?: return
        val form = settingsUi.col()
        settingsUi.pad(form, 20, 8, 20, 4)

        form.addView(settingsUi.label("所属分组", 13, settingsUi.muted, false))
        val groupInput = EditText(this).apply {
            hint = "分组名称"
            isSingleLine = true
            setText(existing?.groupName ?: selectedGroup)
        }
        form.addView(groupInput)

        settingsUi.gap(form, 10)
        form.addView(settingsUi.label("标签名称", 13, settingsUi.muted, false))
        val nameInput = EditText(this).apply {
            hint = "例如：聚餐、报销、出差"
            isSingleLine = true
            if (existing != null) {
                setText(existing.name)
                setSelection(length())
            }
        }
        form.addView(nameInput)

        settingsUi.gap(form, 12)
        form.addView(settingsUi.label("标签颜色", 13, settingsUi.muted, false))
        settingsUi.gap(form, 6)

        val chosenColor = arrayOf(existing?.color ?: PALETTE[0])
        val colorScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val colorRow = settingsUi.row()
        val swatches = ArrayList<View>()
        for (hex in PALETTE) {
            val swatch = View(this)
            val lp = LinearLayout.LayoutParams(settingsUi.dp(30f), settingsUi.dp(30f)).apply {
                rightMargin = settingsUi.dp(10f)
            }
            swatches.add(swatch)
            swatch.setOnClickListener {
                chosenColor[0] = hex
                updateSwatches(swatches, chosenColor[0])
            }
            colorRow.addView(swatch, lp)
        }
        updateSwatches(swatches, chosenColor[0])
        colorScroll.addView(colorRow)
        form.addView(colorScroll)

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "新增标签" else "编辑标签")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)

        if (existing != null) {
            builder.setNeutralButton("删除") { _, _ -> confirmDeleteTag(existing) }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val g = groupInput.text.toString().trim()
                val n = nameInput.text.toString().trim()
                if (n.isEmpty()) {
                    Toast.makeText(this, "请输入标签名称", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val ledger = Ledger(this)
                try {
                    TagStore.save(ledger.writableDatabase, existing?.id, g, n, chosenColor[0])
                    selectedGroup = TagStore.normalizeGroup(g)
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

    private fun updateSwatches(swatches: List<View>, activeHex: String) {
        val settingsUi = ui ?: return
        val count = minOf(swatches.size, PALETTE.size)
        for (i in 0 until count) {
            val hex = PALETTE[i]
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(safeColor(hex))
                if (hex.equals(activeHex, ignoreCase = true)) {
                    setStroke(settingsUi.dp(3f), settingsUi.text)
                }
            }
            swatches[i].background = bg
        }
    }

    private fun confirmDeleteTag(tag: TagStore.Tag) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除标签")
            .setMessage("确定删除标签“${tag.name}”？已有账单记录不会被删除。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                val ledger = Ledger(this)
                try {
                    TagStore.delete(ledger.writableDatabase, tag.id)
                } finally {
                    ledger.close()
                }
                render()
            }
            .show()
    }

    private fun showNewGroupDialog() {
        val settingsUi = ui ?: return
        val input = EditText(this).apply {
            hint = "输入新分组名称"
            isSingleLine = true
        }
        val wrap = settingsUi.col()
        settingsUi.pad(wrap, 20, 8, 20, 0)
        wrap.addView(input)

        MaterialAlertDialogBuilder(this)
            .setTitle("新增分组")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val g = input.text.toString().trim()
                if (g.isEmpty()) return@setPositiveButton
                selectedGroup = g
                showTagDialog(null)
            }
            .show()
    }

    private fun showRenameGroupDialog(oldGroup: String) {
        val settingsUi = ui ?: return
        val input = EditText(this).apply {
            setText(oldGroup)
            setSelection(length())
            isSingleLine = true
        }
        val wrap = settingsUi.col()
        settingsUi.pad(wrap, 20, 8, 20, 0)
        wrap.addView(input)

        MaterialAlertDialogBuilder(this)
            .setTitle("重命名分组")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val next = input.text.toString().trim()
                if (next.isEmpty()) return@setPositiveButton
                val ledger = Ledger(this)
                try {
                    TagStore.renameGroup(ledger.writableDatabase, oldGroup, next)
                    selectedGroup = next
                } finally {
                    ledger.close()
                }
                render()
            }
            .show()
    }

    private fun primaryContainer(): Int = Color.parseColor(if (ui?.dark == true) "#184974" else "#D1E4FF")

    private fun onPrimaryContainer(): Int = Color.parseColor(if (ui?.dark == true) "#D1E4FF" else "#184974")
}
