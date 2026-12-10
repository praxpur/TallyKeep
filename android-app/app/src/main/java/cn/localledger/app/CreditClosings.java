package cn.localledger.app;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.json.*;

/** Immutable account-local closing versions. No method posts money or changes balances. */
final class CreditClosings {
  private CreditClosings() {}
  private static final String TABLE="credit_statement_versions";
  private static final BigDecimal MAX=new BigDecimal("9999999999999.99");

  static void ensure(SQLiteDatabase db){
    db.execSQL("CREATE TABLE IF NOT EXISTS credit_statement_versions(account_id TEXT NOT NULL,bucket_id TEXT NOT NULL,version INTEGER NOT NULL,policy_created_at INTEGER NOT NULL,statement_date TEXT NOT NULL,issued TEXT NOT NULL,financial_hash TEXT NOT NULL,records_snapshot TEXT NOT NULL,confirmed_at INTEGER NOT NULL,reason TEXT NOT NULL,PRIMARY KEY(account_id,bucket_id,version))");
  }
  static final class Change {
    final String bucketId,oldIssued,newIssued,newHash,records,statementDate;
    final long oldVersion,policyCreatedAt;
    private final String oldHash;
    Change(String bucket,long version,String previous,String previousHash,String issued,String hash,String records,long policy,String date){bucketId=bucket;oldVersion=version;oldIssued=previous;oldHash=previousHash;newIssued=issued;newHash=hash;this.records=records;policyCreatedAt=policy;statementDate=date;}
  }
  private static final class Stored {
    final String account,bucket,date,issued,hash,records,reason;final long version,policy,confirmed;
    Stored(Cursor c){account=c.getString(c.getColumnIndexOrThrow("account_id"));bucket=c.getString(c.getColumnIndexOrThrow("bucket_id"));date=c.getString(c.getColumnIndexOrThrow("statement_date"));issued=c.getString(c.getColumnIndexOrThrow("issued"));hash=c.getString(c.getColumnIndexOrThrow("financial_hash"));records=c.getString(c.getColumnIndexOrThrow("records_snapshot"));reason=c.getString(c.getColumnIndexOrThrow("reason"));version=c.getLong(c.getColumnIndexOrThrow("version"));policy=c.getLong(c.getColumnIndexOrThrow("policy_created_at"));confirmed=c.getLong(c.getColumnIndexOrThrow("confirmed_at"));}
  }
  private static BigDecimal money(String text,boolean positive){
    if(text==null||text.length()>40)throw new IllegalArgumentException("出账金额格式无效");
    BigDecimal amount=new BigDecimal(text);
    if(amount.signum()<0||(positive&&amount.signum()==0)||amount.scale()>2||amount.compareTo(MAX)>0)throw new IllegalArgumentException("出账金额须在支持范围内，最多两位小数");
    return amount.setScale(2);
  }
  private static long integer(JSONObject row,String key)throws JSONException {String value=String.valueOf(row.get(key));if(!value.matches("[0-9]{1,18}"))throw new IllegalArgumentException("整数格式无效："+key);return Long.parseLong(value);}
  private static CreditStatementEngine.Policy rules(JSONObject policy)throws JSONException {
    return new CreditStatementEngine.Policy(policy.getInt("billing_day"),policy.getInt("same_day")==1,policy.getString("repay_mode"),policy.getInt("repay_value"),ZoneId.of(policy.getString("zone")));
  }
  private static CreditCycleDates.Cycle cycle(JSONObject policy,String date)throws Exception {
    LocalDate statement=LocalDate.parse(date);if(statement.getYear()<1900||statement.getYear()>2100||!statement.toString().equals(date))throw new IllegalArgumentException("出账日期无效");
    boolean same=policy.getInt("same_day")==1;
    CreditCycleDates.Cycle cycle=CreditCycleDates.forDate(same?statement:statement.minusDays(1),policy.getInt("billing_day"),same,policy.getString("repay_mode"),policy.getInt("repay_value"),ZoneId.of(policy.getString("zone")));
    if(!cycle.statementDate.equals(statement))throw new IllegalArgumentException("出账日期与账单日规则不一致");return cycle;
  }
  private static JSONArray canonical(JSONArray input,long anchor,long cutoff)throws Exception {
    if(input.length()>100000)throw new IllegalArgumentException("出账快照记录过多");
    TreeMap<String,JSONObject> rows=new TreeMap<>();Set<String> allIds=new HashSet<>();
    for(int i=0;i<input.length();i++){
      JSONObject row=input.getJSONObject(i);String id=row.getString("id"),kind=row.getString("kind"),reference=row.optString("reference","");long at=integer(row,"at");
      if(id.trim().isEmpty()||id.length()>200||id.startsWith("opening:")||!allIds.add(id)||at<=anchor||reference.length()>200||id.equals(reference))throw new IllegalArgumentException("出账快照事件标识或时间无效");
      CreditStatementEngine.Kind parsed=CreditStatementEngine.Kind.valueOf(kind);if(parsed!=CreditStatementEngine.Kind.CHARGE&&parsed!=CreditStatementEngine.Kind.EXPENSE_REFUND)throw new IllegalArgumentException("出账快照只保存消费与支出退款");boolean refund=parsed==CreditStatementEngine.Kind.EXPENSE_REFUND||parsed==CreditStatementEngine.Kind.INCOME_REFUND;
      if(refund==reference.isEmpty())throw new IllegalArgumentException("出账事件关联格式无效");
      String amount=money(row.getString("amount"),true).toPlainString();
      if(at>=cutoff)continue;
      rows.put(id,new JSONObject().put("id",id).put("at",at).put("kind",kind).put("amount",amount).put("reference",reference));
    }
    JSONArray out=new JSONArray();for(JSONObject row:rows.values())out.put(row);return out;
  }
  private static String quote(String value){StringBuilder out=new StringBuilder("\"");for(int i=0;i<value.length();i++){char c=value.charAt(i);if(c=='"'||c=='\\')out.append('\\').append(c);else if(c<32||c>126)out.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else out.append(c);}return out.append('"').toString();}
  /** Do not hash JSONObject.toString(): member iteration differs between JSON implementations. */
  private static String canonicalString(JSONArray rows)throws Exception {StringBuilder out=new StringBuilder("[");for(int i=0;i<rows.length();i++){if(i>0)out.append(',');JSONObject row=rows.getJSONObject(i);out.append("{\"id\":").append(quote(row.getString("id"))).append(",\"at\":").append(row.getLong("at")).append(",\"kind\":").append(quote(row.getString("kind"))).append(",\"amount\":").append(quote(row.getString("amount"))).append(",\"reference\":").append(quote(row.getString("reference"))).append('}');}return out.append(']').toString();}
  private static String hash(String canonical)throws Exception {byte[] digest=MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));StringBuilder result=new StringBuilder();for(byte value:digest)result.append(String.format(Locale.ROOT,"%02x",value&255));return result.toString();}
  private static Stored latest(SQLiteDatabase db,String account,String bucket){
    try(Cursor c=db.rawQuery("SELECT * FROM "+TABLE+" WHERE account_id=? AND bucket_id=? ORDER BY version DESC LIMIT 1",new String[]{account,bucket})){return c.moveToFirst()?new Stored(c):null;}
  }
  private static ContentValues record(String account,String bucket,long version,long policy,String date,String issued,String hash,String records,long at,String reason){
    ContentValues row=new ContentValues();row.put("account_id",account);row.put("bucket_id",bucket);row.put("version",version);row.put("policy_created_at",policy);row.put("statement_date",date);row.put("issued",issued);row.put("financial_hash",hash);row.put("records_snapshot",records);row.put("confirmed_at",at);row.put("reason",reason);return row;
  }

  /** Call only after the caller verified the full ledger and account-balance reconciliation. */
  static List<Change> inspect(SQLiteDatabase db,String account,JSONObject policy,CreditStatementEngine.Result result,JSONArray eventRecords)throws Exception {
    if(!db.inTransaction())throw new IllegalStateException("出账快照核对必须在事务中执行");ensure(db);
    if(!account.equals(policy.getString("account_id")))throw new IllegalArgumentException("账期策略账户不一致");
    long anchor=policy.getLong("anchor_at"),created=policy.getLong("created_at");
    TreeMap<String,String> issuedByBucket=new TreeMap<>(),dates=new TreeMap<>();
    for(CreditStatementEngine.Bucket bucket:result.buckets)if(bucket.closed&&bucket.grossKnown&&bucket.issued!=null){
      if(bucket.statementDate==null||!bucket.id.equals("statement:"+bucket.statementDate))throw new IllegalArgumentException("账期标识无效");
      issuedByBucket.put(bucket.id,money(bucket.issued.toPlainString(),false).toPlainString());dates.put(bucket.id,bucket.statementDate.toString());
    }
    // A removed last charge must still be compared with the old closing, now at zero.
    try(Cursor c=db.rawQuery("SELECT DISTINCT bucket_id,statement_date,policy_created_at FROM "+TABLE+" WHERE account_id=?",new String[]{account})){
      while(c.moveToNext()){if(c.getLong(2)!=created)throw new IllegalStateException("已有出账快照引用不同账期策略");String bucket=c.getString(0),date=c.getString(1);if(!bucket.equals("statement:"+date))throw new IllegalStateException("已有出账快照标识异常");if(!issuedByBucket.containsKey(bucket)){issuedByBucket.put(bucket,"0.00");dates.put(bucket,date);}}
    }
    List<Change> changes=new ArrayList<>();List<ContentValues> missing=new ArrayList<>();long now=System.currentTimeMillis();
    for(String bucket:issuedByBucket.keySet()){
      String date=dates.get(bucket);CreditCycleDates.Cycle cycle=cycle(policy,date);if(cycle.endMillis()>now)throw new IllegalStateException("未来账期不能保存为已出账");
      JSONArray rows=canonical(eventRecords,anchor,cycle.endMillis());String raw=canonicalString(rows),digest=hash(raw),issued=issuedByBucket.get(bucket);Stored old=latest(db,account,bucket);
      if(old==null)missing.add(record(account,bucket,1,created,date,issued,digest,raw,now,"首次账内出账快照"));
      else if(old.policy!=created||!old.date.equals(date))throw new IllegalStateException("出账快照引用不一致");
      else if(!old.hash.equals(digest)||money(old.issued,false).compareTo(new BigDecimal(issued))!=0)changes.add(new Change(bucket,old.version,old.issued,old.hash,issued,digest,raw,created,date));
    }
    if(changes.isEmpty())for(ContentValues row:missing)db.insertOrThrow(TABLE,null,row);
    return changes;
  }

  /** Append explicitly reviewed corrections; existing versions are never updated or deleted. */
  static void accept(SQLiteDatabase db,String account,List<Change> current,String reason)throws Exception {
    if(!db.inTransaction())throw new IllegalStateException("出账更正必须在事务中执行");ensure(db);String note=reason==null?"":reason.trim();if(note.isEmpty()||note.length()>300)throw new IllegalArgumentException("请填写 1–300 字更正原因");
    if(current==null||current.isEmpty())throw new IllegalArgumentException("没有需要确认的更正");Set<String> seen=new HashSet<>();
    JSONObject policy=CreditPolicy.read(db,account);if(policy==null)throw new IllegalStateException("账期规则缺失");
    for(Change change:current){
      if(!seen.add(change.bucketId))throw new IllegalArgumentException("重复更正账期");Stored old=latest(db,account,change.bucketId);
      if(old==null||old.version!=change.oldVersion||!old.hash.equals(change.oldHash)||!old.issued.equals(change.oldIssued)||old.policy!=change.policyCreatedAt||policy.getLong("created_at")!=change.policyCreatedAt)throw new IllegalStateException("出账快照已变化，请重新核对");
      if(old.version>=Long.MAX_VALUE-1)throw new IllegalStateException("快照版本超出范围");CreditCycleDates.Cycle cycle=cycle(policy,change.statementDate);String raw=canonicalString(canonical(new JSONArray(change.records),policy.getLong("anchor_at"),cycle.endMillis()));if(!hash(raw).equals(change.newHash))throw new IllegalArgumentException("更正快照校验失败");String issued=money(change.newIssued,false).toPlainString();if(!change.bucketId.equals("statement:"+change.statementDate)||cycle.endMillis()>System.currentTimeMillis()||!issued.equals(replayIssued(opening(db,account),policy,change.bucketId,change.statementDate,new JSONArray(raw))))throw new IllegalArgumentException("更正金额与消费快照不一致");
      db.insertOrThrow(TABLE,null,record(account,change.bucketId,old.version+1,change.policyCreatedAt,change.statementDate,issued,change.newHash,raw,Math.max(System.currentTimeMillis(),old.confirmed),note));
    }
  }

  static void writeBackup(SQLiteDatabase db,JSONObject root)throws JSONException {ensure(db);JSONArray rows=new JSONArray();try(Cursor c=db.rawQuery("SELECT * FROM "+TABLE+" ORDER BY account_id,bucket_id,version",null)){while(c.moveToNext()){JSONObject row=new JSONObject();for(int i=0;i<c.getColumnCount();i++)if(c.getType(i)==Cursor.FIELD_TYPE_INTEGER)row.put(c.getColumnName(i),c.getLong(i));else row.put(c.getColumnName(i),c.getString(i));rows.put(row);}}root.put(TABLE,rows);}

  private static CreditStatementEngine.Opening opening(SQLiteDatabase db,String account)throws Exception {
    try(Cursor c=db.rawQuery("SELECT anchor_at,billed_unpaid,unbilled,overpayment FROM credit_opening_anchors WHERE account_id=?",new String[]{account})){if(!c.moveToFirst())throw new IllegalArgumentException("出账快照的信用期初不存在");return new CreditStatementEngine.Opening(Instant.ofEpochMilli(c.getLong(0)),money(c.getString(1),false),money(c.getString(2),false),money(c.getString(3),false));}
  }
  private static String replayIssued(CreditStatementEngine.Opening opening,JSONObject policy,String bucket,String date,JSONArray rows)throws Exception {
    List<CreditStatementEngine.Event> events=new ArrayList<>();for(int i=0;i<rows.length();i++){JSONObject row=rows.getJSONObject(i);events.add(new CreditStatementEngine.Event(row.getString("id"),Instant.ofEpochMilli(row.getLong("at")),CreditStatementEngine.Kind.valueOf(row.getString("kind")),money(row.getString("amount"),true),row.getString("reference")));}
    CreditStatementEngine.Result result=CreditStatementEngine.evaluate(opening,rules(policy),events,Instant.ofEpochMilli(cycle(policy,date).endMillis()));
    for(CreditStatementEngine.Bucket found:result.buckets)if(found.id.equals(bucket)){if(!found.closed||!found.grossKnown||found.issued==null)throw new IllegalArgumentException("该账期原始出账额尚未确认，不能导入已确认快照");return money(found.issued.toPlainString(),false).toPlainString();}return "0.00";
  }
  private static boolean equal(Cursor cursor,ContentValues row){for(String key:row.keySet())if(!Objects.equals(cursor.getString(cursor.getColumnIndexOrThrow(key)),row.getAsString(key)))return false;return true;}
  static void readBackup(SQLiteDatabase db,JSONObject root,Set<String> newAccounts)throws JSONException {
    if(!db.inTransaction())throw new IllegalStateException("出账快照导入必须在事务中执行");if(!root.has(TABLE))return;if(!(root.opt(TABLE) instanceof JSONArray))throw new JSONException("出账快照备份格式无效");
    try{JSONArray input=root.getJSONArray(TABLE);List<JSONObject> sorted=new ArrayList<>();Set<String> seen=new HashSet<>();for(int i=0;i<input.length();i++)sorted.add(input.getJSONObject(i));sorted.sort(Comparator.comparing((JSONObject x)->x.optString("account_id")).thenComparing(x->x.optString("bucket_id")).thenComparingLong(x->x.optLong("version",-1)));
      for(JSONObject item:sorted){String account=item.getString("account_id"),bucket=item.getString("bucket_id"),date=item.getString("statement_date"),reason=item.getString("reason").trim();long version=integer(item,"version"),created=integer(item,"policy_created_at"),confirmed=integer(item,"confirmed_at");if(account.trim().isEmpty()||!bucket.equals("statement:"+date)||version<1||version>=Long.MAX_VALUE-1||confirmed<=0||confirmed>System.currentTimeMillis()+60000||reason.isEmpty()||reason.length()>300||!seen.add(account+"\u0000"+bucket+"\u0000"+version))throw new IllegalArgumentException("出账快照标识、版本、时间或原因无效");
        JSONObject policy=CreditPolicy.read(db,account);if(policy==null||created!=policy.getLong("created_at")||confirmed<created)throw new IllegalArgumentException("出账快照引用的规则无效");CreditStatementEngine.Opening opening=opening(db,account);if(opening.anchor.toEpochMilli()!=policy.getLong("anchor_at"))throw new IllegalArgumentException("出账快照的期初与策略不一致");
        CreditCycleDates.Cycle period=cycle(policy,date);if(period.endMillis()>confirmed||!period.statementDate.isAfter(rules(policy).cycle(opening.anchor).statementDate))throw new IllegalArgumentException("出账快照不能属于未来或期初未确认账期");
        JSONArray events=new JSONArray(item.getString("records_snapshot"));String raw=canonicalString(canonical(events,policy.getLong("anchor_at"),period.endMillis()));if(new JSONArray(raw).length()!=events.length())throw new IllegalArgumentException("快照包含账期截止后的事件");String digest=hash(raw),issued=money(item.getString("issued"),false).toPlainString();if(!digest.equals(item.getString("financial_hash"))||!issued.equals(replayIssued(opening,policy,bucket,date,new JSONArray(raw))))throw new IllegalArgumentException("出账快照金额或哈希校验失败");ContentValues row=record(account,bucket,version,created,date,issued,digest,raw,confirmed,reason);
        try(Cursor existing=db.rawQuery("SELECT * FROM "+TABLE+" WHERE account_id=? AND bucket_id=? AND version=?",new String[]{account,bucket,Long.toString(version)})){if(existing.moveToFirst()){if(!equal(existing,row))throw new IllegalArgumentException("已有不同的同版本出账快照，不能覆盖");continue;}}
        if(newAccounts==null||!newAccounts.contains(account))throw new IllegalArgumentException("新增出账快照不能自动合并到已有账户");Stored prior=latest(db,account,bucket);if((prior==null&&version!=1)||(prior!=null&&(version!=prior.version+1||confirmed<prior.confirmed||created!=prior.policy)))throw new IllegalArgumentException("出账快照版本链缺失或顺序无效");db.insertOrThrow(TABLE,null,row);
      }
    }catch(JSONException e){throw e;}catch(Exception e){throw new JSONException("出账快照导入失败："+e.getMessage());}
  }
  static List<String> history(SQLiteDatabase db,String account){ensure(db);List<String> rows=new ArrayList<>();try(Cursor c=db.rawQuery("SELECT statement_date,version,issued,confirmed_at,reason FROM "+TABLE+" WHERE account_id=? ORDER BY statement_date DESC,version DESC LIMIT 100",new String[]{account})){while(c.moveToNext())rows.add(c.getString(0)+" · 版本 "+c.getLong(1)+" · 出账 ¥"+c.getString(2)+"\n"+new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(new Date(c.getLong(3)))+" · "+c.getString(4));}return rows;}
}
