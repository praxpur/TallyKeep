package cn.localledger.app;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import org.json.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

public final class Ledger extends SQLiteOpenHelper {
  private final Context context;
  public Ledger(Context c){this(c,"ledger.db");} public Ledger(Context c,String name){super(c,name,null,7);context=c.getApplicationContext();}
  Context appContext(){return context;}
  private void notifyAccountChange(SQLiteDatabase db,java.util.Map<String,BigDecimal> changes){if(!"ledger.db".equals(getDatabaseName()))return;AccountBalanceAlert.changedAfterCommit(context,db,changes);CreditDueReminders.requestCheck(context);}
  private void createExpectedIncomeTable(SQLiteDatabase db){db.execSQL("CREATE TABLE IF NOT EXISTS expected_income(id TEXT PRIMARY KEY, amount TEXT NOT NULL, merchant TEXT NOT NULL, remarks TEXT NOT NULL, created_at INTEGER NOT NULL)");}
  private static void ensureAllTables(SQLiteDatabase db){
    TagStore.ensure(db);
    MemberStore.ensure(db);
    LoanStore.ensure(db);
    ReimbursementStore.ensure(db);
    PreStore.ensure(db);
    BookStore.ensure(db);
    CurrencyStore.ensure(db);
    CategoryManageActivity.ensure(db);
    AutoCaptureAdvanced.ensure(db);
    RecurringEnhancements.ensure(db);
  }
  private static final String[] REQUIRED_SCHEMA_OBJECTS = {
    "expected_income",
    "recycled_bills",
    "recycled_accounts",
    "bill_tags",
    "bill_members",
    "loan_records",
    "loan_repayments",
    "reimbursement_batches",
    "pre_bills",
    "books",
    "currencies",
    "category_hierarchy",
    "auto_drafts",
    "recurring_tasks",
    "recurring_occurrences",
    "recurring_trash",
    "bills_transaction_time",
    "candidates_source_order",
    "candidates_dir_time"
  };
  private static boolean schemaUpToDate(SQLiteDatabase db){
    java.util.HashSet<String> present=new java.util.HashSet<>();
    try(Cursor c=db.rawQuery("SELECT name FROM sqlite_master WHERE type IN ('table','index')",null)){while(c.moveToNext())present.add(c.getString(0));}
    catch(Exception ignored){return false;}
    for(String name:REQUIRED_SCHEMA_OBJECTS)if(!present.contains(name))return false;
    return true;
  }
  @Override public void onOpen(SQLiteDatabase db){super.onOpen(db);if(db==null||db.isReadOnly()||schemaUpToDate(db))return;createExpectedIncomeTable(db);BillRecycleBin.ensure(db);AccountRecycleBin.ensure(db);ensureAllTables(db);createIndexes(db);}
  private static boolean tableExists(SQLiteDatabase db,String name){try(Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",new String[]{name})){return c.moveToFirst();}catch(Exception ignored){return false;}}
  @Override public void onCreate(SQLiteDatabase db){
    InstallmentsActivity.createTables(db);
    createAssetsTables(db);
    createMemoryTables(db);
    createCategoryRules(db);
    db.execSQL("CREATE TABLE bills(id TEXT PRIMARY KEY, transaction_time INTEGER NOT NULL, raw TEXT NOT NULL)");
    db.execSQL("CREATE TABLE categories(id TEXT PRIMARY KEY, kind TEXT NOT NULL, raw TEXT NOT NULL)");
    db.execSQL("CREATE TABLE candidates(id TEXT PRIMARY KEY, time INTEGER NOT NULL, amount TEXT NOT NULL, direction TEXT NOT NULL, status TEXT NOT NULL, source TEXT NOT NULL, merchant TEXT NOT NULL DEFAULT '', category TEXT NOT NULL DEFAULT 'other', category_reason TEXT NOT NULL DEFAULT '', observed_at INTEGER NOT NULL DEFAULT 0, order_number TEXT NOT NULL DEFAULT '', payment_method TEXT NOT NULL DEFAULT '', possible_duplicate TEXT NOT NULL DEFAULT '', time_source TEXT NOT NULL DEFAULT 'recognized')");
    createExpectedIncomeTable(db);
    BillRecycleBin.ensure(db);
    AccountRecycleBin.ensure(db);
    ensureAllTables(db);
    createIndexes(db);
  }
  private void createIndexes(SQLiteDatabase db){
    db.execSQL("CREATE INDEX IF NOT EXISTS bills_transaction_time ON bills(transaction_time)");
    db.execSQL("CREATE INDEX IF NOT EXISTS candidates_source_order ON candidates(source, order_number)");
    db.execSQL("CREATE INDEX IF NOT EXISTS candidates_dir_time ON candidates(direction, time)");
  }
  private void createAssetsTables(SQLiteDatabase db){
    db.execSQL("CREATE TABLE IF NOT EXISTS asset_accounts(id TEXT PRIMARY KEY,name TEXT NOT NULL,account_group TEXT NOT NULL,bank TEXT NOT NULL,icon TEXT NOT NULL,balance TEXT NOT NULL,sort_order INTEGER NOT NULL DEFAULT 0)");
    db.execSQL("CREATE TABLE IF NOT EXISTS monthly_budgets(month TEXT PRIMARY KEY, amount TEXT NOT NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS recurring_bills(id TEXT PRIMARY KEY, name TEXT NOT NULL, amount TEXT NOT NULL, direction TEXT NOT NULL, category TEXT NOT NULL, next_time INTEGER NOT NULL, interval_months INTEGER NOT NULL)");
  }
  private void createMemoryTables(SQLiteDatabase db){
    db.execSQL("CREATE TABLE IF NOT EXISTS memories(id TEXT PRIMARY KEY, created_time INTEGER NOT NULL, raw TEXT NOT NULL)");
    db.execSQL("CREATE TABLE IF NOT EXISTS memory_collections(id TEXT PRIMARY KEY, raw TEXT NOT NULL)");
    db.execSQL("CREATE INDEX IF NOT EXISTS memories_created ON memories(created_time)");
  }
  private void createCategoryRules(SQLiteDatabase d){d.execSQL("CREATE TABLE IF NOT EXISTS category_rules(source TEXT NOT NULL, merchant TEXT NOT NULL, direction TEXT NOT NULL, category TEXT NOT NULL, PRIMARY KEY(source,merchant,direction))");}
  @Override public void onUpgrade(SQLiteDatabase d,int a,int b){if(a<7)InstallmentsActivity.createTables(d);if(a<6)createAssetsTables(d);if(a<2)createMemoryTables(d);if(a<3){d.execSQL("ALTER TABLE candidates ADD COLUMN merchant TEXT NOT NULL DEFAULT ''");d.execSQL("ALTER TABLE candidates ADD COLUMN category TEXT NOT NULL DEFAULT 'other'");d.execSQL("ALTER TABLE candidates ADD COLUMN category_reason TEXT NOT NULL DEFAULT ''");}if(a<4)createCategoryRules(d);if(a<5){d.execSQL("ALTER TABLE candidates ADD COLUMN observed_at INTEGER NOT NULL DEFAULT 0");d.execSQL("ALTER TABLE candidates ADD COLUMN order_number TEXT NOT NULL DEFAULT ''");d.execSQL("ALTER TABLE candidates ADD COLUMN payment_method TEXT NOT NULL DEFAULT ''");d.execSQL("ALTER TABLE candidates ADD COLUMN possible_duplicate TEXT NOT NULL DEFAULT ''");d.execSQL("ALTER TABLE candidates ADD COLUMN time_source TEXT NOT NULL DEFAULT 'recognized'");d.execSQL("UPDATE candidates SET observed_at=time WHERE observed_at=0");}createExpectedIncomeTable(d);BillRecycleBin.ensure(d);AccountRecycleBin.ensure(d);ensureAllTables(d);createIndexes(d);}
  public int[] importMemories(JSONObject root) throws JSONException {
    JSONArray records=root.optJSONArray("memories");if(records==null)throw new JSONException("找不到记忆数组 memories");
    SQLiteDatabase db=getWritableDatabase(); int inserted=0, skipped=0; db.beginTransaction();
    try {for(int i=0;i<records.length();i++){JSONObject m=records.getJSONObject(i);String id=required(m,"memoryId");ContentValues v=new ContentValues();v.put("id",id);v.put("created_time",m.optLong("createdTime",0));v.put("raw",m.toString());if(db.insertWithOnConflict("memories",null,v,SQLiteDatabase.CONFLICT_IGNORE)==-1)skipped++;else inserted++;}
      JSONArray cs=root.optJSONArray("collections");if(cs!=null)for(int i=0;i<cs.length();i++){JSONObject c=cs.getJSONObject(i);ContentValues v=new ContentValues();v.put("id",required(c,"collectionId"));v.put("raw",c.toString());db.insertWithOnConflict("memory_collections",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      db.setTransactionSuccessful();return new int[]{inserted,skipped};
    }finally{db.endTransaction();}
  }
  BigDecimal refundTotal(SQLiteDatabase db,String originalId,String exceptId) throws JSONException {
    BigDecimal total=BigDecimal.ZERO;
    try(Cursor c=db.rawQuery("SELECT id,raw FROM bills WHERE raw LIKE ?",new String[]{"%refundOf%"})){
      while(c.moveToNext()) {JSONObject r=new JSONObject(c.getString(1));if(originalId.equals(r.optString("refundOf"))&&!c.getString(0).equals(exceptId)){validateBill(r);total=total.add(new BigDecimal(r.getString("amount")));}}
    }
    return total;
  }
  boolean hasRefund(SQLiteDatabase db,String originalId) throws JSONException {try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE raw LIKE ?",new String[]{"%refundOf%"})){while(c.moveToNext())if(originalId.equals(new JSONObject(c.getString(0)).optString("refundOf","")))return true;}return false;}
  boolean hasArchivedRefund(SQLiteDatabase db,String originalId) throws JSONException {BillRecycleBin.ensure(db);if(!tableExists(db,"recycled_bills"))return false;try(Cursor c=db.rawQuery("SELECT raw FROM recycled_bills WHERE raw LIKE ?",new String[]{"%refundOf%"})){while(c.moveToNext())if(originalId.equals(new JSONObject(c.getString(0)).optString("refundOf","")))return true;}return false;}
  BigDecimal archivedRefundTotal(SQLiteDatabase db,String originalId) throws JSONException {BillRecycleBin.ensure(db);if(!tableExists(db,"recycled_bills"))return BigDecimal.ZERO;BigDecimal total=BigDecimal.ZERO;try(Cursor c=db.rawQuery("SELECT raw FROM recycled_bills WHERE raw LIKE ?",new String[]{"%refundOf%"})){while(c.moveToNext()){JSONObject r=new JSONObject(c.getString(0));if(originalId.equals(r.optString("refundOf"))){validateBill(r);total=total.add(new BigDecimal(r.getString("amount")));}}}return total;}
  static String refundDirection(String direction) throws JSONException {if("expenses".equals(direction))return "income";if("income".equals(direction))return "expenses";throw new JSONException("只有收入或支出账单可以退款");}
  void validateRefund(SQLiteDatabase db,JSONObject refund) throws JSONException {
    String parentId=refund.optString("refundOf","");if(parentId.isEmpty())return;validateBill(refund);
    try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{parentId})){
      if(!c.moveToFirst())throw new JSONException("退款原账单不存在");JSONObject parent=new JSONObject(c.getString(0));
      if(!parent.optString("refundOf","").isEmpty())throw new JSONException("退款单不能再次退款");if(!parent.optString("creditInstallmentId","").isEmpty()){CreditInstallmentStore.validateManagedBill(db,parent);InstallmentRefundPolicy.validate(parent,refund);}
      if(!refundDirection(parent.optString("transactionType")).equals(refund.optString("transactionType")))throw new JSONException("退款方向必须与原账单相反");
      BigDecimal total=refundTotal(db,parentId,refund.getString("billId")).add(new BigDecimal(refund.getString("amount")));
      if(total.compareTo(new BigDecimal(parent.getString("amount")))>0)throw new JSONException("退款合计不能超过原账单金额");
    }
  }
  public void updateBill(JSONObject b) throws JSONException { updateBill(b,null); }
  public void updateBill(JSONObject b,JSONObject expected) throws JSONException {
    validateBill(b);SQLiteDatabase db=getWritableDatabase();java.util.Map<String,BigDecimal> accountChanges;db.beginTransaction();try{
      String id=b.getString("billId");JSONObject previous;try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{id})){if(!c.moveToFirst())throw new JSONException("账单不存在");previous=new JSONObject(c.getString(0));}
      if(!previous.optString("creditInstallmentId","").isEmpty()){InstallmentMetadata.validate(previous,b);CreditInstallmentStore.validateManagedBill(db,b);}else if(!b.optString("creditInstallmentId","").isEmpty())throw new JSONException("不能将普通账单直接改为分期生成明细");
      if(expected!=null&&!previous.toString().equals(expected.toString()))throw new JSONException("账单已被修改，请重新打开后再试");
      if(!previous.optString("refundOf","").equals(b.optString("refundOf","")))throw new JSONException("编辑不能改变退款关联原单");
      if((hasRefund(db,id)||hasArchivedRefund(db,id))&&!previous.optString("transactionType").equals(b.optString("transactionType")))throw new JSONException("原单有退款记录（含回收站），不能改变收支方向");
      if(hasRefund(db,id)||hasArchivedRefund(db,id)){BigDecimal totalRefunds=refundTotal(db,id,"").add(archivedRefundTotal(db,id));if(new BigDecimal(b.getString("amount")).compareTo(totalRefunds)<0)throw new JSONException("原单金额不能小于有效退款合计（含回收站）");}
      if(!b.optString("refundOf","").isEmpty()&&b.getLong("transactionTime")!=previous.getLong("transactionTime")&&b.getLong("transactionTime")>System.currentTimeMillis())throw new JSONException("退款时间不能晚于当前时间");
      validateRefund(db,b);accountChanges=AccountPosting.applyChange(db,previous,b);
      ContentValues v=new ContentValues();v.put("raw",b.toString());v.put("transaction_time",b.getLong("transactionTime"));if(db.update("bills",v,"id=?",new String[]{id})!=1)throw new JSONException("账单不存在");db.setTransactionSuccessful();
    }finally{db.endTransaction();}
    notifyAccountChange(db,accountChanges);
  }
  public boolean deleteBill(String billId) {
    if(billId==null||billId.trim().isEmpty())return false;
    SQLiteDatabase db=getWritableDatabase();java.util.Map<String,BigDecimal> accountChanges;db.beginTransaction();try{if(hasRefund(db,billId)||hasArchivedRefund(db,billId))return false;BillRecycleBin.ensure(db);for(String table:new String[]{"bills","recycled_bills"}){if("recycled_bills".equals(table)&&!tableExists(db,"recycled_bills"))continue;try(Cursor c=db.rawQuery("SELECT id,raw FROM "+table,null)){while(c.moveToNext()){JSONObject b=new JSONObject(c.getString(1));JSONArray links=b.optJSONArray("linkedBills");if(links!=null){if(billId.equals(c.getString(0))&&links.length()>0)return false;for(int i=0;i<links.length();i++)if(billId.equals(links.optString(i)))return false;}}}}JSONObject previous;try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{billId})){if(!c.moveToFirst())return false;previous=new JSONObject(c.getString(0));}if(!previous.optString("creditInstallmentId","").isEmpty())return false;accountChanges=AccountPosting.applyChange(db,previous,null);boolean deleted=db.delete("bills","id=?",new String[]{billId})==1;if(!deleted)throw new JSONException("账单不存在");db.setTransactionSuccessful();}catch(JSONException e){return false;}finally{db.endTransaction();}
    notifyAccountChange(db,accountChanges);return true;
  }
  public void insertManualBill(JSONObject b) throws JSONException {
    validateBill(b);SQLiteDatabase db=getWritableDatabase();java.util.Map<String,BigDecimal> accountChanges;db.beginTransaction();try{validateRefund(db,b);if(!b.optString("creditInstallmentId","").isEmpty())CreditInstallmentStore.validateManagedBill(db,b);ContentValues values=new ContentValues();values.put("id",b.getString("billId"));values.put("transaction_time",b.getLong("transactionTime"));values.put("raw",b.toString());db.insertOrThrow("bills",null,values);accountChanges=AccountPosting.applyChange(db,null,b);db.setTransactionSuccessful();}finally{db.endTransaction();}
    notifyAccountChange(db,accountChanges);
  }
  public void addCategory(String name) throws JSONException {CategoryStore.addCustomCategory(this,name,"all","custom_1");}

  private static String required(JSONObject o,String key) throws JSONException {String s=o.optString(key,"").trim();if(s.isEmpty())throw new JSONException("缺少 "+key);return s;}
  static void validateBill(JSONObject b) throws JSONException {
    required(b,"billId"); String t=required(b,"transactionType");
    if(!t.equals("income")&&!t.equals("expenses")&&!t.equals("transfer"))throw new JSONException("未知收支类型");
    if(t.equals("transfer")&&b.optInt("accountPostingVersion",-1)!=2&&b.optInt("accountPostingVersion",-1)!=3)throw new JSONException("账户互转缺少双账户记录");
    if(!b.has("transactionTime")||b.optLong("transactionTime",0)<=0)throw new JSONException("无交易时间");
    try { MoneyValues.parse(required(b,"amount"),false); }
    catch(IllegalArgumentException e){throw new JSONException("无效金额："+e.getMessage());}
    if(b.has("refundOf")){String parent=required(b,"refundOf");if(!parent.equals(b.getString("refundOf")))throw new JSONException("退款原单标识不能包含首尾空格");if(parent.equals(b.getString("billId")))throw new JSONException("退款不能关联自身");if(t.equals("transfer"))throw new JSONException("转账不能作为退款单");BigDecimal amount=new BigDecimal(b.getString("amount"));if(amount.signum()<=0||amount.scale()>2)throw new JSONException("退款金额须大于零且最多两位小数");}
    boolean managed=false;for(String key:new String[]{"creditInstallmentId","creditInstallmentPeriod","creditInstallmentRole","creditInstallmentKind","creditTargetBucket"})if(b.has(key))managed=true;
    if(managed){String plan=required(b,"creditInstallmentId"),role=required(b,"creditInstallmentRole"),kind=required(b,"creditInstallmentKind"),period=required(b,"creditInstallmentPeriod");if(plan.length()>200||!period.matches("[0-9]{1,3}")||!java.util.Arrays.asList("consume","statement").contains(kind)||!java.util.Arrays.asList("principal","fee","adjustment","settlement_principal","settlement_fee").contains(role)||b.optInt("accountPostingVersion",-1)!=1||b.optString("accountId").trim().isEmpty()||!"CNY".equals(b.optString("currency"))||!"credit_installment".equals(b.optString("type"))||!b.optString("refundOf","").isEmpty())throw new JSONException("分期标识必须完整且一致");int index=Integer.parseInt(period);if(role.equals("adjustment")){if(!kind.equals("statement")||index!=0||!t.equals("income")||b.optString("creditTargetBucket").isEmpty())throw new JSONException("账单分期抵扣格式无效");}else if(role.equals("settlement_principal")||role.equals("settlement_fee")){if(index!=0||!t.equals("expenses"))throw new JSONException("结清明细的期号或方向无效");}else if(index<1||index>120||!t.equals("expenses"))throw new JSONException("分期期号或收支方向无效");}
    if(AccountPosting.linked(b)){if(!t.equals("transfer")&&b.optInt("accountPostingVersion",-1)!=1)throw new JSONException("账单与账户关联类型不一致");AccountPosting.validate(b);}
  }
  public int[] importData(JSONObject root) throws JSONException {
    JSONArray bills=root.optJSONArray("bills");if(bills==null)throw new JSONException("找不到账单数组 bills");
    ManualEntrySettings.validateBackup(root);CommonRemarks.validateBackup(root);RefundPreferences.validateBackup(root);int inserted=0,skipped=0;SQLiteDatabase db=getWritableDatabase();BillRecycleBin.ensure(db);AccountRecycleBin.ensure(db);AccountReconciliations.ensure(db);AccountCreditSettings.ensure(db);AccountProfiles.ensure(db);AccountTypes.ensure(db);AccountExpiry.ensure(db);AccountBalanceAlert.ensure(db);BudgetStore.ensure(db);CreditOpening.ensure(db);CreditPolicy.ensure(db);CreditClosings.ensure(db);RecurringStore.ensure(db);CreditInstallmentStore.ensure(db);AnnualFeeStore.ensure(db);CreditDueReminders.ensure(db);ensureAllTables(db);String previousBaseCurrency=CurrencyStore.getBaseCurrency(context);boolean committed=false;db.beginTransaction();
    try {
      AccountTypes.readBackup(db,root);
      java.util.HashSet<String> newAccounts=new java.util.HashSet<>(),seenAccounts=new java.util.HashSet<>(),importedBillIds=new java.util.HashSet<>();JSONArray incomingAccounts=root.optJSONArray("asset_accounts");if(incomingAccounts!=null)for(int i=0;i<incomingAccounts.length();i++){JSONObject account=incomingAccounts.getJSONObject(i);String id=required(account,"id");if(!seenAccounts.add(id))throw new JSONException("备份含重复账户标识");boolean present;try(Cursor live=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{id})){present=live.moveToFirst();}if(!present)try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{id})){present=trash.moveToFirst();}if(!present)newAccounts.add(id);}
      java.util.HashSet<String> newArchivedAccounts=new java.util.HashSet<>(),seenArchivedAccounts=new java.util.HashSet<>();JSONArray incomingArchived=root.optJSONArray("recycled_accounts");if(incomingArchived!=null)for(int i=0;i<incomingArchived.length();i++){JSONObject entry=incomingArchived.getJSONObject(i),account=entry.getJSONObject("account");String id=required(account,"id");if(seenAccounts.contains(id)||!seenArchivedAccounts.add(id))throw new JSONException("备份含冲突的账户标识");boolean present;try(Cursor live=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{id})){present=live.moveToFirst();}if(!present)try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{id})){present=trash.moveToFirst();}if(!present)newArchivedAccounts.add(id);}
      for(int i=0;i<bills.length();i++) { JSONObject b=bills.getJSONObject(i); validateBill(b);
        if(AccountPosting.linked(b)){java.util.List<String> linkedAccounts=AccountPosting.accountIds(b);int fresh=0;for(String accountId:linkedAccounts)if(newAccounts.contains(accountId))fresh++;if(fresh==0){skipped++;continue;}if(fresh!=linkedAccounts.size())throw new JSONException("互转涉及已有账户和新账户，无法安全合并账户快照");}
        String installmentPlan=b.optString("installmentPlanId","");int installmentPeriod=b.optInt("installmentPeriod",0);
        if(!installmentPlan.isEmpty()&&installmentPeriod>0)try(Cursor prior=db.rawQuery("SELECT bill_id FROM installment_entries WHERE plan_id=? AND period=?",new String[]{installmentPlan,Integer.toString(installmentPeriod)})){if(prior.moveToFirst()&&!b.getString("billId").equals(prior.getString(0))){if(AccountPosting.linked(b))throw new JSONException("关联账户账单的分期期数冲突");skipped++;continue;}}
        try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_bills WHERE id=?",new String[]{b.getString("billId")})){if(trash.moveToFirst()){if(AccountPosting.linked(b))throw new JSONException("关联账户账单已在回收站，无法合并账户快照");skipped++;continue;}}
        ContentValues v=new ContentValues();v.put("id",b.getString("billId"));v.put("transaction_time",b.getLong("transactionTime"));v.put("raw",b.toString());
        if(db.insertWithOnConflict("bills",null,v,SQLiteDatabase.CONFLICT_IGNORE)==-1){if(AccountPosting.linked(b))throw new JSONException("关联账户账单标识冲突，无法合并账户快照");skipped++;}else{inserted++;importedBillIds.add(b.getString("billId"));}
      }


      for(String kind:new String[]{"bills_category","bills_system_category"}) { JSONArray a=root.optJSONArray(kind);if(a==null)continue;
        for(int i=0;i<a.length();i++){JSONObject c=a.getJSONObject(i);ContentValues v=new ContentValues();v.put("id",required(c,"categoryId"));v.put("kind",kind);v.put("raw",c.toString());db.insertWithOnConflict("categories",null,v,SQLiteDatabase.CONFLICT_IGNORE);}}
      JSONArray recycled=root.optJSONArray("recycled_bills");
      if(recycled!=null)for(int i=0;i<recycled.length();i++){JSONObject item=recycled.getJSONObject(i);JSONObject b=item.getJSONObject("bill");validateBill(b);String id=b.getString("billId");try(Cursor live=db.rawQuery("SELECT 1 FROM bills WHERE id=?",new String[]{id})){if(live.moveToFirst())continue;}ContentValues v=new ContentValues();v.put("id",id);v.put("transaction_time",b.getLong("transactionTime"));v.put("raw",b.toString());v.put("deleted_at",item.getLong("deleted_at"));db.insertWithOnConflict("recycled_bills",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      JSONArray pending=root.optJSONArray("pending_candidates");
      if(pending!=null)for(int i=0;i<pending.length();i++){JSONObject p=pending.getJSONObject(i);ContentValues v=new ContentValues();v.put("id",required(p,"id"));v.put("time",p.getLong("time"));v.put("amount",required(p,"amount"));v.put("direction",required(p,"direction"));v.put("status",required(p,"status"));v.put("source",required(p,"source"));v.put("merchant",p.optString("merchant",""));v.put("category",p.optString("category","other"));v.put("category_reason",p.optString("category_reason",""));v.put("observed_at",p.optLong("observed_at",p.getLong("time")));v.put("order_number",p.optString("order_number",""));v.put("payment_method",p.optString("payment_method",""));v.put("possible_duplicate",p.optString("possible_duplicate",""));v.put("time_source",p.optString("time_source","recognized"));db.insertWithOnConflict("candidates",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      JSONArray rules=root.optJSONArray("category_rules");if(rules!=null)for(int i=0;i<rules.length();i++){JSONObject r=rules.getJSONObject(i);ContentValues v=new ContentValues();v.put("source",required(r,"source"));v.put("merchant",required(r,"merchant"));v.put("direction",required(r,"direction"));v.put("category",required(r,"category"));db.insertWithOnConflict("category_rules",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      JSONArray memories=root.optJSONArray("memories");if(memories!=null)for(int i=0;i<memories.length();i++){JSONObject m=memories.getJSONObject(i);ContentValues v=new ContentValues();v.put("id",required(m,"memoryId"));v.put("created_time",m.optLong("createdTime",0));v.put("raw",m.toString());db.insertWithOnConflict("memories",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      JSONArray collections=root.optJSONArray("collections");if(collections!=null)for(int i=0;i<collections.length();i++){JSONObject c=collections.getJSONObject(i);ContentValues v=new ContentValues();v.put("id",required(c,"collectionId"));v.put("raw",c.toString());db.insertWithOnConflict("memory_collections",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      JSONArray accounts=root.optJSONArray("asset_accounts");if(accounts!=null)for(int i=0;i<accounts.length();i++){JSONObject a=accounts.getJSONObject(i);String accountId=required(a,"id");try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{accountId})){if(trash.moveToFirst())continue;}ContentValues v=new ContentValues();v.put("id",accountId);v.put("name",required(a,"name"));v.put("account_group",required(a,"account_group"));v.put("bank",a.optString("bank",""));v.put("icon",a.optString("icon",""));try{v.put("balance",MoneyValues.parse(required(a,"balance"),true).toPlainString());}catch(IllegalArgumentException e){throw new JSONException("账户余额无效："+e.getMessage());}v.put("sort_order",a.optInt("sort_order",0));db.insertWithOnConflict("asset_accounts",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      JSONArray recycledAccounts=root.optJSONArray("recycled_accounts");if(recycledAccounts!=null)for(int i=0;i<recycledAccounts.length();i++){JSONObject entry=recycledAccounts.getJSONObject(i),account=entry.getJSONObject("account");String id=required(account,"id");try(Cursor live=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{id})){if(live.moveToFirst())continue;}try{AccountRecycleBin.accountValues(account);}catch(Exception e){throw new JSONException("账户回收站资料无效");}ContentValues values=new ContentValues();values.put("id",id);values.put("raw",account.toString());values.put("deleted_at",entry.getLong("deleted_at"));db.insertWithOnConflict("recycled_accounts",null,values,SQLiteDatabase.CONFLICT_IGNORE);}
      JSONArray profiles=root.optJSONArray("account_profiles");if(profiles!=null)for(int i=0;i<profiles.length();i++){JSONObject item=profiles.getJSONObject(i);String account=required(item,"account_id");if(!newAccounts.contains(account)&&!newArchivedAccounts.contains(account))continue;boolean exists;try(Cursor live=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{account})){exists=live.moveToFirst();}if(!exists)try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{account})){exists=trash.moveToFirst();}if(!exists)throw new JSONException("账户资料的账户不存在");ContentValues profile;try{profile=AccountProfiles.values(account,required(item,"account_type"),item.optString("remark",""),item.optString("currency",""),item.optBoolean("include_in_net",true),item.optBoolean("hidden",false),item.optBoolean("auto_hide_zero",false),item.optString("card_number",""));}catch(IllegalArgumentException e){throw new JSONException("账户资料无效："+e.getMessage());}if(db.insertWithOnConflict("account_profiles",null,profile,SQLiteDatabase.CONFLICT_IGNORE)==-1)throw new JSONException("账户资料标识冲突");}
      for(String importedId:importedBillIds){try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{importedId})){if(c.moveToFirst())AccountPosting.validateTransferAccounts(db,new JSONObject(c.getString(0)));}}
      JSONArray creditSettings=root.optJSONArray("account_credit_settings");if(creditSettings!=null)for(int i=0;i<creditSettings.length();i++){JSONObject item=creditSettings.getJSONObject(i);String account=required(item,"account_id");if(!newAccounts.contains(account)&&!newArchivedAccounts.contains(account))continue;boolean exists;try(Cursor live=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{account})){exists=live.moveToFirst();}if(!exists)try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{account})){exists=trash.moveToFirst();}if(!exists)throw new JSONException("信用资料的账户不存在");ContentValues credit;try{credit=AccountCreditSettings.values(account,item.optString("credit_limit",""),item.has("billing_day")?item.getInt("billing_day"):0,item.optString("repay_mode","fixed"),item.has("repay_value")?item.getInt("repay_value"):0,item.optString("expiry_month",""),item.optBoolean("same_day_next",true),item.optBoolean("credit_ranking",true));}catch(IllegalArgumentException e){throw new JSONException("信用账户资料无效："+e.getMessage());}if(db.insertWithOnConflict("account_credit_settings",null,credit,SQLiteDatabase.CONFLICT_IGNORE)==-1)throw new JSONException("信用账户资料标识冲突");}
      JSONArray balanceAlerts=root.optJSONArray("account_balance_alerts");if(balanceAlerts!=null)for(int i=0;i<balanceAlerts.length();i++){JSONObject item=balanceAlerts.getJSONObject(i);String account=required(item,"account_id");if(!newAccounts.contains(account)&&!newArchivedAccounts.contains(account))continue;boolean exists;try(Cursor live=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{account})){exists=live.moveToFirst();}if(!exists)try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{account})){exists=trash.moveToFirst();}if(!exists)throw new JSONException("余额提醒的账户不存在");int enabled=item.getInt("enabled");if(enabled!=0&&enabled!=1)throw new JSONException("余额提醒状态无效");ContentValues alert;try{alert=AccountBalanceAlert.values(account,enabled==1,required(item,"direction"),required(item,"threshold"));}catch(IllegalArgumentException e){throw new JSONException("余额提醒无效："+e.getMessage());}if(db.insertWithOnConflict("account_balance_alerts",null,alert,SQLiteDatabase.CONFLICT_IGNORE)==-1)throw new JSONException("余额提醒标识冲突");}
      JSONArray expiries=root.optJSONArray("account_expiry");if(expiries!=null)for(int i=0;i<expiries.length();i++){JSONObject item=expiries.getJSONObject(i);String account=required(item,"account_id");if(!newAccounts.contains(account)&&!newArchivedAccounts.contains(account))continue;boolean exists;try(Cursor live=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{account})){exists=live.moveToFirst();}if(!exists)try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{account})){exists=trash.moveToFirst();}if(!exists)throw new JSONException("到期提醒的账户不存在");int enabled=item.getInt("enabled");if(enabled!=0&&enabled!=1)throw new JSONException("到期提醒状态无效");ContentValues expiry;try{expiry=AccountExpiry.values(account,enabled==1,item.optString("due_date",""));}catch(IllegalArgumentException e){throw new JSONException("到期提醒无效："+e.getMessage());}if(db.insertWithOnConflict("account_expiry",null,expiry,SQLiteDatabase.CONFLICT_IGNORE)==-1)throw new JSONException("到期提醒标识冲突");}
      JSONArray reconciliations=root.optJSONArray("account_reconciliations");if(reconciliations!=null)for(int i=0;i<reconciliations.length();i++){JSONObject item=reconciliations.getJSONObject(i);String account=required(item,"account_id");if(!newAccounts.contains(account)&&!newArchivedAccounts.contains(account))continue;boolean exists;try(Cursor live=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{account})){exists=live.moveToFirst();}if(!exists)try(Cursor trash=db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?",new String[]{account})){exists=trash.moveToFirst();}if(!exists)throw new JSONException("核对记录的账户不存在");BigDecimal before,after,difference;try{before=new BigDecimal(required(item,"before_balance"));after=new BigDecimal(required(item,"after_balance"));difference=new BigDecimal(required(item,"difference"));if(before.scale()>2||after.scale()>2||difference.scale()>2||after.subtract(before).compareTo(difference)!=0)throw new NumberFormatException();}catch(NumberFormatException e){throw new JSONException("账户核对记录金额无效");}long time=item.getLong("created_at");if(time<=0)throw new JSONException("账户核对记录时间无效");ContentValues value=new ContentValues();value.put("id",required(item,"id"));value.put("account_id",account);value.put("created_at",time);value.put("before_balance",before.toPlainString());value.put("after_balance",after.toPlainString());value.put("difference",difference.toPlainString());if(db.insertWithOnConflict("account_reconciliations",null,value,SQLiteDatabase.CONFLICT_IGNORE)==-1)throw new JSONException("账户核对记录标识冲突");}
      JSONArray budgets=root.optJSONArray("monthly_budgets");if(budgets!=null)for(int i=0;i<budgets.length();i++){JSONObject a=budgets.getJSONObject(i);ContentValues v=new ContentValues();v.put("month",required(a,"month"));v.put("amount",new BigDecimal(required(a,"amount")).toPlainString());db.insertWithOnConflict("monthly_budgets",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      JSONArray recurring=root.optJSONArray("recurring_bills");if(recurring!=null)for(int i=0;i<recurring.length();i++){JSONObject a=recurring.getJSONObject(i);ContentValues v=new ContentValues();v.put("id",required(a,"id"));v.put("name",required(a,"name"));v.put("amount",new BigDecimal(required(a,"amount")).toPlainString());v.put("direction",required(a,"direction"));v.put("category",required(a,"category"));v.put("next_time",a.getLong("next_time"));v.put("interval_months",a.getInt("interval_months"));db.insertWithOnConflict("recurring_bills",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
      java.util.HashSet<String> compatiblePlans=new java.util.HashSet<>();JSONArray plans=root.optJSONArray("installment_plans");if(plans!=null)for(int i=0;i<plans.length();i++){
        JSONObject p=plans.getJSONObject(i);String id=required(p,"id"),name=required(p,"name"),cents=required(p,"total_cents");int count=p.getInt("period_count");long first=p.getLong("first_time");java.math.BigInteger amount=new java.math.BigInteger(cents);if(count<1||count>120||first<=0||amount.compareTo(java.math.BigInteger.valueOf(count))<0)throw new JSONException("分期计划无效");
        ContentValues v=new ContentValues();v.put("id",id);v.put("name",name);v.put("total_cents",cents);v.put("period_count",count);v.put("first_time",first);db.insertWithOnConflict("installment_plans",null,v,SQLiteDatabase.CONFLICT_IGNORE);
        try(Cursor existing=db.rawQuery("SELECT name,total_cents,period_count,first_time FROM installment_plans WHERE id=?",new String[]{id})){if(existing.moveToFirst()&&name.equals(existing.getString(0))&&cents.equals(existing.getString(1))&&count==existing.getInt(2)&&first==existing.getLong(3))compatiblePlans.add(id);}
      }
      JSONArray installments=root.optJSONArray("installment_entries");if(installments!=null)for(int i=0;i<installments.length();i++){
        JSONObject e=installments.getJSONObject(i);String planId=required(e,"plan_id"),billId=required(e,"bill_id");int period=e.getInt("period");if(!compatiblePlans.contains(planId))continue;
        try(Cursor plan=db.rawQuery("SELECT period_count FROM installment_plans WHERE id=?",new String[]{planId})){if(!plan.moveToFirst()||period<1||period>plan.getInt(0))throw new JSONException("分期期数无效");}
        ContentValues v=new ContentValues();v.put("plan_id",planId);v.put("period",period);v.put("bill_id",billId);db.insertWithOnConflict("installment_entries",null,v,SQLiteDatabase.CONFLICT_IGNORE);
      }
      JSONArray expected=root.optJSONArray("expected_income");if(expected!=null)for(int i=0;i<expected.length();i++){JSONObject row=expected.getJSONObject(i);String id=required(row,"id");BigDecimal amount=new BigDecimal(required(row,"amount"));if(amount.signum()<=0||amount.scale()>2)throw new JSONException("预收入金额无效");ContentValues v=new ContentValues();v.put("id",id);v.put("amount",amount.toPlainString());v.put("merchant",row.optString("merchant",""));v.put("remarks",row.optString("remarks",""));v.put("created_at",row.getLong("created_at"));try(Cursor c=db.rawQuery("SELECT 1 FROM bills WHERE id=?",new String[]{id})){if(!c.moveToFirst())db.insertWithOnConflict("expected_income",null,v,SQLiteDatabase.CONFLICT_IGNORE);}}
      PreStore.ensure(db);
      java.util.Set<String> newCreditAccounts=new java.util.HashSet<>(newAccounts);newCreditAccounts.addAll(newArchivedAccounts);CreditOpening.readBackup(db,root,newCreditAccounts);CreditPolicy.readBackup(db,root,newCreditAccounts);CreditClosings.readBackup(db,root,newCreditAccounts);AnnualFeeStore.readBackup(db,root,newCreditAccounts);CreditDueReminders.readBackup(db,root,newCreditAccounts);RecurringStore.readBackup(db,root);RecurringStore.validateBillLinks(db);CreditInstallmentStore.readBackup(db,root,newCreditAccounts);for(String importedId:importedBillIds){try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{importedId})){if(!c.moveToFirst())throw new JSONException("导入账单不存在");validateRefund(db,new JSONObject(c.getString(0)));}}BudgetStore.readBackup(db,root);
      JSONArray tags=root.optJSONArray("tags");if(tags!=null)TagStore.importJson(db,tags);
      JSONArray members=root.optJSONArray("members");if(members!=null)MemberStore.importJson(db,members);
      JSONObject loans=root.optJSONObject("loans");if(loans!=null)LoanStore.importJson(db,loans);
      JSONArray reimbursementBatches=root.optJSONArray("reimbursement_batches");if(reimbursementBatches!=null)ReimbursementStore.importJson(db,reimbursementBatches);
      JSONArray preBills=root.optJSONArray("pre_bills");if(preBills!=null)PreStore.importJson(db,preBills);
      JSONArray books=root.optJSONArray("books");if(books!=null)BookStore.importJson(db,books);
      JSONArray categoryHierarchy=root.optJSONArray("category_hierarchy");if(categoryHierarchy!=null)CategoryManageActivity.importJson(db,categoryHierarchy);
      JSONObject autoCaptureAdvanced=root.optJSONObject("auto_capture_advanced");if(autoCaptureAdvanced!=null)AutoCaptureAdvanced.importJson(context,db,autoCaptureAdvanced);
      JSONObject currencySettings=root.optJSONObject("currency_settings");if(currencySettings!=null)CurrencyStore.importJson(context,db,currencySettings);
      db.setTransactionSuccessful();
      committed=true;
    }finally{db.endTransaction();if(!committed)CurrencyStore.setBaseCurrency(context,previousBaseCurrency);}
    ManualEntrySettings.readBackup(context,root);CommonRemarks.readBackup(context,root);RefundPreferences.readBackup(context,root);
    JSONObject reportSettings=root.optJSONObject("report_settings");if(reportSettings!=null)ReportSettings.importJson(context,reportSettings);
    JSONObject reimbursementSettings=root.optJSONObject("reimbursement_settings");if(reimbursementSettings!=null)ReimbursementSettings.importJson(context,reimbursementSettings);
    JSONObject homeCustomization=root.optJSONObject("home_customization");if(homeCustomization!=null)HomeCustomization.importJson(context,homeCustomization);
    JSONObject displayPreferences=root.optJSONObject("display_preferences");if(displayPreferences!=null)DisplayPreferences.importJson(context,displayPreferences);
    JSONObject budgetRollover=root.optJSONObject("budget_rollover");if(budgetRollover!=null)BudgetRollover.importJson(context,budgetRollover);
    JSONObject widgetDataConfig=root.optJSONObject("widget_data_config");if(widgetDataConfig!=null)WidgetDataConfig.importJson(context,widgetDataConfig);
    JSONObject templates=root.optJSONObject("manual_templates");if(templates!=null){android.content.SharedPreferences prefs=context.getSharedPreferences("manual_templates",0);android.content.SharedPreferences.Editor editor=prefs.edit();java.util.Iterator<String> keys=templates.keys();while(keys.hasNext()){String key=keys.next();if(!prefs.contains(key)){JSONObject t=templates.optJSONObject(key);if(t!=null)editor.putString(key,t.toString());}}editor.apply();}
    if("ledger.db".equals(getDatabaseName()))CreditDueReminders.requestCheck(context);return new int[]{inserted,skipped};
  }
  public JSONObject exportData() throws JSONException {
    BillRecycleBin.ensure(getWritableDatabase());AccountRecycleBin.ensure(getWritableDatabase());AccountReconciliations.ensure(getWritableDatabase());AccountCreditSettings.ensure(getWritableDatabase());AccountProfiles.ensure(getWritableDatabase());AccountTypes.ensure(getWritableDatabase());AccountExpiry.ensure(getWritableDatabase());AccountBalanceAlert.ensure(getWritableDatabase());
    SQLiteDatabase snapshot=getWritableDatabase();BudgetStore.ensure(snapshot);CreditOpening.ensure(snapshot);CreditPolicy.ensure(snapshot);CreditClosings.ensure(snapshot);RecurringStore.ensure(snapshot);CreditInstallmentStore.ensure(snapshot);AnnualFeeStore.ensure(snapshot);CreditDueReminders.ensure(snapshot);ensureAllTables(snapshot);snapshot.beginTransaction();try{
    JSONObject o=new JSONObject();o.put("format","local-ledger-v1");o.put("bills",new JSONArray());o.put("bills_category",new JSONArray());o.put("bills_system_category",new JSONArray());o.put("pending_candidates",new JSONArray());o.put("memories",new JSONArray());o.put("collections",new JSONArray());o.put("category_rules",new JSONArray());
    AccountTypes.writeBackup(snapshot,o);BudgetStore.writeBackup(getWritableDatabase(),o);CreditOpening.writeBackup(snapshot,o);CreditPolicy.writeBackup(snapshot,o);CreditClosings.writeBackup(snapshot,o);AnnualFeeStore.writeBackup(snapshot,o);CreditDueReminders.writeBackup(snapshot,o);RecurringStore.writeBackup(snapshot,o);CreditInstallmentStore.writeBackup(snapshot,o);
    o.put("account_profiles",new JSONArray());try(Cursor c=getReadableDatabase().rawQuery("SELECT account_id,account_type,remark,currency,include_in_net,hidden,auto_hide_zero,card_number FROM account_profiles ORDER BY account_id",null)){while(c.moveToNext()){JSONObject record=new JSONObject();record.put("account_id",c.getString(0));record.put("account_type",c.getString(1));record.put("remark",c.getString(2));record.put("currency",c.getString(3));record.put("include_in_net",c.getInt(4)!=0);record.put("hidden",c.getInt(5)!=0);record.put("auto_hide_zero",c.getInt(6)!=0);record.put("card_number",c.getString(7));o.getJSONArray("account_profiles").put(record);}}
    o.put("account_credit_settings",new JSONArray());try(Cursor c=getReadableDatabase().rawQuery("SELECT account_id,credit_limit,billing_day,repay_mode,repay_value,expiry_month,same_day_next,credit_ranking FROM account_credit_settings ORDER BY account_id",null)){while(c.moveToNext()){JSONObject record=new JSONObject();record.put("account_id",c.getString(0));record.put("credit_limit",c.getString(1));record.put("billing_day",c.getInt(2));record.put("repay_mode",c.getString(3));record.put("repay_value",c.getInt(4));record.put("expiry_month",c.getString(5));record.put("same_day_next",c.getInt(6)!=0);record.put("credit_ranking",c.getInt(7)!=0);o.getJSONArray("account_credit_settings").put(record);}}
    o.put("account_balance_alerts",new JSONArray());try(Cursor c=getReadableDatabase().rawQuery("SELECT account_id,enabled,direction,threshold FROM account_balance_alerts ORDER BY account_id",null)){while(c.moveToNext()){JSONObject record=new JSONObject();record.put("account_id",c.getString(0));record.put("enabled",c.getInt(1));record.put("direction",c.getString(2));record.put("threshold",c.getString(3));o.getJSONArray("account_balance_alerts").put(record);}}
    o.put("account_expiry",new JSONArray());try(Cursor c=getReadableDatabase().rawQuery("SELECT account_id,enabled,due_date FROM account_expiry ORDER BY account_id",null)){while(c.moveToNext()){JSONObject record=new JSONObject();record.put("account_id",c.getString(0));record.put("enabled",c.getInt(1));record.put("due_date",c.getString(2));o.getJSONArray("account_expiry").put(record);}}
    o.put("account_reconciliations",new JSONArray());try(Cursor c=getReadableDatabase().rawQuery("SELECT id,account_id,created_at,before_balance,after_balance,difference FROM account_reconciliations ORDER BY created_at,id",null)){while(c.moveToNext()){JSONObject record=new JSONObject();record.put("id",c.getString(0));record.put("account_id",c.getString(1));record.put("created_at",c.getLong(2));record.put("before_balance",c.getString(3));record.put("after_balance",c.getString(4));record.put("difference",c.getString(5));o.getJSONArray("account_reconciliations").put(record);}}
    o.put("recycled_accounts",new JSONArray());try(Cursor c=getReadableDatabase().rawQuery("SELECT raw,deleted_at FROM recycled_accounts ORDER BY deleted_at DESC",null)){while(c.moveToNext()){JSONObject entry=new JSONObject();entry.put("account",new JSONObject(c.getString(0)));entry.put("deleted_at",c.getLong(1));o.getJSONArray("recycled_accounts").put(entry);}}
    o.put("recycled_bills",new JSONArray());
    try(Cursor c=getReadableDatabase().rawQuery("SELECT raw,deleted_at FROM recycled_bills ORDER BY deleted_at DESC",null)){while(c.moveToNext()){JSONObject item=new JSONObject();item.put("bill",new JSONObject(c.getString(0)));item.put("deleted_at",c.getLong(1));o.getJSONArray("recycled_bills").put(item);}}
    try(Cursor c=getReadableDatabase().rawQuery("SELECT raw FROM bills ORDER BY transaction_time DESC",null)){while(c.moveToNext())o.getJSONArray("bills").put(new JSONObject(c.getString(0)));}
    try(Cursor c=getReadableDatabase().rawQuery("SELECT kind,raw FROM categories",null)){while(c.moveToNext())o.getJSONArray(c.getString(0)).put(new JSONObject(c.getString(1)));}
    try(Cursor c=getReadableDatabase().rawQuery("SELECT id,time,amount,direction,status,source,merchant,category,category_reason,observed_at,order_number,payment_method,possible_duplicate,time_source FROM candidates",null)){while(c.moveToNext()){JSONObject p=new JSONObject();p.put("id",c.getString(0));p.put("time",c.getLong(1));p.put("amount",c.getString(2));p.put("direction",c.getString(3));p.put("status",c.getString(4));p.put("source",c.getString(5));p.put("merchant",c.getString(6));p.put("category",c.getString(7));p.put("category_reason",c.getString(8));p.put("observed_at",c.getLong(9));p.put("order_number",c.getString(10));p.put("payment_method",c.getString(11));p.put("possible_duplicate",c.getString(12));p.put("time_source",c.getString(13));o.getJSONArray("pending_candidates").put(p);}}
    try(Cursor c=getReadableDatabase().rawQuery("SELECT raw FROM memories ORDER BY created_time DESC",null)){while(c.moveToNext())o.getJSONArray("memories").put(new JSONObject(c.getString(0)));}
    try(Cursor c=getReadableDatabase().rawQuery("SELECT raw FROM memory_collections",null)){while(c.moveToNext())o.getJSONArray("collections").put(new JSONObject(c.getString(0)));}
    try(Cursor c=getReadableDatabase().rawQuery("SELECT source,merchant,direction,category FROM category_rules",null)){while(c.moveToNext()){JSONObject r=new JSONObject();r.put("source",c.getString(0));r.put("merchant",c.getString(1));r.put("direction",c.getString(2));r.put("category",c.getString(3));o.getJSONArray("category_rules").put(r);}}
    o.put("asset_accounts",new JSONArray());o.put("monthly_budgets",new JSONArray());o.put("recurring_bills",new JSONArray());o.put("installment_plans",new JSONArray());o.put("installment_entries",new JSONArray());
    for(String table:new String[]{"asset_accounts","monthly_budgets","recurring_bills","installment_plans","installment_entries"})try(Cursor c=getReadableDatabase().rawQuery("SELECT * FROM "+table,null)){while(c.moveToNext()){JSONObject row=new JSONObject();for(int i=0;i<c.getColumnCount();i++){if(c.getType(i)==Cursor.FIELD_TYPE_INTEGER)row.put(c.getColumnName(i),c.getLong(i));else row.put(c.getColumnName(i),c.getString(i));}o.getJSONArray(table).put(row);}}
    JSONArray expected=new JSONArray();try(Cursor c=getReadableDatabase().rawQuery("SELECT id,amount,merchant,remarks,created_at FROM expected_income",null)){while(c.moveToNext()){JSONObject row=new JSONObject();row.put("id",c.getString(0));row.put("amount",c.getString(1));row.put("merchant",c.getString(2));row.put("remarks",c.getString(3));row.put("created_at",c.getLong(4));expected.put(row);}}o.put("expected_income",expected);
    ManualEntrySettings.writeBackup(context,o);CommonRemarks.writeBackup(context,o);RefundPreferences.writeBackup(context,o);
    o.put("tags",TagStore.exportJson(snapshot));
    o.put("members",MemberStore.exportJson(snapshot));
    o.put("loans",LoanStore.exportJson(snapshot));
    o.put("reimbursement_batches",ReimbursementStore.exportJson(snapshot));
    o.put("pre_bills",PreStore.exportJson(snapshot));
    o.put("books",BookStore.exportJson(snapshot));
    o.put("currency_settings",CurrencyStore.exportJson(context,snapshot));
    o.put("category_hierarchy",CategoryManageActivity.exportJson(snapshot));
    o.put("auto_capture_advanced",AutoCaptureAdvanced.exportJson(context,snapshot));
    o.put("report_settings",ReportSettings.exportJson(context));
    o.put("reimbursement_settings",ReimbursementSettings.exportJson(context));
    o.put("home_customization",HomeCustomization.exportJson(context));
    o.put("display_preferences",DisplayPreferences.exportJson(context));
    o.put("budget_rollover",BudgetRollover.exportJson(context));
    o.put("widget_data_config",WidgetDataConfig.exportJson(context));
    JSONObject templates=new JSONObject();for(java.util.Map.Entry<String,?> entry:context.getSharedPreferences("manual_templates",0).getAll().entrySet())if(entry.getValue() instanceof String)try{templates.put(entry.getKey(),new JSONObject((String)entry.getValue()));}catch(JSONException ignored){}o.put("manual_templates",templates);
    snapshot.setTransactionSuccessful();return o;
    }finally{snapshot.endTransaction();}
  }
  public String candidate(String amount,String direction,String status,String source,String merchant,AutoCategory.Suggestion suggestion){return candidateInternal(amount,direction,status,source,merchant,suggestion,System.currentTimeMillis(),"","",false,false);}
  public String pageCandidate(AlipayPageParser.Result r,AutoCategory.Suggestion suggestion){return candidateInternal(r.amount,r.direction,r.status,"支付宝",r.merchant,suggestion,r.transactionTime,r.orderNumber,r.paymentMethod,true,true);}
  public String wechatCandidate(WechatPaymentParser.Result r,AutoCategory.Suggestion suggestion){return candidateInternal(r.amount,r.direction,r.status,"微信",r.merchant,suggestion,r.transactionTime>0?r.transactionTime:System.currentTimeMillis(),r.orderNumber,r.paymentMethod,r.explicitTime||!r.orderNumber.isEmpty(),r.explicitTime);}
  public String shoppingCandidate(ShoppingPaymentParser.Result r,AutoCategory.Suggestion suggestion){return candidateInternal(r.amount,"expenses","支付成功",r.source,r.merchant,suggestion,r.time,r.order,r.paymentMethod,true,r.explicitTime); }
  private String candidateInternal(String amount,String direction,String status,String source,String merchant,AutoCategory.Suggestion suggestion,long transactionTime,String order,String paymentMethod,boolean page,boolean explicitTime){
    BigDecimal parsedAmount=MoneyValues.parse(amount,false);
    String normalizedAmount=parsedAmount.setScale(2,RoundingMode.UNNECESSARY).toPlainString();
    long now=System.currentTimeMillis();SQLiteDatabase db=getWritableDatabase();merchant=merchant==null?"":merchant;order=order==null?"":order;paymentMethod=paymentMethod==null?"":paymentMethod;
    boolean ownTx=!db.inTransaction();
    if(ownTx)db.beginTransaction();
    try{
      if(!order.isEmpty()){
        try(Cursor c=db.rawQuery("SELECT 1 FROM candidates WHERE source=? AND order_number=? LIMIT 1",new String[]{source,order})){if(c.moveToFirst())return null;}
        try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE raw LIKE ?",new String[]{"%"+order+"%"})){while(c.moveToNext())try{JSONObject b=new JSONObject(c.getString(0));if(source.equals(b.optString("paymentSource"))&&(order.equals(b.optString("orderNumber"))||order.equals(b.optString("order_number"))||order.equals(b.optString("transactionId"))))return null;}catch(JSONException ignored){}}
      }
      if(!page){try(Cursor c=db.rawQuery("SELECT 1 FROM candidates WHERE amount=? AND direction=? AND status=? AND source=? AND observed_at>? LIMIT 1",new String[]{normalizedAmount,direction,status,source,Long.toString(now-5000)})){if(c.moveToFirst())return null;}}
      else if(order.isEmpty()){try(Cursor c=db.rawQuery("SELECT 1 FROM candidates WHERE amount=? AND direction=? AND source=? AND time=? AND merchant=? AND order_number='' AND observed_at>? LIMIT 1",new String[]{normalizedAmount,direction,source,Long.toString(transactionTime),merchant,Long.toString(now-5000)})){if(c.moveToFirst())return null;}}
      String duplicate="";
      {try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE transaction_time BETWEEN ? AND ?",new String[]{Long.toString(transactionTime-120000),Long.toString(transactionTime+120000)})){while(c.moveToNext())try{JSONObject b=new JSONObject(c.getString(0));if(direction.equals(b.optString("transactionType"))&&parsedAmount.compareTo(new BigDecimal(b.optString("amount")))==0){duplicate="已有同金额、方向和接近时间的账单，请核对";break;}}catch(Exception ignored){}}
        if(duplicate.isEmpty())try(Cursor c=db.rawQuery("SELECT amount FROM candidates WHERE direction=? AND time BETWEEN ? AND ?",new String[]{direction,Long.toString(transactionTime-120000),Long.toString(transactionTime+120000)})){while(c.moveToNext())try{if(parsedAmount.compareTo(new BigDecimal(c.getString(0)))==0){duplicate="待确认列表中有相似记录，请核对";break;}}catch(Exception ignored){}}
      }
      String classified=suggestion!=null?suggestion.category:"other",why=suggestion!=null?suggestion.reason:"";
      if(!merchant.isEmpty()&&(status==null||!status.contains("退款"))){
        boolean ruleMatched=false;
        try(Cursor rule=db.rawQuery("SELECT category FROM category_rules WHERE source=? AND merchant=? AND direction=?",new String[]{source,merchant,direction})){if(rule.moveToFirst()){classified=rule.getString(0);why="根据你保存的商户分类规则";ruleMatched=true;}}
        if(!ruleMatched)try(Cursor rule=db.rawQuery("SELECT category FROM category_rules WHERE merchant=? AND direction=? LIMIT 1",new String[]{merchant,direction})){if(rule.moveToFirst()){classified=rule.getString(0);why="根据你保存的商户分类规则";ruleMatched=true;}}
        if(!ruleMatched&&("other".equals(classified)||classified==null||classified.isEmpty())){
          String learned=learnCategoryFromHistory(db,merchant,direction);
          if(!learned.isEmpty()){classified=learned;why="根据历史同商户账单习惯推荐";}
        }
      }
      if("other".equals(classified)||classified==null||classified.isEmpty()){
        String defCat=AutoCaptureAdvanced.getDefaultCategory(context,source,direction);
        if(defCat!=null&&!defCat.isEmpty()){
          classified=defCat;
          why=(why!=null&&!why.isEmpty())?why+"（已应用默认分类）":"已应用来源默认分类";
        }
      }
      String candidateId=UUID.randomUUID().toString();ContentValues v=new ContentValues();v.put("id",candidateId);v.put("time",transactionTime);v.put("observed_at",now);v.put("amount",normalizedAmount);v.put("direction",direction);v.put("status",status);v.put("source",source);v.put("merchant",merchant);v.put("category",classified);v.put("category_reason",why);v.put("order_number",order);v.put("payment_method",paymentMethod);v.put("possible_duplicate",duplicate);v.put("time_source",explicitTime?"transaction":"recognized");db.insertOrThrow("candidates",null,v);
      if(ownTx)db.setTransactionSuccessful();
      return candidateId;
    }finally{if(ownTx)db.endTransaction();}
  }
  private static String learnCategoryFromHistory(SQLiteDatabase db,String merchant,String direction){
    if(db==null||merchant==null||merchant.isEmpty())return "";
    java.util.Map<String,CategoryStore.Category> validCats=CategoryStore.byId(db);
    java.util.HashMap<String,Integer> counts=new java.util.HashMap<>();
    try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE raw LIKE ? ORDER BY transaction_time DESC LIMIT 200",new String[]{"%"+merchant+"%"})){
      while(c.moveToNext()){
        try{
          JSONObject b=new JSONObject(c.getString(0));
          if(!direction.equals(b.optString("transactionType")))continue;
          if(!merchant.equals(b.optString("merchant_name","").trim()))continue;
          String cat=b.optString("category","").trim();
          if(cat.isEmpty()||"other".equals(cat))continue;
          CategoryStore.Category obj=validCats.get(cat);
          if(obj!=null&&obj.matchesDirection(direction)){
            counts.put(cat,counts.getOrDefault(cat,0)+1);
          }
        }catch(Exception ignored){}
      }
    }catch(Exception ignored){}
    String best="";int bestCount=0;
    for(java.util.Map.Entry<String,Integer> e:counts.entrySet()){
      if(e.getValue()>bestCount){bestCount=e.getValue();best=e.getKey();}
    }
    return best;
  }
  public void confirm(String id,String selectedCategory,boolean remember) throws JSONException {
    confirm(id,selectedCategory,remember,"","",false);
  }
  public void confirm(String id,String selectedCategory,boolean remember,String accountId,String remarks,boolean rememberAccount) throws JSONException {
    if(id==null||id.trim().isEmpty())return;
    String trimmedCategory=selectedCategory==null?"":selectedCategory.trim();
    String resolvedCategory=trimmedCategory.isEmpty()?"other":trimmedCategory;
    String cleanAccountId=accountId==null?"":accountId.trim();
    String cleanRemarks=remarks==null?"":remarks.trim();
    SQLiteDatabase db=getWritableDatabase();boolean ownTx=!db.inTransaction();
    java.util.Map<String,BigDecimal> accountChanges=java.util.Collections.emptyMap();
    String paymentMethod="";
    if(ownTx)db.beginTransaction();
    try(Cursor c=db.rawQuery("SELECT time,amount,direction,status,source,merchant,order_number,payment_method FROM candidates WHERE id=?",new String[]{id})){
      if(!c.moveToFirst())return;
      BookStore.Book activeBook=BookStore.getActiveBook(context,db);
      String resolvedBookId=(activeBook!=null&&!activeBook.id.isEmpty())?activeBook.id:BookStore.DEFAULT_BOOK_ID;
      String amountText;try{amountText=MoneyValues.parse(c.getString(1),false).setScale(2,RoundingMode.UNNECESSARY).toPlainString();}catch(IllegalArgumentException e){throw new JSONException("无效金额："+e.getMessage());}
      paymentMethod=c.getString(7)==null?"":c.getString(7);
      JSONObject b=new JSONObject();b.put("billId",id);b.put("transactionTime",c.getLong(0));b.put("amount",amountText);b.put("transactionType",c.getString(2));b.put("transactionStatus",c.getString(3));b.put("paymentSource",c.getString(4));b.put("category",resolvedCategory);b.put("merchant_name",c.getString(5));b.put("orderNumber",c.getString(6));b.put("paymentMethod",paymentMethod);b.put("bookId",resolvedBookId);b.put("currency","CNY");b.put("type","auto_bill");b.put("isDuplicate",false);
      if(!cleanRemarks.isEmpty())b.put("remarks",cleanRemarks);
      if(!cleanAccountId.isEmpty()){
        b.put("accountId",cleanAccountId);
        b.put("accountPostingVersion",1);
      }
      ContentValues v=new ContentValues();v.put("id",id);v.put("transaction_time",c.getLong(0));v.put("raw",b.toString());db.insertOrThrow("bills",null,v);
      if(AccountPosting.linked(b))accountChanges=AccountPosting.applyChange(db,null,b);
      if(remember&&!c.getString(5).isEmpty()&&!trimmedCategory.isEmpty()){ContentValues rule=new ContentValues();rule.put("source",c.getString(4));rule.put("merchant",c.getString(5));rule.put("direction",c.getString(2));rule.put("category",trimmedCategory);db.insertWithOnConflict("category_rules",null,rule,SQLiteDatabase.CONFLICT_REPLACE);}
      db.delete("candidates","id=?",new String[]{id});
      if(ownTx)db.setTransactionSuccessful();
    }finally{if(ownTx)db.endTransaction();}
    if(rememberAccount&&!paymentMethod.isEmpty()&&!cleanAccountId.isEmpty()){
      BillImportMapper.setAccountMapping(context,paymentMethod,cleanAccountId);
    }
    if(!accountChanges.isEmpty())notifyAccountChange(db,accountChanges);
  }
}

