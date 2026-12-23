package com.dsfish.bilitv.player;

import android.net.Uri;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.util.Diag;
import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.PlaybackException;

/**
 * 播放错误恢复策略：点播断流换源重试与重试计数、杜比/Hi-Res 音轨回退、HEVC→AVC 及降清晰度回退。
 * 只做恢复决策和状态维护，具体播放器操作、地址重新加载通过 Host 回调回播放引擎。
 */
final class PlaybackErrorRecovery {

    interface Host {
        boolean isLive();

        boolean isForeground();

        ExoPlayer getPlayer();

        AppCompatActivity activity();

        int currentCodec();

        void setCodecPref(int codec);

        boolean noDolby();

        void setNoDolby(boolean noDolby);

        String currentAudioCodec();

        void setReloadCodecOverride(int codec);

        boolean lowerOneQn();

        int qnIndex();

        void showHud(String text);

        void stopForReload();

        void load(boolean resetVodRetry);

        void retryLive(String why);

        void replayVodCandidate(String url, String vUrl, String aUrl, PlaybackSource r);

        void savePendingSeek(long positionMs);
    }

    private static final int VOD_RETRY_MAX = 4;

    private final Host host;

    // 点播断流换源
    private PlaybackSource lastRes;
    private int vodCandIdx = 0;
    private int vodRetry = 0;
    /** 解码失败自动降级：0 还没降 / 1 已切 AVC / 2 已再降一档清晰度 */
    private int decoderFallback = 0;

    PlaybackErrorRecovery(Host host) {
        this.host = host;
    }

    void clearLastRes() {
        lastRes = null;
    }

    /** 非直播取流成功后保存最近一次播放源，供断流换源使用。 */
    void onSourceLoaded(PlaybackSource result) {
        lastRes = result;
    }

    /** 换 P / 换视频：清空本次条目的解码降级状态。 */
    void resetForNewItem() {
        decoderFallback = 0;
    }

    /** 主动换档 / 新视频：点播重试计数归零。 */
    void resetRetryCounts() {
        vodRetry = 0;
        vodCandIdx = 0;
    }

    /** 网络切换：给点播换源一次全新的机会。 */
    void onNetworkChanged() {
        vodRetry = 0;
        vodCandIdx = 0;
    }

    /** 连续播放 10 秒稳定后重试计数归零，避免一小时里偶发断三次就撞上限。 */
    void onPlaybackStable() {
        vodRetry = 0;
        vodCandIdx = 0;
    }

    /**
     * 点播播放中断（CDN 断流 / 分片读不出来）的换源重试。
     * 返回 true 表示已经接管，调用方不要再弹失败提示。
     */
    boolean retryVod(String why) {
        ExoPlayer player = host.getPlayer();
        if (!host.isForeground() || player == null || lastRes == null) return false;
        if (vodRetry >= VOD_RETRY_MAX) return false;
        PlaybackSource r = lastRes;
        long pos = player.getCurrentPosition();
        if (pos > 2_000) host.savePendingSeek(pos);

        int n = Math.max(Math.max(r.vUrls.size(), r.aUrls.size()), r.mp4Urls.size());
        vodRetry++;
        PlaybackStats.recordRetry();
        PlaybackStats.recordStallReason(why);
        if (n <= 1) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "vod " + why + " (single cand) reload #" + vodRetry
                    + " pos=" + pos);
            host.showHud(why + "，重新取流（" + vodRetry + "/" + VOD_RETRY_MAX + "）");
            host.stopForReload();
            host.load(false);
            lastRes = r;    // load() 会清空它，这里放回去：下一轮出错还能接着重试同一个视频
            return true;
        }

        vodCandIdx = (vodCandIdx + 1) % n;
        String v = PlaybackSourceResolver.nextCand(r.vUrls, vodCandIdx);
        String a = PlaybackSourceResolver.nextCand(r.aUrls, vodCandIdx);
        String mp4 = PlaybackSourceResolver.nextCand(r.mp4Urls, vodCandIdx);
        com.dsfish.bilitv.AppLog.w("BiliTV", "vod " + why + " -> cand #" + vodCandIdx + "/" + n
                + " host=" + Uri.parse(v != null ? v : (mp4 == null ? "" : mp4)).getHost()
                + " pos=" + pos);
        host.showHud(why + "，换源重试（" + vodRetry + "/" + VOD_RETRY_MAX + "）");
        host.stopForReload();
        host.replayVodCandidate(mp4 == null ? r.url : mp4, v, a, r);
        return true;
    }

    /**
     * 处理播放器错误：直播换源/降编码、杜比音轨回退、HEVC→AVC、降清晰度、点播断流换源。
     * 返回 true 表示已经接管重试，false 表示由界面提示最终失败。
     */
    boolean handlePlaybackError(PlaybackException error) {
        Diag.recordPlayError("播放错误 " + error.getErrorCodeName()
                + (android.text.TextUtils.isEmpty(error.getMessage()) ? "" : "：" + error.getMessage()));
        if (host.isLive()) {
            if (host.currentCodec() == 12 && PlaybackErrorRules.isVideoCodecError(error)) {
                host.setReloadCodecOverride(7);
                Sp.putSync("playing", "");
                com.dsfish.bilitv.AppLog.w("BiliTV", "live HEVC decode error, retry as AVC");
            }
            host.retryLive(error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
                    ? PlaybackStats.REASON_LIVE_BEHIND : PlaybackStats.REASON_LIVE_IO);
            return true;
        }
        // 杜比 / Hi-Res 音轨在这台机器上起不来时，自动退回 AAC 重试一次
        String audioCodec = host.currentAudioCodec();
        if (!host.noDolby() && ("DOLBY".equals(audioCodec) || "FLAC".equals(audioCodec))) {
            host.setNoDolby(true);
            com.dsfish.bilitv.AppLog.w("BiliTV", audioCodec + " audio failed, retry with AAC");
            Toast.makeText(host.activity(), ("FLAC".equals(audioCodec) ? "Hi-Res 音轨" : "杜比音轨")
                    + "不可用，已切换到 AAC", Toast.LENGTH_LONG).show();
            host.load(false);
            return true;
        }
        if (PlaybackErrorRules.isVideoCodecError(error)) {
            PlaybackStats.recordStallReason(PlaybackStats.REASON_DECODE);
            if (decoderFallback == 0 && host.currentCodec() == 12) {
                decoderFallback = 1;
                host.setCodecPref(7);
                com.dsfish.bilitv.AppLog.w("BiliTV", "video codec error ("
                        + error.getErrorCodeName() + ") on HEVC, retry with AVC");
                Toast.makeText(host.activity(), "HEVC 解码失败，已自动改用 AVC", Toast.LENGTH_LONG).show();
                host.load(false);
                return true;
            }
            if (decoderFallback < 2 && host.lowerOneQn()) {
                decoderFallback = 2;
                com.dsfish.bilitv.AppLog.w("BiliTV", "decoder init failed, lower qn to index "
                        + host.qnIndex());
                Toast.makeText(host.activity(), "解码失败，已降低一档清晰度重试", Toast.LENGTH_LONG).show();
                host.load(false);
                return true;
            }
            decoderFallback = 2;
        }
        if (PlaybackErrorRules.isIoError(error) && retryVod(PlaybackStats.REASON_PLAYBACK_IO)) return true;
        return false;
    }
}