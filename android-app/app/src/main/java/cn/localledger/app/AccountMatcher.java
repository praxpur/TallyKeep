package cn.localledger.app;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Matches recognized payment methods/sources to local CNY asset accounts and loads account choices. */
final class AccountMatcher {
  static final class AccountOption {
    final String id;
    final String name;
    final String accountGroup;
    final String bank;
    final String icon;
    final String cardNumber;
    final String accountType;
    final String currency;

    AccountOption(
        String id,
        String name,
        String accountGroup,
        String bank,
        String icon,
        String cardNumber,
        String accountType,
        String currency) {
      this.id = id;
      this.name = name;
      this.accountGroup = accountGroup;
      this.bank = bank;
      this.icon = icon;
      this.cardNumber = cardNumber;
      this.accountType = accountType;
      this.currency = currency;
    }

    String displayLabel() {
      return accountGroup.isEmpty() ? name : (name + " · " + accountGroup);
    }

    boolean isCny() {
      String clean = currency == null ? "" : currency.trim().toUpperCase(Locale.US);
      return clean.isEmpty() || "CNY".equals(clean);
    }
  }

  private static final Pattern CARD_SUFFIX =
      Pattern.compile("(?:尾号[为是]?\\s*|\\(|（)(\\d{4})(?:\\)|）|\\b|的)");
  private static final String[][] BANK_ALIASES = {
      {"招商银行", "招行"},
      {"工商银行", "工行"},
      {"农业银行", "农行"},
      {"中国银行", "中行"},
      {"建设银行", "建行"},
      {"交通银行", "交行"},
      {"邮储银行", "邮政储蓄"},
      {"中信银行", "中信"},
      {"浦发银行", "浦发"},
      {"民生银行", "民生"},
      {"兴业银行", "兴业"},
      {"光大银行", "光大"},
      {"平安银行", "平安"},
      {"广发银行", "广发"},
      {"华夏银行", "华夏"},
      {"网商银行", "网商"},
      {"微众银行", "微众"}
  };

  private AccountMatcher() {}

