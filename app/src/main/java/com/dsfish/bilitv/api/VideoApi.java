package com.dsfish.bilitv.api;

import android.text.TextUtils;
import com.dsfish.bilitv.util.PlaySettings;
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
import static com.dsfish.bilitv.api.PlayUrlSupport.*;
import static com.dsfish.bilitv.api.CdnApi.applyCdnPreference;

final class VideoApi {
    /** 取视频时长（毫秒）——分轨播放时 ExoPlayer 拿不到时长，进度条需要它 */
    public static long videoDuration(String bvid) {
        try {
            JSONObject o = getJson(API + "/x/web-interface/view?bvid=" + bvid, REF_WWW);
            JSONObject d = o.optJSONObject("data");
            if (d == null) return 0;
            return d.optLong("duration", 0) * 1000L;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 取视频 cid */
    public static long videoCid(String bvid) throws Exception {
        JSONObject o = getJson(API + "/x/web-interface/view?bvid=" + bvid, REF_WWW);
        return o.getJSONObject("data").optLong("cid");
    }

    public static VideoInfo videoInfo(String bvid) throws Exception {
        JSONObject o = getJson(API + "/x/web-interface/view?bvid=" + bvid, REF_WWW);
        JSONObject d = o.getJSONObject("data");
        VideoInfo v = new VideoInfo();
        v.aid = d.optLong("aid");
        v.title = d.optString("title");
        v.cid = d.optLong("cid");
        v.durationMs = d.optLong("duration", 0) * 1000L;
        v.upowerExclusive = d.optBoolean("is_upower_exclusive", false);
        v.upowerPlay = d.optBoolean("is_upower_play", false);
        v.upowerPreview = d.optBoolean("is_upower_preview", false);
        JSONObject dim = d.optJSONObject("dimension");
        if (dim != null) {
            v.width = dim.optInt("width");
            v.height = dim.optInt("height");
        }
        JSONArray pgs = d.optJSONArray("pages");
        if (pgs != null) {
            for (int i = 0; i < pgs.length(); i++) {
                JSONObject p = pgs.optJSONObject(i);
                if (p == null) continue;
                Pg g = new Pg();
                g.page = p.optInt("page", i + 1);
                g.cid = p.optLong("cid");
                g.part = p.optString("part");
                g.durationMs = p.optLong("duration", 0) * 1000L;
                if (g.cid > 0) v.pages.add(g);
            }
        }
        // 单 P 视频但属于「合集」（ugc_season）：B 站把合集的每一集当作播放列表，
        // 分P 只有一个，所以这里用合集剧集填充 pages，带 bvid 表示换集要换视频
        if (v.pages.size() <= 1) {
            JSONObject season = d.optJSONObject("ugc_season");
            if (season != null) {
                java.util.List<Pg> eps = new java.util.ArrayList<>();
                JSONArray secs = season.optJSONArray("sections");
                int idx = 1;
                if (secs != null) {
                    for (int i = 0; i < secs.length(); i++) {
                        JSONObject sec = secs.optJSONObject(i);
                        if (sec == null) continue;
                        JSONArray arr = sec.optJSONArray("episodes");
                        if (arr == null) continue;
                        for (int j = 0; j < arr.length(); j++) {
                            JSONObject e = arr.optJSONObject(j);
                            if (e == null) continue;
                            Pg g = new Pg();
                            g.page = idx++;
                            g.bvid = e.optString("bvid");
                            g.cid = e.optLong("cid");
                            g.part = e.optString("title");
                            JSONObject arc = e.optJSONObject("arc");
                            long dur = arc != null ? arc.optLong("duration", 0)
                                    : e.optLong("duration", 0);
                            g.durationMs = dur * 1000L;
                            if (g.cid > 0 && !TextUtils.isEmpty(g.bvid)) eps.add(g);
                        }
                    }
                }
                if (eps.size() > 1) {
                    v.pages.clear();
                    v.pages.addAll(eps);
                }
            }
        }
        return v;
    }

    /** 取视频字幕轨道列表（普通视频 / 番剧共用 /x/player/v2；未登录或没有字幕时返回空列表） */
    public static List<SubtitleTrack> subtitleTracks(String bvid, long cid, long epId)
            throws Exception {
        StringBuilder url = new StringBuilder(API).append("/x/player/v2?");
        boolean hasParam = false;
        if (!TextUtils.isEmpty(bvid)) {
            url.append("bvid=").append(bvid);
            hasParam = true;
        }
        if (cid > 0) {
            if (hasParam) url.append('&');
            url.append("cid=").append(cid);
            hasParam = true;
        }
        if (epId > 0) {
            if (hasParam) url.append('&');
            url.append("ep_id=").append(epId);
        }
        JSONObject o = getJson(url.toString(), REF_WWW);
        JSONObject data = o.optJSONObject("data");
        if (data == null) return new ArrayList<>();
        JSONObject sub = data.optJSONObject("subtitle");
        JSONArray arr = sub == null ? null : sub.optJSONArray("subtitles");
        List<SubtitleTrack> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject p = arr.optJSONObject(i);
            if (p == null) continue;
            String lan = p.optString("lan", "").trim();
            String u = p.optString("subtitle_url", "").trim();
            if (u.isEmpty()) continue;
            if (u.startsWith("//")) u = "https:" + u;
            SubtitleTrack t = new SubtitleTrack();
            t.lan = lan;
            t.label = p.optString("lan_doc", "").trim();
            if (t.label.isEmpty()) t.label = lan;
            t.url = u;
            out.add(t);
        }
        return out;
    }

    /** 拉取一条字幕 JSON（body:[{from,to,content}]）并转成毫秒时间轴 */
    public static List<SubtitleCue> subtitleCues(String url) throws Exception {
        List<SubtitleCue> out = new ArrayList<>();
        if (TextUtils.isEmpty(url)) return out;
        JSONObject o = getJson(url, REF_WWW);
        JSONArray body = o.optJSONArray("body");
        if (body == null) return out;
        for (int i = 0; i < body.length(); i++) {
            JSONObject p = body.optJSONObject(i);
            if (p == null) continue;
            String text = p.optString("content", "").trim();
            if (text.isEmpty()) continue;
            double from = p.optDouble("from", 0);
            double to = p.optDouble("to", 0);
            if (to <= from) continue;
            SubtitleCue c = new SubtitleCue();
            c.startMs = Math.max(0, Math.round(from * 1000.0));
            c.endMs = Math.max(c.startMs + 1, Math.round(to * 1000.0));
            c.text = text;
            out.add(c);
        }
        // 按开始时间排序，供 SubtitleTimeline 二分查找
        java.util.Collections.sort(out, new java.util.Comparator<SubtitleCue>() {
            @Override
            public int compare(SubtitleCue a, SubtitleCue b) {
                return Long.compare(a.startMs, b.startMs);
            }
        });
        return out;
    }

    /**
     * 上报观看进度，写进 B 站「历史记录」。
     * 视频：aid + cid + type=3；番剧：epid + type=4（不带 aid）。
     * 需要登录（SESSDATA + bili_jct），未登录直接跳过；失败不影响播放。
     */
    public static void reportHistory(long aid, long cid, long epid, long progressSec) throws Exception {
        if (!Sp.isLogin()) return;
        String csrf = cookieValue("bili_jct");
        if (TextUtils.isEmpty(csrf)) return;
        Map<String, String> f = new HashMap<>();
        if (epid > 0) {
            f.put("epid", String.valueOf(epid));
            f.put("type", "4");
        } else {
            if (aid <= 0 || cid <= 0) return;
            f.put("aid", String.valueOf(aid));
            f.put("cid", String.valueOf(cid));
            f.put("type", "3");
        }
        f.put("progress", String.valueOf(Math.max(0, progressSec)));
        f.put("csrf", csrf);
        Http.postForm(API + "/x/v2/history/report", REF_WWW, f);
    }

    /** B 站清晰度档位 → 显示名 */
    public static String qnName(int qn) {
        switch (qn) {
            case 127: return "4K 超清";
            case 126: return "杜比视界";
            case 125: return "真彩 HDR";
            case 120: return "4K";
            case 116: return "1080P 60帧";
            case 112: return "1080P 高码率";
            case 80: return "1080P";
            case 74: return "720P 60帧";
            case 64: return "720P";
            case 32: return "480P";
            case 16: return "360P";
            case 6: return "240P";
            default: return qn + "P";
        }
    }

    public static VideoUrl videoUrl(String bvid, long cid, int qn) throws Exception {
        return videoUrl(bvid, cid, qn, true, com.dsfish.bilitv.BuildConfig.PREFER_HEVC ? 12 : 7);
    }

    public static VideoUrl videoUrl(String bvid, long cid, int qn,
                                    boolean allowDolby, int preferCodec) throws Exception {
        VideoUrl v = new VideoUrl();

        // ---------- 1) DASH ----------
        Map<String, String> p = new HashMap<>();
        p.put("bvid", bvid);
        p.put("cid", String.valueOf(cid));
        p.put("qn", String.valueOf(qn));
        p.put("fnval", "4048");     // DASH：才有 HEVC 轨道和 1080P60 高码率
        p.put("fnver", "0");
        p.put("fourk", "1");
        p.put("high_quality", "1");
        // 照 PiliPlus 的取流参数补齐：WBI playurl 少了这些参数时服务端不认 try_look（实测仍只回 480P）
        p.put("voice_balance", "0");
        p.put("gaia_source", "pre-load");
        p.put("isGaiaAvoided", "true");
        p.put("web_location", "1315873");
        p.put("dm_img_list", "[]");
        p.put("dm_img_str", "V2ViR0wgMS4wIChPcGVuR0wgRVMgMi4wIENocm9taXVtKQ");
        p.put("dm_cover_img_str",
                "QU5HTEUgKE5WSURJQSwgTlZJRElBIEdlRm9yY2UgR1RYIDE2NjAgRGlyZWN0M0QxMSB2c181XzAgcF81XzApLCBvciBzaW1pbGFy");
        p.put("dm_img_inter", "{\"ds\":[],\"wh\":[0,0,0],\"of\":[0,0,0]}");
        // 免登录查看 1080P：仅未登录且设置里手动开启时附带（照 PiliPlus 的 tryLook）
        if (PlaySettings.tryLook1080()) p.put("try_look", "1");
        // 杜比音轨（30250 E-AC-3）必须显式带上 dolby / panorama，否则 B 站只给 AAC
        p.put("dolby", "5");
        p.put("panorama", "1");
        JSONObject data = null;
        try {
            JSONObject o = getJson(signedUrl(API + "/x/player/wbi/playurl", p), REF_WWW);
            data = o.optJSONObject("data");
        } catch (Exception e) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "video dash request failed: " + e.getMessage());
        }
        if (data != null) {
            v.quality = data.optInt("quality", 0);
            JSONObject dashObj = data.optJSONObject("dash");
            if (dashObj != null) {
                DashPick pick = pickDash(dashObj, qn, allowDolby, preferCodec, "video");
                if (pick.video != null && pick.audio != null) {
                    v.videoUrls.addAll(trackCandidates(pick.video));
                    v.audioUrls.addAll(trackCandidates(pick.audio));
                    applyCdnPreference(v.videoUrls);
                    applyCdnPreference(v.audioUrls);
                    v.videoUrl = pickUrlFast(v.videoUrls);
                    v.audioUrl = pickUrlFast(v.audioUrls);
                    moveToFront(v.videoUrls, v.videoUrl);
                    moveToFront(v.audioUrls, v.audioUrl);
                    v.videoId = pick.video.optInt("id");
                    v.videoCodec = pick.videoCodec;
                    v.audioCodec = pick.audioCodec;
                    v.accept.addAll(pick.accept);
                    com.dsfish.bilitv.AppLog.i("BiliTV", "video dash: videoId=" + v.videoId
                            + " codec=" + (v.videoCodec == 12 ? "HEVC" : "AVC")
                            + " audio=" + v.audioCodec + " tracks=" + v.accept
                            + " v=" + shortUrl(v.videoUrl) + " a=" + shortUrl(v.audioUrl));
                }
            }
            JSONArray durl0 = data.optJSONArray("durl");
            if (durl0 != null && durl0.length() > 0) {
                v.urls.addAll(durlCandidates(durl0));
            }
        }

