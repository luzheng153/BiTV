package com.dsfish.bilitv.player;

import android.os.SystemClock;
import android.text.TextUtils;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.util.Diag;
import com.dsfish.bilitv.util.PlaybackStats;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.PlaybackException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 播放会话引擎：负责共享状态与统一门面，点播和直播的取流、重试分别委托
 * VodPlaybackSession / LivePlaybackSession；清晰度状态、取流任务和起播也各自独立。
 * 不直接持有界面控件，HUD/加载圈/弹幕/历史/页面状态通过 Host 通知 PlayerActivity。
 */
final class PlayerPlaybackEngine implements PlaybackMediaLauncher.Host {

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

    final AppCompatActivity activity;
    final Host host;
    final PlaybackQualityController quality;
    final PlaybackSourceLoader sourceLoader;
    final PlaybackMediaLauncher mediaLauncher;

    private final Map<String, String> headers = new HashMap<>();
    private final VodPlaybackSession vodSession;
    private final LivePlaybackSession liveSession;

    /** 换清晰度/换编码时要恢复到的位置（-1 = 不需要） */
    private long pendingSeekMs = -1;

    /** 最近一次 load() 开始时间，用于统计起播耗时 */
    private long loadStartAtMs = 0;

    /** 还没起播就被压到后台：回来要重新加载 */
    private boolean needReloadOnResume = false;

    PlayerPlaybackEngine(AppCompatActivity activity, Host host, int initialCodecPref) {
        this.activity = activity;
        this.host = host;
        this.quality = new PlaybackQualityController(initialCodecPref);
        this.sourceLoader = new PlaybackSourceLoader(activity);

        // B 站 CDN 校验 Referer / UA
        headers.put("Referer", "https://www.bilibili.com");
        headers.put("User-Agent", Http.UA_PC);
        this.mediaLauncher = new PlaybackMediaLauncher(this, quality, headers);

        this.vodSession = new VodPlaybackSession(this);
        this.liveSession = new LivePlaybackSession(this);
    }

    // ================= PlaybackMediaLauncher.Host =================

    @Override
    public boolean isUiAlive() {
        return host.isUiAlive();
    }

    @Override
    public boolean isForeground() {
        return host.isForeground();
    }

    @Override
    public boolean isPgc() {
        return host.isPgc();
    }

    @Override
    public String getBvid() {
        return host.getBvid();
    }

    @Override
    public long getCid() {
        return host.getCid();
    }

    @Override
    public ExoPlayer getPlayer() {
        return host.getPlayer();
    }

    @Override
    public void showHud(String text) {
        host.showHud(text);
    }

    @Override
    public void onPlayDeferredUntilResume() {
        needReloadOnResume = true;
    }

    // ================= 清晰度 / 会话状态门面 =================

    int getCurrentCodec() {
        return quality.getCurrentCodec();
    }

    int getCodecPref() {
        return quality.getCodecPref();
    }

    void setCodecPref(int codec) {
        quality.setCodecPref(codec);
    }

    List<Integer> getVideoQns() {
        return quality.getVideoQns();
    }

    int getQnIndex() {
        return quality.getQnIndex();
    }

    void setQnIndex(int index) {
        quality.setQnIndex(index);
    }

    boolean hasSessionAudioOverride() {
        return quality.hasSessionAudioOverride();
    }

    void clearSessionAudioOverride() {
        quality.clearSessionAudioOverride();
    }

    long getPendingSeekMs() {
        return pendingSeekMs;
    }

    void setPendingSeekMs(long ms) {
        pendingSeekMs = ms;
    }

    void clearLiveReloadState() {
        liveSession.clearReloadState();
    }

    /** 取消还没执行的直播重试（退到后台 / 手动换台 / 页面销毁时调用）。 */
    void cancelLiveRetry() {
        liveSession.cancel();
    }

    void destroy() {
        liveSession.cancel();
        sourceLoader.destroy();
        vodSession.destroy();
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
        vodSession.cancelPendingPrefetch();
        if (!host.isUiAlive() || !host.isForeground()) return;
        ExoPlayer player = host.getPlayer();
        if (player == null || !player.getPlayWhenReady()) return;
        boolean live = host.isLive();
        // 换了网络：给直播重连和点播换源一次全新的机会
        vodSession.onNetworkChanged();
        liveSession.onNetworkChanged(live);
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
        liveSession.resetForNewItem();
        vodSession.resetForNewItem();
        pendingSeekMs = -1;
        quality.resetForNewItem();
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
        vodSession.onPlaybackStable();
        liveSession.onPlaybackStable();
    }

