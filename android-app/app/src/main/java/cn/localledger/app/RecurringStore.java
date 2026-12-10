package cn.localledger.app;

import android.content.ContentValues;import android.content.Context;import android.database.Cursor;import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;import java.nio.charset.StandardCharsets;import java.text.SimpleDateFormat;import java.time.ZoneId;import java.util.*;import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Definitions and immutable occurrences; account posting is atomic with each occurrence. */
final class RecurringStore {
 private RecurringStore(){}
 static void ensure(SQLiteDatabase db){
  db.execSQL("CREATE TABLE IF NOT EXISTS recurring_tasks(id TEXT PRIMARY KEY,name TEXT NOT NULL,amount TEXT NOT NULL,direction TEXT NOT NULL,category TEXT NOT NULL,account_id TEXT NOT NULL,remarks TEXT NOT NULL,unit TEXT NOT NULL,interval_value INTEGER NOT NULL,anchor INTEGER NOT NULL,zone TEXT NOT NULL,max_count INTEGER NOT NULL,end_at INTEGER NOT NULL,next_index INTEGER NOT NULL DEFAULT 0,paused INTEGER NOT NULL DEFAULT 0,automatic INTEGER NOT NULL DEFAULT 0,ended INTEGER NOT NULL DEFAULT 0,revision INTEGER NOT NULL DEFAULT 0,last_error TEXT NOT NULL DEFAULT '',book_id TEXT NOT NULL DEFAULT '')");
  db.execSQL("CREATE TABLE IF NOT EXISTS recurring_occurrences(task_id TEXT NOT NULL,period_index INTEGER NOT NULL,bill_id TEXT NOT NULL UNIQUE,due_at INTEGER NOT NULL,executed_at INTEGER NOT NULL,PRIMARY KEY(task_id,period_index))");
  boolean hasBookId=false;
  try(Cursor c=db.rawQuery("PRAGMA table_info(recurring_tasks)",null)){while(c.moveToNext()){if("book_id".equals(c.getString(1))){hasBookId=true;break;}}}
  if(!hasBookId&&!db.isReadOnly()){db.execSQL("ALTER TABLE recurring_tasks ADD COLUMN book_id TEXT NOT NULL DEFAULT ''");}
 }
 static final class Task {
  final String id,name,amount,direction,category,account,remarks,unit,zone,lastError,bookId;final int interval,maxCount;final long anchor,endAt,nextIndex,revision;final boolean paused,automatic,ended;
  Task(Cursor c){id=c.getString(c.getColumnIndexOrThrow("id"));name=c.getString(c.getColumnIndexOrThrow("name"));amount=c.getString(c.getColumnIndexOrThrow("amount"));direction=c.getString(c.getColumnIndexOrThrow("direction"));category=c.getString(c.getColumnIndexOrThrow("category"));account=c.getString(c.getColumnIndexOrThrow("account_id"));remarks=c.getString(c.getColumnIndexOrThrow("remarks"));unit=c.getString(c.getColumnIndexOrThrow("unit"));zone=c.getString(c.getColumnIndexOrThrow("zone"));interval=c.getInt(c.getColumnIndexOrThrow("interval_value"));maxCount=c.getInt(c.getColumnIndexOrThrow("max_count"));anchor=c.getLong(c.getColumnIndexOrThrow("anchor"));endAt=c.getLong(c.getColumnIndexOrThrow("end_at"));nextIndex=c.getLong(c.getColumnIndexOrThrow("next_index"));revision=c.getLong(c.getColumnIndexOrThrow("revision"));paused=c.getInt(c.getColumnIndexOrThrow("paused"))!=0;automatic=c.getInt(c.getColumnIndexOrThrow("automatic"))!=0;ended=c.getInt(c.getColumnIndexOrThrow("ended"))!=0;lastError=c.getString(c.getColumnIndexOrThrow("last_error"));int bookCol=c.getColumnIndex("book_id");String rawBook=bookCol>=0?c.getString(bookCol):null;bookId=rawBook==null?"":rawBook;}
 }
 static Task read(SQLiteDatabase db,String id){ensure(db);try(Cursor c=db.rawQuery("SELECT * FROM recurring_tasks WHERE id=?",new String[]{id})){if(!c.moveToFirst())throw new IllegalStateException("周期任务不存在");return new Task(c);}}
 static List<Task> list(SQLiteDatabase db){ensure(db);List<Task> tasks=new ArrayList<>();try(Cursor c=db.rawQuery("SELECT * FROM recurring_tasks ORDER BY ended,anchor,rowid",null)){while(c.moveToNext())tasks.add(new Task(c));}return tasks;}
 static long due(Task task){return RecurringDates.due(task.anchor,task.zone,task.unit,task.interval,task.nextIndex);}
 static String frequency(Task task){String unit=task.unit.equals("day")?"天":task.unit.equals("week")?"周":task.unit.equals("month")?"个月":task.unit.equals("quarter")?"个季度":"年";return "每 "+task.interval+" "+unit;}
 private static void validateAccount(SQLiteDatabase db,String account){if(account.isEmpty())return;try(Cursor c=db.rawQuery("SELECT p.account_type,p.currency FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",new String[]{account})){if(!c.moveToFirst()||!"normal".equals(c.getString(0))||!"CNY".equals(c.getString(1)))throw new IllegalArgumentException("周期任务须选择明确为人民币的普通账户");}}
 static String create(Context context,String name,String amount,String direction,String category,String account,String remarks,String unit,int interval,long anchor,String zone,int maxCount,long endAt){
  name=name.trim();if(name.isEmpty()||name.length()>120||remarks.length()>500)throw new IllegalArgumentException("名称或备注长度无效");BigDecimal money=BudgetStore.money(amount);if(money.signum()<=0||(!direction.equals("income")&&!direction.equals("expenses"))||maxCount<0||maxCount>1000000||endAt<0||(endAt>0&&endAt<anchor))throw new IllegalArgumentException("任务金额、方向或结束条件无效");RecurringDates.due(anchor,zone,unit,interval,0);
  String id=UUID.randomUUID().toString();String bookId=BookStore.getActiveBookId(context);ContentValues v=new ContentValues();v.put("id",id);v.put("name",name);v.put("amount",money.toPlainString());v.put("direction",direction);v.put("category",category.isEmpty()?"other":category);v.put("account_id",account);v.put("remarks",remarks);v.put("unit",unit);v.put("interval_value",interval);v.put("anchor",anchor);v.put("zone",ZoneId.of(zone).getId());v.put("max_count",maxCount);v.put("end_at",endAt);v.put("book_id",bookId);
  try(Ledger ledger=new Ledger(context)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);AccountProfiles.ensure(db);db.beginTransaction();try{validateAccount(db,account);db.insertOrThrow("recurring_tasks",null,v);db.setTransactionSuccessful();}finally{db.endTransaction();}}RecurringRunner.schedule(context);return id;
 }
 private static void checkRevision(Task actual,Task expected){if(actual.revision!=expected.revision)throw new IllegalStateException("任务已更新，请重新打开");}
 static void setFlags(Context context,Task expected,boolean paused,boolean automatic,boolean ended){try(Ledger ledger=new Ledger(context)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);db.beginTransaction();try{Task current=read(db,expected.id);checkRevision(current,expected);if(current.ended&&!ended)throw new IllegalStateException("已终止任务不能重新启用，请新建任务");if(!ended)validateAccount(db,current.account);ContentValues v=new ContentValues();v.put("paused",paused?1:0);v.put("automatic",automatic&&!ended?1:0);v.put("ended",ended?1:0);v.put("revision",current.revision+1);v.put("last_error","");if(db.update("recurring_tasks",v,"id=? AND revision=?",new String[]{current.id,Long.toString(current.revision)})!=1)throw new IllegalStateException("任务已变化");db.setTransactionSuccessful();}finally{db.endTransaction();}}RecurringRunner.schedule(context);}
 static void edit(Context context,Task expected,String name,String amount,String remarks){name=name.trim();if(name.isEmpty()||name.length()>120||remarks.length()>500)throw new IllegalArgumentException("名称或备注长度无效");BigDecimal value=BudgetStore.money(amount);if(value.signum()<=0)throw new IllegalArgumentException("金额须大于零");try(Ledger ledger=new Ledger(context)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);db.beginTransaction();try{Task current=read(db,expected.id);checkRevision(current,expected);if(current.ended)throw new IllegalStateException("任务已结束");ContentValues update=new ContentValues();update.put("name",name);update.put("amount",value.toPlainString());update.put("remarks",remarks);update.put("revision",current.revision+1);update.put("last_error","");if(db.update("recurring_tasks",update,"id=? AND revision=?",new String[]{current.id,Long.toString(current.revision)})!=1)throw new IllegalStateException("任务已变化");db.setTransactionSuccessful();}finally{db.endTransaction();}}RecurringRunner.schedule(context);}
 static String execute(Context context,Task expected,boolean allowEarly) throws Exception {return executeInternal(context,expected,allowEarly,true);}
 private static String executeInternal(Context context,Task expected,boolean allowEarly,boolean reschedule) throws Exception {
  Map<String,BigDecimal> changes=Collections.emptyMap();String billId;try(Ledger ledger=new Ledger(context)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);AccountProfiles.ensure(db);db.beginTransaction();try{Task task=read(db,expected.id);checkRevision(task,expected);if(task.ended||task.paused)throw new IllegalStateException("任务已暂停或结束");long scheduled=due(task),now=System.currentTimeMillis();if((task.maxCount>0&&task.nextIndex>=task.maxCount)||(task.endAt>0&&scheduled>task.endAt))throw new IllegalStateException("任务已达到结束条件");if(!allowEarly&&scheduled>now)throw new IllegalStateException("任务尚未到期");validateAccount(db,task.account);
    billId=UUID.nameUUIDFromBytes(("recurring:"+task.id+":"+task.nextIndex).getBytes(StandardCharsets.UTF_8)).toString();
    try(Cursor existing=db.rawQuery("SELECT bill_id FROM recurring_occurrences WHERE task_id=? AND period_index=?",new String[]{task.id,Long.toString(task.nextIndex)})){if(existing.moveToFirst())throw new IllegalStateException("该期已执行，请核对任务记录");}
    long transactionTime=scheduled>now?now:scheduled;JSONObject bill=new JSONObject();bill.put("billId",billId);bill.put("transactionTime",transactionTime);bill.put("transactionType",task.direction);bill.put("amount",task.amount);bill.put("category",task.category);bill.put("merchant_name",task.name);bill.put("remarks",task.remarks);bill.put("type","recurring_bill");bill.put("recurringTaskId",task.id);bill.put("recurringPeriod",task.nextIndex);bill.put("currency","CNY");bill.put("isDuplicate",false);String billBookId=(task.bookId==null||task.bookId.trim().isEmpty())?BookStore.getActiveBookId(context):task.bookId.trim();if(!BookStore.DEFAULT_BOOK_ID.equals(billBookId)&&tableExists(db,"books")){try(Cursor bc=db.rawQuery("SELECT 1 FROM books WHERE id=?",new String[]{billBookId})){if(!bc.moveToFirst())billBookId=BookStore.DEFAULT_BOOK_ID;}}if(!billBookId.isEmpty())bill.put("bookId",billBookId);if(!task.account.isEmpty()){bill.put("accountId",task.account);bill.put("accountPostingVersion",1);}Ledger.validateBill(bill);
    ContentValues row=new ContentValues();row.put("id",billId);row.put("transaction_time",transactionTime);row.put("raw",bill.toString());db.insertOrThrow("bills",null,row);changes=AccountPosting.applyChange(db,null,bill);
    ContentValues occurrence=new ContentValues();occurrence.put("task_id",task.id);occurrence.put("period_index",task.nextIndex);occurrence.put("bill_id",billId);occurrence.put("due_at",scheduled);occurrence.put("executed_at",now);db.insertOrThrow("recurring_occurrences",null,occurrence);
    long next=task.nextIndex+1;boolean ended=task.maxCount>0&&next>=task.maxCount;try{long nextDue=RecurringDates.due(task.anchor,task.zone,task.unit,task.interval,next);ended|=task.endAt>0&&nextDue>task.endAt;}catch(IllegalArgumentException e){ended=true;}
    ContentValues update=new ContentValues();update.put("next_index",next);update.put("revision",task.revision+1);update.put("ended",ended?1:0);update.put("last_error","");if(db.update("recurring_tasks",update,"id=? AND revision=?",new String[]{task.id,Long.toString(task.revision)})!=1)throw new IllegalStateException("任务已变化");db.setTransactionSuccessful();
   }finally{db.endTransaction();}AccountBalanceAlert.changedAfterCommit(context,db,changes);}if(reschedule){RecurringRunner.schedule(context);CreditDueReminders.requestCheck(context);}return billId;
 }
 static int processDue(Context context){long started=android.os.SystemClock.elapsedRealtime();int generated=0;List<Task> tasks;try(Ledger ledger=new Ledger(context)){tasks=list(ledger.getWritableDatabase());}for(Task first:tasks){Task task=first;while(task.automatic&&!task.paused&&!task.ended&&generated<100&&android.os.SystemClock.elapsedRealtime()-started<5000){try{if(due(task)>System.currentTimeMillis())break;executeInternal(context,task,false,false);generated++;try(Ledger ledger=new Ledger(context)){task=read(ledger.getWritableDatabase(),task.id);}}catch(Exception error){try(Ledger ledger=new Ledger(context)){ContentValues v=new ContentValues();v.put("last_error",error.getMessage()==null?"执行失败，请核对":error.getMessage());ledger.getWritableDatabase().update("recurring_tasks",v,"id=? AND revision=?",new String[]{task.id,Long.toString(task.revision)});}catch(Exception ignored){}break;}}}return generated;}
 static void writeBackup(SQLiteDatabase db,JSONObject root) throws JSONException {
  ensure(db);
  RecurringEnhancements.ensure(db);
  for(String table:new String[]{"recurring_tasks","recurring_occurrences","recurring_trash"}){
   JSONArray rows=new JSONArray();
   try(Cursor c=db.rawQuery("SELECT * FROM "+table,null)){
    while(c.moveToNext()){
     JSONObject row=new JSONObject();
     for(int i=0;i<c.getColumnCount();i++){
      if(c.getType(i)==Cursor.FIELD_TYPE_INTEGER)row.put(c.getColumnName(i),c.getLong(i));
      else row.put(c.getColumnName(i),c.getString(i));
     }
     rows.put(row);
    }
   }
   root.put(table,rows);
  }
 }
 static void readBackup(SQLiteDatabase db,JSONObject root) throws JSONException {
  if(!db.inTransaction())throw new IllegalStateException("周期任务导入必须在事务中执行");
  ensure(db);
  RecurringEnhancements.ensure(db);
  try{
   Set<String> fresh=new HashSet<>(),seen=new HashSet<>();
   JSONArray tasks=root.optJSONArray("recurring_tasks");
   if(tasks!=null)for(int i=0;i<tasks.length();i++){
    JSONObject item=tasks.getJSONObject(i);String id=item.getString("id");
    if(id.trim().isEmpty()||!seen.add(id))throw new IllegalArgumentException("周期任务标识无效或重复");
    ContentValues values=new ContentValues();
    for(String key:new String[]{"id","name","direction","category","account_id","remarks","unit","zone"})values.put(key,item.getString(key));
    BigDecimal amount=BudgetStore.money(item.getString("amount"));
    if(amount.signum()<=0)throw new IllegalArgumentException("周期金额必须大于零");
    values.put("amount",amount.toPlainString());
    long anchor=item.getLong("anchor"),index=item.getLong("next_index"),end=item.getLong("end_at"),revision=item.getLong("revision");
    int interval=item.getInt("interval_value"),count=item.getInt("max_count");
    if(index<0||index>1000000||count<0||count>1000000||revision<0||end<0||(end>0&&end<anchor)||!Arrays.asList("expenses","income").contains(item.getString("direction"))||item.getString("name").trim().isEmpty())throw new IllegalArgumentException("周期任务参数无效");
    RecurringDates.due(anchor,item.getString("zone"),item.getString("unit"),interval,0);
    if(count>0&&index>count)throw new IllegalArgumentException("已执行期数超过总期数");
    values.put("anchor",anchor);values.put("interval_value",interval);values.put("max_count",count);values.put("end_at",end);values.put("next_index",index);values.put("revision",revision);
    int ended=item.getInt("ended");
    if(ended!=0&&ended!=1)throw new IllegalArgumentException("周期结束状态无效");
    if(ended==0){RecurringDates.due(anchor,item.getString("zone"),item.getString("unit"),interval,index);if(count>0&&index>=count)throw new IllegalArgumentException("周期结束状态与期数不一致");}
    values.put("ended",ended);values.put("paused",1);values.put("automatic",0);values.put("last_error","备份恢复后已暂停，请核对后启用");
    values.put("book_id",item.optString("book_id","").trim());
    try(Cursor c=db.rawQuery("SELECT * FROM recurring_tasks WHERE id=?",new String[]{id})){
     if(c.moveToFirst()){
      for(String key:new String[]{"name","amount","direction","category","account_id","remarks","unit","zone","anchor","interval_value","max_count","end_at","next_index"})if(!Objects.equals(c.getString(c.getColumnIndexOrThrow(key)),values.getAsString(key)))throw new IllegalArgumentException("同标识周期任务内容冲突");
      int bookCol=c.getColumnIndex("book_id");
      if(item.has("book_id")&&bookCol>=0&&!Objects.equals(c.getString(bookCol),values.getAsString("book_id")))throw new IllegalArgumentException("同标识周期任务内容冲突");
      continue;
     }
    }
    String account=item.getString("account_id");
    if(!account.isEmpty()){
     boolean exists;
     try(Cursor c=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{account})){exists=c.moveToFirst();}
     if(!exists)try(Cursor c=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{account})){exists=c.moveToFirst();}
     if(!exists)throw new IllegalArgumentException("周期任务引用账户缺失");
    }
    db.insertOrThrow("recurring_tasks",null,values);fresh.add(id);
   }
   Set<String> occurrenceKeys=new HashSet<>();
   JSONArray occurrences=root.optJSONArray("recurring_occurrences");
   if(occurrences!=null)for(int i=0;i<occurrences.length();i++){
    JSONObject row=occurrences.getJSONObject(i);
    String taskId=row.getString("task_id"),billId=row.getString("bill_id");
    long index=row.getLong("period_index"),due=row.getLong("due_at"),executed=row.getLong("executed_at");
    if(!occurrenceKeys.add(taskId+":"+index))throw new IllegalArgumentException("周期期次重复");
    Task task=read(db,taskId);
    String expected=UUID.nameUUIDFromBytes(("recurring:"+taskId+":"+index).getBytes(StandardCharsets.UTF_8)).toString();
    if(index<0||index>=task.nextIndex||!expected.equals(billId)||executed<=0||due!=RecurringDates.due(task.anchor,task.zone,task.unit,task.interval,index))throw new IllegalArgumentException("周期执行记录无效");
    try(Cursor c=db.rawQuery("SELECT bill_id,due_at,executed_at FROM recurring_occurrences WHERE task_id=? AND period_index=?",new String[]{taskId,Long.toString(index)})){
     if(c.moveToFirst()){if(!billId.equals(c.getString(0))||due!=c.getLong(1)||executed!=c.getLong(2))throw new IllegalArgumentException("周期执行记录冲突");continue;}
    }
    if(!fresh.contains(taskId))throw new IllegalArgumentException("新增期次涉及已有任务，不能自动合并");
    for(String table:new String[]{"bills","recycled_bills"})if(tableExists(db,table))try(Cursor c=db.rawQuery("SELECT raw FROM "+table+" WHERE id=?",new String[]{billId})){
     if(c.moveToFirst()){JSONObject bill=new JSONObject(c.getString(0));if(!taskId.equals(bill.optString("recurringTaskId"))||index!=bill.optLong("recurringPeriod",-1))throw new IllegalArgumentException("周期明细与执行记录不一致");}
    }
    ContentValues value=new ContentValues();value.put("task_id",taskId);value.put("period_index",index);value.put("bill_id",billId);value.put("due_at",due);value.put("executed_at",executed);
    db.insertOrThrow("recurring_occurrences",null,value);
   }
   for(String id:fresh){Task task=read(db,id);try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM recurring_occurrences WHERE task_id=?",new String[]{id})){c.moveToFirst();if(c.getLong(0)!=task.nextIndex)throw new IllegalArgumentException("周期执行历史不完整");}}
   JSONArray trash=root.optJSONArray("recurring_trash");
   if(trash!=null){
    Set<String> trashSeen=new HashSet<>();
    for(int i=0;i<trash.length();i++){
     JSONObject row=trash.getJSONObject(i);
     String id=row.getString("id");
     if(id.trim().isEmpty()||!trashSeen.add(id))throw new IllegalArgumentException("回收站周期任务标识无效或重复");
     if(seen.contains(id))throw new IllegalArgumentException("回收站周期任务与有效任务冲突");
     String rawJson=row.getString("raw_json");
     JSONObject payload=new JSONObject(rawJson);
     JSONObject taskObj=payload.getJSONObject("task");
     if(!id.equals(taskObj.getString("id")))throw new IllegalArgumentException("回收站周期任务标识不一致");
     long nextIndex=taskObj.optLong("next_index",0);
     if(nextIndex<0||nextIndex>1000000)throw new IllegalArgumentException("回收站周期期次无效");
     JSONArray trashOccs=payload.optJSONArray("occurrences");
     if(trashOccs!=null){
      for(int j=0;j<trashOccs.length();j++){
       JSONObject occ=trashOccs.getJSONObject(j);
       long pIdx=occ.getLong("period_index");
       String billId=occ.getString("bill_id");
       String expected=UUID.nameUUIDFromBytes(("recurring:"+id+":"+pIdx).getBytes(StandardCharsets.UTF_8)).toString();
       if(!id.equals(occ.getString("task_id"))||pIdx<0||pIdx>=nextIndex||!expected.equals(billId))throw new IllegalArgumentException("回收站周期执行记录无效");
      }
     }
     boolean activeExists;
     try(Cursor c=db.rawQuery("SELECT 1 FROM recurring_tasks WHERE id=?",new String[]{id})){activeExists=c.moveToFirst();}
     if(activeExists)continue;
     ContentValues tv=new ContentValues();
     tv.put("id",id);
     tv.put("name",row.getString("name"));
     tv.put("raw_json",rawJson);
     tv.put("deleted_at",Math.max(0L,row.optLong("deleted_at",0L)));
     db.insertWithOnConflict("recurring_trash",null,tv,SQLiteDatabase.CONFLICT_IGNORE);
    }
   }
  }catch(JSONException e){throw e;}catch(Exception e){throw new JSONException("周期任务导入失败："+e.getMessage());}
 }
 private static boolean tableExists(SQLiteDatabase db,String table){
  try(Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",new String[]{table})){return c.moveToFirst();}
 }
 static void validateBillLinks(SQLiteDatabase db) throws JSONException {
  RecurringEnhancements.ensure(db);
  Map<String,JSONObject> trashCache=new HashMap<>();
  try(Cursor tc=db.rawQuery("SELECT id,raw_json FROM recurring_trash",null)){
   while(tc.moveToNext()){try{trashCache.put(tc.getString(0),new JSONObject(tc.getString(1)));}catch(JSONException ignored){}}
  }
  for(String table:new String[]{"bills","recycled_bills"}){
   if(!tableExists(db,table))continue;
   try(Cursor c=db.rawQuery("SELECT id,raw FROM "+table+" WHERE raw LIKE ?",new String[]{"%recurringTaskId%"})){
    while(c.moveToNext()){
     String billId=c.getString(0);
     JSONObject bill=new JSONObject(c.getString(1));
     String taskId=bill.optString("recurringTaskId","");
     if(taskId.isEmpty())continue;
     long index=bill.optLong("recurringPeriod",-1);
     String expected=UUID.nameUUIDFromBytes(("recurring:"+taskId+":"+index).getBytes(StandardCharsets.UTF_8)).toString();
     if(index<0||!expected.equals(billId))throw new JSONException("周期账单标识与期次不一致");
     boolean inTasks;
     try(Cursor task=db.rawQuery("SELECT next_index FROM recurring_tasks WHERE id=?",new String[]{taskId})){
      inTasks=task.moveToFirst();
      if(inTasks&&index>=task.getLong(0))throw new JSONException("周期账单的任务或执行期次缺失");
     }
     if(inTasks){
      try(Cursor entry=db.rawQuery("SELECT bill_id FROM recurring_occurrences WHERE task_id=? AND period_index=?",new String[]{taskId,Long.toString(index)})){
       if(!entry.moveToFirst()||!billId.equals(entry.getString(0)))throw new JSONException("周期账单缺少对应执行记录");
      }
      continue;
     }
     JSONObject trashed=trashCache.get(taskId);
     if(trashed!=null){
      JSONObject trashedTask=trashed.optJSONObject("task");
      long nextIndex=trashedTask!=null?trashedTask.optLong("next_index",-1):-1;
      if(index>=nextIndex)throw new JSONException("回收站周期账单的任务或执行期次缺失");
      boolean matchedOcc=false;
      JSONArray occs=trashed.optJSONArray("occurrences");
      if(occs!=null){
       for(int i=0;i<occs.length();i++){
        JSONObject occ=occs.optJSONObject(i);
        if(occ!=null&&occ.optLong("period_index",-1)==index&&billId.equals(occ.optString("bill_id",""))){matchedOcc=true;break;}
       }
      }
      if(!matchedOcc)throw new JSONException("回收站周期账单缺少对应执行记录");
      continue;
     }
     bill.remove("recurringTaskId");
     bill.remove("recurringPeriod");
     ContentValues cv=new ContentValues();
     cv.put("raw",bill.toString());
     db.update(table,cv,"id=?",new String[]{billId});
    }
   }
  }
 }
 static List<String> history(SQLiteDatabase db,String id){ensure(db);List<String> rows=new ArrayList<>();SimpleDateFormat format=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA);try(Cursor c=db.rawQuery("SELECT period_index,due_at,executed_at,bill_id FROM recurring_occurrences WHERE task_id=? ORDER BY period_index DESC LIMIT 100",new String[]{id})){while(c.moveToNext())rows.add("第 "+(c.getLong(0)+1)+" 期 · 计划 "+format.format(new Date(c.getLong(1)))+"\n执行 "+format.format(new Date(c.getLong(2)))+" · "+c.getString(3));}return rows;}
}
