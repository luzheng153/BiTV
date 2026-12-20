package com.dsfish.bilitv.api;

import android.text.TextUtils;

import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.PlaySettings;
import com.dsfish.bilitv.util.Sp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** B 站接口封装（全部经本机实测可用） */
public class BiliApi {

    public static final String API = "https://api.bilibili.com";
    public static final String LIVE_API = "https://api.live.bilibili.com";
    public static final String REF_WWW = "https://www.bilibili.com";
    public static final String REF_LIVE = "https://live.bilibili.com";
    public static final String REF_T = "https://t.bilibili.com/";

    /** 结果页：items + 下一页游标 */
    public static class Page {
        public List<CardItem> items = new ArrayList<>();
        public String nextOffset = "";
        public boolean hasMore = true;
        /** 历史记录翻页游标 */
        public long nextViewAt = 0;
        /** 历史记录翻页游标的 business（archive / pgc / live …） */
        public String nextBusiness = "";
        /** 指定下一页页码（>0 时优先于「当前页+1」，用于跳过空页） */
        public int nextPage = -1;
        /** 总数（>0 表示接口给了总数，收藏夹用它显示「共 N 个视频」） */
        public int total = 0;
    }

    // ================= wbi 密钥 =================

    /** 获取 mixinKey（缓存 1 小时，密钥每日更替） */
    private static String mixinKey() throws Exception {
        long saved = Sp.getLong("wbi_time", 0);
        String mk = Sp.get("wbi_mixin", "");
        if (!TextUtils.isEmpty(mk) && System.currentTimeMillis() - saved < 3600_000L) {
            return mk;
        }
        String json = Http.get(API + "/x/web-interface/nav", REF_WWW);
        JSONObject o = new JSONObject(json);
        JSONObject data = o.optJSONObject("data");
        if (data == null) throw new Exception("nav 无数据");
        JSONObject wbi = data.optJSONObject("wbi_img");
        if (wbi == null) throw new Exception("nav 无 wbi_img");
        String imgKey = fileName(wbi.optString("img_url"));
        String subKey = fileName(wbi.optString("sub_url"));
        String key = Wbi.mixinKey(imgKey, subKey);
        Sp.put("wbi_mixin", key);
        Sp.putLong("wbi_time", System.currentTimeMillis());
        return key;
    }

    private static String fileName(String url) {
        String s = url;
        int i = s.lastIndexOf('/');
        if (i >= 0) s = s.substring(i + 1);
        int d = s.indexOf('.');
        if (d >= 0) s = s.substring(0, d);
        return s;
    }

    private static String signedUrl(String base, Map<String, String> params) throws Exception {
        return base + "?" + Wbi.sign(params, mixinKey());
    }

    private static JSONObject getJson(String url, String ref) throws Exception {
        String s = Http.get(url, ref);
        JSONObject o = new JSONObject(s);
        int code = o.optInt("code");
        if (code != 0) {
            throw new Exception(o.optString("message", "接口错误 " + code));
        }
        return o;
    }

    // ================= 推荐 =================

    /**
     * 首页推荐。三种来源参考 PiliPlus 的 RcmdSource：
     * 0 App 端（默认）/ 1 Web 端 / 2 桌面端 / PC。
     */
    public static Page recommend(int freshIdx) throws Exception {
        switch (com.dsfish.bilitv.util.RecommendSettings.index()) {
            case 1:
                return recommendWeb(freshIdx, false);
            case 2:
                return recommendWeb(freshIdx, true);
            default:
                try {
                    return recommendApp(freshIdx);
                } catch (Exception e) {
                    // App 端偶发风控/失败时退 Web，保证首页有内容
                    android.util.Log.w("BiliTV", "app feed failed, fallback to web: " + e.getMessage());
                    return recommendWeb(freshIdx, false);
                }
        }
    }

    /** App 端：av → BV（B 站标准编码，App 推荐流只给 aid） */
    private static final long BV_XOR = 23442827791579L;
    private static final long BV_MASK = 2251799813685247L;
    private static final long BV_MAX_AID = 1L << 51;
    private static final int BV_BASE = 58;
    private static final char[] BV_TABLE =
            "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf".toCharArray();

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

