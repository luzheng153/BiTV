package com.dsfish.bilitv.player;

import android.text.TextUtils;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.PlaybackException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 点播播放会话：预取缓存命中、点播取流、杜比音轨回退、点播换源重试与下一集地址预取。
 * 直播相关逻辑由 LivePlaybackSession 处理，共享的取流/起播/清晰度能力通过引擎访问。
 */
final class VodPlaybackSession implements PlaybackErrorRecovery.Host {

    private final PlayerPlaybackEngine engine;
    private final PlaybackErrorRecovery recovery;
    private PlaybackPrefetcher prefetcher;

    VodPlaybackSession(PlayerPlaybackEngine engine) {
        this.engine = engine;
        this.recovery = new PlaybackErrorRecovery(this);
        this.prefetcher = new PlaybackPrefetcher(engine.activity, new PlaybackPrefetcher.Prefs() {
            @Override
            public int codecPref() {
                return VodPlaybackSession.this.engine.quality.requestCodec();
            }
        });
    }

    void load(int seq) {
        final String bvid = engine.host.getBvid();
        final long epId = engine.host.getEpId();
        final long cid = engine.host.getCid();
        final PlaybackSourceResolver.Request req = new PlaybackSourceResolver.Request(
                false, engine.host.isPgc(), bvid, engine.host.getRoomId(), epId, cid,
                engine.quality.requestQn(false), engine.quality.requestCodec(),
                engine.quality.requestDolby(), null, Collections.<String>emptySet());

        String cacheKey = PlaybackSourceResolver.cacheKey(req);
        PlaybackSource cached = PlaybackPrefetchCache.take(cacheKey);
        if (cached != null && (!TextUtils.isEmpty(cached.url) || !TextUtils.isEmpty(cached.vUrl))) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "prefetch hit " + (engine.host.isPgc() ? "ep=" + epId : bvid)
                    + " cid=" + cid + " qn=" + cached.qn + " codec=" + cached.codec);
            PlaybackStats.recordPrefetchHit();
            handleLoaded(seq, cached);
            return;
        }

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
        if (!engine.quality.isNoDolby() && "DOLBY".equals(result.audioCodec)
                && !Sp.getBool("dolby_on", false)) {
            engine.quality.setNoDolby(true);
            result.audioCodec = "AAC";
            result.aUrl = "";
            engine.load(false);
            return;
        }
        recovery.onSourceLoaded(result);
        engine.mediaLauncher.play(result.url, result.vUrl, result.aUrl, result.vUrls, result.aUrls,
                false, result.qn, result.preview, result.accept, result.codec,
                result.audioCodec, result.hls);
        if (!engine.host.isForeground()) return;
        engine.host.onDanmakuReady(result, false);
    }

    boolean handlePlaybackError(PlaybackException error) {
        return recovery.handlePlaybackError(error);
    }

    boolean retryVod(String why) {
        return recovery.retryVod(why);
    }

    void resetRetryCounts() {
        recovery.resetRetryCounts();
    }

    void resetForNewItem() {
        recovery.resetForNewItem();
    }

    void clearLastRes() {
        recovery.clearLastRes();
    }

    void onNetworkChanged() {
        recovery.onNetworkChanged();
    }

    void onPlaybackStable() {
        recovery.onPlaybackStable();
    }

    void cancelPendingPrefetch() {
        if (prefetcher != null) prefetcher.cancelPending();
    }

    void prefetchVideo(String bvid, long cid, boolean force) {
        if (TextUtils.isEmpty(bvid) || prefetcher == null) return;
        prefetcher.prefetchVideo(bvid, cid, force);
    }

    void prefetchPgcNext(long seasonId, long currentEpId, boolean force) {
        if (currentEpId <= 0 || prefetcher == null) return;
        prefetcher.prefetchPgcNext(seasonId, currentEpId, force);
    }

    void destroy() {
        if (prefetcher != null) prefetcher.destroy();
    }

    // ================= PlaybackErrorRecovery.Host =================

    @Override
    public boolean isForeground() {
        return engine.host.isForeground();
    }

    @Override
    public ExoPlayer getPlayer() {
        return engine.host.getPlayer();
    }

    @Override
    public AppCompatActivity activity() {
        return engine.activity;
    }

    @Override
    public int currentCodec() {
        return engine.quality.getCurrentCodec();
    }

    @Override
    public void setCodecPref(int codec) {
        engine.quality.setCodecPref(codec);
    }

    @Override
    public boolean noDolby() {
        return engine.quality.isNoDolby();
    }

    @Override
    public void setNoDolby(boolean noDolby) {
        engine.quality.setNoDolby(noDolby);
    }

    @Override
    public String currentAudioCodec() {
        return engine.quality.getCurrentAudioCodec();
    }

    @Override
    public void setReloadCodecOverride(int codec) {
        engine.quality.setReloadCodecOverride(codec);
    }

    @Override
    public boolean lowerOneQn() {
        return engine.quality.lowerOneQn(false);
    }

    @Override
    public int qnIndex() {
        return engine.quality.getQnIndex();
    }

    @Override
    public void showHud(String text) {
        engine.host.showHud(text);
    }

    @Override
    public void stopForReload() {
        engine.stopForReload();
    }

    @Override
    public void load(boolean resetVodRetry) {
        engine.load(resetVodRetry);
    }

    @Override
    public void replayVodCandidate(String url, String vUrl, String aUrl, PlaybackSource r) {
        engine.mediaLauncher.play(url, vUrl, aUrl, r.vUrls, r.aUrls, false,
                engine.quality.getCurrentVideoQn(), r.preview,
                new ArrayList<>(engine.quality.getVideoQns()),
                engine.quality.getCurrentCodec(), engine.quality.getCurrentAudioCodec(), false);
    }

    @Override
    public void savePendingSeek(long positionMs) {
        engine.setPendingSeekMs(positionMs);
    }
}