package cn.localledger.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import java.util.ArrayList;
import java.util.List;

/** Reusable paged icon-grid picker modeled after Xiaobu's multi-page category selector. */
public final class CategoryPicker {
  public interface OnCategorySelected {
    void onSelected(CategoryStore.Category category);
  }

  public interface OnIconSelected {
    void onSelected(ReferenceCategoryIcon.IconChoice choice);
  }

  public static final class GridItem {
    public final String id;
    public final String label;
    public final int iconRes;
    public final Object payload;

    GridItem(String id, String label, int iconRes, Object payload) {
      this.id = id;
      this.label = label;
      this.iconRes = iconRes;
      this.payload = payload;
    }
  }

  private CategoryPicker() {}

  private static int dp(Context c, int n) {
    return Math.round(n * c.getResources().getDisplayMetrics().density);
  }

  private static boolean isDark(Context c) {
    return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_YES;
  }

  private static GradientDrawable rounded(int color, int radiusPx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(radiusPx);
    return d;
  }

  private static ArrayList<GridItem> toCategoryItems(
      List<CategoryStore.Category> categories, boolean incoming) {
    ArrayList<GridItem> items = new ArrayList<>(categories.size());
    for (CategoryStore.Category c : categories) {
      items.add(new GridItem(
          c.id,
          c.name,
          ReferenceCategoryIcon.resource(c.iconKey, c.name, incoming),
          c));
    }
    return items;
  }

  public static View createCategoryPager(
      Context context,
      List<CategoryStore.Category> categories,
      String selectedId,
      boolean incoming,
      int columns,
      int rows,
      OnCategorySelected listener) {
    ArrayList<GridItem> items = toCategoryItems(categories, incoming);
    return buildPagedGrid(context, items, selectedId, incoming, columns, rows, true, item -> {
      if (listener != null && item.payload instanceof CategoryStore.Category) {
        listener.onSelected((CategoryStore.Category) item.payload);
      }
    });
  }

  /** Renders all categories in a single non-paged vertical grid with uniform columns per full row. */
  public static View createCategoryGrid(
      Context context,
      List<CategoryStore.Category> categories,
      String selectedId,
      boolean incoming,
      int columns,
      OnCategorySelected listener) {
    ArrayList<GridItem> items = toCategoryItems(categories, incoming);
    return buildSingleGrid(context, items, selectedId, incoming, columns, true, item -> {
      if (listener != null && item.payload instanceof CategoryStore.Category) {
        listener.onSelected((CategoryStore.Category) item.payload);
      }
    });
  }

  /** Text-only 4x3 capsule pill category pager aligned with Xiaoxing detail_create_fragment. */
  public static View createPillCategoryPager(
      Context context,
      List<CategoryStore.Category> categories,
      String selectedId,
      int columns,
      int rows,
      OnCategorySelected listener) {
    ArrayList<GridItem> items = new ArrayList<>(categories.size());
    for (CategoryStore.Category c : categories) {
      items.add(new GridItem(c.id, c.name, 0, c));
    }
    return buildPagedPillGrid(context, items, selectedId, columns, rows, item -> {
      if (listener != null && item.payload instanceof CategoryStore.Category) {
        listener.onSelected((CategoryStore.Category) item.payload);
      }
    });
  }

  public static View createIconPager(
      Context context,
      String selectedIconKey,
      boolean incoming,
      int columns,
      int rows,
      OnIconSelected listener) {
    List<ReferenceCategoryIcon.IconChoice> choices = ReferenceCategoryIcon.customChoices();
    ArrayList<GridItem> items = new ArrayList<>(choices.size());
    for (ReferenceCategoryIcon.IconChoice choice : choices) {
      items.add(new GridItem(choice.key, "", choice.resId, choice));
    }
    return buildPagedGrid(context, items, selectedIconKey, incoming, columns, rows, false, item -> {
      if (listener != null && item.payload instanceof ReferenceCategoryIcon.IconChoice) {
        listener.onSelected((ReferenceCategoryIcon.IconChoice) item.payload);
      }
    });
  }

  private interface OnGridItemClick {
    void onClick(GridItem item);
  }

  private static final class GridPalette {
    final boolean dark;
    final int ink;
    final int mutedInk;
    final int unselectedBg;
    final int unselectedIconTint;
    final int selectedBg;
    final int selectedIconTint;

    GridPalette(Context context, boolean incoming) {
      dark = isDark(context);
      ink = dark ? 0xffe1e2e8 : 0xff191c20;
      mutedInk = dark ? 0xffc3c7cf : 0xff42474e;
      unselectedBg = dark ? 0xff272a2f : 0xffe6e8ee;
      unselectedIconTint = dark ? 0xffc3c7cf : 0xff42474e;
      selectedBg = incoming
          ? (dark ? 0xff5dd4b1 : 0xff0d7a5f)
          : (dark ? 0xffa0cafd : 0xff35618e);
      selectedIconTint = dark ? 0xff003258 : 0xffffffff;
    }
  }