    /** App 端首页推荐：https://app.bilibili.com/x/v2/feed/index
     *  接口一页固定约 10 个视频，先并发拉前两页凑满 12 个（耗时接近单页），
     *  过滤后仍不足时再顺序续拉后续页（最多 4 次请求）。 */
    private static Page recommendApp(int freshIdx) throws Exception {
        final int targetCount = 12;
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

        ExecutorService pool = Executors.newFixedThreadPool(2);
        int used = 0;
        boolean secondEmpty = false;
        try {
            Future<List<CardItem>> firstFuture = pool.submit(
                    () -> fetchAppFeedPage(freshIdx, freshIdx, 0, h));
            Future<List<CardItem>> secondFuture = pool.submit(
                    () -> fetchAppFeedPage(freshIdx + 1, freshIdx, 1, h));

            List<CardItem> first;
            try {
                first = firstFuture.get();
            } catch (ExecutionException ee) {
                Throwable cause = ee.getCause();
                if (cause instanceof Exception) throw (Exception) cause;
                throw new Exception(cause);
            }
            if (!first.isEmpty()) {
                used = 1;
                addUniqueCards(page.items, first, seenBvids, targetCount);
            }
            if (page.items.size() < targetCount) {
                try {
                    List<CardItem> second = secondFuture.get();
                    if (second.isEmpty()) secondEmpty = true;
                    else {
                        used = 2;
                        addUniqueCards(page.items, second, seenBvids, targetCount);
                    }
                } catch (ExecutionException ee) {
                    // 第二页失败时保留第一页结果
                }
            } else {
                secondFuture.cancel(true);
            }

            // 正常两页足够 12 个；仅在过滤后仍不足时继续顺序补拉（很少发生）
            for (int req = 2; req < maxRequests && page.items.size() < targetCount
                    && !secondEmpty; req++) {
                try {
                    List<CardItem> more = fetchAppFeedPage(freshIdx + req, freshIdx, req, h);
                    if (more.isEmpty()) break;
                    used = req + 1;
                    addUniqueCards(page.items, more, seenBvids, targetCount);
                } catch (Exception e) {
                    break;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        page.hasMore = page.items.size() >= 6;
        page.nextPage = freshIdx + Math.max(1, used);
        return page;
    }

    private static List<CardItem> fetchAppFeedPage(int curFresh, int freshIdx, int req,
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
            long aid = pa != null ? pa.optLong("aid") : it.optLong("param");
            String bvid = it.optString("bvid");
            if (TextUtils.isEmpty(bvid) && aid > 0) bvid = av2bv(aid);
            if (TextUtils.isEmpty(bvid)) continue;

            CardItem c = new CardItem();
            c.type = CardItem.TYPE_VIDEO;
            c.bvid = bvid;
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

    private static void addUniqueCards(List<CardItem> dest, List<CardItem> src,
                                       java.util.Set<String> seen, int limit) {
        for (CardItem c : src) {
            if (dest.size() >= limit) break;
            if (c.bvid != null && seen.add(c.bvid)) dest.add(c);
        }
    }

    /** Web / 桌面端首页推荐：同一个 WBI 接口，参数组合不同。
     *  过滤广告 / 直播 / 番剧后不足 12 个时自动续拉下一页。 */
    private static Page recommendWeb(int freshIdx, boolean desktop) throws Exception {
        final int targetCount = 12;
        final int maxRequests = 2;
        Page page = new Page();
        java.util.Set<String> seenBvids = new java.util.HashSet<>();
        int used = 0;
        for (int req = 0; req < maxRequests && page.items.size() < targetCount; req++) {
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
                for (int i = 0; i < arr.length() && page.items.size() < targetCount; i++) {
                    JSONObject it = arr.getJSONObject(i);
                    // 只保留普通视频，跳过广告/直播/番剧跳转
                    if (!"av".equals(it.optString("goto"))) continue;
                    if (it.optJSONObject("ad_info") != null) continue;

                    String bvid = it.optString("bvid");
                    if (TextUtils.isEmpty(bvid) || !seenBvids.add(bvid)) continue;
                    CardItem c = new CardItem();
                    c.type = CardItem.TYPE_VIDEO;
                    c.bvid = bvid;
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
        }
        page.hasMore = page.items.size() >= 6;
        page.nextPage = freshIdx + Math.max(1, used);
        return page;
    }

    // ================= 动态 =================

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

    // ================= 直播 =================

    // ---------- B 站 App 端接口签名（piliplus 同款，web 端接口被 -352 风控时用它） ----------

    private static final String APP_KEY = "dfca71928277209b";
    private static final String APP_SEC = "b5475a8825547a4fc26c7d518eaaa02e";

    /** 参数按 key 排序拼接 + appsec 取 MD5，加 sign 后返回完整 query */
    private static String appSign(Map<String, String> params) {
        params.put("appkey", APP_KEY);
        params.put("ts", String.valueOf(System.currentTimeMillis() / 1000L));
        List<String> keys = new ArrayList<>(params.keySet());
        java.util.Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        try {
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                if (i > 0) sb.append('&');
                sb.append(java.net.URLEncoder.encode(k, "UTF-8"))
                        .append('=')
                        .append(java.net.URLEncoder.encode(params.get(k), "UTF-8"));
            }
        } catch (Exception e) {
            // UTF-8 不会抛
        }
        String sign = md5Hex(sb.toString() + APP_SEC);
        params.put("sign", sign);
        return sb.toString() + "&sign=" + sign;
    }

    private static String md5Hex(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] b = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** App 接口公共参数 */
    private static Map<String, String> appCommon() {
        Map<String, String> p = new HashMap<>();
        p.put("actionKey", "appkey");
        p.put("build", "8430300");
        p.put("channel", "master");
        p.put("version", "8.43.0");
        p.put("c_locale", "zh_CN");
        p.put("s_locale", "zh_CN");
        p.put("device", "android");
        p.put("mobi_app", "android");
        p.put("platform", "android");
        p.put("disable_rcmd", "0");
        return p;
    }

    /** 直播分区：一级频道 + 其下二级分区 */
    public static class LiveArea {
        public int id;
        public String name = "";
        public final List<LiveArea> children = new ArrayList<>();
    }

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
            android.util.Log.i("BiliTV", "liveAreas(app) code=" + o.optInt("code")
                    + " " + o.optString("message"));
            if (o.optInt("code") == 0) {
                JSONObject d = o.optJSONObject("data");
                JSONArray groups = d == null ? null : d.optJSONArray("list");
                if (groups != null) {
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
                                LiveArea c = new LiveArea();
                                c.id = k.optInt("id");
                                c.name = k.optString("name");
                                if (a.id == 0) a.id = k.optInt("parent_id", 0);
                                a.children.add(c);
                            }
                        }
                        out.add(a);
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("BiliTV", "liveAreas app fail: " + t);
        }
        if (out.isEmpty()) try {
            // -352 = 需要 WBI 签名（同域名的弹幕接口就是这么过的）
            Map<String, String> p = new HashMap<>();
            p.put("platform", "web");
            JSONObject o = getJson(
                    signedUrl(LIVE_API + "/xlive/web-interface/v1/second/getList", p), REF_LIVE);
            android.util.Log.i("BiliTV", "liveAreas(xlive) code=" + o.optInt("code")
                    + " " + o.optString("message"));
            if (o.optInt("code") == 0) {
                JSONObject d = o.optJSONObject("data");
                JSONArray arr = d == null ? null : d.optJSONArray("data");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject g = arr.optJSONObject(i);
                        if (g == null) continue;
                        LiveArea a = new LiveArea();
                        a.id = g.optInt("id");
                        a.name = g.optString("name");
                        JSONArray kids = g.optJSONArray("list");
                        if (kids != null) {
                            for (int j = 0; j < kids.length(); j++) {
                                JSONObject k = kids.optJSONObject(j);
                                if (k == null) continue;
                                LiveArea c = new LiveArea();
                                c.id = k.optInt("id");
                                c.name = k.optString("name");
                                a.children.add(c);
                            }
                        }
                        out.add(a);
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("BiliTV", "liveAreas xlive fail: " + t);
        }
        if (out.isEmpty()) {
            // 老接口兜底：只有一级分区
            try {
                JSONObject o2 = getJson(LIVE_API + "/room/v1/Area/getList", REF_LIVE);
                android.util.Log.i("BiliTV", "liveAreas(v1) code=" + o2.optInt("code")
                        + " " + o2.optString("message"));
                if (o2.optInt("code") == 0) {
                    JSONArray arr = o2.optJSONArray("data");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject g = arr.optJSONObject(i);
                            if (g == null) continue;
                            LiveArea a = new LiveArea();
                            a.id = g.optInt("id");
                            a.name = g.optString("name");
                            out.add(a);
                        }
                    }
                }
            } catch (Throwable t) {
                android.util.Log.w("BiliTV", "liveAreas v1 fail: " + t);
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
            android.util.Log.i("BiliTV", "liveAreaRooms(app) parent=" + parentAreaId
                    + " cate=" + cateId + " p" + pageNo
                    + " code=" + o.optInt("code") + " " + o.optString("message"));
            if (o.optInt("code") == 0) {
                JSONObject d = o.optJSONObject("data");
                Page page = new Page();
                JSONArray arr = d == null ? null : d.optJSONArray("list");
                if (arr != null && arr.length() > 0) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject it = arr.getJSONObject(i);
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
            }
        } catch (Throwable t) {
            android.util.Log.w("BiliTV", "liveAreaRooms app fail: " + t);
        }
        // 老接口兜底（v1/v3 分区 id 体系）
        String url = LIVE_API + "/room/v3/area/getRoomList?platform=web"
                + "&parent_area_id=" + parentAreaId
                + "&cate_id=" + cateId
                + "&area_id=" + cateId
                + "&sort_type=online&page=" + pageNo + "&page_size=30";
        android.util.Log.i("BiliTV", "liveAreaRooms(v3) parent=" + parentAreaId
                + " cate=" + cateId + " p" + pageNo);
        return parseLiveRoomList(getJson(url, REF_LIVE));
    }

    /** 解析 room/v3/area/getRoomList 的返回 */
    private static Page parseLiveRoomList(JSONObject o) throws Exception {
        JSONObject data = o.optJSONObject("data");
        Page page = new Page();
        if (data == null) return page;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) return page;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.getJSONObject(i);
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

    /** 系统推荐直播 */
    public static Page liveList(int pageNo) throws Exception {
        String url = LIVE_API + "/room/v3/area/getRoomList?platform=web"
                + "&parent_area_id=0&cate_id=0&area_id=0"
                + "&sort_type=online&page=" + pageNo + "&page_size=30";
        JSONObject o = getJson(url, REF_LIVE);
        JSONObject data = o.optJSONObject("data");
        Page page = new Page();
        if (data == null) return page;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) return page;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject it = arr.getJSONObject(i);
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
            android.util.Log.i("BiliTV", "liveRecommend p" + pageNo + " code=" + o.optInt("code")
                    + " " + o.optString("message"));
            if (o.optInt("code") == 0) {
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
            }
        } catch (Throwable t) {
            android.util.Log.w("BiliTV", "liveRecommend fail: " + t);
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
        java.util.Set<Long> seen = new java.util.HashSet<>();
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
                JSONObject it = arr.getJSONObject(i);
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
        android.util.Log.i("BiliTV", "liveFollow total=" + totalPage + " pages=" + pages
                + " scanned=" + scanned + " live=" + page.items.size()
                + " ms=" + (System.currentTimeMillis() - t0));
        return page;
    }

    // ================= UP 主空间 =================

    /** UP 主基本信息 */
    public static class Up {
        public long mid;
        public String name = "";
        public String face = "";
        public String sign = "";
        public long fans;
        public long archiveCount;
    }

    public static Up upInfo(long mid) throws Exception {
        String url = API + "/x/web-interface/card?mid=" + mid;
        JSONObject o = getJson(url, "https://space.bilibili.com/" + mid);
        JSONObject data = o.optJSONObject("data");
        Up up = new Up();
        up.mid = mid;
        if (data == null) return up;
        JSONObject card = data.optJSONObject("card");
        if (card != null) {
            up.name = card.optString("name");
            up.face = fixPic(card.optString("face"));
            up.sign = card.optString("sign");
            up.fans = card.optLong("fans");
            up.archiveCount = card.optLong("archive_count");
        }
        return up;
    }

    /** UP 主直播状态 */
    public static class UpLive {
        public long roomId;
        public boolean living;
        public String title = "";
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
        String url = signedUrl(API + "/x/space/wbi/arc/search", p);

        JSONObject o = new JSONObject(Http.get(url, "https://space.bilibili.com/" + mid));
        if (o.optInt("code") != 0) {
            throw new Exception(o.optString("message", "投稿列表获取失败"));
        }
        JSONObject data = o.optJSONObject("data");
        Page page = new Page();
        if (data == null) return page;
        JSONObject listObj = data.optJSONObject("list");
        JSONArray arr = listObj != null ? listObj.optJSONArray("vlist") : null;
        if (arr == null) {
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

        int count = listObj != null ? listObj.optInt("count", 0) : 0;
        page.hasMore = pageNo * 30 < count;
        return page;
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

    /** 直播流结果 */
    public static class LiveUrl {
        public String url;
        /** true = HLS(ts)，false = FLV */
        public boolean hls = true;
        /** "avc" 或 "hevc" */
        public String codec = "avc";
        /**
         * 同一路流的全部 host（接口 url_info 里给几个就有几个）。
         * 直播走 cn-*.bilivideo.com / d1--cn-gotcha* 这类节点，和点播的 upos 镜像不是一套，
         * 换不到阿里云/腾讯云，但可以在这几个 host 里挑最快、失败了换下一个。
         */
        public final java.util.List<String> candidates = new java.util.ArrayList<>();
    }

    /**
     * 直播流地址。
     * 小米盒子4 (S905L) AVC / HEVC 都能硬解，按菜单选的解码方式取流：
     * 首选编码优先 HLS(ts)，其次 FLV；首选编码没有流时才换另一种编码。
     */
    public static String liveStreamUrl(long roomId, int qn) throws Exception {
        return liveUrl(roomId, qn, com.dsfish.bilitv.BuildConfig.PREFER_HEVC ? 12 : 7).url;
    }

    // ================= CDN 换源（2.4 重构，规则照 PiliPlus 的 getCdnUrl 简化） =================

    /** PCDN 节点走这个 tf 代理（PiliPlus 同款；本机实测 206 / 199ms） */
    private static final String PROXY_TF = "https://proxy-tf-all-ws.bilivideo.com/?url=";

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
        if (TextUtils.isEmpty(url)) return null;
        if (url.contains("akamaized.net")) return null;
        if (isMcdnUrl(url)) return PROXY_TF + encodeParam(url);
        if (url.contains("szbdyd.com")) {
            String real = szbdydHost(url);
            return TextUtils.isEmpty(real) ? null : swapHost(url, real);
        }
        if (TextUtils.isEmpty(host) || !url.contains("/upgcxcode/")) return null;
        if (host.equalsIgnoreCase(hostOf(url))) return null;
        return swapHost(url, host);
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
            android.util.Log.i("BiliTV", "cdn " + com.dsfish.bilitv.util.CdnSettings.summary()
                    + " 候选 +" + swapped.size() + " 共 " + urls.size());
        }
    }

    // ================= CDN 测速（2.4 新增，照 PiliPlus 的 CdnSelectDialog 做法） =================

    /** 测速样本：PiliPlus 用的固定视频 BV1fK4y1t7hj 的 1080P 轨 */
    private static final String SPEED_BVID = "BV1fK4y1t7hj";
    private static final long SPEED_CID = 196018899L;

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
            android.util.Log.w("BiliTV", "speed sample: videoInfo failed, fallback cid");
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
        if (TextUtils.isEmpty(sample)) return null;
        if (isMcdnUrl(sample) || sample.contains("szbdyd.com")) return cdnUrl(sample, host);
        if (TextUtils.isEmpty(host)) return sample;
        // 原来这里写了 host.equalsIgnoreCase(hostOf(sample))：hostOf 不转小写，
        // 遇到接口给的大写主机名时「同一条线路」会被当成不同线路，多生成一条重复候选。
        // 忽略大小写比较才对。
        if (host.equalsIgnoreCase(hostOf(sample))) return sample;
        if (!sample.contains("/upgcxcode/")) return null;
        return swapHost(sample, host);
    }

