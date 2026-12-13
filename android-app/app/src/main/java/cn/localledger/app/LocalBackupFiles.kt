package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

/** Shared helpers for strictly local JSON backup export, restore, and memory import. */
internal object LocalBackupFiles {
    private const val MAX_JSON_BYTES = 20 * 1024 * 1024

    @JvmStatic
    fun launchCreateBackup(activity: Activity, requestCode: Int) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "拾账备份.json")
        activity.startActivityForResult(intent, requestCode)
    }

    @JvmStatic
    fun launchOpenDocument(activity: Activity, requestCode: Int, mimeType: String) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mimeType)
        activity.startActivityForResult(intent, requestCode)
    }

    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun readJsonObject(context: Context, uri: Uri): JSONObject {
        context.contentResolver.openInputStream(uri).use { inStream ->
            ByteArrayOutputStream().use { out ->
                if (inStream == null) throw IOException("无法打开文件")
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = inStream.read(buf)
                    if (n == -1) break
                    total += n
                    if (total > MAX_JSON_BYTES) throw IOException("文件超过 20 MB")
                    out.write(buf, 0, n)
                }
                return JSONObject(out.toString("UTF-8"))
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun importLedger(context: Context, uri: Uri): IntArray {
        val root = readJsonObject(context, uri)
        val ledger = Ledger(context)
        try {
            return ledger.importData(root)
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun importMemories(context: Context, uri: Uri): IntArray {
        val root = readJsonObject(context, uri)
        val ledger = Ledger(context)
        try {
            return ledger.importMemories(root)
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun exportLedger(context: Context, uri: Uri) {
        val snapshot: JSONObject
        val ledger = Ledger(context)
        try {
            snapshot = ledger.exportData()
        } finally {
            ledger.close()
        }
        context.contentResolver.openOutputStream(uri, "wt").use { out ->
            if (out == null) throw IOException("无法写入文件")
            out.write(snapshot.toString(2).toByteArray(StandardCharsets.UTF_8))
        }
        BackupReminders.markSuccessful(context)
    }
}
