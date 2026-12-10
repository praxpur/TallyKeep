package cn.localledger.app;

import static org.junit.Assert.*;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.os.Looper;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
public class BottomNavigationTest {
  private AppBottomNavigation find(View view){
    if(view instanceof AppBottomNavigation)return (AppBottomNavigation)view;
    if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){AppBottomNavigation found=find(group.getChildAt(i));if(found!=null)return found;}}
    return null;
  }
  @Test public void explicitHomeOverridesRestoredReportOnColdStart(){
    Intent intent=new Intent(RuntimeEnvironment.getApplication(),MainActivity.class).putExtra("navigation_target",AppBottomNavigation.HOME);
    android.os.Bundle state=new android.os.Bundle();state.putInt("page",4);
    MainActivity activity=Robolectric.buildActivity(MainActivity.class,intent).create(state).start().resume().visible().get();
    AppBottomNavigation bar=find(activity.findViewById(android.R.id.content));assertNotNull(bar);assertEquals(AppBottomNavigation.HOME,bar.getSelectedItemId());activity.finish();
  }
  @Test public void reportAndHomeCanSwitchInSameActivity(){
    MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();AppBottomNavigation bar=find(activity.findViewById(android.R.id.content));assertNotNull(bar);
    bar.setSelectedItemId(AppBottomNavigation.REPORT);Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(AppBottomNavigation.REPORT,bar.getSelectedItemId());
    bar.setSelectedItemId(AppBottomNavigation.HOME);Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(AppBottomNavigation.HOME,bar.getSelectedItemId());activity.finish();
  }
  @Test public void rapidReselectionCancelsPendingAccountLaunch(){
    MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();AppBottomNavigation bar=find(activity.findViewById(android.R.id.content));
    bar.setSelectedItemId(AppBottomNavigation.ACCOUNT);bar.setSelectedItemId(AppBottomNavigation.HOME);Shadows.shadowOf(Looper.getMainLooper()).idleFor(300,TimeUnit.MILLISECONDS);
    assertNull(Shadows.shadowOf(activity).getNextStartedActivity());assertEquals(AppBottomNavigation.HOME,bar.getSelectedItemId());activity.finish();
  }
  @Test public void accountTabRequestsHomeExplicitly(){
    AssetsActivity account=Robolectric.buildActivity(AssetsActivity.class).setup().get();AppBottomNavigation bar=find(account.findViewById(android.R.id.content));assertNotNull(bar);assertEquals(AppBottomNavigation.ACCOUNT,bar.getSelectedItemId());
    bar.setSelectedItemId(AppBottomNavigation.HOME);Shadows.shadowOf(Looper.getMainLooper()).idleFor(300,TimeUnit.MILLISECONDS);Intent next=Shadows.shadowOf(account).getNextStartedActivity();assertNotNull(next);assertEquals(AppBottomNavigation.HOME,next.getIntExtra("navigation_target",0));account.finish();
  }
  @Test public void accountTabRequestsReportExplicitly(){
    AssetsActivity account=Robolectric.buildActivity(AssetsActivity.class).setup().get();AppBottomNavigation bar=find(account.findViewById(android.R.id.content));
    bar.setSelectedItemId(AppBottomNavigation.REPORT);Shadows.shadowOf(Looper.getMainLooper()).idleFor(300,TimeUnit.MILLISECONDS);Intent next=Shadows.shadowOf(account).getNextStartedActivity();assertNotNull(next);assertEquals(AppBottomNavigation.REPORT,next.getIntExtra("navigation_target",0));account.finish();
  }
  @Test public void returningToExistingReportCanExplicitlyOpenHome(){
    MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();AppBottomNavigation bar=find(activity.findViewById(android.R.id.content));bar.setSelectedItemId(AppBottomNavigation.REPORT);Shadows.shadowOf(Looper.getMainLooper()).idle();
    activity.onNewIntent(new Intent(activity,MainActivity.class).putExtra("navigation_target",AppBottomNavigation.HOME));Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(AppBottomNavigation.HOME,bar.getSelectedItemId());activity.finish();
  }
  @Test public void indicatorUsesMaterialAndUnlabeledItems(){
    MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();AppBottomNavigation bar=find(activity.findViewById(android.R.id.content));assertTrue(bar.isItemActiveIndicatorEnabled());assertNotNull(bar.getItemActiveIndicatorShapeAppearance());assertEquals(3,bar.getMenu().size());assertEquals(com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_UNLABELED,bar.getLabelVisibilityMode());activity.finish();
  }

  @Test public void accountPauseCancelsPendingAndRestoresSelection(){
    org.robolectric.android.controller.ActivityController<AssetsActivity> controller=Robolectric.buildActivity(AssetsActivity.class).setup();AssetsActivity account=controller.get();AppBottomNavigation bar=find(account.findViewById(android.R.id.content));
    bar.setSelectedItemId(AppBottomNavigation.HOME);controller.pause().resume();Shadows.shadowOf(Looper.getMainLooper()).idleFor(300,TimeUnit.MILLISECONDS);
    assertNull(Shadows.shadowOf(account).getNextStartedActivity());assertEquals(AppBottomNavigation.ACCOUNT,bar.getSelectedItemId());account.finish();
  }

  private <T extends View> T findFirst(View view, Class<T> type) {
    if (type.isInstance(view)) return type.cast(view);
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        T found = findFirst(group.getChildAt(i), type);
        if (found != null) return found;
      }
    }
    return null;
  }

  private View findByDescription(View view, String description) {
    CharSequence actual = view.getContentDescription();
    if (actual != null && description.contentEquals(actual)) return view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findByDescription(group.getChildAt(i), description);
        if (found != null) return found;
      }
    }
    return null;
  }

  private View findClickableWithText(View view, String text) {
    if (view instanceof android.widget.TextView
        && text.equals(((android.widget.TextView) view).getText().toString())) {
      View cursor = view;
      while (cursor != null) {
        if (cursor.isClickable()) return cursor;
        if (cursor.getParent() instanceof View) cursor = (View) cursor.getParent();
        else break;
      }
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findClickableWithText(group.getChildAt(i), text);
        if (found != null) return found;
      }
    }
    return null;
  }

  @Test public void mainTabsSwitchInsideSingleViewPagerWithoutActivityRestart() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    try {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      View contentRoot = activity.findViewById(android.R.id.content);
      androidx.drawerlayout.widget.DrawerLayout drawer = findFirst(contentRoot, androidx.drawerlayout.widget.DrawerLayout.class);
      androidx.viewpager.widget.ViewPager pager = findFirst(contentRoot, androidx.viewpager.widget.ViewPager.class);
      AppBottomNavigation bar = find(contentRoot);
      assertNotNull(drawer);
      assertNotNull(pager);
      assertNotNull(bar);
      assertEquals(2, pager.getOffscreenPageLimit());
      assertEquals(0, pager.getCurrentItem());

      bar.setSelectedItemId(AppBottomNavigation.ACCOUNT);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS);
      assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
      assertEquals(1, pager.getCurrentItem());
      assertEquals(AppBottomNavigation.ACCOUNT, bar.getSelectedItemId());
      assertSame(drawer, findFirst(contentRoot, androidx.drawerlayout.widget.DrawerLayout.class));
      assertSame(bar, find(contentRoot));

      View chartBtn = findByDescription(pager, "资产报表");
      assertNotNull(chartBtn);
      chartBtn.performClick();
      Intent chartIntent = Shadows.shadowOf(activity).getNextStartedActivity();
      assertNotNull(chartIntent);
      assertEquals(AssetsActivity.class.getName(), chartIntent.getComponent().getClassName());
      assertEquals(AssetsActivity.SUBPAGE_CHART, chartIntent.getStringExtra(AssetsActivity.EXTRA_SUBPAGE));
      assertTrue(chartIntent.getBooleanExtra(AssetsActivity.EXTRA_SUBPAGE_ONLY, false));

      pager.setCurrentItem(2, false);
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertEquals(AppBottomNavigation.REPORT, bar.getSelectedItemId());

      bar.setSelectedItemId(AppBottomNavigation.HOME);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS);
      assertEquals(0, pager.getCurrentItem());
      assertSame(pager, findFirst(contentRoot, androidx.viewpager.widget.ViewPager.class));
    } finally {
      activity.finish();
    }
  }

  @Test public void assetsSubpageOnlyFinishesOnBackInsteadOfShowingSecondOverview() {
    Intent intent = new Intent(RuntimeEnvironment.getApplication(), AssetsActivity.class)
        .putExtra(AssetsActivity.EXTRA_SUBPAGE, AssetsActivity.SUBPAGE_CHART)
        .putExtra(AssetsActivity.EXTRA_SUBPAGE_ONLY, true);
    AssetsActivity activity = Robolectric.buildActivity(AssetsActivity.class, intent).setup().get();
    try {
      assertFalse(activity.isFinishing());
      AppBottomNavigation bar = find(activity.findViewById(android.R.id.content));
      assertNotNull(bar);
      assertFalse(bar.isShown());
      activity.onBackPressed();
      assertTrue(activity.isFinishing());
    } finally {
      if (!activity.isFinishing()) activity.finish();
    }
  }

  @Test public void settingsAndBackupReusePersistentShellAcrossNavigation() {
    SettingsActivity settings = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    try {
      View contentRoot = settings.findViewById(android.R.id.content);
      android.widget.ScrollView scrollBefore = findFirst(contentRoot, android.widget.ScrollView.class);
      assertNotNull(scrollBefore);
      findClickableWithText(contentRoot, "账本").performClick();
      assertSame(scrollBefore, findFirst(contentRoot, android.widget.ScrollView.class));
      settings.onBackPressed();
      assertSame(scrollBefore, findFirst(contentRoot, android.widget.ScrollView.class));
    } finally {
      settings.finish();
    }

    BackupExportActivity backup = Robolectric.buildActivity(BackupExportActivity.class).setup().get();
    try {
      View contentRoot = backup.findViewById(android.R.id.content);
      android.widget.ScrollView scrollBefore = findFirst(contentRoot, android.widget.ScrollView.class);
      assertNotNull(scrollBefore);
      findClickableWithText(contentRoot, "导入与导出").performClick();
      assertSame(scrollBefore, findFirst(contentRoot, android.widget.ScrollView.class));
    } finally {
      backup.finish();
    }
  }

  @Test public void reservedByAccountMatchesSingleAccountQueries() throws Exception {
    try (Ledger ledger = new Ledger(RuntimeEnvironment.getApplication())) {
      android.database.sqlite.SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      AccountBalances.prepare(db);
      db.beginTransaction();
      try {
        AccountProfiles.save(db, AccountProfiles.values("cny_credit", "credit", "", "CNY"));
        AccountProfiles.save(db, AccountProfiles.values("usd_credit", "credit", "", ""));
        AccountProfiles.save(db, AccountProfiles.values("archived_credit", "credit", "", "CNY"));

        android.content.ContentValues plan1 = new android.content.ContentValues();
        plan1.put("id", "plan_1");
        plan1.put("account_id", "cny_credit");
        plan1.put("definition", "{\"includePrincipal\":true,\"includeFee\":true}");
        plan1.put("created_at", 1L);
        db.insertOrThrow("credit_installment_plans", null, plan1);

        android.content.ContentValues p1 = new android.content.ContentValues();
        p1.put("plan_id", "plan_1");
        p1.put("period_index", 1);
        p1.put("due_at", 2L);
        p1.put("principal", "100.00");
        p1.put("fee", "5.50");
        p1.put("status", "pending");
        db.insertOrThrow("credit_installment_periods", null, p1);

        android.content.ContentValues plan2 = new android.content.ContentValues();
        plan2.put("id", "plan_2");
        plan2.put("account_id", "archived_credit");
        plan2.put("definition", "{\"includePrincipal\":true,\"includeFee\":false}");
        plan2.put("created_at", 1L);
        db.insertOrThrow("credit_installment_plans", null, plan2);

        android.content.ContentValues p2 = new android.content.ContentValues();
        p2.put("plan_id", "plan_2");
        p2.put("period_index", 1);
        p2.put("due_at", 2L);
        p2.put("principal", "200.00");
        p2.put("fee", "0.00");
        p2.put("status", "pending");
        db.insertOrThrow("credit_installment_periods", null, p2);

        android.content.ContentValues arch = new android.content.ContentValues();
        arch.put("plan_id", "plan_2");
        arch.put("archived_at", 3L);
        arch.put("restored_at", 0L);
        arch.put("reason", "test");
        arch.put("source_fingerprint", "fp");
        arch.put("snapshot", "{}");
        arch.put("original_restored", 0);
        arch.put("revision", 1);
        db.insertOrThrow("credit_installment_archives", null, arch);
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }

      java.util.Map<String, java.math.BigDecimal> batch = AccountBalances.reservedByAccount(db);
      assertEquals(0, new java.math.BigDecimal("105.50").compareTo(batch.get("cny_credit")));
      assertNull(batch.get("usd_credit"));
      assertNull(batch.get("archived_credit"));
      assertEquals(0, AccountBalances.reserved(db, "cny_credit").compareTo(batch.get("cny_credit")));
      assertEquals(0, AccountBalances.reserved(db, "archived_credit").signum());
    }
  }

}
