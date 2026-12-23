package com.dsfish.bilitv.player;

import android.os.Handler;

import com.google.android.exoplayer2.Player;

/**
 * 起播卡住时每 3 秒打印一次播放器状态，正常播放时不输出。
 * 跟随 Activity 的 onResume / onPause / onStop 启停。
 */
final class PlayerDiagnostics {

    private final PlayerSession session;
    private final Handler handler;

    private final Runnable diag = new Runnable() {
        @Override
        public void run() {
            if (session.destroyed || !session.foreground) return;
            if (session.player != null && session.player.getPlaybackState() != Player.STATE_READY) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "diag state=" + session.player.getPlaybackState()
                        + " pos=" + session.player.getCurrentPosition()
                        + " bufPos=" + session.player.getBufferedPosition()
                        + " bufDur=" + session.player.getTotalBufferedDuration());
            }
            if (!session.destroyed && session.foreground) handler.postDelayed(this, 3000);
        }
    };

    PlayerDiagnostics(PlayerSession session, Handler handler) {
        this.session = session;
        this.handler = handler;
    }

    void start() {
        handler.removeCallbacks(diag);
        handler.postDelayed(diag, 3000);
    }

    void stop() {
        handler.removeCallbacks(diag);
    }
}
