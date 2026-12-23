package com.dsfish.bilitv.api;

import android.text.TextUtils;
import com.dsfish.bilitv.util.CdnRules;
import com.dsfish.bilitv.util.PlaySettings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.dsfish.bilitv.api.BiliApi.*;
import static com.dsfish.bilitv.api.BiliApi.API;
import static com.dsfish.bilitv.api.BiliApi.REF_WWW;
import static com.dsfish.bilitv.api.BiliRequest.*;
import static com.dsfish.bilitv.api.PlayUrlSupport.trackCandidates;
import static com.dsfish.bilitv.api.VideoApi.videoInfo;

final class CdnApi {
    
    /**
     * 生成一条地址的换源候选；没有可换的线路时返回 null（调用方跳过）。
     *
     * 1) akamai：签名绑域名，换 host 必 403（实测 0.57s 回 403）→ 原样用，不生成候选；
     * 2) PCDN 节点（*.mcdn.bilivideo.com|cn|net、裸 IP:端口）：直连实测 12 秒都不通，
     *    改走 B 站 tf 代理（proxy-tf-all-ws.bilivideo.com?url=…），实测 206；
     * 3) 老域名 szbdyd.com：真实 host 在 xy_usource 参数里；
     * 4) 其余含 /upgcxcode/ 的：按设置里的线路换 host，path 与 query 原样保留。
     */
    public static String cdnUrl(String url, String host) {
        return CdnRules.cdnUrl(url, host);
    }

    /** 按设置里的线路，把候选地址换源并放到列表最前，原始地址留在后面兜底 */
    public static void applyCdnPreference(java.util.List<String> urls) {
        if (urls == null || urls.isEmpty()) return;
        String host = com.dsfish.bilitv.util.CdnSettings.host();
        java.util.List<String> swapped = new java.util.ArrayList<>();
        for (String u : new java.util.ArrayList<>(urls)) {
            String c = cdnUrl(u, host);
            if (c == null || urls.contains(c) || swapped.contains(c)) continue;
            swapped.add(c);
        }
        if (!swapped.isEmpty()) {
            urls.addAll(0, swapped);
            com.dsfish.bilitv.AppLog.i("BiliTV", "cdn " + com.dsfish.bilitv.util.CdnSettings.summary()
                    + " 候选 +" + swapped.size() + " 共 " + urls.size());
        }
    }


    /** 测速样本：PiliPlus 用的固定视频 BV1fK4y1t7hj 的 1080P 轨 */
    static final String SPEED_BVID = "BV1fK4y1t7hj";
    static final long SPEED_CID = 196018899L;

    /**
     * 取一条测速样本地址（接口原始地址，未换源）。
     *
     * 优先挑「能换源」的那条：含 /upgcxcode/ 且不是 PCDN、不是 akamai —— 否则换源规则会把
     * 所有线路都换成同一个地址（PCDN 走 tf 代理，host 被忽略），测出来 11 条线路一个数，没有意义。
     */
    public static String cdnSpeedSample() throws Exception {
        long cid = SPEED_CID;
        try {
            VideoInfo vi = videoInfo(SPEED_BVID);
            if (vi != null && vi.cid > 0) cid = vi.cid;
        } catch (Exception ignored) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "speed sample: videoInfo failed, fallback cid");
        }
        Map<String, String> p = new HashMap<>();
        p.put("bvid", SPEED_BVID);
        p.put("cid", String.valueOf(cid));
        p.put("qn", "80");
        p.put("fnval", "4048");
        p.put("fnver", "0");
        p.put("fourk", "1");
        p.put("high_quality", "1");
        p.put("gaia_source", "pre-load");
        p.put("isGaiaAvoided", "true");
        p.put("web_location", "1315873");
        if (PlaySettings.tryLook1080()) p.put("try_look", "1");
        JSONObject o = getJson(signedUrl(API + "/x/player/wbi/playurl", p), REF_WWW);
        JSONObject data = o.optJSONObject("data");
        if (data == null) throw new Exception("测速样本取流失败");
        JSONObject dash = data.optJSONObject("dash");
        JSONArray videos = dash == null ? null : dash.optJSONArray("video");
        if (videos == null || videos.length() == 0) throw new Exception("测速样本没有视频轨");
        String fallback = null;
        for (int i = 0; i < videos.length(); i++) {
            JSONObject tr = videos.optJSONObject(i);
            if (tr == null) continue;
            for (String u : trackCandidates(tr)) {
                if (TextUtils.isEmpty(u)) continue;
                if (fallback == null) fallback = u;
                if (!u.contains("/upgcxcode/") || isMcdnUrl(u) || u.contains("akamaized.net")) {
                    continue;
                }
                return u;
            }
        }
        if (fallback != null) return fallback;
        throw new Exception("测速样本没有可用地址");
    }

    /**
     * 把样本地址换到指定线路（测速用）。host 为空 = 原地址（「自动」）。
     * 返回 null 表示这条线路没法用这个样本。
     */
    public static String speedTestUrl(String sample, String host) {
        return CdnRules.speedTestUrl(sample, host);
    }

    /** PCDN 节点：mcdn.bilivideo.* 域名，或「裸 IP + 端口」形态 */
    static boolean isMcdnUrl(String url) {
        return CdnRules.isMcdnUrl(url);
    }

    /** 老域名 szbdyd.com 的真实 host 放在 xy_usource 参数里 */
    static String szbdydHost(String url) {
        return CdnRules.szbdydHost(url);
    }

    static String hostOf(String url) {
        return CdnRules.hostOf(url);
    }

    /** 只换 host，path 和 query 原样保留 */
    static String swapHost(String url, String host) {
        return CdnRules.swapHost(url, host);
    }

    /** 给 tf 代理用的 url 参数编码（空格必须是 %20，URLEncoder 会变 +） */
    static String encodeParam(String s) {
        return CdnRules.encodeParam(s);
    }

}