    /**
     * 起播前必须先停掉上一条流，否则换 P / 换清晰度时旧画面继续走，
     * 而 prepared=false 又把按键全吞掉。
     */
    void stopForReload() {
        liveSession.cancel();
        host.cancelKeySeek();
        ExoPlayer player = host.getPlayer();
        if (player != null) {
            player.setPlayWhenReady(false);
            player.stop();
        }
        host.onStoppedForReload();
    }

    /** 清晰度降一档（accept_quality 是从高到低，index 越大越低）。 */
    boolean lowerOneQn() {
        return quality.lowerOneQn(host.isLive());
    }

    /** 直播断流重连（带指数退避，优先换同路流的其他 host）。 */
    void retryLive(String why) {
        liveSession.retry(why);
    }

    /** 点播断流换源重试；返回 true 表示已经接管。 */
    boolean retryVod(String why) {
        return vodSession.retryVod(why);
    }

    /** 处理播放器错误；返回 true 表示已接管重试。 */
    boolean handlePlaybackError(PlaybackException error) {
        Diag.recordPlayError("播放错误 " + error.getErrorCodeName()
                + (TextUtils.isEmpty(error.getMessage()) ? "" : "：" + error.getMessage()));
        if (host.isLive()) return liveSession.handlePlaybackError(error);
        return vodSession.handlePlaybackError(error);
    }

    void load() {
        load(true);
    }

    /**
     * @param resetVodRetry true = 用户主动换档/换P/回前台/新视频，换源计数重新开始；
     *                      false = 断流/解码失败后的自动重试，保留重试计数直到播稳 10 秒
     */
    void load(boolean resetVodRetry) {
        final int seq = sourceLoader.beginLoad();
        if (resetVodRetry) {
            vodSession.resetRetryCounts();
            liveSession.resetFailures();
        }
        vodSession.clearLastRes();
        needReloadOnResume = true;
        loadStartAtMs = SystemClock.elapsedRealtime();
        host.onLoadStarted();
        if (host.isLive()) liveSession.load(seq);
        else vodSession.load(seq);
    }

    void handleLoadError(int seq, Exception e) {
        if (!host.isUiAlive()) return;
        if (!sourceLoader.isCurrent(seq)) return;
        if (e instanceof PlaybackSourceResolver.UpowerExclusiveException) {
            PlaybackSourceResolver.UpowerExclusiveException ex =
                    (PlaybackSourceResolver.UpowerExclusiveException) e;
            com.dsfish.bilitv.AppLog.i("BiliTV", "skip upower exclusive: " + ex.title);
            Diag.recordPlayError("充电专属视频：" + ex.title);
            host.onUpowerExclusive(ex.title);
            return;
        }
        String msg = e.getMessage() == null ? "加载失败" : e.getMessage();
        com.dsfish.bilitv.AppLog.w("BiliTV", "load failed: " + msg);
        Diag.recordPlayError("取流失败：" + msg);
        host.onLoadFailed(msg);
    }

    /** 点播 / 直播取流返回后的公共校验，失败时直接通知界面并返回 false。 */
    boolean acceptLoaded(int seq, PlaybackSource result) {
        if (!host.isUiAlive()) return false;
        if (!sourceLoader.isCurrent(seq)) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "drop stale load #" + seq
                    + " (now #" + sourceLoader.currentSeq() + ")");
            return false;
        }
        if (TextUtils.isEmpty(result.url) && TextUtils.isEmpty(result.vUrl)) {
            Diag.recordPlayError("未获取到播放地址");
            host.onLoadFailed("未获取到播放地址");
            return false;
        }
        return true;
    }

    // ================= 播放地址预取（仅点播） =================

    /** 预解析下一 P / 下一条视频的地址；cid=0 表示由 view 接口自己决定（换新视频时用）。 */
    void prefetchVideo(String bvid, long cid, boolean force) {
        if (host.isLive() || TextUtils.isEmpty(bvid)) return;
        vodSession.prefetchVideo(bvid, cid, force);
    }

    /** 番剧：先找当前集的下一集 ep_id，再预解析下一集地址（跨 Activity 命中静态缓存）。 */
    void prefetchPgcNext(long seasonId, long currentEpId, boolean force) {
        if (host.isLive() || currentEpId <= 0) return;
        vodSession.prefetchPgcNext(seasonId, currentEpId, force);
    }
}