package com.dsfish.bilitv.api;

import android.text.TextUtils;
import com.dsfish.bilitv.util.Diag;
import com.dsfish.bilitv.util.Sp;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static com.dsfish.bilitv.api.BiliApi.API;
import static com.dsfish.bilitv.api.BiliApi.REF_WWW;

final class BiliRequest {

    /** 获取 mixinKey（缓存 1 小时，密钥每日更替） */
    static String mixinKey() throws Exception {
        long saved = Sp.getLong("wbi_time", 0);
        String mk = Sp.get("wbi_mixin", "");
        if (!TextUtils.isEmpty(mk) && System.currentTimeMillis() - saved < 3600_000L) {
            return mk;
        }
        String json = Http.get(API + "/x/web-interface/nav", REF_WWW);
        JSONObject o = new JSONObject(json);
        JSONObject data = o.optJSONObject("data");
        if (data == null) throw new Exception("nav 无数据");
        JSONObject wbi = data.optJSONObject("wbi_img");
        if (wbi == null) throw new Exception("nav 无 wbi_img");
        String imgKey = fileName(wbi.optString("img_url"));
        String subKey = fileName(wbi.optString("sub_url"));
        String key = Wbi.mixinKey(imgKey, subKey);
        Sp.put("wbi_mixin", key);
        Sp.putLong("wbi_time", System.currentTimeMillis());
        return key;
    }

    static String fileName(String url) {
        String s = url;
        int i = s.lastIndexOf('/');
        if (i >= 0) s = s.substring(i + 1);
        int d = s.indexOf('.');
        if (d >= 0) s = s.substring(0, d);
        return s;
    }

    static String signedUrl(String base, Map<String, String> params) throws Exception {
        return base + "?" + Wbi.sign(params, mixinKey());
    }

    static JSONObject getJson(String url, String ref) throws Exception {
        try {
            String s = Http.get(url, ref);
            JSONObject o = new JSONObject(s);
            int code = o.optInt("code");
            if (code != 0) {
                throw new Exception(o.optString("message", "接口错误 " + code));
            }
            return o;
        } catch (Exception e) {
            Diag.recordApiError(Diag.apiLabel(url), e);
            throw e;
        }
    }

    // ---------- B 站 App 端接口签名（piliplus 同款，web 端接口被 -352 风控时用它） ----------

    static final String APP_KEY = "dfca71928277209b";
    static final String APP_SEC = "b5475a8825547a4fc26c7d518eaaa02e";

    /** 参数按 key 排序拼接 + appsec 取 MD5，加 sign 后返回完整 query */
    static String appSign(Map<String, String> params) {
        params.put("appkey", APP_KEY);
        params.put("ts", String.valueOf(System.currentTimeMillis() / 1000L));
        List<String> keys = new ArrayList<>(params.keySet());
        java.util.Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        try {
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                if (i > 0) sb.append('&');
                sb.append(java.net.URLEncoder.encode(k, "UTF-8"))
                        .append('=')
                        .append(java.net.URLEncoder.encode(params.get(k), "UTF-8"));
            }
        } catch (Exception e) {
            // UTF-8 不会抛
        }
        String sign = md5Hex(sb.toString() + APP_SEC);
        params.put("sign", sign);
        return sb.toString() + "&sign=" + sign;
    }

    static String md5Hex(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] b = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** App 接口公共参数 */
    static Map<String, String> appCommon() {
        Map<String, String> p = new HashMap<>();
        p.put("actionKey", "appkey");
        p.put("build", "8430300");
        p.put("channel", "master");
        p.put("version", "8.43.0");
        p.put("c_locale", "zh_CN");
        p.put("s_locale", "zh_CN");
        p.put("device", "android");
        p.put("mobi_app", "android");
        p.put("platform", "android");
        p.put("disable_rcmd", "0");
        return p;
    }

    static String cookieValue(String name) {
        String cookies = Sp.get("cookie", "");
        for (String c : cookies.split(";")) {
            String t = c.trim();
            if (t.startsWith(name + "=")) return t.substring(name.length() + 1);
        }
        return "";
    }

}
