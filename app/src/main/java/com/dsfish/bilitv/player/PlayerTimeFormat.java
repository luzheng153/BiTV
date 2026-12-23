package com.dsfish.bilitv.player;

import java.util.Locale;

/** 播放页时间文案格式。 */
final class PlayerTimeFormat {

    /** 秒 → mm:ss（超过 1 小时按总分钟数算）。 */
    static String fmtMinSec(long sec) {
        if (sec < 0) sec = 0;
        return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    private PlayerTimeFormat() {
    }
}