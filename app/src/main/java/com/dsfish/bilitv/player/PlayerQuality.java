package com.dsfish.bilitv.player;

/** 播放清晰度相关的固定选项。 */
final class PlayerQuality {

    /** 直播清晰度候选（AVC 可用档位）。 */
    static final int[] LIVE_QNS = {10000, 400, 250, 150, 80};
    static final String[] LIVE_QN_NAMES = {"原画", "蓝光", "超清", "高清", "流畅"};

    /** 视频默认请求 1080P 60帧(qn=116)，接口不支持时自动降到可用最高档。 */
    static final int DEFAULT_VIDEO_QN = 116;

    private PlayerQuality() {
    }
}