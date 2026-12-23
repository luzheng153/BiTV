package com.dsfish.bilitv.player;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.DmSettings;
import com.dsfish.bilitv.util.NetworkMonitor;
import com.dsfish.bilitv.util.PlaybackStats;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.ui.PlayerView;

/**
 * 播放器页面（生命周期与控制器装配）。
 *
 * 具体职责已拆到同包各控制器/桥：
 * - PlayerPlaybackBridge：ExoPlayer 初始化、起播回调、看门狗 Host
 * - PlayerContentBridge：分 P / 相关视频切换与画面标题
 * - PlayerInputBridge：遥控器 / 触摸 / 长按快进动作与 Host
 * - PlayerSettingsBridge：设置面板 Host
 * - PlayerStatusBridge：弹幕与历史 Host
 * - PlayerPrefetchPlanner / PlayerDiagnostics：预取调度与卡顿诊断
 *
 * 视频：fMP4 分离轨（AVC/HEVC 硬解）；直播：FLV 长连接（Android 6 上 ExoPlayer 最稳）。
 * 遥控器：确定键暂停/继续，左右快进退，菜单键打开设置面板，下键打开播放列表，
 * 返回键要在 2 秒内连按两次才退出。底部只有一条细进度条，没有播放器自带的大控制条。
 */
public class PlayerActivity extends AppCompatActivity {

    private static final String EXTRA_MODE = "mode";
    private static final String EXTRA_BVID = "bvid";
    private static final String EXTRA_ROOM = "room";
    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_SEASON = "season";
    private static final String EXTRA_EP = "ep";
    private static final String EXTRA_MID = "mid";
    /** 多 P 稿件指定起始分 P 的 cid（历史记录里记着当时看的那一 P） */
    private static final String EXTRA_CID = "cid";
    /** 进入播放后直接跳到该位置继续看（毫秒；0 或不传 = 从头播） */
    private static final String EXTRA_RESUME_MS = "resume_ms";

    private final PlayerSession session = new PlayerSession();
    /** 首次 onResume：onCreate 里已经 load() 过一次，别马上重复请求 */
    private boolean firstResume = true;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private PlayerView playerView;
    private PlayerViewportController viewport;
    private PlayerOverlayController overlay;
    private PlayerDanmakuController danmaku;
    private PlayerSubtitleController subtitles;
    private PlayerHistoryReporter historyReporter;
    private PlayerKeySeekController keySeek;
    private PlaylistController playlist;
    private PlayerKeyDispatcher keyDispatcher;
    private PlayerTouchController touch;
    private PlayerSettingsController settings;

    private PlayerPlaybackEngine engine;
    private PlayerPlaybackBridge playbackBridge;
    private PlayerContentBridge contentBridge;
    private PlayerInputBridge inputBridge;
    private PlayerPrefetchPlanner prefetchPlanner;
    private PlayerDiagnostics diagnostics;
    private NetworkMonitor networkMonitor;

    /** 切换 CDN 线路后由设置页调用：清掉已经解析好的下一集地址缓存。 */
    public static void clearPrefetchCache() {
        PlaybackPrefetchCache.clear();
    }

    public static void startVideo(Context c, String bvid, String title) {
        startVideo(c, bvid, title, 0);
    }

    public static void startVideo(Context c, String bvid, String title, long mid) {
        startVideo(c, bvid, title, mid, 0, 0);
    }

    /** 带续播位置与分 P cid 的入口（历史记录卡片用） */
    public static void startVideo(Context c, String bvid, String title, long mid,
                                  long cid, long resumeMs) {
        Intent i = new Intent(c, PlayerActivity.class);
        i.putExtra(EXTRA_MODE, PlayerSession.MODE_VIDEO);
        i.putExtra(EXTRA_BVID, bvid);
        i.putExtra(EXTRA_TITLE, title);
        i.putExtra(EXTRA_MID, mid);
        if (cid > 0) i.putExtra(EXTRA_CID, cid);
        if (resumeMs > 0) i.putExtra(EXTRA_RESUME_MS, resumeMs);
        c.startActivity(i);
        Anim.open(c, Anim.NONE);
    }

    public static void startLive(Context c, long roomId, String title) {
        Intent i = new Intent(c, PlayerActivity.class);
        i.putExtra(EXTRA_MODE, PlayerSession.MODE_LIVE);
        i.putExtra(EXTRA_ROOM, roomId);
        i.putExtra(EXTRA_TITLE, title);
        c.startActivity(i);
        Anim.open(c, Anim.NONE);
    }

