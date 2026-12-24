package com.dsfish.bilitv.api;

import com.dsfish.bilitv.model.CardItem;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * B 站接口门面。
 *
 * <p>数据模型与公开静态方法签名保留在这里，具体实现按职责拆到同包的
 * BiliRequest / RecommendApi / LiveApi / VideoApi / PgcApi / BrowseApi /
 * LibraryApi / AccountApi / CdnApi / PlayUrlSupport / ApiUtils。</p>
 */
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

    /** 直播分区：一级频道 + 其下二级分区 */
    public static class LiveArea {
        public int id;
        public String name = "";
        public final List<LiveArea> children = new ArrayList<>();
    }

    /** UP 主基本信息 */
    public static class Up {
        public long mid;
        public String name = "";
        public String face = "";
        public String sign = "";
        public long fans;
        public long archiveCount;
        /** 当前登录账号是否已关注该 UP 主（未登录恒为 false） */
        public boolean following;
    }

    /** UP 主直播状态 */
    public static class UpLive {
        public long roomId;
        public boolean living;
        public String title = "";
    }

    /** UP 主的合集（season）或系列（series） */
    public static class UpCollection {
        /** true = 合集，false = 系列 */
        public boolean season;
        public long id;
        public String name = "";
        public String cover = "";
        public long total;

        public String key() {
            return (season ? "season:" : "series:") + id;
        }

        /** 菜单文案：合集 · 名字（数量） / 系列 · 名字（数量） */
        public String menuLabel() {
            String n = name == null ? "" : name.trim();
            String[] prefixes = season
                    ? new String[]{"合集·", "合集：", "合集:"}
                    : new String[]{"系列·", "系列：", "系列:"};
            for (String p : prefixes) {
                if (n.startsWith(p)) {
                    n = n.substring(p.length()).trim();
                    break;
                }
            }
            if (n.isEmpty()) n = season ? "未命名合集" : "未命名系列";
            String label = (season ? "合集 · " : "系列 · ") + n;
            return total > 0 ? label + "（" + total + "）" : label;
        }
    }

    /** 直播流结果 */
    public static class LiveUrl {
        public String url;
        /** true = HLS(ts)，false = FLV */
        public boolean hls = true;
        /** "avc" 或 "hevc" */
        public String codec = "avc";
        /** 直播流原始宽高（接口 media_info）；竖屏直播在盒子上会被解码器误报成 1080x1088，按它纠正比例 */
        public int width;
        public int height;
        /**
         * 同一路流的全部 host（接口 url_info 里给几个就有几个）。
         * 直播走 cn-*.bilivideo.com / d1--cn-gotcha* 这类节点，和点播的 upos 镜像不是一套，
         * 换不到阿里云/腾讯云，但可以在这几个 host 里挑最快、失败了换下一个。
         */
        public final java.util.List<String> candidates = new java.util.ArrayList<>();
    }

    /** 直播弹幕连接信息（token + wss 地址） */
    public static class DanmuInfo {
        public String token = "";
        public String host = "broadcastlv.chat.bilibili.com";
        public int wssPort = 443;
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
        /** 充电专属视频；is_upower_play=true 表示当前账号已解锁可看全片 */
        public boolean upowerExclusive;
        public boolean upowerPlay;
        public boolean upowerPreview;
    }

    /** 一个字幕轨道（B 站 CC / AI 字幕） */
    public static class SubtitleTrack {
        public String lan = "";
        public String label = "";
        public String url = "";
    }

    /** 一条字幕：起止时间（毫秒）+ 文本 */
    public static class SubtitleCue {
        public long startMs;
        public long endMs;
        public String text = "";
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

    /** 每周必看的一期 */
    public static class Series {
        public int number;
        /** 2026第403期 12.04 - 12.10 */
        public String name = "";
        /** 哈利波特烦恼（这一期的主题） */
        public String subject = "";
    }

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

    public static class QrCode {
        public String url;
        public String key;
    }

    /** 轮询结果：code 0 成功；86101 未扫码；86090 已扫待确认；86038 过期 */
    public static class QrStatus {
        public int code;
        public String message;
    }

    // ================= 兼容门面：实现委托到各职责模块 =================

    public static Page recommend(int freshIdx) throws Exception {
        return RecommendApi.recommend(freshIdx);
    }

    public static String av2bv(long aid) {
        return RecommendApi.av2bv(aid);
    }

    public static long bv2av(String bvid) {
        return RecommendApi.bv2av(bvid);
    }

    public static void recommendDislike(long aid, long mid, String trackId,
                                        String gotoName) throws Exception {
        RecommendApi.dislikeRecommend(aid, mid, trackId, gotoName);
    }

    public static void blockUp(long mid) throws Exception {
        RecommendApi.blockUp(mid);
    }

    public static Page dynamic(String offset) throws Exception {
        return RecommendApi.dynamic(offset);
    }

    public static List<LiveArea> liveAreaList() throws Exception {
        return LiveApi.liveAreaList();
    }

    public static Page liveAreaRooms(int parentAreaId, int cateId, int pageNo) throws Exception {
        return LiveApi.liveAreaRooms(parentAreaId, cateId, pageNo);
    }

    public static Page liveList(int pageNo) throws Exception {
        return LiveApi.liveList(pageNo);
    }

    public static Page liveRecommend(int pageNo) throws Exception {
        return LiveApi.liveRecommend(pageNo);
    }

    public static Page liveFollow(int pageNo) throws Exception {
        return LiveApi.liveFollow(pageNo);
    }

    public static String liveStreamUrl(long roomId, int qn) throws Exception {
        return LiveApi.liveStreamUrl(roomId, qn);
    }

    public static DanmuInfo liveDanmuInfo(long roomId) throws Exception {
        return LiveApi.liveDanmuInfo(roomId);
    }

    public static LiveUrl liveUrl(long roomId, int qn, int preferCodec) throws Exception {
        return LiveApi.liveUrl(roomId, qn, preferCodec);
    }

    public static String cdnUrl(String url, String host) {
        return CdnApi.cdnUrl(url, host);
    }

    public static void applyCdnPreference(List<String> urls) {
        CdnApi.applyCdnPreference(urls);
    }

    public static String cdnSpeedSample() throws Exception {
        return CdnApi.cdnSpeedSample();
    }

    public static String speedTestUrl(String sample, String host) {
        return CdnApi.speedTestUrl(sample, host);
    }

    public static String pickUrlFast(List<String> urls) {
        return PlayUrlSupport.pickUrlFast(urls);
    }

    public static String pickUrl(List<String> urls) {
        return PlayUrlSupport.pickUrl(urls);
    }

    /** 网络切换时清空统一 HTTP 的连接池/DNS 以及 CDN 优选结果。 */
    public static void clearNetworkCaches() {
        Http.onNetworkChanged();
        PlayUrlSupport.clearPreferredHosts();
    }

    /** 切换 CDN 线路时只清 CDN 优选结果，不动正在使用的 HTTP 连接池。 */
    public static void clearCdnCaches() {
        PlayUrlSupport.clearPreferredHosts();
    }

    public static long videoDuration(String bvid) {
        return VideoApi.videoDuration(bvid);
    }

    public static long videoCid(String bvid) throws Exception {
        return VideoApi.videoCid(bvid);
    }

    public static VideoInfo videoInfo(String bvid) throws Exception {
        return VideoApi.videoInfo(bvid);
    }

    public static List<SubtitleTrack> subtitleTracks(String bvid, long cid, long epId)
            throws Exception {
        return VideoApi.subtitleTracks(bvid, cid, epId);
    }

    public static List<SubtitleCue> subtitleCues(String url) throws Exception {
        return VideoApi.subtitleCues(url);
    }

    public static void reportHistory(long aid, long cid, long epid, long progressSec)
            throws Exception {
        VideoApi.reportHistory(aid, cid, epid, progressSec);
    }

    public static String qnName(int qn) {
        return VideoApi.qnName(qn);
    }

    public static VideoUrl videoUrl(String bvid, long cid, int qn) throws Exception {
        return VideoApi.videoUrl(bvid, cid, qn);
    }

    public static VideoUrl videoUrl(String bvid, long cid, int qn,
                                    boolean allowDolby, int preferCodec) throws Exception {
        return VideoApi.videoUrl(bvid, cid, qn, allowDolby, preferCodec);
    }

    public static Page popular(int pageNo) throws Exception {
        return BrowseApi.popular(pageNo);
    }

    public static List<Series> popularSeriesList() throws Exception {
        return BrowseApi.popularSeriesList();
    }

    public static Page popularSeriesOne(int number) throws Exception {
        return BrowseApi.popularSeriesOne(number);
    }

    public static Page ranking(int rid, int pageNo) throws Exception {
        return BrowseApi.ranking(rid, pageNo);
    }

    public static List<CardItem> related(String bvid) throws Exception {
        return BrowseApi.related(bvid);
    }

    public static Page search(String keyword, String type, String order, int pageNo)
            throws Exception {
        return BrowseApi.search(keyword, type, order, pageNo);
    }

    public static Page pgcRank(int seasonType, int pageNo) throws Exception {
        return PgcApi.pgcRank(seasonType, pageNo);
    }

    public static Page pgcRank(int seasonType, int pageNo, String corner) throws Exception {
        return PgcApi.pgcRank(seasonType, pageNo, corner);
    }

    public static Page pgcSeasonRank(int seasonType, String corner, int pageNo)
            throws Exception {
        return PgcApi.pgcSeasonRank(seasonType, corner, pageNo);
    }

    public static Season pgcSeason(long seasonId) throws Exception {
        return PgcApi.pgcSeason(seasonId);
    }

    public static Season pgcSeasonByEp(long epId) throws Exception {
        return PgcApi.pgcSeasonByEp(epId);
    }

    public static long pgcCid(long epId) {
        return PgcApi.pgcCid(epId);
    }

    public static long pgcEpDuration(long epId) {
        return PgcApi.pgcEpDuration(epId);
    }

    public static PgcUrl pgcUrl(long epId, int qn) throws Exception {
        return PgcApi.pgcUrl(epId, qn);
    }

    public static PgcUrl pgcUrl(long epId, int qn, boolean allowDolby, int preferCodec)
            throws Exception {
        return PgcApi.pgcUrl(epId, qn, allowDolby, preferCodec);
    }

    public static List<FavFolder> favFolders() throws Exception {
        return LibraryApi.favFolders();
    }

    public static String favFolderCover(long mediaId) {
        return LibraryApi.favFolderCover(mediaId);
    }

    public static Page favVideos(long mediaId, int pn) throws Exception {
        return LibraryApi.favVideos(mediaId, pn);
    }

    public static Page history(long max, long viewAt, String business) throws Exception {
        return LibraryApi.history(max, viewAt, business);
    }

    public static Up upInfo(long mid) throws Exception {
        return AccountApi.upInfo(mid);
    }

    public static UpLive upLiveStatus(long mid) throws Exception {
        return AccountApi.upLiveStatus(mid);
    }

    /** 关注 / 取关 UP 主（需登录） */
    public static void modifyFollow(long mid, boolean follow) throws Exception {
        AccountApi.modifyFollow(mid, follow);
    }

    public static Page upVideos(long mid, int pageNo) throws Exception {
        return AccountApi.upVideos(mid, pageNo);
    }

    /** UP 主的全部合集与系列（一次拉完，按合集在前、系列在后） */
    public static List<UpCollection> upCollections(long mid) throws Exception {
        return SpaceCollectionApi.upCollections(mid);
    }

    /** 某个合集或系列下的视频分页 */
    public static Page upCollectionVideos(long mid, UpCollection collection,
                                          int pageNo) throws Exception {
        return SpaceCollectionApi.upCollectionVideos(mid, collection, pageNo);
    }

    public static long videoMid(String bvid) throws Exception {
        return AccountApi.videoMid(bvid);
    }

    public static QrCode qrGenerate() throws Exception {
        return AccountApi.qrGenerate();
    }

    public static QrStatus qrPoll(String key) throws Exception {
        return AccountApi.qrPoll(key);
    }

    public static String navName() throws Exception {
        return AccountApi.navName();
    }

    public static void logout() {
        AccountApi.logout();
    }

    public static String formatCount(long n) {
        return ApiUtils.formatCount(n);
    }

    public static String playText(JSONObject stat) {
        return ApiUtils.playText(stat);
    }

    public static String formatDuration(long sec) {
        return ApiUtils.formatDuration(sec);
    }
}
