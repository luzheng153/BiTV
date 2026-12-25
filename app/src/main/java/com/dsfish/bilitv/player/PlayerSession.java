package com.dsfish.bilitv.player;

import com.google.android.exoplayer2.ExoPlayer;

import java.util.HashSet;
import java.util.Set;

/**
 * 一次播放会话的可变状态：媒体身份、当前播放器与生命周期标志。
 *
 * 从 PlayerActivity 拆出，供播放引擎桥、输入桥、设置桥等共享；
 * 避免各个 Host 实现都反向持有 Activity 的一堆私有字段。
 */
final class PlayerSession {

    static final String MODE_VIDEO = "video";
    static final String MODE_LIVE = "live";
    static final String MODE_PGC = "pgc";

    /** 解码方式偏好的存储键（12 = HEVC，7 = AVC） */
    static final String PREF_CODEC = "codec_pref";

    ExoPlayer player;
    String mode;
    String bvid;
    long roomId;
    long seasonId;
    long epId;
    String title;
    long cid;
    /** UP 主 id（进入个人空间用） */
    long upMid;

    boolean prepared = false;
    /** Activity 是否在前台：被压到后台时迟到的取流结果不能起播，否则会和前台页面抢唯一的硬解实例 */
    boolean foreground = true;
    /** Activity 已销毁：异步回调（取流、弹幕、清晰度探测）回来时不能再碰 player / UI */
    volatile boolean destroyed = false;

    /** 当前视频总时长（毫秒），进度条用 */
    long totalDurationMs = 0;
    /** 上一次播放的 bvid：充电专属自动跳过相关推荐时排除它，避免立刻跳回刚看完的那条 */
    String prevBvid = "";
    /** 本次会话里已判定为充电专属的 bvid，避免反复尝试同一条（用户手动选播时清空） */
    final Set<String> upowerSkippedBvids = new HashSet<>();
    /** 当前视频的 aid（番剧为 0，走 epid 上报）；直播不报 */
    long historyAid = 0;
    /** onStop 释放解码器后要续播的位置（-1 = 不需要续播） */
    long resumePosMs = -1;
    /** 点播看门狗重试耗尽后只提示一次，避免每 15 秒反复弹同一句 */
    boolean vodStallFailedNotified = false;
    /** 播放中重新缓冲的开始时间（0 = 当前没在卡顿），用于统计缓冲时长 */
    long rebufferStartAtMs = 0;

    boolean isLive() {
        return MODE_LIVE.equals(mode);
    }

    boolean isPgc() {
        return MODE_PGC.equals(mode);
    }

    boolean isVideo() {
        return MODE_VIDEO.equals(mode);
    }
}