    /** 番剧/影视：播放指定剧集 */
    public static void startPgc(Context c, long seasonId, long epId, String title) {
        startPgc(c, seasonId, epId, title, 0);
    }

    /** 番剧/影视：播放指定剧集，resumeMs>0 时起播后跳到该位置续播 */
    public static void startPgc(Context c, long seasonId, long epId, String title, long resumeMs) {
        Intent i = new Intent(c, PlayerActivity.class);
        i.putExtra(EXTRA_MODE, PlayerSession.MODE_PGC);
        i.putExtra(EXTRA_SEASON, seasonId);
        i.putExtra(EXTRA_EP, epId);
        i.putExtra(EXTRA_TITLE, title);
        if (resumeMs > 0) i.putExtra(EXTRA_RESUME_MS, resumeMs);
        c.startActivity(i);
        Anim.open(c, Anim.NONE);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);

        Sp.init(this);

        View root = findViewById(android.R.id.content);
        playerView = findViewById(R.id.player_view);
        final TextView tipText = findViewById(R.id.tip_text);
        if (tipText != null) {
            // 提示条 6 秒后自动隐藏，不挡画面
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    tipText.setVisibility(View.GONE);
                }
            }, 6000);
        }

        Intent intent = getIntent();
        session.mode = intent.getStringExtra(EXTRA_MODE);
        session.bvid = intent.getStringExtra(EXTRA_BVID);
        session.roomId = intent.getLongExtra(EXTRA_ROOM, 0);
        session.seasonId = intent.getLongExtra(EXTRA_SEASON, 0);
        session.epId = intent.getLongExtra(EXTRA_EP, 0);
        session.title = intent.getStringExtra(EXTRA_TITLE);
        session.upMid = intent.getLongExtra(EXTRA_MID, 0);
        session.cid = intent.getLongExtra(EXTRA_CID, 0);
        long resumeMs = intent.getLongExtra(EXTRA_RESUME_MS, 0);

        // 解码方式：主页「设置」或播放菜单里改过就记住；没改过按构建默认
        // （默认 AVC，-Pcodec=hevc 出默认 HEVC 版，与 BuildConfig.PREFER_HEVC 一致）
        String savedCodec = Sp.get(PlayerSession.PREF_CODEC, "");
        int initialCodecPref;
        if ("7".equals(savedCodec)) initialCodecPref = 7;
        else if ("12".equals(savedCodec)) initialCodecPref = 12;
        else initialCodecPref = com.dsfish.bilitv.BuildConfig.PREFER_HEVC ? 12 : 7;

        if (!TextUtils.isEmpty(session.title)) {
            setTitle(session.title);
        }

        viewport = new PlayerViewportController(this, playerView);
        contentBridge = new PlayerContentBridge(this, session, viewport);
        overlay = new PlayerOverlayController(this, root, contentBridge);
        PlayerStatusBridge statusBridge = new PlayerStatusBridge(this, session);
        danmaku = new PlayerDanmakuController(this, findViewById(R.id.danmaku_view), statusBridge);
        danmaku.applySettings(DmSettings.on(), DmSettings.sizeSp(),
                DmSettings.alpha(), DmSettings.max());
        subtitles = new PlayerSubtitleController(this, findViewById(R.id.subtitle_text));
        historyReporter = new PlayerHistoryReporter(statusBridge);
        playlist = new PlaylistController(this, root, playerView, contentBridge);
        contentBridge.attachPlaylist(playlist);
        inputBridge = new PlayerInputBridge(this, session, playerView, overlay,
                historyReporter, playlist);
        keySeek = new PlayerKeySeekController(inputBridge);
        playbackBridge = new PlayerPlaybackBridge(this, session, playerView, viewport, overlay,
                danmaku, subtitles, historyReporter, playlist, keySeek, handler);
        engine = new PlayerPlaybackEngine(this, playbackBridge, initialCodecPref);
        if (resumeMs > 0) engine.setPendingSeekMs(resumeMs);   // STATE_READY 起播后跳到上次观看位置
        prefetchPlanner = new PlayerPrefetchPlanner(session, engine, playlist, handler);
        playbackBridge.attach(engine, prefetchPlanner);
        contentBridge.attach(playlist, engine, overlay, danmaku, historyReporter);
        keyDispatcher = new PlayerKeyDispatcher(inputBridge, overlay, playlist,
                keySeek, historyReporter);
        settings = new PlayerSettingsController(this,
                new PlayerSettingsBridge(session, engine, overlay, danmaku, subtitles, contentBridge));
        diagnostics = new PlayerDiagnostics(session, handler);
        PlaybackStats.recordSession();

        playbackBridge.initPlayer();
        touch = new PlayerTouchController(this, inputBridge);
        contentBridge.applyAspect();
        // 网络切换（Wi-Fi/有线切换、断网恢复）：清 DNS/连接池/CDN 优选与预取缓存，正在播则按当前进度重取流
        networkMonitor = new NetworkMonitor(this);
        networkMonitor.start(new NetworkMonitor.Listener() {
            @Override
            public void onNetworkChanged() {
                if (session.destroyed) return;
                com.dsfish.bilitv.AppLog.i("BiliTV", "network changed");
                PlaybackPrefetchCache.clear();
                BiliApi.clearNetworkCaches();
                PlaybackStats.recordNetworkChange();
                if (session.isLive()) danmaku.reconnectLive();
                engine.onNetworkChanged();
            }
        });
        engine.load();
        // 弹幕与底部进度条跟随屏幕垂直同步逐帧刷新
        danmaku.startLoop();
    }

    // ================= 弹幕与底部进度条 =================

    void tick(long frameTimeNanos) {
        if (session.player == null) return;
        final long actualPos;
        if (session.isLive()) {
            actualPos = android.os.SystemClock.elapsedRealtime() - danmaku.getLiveClockStart();
        } else {
            actualPos = session.player.getCurrentPosition();
        }
        if (keySeek.isActive()) keySeek.tick();
        danmaku.update(actualPos);
        if (subtitles != null && !session.isLive()) subtitles.update(actualPos);
        overlay.render(session.player, session.isLive(), session.prepared, session.totalDurationMs,
                actualPos, keySeek.isActive(), keySeek.getPreviewPosition(),
                touch.isTouchSeeking(), touch.getTouchSeekMs());
        playbackBridge.tick(actualPos);
    }

    // ================= 触摸 / 鼠标 =================

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // 播放列表面板开着：落在面板上的交给行自己点，点画面空白处 = 关面板
        if (playlist.isPanelVisible()) {
            if (ev.getX() >= playlist.getPanelLeft()) return super.dispatchTouchEvent(ev);
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) playlist.hide();
            return true;
        }
        return touch.dispatchTouchEvent(ev);
    }

    /** 鼠标滚轮：一格 15 秒，方向与遥控器左右键一致（往上滚 = 快进） */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (touch.dispatchGenericMotionEvent(ev)) return true;
        return super.dispatchGenericMotionEvent(ev);
    }

    // ================= 遥控器 =================

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int r = keyDispatcher.onKeyDown(keyCode, event);
        if (r == PlayerKeyDispatcher.RESULT_SUPER) return super.onKeyDown(keyCode, event);
        return r == PlayerKeyDispatcher.RESULT_CONSUMED;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int r = keyDispatcher.onKeyUp(keyCode);
        if (r == PlayerKeyDispatcher.RESULT_SUPER) return super.onKeyUp(keyCode, event);
        return r == PlayerKeyDispatcher.RESULT_CONSUMED;
    }

    // ================= 播放设置面板（菜单键） =================

    /** 菜单键 / 触摸右键打开设置面板；具体 UI 交给 PlayerSettingsController。 */
    void showSettingsDialog() {
        settings.showDialog();
    }

    /** 充电专属且当前账号未解锁：提示后跳过当前视频，播放下一条。 */
    void skipUpowerExclusive() {
        contentBridge.skipUpowerExclusive();
    }

    // ================= 生命周期 =================

    @Override
    protected void onPause() {
        super.onPause();
        session.foreground = false;
        engine.cancelLiveRetry();
        playbackBridge.resetLiveWatchdog();
        session.rebufferStartAtMs = 0;
        diagnostics.stop();
        prefetchPlanner.cancelScheduled();
        // 与 onStop 同语义：仅 onPause 没走到 onStop（分屏 / 被系统弹窗短暂遮挡）时，
        // 回来也要重建播放会话，不依赖之前残留的标记
        engine.markNeedReloadOnResume();
        keySeek.cancel();
        playlist.stopAutoNext();
        // 触摸手势的延时任务（单击判定 / 长按判定）别在后台偷偷放出来
        touch.onPause();
        // 切后台 / 退出前把进度写进历史记录
        historyReporter.reportProgress();
        historyReporter.stop();
        danmaku.stopLoop();
        if (session.player != null) session.player.setPlayWhenReady(false);
        danmaku.stopLive();
    }

    @Override
    protected void onStop() {
        super.onStop();
        diagnostics.stop();
        // 盒子只有一路 HEVC 硬解实例：本页被「空间 / 详情页」压在下面时如果不放手，
        // 新页面起播会 MediaCodec 初始化失败（error 0xfffffff4 = 资源不足）。
        // 这里 stop() 把解码器还回去，回到本页时再原地续播。
        // 直播以前漏了这一段：退到后台一直攥着解码器，回来还是静止画面
        danmaku.releaseCache();   // 16MB 贴图先还给系统
        if (session.player == null) return;
        // 注意：下面 stop() 的 STATE_IDLE 回调是异步的，状态要等回到主线程才变；
        // 这里先把 prepared 置回 false，避免回到本页前那几条迟到的 STATE_READY 又把
        // 已经放掉解码器的会话标成「在播」（以前只在直播分支置了，点播漏了）
        boolean wasPrepared = session.prepared;
        session.prepared = false;
        if (session.isLive()) {
            engine.markNeedReloadOnResume();
            session.resumePosMs = -1;               // 直播没有续播位置，回来整条重载
        } else {
            // 点播：不管停的时候是否已经起播，回来都重新走一遍 load()——
            // load() 里的取流结果（新的 CDN 地址）会顺带按 pendingSeekMs 跳回刚才的位置。
            // 起播了的：把断点挪进 pendingSeekMs（load() 里不会被清掉）；
            // 还没起播（取流中）被压下去的：回来直接重取，不需要记位置。
            if (wasPrepared) {
                long pos = Math.max(0, session.player.getCurrentPosition());
                engine.setPendingSeekMs(pos);
                session.resumePosMs = pos;
            }
            engine.markNeedReloadOnResume();
        }
        session.player.setPlayWhenReady(false);
        session.player.stop();
        com.dsfish.bilitv.AppLog.i("BiliTV", "onStop: release codec, resumePos="
                + session.resumePosMs + " reload=见引擎");
    }

    @Override
    protected void onResume() {
        super.onResume();
        session.foreground = true;
        playbackBridge.resetLiveWatchdog();
        diagnostics.start();
        danmaku.startLoop();
        if (session.isLive() && session.player != null && session.prepared) {
            danmaku.startLive();
        }
        // 回来一律走 load()：onStop 已经放了硬解并 player.stop()，旧会话不能直接
        // seekTo + prepare 接着用（那是在已 stop 的会话上重播，状态回调还没回来时更不可靠）。
        // 断点在 onStop 时已经挪进 pendingSeekMs，load() 成功起播后会自动跳回去。
        // 以前这里分「prepared && resumePosMs>=0 原地续播 / needReloadOnResume 重载」两支，
        // 取流期间被压到后台（prepared=false）时会两个条件都不满足，回来就永远卡在加载圈。
        if (firstResume) {
            // onCreate 已经调用过 load()；load() 里置的 needReloadOnResume 是给
            // 「请求期间被压到后台」用的，首次进入前台时不要把刚发出的请求再重发一遍
            firstResume = false;
            engine.clearNeedReloadOnResume();
            return;
        }
        if (session.player != null && engine.consumeNeedReloadOnResume()) {
            session.resumePosMs = -1;
            com.dsfish.bilitv.AppLog.i("BiliTV", "onResume: reload (pendingSeekMs=" + engine.getPendingSeekMs() + ")");
            engine.load();
        }
    }

    @Override
    protected void onDestroy() {
        session.destroyed = true;
        // 正常退出：撤掉「异常退出」标记（真崩了走不到这里，标记留给下次启动判断）
        Sp.putSync("playing", "");
        danmaku.releaseCache();
        historyReporter.stop();
        danmaku.stopLoop();
        danmaku.stopLive();
        danmaku.destroy();
        historyReporter.destroy();
        overlay.destroy();
        playlist.destroy();
        if (networkMonitor != null) networkMonitor.stop();
        inputBridge.destroy();
        if (subtitles != null) subtitles.destroy();
        engine.destroy();
        keySeek.cancel();
        handler.removeCallbacksAndMessages(null);
        // v3.2.1：触摸延时任务以前漏清 —— 页面销毁后 tapRunnable 仍可能触发
        if (touch != null) touch.destroy();
        if (session.player != null) {
            session.player.release();
            session.player = null;
        }
        super.onDestroy();
    }
}
