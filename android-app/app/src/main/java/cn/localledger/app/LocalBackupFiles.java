package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

/** Shared helpers for strictly local JSON backup export, restore, and memory import. */
final class LocalBackupFiles {
  private static final int MAX_JSON_BYTES = 20 * 1024 * 1024;

  private LocalBackupFiles() {}

  static void launchCreateBackup(Activity activity, int requestCode) {
    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("application/json")
        .putExtra(Intent.EXTRA_TITLE, "拾账备份.json");
    activity.startActivityForResult(intent, requestCode);
  }

  static void launchOpenDocument(Activity activity, int requestCode, String mimeType) {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType(mimeType);
    activity.startActivityForResult(intent, requestCode);
  }

  static JSONObject readJsonObject(Context context, Uri uri) throws IOException, JSONException {
    try (InputStream in = context.getContentResolver().openInputStream(uri);
         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      if (in == null) throw new IOException("无法打开文件");
      byte[] buf = new byte[8192];
      int n;
      int total = 0;
      while ((n = in.read(buf)) != -1) {
        total += n;
        if (total > MAX_JSON_BYTES) throw new IOException("文件超过 20 MB");
        out.write(buf, 0, n);
      }
      return new JSONObject(out.toString("UTF-8"));
    }
  }

  static int[] importLedger(Context context, Uri uri) throws IOException, JSONException {
    JSONObject root = readJsonObject(context, uri);
    try (Ledger ledger = new Ledger(context)) {
      return ledger.importData(root);
    }
  }

  static int[] importMemories(Context context, Uri uri) throws IOException, JSONException {
    JSONObject root = readJsonObject(context, uri);
    try (Ledger ledger = new Ledger(context)) {
      return ledger.importMemories(root);
    }
  }

  static void exportLedger(Context context, Uri uri) throws IOException, JSONException {
    JSONObject snapshot;
    try (Ledger ledger = new Ledger(context)) {
      snapshot = ledger.exportData();
    }
    try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) {
      if (out == null) throw new IOException("无法写入文件");
      out.write(snapshot.toString(2).getBytes(StandardCharsets.UTF_8));
    }
    BackupReminders.markSuccessful(context);
  }
}
