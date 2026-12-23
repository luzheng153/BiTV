package com.dsfish.bilitv.player;

import com.dsfish.bilitv.api.BiliApi;

import java.util.ArrayList;
import java.util.List;

/** 一次取流的结果：播放器播放、断流换源、弹幕与进度显示都只依赖这份快照。 */
final class PlaybackSource {

    String url;
    /** 接口给的视频标题（Intent 里没带标题时用它补上，暂停时显示完整标题）。 */
    String title;
    /** 视频轨 / 音频轨直链（fMP4），优先用它们合并播放。 */
    String vUrl;
    String aUrl;
    /** 视频轨 / 音频轨候选地址，加载失败时回退。 */
    List<String> vUrls = new ArrayList<>();
    List<String> aUrls = new ArrayList<>();
    /** MP4 兜底的全部候选地址（断流时按它换源）。 */
    List<String> mp4Urls = new ArrayList<>();
    int qn;
    boolean preview;
    /** 实际选中的视频编码：7 = AVC，12 = HEVC（AVC 缺失时回退）。 */
    int codec = 7;
    /** 实际选中的音频轨：AAC / DOLBY。 */
    String audioCodec = "AAC";
    /** 直播流是否为 HLS（false = FLV）。 */
    boolean hls = true;
    /** 直播候选地址（接口给的多个 host，最快那个排最前）。 */
    List<String> liveUrls = new ArrayList<>();
    /** 弹幕 oid（cid），0 = 没有弹幕。 */
    long oid;
    /** 分P 列表（只在换视频的那一次加载里带回来）。 */
    List<BiliApi.Pg> pages;
    /** 视频时长（毫秒），分轨播放时 ExoPlayer 拿不到，进度条用它。 */
    long durationMs;
    /** 可选档位（首次请求就带回来，避免二次请求）。 */
    List<Integer> accept = new ArrayList<>();
    /** 视频 aid（历史上报用；番剧为 0）。 */
    long aid;
    /** 投稿原始宽高（竖屏视频要按这个比例显示，不能用流里的 SAR）。 */
    int width;
    int height;
}