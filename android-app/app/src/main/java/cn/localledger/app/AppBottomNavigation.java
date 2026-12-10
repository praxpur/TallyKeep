package cn.localledger.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import androidx.core.content.ContextCompat;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.navigation.NavigationBarView;

/** Shared three-destination navigation; the Material view owns its selection animation. */
final class AppBottomNavigation extends BottomNavigationView {
  static final int HOME=1001, ACCOUNT=1002, REPORT=1003;
  interface DestinationListener { void onDestination(int destination); }
  private boolean settingSelection;
  private DestinationListener listener;
  private Runnable pending;
  AppBottomNavigation(Context context,boolean dark,int initial) {
    super(context);
    // The host supplies the system navigation inset below this fixed-height bar.
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this,(view,insets)->insets);
    setBackgroundColor(dark?0xff1d2024:0xffeceef4);
    setMinimumHeight(dp(56));
    setElevation(0);
    int[] order = resolveOrder(DisplayPreferences.getBottomBarOrder(context));
    for (int i = 0; i < order.length; i++) {
      addDestination(order[i], i);
    }
    setVisibility(DisplayPreferences.isShowBottomBar(context) ? View.VISIBLE : View.GONE);
    setLabelVisibilityMode(NavigationBarView.LABEL_VISIBILITY_UNLABELED);
    setItemHorizontalTranslationEnabled(false);
    setItemIconSize(dp(24));
    setItemActiveIndicatorEnabled(true);
    setItemActiveIndicatorWidth(dp(56));
    setItemActiveIndicatorHeight(dp(32));
    setItemActiveIndicatorShapeAppearance(com.google.android.material.shape.ShapeAppearanceModel.builder().setAllCornerSizes(dp(16)).build());
    setItemActiveIndicatorColor(ColorStateList.valueOf(dark?0xff3b4858:0xffd6e4f7));
    int checked=dark?0xffd6e4f7:0xff3b4858, normal=dark?0xffc3c7cf:0xff42474e;
    ColorStateList tint=new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{checked,normal});
    setItemIconTintList(tint);
    setItemTextColor(tint);
    setSelectedItemId(initial);
    setOnItemSelectedListener(item->{if(settingSelection)return true;cancelPending();if(listener==null)return false;listener.onDestination(item.getItemId());return true;});
    setOnItemReselectedListener(item->cancelPending());
  }
  private static int[] resolveOrder(String order) {
    if (DisplayPreferences.BAR_HOME_REPORT_ACCOUNT.equals(order)) {
      return new int[] {HOME, REPORT, ACCOUNT};
    }
    if (DisplayPreferences.BAR_ACCOUNT_HOME_REPORT.equals(order)) {
      return new int[] {ACCOUNT, HOME, REPORT};
    }
    return new int[] {HOME, ACCOUNT, REPORT};
  }
  private void addDestination(int id, int orderIndex) {
    if (id == HOME) {
      getMenu().add(0,HOME,orderIndex,"首页").setIcon(icon(R.drawable.reference_ic_home,R.drawable.reference_ic_home_outline));
    } else if (id == ACCOUNT) {
      getMenu().add(0,ACCOUNT,orderIndex,"账户").setIcon(icon(R.drawable.reference_ic_account,R.drawable.reference_ic_account_outline));
    } else if (id == REPORT) {
      getMenu().add(0,REPORT,orderIndex,"报表").setIcon(icon(R.drawable.reference_ic_chart,R.drawable.reference_ic_chart_outline));
    }
  }
  private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
  private Drawable icon(int checked,int unchecked){
    StateListDrawable state=new StateListDrawable();
    state.addState(new int[]{android.R.attr.state_checked},ContextCompat.getDrawable(getContext(),checked));
    state.addState(new int[]{},ContextCompat.getDrawable(getContext(),unchecked));
    return state;
  }
  void setDestinationListener(DestinationListener value){listener=value;}
  void afterSelection(Runnable action){cancelPending();pending=()->{pending=null;action.run();};postDelayed(pending,220);}
  void cancelPending(){if(pending!=null){removeCallbacks(pending);pending=null;}}
  void selectSilently(int destination){settingSelection=true;try{setSelectedItemId(destination);}finally{settingSelection=false;}}
}
