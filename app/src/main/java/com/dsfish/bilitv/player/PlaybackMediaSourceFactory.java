package com.dsfish.bilitv.player;

import android.net.Uri;
import android.text.TextUtils;

import com.dsfish.bilitv.api.Http;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;
import com.google.android.exoplayer2.upstream.HttpDataSource;

import java.util.List;
import java.util.Map;

/**
 * 把取流结果包装成 ExoPlayer 的 MediaSource。
 * 直播 HLS/FLV、番剧分轨合并、普通视频 MP4 的差异只留在这里。
 */
final class PlaybackMediaSourceFactory {

    static MediaSource create(String url, String vUrl, String aUrl,
                              List<String> vUrls, List<String> aUrls,
                              boolean isLive, boolean hls, Map<String, String> headers) {
        HttpDataSource.Factory dsFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(Http.UA_PC)
                .setDefaultRequestProperties(headers)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000)
                .setAllowCrossProtocolRedirects(true);

        if (isLive && hls) {
            // HLS 直播
            return new HlsMediaSource.Factory(dsFactory)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(url)));
        }
        if (isLive) {
            // FLV 直播
            return new ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(url)));
        }
        if (!TextUtils.isEmpty(vUrl) && !TextUtils.isEmpty(aUrl)) {
            // 番剧/影视高码率：视频轨 + 音频轨都是 fMP4 单文件，
            // 直接当渐进式流读（文件开头就是 ftyp+moov），再合并音视频。
            // 不用 DashMediaSource —— 实测它不会去加载 initialization 段，导致有数据解不出样本。
            // 探测选中的地址真正拉流时可能被掐断，逐个回退到备用 CDN
            DataSource.Factory vFactory = (vUrls != null && vUrls.size() > 1)
                    ? new FallbackDataSourceFactory(vUrls, dsFactory, "video") : dsFactory;
            DataSource.Factory aFactory = (aUrls != null && aUrls.size() > 1)
                    ? new FallbackDataSourceFactory(aUrls, dsFactory, "audio") : dsFactory;
            MediaSource video = new ProgressiveMediaSource.Factory(vFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(vUrl)));
            MediaSource audio = new ProgressiveMediaSource.Factory(aFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(aUrl)));
            return new MergingMediaSource(video, audio);
        }
        // MP4 直链
        return new ProgressiveMediaSource.Factory(dsFactory)
                .createMediaSource(MediaItem.fromUri(Uri.parse(url)));
    }

    private PlaybackMediaSourceFactory() {
    }
}