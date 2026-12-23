package com.dsfish.bilitv.player;

import android.os.Handler;
import android.text.TextUtils;

import com.dsfish.bilitv.model.CardItem;

/**
 * 起播后预解析「下一集 / 下一条视频」的播放地址（只取地址，不预载媒体流）。
 *
 * 点播：优先下一 P / 合集下一集；没有下一条（单 P / 最后一 P）时预取相关推荐第一条。
 * 番剧：预取当前集的下一集 ep_id。
 * 临近片尾由 PlayerPlaybackMonitor 触发 force=true 强制刷新。
 */
final class PlayerPrefetchPlanner {

    /** 起播稳定后再等 2 秒做下一集地址预取，不和首屏取流/缓冲抢带宽 */
    private static final long PREFETCH_DELAY_MS = 2_000;

    private final PlayerSession session;
    private final PlayerPlaybackEngine engine;
    private final PlaylistController playlist;
    private final Handler handler;

    private final Runnable prefetchNextRunnable = new Runnable() {
        @Override
        public void run() {
            request(false);
        }
    };

    PlayerPrefetchPlanner(PlayerSession session, PlayerPlaybackEngine engine,
                          PlaylistController playlist, Handler handler) {
        this.session = session;
        this.engine = engine;
        this.playlist = playlist;
        this.handler = handler;
    }

    /** 起播成功后延迟 2 秒预取，重复调用会重置计时。 */
    void scheduleDelayed() {
        handler.removeCallbacks(prefetchNextRunnable);
        handler.postDelayed(prefetchNextRunnable, PREFETCH_DELAY_MS);
    }

    void cancelScheduled() {
        handler.removeCallbacks(prefetchNextRunnable);
    }

    /** force=true：临近片尾强制刷新，绕过已有缓存重新解析地址。 */
    void request(final boolean force) {
        if (session.destroyed || !session.foreground || !session.prepared
                || session.player == null) return;
        // 普通预取只在起播稳定后做；临近片尾强制刷新时即使正在缓冲也要把下一条地址刷新出来
        if (!force && session.player.getPlaybackState() != com.google.android.exoplayer2.Player.STATE_READY) {
            return;
        }
        if (session.isLive()) return;
        if (session.isPgc()) {
            engine.prefetchPgcNext(session.seasonId, session.epId, force);
            return;
        }
        if (!session.isVideo()) return;
        PlaylistController.NextTarget next = playlist.nextPageTarget();
        if (next != null) {
            engine.prefetchVideo(next.bvid, next.cid, force);
            return;
        }
        final String currentBvid = session.bvid;
        playlist.requestFirstRelated(new PlaylistController.OnFirstRelated() {
            @Override
            public void onFirstRelated(CardItem item) {
                if (session.destroyed || !session.foreground || !session.prepared
                        || !session.isVideo()) return;
                if (item == null || TextUtils.isEmpty(item.bvid)
                        || item.bvid.equals(currentBvid)) return;
                engine.prefetchVideo(item.bvid, 0, force);
            }
        });
    }
}