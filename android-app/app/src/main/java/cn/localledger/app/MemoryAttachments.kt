package cn.localledger.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile

object MemoryAttachments {

    @JvmStatic
    fun importZip(a: Activity?, source: Uri, done: Runnable?) {
        if (a == null || a.isFinishing || a.isDestroyed) return
        Thread {
            var temp: File? = null
            val filesDir = a.filesDir
            val target = File(filesDir, "memory-attachments.zip")
            try {
                if (!filesDir.exists() && !filesDir.mkdirs()) throw IOException("无法创建存储目录")
                temp = File.createTempFile("memory-attachments-", ".new", filesDir)
                a.contentResolver.openInputStream(source).use { input ->
                    if (input == null) throw IOException("无法打开文件")
                    FileOutputStream(temp).use { out ->
                        val b = ByteArray(32768)
                        var total = 0L
                        var n: Int
                        while (input.read(b).also { n = it } != -1) {
                            total += n
                            if (total > 256L * 1024 * 1024) throw IOException("附件包超过 256 MB")
                            out.write(b, 0, n)
                        }
                    }
                }
                ZipFile(temp).use { zip ->
                    if (!zip.entries().hasMoreElements()) throw IOException("附件包为空")
                }
                if (target.exists()) throw IOException("已有附件包，请先导出并保留原包")
                if (!temp.renameTo(target)) throw IOException("保存失败")
                temp = null
                a.runOnUiThread {
                    if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                    Toast.makeText(a, "附件包已导入", Toast.LENGTH_LONG).show()
                    done?.run()
                }
            } catch (e: Exception) {
                temp?.delete()
                a.runOnUiThread {
                    if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                    Toast.makeText(a, "附件导入失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    @JvmStatic
    fun zipPath(value: String?): String? {
        if (value == null) return null
        val v = Uri.decode(value).replace('\\', '/')
        if (v.contains("..")) return null
        for (p in arrayOf("DataCenter/", "Attachment/", "MemoryCache/")) {
            val i = v.indexOf("/$p")
            if (i >= 0) return v.substring(i + 1)
            if (v.startsWith(p)) return v
        }
        return null
    }

    @JvmStatic
    fun open(a: Activity?, value: String?) {
        if (a == null || a.isFinishing || a.isDestroyed) return
        val path = zipPath(value)
        if (path == null) {
            Toast.makeText(a, "无法定位附件", Toast.LENGTH_SHORT).show()
            return
        }
        val zip = File(a.filesDir, "memory-attachments.zip")
        if (!zip.exists()) {
            Toast.makeText(a, "请先在数据管理中导入原始附件包", Toast.LENGTH_LONG).show()
            return
        }
        try {
            ZipFile(zip).use { z ->
                val e = z.getEntry(path)
                if (e == null || e.isDirectory) throw IOException("附件包中未找到此文件")
                if (e.size > 40L * 1024 * 1024) throw IOException("文件过大")
                var ext = MimeTypeMap.getFileExtensionFromUrl(path)
                if (ext == null || !ext.matches(Regex("[A-Za-z0-9]{1,8}"))) ext = "bin"
                val dir = File(a.cacheDir, "attachment_preview")
                if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建预览目录")
                val out = File.createTempFile("memory-", ".$ext", dir)
                z.getInputStream(e).use { input ->
                    FileOutputStream(out).use { o ->
                        val b = ByteArray(32768)
                        var total = 0L
                        var n: Int
                        while (input.read(b).also { n = it } != -1) {
                            total += n
                            if (total > 40L * 1024 * 1024) throw IOException("文件过大")
                            o.write(b, 0, n)
                        }
                    }
                }
                val u = FileProvider.getUriForFile(a, "${a.packageName}.files", out)
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase(Locale.ROOT))
                val i = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(u, mime ?: "application/octet-stream")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                a.startActivity(Intent.createChooser(i, "打开附件"))
            }
        } catch (e: Exception) {
            Toast.makeText(a, "打开失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
