package com.dsfish.bilitv.api;

import android.text.TextUtils;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.RecommendFeedback;
import com.dsfish.bilitv.util.RecommendRules;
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
import static com.dsfish.bilitv.api.BiliApi.API;
import static com.dsfish.bilitv.api.BiliApi.REF_WWW;
import static com.dsfish.bilitv.api.BiliApi.REF_T;
import static com.dsfish.bilitv.api.BiliRequest.*;
import static com.dsfish.bilitv.api.ApiUtils.*;

final class RecommendApi {
    /**
     * 首页推荐。三种来源参考 PiliPlus 的 RcmdSource：
     * 0 App 端 / 1 Web 端 / 2 桌面端 / PC（默认）。
     */
    public static Page recommend(int freshIdx) throws Exception {
        switch (com.dsfish.bilitv.util.RecommendSettings.index()) {
            case 0:
                try {
                    return recommendApp(freshIdx);
                } catch (Exception e) {
                    // App 端偶发风控/失败时退 Web，保证首页有内容
                    com.dsfish.bilitv.AppLog.w("BiliTV", "app feed failed, fallback to web: " + e.getMessage());
                    return recommendWeb(freshIdx, false);
                }
            case 1:
                return recommendWeb(freshIdx, false);
            case 2:
            default:
                return recommendWeb(freshIdx, true);
        }
    }

    /** App 端：av → BV（B 站标准编码，App 推荐流只给 aid） */
    static final long BV_XOR = 23442827791579L;
    static final long BV_MASK = 2251799813685247L;
    static final long BV_MAX_AID = 1L << 51;
    static final int BV_BASE = 58;
    static final char[] BV_TABLE =
            "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf".toCharArray();
    private static final String BV_TABLE_STR = new String(BV_TABLE);

    public static String av2bv(long aid) {
        char[] b = {'B', 'V', '1', '0', '0', '0', '0', '0', '0', '0', '0', '0'};
        int i = b.length - 1;
        long tmp = (BV_MAX_AID | aid) ^ BV_XOR;
        while (tmp > 0) {
            b[i--] = BV_TABLE[(int) (tmp % BV_BASE)];
            tmp /= BV_BASE;
        }
        char t = b[3]; b[3] = b[9]; b[9] = t;
        t = b[4]; b[4] = b[7]; b[7] = t;
        return new String(b);
    }

    /** BV → av（反馈接口只收 aid；转化失败返回 0） */
    public static long bv2av(String bvid) {
        if (bvid == null) return 0;
        String s = bvid.trim();
        if (s.length() != 12 || !s.startsWith("BV1")) return 0;
        char[] b = s.toCharArray();
        char t = b[3]; b[3] = b[9]; b[9] = t;
        t = b[4]; b[4] = b[7]; b[7] = t;
        long tmp = 0;
        for (int i = 3; i < 12; i++) {
            int idx = BV_TABLE_STR.indexOf(b[i]);
            if (idx < 0) return 0;
            tmp = tmp * BV_BASE + idx;
        }
        return (tmp & BV_MASK) ^ BV_XOR;
    }

    /** App 端首页推荐：https://app.bilibili.com/x/v2/feed/index
     *  接口一页固定约 10 个视频，一次取 10 个；过滤后不足时再顺序补拉（最多 4 次请求）。 */
    static Page recommendApp(int freshIdx) throws Exception {
        final int targetCount = 10;
        final int maxRequests = 4;
        Page page = new Page();
        java.util.Set<String> seenBvids = new java.util.HashSet<>();

        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android "
                + "model/android_hd mobi_app/android_hd build/2001100 channel/master "
                + "innerVer/2001100 osVer/15 network/2");
        h.put("buvid", Sp.get("buvid3", ""));
        h.put("fp_local", "1111111111111111111111111111111111111111111111111111111111111111");
        h.put("fp_remote", "1111111111111111111111111111111111111111111111111111111111111111");
        h.put("session_id", "11111111");
        h.put("env", "prod");
        h.put("app-key", "android_hd");
        h.put("x-bili-trace-id", "11111111111111111111111111111111:1111111111111111:0:0");

