package com.dsfish.bilitv.util;

/**
 * CDN 线路偏好。
 *
 * B 站 playurl 默认给的是 PCDN 节点（*.mcdn.bilivideo.cn:8082 / *.edge.mountaintoys.cn），
 * 在部分宽带上十几秒都连不上，表现就是「一直转圈」或者播放中途卡顿。
 * 三家的 upos 镜像共用同一套 /upgcxcode/ 路径，把 host 换掉就能走别家。
 *
 * 2.4 在与盒子同一个局域网的本机上，拿一条真实流地址逐个 host 实测过（Range 0-1023）：
 *   206 可用：ali 79ms / 08c 60ms / 08h 64ms / 08ct 64ms / upos-tf-all-hw 99ms /
 *            coso1 107ms / hwb 109ms / cos 119ms / cosb 149ms / alib 168ms / alio1 227ms
 *   不可用：hw、hwo1（302 需跟随，ExoPlayer 默认不跟跨域跳转）、aliov（403 且 4.9s）、
 *            hwov（连不上）、akamai（签名绑域名，换必 403）
 * 所以这里只列能通的线路，默认 08h（用户指定）。
 */
public class CdnSettings {

    public static final String K_CDN = "cdn_pref";
    /** 2.4 把 4 项扩成 11 项，旧下标要迁移一次，用这个键记住已经迁过 */
    private static final String K_MIGRATED = "cdn_pref_v2";
    /** 4.0.1 起默认线路由阿里云改为 08h；旧版本把「没设置过」也落盘成 0，升级时迁移一次 */
    private static final String K_DEFAULT_V401 = "cdn_pref_default_v401";
    /** 阿里云 0 / 08c 1 / 08h 2（默认）。 */
    public static final int DEFAULT_INDEX = 2;

    public static final String[] NAMES = {
            "阿里云",
            "08c 线路",
            "08h 线路（默认）",
            "08ct 线路",
            "腾讯云 cos",
            "腾讯云 cosb",
            "华为云 hwb",
            "阿里云 alib",
            "阿里云 alio1",
            "华为云 tf-hw",
            "自动（用接口给的源）"
    };
    public static final String[] HOSTS = {
            "upos-sz-mirrorali.bilivideo.com",
            "upos-sz-mirror08c.bilivideo.com",
            "upos-sz-mirror08h.bilivideo.com",
            "upos-sz-mirror08ct.bilivideo.com",
            "upos-sz-mirrorcos.bilivideo.com",
            "upos-sz-mirrorcosb.bilivideo.com",
            "upos-sz-mirrorhwb.bilivideo.com",
            "upos-sz-mirroralib.bilivideo.com",
            "upos-sz-mirroralio1.bilivideo.com",
            "upos-tf-all-hw.bilivideo.com",
            ""      // 空 = 不换源，按接口给的地址走
    };

    /**
     * 旧版 4 项（0 阿里云 / 1 腾讯云 / 2 08c / 3 自动）映射到新下标，
     * 老用户升级后还是同一条线路，不会突然换源。
     */
    private static final int[] OLD_MAP = {0, 4, 1, 10};

    /**
     * 迁移状态在内存里记一次，落盘用同步写（putSyncLong）。
     * 以前标记用 apply() 异步落盘：同一进程里连着调 index() 时可能读到还没落盘的旧下标，
     * 被二次映射一遍（1 腾讯云 → 4 本没错，但 4 又不在旧表范围里就随缘了；
     * 更隐蔽的是别的页面读到的中间值）。
     */
    private static volatile boolean migrated;

    public static int index() {
        if (!migrated) migrateOld();
        int i = (int) Sp.getLong(K_CDN, DEFAULT_INDEX);
        if (i < 0 || i >= HOSTS.length) i = DEFAULT_INDEX;
        return i;
    }

    private static synchronized void migrateOld() {
        if (migrated) return;
        if (Sp.getLong(K_MIGRATED, 0) == 0) {
            long old = Sp.getLong(K_CDN, -1);
            if (old >= 0 && old < OLD_MAP.length) {
                Sp.putSyncLong(K_CDN, OLD_MAP[(int) old]);
            }
            Sp.putSyncLong(K_MIGRATED, 1);
        }
        if (Sp.getLong(K_DEFAULT_V401, 0) == 0) {
            long cur = Sp.getLong(K_CDN, -1);
            // 旧版 migrateOld 会把未设置的默认值写成 0（阿里云）；
            // 一次性迁到新默认 08h，其它已选线路（08c / cos / hwb 等）保持不动。
            if (cur == 0) Sp.putSyncLong(K_CDN, DEFAULT_INDEX);
            Sp.putSyncLong(K_DEFAULT_V401, 1);
        }
        migrated = true;
    }

    public static void save(int idx) {
        if (idx < 0 || idx >= HOSTS.length) idx = DEFAULT_INDEX;
        Sp.putLong(K_CDN, idx);
    }

    public static String host() {
        return HOSTS[index()];
    }

    public static String summary() {
        return "CDN " + NAMES[index()].replace("（默认）", "").replace("（用接口给的源）", "");
    }
}
