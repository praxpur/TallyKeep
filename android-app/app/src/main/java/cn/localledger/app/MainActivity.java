package cn.localledger.app;

import android.app.*;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.os.Bundle;
import android.content.*;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.core.view.GravityCompat;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

public final class MainActivity extends Activity {
  public static final String EXTRA_OPEN_CANDIDATE="cn.localledger.app.OPEN_CANDIDATE";
  private static final int CALENDAR=15, PAGE_SIZE=40;
  private static final int TAB_HOME=0, TAB_ACCOUNT=1, TAB_REPORT=2;
  private int page=0, offset=0, monthShift=0, background, surface, surfaceLow, surfaceHigh, text, muted, accent, accentSoft, onAccent, outline;
  private LinearLayout body; private AppBottomNavigation nav; private androidx.drawerlayout.widget.DrawerLayout drawer;
  private ScrollView mainScroll;
  private androidx.viewpager.widget.ViewPager viewPager;
  private LinearLayout homeBody, reportBody, drillBody;
  private ScrollView homeScroll, reportScroll, drillScroll;
  private FrameLayout drillOverlay;
  private TextView reportMonthView, drawerCountView, homeBookTitleView;
  private AccountOverviewController accountController;
  private View[] tabViews;
  private final boolean[] tabDirty={true,true,true};
  private boolean syncingViewPager=false, drawerCountDirty=true, pausedSinceCreate=false;
  private int viewPagerScrollState=androidx.viewpager.widget.ViewPager.SCROLL_STATE_IDLE;
  private View cachedEmptyCard;
  private boolean cachedEmptyDark;
  private String billSearch="",billDirection="全部", memorySearch="",memoryCollection=""; private boolean duplicateOnly=false,statsExcludeDuplicates=false; private String statsDirection="expenses"; private int memoryOffset=0;
  private int drillYear,drillMonth,drillDay; private String drillCategory="",drillDirection="expenses"; private boolean drillSkipDuplicate; private boolean drillApplyBillFilter; private int drillReturnPage=4; private android.window.OnBackInvokedCallback backCallback;
  private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
  private void palette(){
    boolean dark=(getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    background=Color.parseColor(dark?"#101418":"#F8F9FF");surface=Color.parseColor(dark?"#191C20":"#F2F3F9");surfaceLow=Color.parseColor(dark?"#191C20":"#F2F3F9");surfaceHigh=Color.parseColor(dark?"#272A2F":"#E6E8EE");text=Color.parseColor(dark?"#E1E2E8":"#191C20");muted=Color.parseColor(dark?"#C3C7CF":"#42474E");outline=Color.parseColor(dark?"#42474E":"#DFE2EB");
    accent=Color.parseColor(dark?"#A0CAFD":"#35618E");accentSoft=Color.parseColor(dark?"#304862":"#D6E4F7");onAccent=Color.parseColor(dark?"#003258":"#FFFFFF");
  }
  private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
  private TextView label(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);t.setIncludeFontPadding(true);return t;}
  private LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
  private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
  private void pad(View v,int l,int t,int r,int b){v.setPadding(dp(l),dp(t),dp(r),dp(b));}
  private void gap(LinearLayout l,int height){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(height)));}
  private View action(String title,String detail,Runnable click){LinearLayout r=row();pad(r,16,13,16,13);r.setBackground(shape(surface,18));LinearLayout c=col();c.addView(label(title,16,text,true));if(detail!=null){TextView sub=label(detail,12,muted,false);pad(sub,0,3,0,0);c.addView(sub);}r.addView(c,new LinearLayout.LayoutParams(0,-2,1));r.addView(label("›",26,muted,false));r.setOnClickListener(v->click.run());return r;}
  private void notice(String s){new MaterialAlertDialogBuilder(this).setMessage(s).setPositiveButton("知道了",null).show();}
  private String date(long t){return new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(new Date(t));}
  private String day(long t){return new SimpleDateFormat("MM-dd E",Locale.CHINA).format(new Date(t));}
  @Override public void onCreate(Bundle b){
    AppLock.install(getApplication());
    AppearanceSettings.apply(this);
    super.onCreate(b);
    BackupReminders.schedule(this);
    CreditDueReminders.schedule(this);
    ArrayList<String> collapsedGroups=null;
    boolean hideAccountAmounts=false;
    if(b!=null){
      page=b.getInt("page",0);offset=b.getInt("offset",0);monthShift=b.getInt("monthShift",0);
      String savedSearch=b.getString("billSearch");billSearch=savedSearch!=null?savedSearch:"";
      String savedDir=b.getString("billDirection");billDirection=savedDir!=null?savedDir:"全部";
      duplicateOnly=b.getBoolean("duplicateOnly",false);
      statsExcludeDuplicates=b.getBoolean("statsExcludeDuplicates",false);
      String savedStatsDir=b.getString("statsDirection");statsDirection=savedStatsDir!=null?savedStatsDir:"expenses";
      drillYear=b.getInt("drillYear",0);drillMonth=b.getInt("drillMonth",0);drillDay=b.getInt("drillDay",0);
      drillCategory=b.getString("drillCategory","");drillDirection=b.getString("drillDirection","expenses");
      drillSkipDuplicate=b.getBoolean("drillSkipDuplicate",false);drillApplyBillFilter=b.getBoolean("drillApplyBillFilter",false);
      drillReturnPage=b.getInt("drillReturnPage",4);
      hideAccountAmounts=b.getBoolean("hideAccountAmounts",false);
      collapsedGroups=b.getStringArrayList("collapsedAccountGroups");
    }
    consumeNavigationIntent(getIntent());
    initShell(hideAccountAmounts,collapsedGroups);
    renderInitialScreen();
  }
  @Override protected void onSaveInstanceState(Bundle b){
    b.putInt("page",page);b.putInt("offset",offset);b.putInt("monthShift",monthShift);
    b.putString("billSearch",billSearch);b.putString("billDirection",billDirection);
    b.putBoolean("duplicateOnly",duplicateOnly);
    b.putBoolean("statsExcludeDuplicates",statsExcludeDuplicates);b.putString("statsDirection",statsDirection);
    b.putInt("drillYear",drillYear);b.putInt("drillMonth",drillMonth);b.putInt("drillDay",drillDay);
    b.putString("drillCategory",drillCategory);b.putString("drillDirection",drillDirection);
    b.putBoolean("drillSkipDuplicate",drillSkipDuplicate);b.putBoolean("drillApplyBillFilter",drillApplyBillFilter);
    b.putInt("drillReturnPage",drillReturnPage);
    if(accountController!=null){
      b.putBoolean("hideAccountAmounts",accountController.isHideAmounts());
      b.putStringArrayList("collapsedAccountGroups",accountController.collapsedGroupsList());
    }
    super.onSaveInstanceState(b);
  }
  @Override protected void onResume(){
    super.onResume();
    CreditDueReminders.requestCheck(this);
    if(AppearanceSettings.refreshIfChanged(this))return;
    if(pausedSinceCreate){
      pausedSinceCreate=false;
      onDataMutated(false);
    }
    RecurringRunner.start(this,()->{if(!isFinishing()&&!isDestroyed())onDataMutated(true);});
    runIntentActions();
  }
  @Override protected void onPause(){
    pausedSinceCreate=true;
    if(nav!=null)nav.cancelPending();
    super.onPause();
  }
  @Override protected void onNewIntent(Intent intent){
    super.onNewIntent(intent);
    setIntent(intent);
    boolean hasNavTarget=intent!=null&&(intent.hasExtra("navigation_target")||intent.getBooleanExtra("open_statistics",false));
    consumeNavigationIntent(intent);
    if(viewPager!=null){
      if(hasNavTarget)applyCurrentPageToShell(false);
      else onDataMutated(false);
    }
    runIntentActions();
  }
  private void runIntentActions(){
    if(AppLock.isLocked()){
      AppLock.onUnlocked(()->{
        if(!isFinishing()&&!isDestroyed()){
          openCandidateFromIntent();
          openWidgetEntry();
        }
      });
    }else{
      openCandidateFromIntent();
      openWidgetEntry();
    }
  }
  private void consumeNavigationIntent(Intent intent){
    if(intent==null)return;
    int target=intent.getIntExtra("navigation_target",0);
    if(target==AppBottomNavigation.HOME)page=0;
    else if(target==AppBottomNavigation.ACCOUNT)page=3;
    else if(target==AppBottomNavigation.REPORT||intent.getBooleanExtra("open_statistics",false))page=4;
    intent.removeExtra("navigation_target");intent.removeExtra("open_statistics");
  }
  private void openWidgetEntry(){
    Intent i=getIntent();
    if(i==null)return;
    String bookId=i.getStringExtra("widget_book_id");
    if(bookId!=null){
      i.removeExtra("widget_book_id");
      String trimmed=bookId.trim();
      if(!trimmed.isEmpty()){
        boolean changed=!trimmed.equals(BookStore.getActiveBookId(this));
        BookStore.setActiveBookId(this,trimmed);
        refreshHomeBookTitle();
        if(changed&&viewPager!=null)onDataMutated(false);
      }
    }
    if(i.getBooleanExtra("widget_quick_entry",false)){
      i.removeExtra("widget_quick_entry");
      String action=i.getStringExtra("widget_quick_entry_action");
      i.removeExtra("widget_quick_entry_action");
      if(WidgetDataConfig.ACTION_AUTO.equals(action)){
        openAutoSettings();
      }else{
        ManualEntry.show(this,this::onWidgetQuickEntrySaved);
      }
    }
  }
  private void onWidgetQuickEntrySaved(){onDataMutated(true);}
  private void openCandidateFromIntent(){Intent intent=getIntent();if(intent==null)return;String id=intent.getStringExtra(EXTRA_OPEN_CANDIDATE);if(id==null)return;intent.removeExtra(EXTRA_OPEN_CANDIDATE);show();try(Ledger db=new Ledger(this);Cursor c=db.getReadableDatabase().rawQuery("SELECT id,time,amount,direction,status,source,merchant,category,category_reason,payment_method,possible_duplicate,time_source FROM candidates WHERE id=?",new String[]{id})){if(!c.moveToFirst()){notice("该待确认记录已处理或不存在。");return;}confirmCandidate(c.getString(0),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getString(6),c.getString(7),c.getString(8),c.getString(9),c.getString(10),c.getString(11),c.getLong(1));}}

  private void openCalendar(){Intent intent=new Intent(this,CalendarActivity.class);intent.putExtra("monthShift",monthShift);intent.putExtra("billSearch",billSearch);intent.putExtra("billDirection",billDirection);intent.putExtra("duplicateOnly",duplicateOnly);startActivityForResult(intent,CALENDAR);}
  private void openSettings(){SettingsActivity.start(this,SettingsActivity.PAGE_HOME);}
  private void openTagsAndMembers(){
    new MaterialAlertDialogBuilder(this).setTitle("标签与成员")
        .setItems(new String[]{"标签管理","成员与角色"},(d,which)->startActivity(new Intent(this,which==0?TagsActivity.class:MembersActivity.class)))
        .setNegativeButton("取消",null).show();
  }
  private void openAutoSettings(){SettingsActivity.start(this,SettingsActivity.PAGE_AUTO);}
  private void openBackupExport(){BackupExportActivity.start(this,BackupExportActivity.TAB_BACKUP);}
  private GradientDrawable segmentedShape(int color,int mode){float big=dp(16),small=dp(4),topR=(mode==0||mode==3)?big:small,botR=(mode==2||mode==3)?big:small;GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadii(new float[]{topR,topR,topR,topR,botR,botR,botR,botR});return d;}
  private View segmentedAction(String title,String detail,int mode,Runnable click){LinearLayout r=row();pad(r,16,13,16,13);r.setBackground(segmentedShape(surface,mode));LinearLayout c=col();c.addView(label(title,15,text,true));if(detail!=null){TextView sub=label(detail,12,muted,false);pad(sub,0,3,0,0);c.addView(sub);}r.addView(c,new LinearLayout.LayoutParams(0,-2,1));r.addView(label("›",22,muted,false));r.setOnClickListener(v->{if(drawer!=null&&drawer.isDrawerOpen(GravityCompat.START))drawer.closeDrawer(GravityCompat.START);click.run();});return r;}
  private TextView drawerSectionTitle(String title){TextView t=label(title,13,accent,true);pad(t,8,16,8,6);return t;}
  private View drawerItem(int icon,String title,Runnable click){LinearLayout entry=row();entry.setGravity(Gravity.CENTER_VERTICAL);entry.setMinimumHeight(dp(56));pad(entry,16,0,16,0);ImageView image=new ImageView(this);image.setImageResource(icon);image.setImageTintList(ColorStateList.valueOf(text));entry.addView(image,new LinearLayout.LayoutParams(dp(24),dp(24)));TextView name=label(title,14,text,false);LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(0,-2,1);np.leftMargin=dp(12);entry.addView(name,np);entry.setContentDescription(title);entry.setOnClickListener(v->{if(drawer!=null&&drawer.isDrawerOpen(GravityCompat.START))drawer.closeDrawer(GravityCompat.START);click.run();});return entry;}
  private long queryBillCount(){long count=0;try(Ledger db=new Ledger(this);Cursor c=db.getReadableDatabase().rawQuery("SELECT count(*) FROM bills",null)){if(c.moveToFirst())count=c.getLong(0);}catch(Exception ignored){}return count;}
  private void refreshDrawerBillCount(){if(!drawerCountDirty||drawerCountView==null)return;drawerCountDirty=false;drawerCountView.setText("已记录 "+queryBillCount()+" 笔账单");}
  private View buildSidebarDrawer(){
    ScrollView drawerScroll=new ScrollView(this);drawerScroll.setFillViewport(true);drawerScroll.setClickable(true);drawerScroll.setBackgroundColor(surfaceLow);
    LinearLayout panel=col();pad(panel,0,0,0,24);boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;drawerCountView=label("已记录 "+queryBillCount()+" 笔账单",13,muted,false);drawerCountDirty=false;panel.addView(DrawerBrandHelper.createHeader(this,accent,text,muted,dark,drawerCountView));
    panel.addView(drawerItem(R.drawable.reference_ic_menu_auto,"自动记账",this::openAutoSettings));
    panel.addView(drawerItem(R.drawable.reference_ic_menu_cycle,"周期记账",()->startActivity(new Intent(this,RecurringActivity.class))));
    panel.addView(drawerItem(R.drawable.reference_ic_menu_ysyf,"应收应付",()->PreActivity.start(this)));
    panel.addView(drawerItem(R.drawable.reference_ic_menu_setting,"设置",this::openSettings));
    TextView data=label("数据",12,muted,true);pad(data,24,16,16,4);panel.addView(data);
    panel.addView(drawerItem(R.drawable.reference_ic_local_export,"备份与导入导出",this::openBackupExport));
    panel.addView(drawerItem(R.drawable.reference_ic_menu_import,"账单导入与映射",()->ImportManageActivity.start(this)));
    panel.addView(drawerItem(R.drawable.reference_ic_menu_delete,"回收站",()->BillRecycleBin.show(this)));
    TextView tools=label("账单工具",12,muted,true);pad(tools,24,16,16,4);panel.addView(tools);
    panel.addView(drawerItem(R.drawable.reference_ic_menu_bx,"报销管理",()->ReimbursementActivity.start(this)));
    panel.addView(drawerItem(R.drawable.reference_ic_menu_ysyf,"借贷往来",()->LoansActivity.start(this)));
    panel.addView(drawerItem(R.drawable.setting_ref_ic_bookmark_multiple_outline,"标签与成员",this::openTagsAndMembers));
    panel.addView(drawerItem(R.drawable.reference_ic_account_outline,"多币种与汇率",()->CurrenciesActivity.start(this)));
    panel.addView(drawerItem(R.drawable.reference_ic_menu_bx,"退款记录",()->Refunds.list(this,this::show)));
    panel.addView(drawerItem(R.drawable.setting_ref_ic_pencil_outline,"批量编辑",()->BatchBills.show(this,this::show)));
    panel.addView(drawerItem(R.drawable.setting_ref_ic_bookmark_multiple_outline,"账单分类管理",this::addCategory));
    panel.addView(drawerItem(R.drawable.reference_ic_book_outline,"商户分类规则",this::manageCategoryRules));
    drawerScroll.addView(panel);return drawerScroll;
  }
  private AppCompatImageButton menuButton(){
    AppCompatImageButton button=new AppCompatImageButton(this){
      private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
      @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        float cx=getWidth()/2f,cy=getHeight()/2f,halfW=dp(9),dy=dp(5.5f);
        paint.setColor(text);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.2f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(cx-halfW,cy-dy,cx+halfW,cy-dy,paint);
        canvas.drawLine(cx-halfW,cy,cx+halfW,cy,paint);
        canvas.drawLine(cx-halfW,cy+dy,cx+halfW,cy+dy,paint);
      }
    };
    int ripple=(accent&0x00ffffff)|0x33000000;
    button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple),shape(surfaceLow,22),null));
    button.setContentDescription("打开侧栏设置");
    button.setOnClickListener(v->{if(drawer!=null)drawer.openDrawer(GravityCompat.START);});
    return button;
  }
  private void syncBackCallback(){
    if(android.os.Build.VERSION.SDK_INT>=33){
      int curTab=viewPager==null?TAB_HOME:viewPager.getCurrentItem();
      boolean intercept=(drawer!=null&&drawer.isDrawerOpen(GravityCompat.START))||page==5||curTab!=TAB_HOME;
      if(intercept){
        if(backCallback==null){
          backCallback=()->handleBackNavigation();
          getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,backCallback);
        }
      }else if(backCallback!=null){
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        backCallback=null;
      }
    }
  }
  private void initShell(boolean hideAccountAmounts,ArrayList<String> collapsedGroups){
    palette();getWindow().setStatusBarColor(background);getWindow().setNavigationBarColor(background);
    boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    getWindow().getDecorView().setSystemUiVisibility(dark?0:(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));

    androidx.drawerlayout.widget.DrawerLayout drawerLayout=new androidx.drawerlayout.widget.DrawerLayout(this);
    drawer=drawerLayout;
    drawerLayout.setBackgroundColor(background);
    drawerLayout.addDrawerListener(new androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener(){
      @Override public void onDrawerOpened(View drawerView){syncBackCallback();refreshDrawerBillCount();}
      @Override public void onDrawerClosed(View drawerView){syncBackCallback();}
    });

    LinearLayout root=col();root.setBackgroundColor(background);
    View navigationInset=new View(this);navigationInset.setBackgroundColor(dark?0xff1d2024:0xffeceef4);
    SystemBars.applyWithBottomNavigation(root,navigationInset);

    FrameLayout stage=new FrameLayout(this);
    root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));

    LinearLayout homeTab=buildHomeTab(dark);
    accountController=new AccountOverviewController(this,new AccountOverviewController.Host(){
      @Override public void onOpenDrawer(){if(drawer!=null)drawer.openDrawer(GravityCompat.START);}
      @Override public void onOpenAccountDetail(String accountId){AssetsActivity.openSubpage(MainActivity.this,AssetsActivity.SUBPAGE_DETAIL,accountId);}
      @Override public void onOpenAccountManage(){AssetsActivity.openSubpage(MainActivity.this,AssetsActivity.SUBPAGE_MANAGE,null);}
      @Override public void onOpenAccountChart(){AssetsActivity.openSubpage(MainActivity.this,AssetsActivity.SUBPAGE_CHART,null);}
      @Override public void onOpenBudgetManagement(){AssetsActivity.openSubpage(MainActivity.this,AssetsActivity.SUBPAGE_MANAGEMENT,null);}
      @Override public void onAccountsMutated(){onAccountDataMutated();}
    });
    accountController.setHideAmounts(hideAccountAmounts);
    accountController.restoreCollapsedGroups(collapsedGroups);
    View accountTab=accountController.view();
    LinearLayout reportTab=buildReportTab();

    tabViews=new View[]{homeTab,accountTab,reportTab};
    viewPager=new androidx.viewpager.widget.ViewPager(this);
    viewPager.setId(View.generateViewId());
    viewPager.setOffscreenPageLimit(2);
    viewPager.setAdapter(new androidx.viewpager.widget.PagerAdapter(){
      @Override public int getCount(){return tabViews.length;}
      @Override public boolean isViewFromObject(View view,Object object){return view==object;}
      @Override public Object instantiateItem(ViewGroup container,int position){View v=tabViews[position];if(v.getParent()!=container)container.addView(v,new ViewGroup.LayoutParams(-1,-1));return v;}
      @Override public void destroyItem(ViewGroup container,int position,Object object){container.removeView((View)object);}
    });
    UiTransitions.configureViewPager(viewPager,tabViews);
    viewPager.addOnPageChangeListener(new androidx.viewpager.widget.ViewPager.SimpleOnPageChangeListener(){
      @Override public void onPageSelected(int position){
        if(!syncingViewPager){
          page=pageForTab(position);
          if(nav!=null)nav.selectSilently(destForTab(position));
        }
        if(viewPagerScrollState==androidx.viewpager.widget.ViewPager.SCROLL_STATE_IDLE&&tabDirty[position]){
          renderTab(position,0);
        }
        syncBackCallback();
      }
      @Override public void onPageScrollStateChanged(int state){
        viewPagerScrollState=state;
        if(state==androidx.viewpager.widget.ViewPager.SCROLL_STATE_IDLE&&page!=5){
          int current=viewPager.getCurrentItem();
          if(tabDirty[current])renderTab(current,0);
        }
      }
    });
    stage.addView(viewPager,new FrameLayout.LayoutParams(-1,-1));

    drillOverlay=new FrameLayout(this);
    drillOverlay.setBackgroundColor(background);
    drillOverlay.setClickable(true);
    drillOverlay.setFocusable(true);
    drillOverlay.setVisibility(View.GONE);
    drillScroll=new ScrollView(this);drillScroll.setFillViewport(false);drillScroll.setClipToPadding(false);
    drillBody=col();pad(drillBody,20,18,20,24);
    drillScroll.addView(drillBody);
    drillOverlay.addView(drillScroll,new FrameLayout.LayoutParams(-1,-1));
    stage.addView(drillOverlay,new FrameLayout.LayoutParams(-1,-1));

    nav=new AppBottomNavigation(this,dark,destForPage(page));
    nav.setDestinationListener(this::navigateBottom);
    root.addView(nav,new LinearLayout.LayoutParams(-1,dp(56)));
    root.addView(navigationInset,new LinearLayout.LayoutParams(-1,0));

    drawerLayout.addView(root,new androidx.drawerlayout.widget.DrawerLayout.LayoutParams(-1,-1));
    View sidebar=buildSidebarDrawer();SystemBars.apply(sidebar);
    drawerLayout.addView(sidebar,new androidx.drawerlayout.widget.DrawerLayout.LayoutParams(dp(308),-1,Gravity.START));
    setContentView(drawerLayout);
  }
  private LinearLayout buildHomeTab(boolean dark){
    LinearLayout tab=col();tab.setBackgroundColor(background);
    LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-1,dp(56));tp.topMargin=dp(4);
    tab.addView(homeToolbar(),tp);
    FrameLayout contentFrame=new FrameLayout(this);
    tab.addView(contentFrame,new LinearLayout.LayoutParams(-1,0,1));
    homeScroll=new ScrollView(this);homeScroll.setFillViewport(false);homeScroll.setClipToPadding(false);
    homeBody=col();pad(homeBody,8,8,8,84);homeScroll.addView(homeBody);
    contentFrame.addView(homeScroll,new FrameLayout.LayoutParams(-1,-1));
    com.google.android.material.floatingactionbutton.FloatingActionButton fab=new com.google.android.material.floatingactionbutton.FloatingActionButton(this);
    fab.setImageResource(R.drawable.reference_ic_action_add);fab.setImageTintList(ColorStateList.valueOf(dark?0xffd1e4ff:0xff184974));
    fab.setBackgroundTintList(ColorStateList.valueOf(dark?0xff184974:0xffd1e4ff));fab.setContentDescription("记一笔");
    fab.setOnClickListener(v->ManualEntry.show(this,this::onBillMutatedFromHome));
    FrameLayout.LayoutParams fp=new FrameLayout.LayoutParams(dp(56),dp(56),Gravity.END|Gravity.BOTTOM);fp.setMargins(0,0,dp(16),dp(16));
    contentFrame.addView(fab,fp);
    return tab;
  }
  private void onBillMutatedFromHome(){onDataMutated(true);}
  private LinearLayout buildReportTab(){
    LinearLayout tab=col();tab.setBackgroundColor(background);
    LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-1,dp(56));tp.topMargin=dp(4);
    tab.addView(reportToolbar(),tp);
    reportScroll=new ScrollView(this);reportScroll.setFillViewport(false);reportScroll.setClipToPadding(false);
    reportBody=col();pad(reportBody,8,8,8,24);reportScroll.addView(reportBody);
    tab.addView(reportScroll,new LinearLayout.LayoutParams(-1,-1));
    return tab;
  }
  private void renderInitialScreen(){
    applyCurrentPageToShell(false);
    if(viewPager!=null)viewPager.post(this::prewarmDirtyTabs);
  }
  private void prewarmDirtyTabs(){
    if(isFinishing()||isDestroyed())return;
    for(int i=0;i<tabDirty.length;i++){
      if(tabDirty[i])renderTab(i,0);
    }
  }
  private void applyCurrentPageToShell(boolean smooth){
    if(page==6){page=0;openCalendar();return;}
    if(page==1||page==2){page=0;openSettings();}
    int targetTab=tabForPage(page);
    if(nav!=null)nav.selectSilently(destForPage(page));
    syncingViewPager=true;
    try{
      if(viewPager.getCurrentItem()!=targetTab)viewPager.setCurrentItem(targetTab,smooth);
    }finally{
      syncingViewPager=false;
    }
    if(page==5){
      renderDrillPage(true);
    }else{
      UiTransitions.hideOverlay(drillOverlay);
      renderTab(targetTab,0);
    }
    syncBackCallback();
  }
  private void renderTab(int tabIndex,int animDirection){
    tabDirty[tabIndex]=false;
    if(tabIndex==TAB_HOME){
      refreshHomeBookTitle();
      body=homeBody;mainScroll=homeScroll;
      homeBody.removeAllViews();
      showBills();
      if(animDirection!=0)UiTransitions.playSlideTransition(homeScroll,animDirection);
    }else if(tabIndex==TAB_ACCOUNT){
      accountController.refresh();
    }else if(tabIndex==TAB_REPORT){
      updateReportMonthText();
      body=reportBody;mainScroll=reportScroll;
      reportBody.removeAllViews();
      showStatistics();
      if(animDirection!=0)UiTransitions.playSlideTransition(reportScroll,animDirection);
    }
  }
  private void renderDrillPage(boolean animate){
    page=5;
    body=drillBody;mainScroll=drillScroll;
    drillBody.removeAllViews();
    drillScroll.scrollTo(0,0);
    showDrillBills();
    if(animate||drillOverlay.getVisibility()!=View.VISIBLE)UiTransitions.showOverlay(drillOverlay);
    syncBackCallback();
  }
  private void dismissDrillPage(){
    page=drillReturnPage;
    UiTransitions.hideOverlay(drillOverlay);
    int targetTab=tabForPage(page);
    if(viewPager.getCurrentItem()!=targetTab){
      syncingViewPager=true;
      try{viewPager.setCurrentItem(targetTab,false);}finally{syncingViewPager=false;}
    }
    if(nav!=null)nav.selectSilently(destForTab(targetTab));
    if(tabDirty[targetTab])renderTab(targetTab,0);
    syncBackCallback();
  }
  private void onAccountDataMutated(){
    tabDirty[TAB_HOME]=true;tabDirty[TAB_REPORT]=true;drawerCountDirty=true;
    LedgerWidgets.refreshAllAsync(this);
    if(viewPager!=null)viewPager.post(this::prewarmDirtyTabs);
  }
  private void onDataMutated(boolean refreshWidgets){
    Arrays.fill(tabDirty,true);drawerCountDirty=true;
    if(refreshWidgets)LedgerWidgets.refreshAllAsync(this);
    if(page==5)renderDrillPage(false);
    else if(viewPager!=null)renderTab(viewPager.getCurrentItem(),0);
    if(viewPager!=null)viewPager.post(this::prewarmDirtyTabs);
  }
  private void show(){onDataMutated(true);}
  private int tabForPage(int p){return p==4||(p==5&&drillReturnPage==4)?TAB_REPORT:(p==3?TAB_ACCOUNT:TAB_HOME);}
  private int pageForTab(int tab){return tab==TAB_ACCOUNT?3:(tab==TAB_REPORT?4:0);}
  private int destForTab(int tab){return tab==TAB_ACCOUNT?AppBottomNavigation.ACCOUNT:(tab==TAB_REPORT?AppBottomNavigation.REPORT:AppBottomNavigation.HOME);}
  private int destForPage(int p){return (p==4||(p==5&&drillReturnPage==4))?AppBottomNavigation.REPORT:(p==3?AppBottomNavigation.ACCOUNT:AppBottomNavigation.HOME);}
  private void updateReportMonthText(){
    if(reportMonthView==null)return;
    Calendar selected=Calendar.getInstance();selected.set(Calendar.DAY_OF_MONTH,1);selected.add(Calendar.MONTH,monthShift);
    reportMonthView.setText(new SimpleDateFormat("yyyy-MM",Locale.CHINA).format(selected.getTime()));
  }
  private String activeBookTitle(){
    try(Ledger db=new Ledger(this)){
      return BookStore.getActiveBook(this,db.getReadableDatabase()).name;
    }catch(Exception ignored){
      return BookStore.DEFAULT_BOOK_NAME;
    }
  }
  private void refreshHomeBookTitle(){
    if(homeBookTitleView!=null)homeBookTitleView.setText(activeBookTitle());
  }
  private View homeToolbar(){LinearLayout top=row();top.setBackgroundColor(background);top.addView(toolbarIcon(R.drawable.reference_ic_action_menu,"打开侧栏设置",()->{if(drawer!=null)drawer.openDrawer(GravityCompat.START);}),new LinearLayout.LayoutParams(dp(56),dp(56)));homeBookTitleView=label(activeBookTitle(),18,text,false);homeBookTitleView.setGravity(Gravity.CENTER_VERTICAL);pad(homeBookTitleView,4,0,4,0);homeBookTitleView.setCompoundDrawablePadding(dp(4));android.graphics.drawable.Drawable down=androidx.core.content.ContextCompat.getDrawable(this,R.drawable.reference_ic_menu_down);if(down!=null){down=down.mutate();down.setTint(text);homeBookTitleView.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,down,null);}homeBookTitleView.setContentDescription("当前账本");homeBookTitleView.setOnClickListener(v->BooksActivity.start(this));top.addView(homeBookTitleView,new LinearLayout.LayoutParams(-2,dp(56)));top.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));top.addView(toolbarIcon(R.drawable.reference_ic_action_search,"搜索账单",()->SearchActivity.start(this)),new LinearLayout.LayoutParams(dp(48),dp(56)));return top;}
  private View reportToolbar(){LinearLayout top=row();top.setBackgroundColor(background);top.addView(toolbarIcon(R.drawable.reference_ic_action_menu,"打开侧栏设置",()->{if(drawer!=null)drawer.openDrawer(GravityCompat.START);}),new LinearLayout.LayoutParams(dp(56),dp(56)));LinearLayout center=row();center.setGravity(Gravity.CENTER);center.addView(toolbarIcon(R.drawable.reference_ic_arrow_left,"上个月",()->shiftMonth(-1)),new LinearLayout.LayoutParams(dp(40),dp(40)));Calendar selected=Calendar.getInstance();selected.set(Calendar.DAY_OF_MONTH,1);selected.add(Calendar.MONTH,monthShift);reportMonthView=label(new SimpleDateFormat("yyyy-MM",Locale.CHINA).format(selected.getTime()),16,text,false);reportMonthView.setGravity(Gravity.CENTER);reportMonthView.setMinWidth(dp(116));pad(reportMonthView,20,0,20,0);reportMonthView.setBackground(shape(surfaceHigh,21));reportMonthView.setContentDescription("选择月份");reportMonthView.setOnClickListener(v->chooseCurrentReportMonth());LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(-2,dp(42));mp.leftMargin=dp(6);mp.rightMargin=dp(6);center.addView(reportMonthView,mp);center.addView(toolbarIcon(R.drawable.reference_ic_arrow_right,"下个月",()->shiftMonth(1)),new LinearLayout.LayoutParams(dp(40),dp(40)));top.addView(center,new LinearLayout.LayoutParams(0,dp(56),1));top.addView(toolbarIcon(R.drawable.reference_ic_book_outline,"多账本切换",()->BooksActivity.start(this)),new LinearLayout.LayoutParams(dp(56),dp(56)));return top;}
  private void chooseCurrentReportMonth(){Calendar selected=Calendar.getInstance();selected.set(Calendar.DAY_OF_MONTH,1);selected.add(Calendar.MONTH,monthShift);chooseMonth(selected);}
  private void shiftMonth(int delta){monthShift+=delta;offset=0;tabDirty[TAB_HOME]=true;tabDirty[TAB_REPORT]=true;if(viewPager!=null){int cur=viewPager.getCurrentItem();renderTab(cur,delta);}if(viewPager!=null)viewPager.post(this::prewarmDirtyTabs);}
  private ImageButton toolbarIcon(int icon,String description,Runnable action){ImageButton button=new ImageButton(this);button.setImageResource(icon);button.setImageTintList(ColorStateList.valueOf(text));button.setBackgroundColor(Color.TRANSPARENT);button.setContentDescription(description);button.setOnClickListener(v->action.run());return button;}
  private void navigateBottom(int destination){
    int targetTab=destination==AppBottomNavigation.ACCOUNT?TAB_ACCOUNT:(destination==AppBottomNavigation.REPORT?TAB_REPORT:TAB_HOME);
    if(page==5)dismissDrillPage();
    page=pageForTab(targetTab);
    if(viewPager.getCurrentItem()!=targetTab){
      syncingViewPager=true;
      try{
        viewPager.setCurrentItem(targetTab,true);
      }finally{
        syncingViewPager=false;
      }
      if(tabDirty[targetTab]&&viewPagerScrollState==androidx.viewpager.widget.ViewPager.SCROLL_STATE_IDLE){
        renderTab(targetTab,0);
      }
    }else if(tabDirty[targetTab]){
      renderTab(targetTab,0);
    }
    syncBackCallback();
  }
  private void header(String title,String subtitle){
    if(page==0||page==4){
      LinearLayout topRow=row();
      topRow.addView(menuButton(),new LinearLayout.LayoutParams(dp(44),dp(44)));
      gapHorizontal(topRow,12);
      LinearLayout titles=col();
      titles.addView(label(title,26,text,true));
      gap(titles,2);
      titles.addView(label(subtitle,13,muted,false));
      topRow.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
      body.addView(topRow);
      gap(body,18);
    }else{
      body.addView(label(title,28,text,true));gap(body,3);body.addView(label(subtitle,13,muted,false));gap(body,18);
    }
  }
  private void showCalendarPage() {
    LinearLayout back=row();
    TextView button=label("‹  返回账单",16,accent,true);pad(button,0,0,20,8);
    button.setOnClickListener(v->{page=0;show();});back.addView(button);body.addView(back);
    header("收支日历","每天一格，查看收入和支出");
    Calendar first=Calendar.getInstance();first.set(Calendar.DAY_OF_MONTH,1);first.set(Calendar.HOUR_OF_DAY,0);first.set(Calendar.MINUTE,0);first.set(Calendar.SECOND,0);first.set(Calendar.MILLISECOND,0);first.add(Calendar.MONTH,monthShift);
    boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    body.addView(LedgerCalendar.create(this,first,this::billMatches,selected->{drillYear=selected.get(Calendar.YEAR);drillMonth=selected.get(Calendar.MONTH);drillDay=selected.get(Calendar.DAY_OF_MONTH);drillCategory="";drillDirection="all";drillSkipDuplicate=false;drillApplyBillFilter=true;drillReturnPage=6;page=5;show();},changed->{Calendar now=Calendar.getInstance();monthShift=(changed.get(Calendar.YEAR)-now.get(Calendar.YEAR))*12+changed.get(Calendar.MONTH)-now.get(Calendar.MONTH);},text,muted,accent,surface,dark));
  }
  private void showBills(){try(Ledger db=new Ledger(this)){
    Calendar first=Calendar.getInstance();first.set(Calendar.DAY_OF_MONTH,1);first.set(Calendar.HOUR_OF_DAY,0);first.set(Calendar.MINUTE,0);first.set(Calendar.SECOND,0);first.set(Calendar.MILLISECOND,0);first.add(Calendar.MONTH,monthShift);Calendar next=(Calendar)first.clone();next.add(Calendar.MONTH,1);
    Calendar today=Calendar.getInstance();today.set(Calendar.HOUR_OF_DAY,0);today.set(Calendar.MINUTE,0);today.set(Calendar.SECOND,0);today.set(Calendar.MILLISECOND,0);Calendar tomorrow=(Calendar)today.clone();tomorrow.add(Calendar.DAY_OF_MONTH,1);
    long qStart=Math.min(first.getTimeInMillis(),today.getTimeInMillis()),qEnd=Math.max(next.getTimeInMillis(),tomorrow.getTimeInMillis());
    java.math.BigDecimal income=java.math.BigDecimal.ZERO,expense=java.math.BigDecimal.ZERO,budgetSpent=java.math.BigDecimal.ZERO,todayIncome=java.math.BigDecimal.ZERO,todayExpense=java.math.BigDecimal.ZERO;
    int recentLimit=Math.max(1,HomeCustomization.getRecentLimit(this));
    boolean hasTodayBills=false,hasLinkedRefund=false;ArrayList<JSONObject> recent=new ArrayList<>(recentLimit);
    String activeBookId=BookStore.getActiveBookId(this);
    try(Cursor c=db.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC,id",new String[]{Long.toString(qStart),Long.toString(qEnd)})){
      while(c.moveToNext())try{
        JSONObject b=new JSONObject(c.getString(0));
        if(!BookStore.billMatchesBook(b,activeBookId))continue;
        long t=b.optLong("transactionTime");
        if(!hasLinkedRefund&&!b.optString("refundOf","").isEmpty())hasLinkedRefund=true;
        if(t>=first.getTimeInMillis()&&t<next.getTimeInMillis()){
          budgetSpent=budgetSpent.add(BillAccounting.expense(b));
          if(billMatches(b)){
            income=income.add(BillAccounting.income(b));expense=expense.add(BillAccounting.expense(b));
            if(recent.size()<recentLimit)recent.add(b);
          }
        }
        if(t>=today.getTimeInMillis()&&t<tomorrow.getTimeInMillis()){
          hasTodayBills=true;todayIncome=todayIncome.add(BillAccounting.income(b));todayExpense=todayExpense.add(BillAccounting.expense(b));
        }
      }catch(Exception ignored){}
    }
    if(!hasLinkedRefund){try(Cursor c=db.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE raw LIKE ?",new String[]{"%refundOf%"})){while(c.moveToNext())try{if(!new JSONObject(c.getString(0)).optString("refundOf","").isEmpty()){hasLinkedRefund=true;break;}}catch(JSONException ignored){}}}
    Map<String,CategoryStore.Category> catMap=CategoryStore.byId(db.getReadableDatabase());Map<String,String> accounts=new HashMap<>();try(Cursor c=db.getReadableDatabase().rawQuery("SELECT id,name FROM asset_accounts",null)){while(c.moveToNext())accounts.put(c.getString(0),c.getString(1));}
    boolean showCalendarCard=HomeCustomization.isShowCalendarCard(this);
    boolean showBudgetCard=HomeCustomization.isShowBudgetCard(this);
    boolean showQuickEntry=HomeCustomization.isShowQuickEntry(this);
    boolean showTimeInList=DisplayPreferences.isShowTimeInList(this);
    boolean showAccountInList=DisplayPreferences.isShowAccountInList(this);
    String[] modules=HomeCustomization.getModuleOrder(this).split(",");
    boolean showTodaySummary=showCalendarCard&&(hasTodayBills||recent.isEmpty());
    boolean calendarTodayShown=false;if(showTodaySummary)for(String m:modules)if(HomeCustomization.MODULE_CALENDAR.equals(m.trim())){calendarTodayShown=true;break;}
    boolean needGap=false;
    for(String rawModule:modules){
      String module=rawModule.trim();
      if(HomeCustomization.MODULE_SUMMARY.equals(module)){
        if(needGap)gap(body,12);
        body.addView(LedgerCards.monthSummary(this,accentSoft,text,"¥"+money(income.subtract(expense)),"¥"+money(income),"¥"+money(expense),""));
        if(showTodaySummary&&!calendarTodayShown){gap(body,12);String todayTitle=day(today.getTimeInMillis());View todayCard=LedgerCards.daySummary(this,surfaceLow,text,muted,accentSoft,accent,todayTitle,"¥"+money(todayIncome),"¥"+money(todayExpense),hasTodayBills);boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;LedgerCalendar.colorDailyAmounts(todayCard,dark);todayCard.setContentDescription("今日收支，"+todayTitle+"，点击查看月视图");todayCard.setOnClickListener(v->openCalendar());body.addView(todayCard);}
        if(hasLinkedRefund){TextView warning=label(BillAccounting.POLICY_NOTE,11,muted,false);pad(warning,8,8,8,0);body.addView(warning);}
        if(showQuickEntry){gap(body,12);body.addView(buildHomeQuickEntryBar(catMap,accounts));}
        needGap=true;
      }else if(HomeCustomization.MODULE_CALENDAR.equals(module)){
        if(!showTodaySummary)continue;
        if(needGap)gap(body,12);
        String todayTitle=day(today.getTimeInMillis());View calendar=LedgerCards.daySummary(this,surfaceLow,text,muted,accentSoft,accent,todayTitle,"¥"+money(todayIncome),"¥"+money(todayExpense),hasTodayBills);boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;LedgerCalendar.colorDailyAmounts(calendar,dark);calendar.setContentDescription(todayTitle+"，点击查看日历");calendar.setOnClickListener(v->openCalendar());body.addView(calendar);
        needGap=true;
      }else if(HomeCustomization.MODULE_RECENT.equals(module)){
        if(needGap)gap(body,12);
        int shown=0;for(JSONObject b:recent)try{
          long time=b.optLong("transactionTime");String code=b.optString("category"),name=CategoryStore.displayName(catMap,code);CategoryStore.Category catObj=catMap.get(code);String iconKey=catObj!=null?catObj.iconKey:code;boolean transfer="transfer".equals(b.optString("transactionType")),isIncome="income".equals(b.optString("transactionType"));String who=transfer?("credit_repayment".equals(b.optString("transferKind"))?"信用还款":"账户互转"):b.optString("merchant_name");if(who.isEmpty())who=b.optString("product_name");if(who.isEmpty())who=name;if(BillAccounting.refund(b))who="退款 · "+who;String dateText=showTimeInList?((time>=today.getTimeInMillis()&&time<tomorrow.getTimeInMillis()?"今天":new SimpleDateFormat("MM-dd ",Locale.CHINA).format(new Date(time)))+new SimpleDateFormat("HH:mm",Locale.CHINA).format(new Date(time))):"";String account=showAccountInList?accounts.get(b.optString("accountId","")):"";if(account==null)account="";String amount=(transfer?"↔":isIncome?"+":"−")+money(new java.math.BigDecimal(b.optString("amount","0")));View item=LedgerCards.homeBillRow(this,surface,text,muted,iconKey,name,who,dateText,account,amount,shown==0,()->billDetail(b));body.addView(new SwipeDeleteRow(this,item,()->confirmBillDeletion(b,false)));gap(body,2);shown++;
        }catch(Exception ignored){}
        if(shown==0)body.addView(homeEmptyCard());else{TextView more=label("更多明细  ›",14,muted,false);more.setGravity(Gravity.CENTER);android.graphics.drawable.GradientDrawable moreBg=new android.graphics.drawable.GradientDrawable();moreBg.setColor(surface);float r=dp(16),small=dp(4);moreBg.setCornerRadii(new float[]{small,small,small,small,r,r,r,r});more.setBackground(moreBg);more.setOnClickListener(v->{drillYear=first.get(Calendar.YEAR);drillMonth=first.get(Calendar.MONTH);drillDay=0;drillCategory="";drillDirection="all";drillSkipDuplicate=false;drillApplyBillFilter=true;drillReturnPage=0;renderDrillPage(true);});body.addView(more,new LinearLayout.LayoutParams(-1,dp(48)));}
        needGap=true;
      }else if(HomeCustomization.MODULE_BUDGET.equals(module)){
        if(!showBudgetCard)continue;
        View budgetCard=homeBudgetCard(db,first,budgetSpent);
        if(budgetCard==null)continue;
        if(needGap)gap(body,12);
        body.addView(budgetCard);
        needGap=true;
      }
    }
  }}
  private View buildHomeQuickEntryBar(Map<String,CategoryStore.Category> catMap,Map<String,String> accounts){
    List<QuickEntryActivity.QuickEntry> all=QuickEntryActivity.listEntries(this);
    List<QuickEntryActivity.QuickEntry> enabled=new ArrayList<>();
    for(QuickEntryActivity.QuickEntry entry:all){if(entry.enabled)enabled.add(entry);}
    LinearLayout card=col();card.setBackground(shape(surfaceLow,16));pad(card,14,10,14,12);
    LinearLayout headerRow=row();
    headerRow.addView(label("快捷记账",13,muted,true),new LinearLayout.LayoutParams(0,-2,1));
    TextView manage=label("管理  ›",12,accent,true);pad(manage,8,4,4,4);
    manage.setOnClickListener(v->QuickEntryActivity.start(this));
    headerRow.addView(manage);
    card.addView(headerRow);
    if(enabled.isEmpty()){
      gap(card,4);
      TextView empty=label("暂无启用的快捷入口，点击“管理”添加",12,muted,false);
      empty.setOnClickListener(v->QuickEntryActivity.start(this));
      card.addView(empty);
      return card;
    }
    gap(card,8);
    HorizontalScrollView scroll=new HorizontalScrollView(this);
    scroll.setHorizontalScrollBarEnabled(false);
    LinearLayout chips=row();
    for(int i=0;i<enabled.size();i++){
      QuickEntryActivity.QuickEntry entry=enabled.get(i);
      String chipText=entry.defaultAmount.isEmpty()?entry.label:(entry.label+" ¥"+entry.defaultAmount);
      TextView chip=label(chipText,13,accent,true);
      pad(chip,14,8,14,8);
      chip.setBackground(shape(accentSoft,20));
      chip.setSingleLine(true);
      chip.setOnClickListener(v->triggerQuickEntry(entry,catMap,accounts));
      LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
      if(i>0)lp.leftMargin=dp(8);
      chips.addView(chip,lp);
    }
    scroll.addView(chips);
    card.addView(scroll);
    return card;
  }
  private void triggerQuickEntry(QuickEntryActivity.QuickEntry entry,Map<String,CategoryStore.Category> catMap,Map<String,String> accounts){
    if("transfer".equals(entry.direction)){
      ManualEntry.show(this,this::onBillMutatedFromHome);
      return;
    }
    LinearLayout form=col();pad(form,20,8,20,8);
    String dirLabel="income".equals(entry.direction)?"收入":"支出";
    String catLabel=CategoryStore.displayName(catMap,entry.categoryId);
    String accName=entry.accountId.isEmpty()?null:accounts.get(entry.accountId);
    String subText=dirLabel+" · "+catLabel+(accName!=null?" · "+accName:"");
    form.addView(label(subText,12,muted,false));
    gap(form,10);
    EditText amountInput=new EditText(this);
    amountInput.setSingleLine(true);
    amountInput.setHint("金额");
    amountInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
    if(!entry.defaultAmount.isEmpty()){
      amountInput.setText(entry.defaultAmount);
      amountInput.setSelection(amountInput.length());
    }
    form.addView(amountInput);
    gap(form,8);
    EditText remarkInput=new EditText(this);
    remarkInput.setSingleLine(true);
    remarkInput.setHint("备注（选填）");
    form.addView(remarkInput);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this)
        .setTitle(entry.label)
        .setView(form)
        .setNeutralButton("完整记账",(d,w)->ManualEntry.show(this,this::onBillMutatedFromHome))
        .setNegativeButton("取消",null)
        .setPositiveButton("保存",null)
        .create();
    dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
      String amtText=amountInput.getText().toString().trim();
      java.math.BigDecimal parsed;
      try{
        parsed=MoneyValues.parse(amtText,false);
        if(parsed.signum()<=0){amountInput.setError("请输入大于零的金额");return;}
      }catch(IllegalArgumentException e){
        amountInput.setError(e.getMessage());
        return;
      }
      try{
        JSONObject b=new JSONObject();
        b.put("billId",UUID.randomUUID().toString());
        b.put("transactionTime",System.currentTimeMillis());
        b.put("amount",parsed);
        b.put("remarks",remarkInput.getText().toString().trim());
        b.put("isDuplicate",false);
        b.put("bookId",BookStore.getActiveBookId(this));
        b.put("transactionType",entry.direction);
        b.put("category",entry.categoryId);
        b.put("merchant_name",entry.label);
        b.put("type","manual_bill");
        if(accName!=null){
          b.put("accountId",entry.accountId);
          b.put("accountPostingVersion",1);
        }
        try(Ledger db=new Ledger(this)){db.insertManualBill(b);}
        dialog.dismiss();
        onDataMutated(true);
        Toast.makeText(this,"已记一笔",Toast.LENGTH_SHORT).show();
      }catch(Exception e){
        notice(e.getMessage()==null?"保存失败，请重试。":e.getMessage());
      }
    }));
    dialog.show();
  }
  private View homeEmptyCard(){
    boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    if(cachedEmptyCard!=null&&cachedEmptyDark==dark){
      if(cachedEmptyCard.getParent() instanceof ViewGroup)((ViewGroup)cachedEmptyCard.getParent()).removeView(cachedEmptyCard);
      return cachedEmptyCard;
    }
    LinearLayout panel=col();panel.setGravity(Gravity.CENTER_HORIZONTAL);panel.setBackground(shape(surfaceLow,16));pad(panel,16,16,16,48);com.airbnb.lottie.LottieAnimationView illustration=new com.airbnb.lottie.LottieAnimationView(this);illustration.setAnimation("reference_dragon.json");illustration.setRepeatCount(com.airbnb.lottie.LottieDrawable.INFINITE);illustration.setContentDescription("暂无账单插画");panel.addView(illustration,new LinearLayout.LayoutParams(dp(200),dp(200)));illustration.playAnimation();TextView message=label("当前没有数据，快去添加一笔吧~",13,muted,false);message.setGravity(Gravity.CENTER);pad(message,0,24,0,0);panel.addView(message,new LinearLayout.LayoutParams(-1,-2));
    cachedEmptyDark=dark;cachedEmptyCard=panel;return panel;
  }
  private View homeBudgetCard(Ledger db,Calendar month,java.math.BigDecimal spent){
    boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    String key=new SimpleDateFormat("yyyy-MM",Locale.CHINA).format(month.getTime());
    java.util.List<BudgetStore.Budget> homeBudgets=java.util.Collections.emptyList();
    java.util.List<BudgetStore.Budget> allBudgets=java.util.Collections.emptyList();
    Map<String,CategoryStore.Category> categoryMap=new HashMap<>();
    boolean readFailed=false;
    try{
      android.database.sqlite.SQLiteDatabase wdb=db.getWritableDatabase();
      BudgetRollover.applyIfNeeded(this,wdb,key);
      homeBudgets=BudgetStore.listHomeBudgets(wdb,key);
      allBudgets=BudgetStore.list(wdb,key);
      categoryMap=CategoryStore.byId(wdb);
    }catch(Exception e){readFailed=true;}

    java.math.BigDecimal legacyBudget=null;
    try(Cursor c=db.getReadableDatabase().rawQuery("SELECT amount FROM monthly_budgets WHERE month=?",new String[]{key})){if(c.moveToFirst())legacyBudget=new java.math.BigDecimal(c.getString(0));}catch(Exception ignored){}

    boolean showMoreFooter=!HomeCustomization.isHideBudgetMore(this);
    Runnable openBudgetList=()->startActivity(new Intent(this,BudgetsActivity.class).putExtra("month",key));

    if(readFailed){
      LinearLayout container=row();container.setMinimumHeight(dp(60));container.setBackground(segmentedShape(surfaceLow,3));pad(container,16,12,16,12);
      container.addView(buildBudgetCircleIcon(R.drawable.reference_ic_default_budget,dark?0xFFF2B8B5:0xFFB3261E,dark),new LinearLayout.LayoutParams(dp(28),dp(28)));
      LinearLayout info=col();LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(0,-2,1);ip.leftMargin=dp(12);container.addView(info,ip);
      LinearLayout headline=row();
      headline.addView(label(monthShift==0?"本月预算":key+" 预算",14,text,false),new LinearLayout.LayoutParams(0,-2,1));
      headline.addView(label("读取预算失败",12,muted,false));
      info.addView(headline);
      container.setOnClickListener(v->openBudgetList.run());
      return container;
    }

    if(!homeBudgets.isEmpty()){
      LinearLayout panel=col();
      int totalCards=homeBudgets.size()+(showMoreFooter?1:0);
      for(int i=0;i<homeBudgets.size();i++){
        BudgetStore.Budget b=homeBudgets.get(i);
        int segMode=totalCards==1?3:(i==0?0:(i==totalCards-1?2:1));
        panel.addView(buildHomeBudgetItem(b,key,segMode,dark,categoryMap,openBudgetList));
        if(i<totalCards-1)gap(panel,2);
      }
      if(showMoreFooter)panel.addView(buildHomeBudgetMoreFooter(openBudgetList),new LinearLayout.LayoutParams(-1,dp(48)));
      return panel;
    }

    if(legacyBudget!=null){
      LinearLayout panel=col();
      LinearLayout container=row();container.setMinimumHeight(dp(60));container.setBackground(segmentedShape(surfaceLow,showMoreFooter?0:3));pad(container,16,12,16,12);
      container.addView(buildBudgetCircleIcon(R.drawable.reference_ic_default_budget,dark?0xFFF2B8B5:0xFFB3261E,dark),new LinearLayout.LayoutParams(dp(28),dp(28)));
      LinearLayout info=col();LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(0,-2,1);ip.leftMargin=dp(12);container.addView(info,ip);
      LinearLayout headline=row();
      headline.addView(label(monthShift==0?"本月预算":key+" 预算",14,text,false),new LinearLayout.LayoutParams(0,-2,1));
      headline.addView(label("剩余 "+money(legacyBudget.subtract(spent)),12,muted,false));
      info.addView(headline);
      int permille=legacyBudget.signum()<=0?(spent.signum()>0?1000:0):(spent.compareTo(legacyBudget)>=0?1000:spent.multiply(new java.math.BigDecimal("1000")).divide(legacyBudget,0,java.math.RoundingMode.HALF_UP).intValue());
      BudgetProgressView bar=new BudgetProgressView(this,outline,accent,text);
      BudgetStore.PeriodRange mr=BudgetStore.resolvePeriod(key,BudgetStore.PERIOD_MONTH,"","");
      bar.setValues(permille,mr.paceFraction(java.time.LocalDate.now()));
      LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,dp(10));bp.topMargin=dp(4);info.addView(bar,bp);
      container.setOnClickListener(v->openBudgetList.run());
      container.setOnLongClickListener(v->{openBudgetList.run();return true;});
      panel.addView(container);
      if(showMoreFooter){
        gap(panel,2);
        panel.addView(buildHomeBudgetMoreFooter(openBudgetList),new LinearLayout.LayoutParams(-1,dp(48)));
      }
      return panel;
    }

    LinearLayout emptyCard=col();
    emptyCard.setMinimumHeight(dp(60));
    emptyCard.setGravity(Gravity.CENTER);
    emptyCard.setBackground(segmentedShape(surfaceLow,3));
    pad(emptyCard,16,14,16,14);
    TextView emptyTitle=label("暂无显示在首页的预算或目标",14,muted,false);
    emptyTitle.setGravity(Gravity.CENTER);
    emptyCard.addView(emptyTitle);
    String subHint=!allBudgets.isEmpty()?("已有 "+allBudgets.size()+" 项预算与目标 · 点击进入管理"):"点击设置本月预算与目标";
    TextView emptySub=label(subHint,12,muted,false);
    emptySub.setGravity(Gravity.CENTER);
    pad(emptySub,0,3,0,0);
    emptyCard.addView(emptySub);
    emptyCard.setOnClickListener(v->openBudgetList.run());
    return emptyCard;
  }
  private ImageView buildBudgetCircleIcon(int iconRes,int tintColor,boolean dark){
    ImageView icon=new ImageView(this);
    icon.setImageResource(iconRes);
    icon.setImageTintList(ColorStateList.valueOf(tintColor));
    int iconBg=android.graphics.Color.argb(dark?48:34,android.graphics.Color.red(tintColor),android.graphics.Color.green(tintColor),android.graphics.Color.blue(tintColor));
    icon.setBackground(shape(iconBg,28));
    pad(icon,5,5,5,5);
    return icon;
  }
  private View buildHomeBudgetItem(BudgetStore.Budget b,String monthKey,int segMode,boolean dark,Map<String,CategoryStore.Category> categoryMap,Runnable openBudgetList){
    LinearLayout container=row();
    container.setMinimumHeight(dp(60));
    container.setBackground(segmentedShape(surfaceLow,segMode));
    pad(container,16,12,16,12);
    int defaultTint=BudgetStore.KIND_INCOME.equals(b.kind)?(dark?0xFF4DDAC8:0xFF006A60):(BudgetStore.KIND_EXPENSES.equals(b.kind)?(dark?0xFFF2B8B5:0xFFB3261E):accent);
    int tintColor=b.iconColor!=0?b.iconColor:defaultTint;
    int iconRes=BudgetUiKit.resolveIconRes(categoryMap,b.iconKey,b.category,b.kind);
    container.addView(buildBudgetCircleIcon(iconRes,tintColor,dark),new LinearLayout.LayoutParams(dp(28),dp(28)));

    LinearLayout info=col();
    LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(0,-2,1);
    ip.leftMargin=dp(12);
    container.addView(info,ip);

    LinearLayout headline=row();
    TextView titleView=label(b.name,14,text,false);
    titleView.setSingleLine(true);
    titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
    headline.addView(titleView,new LinearLayout.LayoutParams(0,-2,1));

    java.math.BigDecimal rem=b.remaining();
    String statusText;
    int statusColor=muted;
    if(BudgetStore.KIND_EXPENSES.equals(b.kind)){
      statusText=(b.overspent()?"超支 ¥":"剩余 ¥")+BudgetUiKit.money(rem.abs());
      if(b.overspent())statusColor=dark?0xFFFFB4AB:0xFFBA1A1A;
    }else{
      statusText=b.reached()?("已达成 +¥"+BudgetUiKit.money(b.actual().subtract(b.goal()))):("还差 ¥"+BudgetUiKit.money(rem.abs()));
      if(b.reached())statusColor=dark?0xFF5DD4B1:0xFF0D7A5F;
    }
    TextView statusView=label(statusText,12,statusColor,b.overspent()||b.reached());
    LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-2,-2);
    slp.leftMargin=dp(8);
    headline.addView(statusView,slp);
    info.addView(headline);

    int fill=b.overspent()?(dark?0xFFFFB4AB:0xFFBA1A1A):b.reached()?(dark?0xFF5DD4B1:0xFF0D7A5F):(b.iconColor!=0?b.iconColor:accent);
    BudgetProgressView bar=new BudgetProgressView(this,outline,fill,text);
    BudgetStore.PeriodRange range=b.periodRange();
    java.time.LocalDate today=java.time.LocalDate.now();
    bar.setValues(b.progressPermille(),range.paceFraction(today));
    LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-1,dp(10));
    bp.topMargin=dp(4);
    info.addView(bar,bp);

    LinearLayout bottom=row();
    String actualPrefix=BudgetStore.KIND_EXPENSES.equals(b.kind)?"已用 ":(BudgetStore.KIND_INCOME.equals(b.kind)?"已收 ":"结余 ");
    TextView actualView=label(actualPrefix+BudgetUiKit.signedYuan(b.actual())+" / "+BudgetUiKit.signedYuan(b.goal()),11,muted,false);
    actualView.setSingleLine(true);
    actualView.setEllipsize(android.text.TextUtils.TruncateAt.END);
    bottom.addView(actualView,new LinearLayout.LayoutParams(0,-2,1));
    long remDays=range.remainingDaysFrom(today);
    String dailyText=remDays<=0?"周期已结束":"剩余日均 "+BudgetUiKit.signedYuan(b.remainingDailyAvg(today).max(java.math.BigDecimal.ZERO));
    bottom.addView(label(dailyText,11,muted,false));
    LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(-1,-2);
    blp.topMargin=dp(4);
    info.addView(bottom,blp);

    container.setOnClickListener(v->startActivity(new Intent(this,BudgetsActivity.class).putExtra("month",monthKey).putExtra("budget_id",b.id)));
    container.setOnLongClickListener(v->{openBudgetList.run();return true;});
    return container;
  }
  private View buildHomeBudgetMoreFooter(Runnable openBudgetList){
    TextView more=label("更多预算  ›",14,muted,false);
    more.setGravity(Gravity.CENTER);
    more.setBackground(segmentedShape(surfaceLow,2));
    more.setOnClickListener(v->openBudgetList.run());
    return more;
  }
  private void gapHorizontal(LinearLayout l,int w){l.addView(new View(this),new LinearLayout.LayoutParams(dp(w),1));}
  private TextView smallButton(String textValue,Runnable r){TextView t=label(textValue,14,accent,true);pad(t,20,12,20,12);t.setBackground(shape(accentSoft,22));t.setOnClickListener(v->r.run());LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.setMargins(dp(5),0,dp(5),0);t.setLayoutParams(p);return t;}
  private void billDetail(JSONObject bill) {
    BillDetailSheet.show(this, bill, () -> confirmBillDeletion(bill, true), this::show);
  }
  private void confirmBillDeletion(JSONObject bill, boolean reopenDetailOnCancel) {
    String id = bill.optString("billId");
    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
        .setTitle("删除这笔账单？")
        .setMessage(date(bill.optLong("transactionTime")) + " · ¥" + bill.optString("amount")
            + "\n删除后可在设置中的账单回收站恢复。" + AccountPosting.removalMessage(bill));
    if (reopenDetailOnCancel) {
      builder.setNegativeButton("取消", (dialog, button) -> billDetail(bill));
    } else {
      builder.setNegativeButton("取消", null);
    }
    builder.setPositiveButton("删除", (dialog, button) -> {
          try (Ledger db = new Ledger(this)) {
            int previousScrollY = mainScroll == null ? 0 : mainScroll.getScrollY();
            int previousPage = page;
            boolean deleted = BillRecycleBin.moveToTrash(this, id, bill);
            show();
            ScrollView refreshedScroll = mainScroll;
            if (refreshedScroll != null) {
              refreshedScroll.getViewTreeObserver().addOnGlobalLayoutListener(
                  new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                      refreshedScroll.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                      if (mainScroll == refreshedScroll && page == previousPage) {
                        refreshedScroll.scrollTo(0, previousScrollY);
                      }
                    }
                  });
            }
            if (deleted) Toast.makeText(this, "账单已删除", Toast.LENGTH_SHORT).show();
            else notice("账单不存在，或有关联退款及账单；请先处理退款或解除关联。");
          } catch (android.database.SQLException ex) {
            notice("删除失败，请重试。");
          }
        }).show();
  }
  private String money(java.math.BigDecimal n){return n.setScale(2,java.math.RoundingMode.HALF_UP).toPlainString();}
  private void showStatistics(){
    Calendar current=Calendar.getInstance();current.set(Calendar.DAY_OF_MONTH,1);current.set(Calendar.HOUR_OF_DAY,0);current.set(Calendar.MINUTE,0);current.set(Calendar.SECOND,0);current.set(Calendar.MILLISECOND,0);current.add(Calendar.MONTH,monthShift);
    ReportPeriod period=new ReportPeriod(current);int days=current.getActualMaximum(Calendar.DAY_OF_MONTH);
    Statistics expense=new Statistics(days),income=new Statistics(days);java.math.BigDecimal[] expenseMonths=new java.math.BigDecimal[6],incomeMonths=new java.math.BigDecimal[6];Arrays.fill(expenseMonths,java.math.BigDecimal.ZERO);Arrays.fill(incomeMonths,java.math.BigDecimal.ZERO);String[] monthLabels=period.monthLabels();
    String activeBookId=BookStore.getActiveBookId(this);
    Map<String,CategoryStore.Category> categories=new HashMap<>();try(Ledger db=new Ledger(this)){
      categories=CategoryStore.byId(db.getReadableDatabase());
      try(Cursor c=db.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",new String[]{Long.toString(period.startMillis()),Long.toString(period.endMillis())})){while(c.moveToNext())try{JSONObject bill=new JSONObject(c.getString(0));if(!BookStore.billMatchesBook(bill,activeBookId))continue;if(statsExcludeDuplicates&&bill.optBoolean("isDuplicate"))continue;String direction=BillAccounting.direction(bill);if(!direction.equals("income")&&!direction.equals("expenses"))continue;java.math.BigDecimal value=BillAccounting.amount(bill);Calendar date=Calendar.getInstance();date.setTimeInMillis(bill.getLong("transactionTime"));int index=period.index(date.getTimeInMillis());if(index<0||index>=6)continue;java.math.BigDecimal[] months=direction.equals("income")?incomeMonths:expenseMonths;months[index]=months[index].add(value);if(index==5){String code=bill.optString("category");String cat=CategoryStore.displayName(categories,code);(direction.equals("income")?income:expense).add(date.get(Calendar.DAY_OF_MONTH),cat,value);}}catch(Exception ignored){}}
    }
    body.addView(reportPanel(current,expense,expenseMonths,monthLabels,false));gap(body,12);body.addView(reportPanel(current,income,incomeMonths,monthLabels,true));gap(body,12);TextView note=label(BillAccounting.POLICY_NOTE,11,muted,false);pad(note,8,0,8,0);body.addView(note);
  }
  private View reportPanel(Calendar month,Statistics stats,java.math.BigDecimal[] months,String[] labels,boolean incoming){
    int chartColor=incoming?0xff0c8f85:0xffe55a42;LinearLayout card=col();card.setBackground(shape(surfaceLow,16));
    String[] names=incoming?new String[]{"类别","标签","角色","商家","账户"}:new String[]{"小类","大类","标签","角色","商家","账户"};
    String[] dimKeys=incoming
        ?new String[]{ReportEngine.DIM_CATEGORY,ReportEngine.DIM_TAG,ReportEngine.DIM_MEMBER,ReportEngine.DIM_MERCHANT,ReportEngine.DIM_ACCOUNT}
        :new String[]{ReportEngine.DIM_CATEGORY,ReportEngine.DIM_PARENT_CATEGORY,ReportEngine.DIM_TAG,ReportEngine.DIM_MEMBER,ReportEngine.DIM_MERCHANT,ReportEngine.DIM_ACCOUNT};
    TextView[] tabTextViews=new TextView[names.length];
    View[] tabIndicators=new View[names.length];
    LinearLayout summary=row();pad(summary,16,0,16,0);
    final long[] monthRange=ReportEngine.periodRange(ReportEngine.PERIOD_MONTH,month.getTimeInMillis());
    final String reportMode=incoming?ReportEngine.MODE_INCOME:ReportEngine.MODE_EXPENSE;
    Runnable[] renderSummary=new Runnable[1];
    final int[] selectedIndex={0};
    renderSummary[0]=()->{
      summary.removeAllViews();
      String dimKey=dimKeys[selectedIndex[0]];
      Statistics activeStats=selectedIndex[0]==0?stats:ReportEngine.generate(this,dimKey,ReportEngine.PERIOD_MONTH,reportMode,monthRange[0],monthRange[1]).toStatistics();
      ReportChart ring=new ReportChart(this,activeStats,chartColor,text,incoming?"总收入":"总支出");
      ring.setSelection(idx->{
        List<Map.Entry<String,java.math.BigDecimal>> list=activeStats.sorted();
        if(idx<list.size()){
          statsDirection=reportMode;
          if(ReportEngine.DIM_CATEGORY.equals(dimKey))openDrill(month,0,list.get(idx).getKey());
          else ReportListActivity.start(this,monthRange[0],monthRange[1],reportMode);
        }
      });
      summary.addView(ring,new LinearLayout.LayoutParams(dp(120),dp(120)));
      LinearLayout legend=col();pad(legend,24,0,0,0);
      List<Map.Entry<String,java.math.BigDecimal>> entries=activeStats.sorted();
      if(entries.isEmpty())legend.addView(label(incoming?"暂无收入数据":"暂无支出数据",13,muted,false));
      else for(int i=0;i<Math.min(entries.size(),4);i++){
        Map.Entry<String,java.math.BigDecimal> entry=entries.get(i);
        TextView line=label(entry.getKey()+"  "+money(entry.getValue()),12,text,false);
        line.setSingleLine(true);line.setEllipsize(android.text.TextUtils.TruncateAt.END);line.setPadding(0,dp(3),0,dp(3));
        line.setOnClickListener(v->{
          statsDirection=reportMode;
          if(ReportEngine.DIM_CATEGORY.equals(dimKey))openDrill(month,0,entry.getKey());
          else ReportListActivity.start(this,monthRange[0],monthRange[1],reportMode);
        });
        legend.addView(line);
      }
      summary.addView(legend,new LinearLayout.LayoutParams(0,-2,1));
    };
    LinearLayout tabs=row();
    for(int i=0;i<names.length;i++){
      final int index=i;
      LinearLayout column=col();column.setGravity(Gravity.CENTER);
      TextView name=label(names[i],13,i==0?accent:text,i==0);name.setGravity(Gravity.CENTER);
      tabTextViews[i]=name;
      column.addView(name,new LinearLayout.LayoutParams(-1,dp(35)));
      View indicator=new View(this);indicator.setBackground(shape(i==0?accent:Color.TRANSPARENT,4));
      tabIndicators[i]=indicator;
      column.addView(indicator,new LinearLayout.LayoutParams(dp(24),dp(3)));
      column.setOnClickListener(v->{
        if(selectedIndex[0]==index&&index==0){statsDirection=reportMode;chooseStatsCategory(month,stats);return;}
        selectedIndex[0]=index;
        for(int j=0;j<names.length;j++){
          boolean active=(j==index);
          tabTextViews[j].setTextColor(active?accent:text);
          tabTextViews[j].setTypeface(Typeface.DEFAULT,active?Typeface.BOLD:Typeface.NORMAL);
          tabIndicators[j].setBackground(shape(active?accent:Color.TRANSPARENT,4));
        }
        renderSummary[0].run();
      });
      tabs.addView(column,new LinearLayout.LayoutParams(0,dp(40),1));
    }
    card.addView(tabs);
    renderSummary[0].run();
    card.addView(summary,new LinearLayout.LayoutParams(-1,dp(160)));
    View line1=new View(this);line1.setBackgroundColor(outline);LinearLayout.LayoutParams sep=new LinearLayout.LayoutParams(-1,dp(1));sep.setMargins(dp(16),0,dp(16),0);card.addView(line1,sep);TextView heading=label(incoming?"逐月收入":"逐月支出",14,text,false);pad(heading,16,16,16,0);card.addView(heading);
    ReportChart trend=new ReportChart(this,months,labels,chartColor,muted);trend.setSelection(index->{Calendar chosen=(Calendar)month.clone();chosen.add(Calendar.MONTH,index-5);statsDirection=incoming?"income":"expenses";openDrill(chosen,0,"");});LinearLayout.LayoutParams tp=new LinearLayout.LayoutParams(-1,dp(160));tp.setMargins(dp(16),0,dp(16),0);card.addView(trend,tp);
    View line2=new View(this);line2.setBackgroundColor(outline);LinearLayout.LayoutParams sep2=new LinearLayout.LayoutParams(-1,dp(1));sep2.setMargins(dp(16),0,dp(16),0);card.addView(line2,sep2);
    LinearLayout footerRow=row();footerRow.setMinimumHeight(dp(60));pad(footerRow,16,14,16,14);
    LinearLayout summaryClick=row();summaryClick.setGravity(Gravity.CENTER_VERTICAL);
    View dot=new View(this);dot.setBackground(shape(chartColor,4));
    LinearLayout.LayoutParams dpDot=new LinearLayout.LayoutParams(dp(8),dp(8));dpDot.rightMargin=dp(8);
    summaryClick.addView(dot,dpDot);
    String summaryText=stats.count==0?("暂无"+(incoming?"收入":"支出")+"数据"):((incoming?"收入 ":"支出 ")+money(stats.total)+" · "+stats.count+" 笔");
    TextView footer=label(summaryText,13,text,false);footer.setMaxLines(2);footer.setEllipsize(android.text.TextUtils.TruncateAt.END);
    summaryClick.addView(footer,new LinearLayout.LayoutParams(0,-2,1));
    summaryClick.setOnClickListener(v->{statsDirection=incoming?"income":"expenses";chooseStatsDay(month,stats);});
    footerRow.addView(summaryClick,new LinearLayout.LayoutParams(0,-2,1));
    TextView detailLink=label("排行与日收支差详情 ›",12,muted,false);pad(detailLink,8,4,0,4);
    detailLink.setOnClickListener(v->ReportListActivity.start(this,monthRange[0],monthRange[1],reportMode));
    footerRow.addView(detailLink,new LinearLayout.LayoutParams(-2,-2));
    card.addView(footerRow);
    return card;
  }
  private LinearLayout monthNavigation(Calendar current) {
    LinearLayout period = row();
    int buttonSize = dp(56);
    period.addView(monthArrow(-1), new LinearLayout.LayoutParams(buttonSize, buttonSize));

    String selectedMonth = new SimpleDateFormat("yyyy年 M月", Locale.CHINA).format(current.getTime());
    TextView month = label(selectedMonth + " ▾", 17, text, true);
    month.setGravity(Gravity.CENTER);
    month.setMinHeight(dp(48));
    month.setContentDescription("选择年月");
    month.setOnClickListener(view -> chooseMonth(current));
    period.addView(month, new LinearLayout.LayoutParams(0, -2, 1));

    period.addView(monthArrow(1), new LinearLayout.LayoutParams(buttonSize, buttonSize));
    return period;
  }

  private AppCompatImageButton monthArrow(int direction) {
    AppCompatImageButton button = new AppCompatImageButton(this) {
      private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
      private final Path chevron = new Path();

      @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float x = getWidth() / 2f;
        float y = getHeight() / 2f;
        paint.setColor(accent);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(3));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        chevron.reset();
        chevron.moveTo(x - direction * dp(5), y - dp(10));
        chevron.lineTo(x + direction * dp(5), y);
        chevron.lineTo(x - direction * dp(5), y + dp(10));
        canvas.drawPath(chevron, paint);
      }
    };
    int ripple = (accent & 0x00ffffff) | 0x33000000;
    button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape(accentSoft, 28), null));
    button.setContentDescription(direction < 0 ? "上个月" : "下个月");
    button.setOnClickListener(view -> {
      monthShift += direction;
      offset = 0;
      show();
    });
    return button;
  }

  private void chooseMonth(Calendar current){
    LinearLayout pickers=row();pickers.setGravity(Gravity.CENTER);NumberPicker year=new NumberPicker(this),month=new NumberPicker(this);year.setMinValue(1900);year.setMaxValue(2100);year.setWrapSelectorWheel(false);year.setValue(Math.max(1900,Math.min(2100,current.get(Calendar.YEAR))));month.setMinValue(1);month.setMaxValue(12);month.setWrapSelectorWheel(false);month.setValue(current.get(Calendar.MONTH)+1);year.setContentDescription("年份");month.setContentDescription("月份");pickers.addView(year,new LinearLayout.LayoutParams(dp(100),-2));pickers.addView(label("年",15,text,false));pickers.addView(month,new LinearLayout.LayoutParams(dp(85),-2));pickers.addView(label("月",15,text,false));
    new MaterialAlertDialogBuilder(this).setTitle("选择年月").setView(pickers).setPositiveButton("确定",(d,w)->{year.clearFocus();month.clearFocus();Calendar now=Calendar.getInstance();int nextShift=(year.getValue()-now.get(Calendar.YEAR))*12+(month.getValue()-1-now.get(Calendar.MONTH));int delta=Integer.compare(nextShift,monthShift);monthShift=nextShift;offset=0;tabDirty[TAB_HOME]=true;tabDirty[TAB_REPORT]=true;if(viewPager!=null)renderTab(viewPager.getCurrentItem(),delta);if(viewPager!=null)viewPager.post(this::prewarmDirtyTabs);}).setNegativeButton("取消",null).show();
  }
  private void chooseStatsDay(Calendar month,Statistics stats){String[] items=new String[stats.daily.length];for(int i=0;i<items.length;i++)items[i]=(i+1)+"日  ·  ¥"+money(stats.daily[i]);new MaterialAlertDialogBuilder(this).setTitle("选择日期查看账单").setItems(items,(d,index)->openDrill(month,index+1,"")).setNegativeButton("取消",null).show();}
  private void chooseStatsCategory(Calendar month,Statistics stats){List<Map.Entry<String,java.math.BigDecimal>> list=stats.sorted();if(list.isEmpty()){notice("当月没有可统计的分类。");return;}String[] items=new String[list.size()];for(int i=0;i<items.length;i++)items[i]=list.get(i).getKey()+"  ·  ¥"+money(list.get(i).getValue());new MaterialAlertDialogBuilder(this).setTitle("选择分类查看账单").setItems(items,(d,index)->openDrill(month,0,list.get(index).getKey())).setNegativeButton("取消",null).show();}
  private void openDrill(Calendar month,int day,String category){drillYear=month.get(Calendar.YEAR);drillMonth=month.get(Calendar.MONTH);drillDay=day;drillCategory=category;drillDirection=statsDirection;drillSkipDuplicate=statsExcludeDuplicates;drillApplyBillFilter=false;drillReturnPage=4;renderDrillPage(true);}
  @Override public void onBackPressed(){
    if(!handleBackNavigation())super.onBackPressed();
  }
  private boolean handleBackNavigation(){
    if(drawer!=null&&drawer.isDrawerOpen(GravityCompat.START)){drawer.closeDrawer(GravityCompat.START);return true;}
    if(page==5){dismissDrillPage();return true;}
    if(viewPager!=null&&viewPager.getCurrentItem()!=TAB_HOME){
      navigateBottom(AppBottomNavigation.HOME);
      if(nav!=null)nav.selectSilently(AppBottomNavigation.HOME);
      return true;
    }
    return false;
  }
  private void showDrillBills(){
    Calendar start=Calendar.getInstance();start.clear();start.set(drillYear,drillMonth,drillDay>0?drillDay:1,0,0,0);Calendar end=(Calendar)start.clone();end.add(drillDay>0?Calendar.DAY_OF_MONTH:Calendar.MONTH,1);
    String period=new SimpleDateFormat(drillDay>0?"yyyy年 M月 d日":"yyyy年 M月",Locale.CHINA).format(start.getTime());String title=drillDay>0?period+" 账单":drillCategory+"账单";
    LinearLayout back=row();TextView b=label(drillReturnPage==0?"‹  返回账单":"‹  返回统计",15,accent,true);pad(b,0,0,20,8);b.setOnClickListener(v->dismissDrillPage());back.addView(b);body.addView(back);header(title,period+" · "+("all".equals(drillDirection)?"收支":("income".equals(drillDirection)?"收入":"支出"))+(drillSkipDuplicate?" · 不含疑似重复":" · 含疑似重复"));
    String activeBookId=BookStore.getActiveBookId(this);
    ArrayList<JSONObject> entries=new ArrayList<>();Map<String,CategoryStore.Category> categories=new HashMap<>();java.math.BigDecimal sum=java.math.BigDecimal.ZERO, drillIncome=java.math.BigDecimal.ZERO, drillExpense=java.math.BigDecimal.ZERO;
    try(Ledger db=new Ledger(this)){
      categories=CategoryStore.byId(db.getReadableDatabase());
      try(Cursor c=db.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC,id",new String[]{Long.toString(start.getTimeInMillis()),Long.toString(end.getTimeInMillis())})){while(c.moveToNext())try{JSONObject item=new JSONObject(c.getString(0));if(!BookStore.billMatchesBook(item,activeBookId))continue;if((!"all".equals(drillDirection)&&!drillDirection.equals(BillAccounting.direction(item)))||(drillSkipDuplicate&&item.optBoolean("isDuplicate"))||(drillApplyBillFilter&&!billMatches(item)))continue;String code=item.optString("category"),name=CategoryStore.displayName(categories,code);if(!drillCategory.isEmpty()&&!drillCategory.equals(name))continue;java.math.BigDecimal amount=BillAccounting.amount(item);entries.add(item);if(!"transfer".equals(BillAccounting.direction(item)))sum=sum.add(amount);drillIncome=drillIncome.add(BillAccounting.income(item));drillExpense=drillExpense.add(BillAccounting.expense(item));}catch(Exception ignored){}}
    }
    LinearLayout total=col();pad(total,18,14,18,14);total.setBackground(shape(accentSoft,20));total.addView(label("共 "+entries.size()+" 笔",13,text,false));gap(total,3);total.addView(label("all".equals(drillDirection)?"收入 ¥"+money(drillIncome)+"   支出 ¥"+money(drillExpense):"¥"+money(sum),"all".equals(drillDirection)?16:23,text,true));body.addView(total);gap(body,16);
    String previous="";for(int i=0;i<entries.size();i++){JSONObject item=entries.get(i);long time=item.optLong("transactionTime");String current=day(time);if(drillDay==0&&!current.equals(previous)){TextView heading=label(current,13,muted,true);pad(heading,2,8,0,8);body.addView(heading);previous=current;}String code=item.optString("category"),name=CategoryStore.displayName(categories,code),who=item.optString("merchant_name");if(who.isEmpty())who=item.optString("product_name");if(who.isEmpty())who=name;if(BillAccounting.refund(item))who="退款 · "+who;String source=item.optString("paymentSource");String subtitle=date(time)+" · "+name+(source.isEmpty()?"":" · "+source)+(item.optBoolean("isDuplicate")?" · 疑似重复":"");String amount=("transfer".equals(item.optString("transactionType"))?"↔":"income".equals(item.optString("transactionType"))?"+":"−")+"¥"+item.optString("amount");body.addView(new SwipeDeleteRow(this,action(who+"  "+amount,subtitle,()->billDetail(item)),()->confirmBillDeletion(item,false)));gap(body,6);}
    if(entries.isEmpty())body.addView(label("当前条件下没有账单。",14,muted,false));
  }
  private boolean billMatches(JSONObject b){String dir=BillAccounting.direction(b);if(billDirection.equals("支出")&&!dir.equals("expenses"))return false;if(billDirection.equals("收入")&&!dir.equals("income"))return false;if(billDirection.equals("转账")&&!dir.equals("transfer"))return false;if(duplicateOnly&&!b.optBoolean("isDuplicate"))return false;return billSearch.isEmpty()||b.toString().toLowerCase(Locale.ROOT).contains(billSearch.toLowerCase(Locale.ROOT))||TransferDetails.matchesAccountNames(this,b,billSearch);}
  private void billFilter(){LinearLayout box=col();pad(box,20,0,20,0);EditText query=new EditText(this);query.setSingleLine(true);query.setHint("搜索商户、账户、分类或备注");query.setText(billSearch);box.addView(query);Spinner dir=new Spinner(this);String[] options={"全部","支出","收入","转账"};dir.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,options));dir.setSelection(Arrays.asList(options).indexOf(billDirection));box.addView(dir);CheckBox dup=new CheckBox(this);dup.setText("只看疑似重复");dup.setChecked(duplicateOnly);box.addView(dup);new MaterialAlertDialogBuilder(this).setTitle("筛选当月账单").setView(box).setPositiveButton("应用",(d,w)->{billSearch=query.getText().toString().trim();billDirection=options[dir.getSelectedItemPosition()];duplicateOnly=dup.isChecked();offset=0;tabDirty[TAB_HOME]=true;renderTab(TAB_HOME,0);}).setNeutralButton("清除",(d,w)->{billSearch="";billDirection="全部";duplicateOnly=false;offset=0;tabDirty[TAB_HOME]=true;renderTab(TAB_HOME,0);}).setNegativeButton("取消",null).show();}
  private void openFile(int request){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");startActivityForResult(i,request);}
  private void manageCategoryRules(){ArrayList<String> sources=new ArrayList<>(),merchants=new ArrayList<>(),directions=new ArrayList<>(),labels=new ArrayList<>();try(Ledger db=new Ledger(this)){android.database.sqlite.SQLiteDatabase rdb=db.getReadableDatabase();Map<String,CategoryStore.Category> catMap=CategoryStore.byId(rdb);try(Cursor c=rdb.rawQuery("SELECT source,merchant,direction,category FROM category_rules ORDER BY source,merchant",null)){while(c.moveToNext()){String source=c.getString(0),merchant=c.getString(1),direction=c.getString(2);sources.add(source);merchants.add(merchant);directions.add(direction);labels.add(source+" · "+merchant+" · "+("income".equals(direction)?"收入":"支出")+" → "+CategoryStore.displayName(catMap,c.getString(3)));}}}if(labels.isEmpty()){notice("还没有保存商户分类规则。确认识别账单时可勾选“记住此商户的分类”。");return;}new MaterialAlertDialogBuilder(this).setTitle("商户分类规则").setItems(labels.toArray(new String[0]),(d,index)->new MaterialAlertDialogBuilder(this).setTitle("删除此规则？").setMessage(labels.get(index)+"\n删除后不再自动套用此规则，已有账单不会改变。").setPositiveButton("删除",(d2,w)->{try(Ledger db=new Ledger(this)){db.getWritableDatabase().delete("category_rules","source=? AND merchant=? AND direction=?",new String[]{sources.get(index),merchants.get(index),directions.get(index)});}notice("规则已删除。");}).setNegativeButton("取消",null).show()).setNegativeButton("关闭",null).show();}
  private void addCategory(){SettingsActivity.start(this,SettingsActivity.PAGE_CATEGORIES);}
  private boolean memoryMatches(JSONObject m){if(!memorySearch.isEmpty()&&!m.toString().toLowerCase(Locale.ROOT).contains(memorySearch.toLowerCase(Locale.ROOT)))return false;if(memoryCollection.isEmpty())return true;JSONArray ids=m.optJSONArray("collectionIds");if(ids!=null)for(int i=0;i<ids.length();i++)if(memoryCollection.equals(ids.optString(i)))return true;return false;}
  private void showMemories(){header("记忆","浏览已导入的文字、合集和附件");LinearLayout tools=row();tools.addView(smallButton("搜索",()->{EditText q=new EditText(this);q.setSingleLine(true);q.setHint("标题、内容或来源");q.setText(memorySearch);new MaterialAlertDialogBuilder(this).setTitle("搜索记忆").setView(q).setPositiveButton("搜索",(d,w)->{memorySearch=q.getText().toString().trim();memoryOffset=0;show();}).setNeutralButton("清除",(d,w)->{memorySearch="";memoryOffset=0;show();}).setNegativeButton("取消",null).show();}));tools.addView(smallButton("合集",this::chooseMemoryCollection));body.addView(tools);gap(body,12);ArrayList<JSONObject> list=new ArrayList<>();try(Ledger db=new Ledger(this);Cursor c=db.getReadableDatabase().rawQuery("SELECT raw FROM memories ORDER BY created_time DESC, id",null)){while(c.moveToNext())try{JSONObject m=new JSONObject(c.getString(0));if(memoryMatches(m))list.add(m);}catch(JSONException ignored){}}
    body.addView(label("记忆 · "+list.size()+" 条"+(memorySearch.isEmpty()?"":" · 搜索中")+(memoryCollection.isEmpty()?"":" · 已选合集"),17,text,true));gap(body,10);int end=Math.min(list.size(),memoryOffset+PAGE_SIZE);for(int i=memoryOffset;i<end;i++){JSONObject m=list.get(i);String title=m.optString("title");if(title.isEmpty())title="未命名记忆";String summary=m.optString("summary");if(summary.isEmpty())summary=m.optString("dataText");summary=summary.replace("\n"," ");if(summary.length()>90)summary=summary.substring(0,90)+"…";String desc=date(m.optLong("createdTime"))+" · "+m.optString("appName")+"\n"+summary;body.addView(action(title,desc,()->memoryDetail(m)));gap(body,8);}if(list.isEmpty())body.addView(label("没有匹配的记忆，可在数据管理中导入。",14,muted,false));LinearLayout paging=row();paging.setGravity(Gravity.CENTER);if(memoryOffset>0)paging.addView(smallButton("上一页",()->{memoryOffset=Math.max(0,memoryOffset-PAGE_SIZE);show();}));if(end<list.size())paging.addView(smallButton("下一页",()->{memoryOffset+=PAGE_SIZE;show();}));body.addView(paging);
  }
  private void chooseMemoryCollection(){ArrayList<String> ids=new ArrayList<>(),names=new ArrayList<>();ids.add("");names.add("全部记忆");try(Ledger db=new Ledger(this);Cursor c=db.getReadableDatabase().rawQuery("SELECT id,raw FROM memory_collections ORDER BY id",null)){while(c.moveToNext())try{JSONObject x=new JSONObject(c.getString(1));ids.add(c.getString(0));String n=x.optString("collectionName");names.add(n.equals("#bill_collection#")?"账单合集":n);}catch(JSONException ignored){}}new MaterialAlertDialogBuilder(this).setTitle("选择合集").setItems(names.toArray(new String[0]),(d,w)->{memoryCollection=ids.get(w);memoryOffset=0;show();}).show();}
  private void memoryDetail(JSONObject m){LinearLayout detail=col();pad(detail,20,0,20,12);detail.addView(label(date(m.optLong("createdTime"))+" · "+m.optString("appName"),12,muted,false));String summary=m.optString("summary"),content=m.optString("dataTextCleanup");if(content.isEmpty())content=m.optString("dataText");if(!summary.isEmpty())detail.addView(label(summary,14,text,false));if(!content.isEmpty()&&!content.equals(summary)){gap(detail,12);detail.addView(label(content,14,text,false));}LinkedHashSet<String> attachments=new LinkedHashSet<>();String shot=m.optString("screenshot"),audio=m.optString("audioFile");if(!shot.isEmpty())attachments.add(shot);if(!audio.isEmpty())attachments.add(audio);JSONArray arr=m.optJSONArray("attachments");if(arr!=null)for(int i=0;i<arr.length();i++){JSONObject a=arr.optJSONObject(i);if(a!=null){String path=a.optString("path");if(path.isEmpty())path=a.optString("uri");if(!path.isEmpty())attachments.add(path);}}if(!attachments.isEmpty()){gap(detail,14);detail.addView(label("附件",16,text,true));int n=0;for(String path:attachments){n++;detail.addView(action("打开附件 "+n,null,()->MemoryAttachments.open(this,path)));gap(detail,4);}}ScrollView scroll=new ScrollView(this);scroll.addView(detail);new MaterialAlertDialogBuilder(this).setTitle(m.optString("title","记忆详情")).setView(scroll).setPositiveButton("关闭",null).show();}
  private String categoryDisplay(Ledger db,String code){return CategoryStore.displayName(CategoryStore.byId(db.getReadableDatabase()),code);}
  private void showCapture(){header("自动识别","开启后识别的交易会先等待确认");body.addView(action("支付页面识别","识别微信、支付宝及购物应用的支付成功页面",()->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));gap(body,8);body.addView(action("支付宝通知识别","通过通知访问读取支付提醒",()->startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));gap(body,8);body.addView(action("通知识别悬浮提示",Settings.canDrawOverlays(this)?"已允许在其他应用上显示":"为支付宝通知启用悬浮显示权限",()->{try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));}catch(Exception e){notice("无法打开悬浮窗设置，请在系统设置中为拾账允许显示在其他应用上层。");}}));gap(body,24);body.addView(label("待确认",19,text,true));gap(body,12);int count=0;
    try(Ledger db=new Ledger(this);Cursor c=db.getReadableDatabase().rawQuery("SELECT id,time,amount,direction,status,source,merchant,category,category_reason,payment_method,possible_duplicate,time_source FROM candidates ORDER BY observed_at DESC LIMIT 100",null)){
      while(c.moveToNext()){count++;String id=c.getString(0),amount=c.getString(2),dir=c.getString(3),status=c.getString(4),source=c.getString(5),merchant=c.getString(6),suggested=c.getString(7),reason=c.getString(8),method=c.getString(9),duplicate=c.getString(10),timeSource=c.getString(11);long time=c.getLong(1);String desc=date(time)+" · 建议分类："+categoryDisplay(db,suggested)+(merchant.isEmpty()?"":" · "+merchant)+(duplicate.isEmpty()?"":" · 疑似重复");
        body.addView(action(source+"  "+("income".equals(dir)?"收入":"支出")+" ¥"+amount,desc,()->confirmCandidate(id,amount,dir,status,source,merchant,suggested,reason,method,duplicate,timeSource,time)));gap(body,8);
      }}
    if(count==0){LinearLayout empty=col();pad(empty,20,22,20,22);empty.setBackground(shape(surface,20));empty.addView(label("暂无待确认记录",15,text,true));gap(empty,4);empty.addView(label("识别到交易后会显示在这里。",13,muted,false));body.addView(empty);}}
  private void confirmCandidate(String id,String amount,String direction,String status,String source,String merchant,String suggested,String reason,String method,String duplicate,String timeSource,long time){
    CandidateConfirmDialog.show(this,id,amount,direction,status,source,merchant,suggested,reason,method,duplicate,timeSource,time,this::show);
  }
  @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==CALENDAR){if(result==RESULT_OK&&data!=null){int nextShift=data.getIntExtra("monthShift",monthShift);if(nextShift!=monthShift){monthShift=nextShift;offset=0;}}show();}}
}

















