package com.dsfish.bilitv.player;

import android.net.Uri;
import android.text.TextUtils;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.CdnSettings;
import com.dsfish.bilitv.util.Diag;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.source.MediaSource;

import java.util.List;
import java.util.Map;

/**
 * 把取流结果交给 ExoPlayer 起播，并生成清晰度 / 编码 / 音频 HUD 与诊断记录。
 * 只负责「播放器起播与提示」这一层，不管理加载代际、重试或清晰度状态。
 */
final class PlaybackMediaLauncher {

    interface Host {
        boolean isUiAlive();

        boolean isForeground();

        boolean isPgc();

        String getBvid();

        long getCid();

        ExoPlayer getPlayer();

        void showHud(String text);

        /** 取流已完成但页面在后台：回前台后需要重新加载。 */
        void onPlayDeferredUntilResume();
    }

    private final Host host;
    private final PlaybackQualityController quality;
    private final Map<String, String> headers;

    PlaybackMediaLauncher(Host host, PlaybackQualityController quality, Map<String, String> headers) {
        this.host = host;
        this.quality = quality;
        this.headers = headers;
    }

    void play(String url, String vUrl, String aUrl,
              List<String> vUrls, List<String> aUrls,
              boolean isLive, int actualQn, boolean preview,
              List<Integer> accept, int codec, String audioCodec, boolean hls) {
        ExoPlayer player = host.getPlayer();
        if (!host.isUiAlive() || player == null) return;
        if (!host.isForeground()) {
            host.onPlayDeferredUntilResume();
            com.dsfish.bilitv.AppLog.i("BiliTV", "play skipped: activity not foreground");
            return;
        }
        quality.setCurrentCodec(codec);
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
            quality.applyLivePlayback(codec, audioCodec);
            String liveCodecName = codec == 12 ? "HEVC/H.265" : "AVC/H.264";
            int liveQnIdx = Math.max(0, Math.min(quality.getQnIndex(), PlayerQuality.LIVE_QN_NAMES.length - 1));
            host.showHud("直播 · " + PlayerQuality.LIVE_QN_NAMES[liveQnIdx]
                    + " · " + liveCodecName
                    + (hls ? " · HLS" : " · FLV"));
            Diag.recordPlaySource("直播 · " + PlayerQuality.LIVE_QN_NAMES[liveQnIdx] + " · " + liveCodecName
                    + (hls ? " · HLS" : " · FLV")
                    + " · " + Uri.parse(url == null ? "" : url).getHost());
            com.dsfish.bilitv.AppLog.i("BiliTV", "live qn=" + actualQn
                    + " codec=" + (codec == 12 ? "HEVC" : "AVC") + " hls=" + hls);
        } else {
            quality.applyVideoPlayback(actualQn, codec, audioCodec, accept);
            String name = BiliApi.qnName(actualQn);
            String note = preview ? "（需要大会员，当前仅试看片段）" : "";
            String prefix = host.isPgc() ? "番剧 · " : "视频 · ";
            String via = !TextUtils.isEmpty(vUrl) ? " · 分轨" : " · MP4";
            String codecName = codec == 12 ? "HEVC/H.265" : "AVC/H.264";
            String audioName;
            if ("DOLBY".equals(quality.getCurrentAudioCodec())) audioName = "杜比 E-AC-3";
            else if ("FLAC".equals(quality.getCurrentAudioCodec())) audioName = "Hi-Res 无损";
            else audioName = "AAC";
            host.showHud(prefix + name + " · " + codecName + " · " + audioName + via + note);
            String sourceHost = Uri.parse(TextUtils.isEmpty(vUrl) ? (url == null ? "" : url) : vUrl).getHost();
            Diag.recordPlaySource(prefix.replace(" · ", "") + " " + name + " · " + codecName
                    + " · " + audioName + via + note
                    + " · " + sourceHost + " · " + CdnSettings.summary());
            com.dsfish.bilitv.AppLog.i("BiliTV", "actual qn=" + actualQn + " name=" + name
                    + " preview=" + preview
                    + " codec=" + codecName + " audio=" + quality.getCurrentAudioCodec()
                    + " merge=" + (!TextUtils.isEmpty(vUrl) && !TextUtils.isEmpty(aUrl))
                    + " accept=" + accept);
        }
    }
}