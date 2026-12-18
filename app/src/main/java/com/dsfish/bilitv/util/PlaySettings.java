package com.dsfish.bilitv.util;

/**
 * 播放策略开关。
 *
 * 免登录 1080P（照 PiliPlus 的 p1080 / tryLook）：
 * - 上游 PiliPlus 在取流时带 try_look=1，让未登录游客走 B 站官方「试看」策略拿 1080P 档；
 * - 这里按需求改成：未登录默认关闭，可由用户主动开启；已登录账号时禁止开启（固定关闭）。
 */
public class PlaySettings {

    /** 播放列表自动播放下一条：关闭 */
    public static final int AUTO_NEXT_OFF = -1;
    /** 可选延迟秒数（-1 = 关闭，0 = 播完立即切换） */
    public static final int[] AUTO_NEXT_SECONDS = {AUTO_NEXT_OFF, 0, 2, 5, 10};
    public static final String[] AUTO_NEXT_NAMES = {
            "关闭（播完不自动切换）",
            "0 秒（播完立即切换）",
            "2 秒后自动播放",
            "5 秒后自动播放",
            "10 秒后自动播放"
    };
    private static final String K_AUTO_NEXT_SEC = "auto_next_sec";

    /** 用户偏好：是否允许未登录时带 try_look=1（默认关闭） */
    private static final String K_P1080 = "p1080_try_look";

    /** 播放列表自动播放延迟（秒）；-1 表示关闭。首次读取兼容旧版 auto_next 开关 */
    public static int autoNextSec() {
        String saved = Sp.get(K_AUTO_NEXT_SEC, "");
        if (!saved.isEmpty()) {
            try {
                int v = Integer.parseInt(saved);
                for (int sec : AUTO_NEXT_SECONDS) {
                    if (sec == v) return v;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return Sp.getBool("auto_next", true) ? 10 : AUTO_NEXT_OFF;
    }

    public static int autoNextIndex() {
        int cur = autoNextSec();
        for (int i = 0; i < AUTO_NEXT_SECONDS.length; i++) {
            if (AUTO_NEXT_SECONDS[i] == cur) return i;
        }
        return AUTO_NEXT_SECONDS.length - 1;
    }

    public static void setAutoNextSec(int sec) {
        boolean valid = false;
        for (int s : AUTO_NEXT_SECONDS) {
            if (s == sec) {
                valid = true;
                break;
            }
        }
        if (!valid) sec = AUTO_NEXT_OFF;
        Sp.put(K_AUTO_NEXT_SEC, String.valueOf(sec));
        Sp.putBool("auto_next", sec >= 0);   // 兼容旧版偏好读取
    }

    public static String autoNextSummary() {
        int sec = autoNextSec();
        if (sec < 0) return "关闭";
        return sec + " 秒";
    }

    public static boolean p1080Pref() {
        return Sp.getBool(K_P1080, false);
    }

    /** 实际生效条件：未登录 且 用户开启 */
    public static boolean tryLook1080() {
        return !Sp.isLogin() && p1080Pref();
    }

    /** 保存偏好：已登录时强制关闭，禁止开启 */
    public static void setP1080(boolean on) {
        Sp.putBool(K_P1080, on && !Sp.isLogin());
    }

    /** 登录成功后强制关闭（已登录账号禁止开启） */
    public static void forceOff() {
        if (p1080Pref()) Sp.putBool(K_P1080, false);
    }
}