package com.dsfish.bilitv.api;

import android.text.TextUtils;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.PlaySettings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import com.dsfish.bilitv.api.BiliApi.*;
import static com.dsfish.bilitv.api.BiliApi.API;
import static com.dsfish.bilitv.api.BiliApi.REF_WWW;
import static com.dsfish.bilitv.api.ApiUtils.*;
import static com.dsfish.bilitv.api.PlayUrlSupport.*;
import static com.dsfish.bilitv.api.CdnApi.applyCdnPreference;

final class PgcApi {
    /** season_type: 1=番剧 2=影视（首页影视 Tab 用，角标按类型自动标） */
    public static Page pgcRank(int seasonType, int pageNo) throws Exception {
        return pgcRank(seasonType, pageNo, seasonType == 1 ? "番剧" : "影视");
    }

    /**
     * PGC 总榜（PiliPlus 的 VideoHttp.pgcRankList 同款接口，读 result.list）。
     * 只有番剧（season_type=1）走这个，其余类型 PiliPlus 走 pgcSeasonRank。
     */
    public static Page pgcRank(int seasonType, int pageNo, String corner) throws Exception {
        String url = API + "/pgc/web/rank/list?day=3&season_type=" + seasonType;
        return parsePgcRank(url, "result", corner, pageNo);
    }

    /**
     * PGC 分类榜（PiliPlus 的 VideoHttp.pgcSeasonRankList 同款接口，读 data.list）。
     * 国创 4 / 记录 3 / 电影 2 / 剧集 5 / 综艺 7 用这个，条目比 pgcRank 多一倍（约 100 条 vs 46~50）。
     */
    public static Page pgcSeasonRank(int seasonType, String corner, int pageNo) throws Exception {
        String url = API + "/pgc/season/rank/web/list?day=3&season_type=" + seasonType;
        return parsePgcRank(url, "data", corner, pageNo);
    }

    /** 两个 PGC 榜字段完全一致，只有外层容器不同（result / data），共用一个解析 */
    static Page parsePgcRank(String url, String rootKey, String corner, int pageNo)
            throws Exception {
        JSONObject o = new JSONObject(Http.get(url, REF_WWW));
        if (o.optInt("code") != 0) {
            throw new Exception(o.optString("message", "排行榜获取失败"));
        }
        JSONObject result = o.optJSONObject(rootKey);
        Page page = new Page();
        if (result == null) return page;
        JSONArray arr = result.optJSONArray("list");
        if (arr == null) return page;

        int start = (pageNo - 1) * 20;
        int end = Math.min(start + 20, arr.length());
        for (int i = start; i < end; i++) {
            JSONObject it = arr.getJSONObject(i);
            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.seasonId = it.optLong("season_id");
            c.title = it.optString("title");
            c.cover = fixPic(firstNonEmpty(
                    it.optString("ss_horizontal_cover"),
                    it.optString("ss_vertical_cover"),
                    it.optString("cover")));
            JSONObject newEp = it.optJSONObject("new_ep");
            c.badge = newEp != null ? newEp.optString("index_show") : "";
            JSONObject stat = it.optJSONObject("stat");
            c.duration = stat != null ? formatCount(stat.optLong("view")) + "次观看" : "";
            String rating = it.optString("rating");
            if (!TextUtils.isEmpty(rating) && !"null".equals(rating)) {
                c.author = rating.contains("分") ? "评分 " + rating : "评分 " + rating + "分";
            }
            c.corner = corner == null ? "" : corner;
            if (c.seasonId <= 0) continue;
            page.items.add(c);
        }
        page.hasMore = end < arr.length();
        return page;
    }

    /** 番剧/影视详情（按 season_id） */
    public static Season pgcSeason(long seasonId) throws Exception {
        return parseSeason(API + "/pgc/view/web/season?season_id=" + seasonId);
    }

    /** 番剧/影视详情（按 ep_id，历史记录里只有 ep_id 时用） */
    public static Season pgcSeasonByEp(long epId) throws Exception {
        return parseSeason(API + "/pgc/view/web/season?ep_id=" + epId);
    }

    static Season parseSeason(String url) throws Exception {
        JSONObject o = new JSONObject(Http.get(url, REF_WWW));
        if (o.optInt("code") != 0) {
            throw new Exception(o.optString("message", "番剧信息获取失败"));
        }
        JSONObject result = o.optJSONObject("result");
        if (result == null) throw new Exception("无番剧信息");

        Season s = new Season();
        s.seasonId = result.optLong("season_id");
        s.title = firstNonEmpty(result.optString("season_title"), result.optString("title"));
        s.cover = fixPic(firstNonEmpty(
                result.optString("ss_horizontal_cover"),
                result.optString("cover")));
        s.evaluate = result.optString("evaluate");
        JSONObject rating = result.optJSONObject("rating");
        if (rating != null) {
            double score = rating.optDouble("score", 0);
            if (score > 0) s.rating = String.valueOf(score) + "分";
        }
        JSONObject newEp = result.optJSONObject("new_ep");
        if (newEp != null) s.subtitle = newEp.optString("index_show");

        JSONArray episodes = result.optJSONArray("episodes");
        if (episodes == null || episodes.length() == 0) {
            // 少数剧集挂在 main_section 下
            JSONObject main = result.optJSONObject("main_section");
            if (main != null) episodes = main.optJSONArray("episodes");
        }
        if (episodes != null) {
            for (int i = 0; i < episodes.length(); i++) {
                JSONObject it = episodes.getJSONObject(i);
                Ep ep = new Ep();
                ep.epId = it.optLong("ep_id");
                ep.cid = it.optLong("cid");
                ep.aid = it.optLong("aid");
                ep.bvid = it.optString("bvid");
                ep.index = it.optString("title");
                ep.longTitle = it.optString("long_title");
                ep.cover = fixPic(it.optString("cover"));
                ep.durationMs = it.optLong("duration");
                ep.badge = it.optString("badge");
                if (ep.epId <= 0) continue;
                s.episodes.add(ep);
            }
        }
        if (s.episodes.isEmpty()) throw new Exception("该番剧暂无可播放剧集");
        return s;
    }

