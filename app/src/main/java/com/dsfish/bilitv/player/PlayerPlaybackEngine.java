package com.dsfish.bilitv.player;

import android.net.Uri;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.CdnSettings;
import com.dsfish.bilitv.util.Diag;
import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.source.MediaSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 播放会话引擎：协调取流、清晰度/解码回退、点播与直播的换源重试、起播与续播定位。
 * 直播换源退避委托 LiveRecoveryController，错误恢复决策委托 PlaybackErrorRecovery；
 * 不直接持有界面控件，HUD/加载圈/弹幕/历史/页面状态通过 Host 通知 PlayerActivity。
 */
final class PlayerPlaybackEngine implements LiveRecoveryController.Host, PlaybackErrorRecovery.Host {

    interface Host {
        boolean isUiAlive();

        boolean isForeground();

        boolean isLive();

        boolean isPgc();

        String getBvid();

        long getRoomId();

        long getEpId();

        long getCid();

        void setCid(long cid);

        ExoPlayer getPlayer();

        void onLoadStarted();

        void onSourceMetadata(PlaybackSource result);

        void onDanmakuReady(PlaybackSource result, boolean live);

        void onLoadFailed(String msg);

        /** 充电专属且未解锁：提示后跳过当前视频，不能继续显示加载圈。 */
        void onUpowerExclusive(String title);

        void onStoppedForReload();

        void cancelKeySeek();

        void showHud(String text);
    }

    private static final int[] LIVE_QNS = PlayerQuality.LIVE_QNS;
    private static final String[] LIVE_QN_NAMES = PlayerQuality.LIVE_QN_NAMES;
    private static final int DEFAULT_VIDEO_QN = PlayerQuality.DEFAULT_VIDEO_QN;

    private final AppCompatActivity activity;
    private final Host host;
    private final LiveRecoveryController liveRecovery;
    private final PlaybackErrorRecovery errorRecovery;
    private final Map<String, String> headers = new HashMap<>();

    /** 视频实际可选档位（由接口 accept_quality 动态填充） */
    private final List<Integer> videoQns = new ArrayList<>();
    private int qnIndex = 0;
    /** 视频当前实际播放档位 */
    private int currentVideoQn = DEFAULT_VIDEO_QN;
    /** 杜比音轨起播失败后置 true，本次播放只用 AAC */
    private boolean noDolby = false;
    /** 当前实际使用的音频轨 */
    private String currentAudioCodec = "AAC";
    /** 解码方式偏好：12 = HEVC 优先，7 = AVC 优先 */
    private int codecPref;
    /** 本次实际播放的轨道编码：7 = AVC，12 = HEVC */
    private int currentCodec = 7;
    /** 取流序号：只有最后一次 load() 的结果能生效 */
    private int loadSeq = 0;
    /** 换清晰度/换编码时要恢复到的位置（-1 = 不需要） */
    private long pendingSeekMs = -1;
    /** 本次播放会话的临时编码覆盖（0 = 用 codecPref 偏好） */
    private int reloadCodecOverride = 0;

    // 播放地址预取（只解析地址，不碰播放器）
    private PlaybackPrefetcher prefetcher;

    /** 当前取流的异步任务，切换视频/销毁时取消，避免旧请求占线程和回调 */
    private Async.Job loadJob;
    /** 最近一次 load() 开始时间，用于统计起播耗时 */
    private long loadStartAtMs = 0;

    /** 还没起播就被压到后台：回来要重新加载 */
    private boolean needReloadOnResume = false;

    PlayerPlaybackEngine(AppCompatActivity activity, Host host, int initialCodecPref) {
        this.activity = activity;
        this.host = host;
        this.codecPref = initialCodecPref;
        this.prefetcher = new PlaybackPrefetcher(activity, new PlaybackPrefetcher.Prefs() {
            @Override
            public int codecPref() {
                return prefetchCodec();
            }
        });
        this.liveRecovery = new LiveRecoveryController(this);
        this.errorRecovery = new PlaybackErrorRecovery(this);

        // B 站 CDN 校验 Referer / UA
        headers.put("Referer", "https://www.bilibili.com");
        headers.put("User-Agent", Http.UA_PC);
    }

    // ================= LiveRecoveryController / PlaybackErrorRecovery 宿主接口 =================

    @Override
    public boolean isUiAlive() {
        return host.isUiAlive();
    }

