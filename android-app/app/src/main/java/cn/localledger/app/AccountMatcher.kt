package cn.localledger.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.util.Locale
import java.util.regex.Pattern

/** Matches recognized payment methods/sources to local CNY asset accounts and loads account choices. */
object AccountMatcher {

    class AccountOption(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val accountGroup: String,
        @JvmField val bank: String,
        @JvmField val icon: String,
        @JvmField val cardNumber: String,
        @JvmField val accountType: String,
        @JvmField val currency: String
    ) {
        fun displayLabel(): String {
            return if (accountGroup.isEmpty()) name else "$name · $accountGroup"
        }

        fun isCny(): Boolean {
            val clean = currency.trim().uppercase(Locale.US)
            return clean.isEmpty() || "CNY" == clean
        }
    }

    private val CARD_SUFFIX = Pattern.compile("(?:尾号[为是]?\\s*|\\(|（)(\\d{4})(?:\\)|）|\\b|的)")
    private val BANK_ALIASES = arrayOf(
        arrayOf("招商银行", "招行"),
        arrayOf("工商银行", "工行"),
        arrayOf("农业银行", "农行"),
        arrayOf("中国银行", "中行"),
        arrayOf("建设银行", "建行"),
        arrayOf("交通银行", "交行"),
        arrayOf("邮储银行", "邮政储蓄"),
        arrayOf("中信银行", "中信"),
        arrayOf("浦发银行", "浦发"),
        arrayOf("民生银行", "民生"),
        arrayOf("兴业银行", "兴业"),
        arrayOf("光大银行", "光大"),
        arrayOf("平安银行", "平安"),
        arrayOf("广发银行", "广发"),
        arrayOf("华夏银行", "华夏"),
        arrayOf("网商银行", "网商"),
        arrayOf("微众银行", "微众")
    )

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
        return try {
            db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { c ->
                c.moveToFirst()
            }
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    fun loadAllAccounts(db: SQLiteDatabase?): List<AccountOption> {
        val list = ArrayList<AccountOption>()
        if (db == null) return list
        val hasProfiles = tableExists(db, "account_profiles")
        val sql = if (hasProfiles) {
            "SELECT a.id,a.name,a.account_group,a.bank,a.icon,COALESCE(p.card_number,''),COALESCE(p.account_type,'normal'),COALESCE(p.currency,'') " +
                "FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id " +
                "ORDER BY a.sort_order,a.rowid"
        } else {
            "SELECT id,name,account_group,bank,icon,'','normal','' FROM asset_accounts ORDER BY sort_order,rowid"
        }
        try {
            db.rawQuery(sql, null).use { c ->
                while (c.moveToNext()) {
                    list.add(
                        AccountOption(
                            c.getString(0),
                            c.getString(1) ?: "",
                            c.getString(2) ?: "",
                            c.getString(3) ?: "",
                            c.getString(4) ?: "",
                            c.getString(5) ?: "",
                            c.getString(6) ?: "normal",
                            c.getString(7) ?: ""
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    @JvmStatic
    fun loadCnyAccounts(db: SQLiteDatabase?): List<AccountOption> {
        val out = ArrayList<AccountOption>()
        for (opt in loadAllAccounts(db)) {
            if (opt.isCny()) out.add(opt)
        }
        return out
    }

    @JvmStatic
    fun findById(accounts: List<AccountOption>?, id: String?): AccountOption? {
        if (id == null || id.isEmpty() || accounts == null) return null
        for (a in accounts) {
            if (id == a.id) return a
        }
        return null
    }

    @JvmStatic
    fun resolveAccountId(
        context: Context?,
        db: SQLiteDatabase?,
        paymentMethod: String?,
        paymentSource: String?
    ): String {
        val accounts = loadCnyAccounts(db)
        if (accounts.isEmpty()) return ""

        val method = paymentMethod?.trim() ?: ""
        val source = paymentSource?.trim() ?: ""

        if (context != null && method.isNotEmpty()) {
            val mapped = BillImportMapper.resolveAccountId(context, method)
            if (mapped != null && findById(accounts, mapped) != null) {
                return mapped
            }
        }

        if (method.isNotEmpty()) {
            // 1. Card last 4 digits match
            val m = CARD_SUFFIX.matcher(method)
            if (m.find()) {
                val digits = m.group(1)!!
                val digitMatches = ArrayList<AccountOption>()
                for (a in accounts) {
                    if ((a.cardNumber.isNotEmpty() && a.cardNumber.endsWith(digits)) || a.name.contains(digits)) {
                        digitMatches.add(a)
                    }
                }
                if (digitMatches.size == 1) return digitMatches[0].id
                if (digitMatches.size > 1) {
                    for (a in digitMatches) {
                        if (matchesBank(a, method)) return a.id
                    }
                }
            }

            // 2. Wallet / credit line keywords
            if (method.contains("花呗")) {
                val match = uniqueByName(accounts, "花呗")
                if (match.isNotEmpty()) return match
            }
            if (method.contains("余额宝")) {
                val match = uniqueByName(accounts, "余额宝")
                if (match.isNotEmpty()) return match
            }
            if (method.contains("零钱通")) {
                val match = uniqueByName(accounts, "零钱通")
                if (match.isNotEmpty()) return match
            }
            if (method.contains("零钱") || method.contains("微信支付")) {
                val match = uniqueByName(accounts, "零钱", "微信")
                if (match.isNotEmpty()) return match
            }

            // 3. Bank name match
            val bankMatches = ArrayList<AccountOption>()
            for (a in accounts) {
                if (matchesBank(a, method)) bankMatches.add(a)
            }
            if (bankMatches.size == 1) return bankMatches[0].id
            if (bankMatches.size > 1) {
                val wantsCredit = method.contains("信用卡") || method.contains("贷记卡")
                val wantsDebit = method.contains("储蓄卡") || method.contains("借记卡")
                if (wantsCredit || wantsDebit) {
                    val typed = ArrayList<AccountOption>()
                    for (a in bankMatches) {
                        if (wantsCredit && "credit" == a.accountType) typed.add(a)
                        else if (wantsDebit && "normal" == a.accountType) typed.add(a)
                    }
                    if (typed.size == 1) return typed[0].id
                }
            }
        }

        // 4. Fallback to paymentSource only when paymentMethod was empty
        if (method.isEmpty() && source.isNotEmpty()) {
            when (source) {
                "微信" -> {
                    val match = uniqueByName(accounts, "微信零钱", "零钱", "微信")
                    if (match.isNotEmpty()) return match
                }
                "支付宝" -> {
                    val match = uniqueByName(accounts, "支付宝", "余额宝")
                    if (match.isNotEmpty()) return match
                }
                "云闪付" -> {
                    val match = uniqueByName(accounts, "云闪付")
                    if (match.isNotEmpty()) return match
                }
            }
        }

        return ""
    }

    private fun uniqueByName(accounts: List<AccountOption>, vararg keywords: String): String {
        for (kw in keywords) {
            val hits = ArrayList<AccountOption>()
            for (a in accounts) {
                if (a.name.contains(kw)) hits.add(a)
            }
            if (hits.size == 1) return hits[0].id
        }
        return ""
    }

    private fun matchesBank(a: AccountOption, method: String): Boolean {
        val target = "${a.bank} ${a.name}".trim()
        if (target.isEmpty()) return false
        for (pair in BANK_ALIASES) {
            if (method.contains(pair[0]) || method.contains(pair[1])) {
                if (target.contains(pair[0]) || target.contains(pair[1])) return true
            }
        }
        return a.bank.isNotEmpty() && method.contains(a.bank)
    }
}
