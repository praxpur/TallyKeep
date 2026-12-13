package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.view.Gravity
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** User-selected account expiry dates; display reminders do not imply OS notifications. */
internal object AccountExpiry {
    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS account_expiry(account_id TEXT PRIMARY KEY,enabled INTEGER NOT NULL DEFAULT 0,due_date TEXT NOT NULL DEFAULT '')"
        )
    }

    @JvmStatic
    fun values(id: String?, enabled: Boolean, date: String?): ContentValues {
        require(!id.isNullOrBlank()) { "账户标识无效" }
        val value = date?.trim() ?: ""
        require(!(enabled && value.isEmpty())) { "请选择到期日" }
        if (value.isNotEmpty()) {
            try {
                val parsed = LocalDate.parse(value)
                require(parsed.year in 1900..2100) { "到期年份须为 1900–2100" }
            } catch (_: DateTimeParseException) {
                throw IllegalArgumentException("到期日格式无效")
            }
        }
        return ContentValues().apply {
            put("account_id", id)
            put("enabled", if (enabled) 1 else 0)
            put("due_date", value)
        }
    }

    @JvmStatic
    fun descriptions(db: SQLiteDatabase): Map<String, String> {
        ensure(db)
        val out = LinkedHashMap<String, String>()
        val today = LocalDate.now()
        db.rawQuery("SELECT account_id,due_date FROM account_expiry WHERE enabled=1", null).use { c ->
            while (c.moveToNext()) {
                try {
                    val due = LocalDate.parse(c.getString(1))
                    val days = ChronoUnit.DAYS.between(today, due)
                    val text = when {
                        days < 0 -> "已过期"
                        days == 0L -> "今天到期"
                        else -> "剩余 $days 天"
                    }
                    out[c.getString(0)] = "$due 到期 · $text"
                } catch (_: Exception) {
                }
            }
        }
        return out
    }

    @JvmStatic
    fun configure(a: Activity, id: String, changed: Runnable) {
        var active = false
        var saved = ""
        val readLedger = Ledger(a)
        try {
            val db = readLedger.writableDatabase
            ensure(db)
            db.rawQuery("SELECT enabled,due_date FROM account_expiry WHERE account_id=?", arrayOf(id)).use { c ->
                if (c.moveToFirst()) {
                    active = c.getInt(0) != 0
                    saved = c.getString(1)
                }
            }
        } finally {
            readLedger.close()
        }

        val initial: LocalDate = try {
            if (saved.isEmpty()) LocalDate.now() else LocalDate.parse(saved)
        } catch (_: Exception) {
            LocalDate.now()
        }
        var selected = initial
        val pad = (20 * a.resources.displayMetrics.density).roundToInt()
        val form = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
        }
        val enabled = CheckBox(a).apply {
            text = "显示到期提醒"
            isChecked = active
        }
        form.addView(enabled)

        val date = TextView(a).apply {
            textSize = 16f
            setPadding(0, pad, 0, pad)
            text = "$selected  ›"
            setOnClickListener {
                DatePickerDialog(
                    a,
                    { _, y, m, d ->
                        selected = LocalDate.of(y, m + 1, d)
                        text = "$selected  ›"
                    },
                    selected.year,
                    selected.monthValue - 1,
                    selected.dayOfMonth
                ).show()
            }
        }
        form.addView(date)

        val adjustments = LinearLayout(a)
        val captions = arrayOf("减1年", "加1年", "减1个月", "加1个月")
        for (i in captions.indices) {
            val button = TextView(a).apply {
                text = captions[i]
                gravity = Gravity.CENTER
                setPadding(0, pad / 2, 0, pad / 2)
                setOnClickListener {
                    try {
                        val next = when (i) {
                            0 -> selected.minusYears(1)
                            1 -> selected.plusYears(1)
                            2 -> selected.minusMonths(1)
                            else -> selected.plusMonths(1)
                        }
                        if (next.year !in 1900..2100) throw IllegalArgumentException()
                        selected = next
                        date.text = "$next  ›"
                    } catch (_: Exception) {
                        Toast.makeText(a, "日期超出范围", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            adjustments.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        form.addView(adjustments)

        form.addView(TextView(a).apply {
            text = "在账户页显示剩余天数；此设置不会发送系统通知。"
        })

        MaterialAlertDialogBuilder(a)
            .setTitle("到期提醒")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                try {
                    val writeLedger = Ledger(a)
                    try {
                        val db = writeLedger.writableDatabase
                        ensure(db)
                        db.beginTransaction()
                        try {
                            db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(id)).use { c ->
                                if (!c.moveToFirst()) throw IllegalStateException("账户不存在")
                            }
                            val v = values(id, enabled.isChecked, selected.toString())
                            if (db.insertWithOnConflict("account_expiry", null, v, SQLiteDatabase.CONFLICT_REPLACE) == -1L) {
                                throw IllegalStateException("保存失败")
                            }
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        writeLedger.close()
                    }
                } catch (e: Exception) {
                    Toast.makeText(a, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                try {
                    changed.run()
                } catch (_: Exception) {
                    Toast.makeText(a, "已保存，页面刷新失败", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }
}
