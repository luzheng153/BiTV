package com.dsfish.bilitv.api;

import com.dsfish.bilitv.model.CardItem;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.dsfish.bilitv.api.ApiUtils.*;
import static com.dsfish.bilitv.api.BiliApi.API;
import static com.dsfish.bilitv.api.BiliRequest.getJson;

/**
 * UP 主空间「合集和系列」接口：
 * - 列表：/x/polymer/web-space/seasons_series_list（合集在前、系列在后，翻完所有页）
 * - 合集视频：/x/polymer/web-space/seasons_archives_list（season_id + page_num）
 * - 系列视频：/x/series/archives（series_id + pn）
 *
 * 这些接口游客也能看，不要求登录；与投稿列表的登录门槛不同。
 */
final class SpaceCollectionApi {

    private static final int LIST_PAGE_SIZE = 20;
    private static final int LIST_MAX_PAGES = 10;
    private static final int VIDEO_PAGE_SIZE = 30;
    private static final String REF_SPACE = "https://space.bilibili.com/";

    private SpaceCollectionApi() {
    }

    static List<BiliApi.UpCollection> upCollections(long mid) throws Exception {
        if (mid <= 0) throw new Exception("缺少 UP 主信息");
        List<BiliApi.UpCollection> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String ref = REF_SPACE + mid;

        for (int pn = 1; pn <= LIST_MAX_PAGES; pn++) {
            String url = API + "/x/polymer/web-space/seasons_series_list?mid=" + mid
                    + "&page_num=" + pn + "&page_size=" + LIST_PAGE_SIZE;
            JSONObject o = getJson(url, ref);
            JSONObject data = o.optJSONObject("data");
            JSONObject lists = data == null ? null : data.optJSONObject("items_lists");
            if (lists == null) break;

            int before = out.size();
            parseCollectionList(lists.optJSONArray("seasons_list"), true, out, seen);
            parseCollectionList(lists.optJSONArray("series_list"), false, out, seen);

            JSONObject page = lists.optJSONObject("page");
            int total = page != null ? page.optInt("total", -1) : -1;
            if (total >= 0 && out.size() >= total) break;
            // 当前页没有新条目（空页 / 全是重复项）就停，避免无限翻页
            if (out.size() == before) break;
        }
        return out;
    }

    private static void parseCollectionList(JSONArray arr, boolean season,
                                            List<BiliApi.UpCollection> out, Set<String> seen) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            JSONObject meta = item == null ? null : item.optJSONObject("meta");
            if (meta == null) continue;

            long id = season ? meta.optLong("season_id", 0) : meta.optLong("series_id", 0);
            if (id <= 0) continue;

            BiliApi.UpCollection c = new BiliApi.UpCollection();
            c.season = season;
            c.id = id;
            // 合集 meta.name 常是「合集·xxx」，meta.title 是纯标题；没有 title 时再用 name
            c.name = firstNonEmpty(meta.optString("title"), meta.optString("name"));
            c.cover = fixPic(firstNonEmpty(meta.optString("cover"), meta.optString("pic")));
            c.total = meta.optLong("total", 0);
            if (seen.add(c.key())) out.add(c);
        }
    }

    static BiliApi.Page upCollectionVideos(long mid, BiliApi.UpCollection collection,
                                           int pageNo) throws Exception {
        if (mid <= 0 || collection == null || collection.id <= 0) {
            throw new Exception("缺少合集信息");
        }
        int pn = Math.max(1, pageNo);
        String ref = REF_SPACE + mid;
        String url;
        if (collection.season) {
            url = API + "/x/polymer/web-space/seasons_archives_list?mid=" + mid
                    + "&season_id=" + collection.id
                    + "&sort_reverse=false&page_size=" + VIDEO_PAGE_SIZE
                    + "&page_num=" + pn + "&web_location=333.1387";
        } else {
            url = API + "/x/series/archives?mid=" + mid
                    + "&series_id=" + collection.id
                    + "&sort=desc&ps=" + VIDEO_PAGE_SIZE + "&pn=" + pn
                    + "&web_location=333.1387";
        }

        JSONObject o = getJson(url, ref);
        JSONObject data = o.optJSONObject("data");
        BiliApi.Page page = new BiliApi.Page();
        if (data == null) {
            page.hasMore = false;
            return page;
        }
        JSONArray arr = data.optJSONArray("archives");
        if (arr == null) {
            page.hasMore = false;
            return page;
        }

        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.bvid = it.optString("bvid");
            if (c.bvid.isEmpty()) continue;
            c.aid = it.optLong("aid", 0);
            c.mid = mid;
            c.title = it.optString("title");
            c.cover = fixPic(it.optString("pic"));
            c.badge = formatDuration(it.optLong("duration", 0));
            JSONObject stat = it.optJSONObject("stat");
            long view = stat != null ? stat.optLong("view", 0) : 0;
            c.duration = formatCount(view) + "次观看";
            page.items.add(c);
        }

        JSONObject pageObj = data.optJSONObject("page");
        int total = pageObj != null ? pageObj.optInt("total", 0) : 0;
        page.total = total;
        if (total > 0) {
            page.hasMore = pn * VIDEO_PAGE_SIZE < total;
        } else {
            page.hasMore = arr.length() >= VIDEO_PAGE_SIZE;
        }
        return page;
    }
}