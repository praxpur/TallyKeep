package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.HashSet;
import org.json.*;

/** User-maintained remark presets, independent of historical financial records. */
final class CommonRemarks {
  private static final String KEY="common_remarks";
  private CommonRemarks() {}
  private static SharedPreferences prefs(Context context){return context.getSharedPreferences(KEY,0);}
  private static ArrayList<String> values(JSONArray array)throws JSONException {
    if(array.length()>100)throw new JSONException("常用备注最多100条");
    ArrayList<String> items=new ArrayList<>();HashSet<String> seen=new HashSet<>();
    for(int i=0;i<array.length();i++){
      if(!(array.opt(i) instanceof String))throw new JSONException("常用备注须为文字");
      String item=array.getString(i);if(item.trim().isEmpty()||item.length()>300||!seen.add(item))throw new JSONException("常用备注为空、重复或超过300字");
      items.add(item);
    }return items;
  }
  private static void save(Activity activity,String expected,ArrayList<String> items)throws Exception {
    values(new JSONArray(items));SharedPreferences pref=prefs(activity);
    if(!expected.equals(pref.getString("items","[]")))throw new IllegalStateException("常用备注已变化，请重新打开");
    if(!pref.edit().putString("items",new JSONArray(items).toString()).commit())throw new IllegalStateException("备注保存失败");
  }
  static void choose(Activity activity,EditText target) {
    try{
      ArrayList<String> items=values(new JSONArray(prefs(activity).getString("items","[]")));
      if(items.isEmpty()){showDialog(activity, new MaterialAlertDialogBuilder(activity).setTitle("常用备注").setMessage("暂未设置常用备注")
          .setPositiveButton("新增",(d,w)->manage(activity)).setNegativeButton("关闭",null), false);return;}
      showDialog(activity, new MaterialAlertDialogBuilder(activity).setTitle("选择常用备注").setItems(items.toArray(new String[0]),(d,i)->{
        String selected=items.get(i);
        if(target.getText().toString().trim().isEmpty()){target.setText(selected);target.setSelection(target.length());}
        else showDialog(activity, new MaterialAlertDialogBuilder(activity).setTitle("填入常用备注").setMessage(selected)
            .setPositiveButton("追加",(dialog,w)->{target.append(" "+selected);target.setSelection(target.length());})
            .setNeutralButton("替换",(dialog,w)->{target.setText(selected);target.setSelection(target.length());})
            .setNegativeButton("取消",null), false);
      }).setNeutralButton("管理",(d,w)->manage(activity)).setNegativeButton("取消",null), false);
    }catch(Exception e){error(activity,e);}
  }
  static void manage(Activity activity) {
    try{
      String raw=prefs(activity).getString("items","[]");ArrayList<String> items=values(new JSONArray(raw));
      MaterialAlertDialogBuilder dialog=new MaterialAlertDialogBuilder(activity).setTitle("常用备注")
          .setPositiveButton("新增",(d,w)->edit(activity,raw,items,-1)).setNegativeButton("关闭",null);
      if(items.isEmpty())dialog.setMessage("暂未设置常用备注");
      else dialog.setItems(items.toArray(new String[0]),(d,index)->showDialog(activity, new MaterialAlertDialogBuilder(activity).setTitle(items.get(index))
          .setItems(new String[]{"编辑","上移","下移","删除"},(action,which)->{
            if(which==0){edit(activity,raw,items,index);return;}
            if(which==3){showDialog(activity, new MaterialAlertDialogBuilder(activity).setMessage("删除这条常用备注？已有账单备注不会改变。")
                .setNegativeButton("取消",null).setPositiveButton("删除",(confirm,w)->{try{items.remove(index);save(activity,raw,items);manage(activity);}catch(Exception e){error(activity,e);}}), true);return;}
            int next=which==1?index-1:index+1;if(next<0||next>=items.size()){manage(activity);return;}
            try{java.util.Collections.swap(items,index,next);save(activity,raw,items);manage(activity);}catch(Exception e){error(activity,e);}
          }).setNegativeButton("取消",null), false));showDialog(activity, dialog, false);
    }catch(Exception e){error(activity,e);}
  }
  private static void edit(Activity activity,String raw,ArrayList<String> items,int index) {
    SettingsUi ui=SettingsUi.create(activity);
    LinearLayout form=ui.col();
    ui.pad(form,20,8,20,4);
    EditText input=new EditText(activity);input.setHint("输入常用备注，最多300字");if(index>=0)input.setText(items.get(index));
    input.setTextSize(15f);
    BudgetUiKit.styleEditText(input,ui);
    form.addView(input,new LinearLayout.LayoutParams(-1,-2));
    AlertDialog dialog=new MaterialAlertDialogBuilder(activity).setTitle(index<0?"新增常用备注":"编辑常用备注")
        .setView(form).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
    dialog.setOnShowListener(v->{
      tintButtons(dialog,ui,false);
      Button pos=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
      if(pos!=null)pos.setOnClickListener(w->{try{
        String value=input.getText().toString().trim();ArrayList<String> updated=new ArrayList<>(items);
        if(index<0)updated.add(value);else updated.set(index,value);save(activity,raw,updated);dialog.dismiss();manage(activity);
      }catch(Exception e){input.setError(e.getMessage());}});
    });dialog.show();
  }
  static void validateBackup(JSONObject root)throws JSONException {
    if(!root.has(KEY))return;JSONArray items=root.optJSONArray(KEY);if(items==null)throw new JSONException("常用备注备份须为列表");values(items);
  }
  static void writeBackup(Context context,JSONObject root)throws JSONException {
    JSONArray items=new JSONArray(prefs(context).getString("items","[]"));values(items);root.put(KEY,items);
  }
  static void readBackup(Context context,JSONObject root) {
    JSONArray items=root.optJSONArray(KEY);if(items!=null&&!prefs(context).contains("items"))prefs(context).edit().putString("items",items.toString()).apply();
  }
  private static void error(Activity activity,Exception error){Toast.makeText(activity,error.getMessage(),Toast.LENGTH_LONG).show();}
  private static void showDialog(Activity activity,MaterialAlertDialogBuilder builder,boolean positiveDestructive){
    SettingsUi ui=SettingsUi.create(activity);
    AlertDialog dialog=builder.create();
    dialog.setOnShowListener(d->tintButtons(dialog,ui,positiveDestructive));
    dialog.show();
  }
  private static void tintButtons(AlertDialog dialog,SettingsUi ui,boolean positiveDestructive){
    Button pos=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
    if(pos!=null)pos.setTextColor(positiveDestructive?BudgetUiKit.errorColor(ui):ui.accent);
    Button neg=dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
    if(neg!=null)neg.setTextColor(ui.muted);
    Button neu=dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
    if(neu!=null)neu.setTextColor(ui.accent);
  }
}
