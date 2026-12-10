package cn.localledger.app;

import static org.junit.Assert.*;
import android.content.Context;
import android.database.Cursor;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
public class LedgerIsolationTest {
  private Context context;
  private Ledger ledger;
  private final String database="ledger-test-isolated.db";
  private JSONObject bill(String id,String type,String amount) throws Exception {
    return new JSONObject().put("billId",id).put("transactionType",type)
        .put("transactionTime",1700000000000L).put("amount",amount);
  }
  private void add(JSONObject... bills) throws Exception {
    JSONArray records=new JSONArray();for(JSONObject bill:bills)records.put(bill);
    ledger.importData(new JSONObject().put("bills",records));
  }
  private String raw(String id) throws Exception {
    try(Cursor c=ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{id})){
      assertTrue(c.moveToFirst());return c.getString(0);
    }
  }
  @Before public void setUp(){context=RuntimeEnvironment.getApplication();context.deleteDatabase(database);ledger=new Ledger(context,database);}
  @After public void tearDown(){if(ledger!=null)ledger.close();context.deleteDatabase(database);}
  @Test public void duplicateImportAndFailedBatchPreserveExistingBills() throws Exception {
    JSONObject original=bill("a","expenses","100.00").put("unknownField","retain");add(original);add(original);
    assertEquals(1,ledger.exportData().getJSONArray("bills").length());
    try{add(bill("b","expenses","5.00"),new JSONObject().put("billId","broken"));fail("malformed batch must fail");}catch(org.json.JSONException expected){}
    assertEquals(1,ledger.exportData().getJSONArray("bills").length());
    assertEquals("retain",new JSONObject(raw("a")).getString("unknownField"));
  }
  @Test public void linkedRefundPreventsInvalidOriginalEditsAndDeletion() throws Exception {
    JSONObject original=bill("parent","expenses","100.00");JSONObject refund=bill("refund","income","40.00").put("refundOf","parent");add(original,refund);
    try{ledger.updateBill(new JSONObject(original.toString()).put("amount","39.99"));fail("original below refunded amount must fail");}catch(org.json.JSONException expected){}
    try{ledger.updateBill(new JSONObject(original.toString()).put("transactionType","income"));fail("direction change must fail");}catch(org.json.JSONException expected){}
    try{ledger.updateBill(new JSONObject(refund.toString()).put("amount","100.01"));fail("refund over original must fail");}catch(org.json.JSONException expected){}
    assertEquals("100.00",new JSONObject(raw("parent")).getString("amount"));
    assertEquals("40.00",new JSONObject(raw("refund")).getString("amount"));
    assertFalse(ledger.deleteBill("parent"));
  }
  @Test public void incomeRefundLifecycleRejectsOverageRelinkAndNestedRefunds() throws Exception {
    JSONObject parent=bill("income-parent","income","100.00"),refund=bill("income-refund","expenses","30.00").put("refundOf","income-parent");add(parent,refund);
    assertEquals("expenses",new JSONObject(raw("income-refund")).getString("transactionType"));
    try{ledger.updateBill(new JSONObject(refund.toString()).put("amount","100.01"));fail("income refund overage must fail");}catch(org.json.JSONException expected){}
    try{JSONObject detached=new JSONObject(refund.toString());detached.remove("refundOf");ledger.updateBill(detached);fail("removing refund reference must fail");}catch(org.json.JSONException expected){}
    try{add(bill("nested","income","1.00").put("refundOf","income-refund"));fail("nested refund must fail");}catch(org.json.JSONException expected){}
    assertFalse(ledger.deleteBill("income-parent"));
    assertEquals(2,ledger.exportData().getJSONArray("bills").length());
  }
  @Test public void zeroRefundAndWrongDirectionImportsRollBack() throws Exception {
    JSONObject parent=bill("parent","income","100.00");add(parent);
    try{add(bill("zero","expenses","0.00").put("refundOf","parent"));fail("zero refund must fail");}catch(org.json.JSONException expected){}
    try{add(bill("wrong","income","10.00").put("refundOf","parent"));fail("refund cash direction must reverse parent");}catch(org.json.JSONException expected){}
    assertEquals(1,ledger.exportData().getJSONArray("bills").length());
  }
  @Test public void mainActivityCanInitializeOnEmptyTestDatabase(){
    MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();
    assertNotNull(activity.findViewById(android.R.id.content));
    activity.finish();
  }
}

