package com.dsfish.bilitv.player;

import com.dsfish.bilitv.util.Sp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 播放清晰度、解码与音频轨道状态。
 *
 * 只管理当前请求参数、可选档位与本次会话的临时覆盖，不直接操作播放器或界面；
 * 点播加载重试、设置面板切换档位和播放 HUD 都从这里读取一致的状态。
 */
final class PlaybackQualityController {

    private static final int[] LIVE_QNS = PlayerQuality.LIVE_QNS;
    private static final int DEFAULT_VIDEO_QN = PlayerQuality.DEFAULT_VIDEO_QN;

    /** 视频实际可选档位（由接口 accept_quality 动态填充）。 */
    private final List<Integer> videoQns = new ArrayList<>();
    private int qnIndex = 0;
    /** 视频当前实际播放档位。 */
    private int currentVideoQn = DEFAULT_VIDEO_QN;
    /** 杜比音轨起播失败后置 true，本次播放只用 AAC。 */
    private boolean noDolby = false;
    /** 当前实际使用的音频轨。 */
    private String currentAudioCodec = "AAC";
    /** 解码方式偏好：12 = HEVC 优先，7 = AVC 优先。 */
    private int codecPref;
    /** 本次实际播放的轨道编码：7 = AVC，12 = HEVC。 */
    private int currentCodec = 7;
    /** 本次播放会话的临时编码覆盖（0 = 用 codecPref 偏好）。 */
    private int reloadCodecOverride = 0;

    PlaybackQualityController(int initialCodecPref) {
        this.codecPref = initialCodecPref;
    }

    /** 当前清晰度/编码请求参数，供取流接口构造请求。 */
    int requestQn(boolean isLive) {
        if (isLive) return LIVE_QNS[qnIndex];
        if (videoQns.isEmpty()) return DEFAULT_VIDEO_QN;
        return videoQns.get(qnIndex);
    }

    int requestCodec() {
        return reloadCodecOverride != 0 ? reloadCodecOverride : codecPref;
    }

    boolean requestDolby() {
        return Sp.getBool("dolby_on", false) && !noDolby;
    }

    /** 换 P / 换视频：清空本次条目的清晰度与解码回退状态（会话级编码覆盖保留到页面销毁）。 */
    void resetForNewItem() {
        noDolby = false;
        currentVideoQn = DEFAULT_VIDEO_QN;
        videoQns.clear();
        qnIndex = 0;
    }

    /** 清晰度降一档（accept_quality 是从高到低，index 越大越低）。 */
    boolean lowerOneQn(boolean isLive) {
        if (isLive) return false;
        if (videoQns.isEmpty()) return false;
        if (qnIndex >= videoQns.size() - 1) return false;
        qnIndex++;
        return true;
    }

    /** 用接口返回的可选档位填充清晰度列表（不再二次请求）。 */
    void applyVideoPlayback(int actualQn, int codec, String audioCodec, List<Integer> accept) {
        currentVideoQn = actualQn;
        currentCodec = codec;
        currentAudioCodec = audioCodec == null ? "AAC" : audioCodec;
        videoQns.clear();
        if (accept != null) {
            for (Integer q : accept) {
                if (q != null && q <= DEFAULT_VIDEO_QN && !videoQns.contains(q)) {
                    videoQns.add(q);
                }
            }
            Collections.sort(videoQns, Collections.reverseOrder());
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

    void applyLivePlayback(int codec, String audioCodec) {
        currentCodec = codec;
        currentAudioCodec = audioCodec == null ? "AAC" : audioCodec;
    }

    /** 在创建媒体源前先记录本次实际编码，与原有起播时序保持一致。 */
    void setCurrentCodec(int codec) {
        currentCodec = codec;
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

    int getCurrentVideoQn() {
        return currentVideoQn;
    }

    int getCurrentCodec() {
        return currentCodec;
    }

    String getCurrentAudioCodec() {
        return currentAudioCodec;
    }

    boolean isNoDolby() {
        return noDolby;
    }

    void setNoDolby(boolean value) {
        noDolby = value;
    }

    int getCodecPref() {
        return codecPref;
    }

    void setCodecPref(int codec) {
        codecPref = codec;
    }

    void setReloadCodecOverride(int codec) {
        reloadCodecOverride = codec;
    }

    boolean hasSessionAudioOverride() {
        return reloadCodecOverride != 0 || noDolby;
    }

    void clearSessionAudioOverride() {
        reloadCodecOverride = 0;
        noDolby = false;
    }
}