    /** PCDN 节点：mcdn.bilivideo.* 域名，或「裸 IP + 端口」形态 */
    private static boolean isMcdnUrl(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            String h = u.getHost();
            if (h == null) return false;
            h = h.toLowerCase(java.util.Locale.US);
            if (h.contains(".mcdn.bilivideo.")) return true;
            return h.matches("\\d{1,3}(\\.\\d{1,3}){3}") && u.getPort() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** 老域名 szbdyd.com 的真实 host 放在 xy_usource 参数里 */
    private static String szbdydHost(String url) {
        try {
            String q = new java.net.URL(url).getQuery();
            if (TextUtils.isEmpty(q)) return null;
            for (String kv : q.split("&")) {
                int eq = kv.indexOf('=');
                if (eq > 0 && "xy_usource".equals(kv.substring(0, eq))) {
                    String v = kv.substring(eq + 1);
                    return TextUtils.isEmpty(v) ? null : v;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String hostOf(String url) {
        try {
            String h = new java.net.URL(url).getHost();
            return h == null ? "" : h.toLowerCase(java.util.Locale.US);
        } catch (Exception e) {
            return "";
        }
    }

    /** 只换 host，path 和 query 原样保留 */
    private static String swapHost(String url, String host) {
        try {
            java.net.URL u = new java.net.URL(url);
            String q = u.getQuery();
            return "https://" + host + u.getPath() + (TextUtils.isEmpty(q) ? "" : "?" + q);
        } catch (Exception e) {
            return null;
        }
    }

    /** 给 tf 代理用的 url 参数编码（空格必须是 %20，URLEncoder 会变 +） */
    private static String encodeParam(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }

    /** 直播弹幕连接信息（token + wss 地址） */
    public static class DanmuInfo {
        public String token = "";
        public String host = "broadcastlv.chat.bilibili.com";
        public int wssPort = 443;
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

    /**
     * 直播固定走 HLS(ts)：所选编码没有 HLS 就换另一种编码，
     * 两种编码都没有 HLS 才退 FLV(http_stream) 兜底。
     * （FLV 选项已按用户要求从设置里删掉，这里只是保证个别只开 FLV 的房间还能播）
     */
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

        JSONObject o = getJson(url, REF_LIVE);
        JSONObject data = o.getJSONObject("data");
        if (data.optInt("live_status", 0) != 1) {
            throw new Exception("主播未开播");
        }
        JSONObject play = data.optJSONObject("playurl_info");
        if (play == null) throw new Exception("无播放信息");
        JSONObject playurl = play.optJSONObject("playurl");
        if (playurl == null) throw new Exception("无播放地址");
        JSONArray streams = playurl.optJSONArray("stream");
        if (streams == null) throw new Exception("无流信息");

        java.util.List<String> hlsAvc = new java.util.ArrayList<>();
        java.util.List<String> flvAvc = new java.util.ArrayList<>();
        java.util.List<String> hlsHevc = new java.util.ArrayList<>();
        java.util.List<String> flvHevc = new java.util.ArrayList<>();
        // 只开了 fMP4 切片的房间（如甜米鸠 1820338599）没有 ts 流，单独兜底
        java.util.List<String> hlsAvc4 = new java.util.ArrayList<>();
        java.util.List<String> hlsHevc4 = new java.util.ArrayList<>();

        for (int i = 0; i < streams.length(); i++) {
            JSONObject st = streams.getJSONObject(i);
            String protocol = st.optString("protocol_name");
            JSONArray formats = st.optJSONArray("format");
            if (formats == null) continue;
            for (int j = 0; j < formats.length(); j++) {
                JSONObject fmt = formats.getJSONObject(j);
                String formatName = fmt.optString("format_name");
                JSONArray codecs = fmt.optJSONArray("codec");
                if (codecs == null) continue;
                for (int k = 0; k < codecs.length(); k++) {
                    JSONObject cd = codecs.getJSONObject(k);
                    String codecName = cd.optString("codec_name");
                    boolean isAvc = "avc".equalsIgnoreCase(codecName);
                    boolean isHevc = "hevc".equalsIgnoreCase(codecName);
                    // AV1 盒子解不了
                    if (!isAvc && !isHevc) continue;
                    // HLS 有两种切片：ts（老）/ fmp4（新，部分主播只开这个）
                    boolean hlsTs = "http_hls".equals(protocol) && "ts".equals(formatName);
                    boolean hlsF4 = "http_hls".equals(protocol) && "fmp4".equals(formatName);
                    boolean flv = "http_stream".equals(protocol) && "flv".equals(formatName);
                    if (!hlsTs && !hlsF4 && !flv) continue;
                    java.util.List<String> bucket;
                    if (isAvc) bucket = hlsTs ? hlsAvc : (hlsF4 ? hlsAvc4 : flvAvc);
                    else bucket = hlsTs ? hlsHevc : (hlsF4 ? hlsHevc4 : flvHevc);
                    buildUrls(cd, bucket);
                }
            }
        }

        LiveUrl r = new LiveUrl();
        boolean preferHevc = preferCodec == 12;
        String[] codecOrder = preferHevc ? new String[]{"hevc", "avc"} : new String[]{"avc", "hevc"};
        // 先找 HLS(ts)，编码按偏好顺序
        for (String c : codecOrder) {
            java.util.List<String> bucket = "hevc".equals(c) ? hlsHevc : hlsAvc;
            if (bucket.isEmpty()) continue;
            r.hls = true;
            r.codec = c;
            r.candidates.addAll(bucket);
            r.url = r.candidates.get(0);
            return r;
        }
        // 再找 HLS(fmp4)：只开了这种切片的房间
        for (String c : codecOrder) {
            java.util.List<String> bucket = "hevc".equals(c) ? hlsHevc4 : hlsAvc4;
            if (bucket.isEmpty()) continue;
            r.hls = true;
            r.codec = c;
            r.candidates.addAll(bucket);
            r.url = r.candidates.get(0);
            return r;
        }
        // 最后退 FLV
        for (String c : codecOrder) {
            java.util.List<String> bucket = "hevc".equals(c) ? flvHevc : flvAvc;
            if (bucket.isEmpty()) continue;
            r.hls = false;
            r.codec = c;
            r.candidates.addAll(bucket);
            r.url = r.candidates.get(0);
            return r;
        }
        throw new Exception("未找到可用的直播流");
    }

    /** 把一个 codec 节点下 url_info 里的所有 host 都拼出来（同一个流的多个节点） */
    private static void buildUrls(JSONObject codec, java.util.List<String> out) {
        JSONArray urlInfo = codec.optJSONArray("url_info");
        if (urlInfo == null || urlInfo.length() == 0) return;
        String base = codec.optString("base_url");
        if (TextUtils.isEmpty(base)) return;
        for (int i = 0; i < urlInfo.length(); i++) {
            JSONObject u = urlInfo.optJSONObject(i);
            if (u == null) continue;
            String host = u.optString("host");
            if (TextUtils.isEmpty(host)) continue;
            String full = host + base + u.optString("extra");
            if (!out.contains(full)) out.add(full);
        }
    }

    // ================= 视频播放 =================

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

    /** view 接口一次把 aid 和 cid 都拿回来（历史上报要 aid） */
    public static class VideoInfo {
        public long aid;
        /** 视频标题（备用：播放页没拿到标题时用） */
        public String title = "";
        public long cid;
        /** 投稿原始宽高（竖屏视频的播放流带 SAR，ExoPlayer 算出来的显示比例是错的） */
        public int width;
        public int height;
        /** 分P 列表（单 P 视频只有一条） */
        public List<Pg> pages = new ArrayList<>();
        /** 视频总时长（毫秒）——同一个 view 接口里就有，别再请求一次 */
        public long durationMs;
    }

    /** 一个分 P */
    public static class Pg {
        public int page;
        public long cid;
        public String part = "";
        public long durationMs;
        /** 合集（ugc_season）里的一集才会有 bvid；普通分P 为空 */
        public String bvid = "";
    }

    public static VideoInfo videoInfo(String bvid) throws Exception {
        JSONObject o = getJson(API + "/x/web-interface/view?bvid=" + bvid, REF_WWW);
        JSONObject d = o.getJSONObject("data");
        VideoInfo v = new VideoInfo();
        v.aid = d.optLong("aid");
        v.title = d.optString("title");
        v.cid = d.optLong("cid");
        v.durationMs = d.optLong("duration", 0) * 1000L;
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

    /**
     * 视频直链。
     * 优先 DASH（fnval=4048）：能按菜单选的解码方式拿 AVC / HEVC 轨道，也才有 1080P60 高码率；
     * DASH 不可用时退回 MP4（fnval=1，只有 AVC）。
     * try_look=1 允许未登录看 1080P。
     * 请求 qn 时接口会自动降级到「≤ qn 的最高可用档」，实际档位看返回的 quality / videoId。
     */
    public static class VideoUrl {
        /** MP4 直链（兜底） */
        public String url;
        public int quality;          // 实际拿到的档位
        public List<Integer> accept = new ArrayList<>(); // 可选档位列表
        /** 主地址 + 备用 CDN，主 CDN 不通时自动换 */
        public final List<String> urls = new ArrayList<>();
        /** DASH 分轨（优先）：视频轨 / 音频轨各一条 fMP4 直链，播放器合并播放 */
        public int videoId;
        public int videoCodec;
        public String audioCodec = "AAC";
        public String videoUrl = "";
        public String audioUrl = "";
        public final List<String> videoUrls = new ArrayList<>();
        public final List<String> audioUrls = new ArrayList<>();
        /** 该集的 cid（弹幕 oid），接口没带时为 0 */
        public long cid;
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
            android.util.Log.w("BiliTV", "video dash request failed: " + e.getMessage());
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
                    android.util.Log.i("BiliTV", "video dash: videoId=" + v.videoId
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

    // ================= 热门 =================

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

    // ================= 每周必看（2.4 新增，PiliPlus 同款两个接口） =================

    /** 每周必看的一期 */
    public static class Series {
        public int number;
        /** 2026第403期 12.04 - 12.10 */
        public String name = "";
        /** 哈利波特烦恼（这一期的主题） */
        public String subject = "";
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


    // ================= 排行榜 =================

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

    // ================= 番剧 / 影视 =================

    /** 单集 */
    public static class Ep {
        public long epId;
        public long cid;
        public long aid;
        public String bvid = "";
        public String index = "";       // "1" / "正片"
        public String longTitle = "";
        public String cover = "";
        public long durationMs;
        public String badge = "";       // 会员 / 付费 / 预告
    }

    /** 一季番剧 / 一部影视 */
    public static class Season {
        public long seasonId;
        public String title = "";
        public String cover = "";
        public String evaluate = "";
        public String rating = "";
        public String subtitle = "";
        public final List<Ep> episodes = new ArrayList<>();
    }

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
    private static Page parsePgcRank(String url, String rootKey, String corner, int pageNo)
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

    private static Season parseSeason(String url) throws Exception {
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

    /**
     * 番剧/影视播放地址（走 /pgc/player/web/playurl，必须用 ep_id）。
     *
     * 重要实测结论：PGC 的 MP4 通道（fnval=1 / platform=html5）被 B 站锁死在 720P，
     * 即使是大会员请求 qn=116 也只返回 quality=64、accept=[64,16]。
     * 只有 DASH 通道（fnval=4048）才会给出 112（1080P 高码率）/ 80 等档位，
     * 所以这里主用 DASH，视频轨默认取 AVC（codecid=7，-Pcodec=hevc 构建的版本默认取 HEVC codecid=12），
     * 首选编码给不出更高档位时自动换另一种；codecid=13（AV1）没有解码器，一律跳过。
     * 音频优先杜比（E-AC-3 / AC-3，盒子硬解），没有杜比轨时取码率最高的 AAC；flac 无解码器跳过。
     * 视频轨 / 音频轨各是一条 fMP4 单文件直链，播放器按渐进式流合并播放（不拼 MPD，见 PlayerActivity.play）。MP4 仅作为兜底。
     */
    public static class PgcUrl {
        /** MP4 兜底地址 */
        public String url;
        public int quality;
        /** 实际可选档位（只含 AVC 可用档，降序） */
        public final List<Integer> accept = new ArrayList<>();
        /** MP4 主地址 + 备用 CDN */
        public final List<String> urls = new ArrayList<>();
        /** true = 需要大会员，接口只给了试看片段 */
        public boolean preview;
        public int errorCode;
        /** 实际选中的视频档位 id */
        public int videoId;
        /** 实际选中的视频编码：7 = AVC/H.264，12 = HEVC/H.265 */
        public int videoCodec;
        /** 实际选中的音频轨：AAC 或 DOLBY（E-AC-3 / AC-3，盒子硬解） */
        public String audioCodec = "AAC";
        /** 视频轨 / 音频轨直链（fMP4 单文件，可直接渐进式播放） */
        public String videoUrl;
        public String audioUrl;
        /** 视频轨 / 音频轨候选地址（主地址 + 备用 CDN），加载失败时依次回退 */
        public final List<String> videoUrls = new ArrayList<>();
        public final List<String> audioUrls = new ArrayList<>();
        /** 该集的 cid（弹幕 oid），接口没带时为 0 */
        public long cid;
        /** 该集时长（毫秒），底部进度条用 */
        public long durationMs;
    }

    /** 番剧单集 cid（弹幕 oid）；playurl 没带 cid 时用详情接口兜底 */
    public static long pgcCid(long epId) {
        try {
            Season st = pgcSeasonByEp(epId);
            for (Ep ep : st.episodes) {
                if (ep.epId == epId && ep.cid > 0) return ep.cid;
            }
        } catch (Exception e) {
            android.util.Log.w("BiliTV", "pgcCid failed ep=" + epId + " " + e);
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
            android.util.Log.w("BiliTV", "pgcEpDuration failed ep=" + epId + " " + e);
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
                android.util.Log.i("BiliTV", "pgc dash: videoId=" + p.videoId
                        + " codec=" + (p.videoCodec == 12 ? "HEVC" : "AVC")
                        + " audio=" + p.audioCodec
                        + " tracks=" + p.accept
                        + " v=" + shortUrl(p.videoUrl) + " a=" + shortUrl(p.audioUrl));
            } else {
                android.util.Log.w("BiliTV", "pgc dash unusable: video=" + (pick.video != null)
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

    /** DASH 选轨结果（番剧 / 普通视频共用） */
    private static class DashPick {
        JSONObject video;
        JSONObject audio;
        int videoCodec;
        String audioCodec = "AAC";
        final List<Integer> accept = new ArrayList<>();
    }

    /**
     * 从 dash 对象里挑一条视频轨 + 一条音频轨。
     * 视频：AVC(codecid=7) / HEVC(codecid=12) 都能硬解，AV1(13) 没有解码器直接跳过；
     *      选哪种就只用哪种，只有该编码一条轨道都没有时才回退另一种。
     * 音频：优先杜比（ec-3 / ac-3，盒子硬解），其次码率最高的 AAC；flac 盒子没有解码器，跳过。
     * allowDolby=false 时跳过杜比轨，直接选 AAC。
     */
    private static DashPick pickDash(JSONObject dash, int qn, boolean allowDolby,
                                     int preferCodec, String tag) {
        DashPick pick = new DashPick();
        List<JSONObject> avc = new ArrayList<>();
        List<JSONObject> hevc = new ArrayList<>();
        JSONArray vids = dash.optJSONArray("video");
        if (vids != null) {
            for (int i = 0; i < vids.length(); i++) {
                JSONObject v = vids.optJSONObject(i);
                if (v == null) continue;
                int codec = v.optInt("codecid");
                if (codec == 7) avc.add(v);
                else if (codec == 12) hevc.add(v);
            }
        }
        sortTracksDesc(avc);
        sortTracksDesc(hevc);
        boolean preferHevc = preferCodec == 12;
        List<JSONObject> chosen = preferHevc ? hevc : avc;
        JSONObject first = pickTrack(chosen, qn);
        if (first != null) {
            pick.video = first;
            pick.videoCodec = preferHevc ? 12 : 7;
        } else {
            List<JSONObject> other = preferHevc ? avc : hevc;
            pick.video = pickTrack(other, qn);
            pick.videoCodec = preferHevc ? 7 : 12;
            chosen = other;
        }
        if (pick.video != null) {
            for (JSONObject v : chosen) {
                int id = v.optInt("id");
                if (id > 0 && !pick.accept.contains(id)) pick.accept.add(id);
            }
            // 把选中轨道的 profile/level 也记下来：HEVC 崩的时候才能对上「哪一类流会崩」
            android.util.Log.i("BiliTV", "dash track id=" + pick.video.optInt("id")
                    + " " + pick.video.optString("codecs")
                    + " " + pick.video.optInt("width") + "x" + pick.video.optInt("height")
                    + "@" + pick.video.optString("frame_rate")
                    + " bw=" + pick.video.optInt("bandwidth"));
        }

        JSONArray auds = dash.optJSONArray("audio");
        if (auds != null) {
            JSONObject bestAac = null;
            JSONObject bestDolby = null;
            JSONObject bestFlac = null;
            StringBuilder all = new StringBuilder();
            for (int i = 0; i < auds.length(); i++) {
                JSONObject a = auds.optJSONObject(i);
                if (a == null) continue;
                String codecs = a.optString("codecs");
                int bw = a.optInt("bandwidth");
                all.append('[').append(a.optInt("id")).append(' ')
                        .append(codecs).append(' ').append(bw).append("] ");
                if (codecs == null) continue;
                if (codecs.startsWith("mp4a")) {
                    if (bestAac == null || bw > bestAac.optInt("bandwidth")) bestAac = a;
                } else if (codecs.startsWith("ec-3") || codecs.startsWith("eac3")
                        || codecs.startsWith("ac-3") || codecs.startsWith("ac3")) {
                    if (bestDolby == null || bw > bestDolby.optInt("bandwidth")) bestDolby = a;
                } else if (codecs.startsWith("fLaC") || codecs.startsWith("flac")
                        || codecs.startsWith("FLAC")) {
                    // Hi-Res（30251，24bit FLAC 无损）
                    if (bestFlac == null || bw > bestFlac.optInt("bandwidth")) bestFlac = a;
                }
            }

            // 盒子解码器是固定的：AML.google.ac3/eac3/dtshd 有硬解；FLAC 只有编码器。
            // 不要在运行时调 MediaCodecUtil 探测：Android 6 的 ART 会和 ExoPlayer 自身的
            // 解码器查询并发触发 native SIGSEGV（21:07 / 21:09 的卡退就是这么来的）。
            android.util.Log.i("BiliTV", tag + " audio tracks: " + all
                    + " | 本机解码器 ac3/eac3/dtshd=有 flac=无");

            boolean dolbyOk = allowDolby && bestDolby != null;
            boolean flacOk = false;   // 没有 FLAC 解码器，先不下发 Hi-Res 音轨
            if (flacOk) {
                // Hi-Res 优先：无损，码率最高；解不了才往下退
                pick.audio = bestFlac;
                pick.audioCodec = "FLAC";
            } else if (dolbyOk) {
                pick.audio = bestDolby;
                pick.audioCodec = "DOLBY";
            } else if (bestAac != null) {
                pick.audio = bestAac;
                pick.audioCodec = "AAC";
            }
            if (bestFlac != null && !flacOk) {
                android.util.Log.i("BiliTV", tag + " Hi-Res 音轨存在但本机无 FLAC 解码器，已跳过");
            }
        }
        return pick;
    }

    /** 轨道按档位 id 从高到低排序 */
    private static void sortTracksDesc(List<JSONObject> tracks) {
        if (tracks == null || tracks.size() < 2) return;
        java.util.Collections.sort(tracks, new java.util.Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return b.optInt("id") - a.optInt("id");
            }
        });
    }

    /** 在已降序的轨道里取不超过 qn 的最高档；全都高于 qn 时退到最低档 */
    private static JSONObject pickTrack(List<JSONObject> sortedDesc, int qn) {
        if (sortedDesc == null || sortedDesc.isEmpty()) return null;
        for (JSONObject v : sortedDesc) {
            if (v.optInt("id") <= qn) return v;
        }
        // 全部轨道都高于请求档位（接口只给 4K/HDR 时会这样）：
        // 宁可返回 null 让上层走 MP4 兜底，也不要把 4K60 HEVC 塞给 S905L 把解码器压垮
        android.util.Log.w("BiliTV", "no track <= qn " + qn + ", lowest offered="
                + sortedDesc.get(sortedDesc.size() - 1).optInt("id"));
        return null;
    }

    /** 取轨道的主地址 + 备用地址 */
    private static List<String> trackCandidates(JSONObject track) {
        List<String> cands = new ArrayList<>();
        String main = firstNonEmpty(track.optString("base_url"), track.optString("baseUrl"));
        if (!TextUtils.isEmpty(main)) cands.add(main);
        JSONArray backups = track.optJSONArray("backup_url");
        if (backups == null) backups = track.optJSONArray("backupUrl");
        if (backups != null) {
            for (int i = 0; i < backups.length(); i++) {
                String b = backups.optString(i);
                if (!TextUtils.isEmpty(b) && !cands.contains(b)) cands.add(b);
            }
        }
        return cands;
    }

    private static final java.util.concurrent.ExecutorService PROBE_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(6);

    /**
     * 并发探测候选地址，返回最先连通的那个（全部不通则返回第一个）。
     * B 站 CDN 主地址常 302 到很慢的调度节点，串行逐个探测会把起播拖到一分钟以上。
     */
    public static String pickUrlFast(List<String> urls) {
        if (urls == null || urls.isEmpty()) return "";
        if (urls.size() == 1) return urls.get(0);

        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(urls.size());
        final java.util.concurrent.atomic.AtomicReference<String> winner =
                new java.util.concurrent.atomic.AtomicReference<>(null);

        for (final String u : urls) {
            PROBE_POOL.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        boolean ok = Http.probe(u, REF_WWW);
                        // 只记录失败，成功的不打（否则日志刷屏会被系统折叠）
                        if (!ok) android.util.Log.w("BiliTV", "probe fail " + shortUrl(u));
                        if (ok) winner.compareAndSet(null, u);
                    } finally {
                        latch.countDown();
                    }
                }
            });
        }
        try {
            latch.await(6, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String w = winner.get();
        return w != null ? w : urls.get(0);
    }

    private static void moveToFront(List<String> list, String first) {
        if (list == null || list.size() < 2 || TextUtils.isEmpty(first)) return;
        int idx = list.indexOf(first);
        if (idx > 0) {
            list.remove(idx);
            list.add(0, first);
        }
    }

    private static String shortUrl(String u) {
        if (u == null) return "";
        int q = u.indexOf('?');
        String base = q > 0 ? u.substring(0, q) : u;
        return base.length() > 70 ? base.substring(0, 70) : base;
    }

    /** 从 durl 里取出主地址 + 备用 CDN 地址（只取第一段） */
    private static List<String> durlCandidates(JSONArray durl) {
        List<String> list = new ArrayList<>();
        if (durl == null || durl.length() == 0) return list;
        JSONObject d = durl.optJSONObject(0);
        if (d == null) return list;
        String main = d.optString("url");
        if (!TextUtils.isEmpty(main)) list.add(main);
        JSONArray backups = d.optJSONArray("backup_url");
        if (backups != null) {
            for (int i = 0; i < backups.length(); i++) {
                String b = backups.optString(i);
                if (!TextUtils.isEmpty(b) && !list.contains(b)) list.add(b);
            }
        }
        return list;
    }

    /**
     * 依次探测候选地址，返回第一个能连通的。
     * 番剧/影视的主 CDN 常在非标准端口（4483）上，部分网络不通，必须能回退备用 CDN。
     */
    public static String pickUrl(List<String> urls) {
        if (urls == null || urls.isEmpty()) return "";
        for (String u : urls) {
            if (Http.probe(u, REF_WWW)) return u;
        }
        return urls.get(0);
    }

    // ================= 相关推荐（播放列表 / 接下来播放） =================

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

    // ================= 搜索 =================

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
        android.util.Log.i("BiliTV", "search " + t + " '" + keyword + "' p" + pageNo
                + " -> " + added);
        page.hasMore = added >= 20;
        return page;
    }

    /** 搜索：普通视频 */
    private static CardItem videoResult(JSONObject it) {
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
    private static CardItem liveResult(JSONObject it) {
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
    private static CardItem userResult(JSONObject it) {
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
    private static CardItem pgcResult(JSONObject it, String corner) {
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
    private static String stripTags(String s) {
        if (TextUtils.isEmpty(s)) return "";
        return s.replaceAll("<[^>]+>", "")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'");
    }

    // ================= 收藏夹 =================

    /** 收藏夹（我创建的 + 我收藏的别人的） */
    public static class FavFolder {
        /** media_id：接口里的完整 id（原始 id + 创建者 mid 尾号两位），拉内容必须用它 */
        public long id;
        public String title;
        /** 内容数量 */
        public int mediaCount;
        /** 私密（attr 二进制第 0 位） */
        public boolean priv;
        /** true = 我创建的；false = 我收藏的别人的 */
        public boolean mine;
        public String cover;
        /** 收藏的收藏夹：创建者昵称 */
        public String upperName;
        public long mid;
    }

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
            android.util.Log.w("BiliTV", "fav collected failed: " + e.getMessage());
        }

        android.util.Log.i("BiliTV", "fav folders=" + out.size());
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

    // ================= 播放历史 =================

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
                // 已看完（看到片尾 5 秒内或 98% 以上）：再点进来从头播，别停在片尾
                boolean finished = dur > 0 && progress > 0
                        && (progress >= dur - 5 || progress >= dur * 0.98);
                // 上次看到的位置（毫秒）：点历史卡片进入播放时跳到这继续看
                c.progressMs = finished ? 0 : Math.max(0, progress * 1000);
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

    // ================= 扫码登录 =================

    public static class QrCode {
        public String url;
        public String key;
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

    /** 轮询结果：code 0 成功；86101 未扫码；86090 已扫待确认；86038 过期 */
    public static class QrStatus {
        public int code;
        public String message;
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

    // ================= 用户信息 =================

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

    private static String cookieValue(String name) {
        String cookies = Sp.get("cookie", "");
        for (String c : cookies.split(";")) {
            String t = c.trim();
            if (t.startsWith(name + "=")) return t.substring(name.length() + 1);
        }
        return "";
    }

    // ================= 工具 =================

    private static String fixPic(String url) {
        if (TextUtils.isEmpty(url)) return "";
        if (url.startsWith("//")) return "https:" + url;
        if (url.startsWith("http://")) return "https://" + url.substring(7);
        return url;
    }

    private static String firstNonEmpty(String... ss) {
        for (String s : ss) {
            if (!TextUtils.isEmpty(s)) return s;
        }
        return "";
    }

    private static long firstPositive(long... vs) {
        for (long v : vs) {
            if (v > 0) return v;
        }
        return 0;
    }

    public static String formatCount(long n) {
        if (n >= 100_000_000L) return String.format("%.1f亿", n / 100_000_000.0);
        if (n >= 10_000L) return String.format("%.1f万", n / 10_000.0);
        return String.valueOf(n);
    }

    /**
     * 播放量文案。动态等接口给的是**字符串**，热门视频还会是 "1.2万" 这种，
     * 直接用 optLong 解析会抛 NumberFormatException 变成 0（这就是「0 次播放」的来源）。
     * 所以这里按字符串原样处理，0 或 "-" 一律不显示。
     */
    public static String playText(JSONObject stat) {
        if (stat == null) return "";
        Object raw = stat.opt("play");
        if (raw == null) return "";
        String s;
        if (raw instanceof Number) {
            long n = ((Number) raw).longValue();
            if (n <= 0) return "";
            s = formatCount(n);
        } else {
            s = String.valueOf(raw).trim();
            if (TextUtils.isEmpty(s) || "-".equals(s) || "0".equals(s)) return "";
        }
        return s + "次观看";
    }

    public static String formatDuration(long sec) {
        if (sec <= 0) return "";
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, s);
        return String.format("%02d:%02d", m, s);
    }
}
