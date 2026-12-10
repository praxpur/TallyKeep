package cn.localledger.app;

import android.content.Context;
import android.os.Bundle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import org.json.*;

/** Explicit device migration modes. Validation uses a separate named database. */
final class MigrationDeviceChecks {
  static Bundle run(Context context,String mode)throws Exception {
    Bundle result=new Bundle();
    if(mode.equals("migration-export")||mode.equals("migration-after")){
      JSONObject root;try(Ledger ledger=new Ledger(context)){root=ledger.exportData();}
      String name=mode.equals("migration-export")?"migration-before.json":"migration-after.json";
      Files.write(new File(context.getFilesDir(),name).toPath(),root.toString().getBytes(StandardCharsets.UTF_8));summary(result,root);result.putString("file",name);return result;
    }
    JSONObject root=new JSONObject(new String(Files.readAllBytes(new File(context.getFilesDir(),"migration-source.json").toPath()),StandardCharsets.UTF_8));
    if(mode.equals("migration-validate")){
      String name="pixel-migration-validation.db";context.deleteDatabase(name);
      try{
        JSONObject actual;try(Ledger ledger=new Ledger(context,name)){int[] counts=ledger.importData(root);result.putInt("inserted",counts[0]);result.putInt("skipped",counts[1]);actual=ledger.exportData();}
        verify(root,actual);summary(result,actual);result.putString("result","VALIDATED in isolated database; original record fields preserved");return result;
      }finally{context.deleteDatabase(name);}
    }
    if(!mode.equals("migration-import"))throw new IllegalArgumentException("Unknown migration mode");
    File backup=new File(context.getFilesDir(),"migration-before.json");if(!backup.isFile()||backup.length()==0)throw new IllegalStateException("Export current device backup before importing");
    JSONObject actual;try(Ledger ledger=new Ledger(context)){int[] counts=ledger.importData(root);result.putInt("inserted",counts[0]);result.putInt("skipped",counts[1]);actual=ledger.exportData();}
    verify(root,actual);Files.write(new File(context.getFilesDir(),"migration-after.json").toPath(),actual.toString().getBytes(StandardCharsets.UTF_8));summary(result,actual);result.putString("result","IMPORTED; original record fields verified");return result;
  }
  private static void summary(Bundle result,JSONObject root)throws Exception{
    for(String key:new String[]{"bills","bills_category","bills_system_category","memories","collections","asset_accounts"}){JSONArray array=root.optJSONArray(key);result.putInt(key,array==null?0:array.length());}
  }
  private static void verify(JSONObject source,JSONObject actual)throws Exception{
    for(String key:new String[]{"bills","bills_category","bills_system_category","memories","collections"}){
      JSONArray expected=source.optJSONArray(key);if(expected==null)continue;JSONArray received=actual.getJSONArray(key);
      String id=key.equals("bills")?"billId":key.equals("memories")?"memoryId":key.equals("collections")?"collectionId":"categoryId";
      HashMap<String,JSONObject> index=new HashMap<>();for(int i=0;i<received.length();i++){JSONObject row=received.getJSONObject(i);index.put(row.getString(id),row);}
      for(int i=0;i<expected.length();i++){JSONObject row=expected.getJSONObject(i),saved=index.get(row.getString(id));if(saved==null||!CreditInstallmentStore.jsonEqual(row,saved))throw new IllegalStateException("Missing or conflicting migrated "+key+" ID "+row.getString(id));}
    }
  }
}
