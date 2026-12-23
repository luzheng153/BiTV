package com.dsfish.bilitv.api;

import android.text.TextUtils;
import com.dsfish.bilitv.model.CardItem;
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
import static com.dsfish.bilitv.api.ApiUtils.*;

final class BrowseApi {

    public static Page popular(int pageNo) throws Exception {
        String url = API + "/x/web-interface/popular?ps=20&pn=" + pageNo;
        JSONObject o = getJson(url, REF_WWW);
        JSONObject data = o.optJSONObject("data");
        Page page = new Page();
        if (data == null) return page;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) return page;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.getJSONObject(i);
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.bvid = it.optString("bvid");
            c.title = it.optString("title");
            c.cover = fixPic(it.optString("pic"));
            JSONObject owner = it.optJSONObject("owner");
            c.author = owner != null ? owner.optString("name") : "";
            c.mid = owner != null ? owner.optLong("mid") : 0;
            JSONObject stat = it.optJSONObject("stat");
            c.duration = stat != null ? formatCount(stat.optLong("view")) + "次观看" : "";
            c.badge = formatDuration(it.optLong("duration", 0));
            // rcmd_reason 在热门接口里是对象 {content, corner_mark}，取 content
            JSONObject reason = it.optJSONObject("rcmd_reason");
            if (reason != null) {
                String t = reason.optString("content");
                if (!TextUtils.isEmpty(t)) c.badge = t;
            }
            if (TextUtils.isEmpty(c.bvid)) continue;
            page.items.add(c);
        }
        page.hasMore = page.items.size() >= 20;
        return page;
    }

    /**
     * 每周必看的期数列表：从最新一期往旧排，接口一次给全（实测 402 期）。
     * 这个接口不带 wbi 也能过（实测 code=0），所以直接 GET，少一次 nav 请求。
     */
    public static List<Series> popularSeriesList() throws Exception {
        JSONObject o = getJson(
                API + "/x/web-interface/popular/series/list?web_location=333.934", REF_WWW);
        List<Series> out = new ArrayList<>();
        JSONObject data = o.optJSONObject("data");
        if (data == null) return out;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            Series s = new Series();
            s.number = it.optInt("number");
            s.name = it.optString("name");
            s.subject = it.optString("subject");
            if (s.number <= 0) continue;
            out.add(s);
        }
        return out;
    }

    /**
     * 某一期的视频列表（一次 40~50 条，没有分页，所以 hasMore 恒为 false）。
     * 同一路径不带 wbi 会回 -352，必须走 signedUrl。
     */
    public static Page popularSeriesOne(int number) throws Exception {
        Map<String, String> p = new HashMap<>();
        p.put("number", String.valueOf(number));
        p.put("web_location", "333.934");
        JSONObject o = getJson(
                signedUrl(API + "/x/web-interface/popular/series/one", p),
                "https://www.bilibili.com/v/popular/weekly");
        Page page = new Page();
        page.hasMore = false;
        JSONObject data = o.optJSONObject("data");
        if (data == null) return page;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) return page;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.bvid = it.optString("bvid");
            c.title = it.optString("title");
            c.cover = fixPic(it.optString("pic"));
            JSONObject owner = it.optJSONObject("owner");
            c.author = owner != null ? owner.optString("name") : "";
            c.mid = owner != null ? owner.optLong("mid") : 0;
            JSONObject stat = it.optJSONObject("stat");
            c.duration = stat != null ? formatCount(stat.optLong("view")) + "次观看" : "";
            c.badge = formatDuration(it.optLong("duration", 0));
            if (TextUtils.isEmpty(c.bvid)) continue;
            page.items.add(c);
        }
        return page;
    }


    /**
     * 全站排行榜（rid=0 综合榜）。
     * 接口一次返回 100 条，按名次顺序，客户端分页切片。
     */
    public static Page ranking(int rid, int pageNo) throws Exception {
        String url = API + "/x/web-interface/ranking/v2?rid=" + rid + "&type=all";
        JSONObject o = getJson(url, REF_WWW);
        JSONObject data = o.optJSONObject("data");
        Page page = new Page();
        if (data == null) return page;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) {
            page.hasMore = false;
            return page;
        }

        int start = (pageNo - 1) * 20;
        int end = Math.min(start + 20, arr.length());
        for (int i = start; i < end; i++) {
            JSONObject it = arr.getJSONObject(i);
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.bvid = it.optString("bvid");
            c.title = it.optString("title");
            c.cover = fixPic(it.optString("pic"));
            JSONObject owner = it.optJSONObject("owner");
            c.author = owner != null ? owner.optString("name") : "";
            c.mid = owner != null ? owner.optLong("mid") : 0;
            JSONObject stat = it.optJSONObject("stat");
            c.duration = stat != null ? formatCount(stat.optLong("view")) + "次观看" : "";
            c.badge = formatDuration(it.optLong("duration", 0));
            c.rank = i + 1;
            if (TextUtils.isEmpty(c.bvid)) continue;
            page.items.add(c);
        }
        page.hasMore = end < arr.length();
        return page;
    }


    /**
     * 视频的相关推荐。播放列表和「接下来播放」都用它。
     * 接口：/x/web-interface/archive/related?bvid=xxx
     */
    public static List<CardItem> related(String bvid) throws Exception {
        List<CardItem> out = new ArrayList<>();
        if (TextUtils.isEmpty(bvid)) return out;
        JSONObject o = getJson(API + "/x/web-interface/archive/related?bvid=" + bvid, REF_WWW);
        JSONArray arr = o.optJSONArray("data");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            String bv = it.optString("bvid");
            if (TextUtils.isEmpty(bv) || bv.equals(bvid)) continue;   // 跳过自己
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.bvid = bv;
            c.title = it.optString("title");
            c.cover = fixPic(it.optString("pic"));
            JSONObject owner = it.optJSONObject("owner");
            c.author = owner != null ? owner.optString("name") : "";
            c.mid = owner != null ? owner.optLong("mid") : 0;
            c.duration = playText(it.optJSONObject("stat"));
            long sec = it.optLong("duration", 0);
            c.badge = sec > 0 ? formatDuration(sec) : "";
            out.add(c);
            if (out.size() >= 12) break;
        }
        return out;
    }


    /**
     * 搜索。type = video / live / bili_user / media_bangumi / media_ft
     * 对应界面上的 视频 / 直播 / 用户 / 番剧 / 影视 五个二级菜单。
     */
    public static Page search(String keyword, String type, String order, int pageNo) throws Exception {
        Map<String, String> p = new HashMap<>();
        p.put("search_type", TextUtils.isEmpty(type) ? "video" : type);
        p.put("keyword", keyword);
        p.put("page", String.valueOf(pageNo));
        p.put("page_size", "20");
        p.put("order", TextUtils.isEmpty(order) ? "totalrank" : order);
        p.put("duration", "0");
        p.put("tids", "0");
        String url = signedUrl(API + "/x/web-interface/wbi/search/type", p);

        JSONObject o = getJson(url, "https://search.bilibili.com/");
        JSONObject data = o.optJSONObject("data");
        Page page = new Page();
        if (data == null) return page;
        JSONArray arr = data.optJSONArray("result");
        if (arr == null) {
            page.hasMore = false;
            return page;
        }

        String t = p.get("search_type");
        int added = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            CardItem c = null;
            if ("live".equals(t)) c = liveResult(it);
            else if ("bili_user".equals(t)) c = userResult(it);
            else if ("media_bangumi".equals(t)) c = pgcResult(it, "番剧");
            else if ("media_ft".equals(t)) c = pgcResult(it, "影视");
            else c = videoResult(it);
            if (c != null) {
                page.items.add(c);
                added++;
            }
        }
        com.dsfish.bilitv.AppLog.i("BiliTV", "search " + t + " '" + keyword + "' p" + pageNo
                + " -> " + added);
        page.hasMore = added >= 20;
        return page;
    }

    /** 搜索：普通视频 */
    static CardItem videoResult(JSONObject it) {
        String bvid = it.optString("bvid");
        if (TextUtils.isEmpty(bvid)) return null;
        CardItem c = new CardItem();
        c.type = CardItem.TYPE_VIDEO;
        c.bvid = bvid;
        c.title = stripTags(it.optString("title"));
        c.cover = fixPic(it.optString("pic"));
        c.author = it.optString("author");
        c.mid = it.optLong("mid");
        c.duration = formatCount(it.optLong("play")) + "次观看";
        // 搜索接口的 duration 是 "分:秒" 字符串
        c.badge = it.optString("duration");
        c.pubAt = it.optLong("pubdate");       // 发布时间（unix 秒）
        return c;
    }

    /** 搜索：直播间 */
    static CardItem liveResult(JSONObject it) {
        long room = firstPositive(it.optLong("roomid"), it.optLong("room_id"));
        if (room <= 0) return null;
        CardItem c = new CardItem();
        c.type = CardItem.TYPE_LIVE;
        c.roomId = room;
        c.mid = it.optLong("uid");
        c.title = stripTags(it.optString("title"));
        c.cover = fixPic(firstNonEmpty(it.optString("cover"), it.optString("pic"),
                it.optString("user_cover")));
        c.author = it.optString("uname");
        c.living = true;
        c.badge = "直播中";
        c.corner = TextUtils.isEmpty(it.optString("cate_name"))
                ? "直播" : it.optString("cate_name");
        long online = it.optLong("online");
        c.duration = online > 0 ? formatCount(online) + "人气" : "";
        return c;
    }

    /** 搜索：UP 主 */
    static CardItem userResult(JSONObject it) {
        long mid = it.optLong("mid");
        if (mid <= 0) return null;
        CardItem c = new CardItem();
        c.type = CardItem.TYPE_USER;
        c.mid = mid;
        c.title = stripTags(it.optString("uname"));
        c.cover = fixPic(it.optString("upic"));
        c.author = "";
        long fans = it.optLong("fans");
        if (fans <= 0) fans = it.optLong("attentions");
        c.duration = fans > 0 ? formatCount(fans) + "粉丝" : "";
        c.corner = "UP主";
        return c;
    }

    /** 搜索：番剧 / 影视（PGC） */
    static CardItem pgcResult(JSONObject it, String corner) {
        long season = firstPositive(it.optLong("season_id"), it.optLong("seasonId"));
        if (season <= 0) {
            JSONObject se = it.optJSONObject("season");
            if (se != null) season = se.optLong("season_id");
        }
        if (season <= 0) return null;
        CardItem c = new CardItem();
        c.type = CardItem.TYPE_VIDEO;
        c.seasonId = season;
        c.title = stripTags(it.optString("title"));
        c.cover = fixPic(firstNonEmpty(it.optString("cover"), it.optString("pic")));
        // 评分：{"score":9.1,"user_count":123} 或 "9.1"
        String score = "";
        JSONObject ms = it.optJSONObject("media_score");
        if (ms != null) {
            double sc = ms.optDouble("score", 0);
            if (sc > 0) score = String.format(java.util.Locale.US, "%.1f分", sc);
        }
        String styles = it.optString("styles");
        if (TextUtils.isEmpty(styles)) styles = it.optString("areas");
        c.author = score;
        c.duration = stripTags(styles);
        c.corner = corner;
        return c;
    }

    /** 去掉搜索结果标题里的 <em class="keyword"> 高亮标签 */
    static String stripTags(String s) {
        if (TextUtils.isEmpty(s)) return "";
        return s.replaceAll("<[^>]+>", "")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
    }

}