  private static final class CellViews {
    final String itemId;
    final ImageView badge;
    final TextView label;

    CellViews(String itemId, ImageView badge, TextView label) {
      this.itemId = itemId;
      this.badge = badge;
      this.label = label;
    }
  }

  private static void applyCellSelection(
      Context context, CellViews cell, GridPalette palette, boolean selected, int badgeSize) {
    cell.badge.setImageTintList(
        ColorStateList.valueOf(selected ? palette.selectedIconTint : palette.unselectedIconTint));
    cell.badge.setBackground(
        rounded(selected ? palette.selectedBg : palette.unselectedBg, badgeSize / 2));
    if (cell.label != null) {
      cell.label.setTextColor(
          selected ? (palette.dark ? palette.selectedBg : palette.ink) : palette.mutedInk);
      cell.label.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }
  }

  private static void populateGridRows(
      Context context,
      LinearLayout container,
      List<GridItem> items,
      int startIndex,
      int rows,
      int columns,
      int rowHeightDp,
      boolean showLabels,
      GridPalette palette,
      String[] currentSelection,
      List<CellViews> boundCells,
      Runnable onSelectedVisualUpdate,
      OnGridItemClick onClick) {
    container.removeAllViews();
    int safeCols = Math.max(1, columns);
    int badgeSize = dp(context, showLabels ? 38 : 40);
    int iconPad = dp(context, 9);

    for (int r = 0; r < rows; r++) {
      LinearLayout rowLayout = new LinearLayout(context);
      rowLayout.setOrientation(LinearLayout.HORIZONTAL);
      for (int c = 0; c < safeCols; c++) {
        int idx = startIndex + r * safeCols + c;
        if (idx >= items.size()) {
          rowLayout.addView(
              new View(context),
              new LinearLayout.LayoutParams(0, dp(context, rowHeightDp), 1));
          continue;
        }
        GridItem item = items.get(idx);
        boolean selected = item.id.equals(currentSelection[0]);

        LinearLayout cell = new LinearLayout(context);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(context, 2), dp(context, 4), dp(context, 2), dp(context, 4));
        if (!item.label.isEmpty()) cell.setContentDescription(item.label);

        ImageView badge = new ImageView(context);
        badge.setPadding(iconPad, iconPad, iconPad, iconPad);
        badge.setImageResource(item.iconRes);
        cell.addView(badge, new LinearLayout.LayoutParams(badgeSize, badgeSize));

        TextView label = null;
        if (showLabels) {
          label = new TextView(context);
          label.setText(item.label);
          label.setTextSize(11);
          label.setSingleLine(true);
          label.setEllipsize(TextUtils.TruncateAt.END);
          label.setGravity(Gravity.CENTER);
          LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
          lp.topMargin = dp(context, 4);
          cell.addView(label, lp);
        }

        CellViews views = new CellViews(item.id, badge, label);
        applyCellSelection(context, views, palette, selected, badgeSize);
        if (boundCells != null) boundCells.add(views);

        cell.setOnClickListener(v -> {
          currentSelection[0] = item.id;
          if (onSelectedVisualUpdate != null) onSelectedVisualUpdate.run();
          if (onClick != null) onClick.onClick(item);
        });
        rowLayout.addView(cell, new LinearLayout.LayoutParams(0, dp(context, rowHeightDp), 1));
      }
      container.addView(rowLayout, new LinearLayout.LayoutParams(-1, dp(context, rowHeightDp)));
    }
  }

  private static View buildSingleGrid(
      Context context,
      List<GridItem> items,
      String initialSelectedId,
      boolean incoming,
      int columns,
      boolean showLabels,
      OnGridItemClick onClick) {
    LinearLayout root = new LinearLayout(context);
    root.setOrientation(LinearLayout.VERTICAL);
    int safeCols = Math.max(1, columns);
    int rows = Math.max(1, (items.size() + safeCols - 1) / safeCols);
    int rowHeightDp = showLabels ? 68 : 50;
    int badgeSize = dp(context, showLabels ? 38 : 40);
    GridPalette palette = new GridPalette(context, incoming);
    String[] currentSelection = new String[]{initialSelectedId};
    ArrayList<CellViews> boundCells = new ArrayList<>(items.size());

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
        () -> {
          for (CellViews cell : boundCells) {
            applyCellSelection(
                context, cell, palette, cell.itemId.equals(currentSelection[0]), badgeSize);
          }
        },
        onClick);
    return root;
  }

  private static View buildPagedGrid(
      Context context,
      List<GridItem> items,
      String initialSelectedId,
      boolean incoming,
      int columns,
      int rows,
      boolean showLabels,
      OnGridItemClick onClick) {
    LinearLayout root = new LinearLayout(context);
    root.setOrientation(LinearLayout.VERTICAL);

    int perPage = Math.max(1, columns * rows);
    int pageCount = Math.max(1, (items.size() + perPage - 1) / perPage);
    int rowHeightDp = showLabels ? 68 : 50;
    int pagerHeight = dp(context, rows * rowHeightDp + 4);

    ViewPager2 pager = new ViewPager2(context);
    pager.setOrientation(ViewPager2.ORIENTATION_HORIZONTAL);
    pager.setOffscreenPageLimit(Math.min(2, pageCount));

    LinearLayout dots = new LinearLayout(context);
    dots.setOrientation(LinearLayout.HORIZONTAL);
    dots.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams dotsParams = new LinearLayout.LayoutParams(-1, -2);
    dotsParams.topMargin = dp(context, 4);
    dotsParams.bottomMargin = dp(context, 2);

    final String[] currentSelection = new String[]{initialSelectedId};
    final int[] currentPage = new int[]{0};
    if (initialSelectedId != null) {
      for (int i = 0; i < items.size(); i++) {
        if (initialSelectedId.equals(items.get(i).id)) {
          currentPage[0] = i / perPage;
          break;
        }
      }
    }

    Runnable updateDots = () -> {
      dots.removeAllViews();
      if (pageCount <= 1) {
        dots.setVisibility(View.GONE);
        return;
      }
      dots.setVisibility(View.VISIBLE);
      boolean dark = isDark(context);
      int activeColor = incoming
          ? (dark ? 0xff5dd4b1 : 0xff0d7a5f)
          : (dark ? 0xffa0cafd : 0xff35618e);
      int inactiveColor = dark ? 0xff42474e : 0xffc3c7cf;
      for (int p = 0; p < pageCount; p++) {
        final int targetPage = p;
        View dot = new View(context);
        boolean active = p == currentPage[0];
        dot.setBackground(rounded(active ? activeColor : inactiveColor, dp(context, 4)));
        LinearLayout.LayoutParams dpLayout = new LinearLayout.LayoutParams(
            dp(context, active ? 16 : 6), dp(context, 6));
        dpLayout.setMargins(dp(context, 3), dp(context, 2), dp(context, 3), dp(context, 2));
        dot.setOnClickListener(v -> pager.setCurrentItem(targetPage, true));
        dots.addView(dot, dpLayout);
      }
    };

    RecyclerView.Adapter<RecyclerView.ViewHolder> adapter = new RecyclerView.Adapter<>() {
      @Override
      public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return new RecyclerView.ViewHolder(page) {};
      }

      @Override
      public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
        LinearLayout page = (LinearLayout) holder.itemView;
        GridPalette palette = new GridPalette(context, incoming);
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
            this::notifyDataSetChanged,
            onClick);
      }

      @Override
      public int getItemCount() {
        return pageCount;
      }
    };

    pager.setAdapter(adapter);
    pager.setCurrentItem(currentPage[0], false);
    pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
      @Override
      public void onPageSelected(int position) {
        currentPage[0] = position;
        updateDots.run();
      }
    });
    updateDots.run();

    root.addView(pager, new LinearLayout.LayoutParams(-1, pagerHeight));
    root.addView(dots, dotsParams);
    return root;
  }

  private static View buildPagedPillGrid(
      Context context,
      List<GridItem> items,
      String initialSelectedId,
      int columns,
      int rows,
      OnGridItemClick onClick) {
    LinearLayout root = new LinearLayout(context);
    root.setOrientation(LinearLayout.VERTICAL);

    int safeCols = Math.max(1, columns);
    int safeRows = Math.max(1, rows);
    int perPage = safeCols * safeRows;
    int pageCount = Math.max(1, (items.size() + perPage - 1) / perPage);
    int visibleRows = pageCount > 1
        ? safeRows
        : Math.max(1, Math.min(safeRows, (items.size() + safeCols - 1) / safeCols));
    int pillHeight = dp(context, 34);
    int spacing = dp(context, 8);
    int horizontalPad = dp(context, 16);
    int pagerHeight = visibleRows * pillHeight + Math.max(0, visibleRows - 1) * spacing + dp(context, 2);

    ViewPager2 pager = new ViewPager2(context);
    pager.setOrientation(ViewPager2.ORIENTATION_HORIZONTAL);
    pager.setOffscreenPageLimit(Math.min(2, pageCount));

    LinearLayout dots = new LinearLayout(context);
    dots.setOrientation(LinearLayout.HORIZONTAL);
    dots.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams dotsParams = new LinearLayout.LayoutParams(-1, -2);
    dotsParams.topMargin = dp(context, 6);
    dotsParams.bottomMargin = dp(context, 2);

    final String[] currentSelection = new String[]{initialSelectedId};
    final int[] currentPage = new int[]{0};
    if (initialSelectedId != null) {
      for (int i = 0; i < items.size(); i++) {
        if (initialSelectedId.equals(items.get(i).id)) {
          currentPage[0] = i / perPage;
          break;
        }
      }
    }

    Runnable updateDots = () -> {
      dots.removeAllViews();
      if (pageCount <= 1) {
        dots.setVisibility(View.GONE);
        return;
      }
      dots.setVisibility(View.VISIBLE);
      boolean dark = isDark(context);
      int activeColor = dark ? 0xffa0cafd : 0xff35618e;
      int inactiveColor = dark ? 0xff464752 : 0xffc7cbd6;
      for (int p = 0; p < pageCount; p++) {
        final int targetPage = p;
        View dot = new View(context);
        boolean active = p == currentPage[0];
        dot.setBackground(rounded(active ? activeColor : inactiveColor, dp(context, 3)));
        LinearLayout.LayoutParams dpLayout = new LinearLayout.LayoutParams(
            dp(context, active ? 14 : 5), dp(context, 5));
        dpLayout.setMargins(dp(context, 3), dp(context, 2), dp(context, 3), dp(context, 2));
        dot.setOnClickListener(v -> pager.setCurrentItem(targetPage, true));
        dots.addView(dot, dpLayout);
      }
    };

    RecyclerView.Adapter<RecyclerView.ViewHolder> adapter = new RecyclerView.Adapter<>() {
      @Override
      public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(horizontalPad, 0, horizontalPad, 0);
        page.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return new RecyclerView.ViewHolder(page) {};
      }

      @Override
      public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
        LinearLayout page = (LinearLayout) holder.itemView;
        page.removeAllViews();
        boolean dark = isDark(context);
        int activeBg = dark ? 0xffa0cafd : 0xff35618e;
        int activeText = dark ? 0xff003258 : 0xffffffff;
        int inactiveBg = dark ? 0xff272a2f : 0xffeceef4;
        int inactiveText = dark ? 0xffe1e2e8 : 0xff191c20;
        int rippleColor = dark ? 0x26ffffff : 0x1a000000;
        int radius = dp(context, 18);

        int start = position * perPage;
        for (int r = 0; r < visibleRows; r++) {
          LinearLayout rowLayout = new LinearLayout(context);
          rowLayout.setOrientation(LinearLayout.HORIZONTAL);
          for (int c = 0; c < safeCols; c++) {
            int idx = start + r * safeCols + c;
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(0, pillHeight, 1f);
            if (c > 0) cellParams.leftMargin = spacing;
            if (idx >= items.size()) {
              rowLayout.addView(new View(context), cellParams);
              continue;
            }
            GridItem item = items.get(idx);
            boolean selected = item.id.equals(currentSelection[0]);

            TextView pill = new TextView(context);
            pill.setText(item.label);
            pill.setTextSize(13);
            pill.setSingleLine(true);
            pill.setEllipsize(TextUtils.TruncateAt.END);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(context, 6), 0, dp(context, 6), 0);
            pill.setTextColor(selected ? activeText : inactiveText);
            if (selected) {
              pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            }
            pill.setBackground(new RippleDrawable(
                ColorStateList.valueOf(rippleColor),
                rounded(selected ? activeBg : inactiveBg, radius),
                null));
            pill.setContentDescription(item.label);
            pill.setOnClickListener(v -> {
              currentSelection[0] = item.id;
              notifyDataSetChanged();
              if (onClick != null) onClick.onClick(item);
            });
            rowLayout.addView(pill, cellParams);
          }
          LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, pillHeight);
          if (r > 0) rowParams.topMargin = spacing;
          page.addView(rowLayout, rowParams);
        }
      }

      @Override
      public int getItemCount() {
        return pageCount;
      }
    };

    pager.setAdapter(adapter);
    pager.setCurrentItem(currentPage[0], false);
    pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
      @Override
      public void onPageSelected(int position) {
        currentPage[0] = position;
        updateDots.run();
      }
    });
    updateDots.run();

    root.addView(pager, new LinearLayout.LayoutParams(-1, pagerHeight));
    root.addView(dots, dotsParams);
    return root;
  }
}
