package cn.localledger.app

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Reusable paged icon-grid picker modeled after Xiaobu's multi-page category selector. */
object CategoryPicker {

    fun interface OnCategorySelected {
        fun onSelected(category: CategoryStore.Category)
    }

    fun interface OnIconSelected {
        fun onSelected(choice: ReferenceCategoryIcon.IconChoice)
    }

    class GridItem(
        @JvmField val id: String,
        @JvmField val label: String,
        @JvmField val iconRes: Int,
        @JvmField val payload: Any?
    )

    private fun dp(c: Context, n: Int): Int =
        (n * c.resources.displayMetrics.density).roundToInt()

    private fun isDark(c: Context): Boolean =
        (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun rounded(color: Int, radiusPx: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx.toFloat()
        }

    private fun toCategoryItems(
        categories: List<CategoryStore.Category>,
        incoming: Boolean
    ): ArrayList<GridItem> {
        val items = ArrayList<GridItem>(categories.size)
        for (c in categories) {
            items.add(
                GridItem(
                    c.id,
                    c.name,
                    ReferenceCategoryIcon.resource(c.iconKey, c.name, incoming),
                    c
                )
            )
        }
        return items
    }

    @JvmStatic
    fun createCategoryPager(
        context: Context,
        categories: List<CategoryStore.Category>,
        selectedId: String?,
        incoming: Boolean,
        columns: Int,
        rows: Int,
        listener: OnCategorySelected?
    ): View {
        val items = toCategoryItems(categories, incoming)
        return buildPagedGrid(context, items, selectedId, incoming, columns, rows, true) { item ->
            val cat = item.payload as? CategoryStore.Category
            if (listener != null && cat != null) {
                listener.onSelected(cat)
            }
        }
    }

    /** Renders all categories in a single non-paged vertical grid with uniform columns per full row. */
    @JvmStatic
    fun createCategoryGrid(
        context: Context,
        categories: List<CategoryStore.Category>,
        selectedId: String?,
        incoming: Boolean,
        columns: Int,
        listener: OnCategorySelected?
    ): View {
        val items = toCategoryItems(categories, incoming)
        return buildSingleGrid(context, items, selectedId, incoming, columns, true) { item ->
            val cat = item.payload as? CategoryStore.Category
            if (listener != null && cat != null) {
                listener.onSelected(cat)
            }
        }
    }

    /** Text-only 4x3 capsule pill category pager aligned with Xiaoxing detail_create_fragment. */
    @JvmStatic
    fun createPillCategoryPager(
        context: Context,
        categories: List<CategoryStore.Category>,
        selectedId: String?,
        columns: Int,
        rows: Int,
        listener: OnCategorySelected?
    ): View {
        val items = ArrayList<GridItem>(categories.size)
        for (c in categories) {
            items.add(GridItem(c.id, c.name, 0, c))
        }
        return buildPagedPillGrid(context, items, selectedId, columns, rows) { item ->
            val cat = item.payload as? CategoryStore.Category
            if (listener != null && cat != null) {
                listener.onSelected(cat)
            }
        }
    }

    @JvmStatic
    fun createIconPager(
        context: Context,
        selectedIconKey: String?,
        incoming: Boolean,
        columns: Int,
        rows: Int,
        listener: OnIconSelected?
    ): View {
        val choices = ReferenceCategoryIcon.customChoices()
        val items = ArrayList<GridItem>(choices.size)
        for (choice in choices) {
            items.add(GridItem(choice.key, "", choice.resId, choice))
        }
        return buildPagedGrid(context, items, selectedIconKey, incoming, columns, rows, false) { item ->
            val choice = item.payload as? ReferenceCategoryIcon.IconChoice
            if (listener != null && choice != null) {
                listener.onSelected(choice)
            }
        }
    }

    private fun interface OnGridItemClick {
        fun onClick(item: GridItem)
    }

    private class GridPalette(context: Context, incoming: Boolean) {
        val dark: Boolean = isDark(context)
        val ink: Int = if (dark) 0xffe1e2e8.toInt() else 0xff191c20.toInt()
        val mutedInk: Int = if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
        val unselectedBg: Int = if (dark) 0xff272a2f.toInt() else 0xffe6e8ee.toInt()
        val unselectedIconTint: Int = if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
        val selectedBg: Int = if (incoming) {
            if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
        } else {
            if (dark) 0xffa0cafd.toInt() else 0xff35618e.toInt()
        }
        val selectedIconTint: Int = if (dark) 0xff003258.toInt() else 0xffffffff.toInt()
    }

    private class CellViews(
        val itemId: String,
        val badge: ImageView,
        val label: TextView?
    )

    private fun applyCellSelection(
        cell: CellViews,
        palette: GridPalette,
        selected: Boolean,
        badgeSize: Int
    ) {
        cell.badge.imageTintList = ColorStateList.valueOf(
            if (selected) palette.selectedIconTint else palette.unselectedIconTint
        )
        cell.badge.background = rounded(
            if (selected) palette.selectedBg else palette.unselectedBg,
            badgeSize / 2
        )
        if (cell.label != null) {
            cell.label.setTextColor(
                if (selected) (if (palette.dark) palette.selectedBg else palette.ink) else palette.mutedInk
            )
            cell.label.setTypeface(Typeface.DEFAULT, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun populateGridRows(
        context: Context,
        container: LinearLayout,
        items: List<GridItem>,
        startIndex: Int,
        rows: Int,
        columns: Int,
        rowHeightDp: Int,
        showLabels: Boolean,
        palette: GridPalette,
        currentSelection: Array<String?>,
        boundCells: MutableList<CellViews>?,
        onSelectedVisualUpdate: Runnable?,
        onClick: OnGridItemClick?
    ) {
        container.removeAllViews()
        val safeCols = max(1, columns)
        val badgeSize = dp(context, if (showLabels) 38 else 40)
        val iconPad = dp(context, 9)

        for (r in 0 until rows) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (c in 0 until safeCols) {
                val idx = startIndex + r * safeCols + c
                if (idx >= items.size) {
                    rowLayout.addView(
                        View(context),
                        LinearLayout.LayoutParams(0, dp(context, rowHeightDp), 1f)
                    )
                    continue
                }
                val item = items[idx]
                val selected = item.id == currentSelection[0]

                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(context, 2), dp(context, 4), dp(context, 2), dp(context, 4))
                    if (item.label.isNotEmpty()) contentDescription = item.label
                }

                val badge = ImageView(context).apply {
                    setPadding(iconPad, iconPad, iconPad, iconPad)
                    setImageResource(item.iconRes)
                }
                cell.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

                var label: TextView? = null
                if (showLabels) {
                    label = TextView(context).apply {
                        text = item.label
                        textSize = 11f
                        setSingleLine(true)
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                    }
                    val lp = LinearLayout.LayoutParams(-1, -2).apply {
                        topMargin = dp(context, 4)
                    }
                    cell.addView(label, lp)
                }

                val views = CellViews(item.id, badge, label)
                applyCellSelection(views, palette, selected, badgeSize)
                boundCells?.add(views)

                cell.setOnClickListener {
                    currentSelection[0] = item.id
                    onSelectedVisualUpdate?.run()
                    onClick?.onClick(item)
                }
                rowLayout.addView(cell, LinearLayout.LayoutParams(0, dp(context, rowHeightDp), 1f))
            }
            container.addView(rowLayout, LinearLayout.LayoutParams(-1, dp(context, rowHeightDp)))
        }
    }

    private fun buildSingleGrid(
        context: Context,
        items: List<GridItem>,
        initialSelectedId: String?,
        incoming: Boolean,
        columns: Int,
        showLabels: Boolean,
        onClick: OnGridItemClick?
    ): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val safeCols = max(1, columns)
        val rows = max(1, (items.size + safeCols - 1) / safeCols)
        val rowHeightDp = if (showLabels) 68 else 50
        val badgeSize = dp(context, if (showLabels) 38 else 40)
        val palette = GridPalette(context, incoming)
        val currentSelection = arrayOf(initialSelectedId)
        val boundCells = ArrayList<CellViews>(items.size)

        populateGridRows(
            context,
            root,
            items,
            0,
            rows,
            safeCols,
            rowHeightDp,
            showLabels,
            palette,
            currentSelection,
            boundCells,
            {
                for (cell in boundCells) {
                    applyCellSelection(
                        cell, palette, cell.itemId == currentSelection[0], badgeSize
                    )
                }
            },
            onClick
        )
        return root
    }