    /** 番剧单集 cid（弹幕 oid）；playurl 没带 cid 时用详情接口兜底 */
    public static long pgcCid(long epId) {
        try {
            Season st = pgcSeasonByEp(epId);
            for (Ep ep : st.episodes) {
                if (ep.epId == epId && ep.cid > 0) return ep.cid;
            }
        } catch (Exception e) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "pgcCid failed ep=" + epId + " " + e);
        }
        return 0;
    }

    /** 番剧单集时长（毫秒）；playurl 的 timelength 为 0 时（部分付费/预告集）用它兜底 */
    public static long pgcEpDuration(long epId) {
        try {
            Season st = pgcSeasonByEp(epId);
            for (Ep ep : st.episodes) {
                if (ep.epId == epId && ep.durationMs > 0) return ep.durationMs;
            }
        } catch (Exception e) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "pgcEpDuration failed ep=" + epId + " " + e);
        }
        return 0;
    }

    public static PgcUrl pgcUrl(long epId, int qn) throws Exception {
        return pgcUrl(epId, qn, true, com.dsfish.bilitv.BuildConfig.PREFER_HEVC ? 12 : 7);
    }

    /**
     * @param allowDolby false = 只用 AAC（默认关闭杜比，取流时直接选 AAC）
     * @param preferCodec 首选视频编码：12 = HEVC，7 = AVC；首选给不出更高档位时自动换另一种
     */
    public static PgcUrl pgcUrl(long epId, int qn, boolean allowDolby, int preferCodec) throws Exception {
        String url = API + "/pgc/player/web/playurl?ep_id=" + epId
                + "&qn=" + qn
                + "&fnval=4048&fnver=0&fourk=1&high_quality=1"
                + "&dolby=5&panorama=1"
                + (PlaySettings.tryLook1080() ? "&try_look=1" : "");
        JSONObject o = new JSONObject(Http.get(url, "https://www.bilibili.com/bangumi/play/ep" + epId));
        if (o.optInt("code") != 0) {
            throw new Exception(o.optString("message", "番剧播放失败"));
        }
        JSONObject r = o.optJSONObject("result");
        if (r == null) r = o.optJSONObject("data");
        if (r == null) throw new Exception("番剧无播放数据");

        PgcUrl p = new PgcUrl();
        p.quality = r.optInt("quality", 0);
        p.cid = r.optLong("cid", 0);
        p.durationMs = r.optLong("timelength", 0);
        p.preview = r.optInt("is_preview", 0) == 1;
        p.errorCode = r.optInt("error_code", 0);

        // ---------- DASH：按菜单选的解码方式挑视频轨 + 音频轨 ----------
        JSONObject dash = r.optJSONObject("dash");
        if (dash != null) {
            DashPick pick = pickDash(dash, qn, allowDolby, preferCodec, "pgc");
            if (pick.video != null && pick.audio != null) {
                p.videoUrls.addAll(trackCandidates(pick.video));
                p.audioUrls.addAll(trackCandidates(pick.audio));
                // 并发探测挑一个能连通的，并把它挪到候选列表首位（播放器回退时优先用它）
                applyCdnPreference(p.videoUrls);
                applyCdnPreference(p.audioUrls);
                p.videoUrl = pickUrlFast(p.videoUrls);
                p.audioUrl = pickUrlFast(p.audioUrls);
                moveToFront(p.videoUrls, p.videoUrl);
                moveToFront(p.audioUrls, p.audioUrl);
                p.videoId = pick.video.optInt("id");
                p.videoCodec = pick.videoCodec;
                p.audioCodec = pick.audioCodec;
                p.accept.addAll(pick.accept);
                com.dsfish.bilitv.AppLog.i("BiliTV", "pgc dash: videoId=" + p.videoId
                        + " codec=" + (p.videoCodec == 12 ? "HEVC" : "AVC")
                        + " audio=" + p.audioCodec
                        + " tracks=" + p.accept
                        + " v=" + shortUrl(p.videoUrl) + " a=" + shortUrl(p.audioUrl));
            } else {
                com.dsfish.bilitv.AppLog.w("BiliTV", "pgc dash unusable: video=" + (pick.video != null)
                        + " audio=" + (pick.audio != null));
            }
        }

        // ---------- MP4 兜底 ----------
        JSONArray durl = r.optJSONArray("durl");
        if (durl != null && durl.length() > 0) {
            p.urls.addAll(durlCandidates(durl));
            p.url = p.urls.isEmpty() ? "" : p.urls.get(0);
        }

        if (TextUtils.isEmpty(p.videoUrl) && p.urls.isEmpty()) {
            throw new Exception("该剧集需要大会员，或当前地区无法播放");
        }

        if (p.accept.isEmpty()) {
            JSONArray acc = r.optJSONArray("accept_quality");
            if (acc != null) {
                for (int i = 0; i < acc.length(); i++) p.accept.add(acc.getInt(i));
            }
        }
        return p;
    }

}

