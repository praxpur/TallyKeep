package cn.localledger.app;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.json.*;

/** Only descriptive fields may change outside the installment workflow. */
final class InstallmentMetadata {
  private static final Set<String> EDITABLE = new HashSet<>(Arrays.asList(
      "category", "merchant_name", "product_name", "remarks", "isDuplicate",
      "location", "imageAttachments"));
  private InstallmentMetadata() {}

  static void validate(JSONObject before, JSONObject after) throws JSONException {
    if (before.optString("creditInstallmentId", "").isEmpty())
      throw new JSONException("这不是分期生成明细");
    JSONObject fixedBefore = new JSONObject(before.toString());
    JSONObject fixedAfter = new JSONObject(after.toString());
    for (String key : EDITABLE) {
      fixedBefore.remove(key);
      fixedAfter.remove(key);
    }
    try {
      if (!CreditInstallmentStore.jsonEqual(fixedBefore, fixedAfter))
        throw new JSONException("分期金额、时间、账户和期次只能通过分期管理调整");
    } catch (JSONException e) { throw e;
    } catch (Exception e) { throw new JSONException("分期字段校验失败：" + e.getMessage()); }
    for (String key : new String[]{"category", "merchant_name", "product_name", "remarks", "location"}) {
      if (after.has(key) && (!(after.opt(key) instanceof String) || after.getString(key).length() > 10000))
        throw new JSONException("分期描述字段格式无效：" + key);
    }
    if (after.has("isDuplicate") && !(after.opt("isDuplicate") instanceof Boolean))
      throw new JSONException("重复标记必须为布尔值");
    if (after.has("imageAttachments")) {
      JSONArray images = after.optJSONArray("imageAttachments");
      if (images == null || images.length() > 100) throw new JSONException("图片附件列表无效或超过100张");
      for (int i = 0; i < images.length(); i++)
        if (!(images.opt(i) instanceof String) || images.getString(i).trim().isEmpty() || images.getString(i).length() > 8192)
          throw new JSONException("图片附件地址无效");
    }
  }
}
