package com.dsfish.bilitv.ui;

import android.app.Activity;
import android.content.Intent;
import android.text.TextUtils;

import com.dsfish.bilitv.BuildConfig;
import com.dsfish.bilitv.player.PlayerActivity;
import com.dsfish.bilitv.util.Sp;

/**
 * 首页启动阶段的一次性逻辑：
 * - 上次播放异常退出时自动降级解码；
 * - 读取编码偏好；
 * - 处理外部 Intent 直达视频 / 直播 / UP 主 / 番剧。
 */
final class MainStartup {

    private MainStartup() {
    }

    /**
     * 崩溃自愈。
     * 解码器 native 崩溃（SIGSEGV）Java 层完全抓不到，只能靠「起播前落的标记」判断：
     * PlayerActivity 每次 setMediaSource 前会同步写 playing 标记，正常播满 10 秒或正常退出会清掉。
     * 启动时标记还在 = 上一轮是异常退出，先把解码退回 AVC，避免同一个视频连续崩。
     */
    static void checkLastPlayCrash(Activity activity) {
        String mark = Sp.get("playing", "");
        if (TextUtils.isEmpty(mark)) return;
        Sp.putSync("playing", "");
        com.dsfish.bilitv.AppLog.w("BiliTV", "last play did not finish: " + mark);
        // 偏好没落过盘的按构建默认算（默认 AVC）；只有明确选了 HEVC 时异常退出才需要降级
        if (prefCodec() == 12) {
            Sp.put("codec_pref", "7");
            android.widget.Toast.makeText(activity, "上次播放异常退出，已自动切换到 AVC 解码",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** 用户偏好编码：7 = AVC，12 = HEVC；没设置过按构建默认（默认 AVC 版 / -Pcodec=hevc 出 HEVC 版） */
    static int prefCodec() {
        String saved = Sp.get("codec_pref", "");
        if ("7".equals(saved)) return 7;
        if ("12".equals(saved)) return 12;
        return BuildConfig.PREFER_HEVC ? 12 : 7;
    }

    /**
     * 支持外部按 season_id / ep_id 直接打开剧集详情页，或按 bvid 直接播放视频。
     * 例：adb shell am start -n com.dsfish.bilitv/.ui.MainActivity --el season_id 46085
     *     adb shell am start -n com.dsfish.bilitv/.ui.MainActivity --es bvid BV1SvyNzfEB1
     */
    static void handleIntent(Activity activity) {
        Intent intent = activity.getIntent();
        String openBvid = intent == null ? null : intent.getStringExtra("bvid");
        if (!TextUtils.isEmpty(openBvid)) {
            // 标题留空，播放页会用接口返回的真实标题补上
            PlayerActivity.startVideo(activity, openBvid, null);
        }
        long openSeason = intent == null ? 0 : intent.getLongExtra("season_id", 0);
        long openEp = intent == null ? 0 : intent.getLongExtra("ep_id", 0);
        long openMid = intent == null ? 0 : intent.getLongExtra("mid", 0);
        long openRoom = intent == null ? 0 : intent.getLongExtra("room_id", 0);
        if (openRoom > 0) {
            PlayerActivity.startLive(activity, openRoom, "直播");
        } else if (openMid > 0) {
            SpaceActivity.start(activity, openMid, "");
        } else if (openSeason > 0) {
            SeasonActivity.start(activity, openSeason, "");
        } else if (openEp > 0) {
            SeasonActivity.startByEp(activity, openEp, "");
        }
    }
}
