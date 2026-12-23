package com.dsfish.bilitv.player;

import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.PlaybackException;

/**
 * 直播播放会话：直播取流、候选线路记录、断流退避重连与直播解码错误处理。
 * 点播逻辑由 VodPlaybackSession 处理，共享的取流/起播/清晰度能力通过引擎访问。
 */
final class LivePlaybackSession implements LiveRecoveryController.Host {

    private final PlayerPlaybackEngine engine;
    private final LiveRecoveryController recovery;

    LivePlaybackSession(PlayerPlaybackEngine engine) {
        this.engine = engine;
        this.recovery = new LiveRecoveryController(this);
    }

    void load(int seq) {
        final PlaybackSourceResolver.Request req = new PlaybackSourceResolver.Request(
                true, engine.host.isPgc(), engine.host.getBvid(), engine.host.getRoomId(),
                engine.host.getEpId(), engine.host.getCid(),
                engine.quality.requestQn(true), engine.quality.requestCodec(),
                engine.quality.requestDolby(), recovery.forceUrl(), recovery.triedSnapshot());

        engine.sourceLoader.resolve(req, seq, new PlaybackSourceLoader.Listener() {
            @Override
            public void onSourceLoaded(int loadedSeq, PlaybackSource result) {
                handleLoaded(loadedSeq, result);
            }

            @Override
            public void onSourceError(int failedSeq, Exception e) {
                engine.handleLoadError(failedSeq, e);
            }
        });
    }

    private void handleLoaded(int seq, PlaybackSource result) {
        if (!engine.acceptLoaded(seq, result)) return;
        engine.host.onSourceMetadata(result);
        recovery.onCandidates(result.liveUrls);
        engine.mediaLauncher.play(result.url, result.vUrl, result.aUrl, result.vUrls, result.aUrls,
                true, result.qn, result.preview, result.accept, result.codec,
                result.audioCodec, result.hls);
        if (!engine.host.isForeground()) return;
        engine.host.onDanmakuReady(result, true);
    }

    /** 直播错误：HEVC 解码失败先切 AVC，再按直播错误类型退避重连。 */
    boolean handlePlaybackError(PlaybackException error) {
        if (engine.quality.getCurrentCodec() == 12 && PlaybackErrorRules.isVideoCodecError(error)) {
            engine.quality.setReloadCodecOverride(7);
            Sp.putSync("playing", "");
            com.dsfish.bilitv.AppLog.w("BiliTV", "live HEVC decode error, retry as AVC");
        }
        recovery.retry(error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
                ? PlaybackStats.REASON_LIVE_BEHIND : PlaybackStats.REASON_LIVE_IO);
        return true;
    }

    void retry(String why) {
        recovery.retry(why);
    }

    void clearReloadState() {
        recovery.clearReloadState();
    }

    void cancel() {
        recovery.cancel();
    }

    void resetForNewItem() {
        recovery.resetForNewItem();
    }

    void resetFailures() {
        recovery.resetFailures();
    }

    void onNetworkChanged(boolean live) {
        recovery.onNetworkChanged(live);
    }

    void onPlaybackStable() {
        recovery.onPlaybackStable();
    }

    // ================= LiveRecoveryController.Host =================

    @Override
    public boolean isUiAlive() {
        return engine.host.isUiAlive();
    }

    @Override
    public boolean isForeground() {
        return engine.host.isForeground();
    }

    @Override
    public boolean isLive() {
        return engine.host.isLive();
    }

    @Override
    public void showHud(String text) {
        engine.host.showHud(text);
    }

    @Override
    public void load(boolean resetVodRetry) {
        engine.load(resetVodRetry);
    }
}