    @Override
    public boolean isForeground() {
        return host.isForeground();
    }

    @Override
    public boolean isLive() {
        return host.isLive();
    }

    @Override
    public AppCompatActivity activity() {
        return activity;
    }

    @Override
    public ExoPlayer getPlayer() {
        return host.getPlayer();
    }

    @Override
    public int currentCodec() {
        return currentCodec;
    }

    @Override
    public void setReloadCodecOverride(int codec) {
        reloadCodecOverride = codec;
    }

    @Override
    public boolean noDolby() {
        return noDolby;
    }

    @Override
    public void setNoDolby(boolean value) {
        noDolby = value;
    }

    @Override
    public String currentAudioCodec() {
        return currentAudioCodec;
    }

    @Override
    public int qnIndex() {
        return qnIndex;
    }

    @Override
    public void showHud(String text) {
        host.showHud(text);
    }

    @Override
    public void replayVodCandidate(String url, String vUrl, String aUrl, PlaybackSource r) {
        play(url, vUrl, aUrl, r.vUrls, r.aUrls, false,
                currentVideoQn, r.preview, new ArrayList<>(videoQns), currentCodec,
                currentAudioCodec, false);
    }

    @Override
    public void savePendingSeek(long positionMs) {
        pendingSeekMs = positionMs;
    }

    int getCurrentCodec() {
        return currentCodec;
    }

    int getCodecPref() {
        return codecPref;
    }

    @Override
    public void setCodecPref(int codec) {
        codecPref = codec;
    }

    List<Integer> getVideoQns() {
        return videoQns;
    }

    int getQnIndex() {
        return qnIndex;
    }

    void setQnIndex(int index) {
        qnIndex = index;
    }

    boolean hasSessionAudioOverride() {
        return reloadCodecOverride != 0 || noDolby;
    }

    void clearSessionAudioOverride() {
        reloadCodecOverride = 0;
        noDolby = false;
    }

    long getPendingSeekMs() {
        return pendingSeekMs;
    }

    void setPendingSeekMs(long ms) {
        pendingSeekMs = ms;
    }

    void clearLiveReloadState() {
        liveRecovery.clearReloadState();
    }

    /** 取消还没执行的直播重试（退到后台 / 手动换台 / 页面销毁时调用）。 */
    void cancelLiveRetry() {
        liveRecovery.cancel();
    }

    void destroy() {
        liveRecovery.cancel();
        if (loadJob != null) {
            loadJob.cancel();
            loadJob = null;
        }
        if (prefetcher != null) prefetcher.destroy();
    }

    /** 从发起取流到第一次 READY 的耗时，只在本次 load 的首次 READY 记一次。 */
    void onPlayerReady() {
        // 起播成功且页面在前台：这次 load 已经完成，别再让后续 onResume 误判为「后台加载未完成」而重复取流
        if (host.isForeground()) needReloadOnResume = false;
        if (loadStartAtMs <= 0) return;
        long cost = SystemClock.elapsedRealtime() - loadStartAtMs;
        loadStartAtMs = 0;
        PlaybackStats.recordStartup(cost);
    }

    /**
     * 网络切换（Wi-Fi/有线/热点切换或断网恢复）：取消旧预取，正在播放的点播/直播按当前进度重取流。
     * 暂停状态不自动恢复播放，避免用户没看时后台偷跑流量。
     */
    void onNetworkChanged() {
        if (prefetcher != null) prefetcher.cancelPending();
        if (!host.isUiAlive() || !host.isForeground()) return;
        ExoPlayer player = host.getPlayer();
        if (player == null || !player.getPlayWhenReady()) return;
        boolean live = host.isLive();
        // 换了网络：给直播重连和点播换源一次全新的机会
        errorRecovery.onNetworkChanged();
        liveRecovery.onNetworkChanged(live);
        if (!live) {
            long pos = player.getCurrentPosition();
            if (pos > 2_000) pendingSeekMs = pos;
        }
        com.dsfish.bilitv.AppLog.i("BiliTV", "network changed, reload " + (live ? "live" : "vod"));
        stopForReload();
        load(false);
    }

    void markNeedReloadOnResume() {
        needReloadOnResume = true;
    }

    void clearNeedReloadOnResume() {
        needReloadOnResume = false;
    }

    boolean consumeNeedReloadOnResume() {
        if (!needReloadOnResume) return false;
        needReloadOnResume = false;
        return true;
    }