        int used = 0;
        for (int req = 0; req < maxRequests && page.items.size() < targetCount; req++) {
            try {
                List<CardItem> items = fetchAppFeedPage(freshIdx + req, freshIdx, req, h);
                used = req + 1;
                if (items.isEmpty()) break;
                addUniqueCards(page.items, items, seenBvids, targetCount);
            } catch (Exception e) {
                // 首次请求失败照常抛错（上层会退回 Web 源）；续拉失败时保留已取到的视频
                if (req == 0) throw e;
                break;
            }
        }
        page.hasMore = page.items.size() >= 6;
        page.nextPage = freshIdx + Math.max(1, used);
        return page;
    }

    static List<CardItem> fetchAppFeedPage(int curFresh, int freshIdx, int req,
                                                  Map<String, String> h) throws Exception {
        Map<String, String> p = new HashMap<>();
        p.put("build", "8430300");
        p.put("c_locale", "zh_CN");
        p.put("channel", "master");
        p.put("column", "2");
        p.put("device", "phone");
        p.put("device_name", "android");
        p.put("device_type", "0");
        p.put("disable_rcmd", "0");
        p.put("flush", "8");
        p.put("fnval", "976");
        p.put("fnver", "0");
        p.put("force_host", "2");
        p.put("fourk", "1");
        p.put("guidance", "1");
        p.put("https_url_req", "1");
        p.put("idx", String.valueOf(Math.max(0, curFresh - 1)));
        p.put("mobi_app", "android_i");
        p.put("network", "wifi");
        p.put("platform", "android");
        p.put("player_net", "1");
        p.put("pull", (freshIdx <= 1 && req == 0) ? "true" : "false");
        p.put("qn", "32");
        p.put("recsys_mode", "0");
        p.put("s_locale", "zh_CN");
        p.put("splash_id", "");
        p.put("statistics", "{\"appId\":1,\"platform\":3,\"version\":\"8.43.0\",\"abtest\":\"\"}");
        p.put("voice_balance", "0");

        StringBuilder sb = new StringBuilder("https://app.bilibili.com/x/v2/feed/index?");
        for (Map.Entry<String, String> e : p.entrySet()) {
            sb.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                    .append(java.net.URLEncoder.encode(e.getValue(), "UTF-8")).append('&');
        }

        JSONObject o = new JSONObject(Http.getWithHeaders(sb.toString(), REF_WWW, h));
        if (o.optInt("code") != 0) {
            throw new Exception(o.optString("message", "App 推荐接口错误"));
        }
        JSONObject data = o.optJSONObject("data");
        JSONArray arr = data == null ? null : data.optJSONArray("items");
        List<CardItem> out = new ArrayList<>();
        if (arr == null) return out;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.getJSONObject(i);
            String gotoName = it.optString("card_goto");
            if (TextUtils.isEmpty(gotoName)) gotoName = it.optString("goto");
            if (!"av".equals(gotoName) || it.optJSONObject("ad_info") != null) continue;
            JSONObject pa = it.optJSONObject("player_args");
            long aid = firstPositive(pa != null ? pa.optLong("aid") : 0, it.optLong("param"));
            String bvid = it.optString("bvid");
            if (TextUtils.isEmpty(bvid) && aid > 0) bvid = av2bv(aid);
            if (TextUtils.isEmpty(bvid)) continue;
            if (aid <= 0) aid = bv2av(bvid);

            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.bvid = bvid;
            c.aid = aid;
            c.recTrackId = it.optString("track_id");
            c.recGoto = "av";
            c.title = it.optString("title");
            c.cover = fixPic(it.optString("cover"));
            JSONObject args = it.optJSONObject("args");
            c.author = args != null ? args.optString("up_name") : "";
            c.mid = args != null ? args.optLong("up_id") : 0;
            // App 流给的是已格式化的播放量文本（如 5.9万）
            String view = it.optString("cover_left_text_1");
            c.duration = (TextUtils.isEmpty(view) ? "" : view) + "次观看";
            long dur = pa != null ? pa.optLong("duration") : 0;
            c.badge = dur > 0 ? formatDuration(dur) : it.optString("cover_right_text");
            out.add(c);
        }
        return out;
    }

    static void addUniqueCards(List<CardItem> dest, List<CardItem> src,
                                       java.util.Set<String> seen, int limit) {
        for (CardItem c : src) {
            if (dest.size() >= limit) break;
            if (c.bvid != null && seen.add(c.bvid)) dest.add(c);
        }
    }

    /** Web / 桌面端首页推荐：同一个 WBI 接口，参数组合不同。
     *  先拉一页；过滤广告 / 直播 / 番剧后不足 12 个时自动再拉下一页。
     *  两页合并去重后有多少留多少，但单次最多返回 20 个。 */
    static Page recommendWeb(int freshIdx, boolean desktop) throws Exception {
        final int maxCount = RecommendRules.WEB_MAX_COUNT;
        final int maxRequests = RecommendRules.WEB_MAX_REQUESTS;
        Page page = new Page();
        java.util.Set<String> seenBvids = new java.util.HashSet<>();
        int used = 0;
        for (int req = 0; req < maxRequests; req++) {
            if (req > 0 && !RecommendRules.shouldFetchWebNext(req, page.items.size())) break;
            int curFresh = freshIdx + req;
            Map<String, String> p = new HashMap<>();
            if (desktop) {
                // PiliPlus PR #3463：官方 Windows 客户端首页参数
                p.put("plat", "1");
                p.put("feed_version", "V1");
                p.put("ps", "30");
                p.put("fresh_idx", String.valueOf(curFresh));
                p.put("fresh_type", curFresh <= 1 ? "0" : "4");
                p.put("x_num", "3");
                p.put("y_num", "4");
                p.put("pc_wx_install", "0");
                p.put("pc_wx_gm_install", "0");
            } else {
                p.put("version", "1");
                p.put("feed_version", "V8");
                p.put("homepage_ver", "1");
                p.put("ps", "20");
                p.put("fresh_idx", String.valueOf(curFresh));
                p.put("brush", String.valueOf(curFresh));
                p.put("fresh_type", "4");
                p.put("y_num", "3");
                p.put("web_location", "1430650");
            }
            String url = signedUrl(API + "/x/web-interface/wbi/index/top/feed/rcmd", p);
            try {
                JSONObject o = getJson(url, REF_WWW);
                JSONArray arr = o.getJSONObject("data").optJSONArray("item");
                used = req + 1;
                if (arr == null || arr.length() == 0) break;
                for (int i = 0; i < arr.length() && page.items.size() < maxCount; i++) {
                    JSONObject it = arr.getJSONObject(i);
                    // 只保留普通视频，跳过广告 / 直播 / 番剧跳转，并按 bvid 去重
                    String bvid = it.optString("bvid");
                    if (!RecommendRules.acceptCandidate(it.optString("goto"),
                            it.optJSONObject("ad_info") != null, bvid, seenBvids)) continue;

                    CardItem c = new CardItem();
                    c.type = CardItem.TYPE_VIDEO;
                    c.bvid = bvid;
                    c.aid = firstPositive(it.optLong("id"), it.optLong("aid"), bv2av(bvid));
                    c.recTrackId = it.optString("track_id");
                    String recGoto = it.optString("goto");
                    c.recGoto = TextUtils.isEmpty(recGoto) ? "av" : recGoto;
                    c.title = it.optString("title");
                    c.cover = fixPic(it.optString("pic"));
                    JSONObject owner = it.optJSONObject("owner");
                    c.author = owner != null ? owner.optString("name") : "";
                    c.mid = owner != null ? owner.optLong("mid") : 0;
                    JSONObject stat = it.optJSONObject("stat");
                    long view = stat != null ? stat.optLong("view") : 0;
                    c.duration = formatCount(view) + "次观看";
                    long dur = it.optLong("duration", 0);
                    c.badge = formatDuration(dur);
                    page.items.add(c);
                }
            } catch (Exception e) {
                // 首次请求失败照常抛错；续拉失败时保留已取到的视频
                if (req == 0) throw e;
                break;
            }
            if (page.items.size() >= maxCount) break;
        }
        page.hasMore = page.items.size() >= 6;
        page.nextPage = freshIdx + Math.max(1, used);
        return page;
    }

    /**
     * 推荐卡片「点不感兴趣」：B 站首页同款 Web 反馈接口（WBI 只签空查询，表单不参与签名）。
     * 参数与官方首页一致：reason_id=1 表示对当前内容不感兴趣，track_id/mid 原样取自推荐条目。
     */
    public static void dislikeRecommend(long aid, long mid, String trackId,
                                        String gotoName) throws Exception {
        String csrf = loginCsrf();
        Map<String, String> form = RecommendFeedback.dislikeForm(aid, mid, trackId, gotoName, csrf);
        String url = signedUrl(API + RecommendFeedback.DISLIKE_PATH,
                new HashMap<String, String>());
        JSONObject o = new JSONObject(Http.postForm(url, REF_WWW, form));
        int code = o.optInt("code");
        if (code != 0) {
            throw new Exception(RecommendFeedback.errorMessage(
                    code, o.optString("message"), "不感兴趣提交失败"));
        }
    }

    /**
     * 拉黑 UP 主：与原网页/空间页同款 /x/relation/modify（act=5, re_src=11，带 CSRF 与空间页 Referer）。
     * 只调用服务端拉黑，不做本机黑名单；成功后由界面移除当前列表里该作者的推荐卡片。
     */
    public static void blockUp(long mid) throws Exception {
        if (mid <= 0) throw new Exception("缺少 UP 主信息");
        String csrf = loginCsrf();
        String url = API + RecommendFeedback.RELATION_MODIFY_PATH
                + "?" + RecommendFeedback.blockUpQuery();
        Map<String, String> form = RecommendFeedback.blockUpForm(mid, csrf, Http.UA_PC);
        JSONObject o = new JSONObject(Http.postForm(
                url, RecommendFeedback.blockUpReferer(mid), form));
        int code = o.optInt("code");
        if (code != 0) {
            throw new Exception(RecommendFeedback.errorMessage(
                    code, o.optString("message"), "拉黑 UP 主失败"));
        }
    }

    private static String loginCsrf() throws Exception {
        if (!Sp.isLogin()) throw new Exception("请先登录");
        String csrf = cookieValue("bili_jct");
        if (TextUtils.isEmpty(csrf)) throw new Exception("登录已失效，请重新登录");
        return csrf;
    }


    public static Page dynamic(String offset) throws Exception {
        // 直接请求「视频投稿」动态（type=video）：接口一页通常返回约 20 个 MAJOR_TYPE_ARCHIVE 投稿，
        // 不再混入纯文字 / 图文 / 直播；每页取 12 个，若某页数量不足仍自动按 offset 续拉，
        // 最多续拉 6 页，避免极端情况下空页/风控时无限请求。
        final int targetCount = 12;
        final int maxRequests = 6;
        Page page = new Page();
        java.util.Set<String> seenBvids = new java.util.HashSet<>();
        String curOffset = offset == null ? "" : offset;
        boolean hasMore = true;

        for (int req = 0; req < maxRequests && page.items.size() < targetCount && hasMore; req++) {
            Map<String, String> p = new HashMap<>();
            p.put("type", "video");
            p.put("page", "1");
            p.put("offset", curOffset);
            p.put("features", "itemOpusStyle,listOnlyfans,opusBigCover,onlyfansVote,decorationCard,"
                    + "onlyfansAssetsV2,forwardListHidden,ugcDelete");
            p.put("web_location", "333.1387");
            String url = signedUrl(API + "/x/polymer/web-dynamic/v1/feed/all", p);

            try {
                JSONObject o = getJson(url, REF_T);
                JSONObject data = o.getJSONObject("data");
                hasMore = data.optBoolean("has_more", false);
                String nextOffset = data.optString("offset", "");
                // 没有下一页游标就停，防止同一页反复请求
                if (TextUtils.isEmpty(nextOffset)) hasMore = false;
                page.hasMore = hasMore;
                page.nextOffset = nextOffset;

                JSONArray arr = data.optJSONArray("items");
                if (arr == null) break;

                for (int i = 0; i < arr.length(); i++) {
                    JSONObject it = arr.getJSONObject(i);
                    JSONObject modules = it.optJSONObject("modules");
                    if (modules == null) continue;

                    JSONObject moduleDynamic = modules.optJSONObject("module_dynamic");
                    JSONObject moduleAuthor = modules.optJSONObject("module_author");
                    if (moduleDynamic == null) continue;

                    JSONObject major = moduleDynamic.optJSONObject("major");
                    if (major == null || !"MAJOR_TYPE_ARCHIVE".equals(major.optString("type"))) {
                        // 其余（纯文字、图文、转发、直播）一律不展示
                        continue;
                    }
                    JSONObject archive = major.optJSONObject("archive");
                    if (archive == null) continue;

                    String bvid = archive.optString("bvid");
                    if (TextUtils.isEmpty(bvid) || !seenBvids.add(bvid)) continue;

                    CardItem c = new CardItem();
                    c.dynId = it.optLong("id");
                    c.author = moduleAuthor != null ? moduleAuthor.optString("name") : "";
                    c.mid = moduleAuthor != null ? moduleAuthor.optLong("mid") : 0;
                    JSONObject desc = moduleDynamic.optJSONObject("desc");
                    c.text = desc != null ? desc.optString("text") : "";
                    c.type = CardItem.TYPE_VIDEO;
                    c.bvid = bvid;
                    c.title = archive.optString("title");
                    c.cover = fixPic(archive.optString("cover"));
                    // 动态接口的时长是 "35:34" 这种字符串，直接照抄；没有才回落到秒数
                    String durText = archive.optString("duration_text", "");
                    c.badge = TextUtils.isEmpty(durText)
                            ? formatDuration(archive.optLong("duration", 0)) : durText;
                    c.duration = playText(archive.optJSONObject("stat"));
                    page.items.add(c);
                    if (page.items.size() >= targetCount) break;
                }

                if (nextOffset.equals(curOffset)) {
                    // 游标没变化说明后面拿不到新数据了，避免重复请求同一页
                    page.hasMore = false;
                    break;
                }
                curOffset = nextOffset;
            } catch (Exception e) {
                // 首页失败照常报错；续拉页失败时保留已拿到的视频，下次滚到底还能从当前游标重试
                if (req == 0) throw e;
                break;
            }
        }
        return page;
    }

}

