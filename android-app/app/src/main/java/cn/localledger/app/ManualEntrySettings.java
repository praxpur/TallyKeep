package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.LinearLayout;
import com.google.android.material.materialswitch.MaterialSwitch;
import org.json.*;

/** Explicit reset preferences for the manual editor's save-and-continue action. */
final class ManualEntrySettings {
  private static final String PREFS="manual_entry_settings";
  private static final String[] KEYS={"amount","remarks","merchant","category","accounts","datetime"};
  private static final String[] LABELS={"金额","备注","商户","分类","付款／收款及转账账户","日期和时间"};
  private ManualEntrySettings() {}
  static boolean reset(Context context,String key) {
    boolean initial=key.equals("amount")||key.equals("remarks")||key.equals("merchant");
    return context.getSharedPreferences(PREFS,0).getBoolean(key,initial);
  }
  static void show(Activity activity) {
    SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_MANUAL_ENTRY);
  }
  static void renderPage(Activity activity, SettingsUi ui, LinearLayout body) {
    body.addView(ui.infoCard(
        R.drawable.setting_ref_ic_pencil_outline,
        "再记重置项",
        "选择使用“再记”后需要清空或恢复默认值的数据；未勾选的内容保留到下一笔。"));
    body.addView(ui.sectionTitle("重置字段"));
    MaterialSwitch[] switches=new MaterialSwitch[KEYS.length];
    LinearLayout group=ui.col();
    for(int i=0;i<KEYS.length;i++){
      int mode=KEYS.length==1?3:(i==0?0:(i==KEYS.length-1?2:1));
      switches[i]=ui.switchRow(group,LABELS[i],null,reset(activity,KEYS[i]),mode);
      if(i<KEYS.length-1)ui.gap(group,2);
    }
    body.addView(group);

    body.addView(ui.sectionTitle("常用备注"));
    body.addView(ui.segmentedAction(
        R.drawable.setting_ref_ic_information_outline,
        "管理常用备注",
        "新增、编辑或调整手动记账常用备注顺序",
        3,
        ()->CommonRemarks.manage(activity)));

    ui.gap(body,20);
    body.addView(ui.primaryButton("保存",()->{
      SharedPreferences.Editor editor=activity.getSharedPreferences(PREFS,0).edit();
      for(int i=0;i<KEYS.length;i++)editor.putBoolean(KEYS[i],switches[i].isChecked());
      editor.apply();
      activity.finish();
    }),new LinearLayout.LayoutParams(-1,-2));
  }
  static void writeBackup(Context context,JSONObject root)throws JSONException {
    JSONObject values=new JSONObject();for(String key:KEYS)values.put(key,reset(context,key));root.put(PREFS,values);
  }
  static void validateBackup(JSONObject root)throws JSONException {
    if(!root.has(PREFS))return;JSONObject values=root.optJSONObject(PREFS);
    if(values==null)throw new JSONException("记账选项备份须为对象");
    for(String key:KEYS)if(values.has(key)&&!(values.opt(key) instanceof Boolean))throw new JSONException("记账选项须为布尔值："+key);
  }
  static void readBackup(Context context,JSONObject root) {
    JSONObject values=root.optJSONObject(PREFS);if(values==null)return;
    SharedPreferences prefs=context.getSharedPreferences(PREFS,0);SharedPreferences.Editor editor=prefs.edit();
    for(String key:KEYS)if(values.has(key)&&!prefs.contains(key))editor.putBoolean(key,values.optBoolean(key));editor.apply();
  }
}