    /** 换 P / 换视频：清空本次条目的清晰度与解码回退状态（会话级编码覆盖保留到页面销毁）。 */
    void resetForNewItem() {
        liveRecovery.resetForNewItem();
        noDolby = false;
        errorRecovery.resetForNewItem();
        pendingSeekMs = -1;
        currentVideoQn = DEFAULT_VIDEO_QN;
        videoQns.clear();
        qnIndex = 0;
    }

    /** 起播 READY 后恢复到换档/切后台前的位置。 */
    void applyPendingSeekOnReady() {
        ExoPlayer player = host.getPlayer();
        if (pendingSeekMs < 0 || player == null) return;
        long p = pendingSeekMs;
        pendingSeekMs = -1;
        // 已播到片尾（重播 / 断流续播回点在尾部）时别 seek 过尾，否则会卡在 ENDED 附近
        long dur = player.getDuration();
        if (dur > 0 && p > dur - 1500) p = Math.max(0, dur - 1500);
        player.seekTo(p);
        com.dsfish.bilitv.AppLog.i("BiliTV", "seek back to " + p + " after reload");
    }

    /** 连续播放 10 秒后重试计数归零，避免一小时里偶发断三次就撞上限。 */
    void onPlaybackStable() {
        errorRecovery.onPlaybackStable();
        liveRecovery.onPlaybackStable();
    }

    /**
     * 起播前必须先停掉上一条流，否则换 P / 换清晰度时旧画面继续走，
     * 而 prepared=false 又把按键全吞掉。
     */
    @Override
    public void stopForReload() {
        liveRecovery.cancel();
        host.cancelKeySeek();
        ExoPlayer player = host.getPlayer();
        if (player != null) {
            player.setPlayWhenReady(false);
            player.stop();
        }
        host.onStoppedForReload();
    }

    /** 清晰度降一档（accept_quality 是从高到低，index 越大越低） */
    @Override
    public boolean lowerOneQn() {
        if (host.isLive()) return false;
        if (videoQns == null || videoQns.isEmpty()) return false;
        if (qnIndex >= videoQns.size() - 1) return false;
        qnIndex++;
        return true;
    }

    /** 直播断流重连（带指数退避，优先换同路流的其他 host）。 */
    @Override
    public void retryLive(String why) {
        liveRecovery.retry(why);
    }

    /** 点播断流换源重试；返回 true 表示已经接管。 */
    boolean retryVod(String why) {
        return errorRecovery.retryVod(why);
    }

    /** 处理播放器错误；返回 true 表示已接管重试。 */
    boolean handlePlaybackError(PlaybackException error) {
        return errorRecovery.handlePlaybackError(error);
    }

    void load() {
        load(true);
    }

