package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NavigationAndBackupUiTest {

  private static View findByDescription(View root, String description) {
    if (description.equals(root.getContentDescription() == null ? "" : root.getContentDescription().toString())) {
      return root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findByDescription(group.getChildAt(i), description);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static View findClickableWithText(View root, String text) {
    if (root instanceof ViewGroup && root.hasOnClickListeners()) {
      List<String> texts = new ArrayList<>();
      collectTexts(root, texts);
      if (texts.contains(text)) return root;
    } else if (root instanceof TextView && root.hasOnClickListeners()) {
      if (text.equals(((TextView) root).getText().toString())) return root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findClickableWithText(group.getChildAt(i), text);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static void collectTexts(View root, List<String> out) {
    if (root instanceof TextView) {
      out.add(((TextView) root).getText().toString());
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        collectTexts(group.getChildAt(i), out);
      }
    }
  }

  private static List<String> allTexts(Activity activity) {
    List<String> out = new ArrayList<>();
    collectTexts(activity.findViewById(android.R.id.content), out);
    return out;
  }

  @Test
  public void homeToolbarNoLongerDuplicatesTheBackupEntry() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      // 备份入口只保留侧边栏与设置页两处，首页工具条不再重复展示。
      assertNull("Home toolbar should not duplicate the backup entry",
          findByDescription(root, "备份与导出"));
      assertNull("Home toolbar should no longer label backup button with cloud/settings",
          findByDescription(root, "数据备份"));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void mainDrawerRoutesAutoBackupImportExportAndSettings() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);

      findByDescription(root, "自动记账").performClick();
      Intent autoIntent = Shadows.shadowOf(activity).getNextStartedActivity();
      assertEquals(SettingsActivity.class.getName(), autoIntent.getComponent().getClassName());
      assertEquals(SettingsActivity.PAGE_AUTO, autoIntent.getIntExtra(SettingsActivity.EXTRA_PAGE_MODE, -1));

      findByDescription(root, "备份与导入导出").performClick();
      Intent backupIntent = Shadows.shadowOf(activity).getNextStartedActivity();
      assertEquals(BackupExportActivity.class.getName(), backupIntent.getComponent().getClassName());
      assertEquals(BackupExportActivity.TAB_BACKUP, backupIntent.getIntExtra(BackupExportActivity.EXTRA_TAB, -1));

      findByDescription(root, "设置").performClick();
      Intent settingsIntent = Shadows.shadowOf(activity).getNextStartedActivity();
      assertEquals(SettingsActivity.class.getName(), settingsIntent.getComponent().getClassName());
      assertEquals(SettingsActivity.PAGE_HOME, settingsIntent.getIntExtra(SettingsActivity.EXTRA_PAGE_MODE, -1));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void assetsDrawerRoutesBackupImportExportAndAuto() {
    AssetsActivity activity = Robolectric.buildActivity(AssetsActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);

      findClickableWithText(root, "备份与导入导出").performClick();
      Intent backupIntent = Shadows.shadowOf(activity).getNextStartedActivity();
      assertEquals(BackupExportActivity.class.getName(), backupIntent.getComponent().getClassName());
      assertEquals(BackupExportActivity.TAB_BACKUP, backupIntent.getIntExtra(BackupExportActivity.EXTRA_TAB, -1));

      findClickableWithText(root, "自动记账").performClick();
      Intent autoIntent = Shadows.shadowOf(activity).getNextStartedActivity();
      assertEquals(SettingsActivity.class.getName(), autoIntent.getComponent().getClassName());
      assertEquals(SettingsActivity.PAGE_AUTO, autoIntent.getIntExtra(SettingsActivity.EXTRA_PAGE_MODE, -1));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void settingsHomeMatchesEightItemsNavigateSubpagesWithoutWebSync() {
    SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    try {
      List<String> homeTexts = allTexts(activity);
      for (String expected : Arrays.asList("账本", "主题与显示", "记账选项", "报表", "通知", "应用锁", "扩展功能", "关于")) {
        assertTrue("Missing settings home item: " + expected, homeTexts.contains(expected));
      }
      for (String text : homeTexts) {
        assertFalse("Should not contain WebDAV: " + text, text.toLowerCase().contains("webdav"));
      }

      View root = activity.findViewById(android.R.id.content);
      findClickableWithText(root, "账本").performClick();
      assertTrue(allTexts(activity).contains("当前账本：日常账本"));
      assertTrue(allTexts(activity).contains("新建账单分类"));

      activity.onBackPressed();
      assertTrue(allTexts(activity).contains("主题与显示"));

      findClickableWithText(activity.findViewById(android.R.id.content), "通知").performClick();
      List<String> notifyTexts = allTexts(activity);
      assertTrue(notifyTexts.contains("备份提醒"));
      assertTrue(notifyTexts.contains("账户余额与信用还款提醒"));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void backupExportActivityTabsAndLocalOnlyContentWorkCleanly() {
    BackupExportActivity backupTab = Robolectric.buildActivity(
        BackupExportActivity.class,
        new Intent(RuntimeEnvironment.getApplication(), BackupExportActivity.class)
            .putExtra(BackupExportActivity.EXTRA_TAB, BackupExportActivity.TAB_BACKUP))
        .setup().get();
    try {
      List<String> texts = allTexts(backupTab);
      assertTrue(texts.contains("导出本地备份"));
      assertTrue(texts.contains("从本地备份恢复"));
      assertTrue(texts.contains("备份提醒"));
      assertFalse("Recycle bin moved to the sidebar: " + texts, texts.contains("账单回收站"));
      assertFalse("Recycle bin moved to the sidebar: " + texts, texts.contains("账户回收站"));
      for (String text : texts) {
        assertFalse("WebDAV must be removed: " + text, text.toLowerCase().contains("webdav"));
      }

      View importExportTabBtn = findClickableWithText(backupTab.findViewById(android.R.id.content), "导入与导出");
      assertNotNull(importExportTabBtn);
      importExportTabBtn.performClick();

      List<String> switchedTexts = allTexts(backupTab);
      assertTrue(switchedTexts.contains("导入账单 JSON"));
      assertTrue(switchedTexts.contains("导出账单备份 JSON"));
      assertTrue(switchedTexts.contains("导入历史记忆文字"));
      assertTrue(switchedTexts.contains("导入原始附件压缩包"));
    } finally {
      backupTab.finish();
    }
  }

  @Test
  public void manifestDropsInternetPermissionAndWebDavClassIsRemoved() throws Exception {
    PackageManager pm = RuntimeEnvironment.getApplication().getPackageManager();
    PackageInfo info = pm.getPackageInfo(
        RuntimeEnvironment.getApplication().getPackageName(),
        PackageManager.GET_PERMISSIONS);
    List<String> permissions = info.requestedPermissions == null
        ? new ArrayList<>()
        : Arrays.asList(info.requestedPermissions);
    assertFalse("App should be strictly local and not declare INTERNET",
        permissions.contains(android.Manifest.permission.INTERNET));

    try {
      Class.forName("cn.localledger.app.WebDavBackup");
      fail("WebDavBackup class should have been removed");
    } catch (ClassNotFoundException expected) {
      // Expected after web sync removal.
    }
  }

  @Test
  public void localBackupFilesExportsAndReadsJsonSnapshot() throws Exception {
    File temp = File.createTempFile("shizhang-backup-", ".json", RuntimeEnvironment.getApplication().getCacheDir());
    try (Ledger ledger = new Ledger(RuntimeEnvironment.getApplication())) {
      JSONObject bill = new JSONObject()
          .put("billId", "local-backup-test-bill")
          .put("transactionTime", 1700000000000L)
          .put("amount", new BigDecimal("18.50"))
          .put("transactionType", "expenses")
          .put("category", "meals")
          .put("merchant_name", "测试餐馆")
          .put("isDuplicate", false);
      ledger.insertManualBill(bill);
    }

    Uri uri = Uri.fromFile(temp);
    LocalBackupFiles.exportLedger(RuntimeEnvironment.getApplication(), uri);
    assertTrue(temp.length() > 0);
    assertNotEquals("尚无成功备份记录", BackupReminders.lastBackupText(RuntimeEnvironment.getApplication()));

    JSONObject loaded = LocalBackupFiles.readJsonObject(RuntimeEnvironment.getApplication(), uri);
    assertEquals(1, loaded.getJSONArray("bills").length());
    assertEquals("local-backup-test-bill", loaded.getJSONArray("bills").getJSONObject(0).getString("billId"));
  }
}
