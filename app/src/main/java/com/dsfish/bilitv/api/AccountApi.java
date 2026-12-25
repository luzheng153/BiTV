package com.dsfish.bilitv.api;

import android.text.TextUtils;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.RecommendFeedback;
import com.dsfish.bilitv.util.Sp;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.dsfish.bilitv.api.BiliApi.*;
import static com.dsfish.bilitv.api.BiliApi.API;
import static com.dsfish.bilitv.api.BiliApi.LIVE_API;
import static com.dsfish.bilitv.api.BiliApi.REF_WWW;
import static com.dsfish.bilitv.api.BiliApi.REF_LIVE;
import static com.dsfish.bilitv.api.BiliRequest.*;
import static com.dsfish.bilitv.api.ApiUtils.*;

final class AccountApi {
    public static Up upInfo(long mid) throws Exception {
        String url = API + "/x/web-interface/card?mid=" + mid;
        JSONObject o = getJson(url, "https://space.bilibili.com/" + mid);
        JSONObject data = o.optJSONObject("data");
        Up up = new Up();
        up.mid = mid;
        if (data == null) return up;
        // 名片接口会在 data.following 返回「当前登录账号是否已关注该 UP 主」；
        // 未登录时为 false，正好对应页面上的未关注按钮。
        up.following = data.optBoolean("following", false)
                || data.optInt("following", 0) == 1;
        JSONObject card = data.optJSONObject("card");
        if (card != null) {
            up.mid = card.optLong("mid", mid);
            up.name = card.optString("name");
            up.face = fixPic(card.optString("face"));
            up.sign = card.optString("sign");
            up.fans = card.optLong("fans");
            up.archiveCount = card.optLong("archive_count");
        }
        return up;
    }

    /**
     * 关注 / 取关 UP 主：与 PiliPlus 及空间页同款 /x/relation/modify。
     * 关注 act=1、取关 act=2，均带 re_src=11、CSRF 和空间页 Referer。
     */
    public static void modifyFollow(long mid, boolean follow) throws Exception {
        if (mid <= 0) throw new Exception("缺少 UP 主信息");
        if (!Sp.isLogin()) throw new Exception("请先登录");
        String csrf = cookieValue("bili_jct");
        if (TextUtils.isEmpty(csrf)) throw new Exception("登录已失效，请重新登录");

        String url = API + RecommendFeedback.RELATION_MODIFY_PATH
                + "?" + RecommendFeedback.relationQuery();
        Map<String, String> form = RecommendFeedback.followForm(mid, follow, csrf, Http.UA_PC);
        JSONObject o = new JSONObject(Http.postForm(
                url, RecommendFeedback.relationReferer(mid), form));
        int code = o.optInt("code");
        if (code != 0) {
            throw new Exception(RecommendFeedback.errorMessage(
                    code, o.optString("message"), follow ? "关注失败" : "取消关注失败"));
        }
    }

    /**
     * 查这个 UP 主当前是否在直播（不登录也能查到）。
     * 用直播间老接口 getRoomInfoOld：liveStatus=1 表示直播中，roomid 就是直播间号。
     */
    public static UpLive upLiveStatus(long mid) throws Exception {
        UpLive r = new UpLive();
        if (mid <= 0) return r;
        String url = LIVE_API + "/room/v1/Room/getRoomInfoOld?mid=" + mid;
        JSONObject o = getJson(url, REF_LIVE);
        if (o.optInt("code") != 0) return r;
        JSONObject d = o.optJSONObject("data");
        if (d == null) return r;
        r.roomId = d.optLong("roomid");
        r.living = d.optInt("liveStatus") == 1;
        r.title = d.optString("title");
        return r;
    }

    /** UP 主投稿视频（需登录；该接口带风控，未登录会 412） */
    public static Page upVideos(long mid, int pageNo) throws Exception {
        Map<String, String> p = new HashMap<>();
        p.put("mid", String.valueOf(mid));
        p.put("ps", "30");
        p.put("tid", "0");
        p.put("pn", String.valueOf(pageNo));
        p.put("keyword", "");
        p.put("order", "pubdate");
        p.put("platform", "web");
        p.put("web_location", "1550101");
        p.put("order_avoided", "true");
        // 与 playurl 一致的 web 校验参数，降低空间投稿分页被 -352 / -412 风控的概率
        p.put("dm_img_list", "[]");
        p.put("dm_img_str", "V2ViR0wgMS4wIChPcGVuR0wgRVMgMi4wIENocm9taXVtKQ");
        p.put("dm_img_cover_str",
                "QU5HTEUgKE5WSURJQSwgTlZJRElBIEdlRm9yY2UgR1RYIDE2NjAgRGlyZWN0M0QxMSB2c181XzAgcF81XzApLCBvciBzaW1pbGFy");
        p.put("dm_img_inter", "{\"ds\":[],\"wh\":[0,0,0],\"of\":[0,0,0]}");
        String url = API + "/x/space/wbi/arc/search";

        // -352 时自动刷新 WBI 密钥重签一次；风控类错误仍走原有兜底
        JSONObject o = getSignedRaw(url, p, "https://space.bilibili.com/" + mid);
        if (o.optInt("code") != 0) {
            int code = o.optInt("code");
            String msg = o.optString("message", "");
            if (msg == null || msg.trim().isEmpty() || "null".equalsIgnoreCase(msg.trim())) {
                msg = "投稿列表获取失败（" + code + "）";
            }
            if (isRiskControl(code)) {
                Page fallback = upVideosFallback(mid, pageNo);
                if (fallback != null) return fallback;
            }
            throw new Exception(msg);
        }
        JSONObject data = o.optJSONObject("data");
        if (data == null) return new Page();
        return parseArcPage(data, mid, pageNo);
    }