    private fun buildPagedGrid(
        context: Context,
        items: List<GridItem>,
        initialSelectedId: String?,
        incoming: Boolean,
        columns: Int,
        rows: Int,
        showLabels: Boolean,
        onClick: OnGridItemClick?
    ): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val perPage = max(1, columns * rows)
        val pageCount = max(1, (items.size + perPage - 1) / perPage)
        val rowHeightDp = if (showLabels) 68 else 50
        val pagerHeight = dp(context, rows * rowHeightDp + 4)

        val pager = ViewPager2(context).apply {
            orientation = ViewPager2.ORIENTATION_HORIZONTAL
            offscreenPageLimit = min(2, pageCount)
        }

        val dots = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val dotsParams = LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(context, 4)
            bottomMargin = dp(context, 2)
        }

        val currentSelection = arrayOf(initialSelectedId)
        val currentPage = intArrayOf(0)
        if (initialSelectedId != null) {
            for (i in items.indices) {
                if (initialSelectedId == items[i].id) {
                    currentPage[0] = i / perPage
                    break
                }
            }
        }

        val updateDots = Runnable {
            dots.removeAllViews()
            if (pageCount <= 1) {
                dots.visibility = View.GONE
                return@Runnable
            }
            dots.visibility = View.VISIBLE
            val dark = isDark(context)
            val activeColor = if (incoming) {
                if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
            } else {
                if (dark) 0xffa0cafd.toInt() else 0xff35618e.toInt()
            }
            val inactiveColor = if (dark) 0xff42474e.toInt() else 0xffc3c7cf.toInt()
            for (p in 0 until pageCount) {
                val targetPage = p
                val dot = View(context)
                val active = p == currentPage[0]
                dot.background = rounded(if (active) activeColor else inactiveColor, dp(context, 4))
                val dpLayout = LinearLayout.LayoutParams(
                    dp(context, if (active) 16 else 6), dp(context, 6)
                ).apply {
                    setMargins(dp(context, 3), dp(context, 2), dp(context, 3), dp(context, 2))
                }
                dot.setOnClickListener { pager.setCurrentItem(targetPage, true) }
                dots.addView(dot, dpLayout)
            }
        }

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val page = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                return object : RecyclerView.ViewHolder(page) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val page = holder.itemView as LinearLayout
                val palette = GridPalette(context, incoming)
                populateGridRows(
                    context,
                    page,
                    items,
                    position * perPage,
                    rows,
                    columns,
                    rowHeightDp,
                    showLabels,
                    palette,
                    currentSelection,
                    null,
                    { notifyDataSetChanged() },
                    onClick
                )
            }

            override fun getItemCount(): Int = pageCount
        }

        pager.adapter = adapter
        pager.setCurrentItem(currentPage[0], false)
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPage[0] = position
                updateDots.run()
            }
        })
        updateDots.run()

        root.addView(pager, LinearLayout.LayoutParams(-1, pagerHeight))
        root.addView(dots, dotsParams)
        return root
    }

    private fun buildPagedPillGrid(
        context: Context,
        items: List<GridItem>,
        initialSelectedId: String?,
        columns: Int,
        rows: Int,
        onClick: OnGridItemClick?
    ): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val safeCols = max(1, columns)
        val safeRows = max(1, rows)
        val perPage = safeCols * safeRows
        val pageCount = max(1, (items.size + perPage - 1) / perPage)
        val visibleRows = if (pageCount > 1) {
            safeRows
        } else {
            max(1, min(safeRows, (items.size + safeCols - 1) / safeCols))
        }
        val pillHeight = dp(context, 34)
        val spacing = dp(context, 8)
        val horizontalPad = dp(context, 16)
        val pagerHeight = visibleRows * pillHeight + max(0, visibleRows - 1) * spacing + dp(context, 2)

        val pager = ViewPager2(context).apply {
            orientation = ViewPager2.ORIENTATION_HORIZONTAL
            offscreenPageLimit = min(2, pageCount)
        }

        val dots = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val dotsParams = LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(context, 6)
            bottomMargin = dp(context, 2)
        }

        val currentSelection = arrayOf(initialSelectedId)
        val currentPage = intArrayOf(0)
        if (initialSelectedId != null) {
            for (i in items.indices) {
                if (initialSelectedId == items[i].id) {
                    currentPage[0] = i / perPage
                    break
                }
            }
        }

        val updateDots = Runnable {
            dots.removeAllViews()
            if (pageCount <= 1) {
                dots.visibility = View.GONE
                return@Runnable
            }
            dots.visibility = View.VISIBLE
            val dark = isDark(context)
            val activeColor = if (dark) 0xffa0cafd.toInt() else 0xff35618e.toInt()
            val inactiveColor = if (dark) 0xff464752.toInt() else 0xffc7cbd6.toInt()
            for (p in 0 until pageCount) {
                val targetPage = p
                val dot = View(context)
                val active = p == currentPage[0]
                dot.background = rounded(if (active) activeColor else inactiveColor, dp(context, 3))
                val dpLayout = LinearLayout.LayoutParams(
                    dp(context, if (active) 14 else 5), dp(context, 5)
                ).apply {
                    setMargins(dp(context, 3), dp(context, 2), dp(context, 3), dp(context, 2))
                }
                dot.setOnClickListener { pager.setCurrentItem(targetPage, true) }
                dots.addView(dot, dpLayout)
            }
        }

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val page = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(horizontalPad, 0, horizontalPad, 0)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                return object : RecyclerView.ViewHolder(page) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val page = holder.itemView as LinearLayout
                page.removeAllViews()
                val dark = isDark(context)
                val activeBg = if (dark) 0xffa0cafd.toInt() else 0xff35618e.toInt()
                val activeText = if (dark) 0xff003258.toInt() else 0xffffffff.toInt()
                val inactiveBg = if (dark) 0xff272a2f.toInt() else 0xffeceef4.toInt()
                val inactiveText = if (dark) 0xffe1e2e8.toInt() else 0xff191c20.toInt()
                val rippleColor = if (dark) 0x26ffffff else 0x1a000000
                val radius = dp(context, 18)

                val start = position * perPage
                for (r in 0 until visibleRows) {
                    val rowLayout = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    for (c in 0 until safeCols) {
                        val idx = start + r * safeCols + c
                        val cellParams = LinearLayout.LayoutParams(0, pillHeight, 1f)
                        if (c > 0) cellParams.leftMargin = spacing
                        if (idx >= items.size) {
                            rowLayout.addView(View(context), cellParams)
                            continue
                        }
                        val item = items[idx]
                        val selected = item.id == currentSelection[0]

                        val pill = TextView(context).apply {
                            text = item.label
                            textSize = 13f
                            setSingleLine(true)
                            ellipsize = TextUtils.TruncateAt.END
                            gravity = Gravity.CENTER
                            setPadding(dp(context, 6), 0, dp(context, 6), 0)
                            setTextColor(if (selected) activeText else inactiveText)
                            if (selected) {
                                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                            }
                            background = RippleDrawable(
                                ColorStateList.valueOf(rippleColor),
                                rounded(if (selected) activeBg else inactiveBg, radius),
                                null
                            )
                            contentDescription = item.label
                            setOnClickListener {
                                currentSelection[0] = item.id
                                notifyDataSetChanged()
                                onClick?.onClick(item)
                            }
                        }
                        rowLayout.addView(pill, cellParams)
                    }
                    val rowParams = LinearLayout.LayoutParams(-1, pillHeight)
                    if (r > 0) rowParams.topMargin = spacing
                    page.addView(rowLayout, rowParams)
                }
            }

            override fun getItemCount(): Int = pageCount
        }

        pager.adapter = adapter
        pager.setCurrentItem(currentPage[0], false)
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPage[0] = position
                updateDots.run()
            }
        })
        updateDots.run()

        root.addView(pager, LinearLayout.LayoutParams(-1, pagerHeight))
        root.addView(dots, dotsParams)
        return root
    }
}