        // ---------- 2) MP4 兜底 ----------
        if (v.videoUrl.isEmpty() && v.urls.isEmpty()) {
            Map<String, String> p2 = new HashMap<>();
            p2.put("bvid", bvid);
            p2.put("cid", String.valueOf(cid));
            p2.put("qn", String.valueOf(qn));
            p2.put("fnval", "1");      // MP4 单文件
            p2.put("fnver", "0");
            p2.put("fourk", "1");
            p2.put("platform", "html5");
            p2.put("high_quality", "1");
            p2.put("gaia_source", "pre-load");
            p2.put("isGaiaAvoided", "true");
            p2.put("web_location", "1315873");
            if (PlaySettings.tryLook1080()) p2.put("try_look", "1");
            JSONObject o2 = getJson(signedUrl(API + "/x/player/wbi/playurl", p2), REF_WWW);
            JSONObject d2 = o2.getJSONObject("data");
            JSONArray durl = d2.optJSONArray("durl");
            if (durl == null || durl.length() == 0) throw new Exception("无播放地址");
            v.urls.addAll(durlCandidates(durl));
            v.quality = d2.optInt("quality", 0);
            v.videoCodec = 7;
        }

        if (v.urls.isEmpty() && TextUtils.isEmpty(v.videoUrl)) throw new Exception("无播放地址");
        v.url = v.urls.isEmpty() ? "" : v.urls.get(0);
        if (v.accept.isEmpty()) {
            JSONArray acc = data != null ? data.optJSONArray("accept_quality") : null;
            if (acc != null) {
                for (int i = 0; i < acc.length(); i++) v.accept.add(acc.getInt(i));
            }
        }
        return v;
    }

}

