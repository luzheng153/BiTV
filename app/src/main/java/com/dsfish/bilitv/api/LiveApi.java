package com.dsfish.bilitv.api;

import android.text.TextUtils;

import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.Sp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.dsfish.bilitv.api.BiliApi.*;
import static com.dsfish.bilitv.api.BiliApi.LIVE_API;
import static com.dsfish.bilitv.api.BiliApi.REF_LIVE;
import static com.dsfish.bilitv.api.BiliRequest.*;
import static com.dsfish.bilitv.api.ApiUtils.*;

final class LiveApi {
    /**
     * 直播分区树（piliplus 同款 xlive 接口；被风控时退回老的一级分区接口，只有一级没有二级）。
     */
    public static List<LiveArea> liveAreaList() throws Exception {
        List<LiveArea> out = new ArrayList<>();
        // 先走 App 端接口（两级分区树，需 app 签名；web 端 xlive 接口被 -352 风控）
        try {
            Map<String, String> p = appCommon();
            String q = appSign(p);
            JSONObject o = getJson(
                    LIVE_API + "/xlive/app-interface/v2/index/getAreaList?" + q, REF_LIVE);
            com.dsfish.bilitv.AppLog.i("BiliTV", "liveAreas(app) code=" + o.optInt("code")
                    + " " + o.optString("message"));
            if (o.optInt("code") == 0) LiveParsers.parseAppAreas(o, out);
        } catch (Throwable t) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "liveAreas app fail: " + t);
        }
        if (out.isEmpty()) try {
            // -352 = 需要 WBI 签名（同域名的弹幕接口就是这么过的）
            Map<String, String> p = new HashMap<>();
            p.put("platform", "web");
            JSONObject o = getJson(
                    signedUrl(LIVE_API + "/xlive/web-interface/v1/second/getList", p), REF_LIVE);
            com.dsfish.bilitv.AppLog.i("BiliTV", "liveAreas(xlive) code=" + o.optInt("code")
                    + " " + o.optString("message"));
            if (o.optInt("code") == 0) LiveParsers.parseXliveAreas(o, out);
        } catch (Throwable t) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "liveAreas xlive fail: " + t);
        }
        if (out.isEmpty()) {
            // 老接口兜底：只有一级分区
            try {
                JSONObject o2 = getJson(LIVE_API + "/room/v1/Area/getList", REF_LIVE);
                com.dsfish.bilitv.AppLog.i("BiliTV", "liveAreas(v1) code=" + o2.optInt("code")
                        + " " + o2.optString("message"));
                if (o2.optInt("code") == 0) LiveParsers.parseV1Areas(o2, out);
            } catch (Throwable t) {
                com.dsfish.bilitv.AppLog.w("BiliTV", "liveAreas v1 fail: " + t);
            }
        }
        return out;
    }

    /**
     * 按分区拉直播间：复用老接口 room/v3/area/getRoomList（无风控）。
     * parentAreaId = 一级分区 id；cateId = 二级分区 id，0 表示该一级下全部。
     */
    public static Page liveAreaRooms(int parentAreaId, int cateId, int pageNo) throws Exception {
        // 优先 App 端接口（与新分区 id 体系一致）
        try {
            Map<String, String> p = appCommon();
            p.put("parent_area_id", String.valueOf(parentAreaId));
            p.put("area_id", String.valueOf(cateId));
            p.put("page", String.valueOf(pageNo));
            p.put("page_size", "20");
            p.put("sort_type", "online");
            p.put("qn", "0");
            p.put("fnval", "912");
            p.put("network", "wifi");
            p.put("device_type", "0");
            p.put("module_select", "0");
            p.put("https_url_req", "1");
            p.put("tag_version", "1");
            p.put("scale", "2");
            String q = appSign(p);
            JSONObject o = getJson(
                    LIVE_API + "/xlive/app-interface/v2/second/getList?" + q, REF_LIVE);
            com.dsfish.bilitv.AppLog.i("BiliTV", "liveAreaRooms(app) parent=" + parentAreaId
                    + " cate=" + cateId + " p" + pageNo
                    + " code=" + o.optInt("code") + " " + o.optString("message"));
            if (o.optInt("code") == 0) {
                Page page = LiveParsers.parseAppAreaRooms(o, pageNo);
                if (page != null) return page;
            }
        } catch (Throwable t) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "liveAreaRooms app fail: " + t);
        }
        // 老接口兜底（v1/v3 分区 id 体系）
        String url = LIVE_API + "/room/v3/area/getRoomList?platform=web"
                + "&parent_area_id=" + parentAreaId
                + "&cate_id=" + cateId
                + "&area_id=" + cateId
                + "&sort_type=online&page=" + pageNo + "&page_size=30";
        com.dsfish.bilitv.AppLog.i("BiliTV", "liveAreaRooms(v3) parent=" + parentAreaId
                + " cate=" + cateId + " p" + pageNo);
        return LiveParsers.parseLiveRoomList(getJson(url, REF_LIVE));
    }

    /** 解析 room/v3/area/getRoomList 的返回 */
    static Page parseLiveRoomList(JSONObject o) throws Exception {
        return LiveParsers.parseLiveRoomList(o);
    }

    /** 系统推荐直播 */
    public static Page liveList(int pageNo) throws Exception {
        String url = LIVE_API + "/room/v3/area/getRoomList?platform=web"
                + "&parent_area_id=0&cate_id=0&area_id=0"
                + "&sort_type=online&page=" + pageNo + "&page_size=30";
        return LiveParsers.parseLiveList(getJson(url, REF_LIVE));
    }

    /**
     * 直播推荐流（2.4 改成 PiliPlus 同款的 App 端 feed 接口）。
     * 原来的 web 端 /second/getList 是「按分区热门」，同一分区翻页内容重复度高；
     * 这个接口一屏 20 张卡，card_list 里全是 small_card_v1，质量更接近 App 首页推荐。
     * 用 App 签名（与直播分区同一个 appCommon），失败或空页退回 liveList，保证推荐位永远有内容。
     */
    public static Page liveRecommend(int pageNo) throws Exception {
        try {
            Map<String, String> p = appCommon();
            p.put("device_name", "android");
            p.put("device_type", "0");
            p.put("fnval", "912");
            p.put("https_url_req", "1");
            p.put("network", "wifi");
            p.put("scale", "2");
            p.put("page", String.valueOf(Math.max(1, pageNo)));
            p.put("statistics", "{\"appId\":1,\"platform\":3,\"version\":\"8.43.0\",\"abtest\":\"\"}");
            String q = appSign(p);
            JSONObject o = getJson(LIVE_API + "/xlive/app-interface/v2/index/feed?" + q, REF_LIVE);
            com.dsfish.bilitv.AppLog.i("BiliTV", "liveRecommend p" + pageNo + " code=" + o.optInt("code")
                    + " " + o.optString("message"));
            if (o.optInt("code") == 0) {
                Page page = LiveParsers.parseRecommend(o);
                if (page != null) return page;
            }
        } catch (Throwable t) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "liveRecommend fail: " + t);
        }
        return liveList(pageNo);
    }

    /**
     * 关注的 UP 主直播（需登录）。
     * 只保留「直播中」的，未开播的不显示。
     *
     * 2.8.2 起改成「一次把关注列表全部拉完」：关注的主播是有限的，翻到底就结束，
     * hasMore 恒为 false，界面不会再往下翻，也就不会无限重复刷新。
     * 按 roomid 去重（接口分页在个别账号上会回重复条目）。
     */
    public static Page liveFollow(int pageNo) throws Exception {
        if (!Sp.isLogin()) throw new Exception("关注开播需要登录");

        Page page = new Page();
        final int pageSize = 50;
        final int MAX_PAGES = 40;   // 最多扫 40 页，防接口异常时无限翻页
        Set<Long> seen = new HashSet<>();
        int totalPage = 1;
        long t0 = System.currentTimeMillis();
        int scanned = 0;
        int pages = 0;

        for (int pn = 1; pn <= totalPage && pn <= MAX_PAGES; pn++) {
            pages = pn;
            String url = LIVE_API + "/xlive/web-ucenter/user/following"
                    + "?page=" + pn + "&page_size=" + pageSize + "&ignoreRecord=1&hit_ab=true";
            JSONObject o = getJson(url, REF_LIVE);
            JSONObject data = o.optJSONObject("data");
            if (data == null) break;
            totalPage = Math.max(1, data.optInt("totalPage", 1));
            JSONArray arr = data.optJSONArray("list");
            if (arr == null || arr.length() == 0) break;
            scanned += arr.length();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                // 未开播的直接跳过
                if (it.optInt("live_status", 0) != 1) continue;

                CardItem c = new CardItem();
                c.type = CardItem.TYPE_LIVE;
                c.roomId = it.optLong("roomid");
                c.mid = it.optLong("uid");
                if (c.roomId <= 0 || !seen.add(c.roomId)) continue;
                c.title = it.optString("title");
                c.author = it.optString("uname");
                // 关注接口封面字段是 room_cover，兜底用头像
                c.cover = fixPic(firstNonEmpty(
                        it.optString("room_cover"),
                        it.optString("cover"),
                        it.optString("face")));
                c.living = true;
                c.badge = "直播中";
                String area = firstNonEmpty(it.optString("area_name_v2"), it.optString("area_name"));
                c.duration = area;
                page.items.add(c);
            }
        }

        page.hasMore = false;
        page.nextPage = 1;
        com.dsfish.bilitv.AppLog.i("BiliTV", "liveFollow total=" + totalPage + " pages=" + pages
                + " scanned=" + scanned + " live=" + page.items.size()
                + " ms=" + (System.currentTimeMillis() - t0));
        return page;
    }

    /**
     * 直播流地址。
     * 小米盒子4 (S905L) AVC / HEVC 都能硬解，按菜单选的解码方式取流：
     * 首选编码优先 HLS(ts)，其次 FLV；首选编码没有流时才换另一种编码。
     */
    public static String liveStreamUrl(long roomId, int qn) throws Exception {
        return liveUrl(roomId, qn, com.dsfish.bilitv.BuildConfig.PREFER_HEVC ? 12 : 7).url;
    }

    /** 直播弹幕认证信息：/xlive/web-room/v1/index/getDanmuInfo（需要 WBI 签名） */
    public static DanmuInfo liveDanmuInfo(long roomId) throws Exception {
        Map<String, String> p = new HashMap<>();
        p.put("id", String.valueOf(roomId));
        p.put("type", "0");
        String url = signedUrl(LIVE_API + "/xlive/web-room/v1/index/getDanmuInfo", p);
        JSONObject o = getJson(url, REF_LIVE);
        JSONObject data = o.optJSONObject("data");
        if (data == null) throw new Exception("弹幕信息获取失败");
        DanmuInfo info = new DanmuInfo();
        info.token = data.optString("token", "");
        JSONArray hosts = data.optJSONArray("host_list");
        if (hosts != null && hosts.length() > 0) {
            JSONObject h = hosts.optJSONObject(0);
            if (h != null) {
                String host = h.optString("host", "");
                if (!TextUtils.isEmpty(host)) info.host = host;
                int port = h.optInt("wss_port", 443);
                if (port > 0) info.wssPort = port;
            }
        }
        if (TextUtils.isEmpty(info.token)) throw new Exception("弹幕 token 为空");
        return info;
    }

    /** 请求直播取流接口并解析可用流（选流规则见 LiveStreamResolver）。 */
    public static LiveUrl liveUrl(long roomId, int qn, int preferCodec) throws Exception {
        Map<String, String> p = new HashMap<>();
        p.put("room_id", String.valueOf(roomId));
        p.put("protocol", "0,1");
        p.put("format", "0,1,2");
        p.put("codec", "0,1");
        p.put("qn", String.valueOf(qn));
        p.put("platform", "web");
        p.put("ptype", "8");
        p.put("dolby", "5");
        p.put("panorama", "1");
        String url = signedUrl(LIVE_API + "/xlive/web-room/v2/index/getRoomPlayInfo", p);
        return LiveStreamResolver.resolve(getJson(url, REF_LIVE), preferCodec);
    }
}