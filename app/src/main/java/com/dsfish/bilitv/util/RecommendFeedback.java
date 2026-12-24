package com.dsfish.bilitv.util;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 推荐负反馈与 UP 主关注关系的请求参数（纯逻辑，方便单测）。
 *
 * 不感兴趣走 B 站首页同款 Web 接口：
 * POST /x/web-interface/feedback/dislike（URL 需 WBI 签名，表单不参与签名）。
 * 拉黑 / 关注 / 取关都走 /x/relation/modify（re_src=11），要求登录 Cookie + csrf：
 * 拉黑 act=5，关注 act=1，取关 act=2。
 */
public final class RecommendFeedback {

    /** reason_id：1 = 对当前内容不感兴趣；4 = 不想看此 UP 主（接口约定，勿改成 UI 序号） */
    public static final int REASON_NOT_INTERESTED = 1;
    public static final int REASON_UP = 4;

    /** /x/relation/modify 的 act：1 关注，2 取关，5 拉黑。 */
    public static final int ACT_FOLLOW = 1;
    public static final int ACT_UNFOLLOW = 2;
    public static final int ACT_BLOCK = 5;

    public static final String DISLIKE_PATH = "/x/web-interface/feedback/dislike";
    public static final String RELATION_MODIFY_PATH = "/x/relation/modify";
    public static final String FEEDBACK_SPMID = "333.1007.0.0";
    public static final String RELATION_SPMID = "333.1387";
    public static final String SPACE_BASE_URL = "https://space.bilibili.com";

    private RecommendFeedback() {
    }

    /**
     * 「点不感兴趣」表单。id 优先用推荐条目原始 id/aid，不能用 view 查询反推；
     * mid / track_id 都来自同一条推荐响应，缺失时传空字符串（不伪造值）。
     */
    public static Map<String, String> dislikeForm(long aid, long mid, String trackId,
                                                  String gotoName, String csrf) {
        if (aid <= 0) throw new IllegalArgumentException("aid 必须大于 0");
        Map<String, String> f = new LinkedHashMap<>();
        f.put("app_id", "100");
        f.put("platform", "5");
        f.put("from_spmid", "");
        f.put("spmid", FEEDBACK_SPMID);
        f.put("goto", empty(gotoName) ? "av" : gotoName);
        f.put("id", String.valueOf(aid));
        if (mid > 0) f.put("mid", String.valueOf(mid));
        f.put("track_id", trackId == null ? "" : trackId);
        f.put("feedback_page", "1");
        f.put("reason_id", String.valueOf(REASON_NOT_INTERESTED));
        if (!empty(csrf)) f.put("csrf", csrf);
        return f;
    }

    /** 「拉黑 UP 主」表单（照 PiliPlus relationMod：act=5, re_src=11）。 */
    public static Map<String, String> blockUpForm(long mid, String csrf, String userAgent) {
        return relationForm(mid, ACT_BLOCK, csrf, userAgent);
    }

    /** 关注 / 取关表单（与 PiliPlus relationMod 同款：关注 act=1，取关 act=2）。 */
    public static Map<String, String> followForm(long mid, boolean follow, String csrf,
                                                 String userAgent) {
        return relationForm(mid, follow ? ACT_FOLLOW : ACT_UNFOLLOW, csrf, userAgent);
    }

    private static Map<String, String> relationForm(long mid, int act, String csrf,
                                                    String userAgent) {
        if (mid <= 0) throw new IllegalArgumentException("mid 必须大于 0");
        Map<String, String> f = new LinkedHashMap<>();
        f.put("fid", String.valueOf(mid));
        f.put("act", String.valueOf(act));
        f.put("re_src", "11");
        f.put("gaia_source", "web_main");
        f.put("spmid", RELATION_SPMID);
        f.put("extend_content", "{\"entity\":\"user\",\"entity_id\":" + mid
                + ",\"fp\":\"" + jsonEscape(userAgent == null ? "" : userAgent) + "\"}");
        if (!empty(csrf)) f.put("csrf", csrf);
        return f;
    }

    /** /x/relation/modify 的固定查询参数（已 URL 编码）。 */
    public static String relationQuery() {
        return "statistics=" + encode("{\"appId\":100,\"platform\":5}")
                + "&x-bili-device-req-json="
                + encode("{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\""
                + RELATION_SPMID + "\"}");
    }

    /** 兼容旧调用：拉黑与关注共用同一套查询参数。 */
    public static String blockUpQuery() {
        return relationQuery();
    }

    public static String relationReferer(long mid) {
        return SPACE_BASE_URL + "/" + mid + "/dynamic";
    }

    /** 兼容旧调用：拉黑与关注共用同一个空间页 Referer。 */
    public static String blockUpReferer(long mid) {
        return relationReferer(mid);
    }

    /** 接口常见错误码转成用户能看懂的提示；未知错误保留服务端 message。 */
    public static String errorMessage(int code, String serverMessage, String fallback) {
        if (code == -101) return "请先登录";
        if (code == -111) return "登录已失效，请重新登录";
        if (code == -352 || code == -412) return "请求被风控拦截，请稍后再试";
        if (serverMessage != null && !serverMessage.trim().isEmpty()
                && !"0".equals(serverMessage.trim()) && !"success".equalsIgnoreCase(serverMessage.trim())) {
            return serverMessage.trim();
        }
        return fallback + "（" + code + "）";
    }

    private static boolean empty(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    private static String jsonEscape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '"') sb.append('\\');
            sb.append(c);
        }
        return sb.toString();
    }
}
