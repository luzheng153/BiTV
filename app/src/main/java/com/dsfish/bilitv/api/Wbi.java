package com.dsfish.bilitv.api;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** B 站 wbi 签名（img_key + sub_key 混淆重排后对参数做 MD5） */
public class Wbi {

    private static final int[] MIXIN_KEY_ENC_TAB = {
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49,
            33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40, 61,
            26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36,
            20, 34, 44, 52
    };

    public static String mixinKey(String imgKey, String subKey) {
        String raw = imgKey + subKey;
        StringBuilder sb = new StringBuilder();
        for (int idx : MIXIN_KEY_ENC_TAB) {
            if (idx < raw.length()) sb.append(raw.charAt(idx));
        }
        return sb.length() > 32 ? sb.substring(0, 32) : sb.toString();
    }

    public static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                String h = Integer.toHexString(b & 0xFF);
                if (h.length() == 1) sb.append('0');
                sb.append(h);
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 过滤 value 中的 !'()* 字符 */
    private static String filterValue(String v) {
        if (v == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : v.toCharArray()) {
            if (c != '!' && c != '\'' && c != '(' && c != ')' && c != '*') sb.append(c);
        }
        return sb.toString();
    }

    private static String encode(String v) {
        try {
            // URLEncoder 会把空格编码成 +，B 站要求 %20
            return URLEncoder.encode(v, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return v;
        }
    }

    /**
     * 对参数做 wbi 签名，返回可直接拼接的 query string（含 wts 与 w_rid）
     */
    public static String sign(Map<String, String> params, String mixinKey) {
        return sign(params, mixinKey, System.currentTimeMillis() / 1000);
    }

    /** 指定 wts 的签名入口，方便单元测试固定时间戳 */
    public static String sign(Map<String, String> params, String mixinKey, long wtsSec) {
        params.put("wts", String.valueOf(wtsSec));

        List<String> keys = new ArrayList<>(params.keySet());
        Collections.sort(keys, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return a.compareTo(b);
            }
        });

        StringBuilder query = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            String k = keys.get(i);
            String v = filterValue(params.get(k));
            if (i > 0) query.append('&');
            query.append(encode(k)).append('=').append(encode(v));
        }

        String wRid = md5(query.toString() + mixinKey);
        return query.toString() + "&w_rid=" + wRid;
    }
}