    /**
     * @param resetVodRetry true = 用户主动换档/换P/回前台/新视频，换源计数重新开始；
     *                      false = 断流/解码失败后的自动重试，保留 vodRetry 直到播稳 10 秒
     */
    @Override
    public void load(boolean resetVodRetry) {
        final int seq = ++loadSeq;
        if (resetVodRetry) {
            errorRecovery.resetRetryCounts();
            liveRecovery.resetFailures();
        }
        if (loadJob != null) {
            loadJob.cancel();
            loadJob = null;
        }
        errorRecovery.clearLastRes();
        needReloadOnResume = true;
        loadStartAtMs = SystemClock.elapsedRealtime();
        host.onLoadStarted();

        final boolean isLive = host.isLive();
        final int qn;
        if (isLive) {
            qn = LIVE_QNS[qnIndex];
        } else if (videoQns.isEmpty()) {
            qn = DEFAULT_VIDEO_QN;
        } else {
            qn = videoQns.get(qnIndex);
        }
        final int wantCodec = reloadCodecOverride != 0 ? reloadCodecOverride : codecPref;
        final Set<String> liveTriedSnapshot = liveRecovery.triedSnapshot();
        final boolean wantDolby = Sp.getBool("dolby_on", false) && !noDolby;
        final String bvid = host.getBvid();
        final long roomId = host.getRoomId();
        final long epId = host.getEpId();
        final long cid = host.getCid();

        final PlaybackSourceResolver.Request req = new PlaybackSourceResolver.Request(
                isLive, host.isPgc(), bvid, roomId, epId, cid,
                qn, wantCodec, wantDolby, liveRecovery.forceUrl(), liveTriedSnapshot);

        if (!isLive) {
            String cacheKey = PlaybackSourceResolver.cacheKey(req);
            PlaybackSource cached = PlaybackPrefetchCache.take(cacheKey);
            if (cached != null && (!TextUtils.isEmpty(cached.url) || !TextUtils.isEmpty(cached.vUrl))) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "prefetch hit " + (host.isPgc() ? "ep=" + epId : bvid)
                        + " cid=" + cid + " qn=" + cached.qn + " codec=" + cached.codec);
                PlaybackStats.recordPrefetchHit();
                handleLoaded(seq, false, cached);
                return;
            }
        }

        loadJob = Async.go(activity, new Async.Task<PlaybackSource>() {
            @Override
            public PlaybackSource run() throws Exception {
                return PlaybackSourceResolver.resolve(req);
            }
        }, new Async.Callback<PlaybackSource>() {
            @Override
            public void onSuccess(PlaybackSource result) {
                handleLoaded(seq, isLive, result);
            }

            @Override
            public void onError(Exception e) {
                if (!host.isUiAlive()) return;
                if (seq != loadSeq) return;
                if (e instanceof PlaybackSourceResolver.UpowerExclusiveException) {
                    PlaybackSourceResolver.UpowerExclusiveException ex =
                            (PlaybackSourceResolver.UpowerExclusiveException) e;
                    com.dsfish.bilitv.AppLog.i("BiliTV", "skip upower exclusive: " + ex.title);
                    Diag.recordPlayError("充电专属视频：" + ex.title);
                    host.onUpowerExclusive(ex.title);
                    return;
                }
                String msg = e.getMessage() == null ? "加载失败" : e.getMessage();
                Diag.recordPlayError("取流失败：" + msg);
                host.onLoadFailed(msg);
            }
        });
    }

    private void handleLoaded(int seq, boolean isLive, PlaybackSource result) {
        if (!host.isUiAlive()) return;
        if (seq != loadSeq) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "drop stale load #" + seq + " (now #" + loadSeq + ")");
            return;
        }
        if (TextUtils.isEmpty(result.url) && TextUtils.isEmpty(result.vUrl)) {
            Diag.recordPlayError("未获取到播放地址");
            host.onLoadFailed("未获取到播放地址");
            return;
        }
        host.onSourceMetadata(result);
        if (isLive) {
            liveRecovery.onCandidates(result.liveUrls);
        } else if (!noDolby && "DOLBY".equals(result.audioCodec)
                && !Sp.getBool("dolby_on", false)) {
            noDolby = true;
            result.audioCodec = "AAC";
            result.aUrl = "";
            load(false);
            return;
        }
        if (!isLive) errorRecovery.onSourceLoaded(result);
        play(result.url, result.vUrl, result.aUrl, result.vUrls, result.aUrls,
                isLive, result.qn, result.preview, result.accept, result.codec,
                result.audioCodec, result.hls);
        if (!host.isForeground()) return;
        host.onDanmakuReady(result, isLive);
    }

    // ================= 播放地址预取（委派给 PlaybackPrefetcher） =================

    private int prefetchCodec() {
        return reloadCodecOverride != 0 ? reloadCodecOverride : codecPref;
    }

    /** 预解析下一 P / 下一条视频的地址；cid=0 表示由 view 接口自己决定（换新视频时用）。 */
    void prefetchVideo(String bvid, long cid, boolean force) {
        if (host.isLive() || TextUtils.isEmpty(bvid) || prefetcher == null) return;
        prefetcher.prefetchVideo(bvid, cid, force);
    }

    /** 番剧：先找当前集的下一集 ep_id，再预解析下一集地址（跨 Activity 命中静态缓存）。 */
    void prefetchPgcNext(long seasonId, long currentEpId, boolean force) {
        if (host.isLive() || currentEpId <= 0 || prefetcher == null) return;
        prefetcher.prefetchPgcNext(seasonId, currentEpId, force);
    }

    private void play(String url, String vUrl, String aUrl,
                      List<String> vUrls, List<String> aUrls,
                      boolean isLive, int actualQn, boolean preview,
                      List<Integer> accept, int codec, String audioCodec, boolean hls) {
        ExoPlayer player = host.getPlayer();
        if (!host.isUiAlive() || player == null) return;
        if (!host.isForeground()) {
            needReloadOnResume = true;
            com.dsfish.bilitv.AppLog.i("BiliTV", "play skipped: activity not foreground");
            return;
        }
        currentCodec = codec;
        String bvid = host.getBvid();
        Sp.putSync("playing", (bvid == null ? "" : bvid) + "|" + host.getCid() + "|" + codec + "|"
                + System.currentTimeMillis());

        if (!isLive) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "cdn=" + CdnSettings.host()
                    + " cands=" + (vUrls == null ? 0 : vUrls.size())
                    + " mainHost=" + Uri.parse(vUrl == null ? "" : vUrl).getHost());
        }

        MediaSource source = PlaybackMediaSourceFactory.create(
                url, vUrl, aUrl, vUrls, aUrls, isLive, hls, headers);
        if (!host.isUiAlive()) return;
        player = host.getPlayer();
        if (player == null) return;
        player.setMediaSource(source);
        player.prepare();
        player.setPlayWhenReady(true);

        if (isLive) {
            currentAudioCodec = audioCodec == null ? "AAC" : audioCodec;
            String liveCodecName = codec == 12 ? "HEVC/H.265" : "AVC/H.264";
            int liveQnIdx = Math.max(0, Math.min(qnIndex, LIVE_QN_NAMES.length - 1));
            host.showHud("直播 · " + LIVE_QN_NAMES[liveQnIdx]
                    + " · " + liveCodecName
                    + (hls ? " · HLS" : " · FLV"));
            Diag.recordPlaySource("直播 · " + LIVE_QN_NAMES[liveQnIdx] + " · " + liveCodecName
                    + (hls ? " · HLS" : " · FLV")
                    + " · " + Uri.parse(url == null ? "" : url).getHost());
            com.dsfish.bilitv.AppLog.i("BiliTV", "live qn=" + actualQn
                    + " codec=" + (codec == 12 ? "HEVC" : "AVC") + " hls=" + hls);
        } else {
            currentVideoQn = actualQn;
            String name = BiliApi.qnName(actualQn);
            String note = preview ? "（需要大会员，当前仅试看片段）" : "";
            String prefix = host.isPgc() ? "番剧 · " : "视频 · ";
            String via = !TextUtils.isEmpty(vUrl) ? " · 分轨" : " · MP4";
            String codecName = codec == 12 ? "HEVC/H.265" : "AVC/H.264";
            currentAudioCodec = audioCodec == null ? "AAC" : audioCodec;
            String audioName;
            if ("DOLBY".equals(currentAudioCodec)) audioName = "杜比 E-AC-3";
            else if ("FLAC".equals(currentAudioCodec)) audioName = "Hi-Res 无损";
            else audioName = "AAC";
            host.showHud(prefix + name + " · " + codecName + " · " + audioName + via + note);
            String sourceHost = Uri.parse(TextUtils.isEmpty(vUrl) ? (url == null ? "" : url) : vUrl).getHost();
            Diag.recordPlaySource(prefix.replace(" · ", "") + " " + name + " · " + codecName
                    + " · " + audioName + via + note
                    + " · " + sourceHost + " · " + CdnSettings.summary());
            com.dsfish.bilitv.AppLog.i("BiliTV", "actual qn=" + actualQn + " name=" + name
                    + " preview=" + preview
                    + " codec=" + codecName + " audio=" + currentAudioCodec
                    + " merge=" + (!TextUtils.isEmpty(vUrl) && !TextUtils.isEmpty(aUrl))
                    + " accept=" + accept);
            applyQnList(accept);
        }
    }

    /** 用接口返回的可选档位填充清晰度列表（不再二次请求）。 */
    private void applyQnList(List<Integer> accept) {
        videoQns.clear();
        if (accept != null) {
            for (Integer q : accept) {
                if (q != null && q <= DEFAULT_VIDEO_QN && !videoQns.contains(q)) {
                    videoQns.add(q);
                }
            }
            java.util.Collections.sort(videoQns, java.util.Collections.reverseOrder());
        }
        if (videoQns.isEmpty()) {
            videoQns.add(DEFAULT_VIDEO_QN);
            videoQns.add(80);
            videoQns.add(64);
            videoQns.add(32);
            videoQns.add(16);
        }
        qnIndex = Math.max(0, videoQns.indexOf(currentVideoQn));
    }
}
