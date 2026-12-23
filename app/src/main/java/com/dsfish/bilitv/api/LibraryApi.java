package com.dsfish.bilitv.api;

import android.text.TextUtils;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.HistoryProgress;
import com.dsfish.bilitv.util.Sp;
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

final class LibraryApi {
    /**
     * 当前登录账号的收藏夹列表。
     * 参考 PiliPlus：两个接口分开拉——
     *   created/list-all 给出「我创建的」（只有 id / 标题 / 数量，没有封面）；
     *   collected/list 给出「我收藏的」（有封面和创建者）。
     * 默认收藏夹由接口排在第一个，这里不再重排。
     */
    public static List<FavFolder> favFolders() throws Exception {
        long mid = 0;
        try {
            mid = Long.parseLong(Sp.get("uid", "0"));
        } catch (Exception ignored) {
        }
        if (mid <= 0) throw new Exception("需要登录");

        List<FavFolder> out = new ArrayList<>();

        JSONObject o1 = getJson(API + "/x/v3/fav/folder/created/list-all?up_mid=" + mid
                + "&type=2&web_location=333.1387", REF_WWW);
        JSONObject d1 = o1.optJSONObject("data");
        JSONArray l1 = d1 == null ? null : d1.optJSONArray("list");
        if (l1 != null) {
            for (int i = 0; i < l1.length(); i++) {
                JSONObject it = l1.optJSONObject(i);
                if (it == null) continue;
                FavFolder f = new FavFolder();
                f.id = it.optLong("id");
                f.title = it.optString("title");
                f.mediaCount = it.optInt("media_count");
                f.priv = (it.optInt("attr") & 1) == 1;
                f.mine = true;
                f.mid = mid;
                if (f.id > 0) out.add(f);
            }
        }

        // 收藏的别人的收藏夹：失败（未授权 / 没有）不影响自己那份
        try {
            JSONObject o2 = getJson(API + "/x/v3/fav/folder/collected/list?up_mid=" + mid
                    + "&ps=50&pn=1&platform=web", REF_WWW);
            JSONObject d2 = o2.optJSONObject("data");
            JSONArray l2 = d2 == null ? null : d2.optJSONArray("list");
            if (l2 != null) {
                for (int i = 0; i < l2.length(); i++) {
                    JSONObject it = l2.optJSONObject(i);
                    if (it == null) continue;
                    FavFolder f = new FavFolder();
                    f.id = it.optLong("id");
                    f.title = it.optString("title");
                    f.mediaCount = it.optInt("media_count");
                    f.cover = fixPic(it.optString("cover"));
                    f.mine = false;
                    JSONObject up = it.optJSONObject("upper");
                    if (up != null) {
                        f.upperName = up.optString("name");
                        f.mid = up.optLong("mid");
                    }
                    if (f.id > 0) out.add(f);
                }
            }
        } catch (Exception e) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "fav collected failed: " + e.getMessage());
        }

        com.dsfish.bilitv.AppLog.i("BiliTV", "fav folders=" + out.size());
        if (out.isEmpty()) throw new Exception("还没有收藏夹");
        return out;
    }

    /** 收藏夹封面：created/list-all 不带封面，单独查一次元数据；失败返回空串（卡片会用占位图） */
    public static String favFolderCover(long mediaId) {
        try {
            JSONObject o = getJson(API + "/x/v3/fav/folder/info?media_id=" + mediaId, REF_WWW);
            JSONObject d = o.optJSONObject("data");
            return d == null ? "" : fixPic(d.optString("cover"));
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 收藏夹里的视频（每页 20，按收藏时间倒序）。
     * 失效视频保留并标记（卡片显示「已失效」，点击不播）；
     * 音频（type=12）/ 视频合集（type=21）暂不展示，见交接文档遗留项。
     */
    public static Page favVideos(long mediaId, int pn) throws Exception {
        Page page = new Page();
        Map<String, String> p = new HashMap<>();
        p.put("media_id", String.valueOf(mediaId));
        p.put("pn", String.valueOf(pn));
        p.put("ps", "20");
        p.put("platform", "web");
        p.put("order", "mtime");
        JSONObject o = getJson(signedUrl(API + "/x/v3/fav/resource/list", p), REF_WWW);
        JSONObject data = o.optJSONObject("data");
        if (data == null) {
            int code = o.optInt("code", 0);
            if (code == -403) throw new Exception("没有权限查看这个收藏夹");
            page.hasMore = false;
            return page;
        }
        JSONArray medias = data.optJSONArray("medias");
        JSONObject info = data.optJSONObject("info");
        if (info != null) page.total = info.optInt("media_count", 0);
        if (medias != null) {
            for (int i = 0; i < medias.length(); i++) {
                JSONObject m = medias.optJSONObject(i);
                if (m == null) continue;
                if (m.optInt("type") != 2) continue;      // 只保留视频稿件
                CardItem c = new CardItem();
                c.type = CardItem.TYPE_VIDEO;
                c.title = m.optString("title");
                c.cover = fixPic(m.optString("cover"));
                c.bvid = firstNonEmpty(m.optString("bvid"), m.optString("bv_id"));
                JSONObject up = m.optJSONObject("upper");
                if (up != null) {
                    c.author = up.optString("name");
                    c.mid = up.optLong("mid");
                }
                long dur = m.optLong("duration", 0);
                c.badge = formatDuration(dur);
                JSONObject cnt = m.optJSONObject("cnt_info");
                c.duration = cnt == null ? "" : formatCount(cnt.optLong("play")) + "次观看";
                if (m.optInt("attr", 0) != 0 || TextUtils.isEmpty(c.bvid)) {
                    c.invalid = true;
                    c.corner = "已失效";
                }
                page.items.add(c);
            }
        }
        page.hasMore = data.optBoolean("has_more", false);
        return page;
    }


    public static Page history(long max, long viewAt, String business) throws Exception {
        Page page = new Page();
        long curMax = max;
        long curViewAt = viewAt;
        String curBiz = business == null ? "" : business;

        // 云端历史是「游标」翻页：下一页要带上一条目的 max / view_at / business。
        // 拉到的条目可能全是直播等我们不展示的类型，所以内部多翻几页凑够一屏。
        for (int round = 0; round < 6; round++) {
            Map<String, String> p = new HashMap<>();
            p.put("ps", "20");
            p.put("max", String.valueOf(curMax));
            p.put("view_at", String.valueOf(curViewAt));
            if (!TextUtils.isEmpty(curBiz)) p.put("business", curBiz);
            String url = signedUrl(API + "/x/web-interface/history/cursor", p);

            JSONObject o = getJson(url, REF_WWW);
            JSONObject data = o.optJSONObject("data");
            if (data == null) {
                if (round == 0) page.hasMore = false;
                return page;
            }
            JSONArray arr = data.optJSONArray("list");
            if (arr == null || arr.length() == 0) {
                page.hasMore = false;
                if (round == 0) return page;
                return page;
            }

            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.getJSONObject(i);
                JSONObject history = it.optJSONObject("history");
                if (history == null) continue;
                String biz = history.optString("business");

                CardItem c = new CardItem();
                c.type = CardItem.TYPE_VIDEO;
                c.title = it.optString("title");
                c.cover = fixPic(it.optString("cover"));
                c.author = it.optString("author_name");
                c.mid = it.optLong("author_mid");
                long dur = it.optLong("duration", 0);
                long progress = it.optLong("progress", 0);
                // 已看完（看到片尾 5 秒内或 98% 以上）：点进来从头播，别停在片尾
                boolean finished = HistoryProgress.isFinished(dur, progress);
                // 上次看到的位置（毫秒）：点历史卡片进入播放时跳到这继续看
                c.progressMs = HistoryProgress.resumeMs(dur, progress);
                // 最后观看时间（unix 秒）：卡片副标题显示「今天 20:15」这类时间
                c.watchAt = firstPositive(it.optLong("view_at", 0), history.optLong("view_at", 0));
                // 封面右下角：有进度显示"已看 x:xx" / "已看完"，否则显示总时长
                if (finished) {
                    c.badge = "已看完";
                } else {
                    c.badge = progress > 0 ? "已看 " + formatDuration(progress) : formatDuration(dur);
                }
                // 副标题只放作者 + 总时长，避免被截断
                c.duration = dur > 0 ? formatDuration(dur) : formatCount(it.optLong("play")) + "次观看";

                if ("archive".equals(biz)) {
                    c.bvid = history.optString("bvid");
                    if (TextUtils.isEmpty(c.bvid)) continue;
                    // 多 P 稿件：history 里带的是当时看的那一 P 的 cid
                    c.cid = history.optLong("cid", 0);
                } else if ("pgc".equals(biz)) {
                    // 番剧/影视：只有 ep_id，进详情页时再反查 season
                    c.epId = firstPositive(
                            history.optLong("epid"),
                            history.optLong("ep_id"),
                            it.optLong("epid"),
                            it.optLong("ep_id"),
                            history.optLong("kid"));
                    if (c.epId <= 0) continue;
                    c.corner = "番剧";
                } else {
                    // 直播等其余类型不展示
                    continue;
                }
                page.items.add(c);
            }

            // 游标是个对象（不是数字）：{"max":…,"view_at":…,"business":"archive"}
            // 老代码当成数字取，永远得到 0，于是只看得到最新的 20 条。
            JSONObject cur = data.optJSONObject("cursor");
            long nextMax = 0;
            long nextViewAt = 0;
            String nextBiz = "";
            if (cur != null) {
                nextMax = cur.optLong("max", 0);
                nextViewAt = cur.optLong("view_at", 0);
                nextBiz = cur.optString("business");
            } else {
                // 极少数情况下接口仍返回平铺字段
                nextMax = data.optLong("cursor", 0);
                nextViewAt = data.optLong("cursor_view_at", 0);
            }
            page.nextOffset = String.valueOf(nextMax);
            page.nextViewAt = nextViewAt;
            page.nextBusiness = nextBiz;

            boolean stuck = nextMax == 0 || nextViewAt == 0
                    || (nextMax == curMax && nextViewAt == curViewAt);
            if (stuck) {
                page.hasMore = false;
                return page;
            }
            curMax = nextMax;
            curViewAt = nextViewAt;
            curBiz = nextBiz;

            if (!page.items.isEmpty()) {
                page.hasMore = true;
                return page;
            }
        }
        page.hasMore = curMax != 0 && curViewAt != 0;   // 连续几页都被过滤，留给下次继续
        return page;
    }

}

