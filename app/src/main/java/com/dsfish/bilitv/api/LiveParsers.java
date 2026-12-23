package com.dsfish.bilitv.api;

import android.text.TextUtils;

import com.dsfish.bilitv.api.BiliApi.LiveArea;
import com.dsfish.bilitv.api.BiliApi.Page;
import com.dsfish.bilitv.model.CardItem;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

import static com.dsfish.bilitv.api.ApiUtils.fixPic;
import static com.dsfish.bilitv.api.ApiUtils.firstNonEmpty;
import static com.dsfish.bilitv.api.ApiUtils.formatCount;

/**
 * 直播接口 JSON 解析：分区树、分区/推荐/关注房间列表。网络请求和回退策略留在 LiveApi。
 */
final class LiveParsers {

    private LiveParsers() {
    }

    /** App 端两级分区树（xlive getAreaList） */
    static void parseAppAreas(JSONObject o, List<LiveArea> out) {
        if (o.optInt("code") != 0) return;
        JSONObject d = o.optJSONObject("data");
        JSONArray groups = d == null ? null : d.optJSONArray("list");
        if (groups == null) return;
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) continue;
            // App 分区树里第一个组也叫「推荐」，和推荐流菜单项重复，跳过
            if ("推荐".equals(g.optString("name"))) continue;
            LiveArea a = new LiveArea();
            a.name = g.optString("name");
            JSONArray kids = g.optJSONArray("area_list");
            if (kids != null && kids.length() > 0) {
                for (int j = 0; j < kids.length(); j++) {
                    JSONObject k = kids.optJSONObject(j);
                    if (k == null) continue;
                    if (a.id == 0) a.id = k.optInt("parent_id", 0);
                    LiveAreaRules.addChild(a, k.optInt("id"), k.optString("name"));
                }
            }
            out.add(a);
        }
    }

    /** web xlive 分区树 */
    static void parseXliveAreas(JSONObject o, List<LiveArea> out) {
        if (o.optInt("code") != 0) return;
        JSONObject d = o.optJSONObject("data");
        JSONArray arr = d == null ? null : d.optJSONArray("data");
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject g = arr.optJSONObject(i);
            if (g == null) continue;
            LiveArea a = new LiveArea();
            a.id = g.optInt("id");
            a.name = g.optString("name");
            if ("推荐".equals(a.name)) continue;
            JSONArray kids = g.optJSONArray("list");
            if (kids != null) {
                for (int j = 0; j < kids.length(); j++) {
                    JSONObject k = kids.optJSONObject(j);
                    if (k == null) continue;
                    LiveAreaRules.addChild(a, k.optInt("id"), k.optString("name"));
                }
            }
            out.add(a);
        }
    }

    /** 老接口一级分区（只有一级） */
    static void parseV1Areas(JSONObject o, List<LiveArea> out) {
        if (o.optInt("code") != 0) return;
        JSONArray arr = o.optJSONArray("data");
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject g = arr.optJSONObject(i);
            if (g == null) continue;
            LiveArea a = new LiveArea();
            a.id = g.optInt("id");
            a.name = g.optString("name");
            if ("推荐".equals(a.name)) continue;
            out.add(a);
        }
    }

    /** App 端分区房间列表；接口要求退回老接口时返回 null。 */
    static Page parseAppAreaRooms(JSONObject o, int pageNo) {
        if (o.optInt("code") != 0) return null;
        JSONObject d = o.optJSONObject("data");
        Page page = new Page();
        JSONArray arr = d == null ? null : d.optJSONArray("list");
        if (arr != null && arr.length() > 0) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                CardItem c = new CardItem();
                c.type = CardItem.TYPE_LIVE;
                c.roomId = it.optLong("roomid");
                if (c.roomId <= 0) c.roomId = it.optLong("room_id");
                c.title = it.optString("title");
                c.author = it.optString("uname");
                c.cover = fixPic(firstNonEmpty(
                        it.optString("cover"),
                        it.optString("cover_from_user"),
                        it.optString("system_cover"),
                        it.optString("keyframe")));
                c.badge = firstNonEmpty(it.optString("area_name"),
                        it.optString("area"), "直播");
                c.duration = formatCount(it.optLong("online")) + "人观看";
                c.living = true;
                if (c.roomId <= 0) continue;
                page.items.add(c);
            }
        }
        int count = d == null ? 0 : d.optInt("count", 0);
        page.hasMore = pageNo * 20 < count;
        if (page.items.size() > 0 || count == 0) return page;
        return null;
    }

    /** 解析 room/v3/area/getRoomList 的返回 */
    static Page parseLiveRoomList(JSONObject o) {
        JSONObject data = o.optJSONObject("data");
        Page page = new Page();
        if (data == null) return page;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) return page;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_LIVE;
            c.roomId = it.optLong("roomid");
            c.title = it.optString("title");
            c.author = it.optString("uname");
            c.cover = fixPic(firstNonEmpty(
                    it.optString("user_cover"),
                    it.optString("system_cover"),
                    it.optString("cover")));
            c.badge = it.optString("area_name", "直播");
            c.duration = formatCount(it.optLong("online")) + "人观看";
            c.living = true;
            if (c.roomId <= 0) continue;
            page.items.add(c);
        }
        page.hasMore = page.items.size() >= 20;
        return page;
    }

    /** 系统推荐直播（老接口） */
    static Page parseLiveList(JSONObject o) {
        JSONObject data = o.optJSONObject("data");
        Page page = new Page();
        if (data == null) return page;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) return page;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_LIVE;
            c.roomId = it.optLong("roomid");
            c.title = it.optString("title");
            c.author = it.optString("uname");
            c.cover = fixPic(firstNonEmpty(
                    it.optString("user_cover"),
                    it.optString("system_cover"),
                    it.optString("cover")));
            c.badge = it.optString("area_name", "直播");
            c.duration = formatCount(it.optLong("online")) + "人观看";
            c.living = true;
            if (c.roomId <= 0) continue;
            page.items.add(c);
        }
        page.hasMore = page.items.size() >= 20;
        return page;
    }

    /** App 端推荐直播 feed；失败或空页返回 null，由调用方退回 liveList。 */
    static Page parseRecommend(JSONObject o) {
        if (o.optInt("code") != 0) return null;
        JSONObject data = o.optJSONObject("data");
        JSONArray cards = data == null ? null : data.optJSONArray("card_list");
        Page page = new Page();
        if (cards != null) {
            for (int i = 0; i < cards.length(); i++) {
                JSONObject card = cards.optJSONObject(i);
                if (card == null) continue;
                String type = card.optString("card_type");
                JSONObject holder = card.optJSONObject("card_data");
                JSONObject it = holder == null ? null : holder.optJSONObject(type);
                if (it == null) continue;
                if (it.optBoolean("is_ad", false)) continue;      // 广告卡不显示
                CardItem c = new CardItem();
                c.type = CardItem.TYPE_LIVE;
                c.roomId = it.optLong("id");                      // 实测与 link 里的房间号一致
                c.title = firstNonEmpty(it.optString("title"), it.optString("subtitle"));
                c.author = it.optString("uname");
                c.cover = fixPic(firstNonEmpty(
                        it.optString("cover"),
                        it.optString("keyframe"),
                        it.optString("system_cover")));
                c.badge = firstNonEmpty(it.optString("area_name"), "直播");
                c.duration = formatCount(it.optLong("online")) + "人观看";
                c.living = true;
                if (c.roomId <= 0 || TextUtils.isEmpty(c.title)) continue;
                page.items.add(c);
            }
        }
        page.hasMore = page.items.size() >= 15;
        if (!page.items.isEmpty()) return page;
        return null;
    }
}