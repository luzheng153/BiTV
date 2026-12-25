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
            JSONObject o = new JSONObject(Http.get(url, ref));
            return checkJson(o);
        } catch (Exception e) {
            Diag.recordApiError(Diag.apiLabel(url), e);
            com.dsfish.bilitv.AppLog.w("BiliTV", "api fail " + Diag.apiLabel(url) + ": " + e.getMessage());
            throw e;
        }
    }

    /**
     * WBI 签名接口请求：遇到 -352（签名失效 / 密钥轮换）时清掉 wbi_mixin 缓存、
     * 重新拉 nav 拿密钥并重签重试一次；失败只记录最终那次，避免 Diag 被重试刷屏。
     */
    static JSONObject getSignedJson(String base, Map<String, String> params, String ref) throws Exception {
        try {
            return checkJson(getSignedRaw(base, params, ref));
        } catch (Exception e) {
            Diag.recordApiError(Diag.apiLabel(base), e);
            com.dsfish.bilitv.AppLog.w("BiliTV", "api fail " + Diag.apiLabel(base) + ": " + e.getMessage());
            throw e;
        }
    }

    /**
     * 同 getSignedJson，但只负责 -352 刷新密钥重签一次，不校验 code；供需要自行处理错误码/兜底的接口使用。
     */
    static JSONObject getSignedRaw(String base, Map<String, String> params, String ref) throws Exception {
        String url = signedUrl(base, new HashMap<>(params));
        JSONObject o = new JSONObject(Http.get(url, ref));
        if (o.optInt("code") == -352) {
            Sp.putLong("wbi_time", 0);
            url = signedUrl(base, new HashMap<>(params));
            o = new JSONObject(Http.get(url, ref));
        }
        return o;
    }

    private static JSONObject checkJson(JSONObject o) throws Exception {
        int code = o.optInt("code");
        if (code != 0) {
            throw new Exception(apiErrorMessage(code, o.optString("message", "")));
        }
        return o;
    }

    /** 接口报错文案：message 为空或字面量 "null" 时回退到带错误码的文案。 */
    static String apiErrorMessage(int code, String message) {
        String m = message == null ? "" : message.trim();
        if (m.isEmpty() || "null".equalsIgnoreCase(m)) return "接口错误 " + code;
        return m;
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