  private static boolean tableExists(SQLiteDatabase db, String name) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[] {name})) {
      return c.moveToFirst();
    } catch (Exception ignored) {
      return false;
    }
  }

  static List<AccountOption> loadAllAccounts(SQLiteDatabase db) {
    ArrayList<AccountOption> list = new ArrayList<>();
    if (db == null) return list;
    boolean hasProfiles = tableExists(db, "account_profiles");
    String sql =
        hasProfiles
            ? "SELECT a.id,a.name,a.account_group,a.bank,a.icon,COALESCE(p.card_number,''),COALESCE(p.account_type,'normal'),COALESCE(p.currency,'') "
                + "FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id "
                + "ORDER BY a.sort_order,a.rowid"
            : "SELECT id,name,account_group,bank,icon,'','normal','' FROM asset_accounts ORDER BY sort_order,rowid";
    try (Cursor c = db.rawQuery(sql, null)) {
      while (c.moveToNext()) {
        list.add(
            new AccountOption(
                c.getString(0),
                c.getString(1) == null ? "" : c.getString(1),
                c.getString(2) == null ? "" : c.getString(2),
                c.getString(3) == null ? "" : c.getString(3),
                c.getString(4) == null ? "" : c.getString(4),
                c.getString(5) == null ? "" : c.getString(5),
                c.getString(6) == null ? "normal" : c.getString(6),
                c.getString(7) == null ? "" : c.getString(7)));
      }
    } catch (Exception ignored) {
    }
    return list;
  }

  static List<AccountOption> loadCnyAccounts(SQLiteDatabase db) {
    ArrayList<AccountOption> out = new ArrayList<>();
    for (AccountOption opt : loadAllAccounts(db)) {
      if (opt.isCny()) out.add(opt);
    }
    return out;
  }

  static AccountOption findById(List<AccountOption> accounts, String id) {
    if (id == null || id.isEmpty() || accounts == null) return null;
    for (AccountOption a : accounts) {
      if (id.equals(a.id)) return a;
    }
    return null;
  }

  static String resolveAccountId(
      Context context, SQLiteDatabase db, String paymentMethod, String paymentSource) {
    List<AccountOption> accounts = loadCnyAccounts(db);
    if (accounts.isEmpty()) return "";

    String method = paymentMethod == null ? "" : paymentMethod.trim();
    String source = paymentSource == null ? "" : paymentSource.trim();

    if (context != null && !method.isEmpty()) {
      String mapped = BillImportMapper.resolveAccountId(context, method);
      if (mapped != null && findById(accounts, mapped) != null) {
        return mapped;
      }
    }

    if (!method.isEmpty()) {
      // 1. Card last 4 digits match
      Matcher m = CARD_SUFFIX.matcher(method);
      if (m.find()) {
        String digits = m.group(1);
        ArrayList<AccountOption> digitMatches = new ArrayList<>();
        for (AccountOption a : accounts) {
          if ((!a.cardNumber.isEmpty() && a.cardNumber.endsWith(digits))
              || a.name.contains(digits)) {
            digitMatches.add(a);
          }
        }
        if (digitMatches.size() == 1) return digitMatches.get(0).id;
        if (digitMatches.size() > 1) {
          for (AccountOption a : digitMatches) {
            if (matchesBank(a, method)) return a.id;
          }
        }
      }

      // 2. Wallet / credit line keywords
      if (method.contains("花呗")) {
        String match = uniqueByName(accounts, "花呗");
        if (!match.isEmpty()) return match;
      }
      if (method.contains("余额宝")) {
        String match = uniqueByName(accounts, "余额宝");
        if (!match.isEmpty()) return match;
      }
      if (method.contains("零钱通")) {
        String match = uniqueByName(accounts, "零钱通");
        if (!match.isEmpty()) return match;
      }
      if (method.contains("零钱") || method.contains("微信支付")) {
        String match = uniqueByName(accounts, "零钱", "微信");
        if (!match.isEmpty()) return match;
      }

      // 3. Bank name match
      ArrayList<AccountOption> bankMatches = new ArrayList<>();
      for (AccountOption a : accounts) {
        if (matchesBank(a, method)) bankMatches.add(a);
      }
      if (bankMatches.size() == 1) return bankMatches.get(0).id;
      if (bankMatches.size() > 1) {
        boolean wantsCredit = method.contains("信用卡") || method.contains("贷记卡");
        boolean wantsDebit = method.contains("储蓄卡") || method.contains("借记卡");
        if (wantsCredit || wantsDebit) {
          ArrayList<AccountOption> typed = new ArrayList<>();
          for (AccountOption a : bankMatches) {
            if (wantsCredit && "credit".equals(a.accountType)) typed.add(a);
            else if (wantsDebit && "normal".equals(a.accountType)) typed.add(a);
          }
          if (typed.size() == 1) return typed.get(0).id;
        }
      }
    }

    // 4. Fallback to paymentSource only when paymentMethod was empty
    if (method.isEmpty() && !source.isEmpty()) {
      if ("微信".equals(source)) {
        String match = uniqueByName(accounts, "微信零钱", "零钱", "微信");
        if (!match.isEmpty()) return match;
      } else if ("支付宝".equals(source)) {
        String match = uniqueByName(accounts, "支付宝", "余额宝");
        if (!match.isEmpty()) return match;
      } else if ("云闪付".equals(source)) {
        String match = uniqueByName(accounts, "云闪付");
        if (!match.isEmpty()) return match;
      }
    }

    return "";
  }

  private static String uniqueByName(List<AccountOption> accounts, String... keywords) {
    for (String kw : keywords) {
      ArrayList<AccountOption> hits = new ArrayList<>();
      for (AccountOption a : accounts) {
        if (a.name.contains(kw)) hits.add(a);
      }
      if (hits.size() == 1) return hits.get(0).id;
    }
    return "";
  }

  private static boolean matchesBank(AccountOption a, String method) {
    String target = (a.bank + " " + a.name).trim();
    if (target.isEmpty()) return false;
    for (String[] pair : BANK_ALIASES) {
      if (method.contains(pair[0]) || method.contains(pair[1])) {
        if (target.contains(pair[0]) || target.contains(pair[1])) return true;
      }
    }
    return !a.bank.isEmpty() && method.contains(a.bank);
  }
}