    private static boolean isRiskControl(int code) {
        return code == -352 || code == -412 || code == -799 || code == 412;
    }

    private static Page parseArcPage(JSONObject data, long mid, int pageNo) throws Exception {
        Page page = new Page();
        JSONObject listObj = data.optJSONObject("list");
        JSONArray arr = listObj != null ? listObj.optJSONArray("vlist") : null;
        if (arr == null) {
            JSONObject pageObj = data.optJSONObject("page");
            int total = pageObj != null ? pageObj.optInt("count", 0) : 0;
            page.total = total;
            page.hasMore = false;
            return page;
        }

        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.getJSONObject(i);
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.bvid = it.optString("bvid");
            c.mid = it.optLong("mid", mid);
            c.title = it.optString("title");
            c.cover = fixPic(it.optString("pic"));
            c.author = it.optString("author");
            c.badge = it.optString("length");   // 已是 "02:40" 字符串
            c.duration = formatCount(it.optLong("play")) + "次观看";
            if (TextUtils.isEmpty(c.bvid)) continue;
            page.items.add(c);
        }

        // 老接口的 count 在 data.page.count，不在 data.list.count；
        // 之前读错层级导致 count 恒为 0，hasMore 永远 false，只能看到最新 30 条。
        JSONObject pageObj = data.optJSONObject("page");
        int count = pageObj != null ? pageObj.optInt("count", -1) : -1;
        if (count <= 0 && listObj != null) count = listObj.optInt("count", 0);
        page.total = count;
        if (count > 0) {
            page.hasMore = pageNo * 30 < count;
        } else {
            // 接口没给总数时，满 30 条就继续翻页；最后不足一页自然结束
            page.hasMore = arr.length() >= 30;
        }
        return page;
    }

    /** 空间投稿接口被风控拦截时的备用通道（不需要 WBI，分页字段在 data.page.total）。 */
    private static Page upVideosFallback(long mid, int pageNo) {
        try {
            String url = API + "/x/series/recArchivesByKeywords?mid=" + mid
                    + "&keywords=&ps=30&pn=" + pageNo;
            JSONObject o = new JSONObject(Http.get(url, "https://space.bilibili.com/" + mid));
            if (o.optInt("code") != 0) return null;
            JSONObject data = o.optJSONObject("data");
            if (data == null) return null;
            JSONArray arr = data.optJSONArray("archives");
            Page page = new Page();
            if (arr == null) {
                page.hasMore = false;
                return page;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.getJSONObject(i);
                CardItem c = new CardItem();
                c.type = CardItem.TYPE_VIDEO;
                c.bvid = it.optString("bvid");
                c.mid = mid;
                c.title = it.optString("title");
                c.cover = fixPic(it.optString("pic"));
                c.author = "";
                c.badge = formatDuration(it.optLong("duration", 0));
                JSONObject stat = it.optJSONObject("stat");
                c.duration = formatCount(stat != null ? stat.optLong("view", 0) : 0) + "次观看";
                if (TextUtils.isEmpty(c.bvid)) continue;
                page.items.add(c);
            }
            JSONObject pageObj = data.optJSONObject("page");
            int total = pageObj != null ? pageObj.optInt("total", 0) : 0;
            page.total = total;
            page.hasMore = total > 0 ? (pageNo * 30 < total) : arr.length() >= 30;
            return page;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 视频所属 UP 主 mid */
    public static long videoMid(String bvid) throws Exception {
        String url = API + "/x/web-interface/view?bvid=" + bvid;
        JSONObject o = getJson(url, REF_WWW);
        JSONObject data = o.optJSONObject("data");
        if (data == null) return 0;
        JSONObject owner = data.optJSONObject("owner");
        return owner != null ? owner.optLong("mid") : 0;
    }

    public static QrCode qrGenerate() throws Exception {
        JSONObject o = getJson(
                "https://passport.bilibili.com/x/passport-login/web/qrcode/generate",
                "https://passport.bilibili.com");
        JSONObject d = o.getJSONObject("data");
        QrCode q = new QrCode();
        q.url = d.optString("url");
        q.key = d.optString("qrcode_key");
        return q;
    }

    public static QrStatus qrPoll(String key) throws Exception {
        String url = "https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=" + key;
        // 登录成功时响应头带 Set-Cookie，必须落盘
        String s = Http.getAndSaveCookies(url, "https://passport.bilibili.com");
        JSONObject o = new JSONObject(s);
        QrStatus st = new QrStatus();
        st.code = o.optInt("code", -1);
        JSONObject d = o.optJSONObject("data");
        if (d != null) {
            st.code = d.optInt("code", st.code);
            st.message = d.optString("message");
        } else {
            st.message = o.optString("message");
        }
        return st;
    }

    public static String navName() throws Exception {
        JSONObject o = new JSONObject(Http.get(API + "/x/web-interface/nav", REF_WWW));
        JSONObject d = o.optJSONObject("data");
        if (d == null || !d.optBoolean("isLogin")) return null;
        String name = d.optString("uname");
        Sp.put("uid", d.optString("mid"));
        Sp.put("uname", name);
        Sp.put("face", d.optString("face"));
        return name;
    }

    /**
     * 退出登录：先通知服务端注销（失败也无所谓），再清本地 Cookie。
     * 服务端注销需要 bili_jct 作为 CSRF。
     */
    public static void logout() {
        String csrf = cookieValue("bili_jct");
        try {
            if (!TextUtils.isEmpty(csrf)) {
                Http.post("https://passport.bilibili.com/x/passport-login/web/exit?biliCSRF=" + csrf,
                        REF_WWW);
            }
        } catch (Exception ignored) {
            // 注销失败不影响本地退出
        }
        Sp.clearLogin();
    }

}
