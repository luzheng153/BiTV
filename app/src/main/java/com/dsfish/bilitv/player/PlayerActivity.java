package com.dsfish.bilitv.player;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.api.Danmaku;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.api.LiveDanmaku;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.ui.OptionPanel;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.CdnSettings;
import com.dsfish.bilitv.util.AspectSettings;
import com.dsfish.bilitv.util.DmSettings;
import com.dsfish.bilitv.util.PlaySettings;
import com.dsfish.bilitv.util.Sp;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.DefaultMediaSourceFactory;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.ui.PlayerView;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;
import com.google.android.exoplayer2.upstream.HttpDataSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 播放器。
 * 视频：MP4 直链（fnval=1），S905L 硬解 AVC。
 * 直播：HLS(ts) + avc 编码，Android 6 上 ExoPlayer 最稳。
 * 遥控器：确定键暂停/继续（按一下停、再按一下接着播），左右快进退，菜单键打开设置面板，
 * 下键打开播放列表（分P）/ 接下来播放（单 P），返回键要在 2 秒内连按两次才退出。
 * 底部只有一条细进度条，没有播放器自带的大控制条。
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

    private static final String MODE_VIDEO = "video";
    private static final String MODE_LIVE = "live";
    private static final String MODE_PGC = "pgc";

    /** 直播清晰度候选（AVC 可用档位） */
    private static final int[] LIVE_QNS = {10000, 400, 250, 150, 80};
    private static final String[] LIVE_QN_NAMES = {"原画", "蓝光", "超清", "高清", "流畅"};

    /** 视频默认请求 1080P 60帧(qn=116)，接口不支持时自动降到可用最高档 */
    private static final int DEFAULT_VIDEO_QN = 116;

    /** 解码方式偏好的存储键（12 = HEVC，7 = AVC） */
    private static final String PREF_CODEC = "codec_pref";

    /** 视频实际可选档位（由接口 accept_quality 动态填充） */
    private final List<Integer> videoQns = new ArrayList<>();

    private PlayerView playerView;
    private DanmakuView danmakuView;
    /** 屏幕最底部那条细进度条 */
    private ThinProgressBar bottomBar;
    /** 进度条左上方的小字：已播放 / 总时长 */
    private TextView timeText;
    /** 画面右上角的系统时间（暂停时、整点时显示） */
    private TextView clockText;
    private long clockShownMin = -1;
    private final java.text.SimpleDateFormat clockFmt =
            new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US);
    /** 上次显示过的秒数，只在变化时刷新文字 */
    private long timeShownSec = -1;
    /** 拖动进度条后临时显示时长的时间戳（elapsedRealtime） */
    private long timeShowUntil = 0;
    /** 暂停水印（小电视 + 两根竖条） */
    private PauseWatermark pauseMark;
    /** 暂停时左上角的完整标题（不省略） */
    private TextView titleText;
    /** 上一次渲染标题用的 key，避免每帧重建字符串 */
    private String titleKey = "";
    private LoadingCircle loading;
    private TextView infoText;
    private TextView hudText;

    // ---------- 播放列表 / 接下来播放 ----------
    /** 右侧面板容器（按下键、或播放结束时出现） */
    private LinearLayout nextPanel;
    /** 列表滚动容器：剧集多时可上下滚动，不再截断前几集 */
    private android.widget.ScrollView nextScroll;
    private LinearLayout nextItems;
    private TextView nextTitle;
    private TextView nextPageView;
    private TextView nextHint;
    /** 相关视频（右侧面板下半区；单 P 视频整个面板就是它） */
    private final List<CardItem> relatedItems = new ArrayList<>();
    private String relatedBvid = "";
    private int relatedSeq = 0;
    private boolean relatedLoading = false;
    private boolean relatedError = false;
    /** 相关视频区块里所有 View 的 tag（分 P 行用 Boolean.TRUE，不会冲突） */
    private static final String RELATED_TAG = "related";
    /** 播放列表分页：一页 14 条，左右键整页翻 */
    private static final int PAGE_SIZE = 14;
    private int listPage = 0;
    /** 当前视频的分P 列表（播放列表的唯一数据源，不再混相关推荐） */
    private final List<BiliApi.Pg> pages = new ArrayList<>();
    private String pagesBvid = "";
    private int curPage = 1;
    /** pages 是「合集」的剧集（换集要换 bvid），不是同一视频的分P */
    private boolean pagesIsSeason = false;
    /** 播完自动切下一条的倒计时（秒），0 = 没在倒计时 */
    private int autoNextLeft = 0;

    private ExoPlayer player;
    private String mode;
    private String bvid;
    private long roomId;
    private long seasonId;
    private long epId;
    private String title;
    private long cid;
    /** UP 主 id（进入个人空间用） */
    private long upMid;

    private int qnIndex = 0;
    private boolean prepared = false;
    /** 视频当前实际播放档位 */
    private int currentVideoQn = DEFAULT_VIDEO_QN;
    /** 杜比音轨起播失败后置 true，本次播放只用 AAC */
    private boolean noDolby = false;
    /** 当前实际使用的音频轨 */
    private String currentAudioCodec = "AAC";
    /** 解码方式偏好：12 = HEVC 优先，7 = AVC 优先（菜单里可改，跨剧集记住） */
    private int codecPref;
    /** 本次实际播放的轨道编码：7 = AVC，12 = HEVC（偏好 HEVC 但接口没给轨道时会回退成 AVC） */
    private int currentCodec = 7;
    /** 取流序号：只有最后一次 load() 的结果能生效，防止连点清晰度时旧结果覆盖新结果 */
    private int loadSeq = 0;
    /** Activity 是否在前台：被压到后台时迟到的取流结果不能起播，否则会和前台页面抢唯一的硬解实例 */
    private boolean foreground = true;
    /** 首次 onResume：onCreate 里已经 load() 过一次，别马上重复请求（会丢第一条结果、白白多等一轮） */
    private boolean firstResume = true;
    /** 换清晰度/换编码时要恢复到的位置（-1 = 不需要）。不接这个值，换档就从头开始播了 */
    private long pendingSeekMs = -1;
    /**
     * 本次播放会话的临时编码覆盖（0 = 用 codecPref 偏好）：直播 HEVC 解码失败时降 AVC 重连用。
     * 不写回 codecPref，也不碰用户偏好；换清晰度/重载后仍然生效，直到页面销毁。
     */
    private int reloadCodecOverride = 0;

    // ---------- 弹幕 ----------
    private LiveDanmaku liveDanmaku;
    /** 直播弹幕的时间轴起点（直播没有可用播放进度，用系统时钟） */
    private long liveClockStart = 0;
    /** 当前弹幕 oid（cid）；0 = 没有弹幕 */
    private long dmOid = 0;
    private boolean dmLoaded = false;
    /** 当前视频总时长（毫秒），进度条用 */
    private long totalDurationMs = 0;
    // ---------- 直播多源 ----------
    /** 当前直播流的候选地址（按探测结果排序），播放中断时依次换下一个 */
    private List<String> liveCands = new ArrayList<>();
    private int liveCandIdx = 0;
    /** 换源重试时强制使用的地址（null = 让接口+探测决定） */
    private String liveForceUrl = null;
    /** 本轮重连里已经试过、仍然失败的地址（换源时跳过，避免在两个 host 之间来回打转） */
    private final java.util.Set<String> liveTried = new java.util.HashSet<>();
    /** 直播连续重连轮数（候选地址全试完算一轮，重新拉流），播稳 10 秒后归零 */
    private int liveRetry = 0;
    private static final int LIVE_RETRY_MAX = 3;
    /** 返回键连按退出的时间戳 */
    private long lastBackAt = 0;

    // ---------- 点播断流换源 ----------
    /** 上一次成功取流的结果：断流时按它换候选地址重播，不必重新请求接口 */
    private Res lastRes;
    /** 点播候选地址下标（换源时逐个往后走） */
    private int vodCandIdx = 0;
    /** 点播连续换源次数，播稳 10 秒后归零，防止一个坏视频无限重试 */
    private int vodRetry = 0;
    private static final int VOD_RETRY_MAX = 4;

    // ---------- 观看历史 ----------
    /** 当前视频的 aid（番剧为 0，走 epid 上报）；直播不报 */
    private long historyAid = 0;
    /** Activity 已销毁：异步回调（取流、弹幕、清晰度探测）回来时不能再碰 player / UI */
    private volatile boolean destroyed = false;
    /** onStop 释放解码器后要续播的位置（-1 = 不需要续播） */
    private long resumePosMs = -1;
    /** 还没起播就被压到后台：回来要重新加载 */
    private boolean needReloadOnResume = false;
    /** 解码失败自动降级：0 还没降 / 1 已切 AVC / 2 已再降一档清晰度 */
    private int decoderFallback = 0;
    /** 当前视频投稿原始宽高（0 = 未知/非视频） */
    private int videoSourceW = 0;
    private int videoSourceH = 0;
    private boolean historyOn = false;
    /** 本次是从历史记录带着进度进来的（还没真正 seek 到续播点） */
    private boolean historyResumePending = false;
    /** 已经从历史记录自动定位到上次进度 */
    private boolean historyResumeApplied = false;
    private long historyResumeAppliedAt = 0;
    /** 本次退出是否要清掉观看进度（从历史续播后 2 秒内返回退出） */
    private boolean resetHistoryOnExit = false;
    /** 第一次按返回键时是否还在「历史续播后 2 秒」窗口内 */
    private boolean firstBackInResumeWindow = false;
    private final Handler historyHandler = new Handler(Looper.getMainLooper());

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, String> headers = new HashMap<>();

    // ---------- v2.7 触摸 / 鼠标 ----------
    /** 手势判定（自己算，不用 GestureDetector：注入的点击事件时间戳不稳，单/双击容易判错） */
    private Handler touchHandler;
    private Runnable tapRunnable;
    private Runnable longPressRunnable;
    private float touchDownX, touchDownY;
    private long touchDownAt;
    private long lastTapUpAt;
    private float lastTapX;
    private boolean doubleTapPending;
    /** 单击必须等这么久，避免双击的第一下就把视频暂停了 */
    private static final int SINGLE_TAP_MS = 350;
    /** 两次抬手间隔在这之内算双击 */
    private static final int DOUBLE_TAP_MS = 300;
    /** 按住这么久算长按（开播放列表） */
    private static final int LONG_PRESS_MS = 550;

    /** 手指/鼠标正按在底部进度条上拖动：此时进度条跟手，tick() 不再覆盖它 */
    private boolean touchSeeking = false;
    /** 拖动中的目标位置（毫秒） */
    private long touchSeekMs = 0;
    /** 底部进度条的触摸热区高度：条本身仍只有 1.8dp，外观一点没动，只是手指好按 */
    private static final int SEEK_TOUCH_DP = 56;
    /** 双击快进快退、鼠标滚轮快进快退的步长，和遥控器左右键一致 */
    private static final long TOUCH_SEEK_STEP = 15_000;
    /** 遥控器单击左右键的基础步长（也是长按预览的起步步长） */
    private static final long KEY_SEEK_TAP_STEP = 10_000;
    /** 长按期间预览推进的刷新间隔 */
    private static final long KEY_SEEK_UI_INTERVAL_MS = 50;

    /** 遥控器长按快进/快退预览状态：按住只改预览位置，松手才真正 seek */
    private boolean keySeekActive = false;
    private int keySeekDir = 0;
    private long keySeekStartPos = 0;
    private long keySeekPreviewPos = 0;
    private long keySeekDownAt = 0;
    private long keySeekLastUiAt = 0;
    private String keySeekHudText = "";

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
        i.putExtra(EXTRA_MODE, MODE_VIDEO);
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
        i.putExtra(EXTRA_MODE, MODE_LIVE);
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
        i.putExtra(EXTRA_MODE, MODE_PGC);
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

        playerView = findViewById(R.id.player_view);
        loading = findViewById(R.id.loading);
        infoText = findViewById(R.id.info_text);
        hudText = findViewById(R.id.hud_text);
        danmakuView = findViewById(R.id.danmaku_view);
        bottomBar = findViewById(R.id.bottom_progress);
        timeText = findViewById(R.id.time_text);
        clockText = findViewById(R.id.clock_text);
        pauseMark = findViewById(R.id.pause_watermark);
        titleText = findViewById(R.id.title_text);
        nextPanel = findViewById(R.id.next_panel);
        nextScroll = findViewById(R.id.next_scroll);
        nextItems = findViewById(R.id.next_items);
        nextTitle = findViewById(R.id.next_title);
        nextPageView = findViewById(R.id.next_page);
        nextHint = findViewById(R.id.next_hint);
        if (danmakuView != null) {
            danmakuView.applySettings(DmSettings.on(), DmSettings.sizeSp(),
                    DmSettings.alpha(), DmSettings.max());
        }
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

        mode = getIntent().getStringExtra(EXTRA_MODE);
        bvid = getIntent().getStringExtra(EXTRA_BVID);
        roomId = getIntent().getLongExtra(EXTRA_ROOM, 0);
        seasonId = getIntent().getLongExtra(EXTRA_SEASON, 0);
        epId = getIntent().getLongExtra(EXTRA_EP, 0);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        upMid = getIntent().getLongExtra(EXTRA_MID, 0);
        cid = getIntent().getLongExtra(EXTRA_CID, 0);
        long resumeMs = getIntent().getLongExtra(EXTRA_RESUME_MS, 0);
        // 上次从历史续播进来后 2 秒内返回退出了：这次忽略云端旧进度，从头播
        String resetKey = historyResetKey();
        boolean forceRestart = !TextUtils.isEmpty(resetKey)
                && "1".equals(Sp.get(resetKey, ""));
        if (forceRestart) {
            Sp.put(resetKey, "");
            resumeMs = 0;
        }
        if (resumeMs > 0) {
            pendingSeekMs = resumeMs;   // STATE_READY 起播后跳到上次观看位置
            historyResumePending = true;
        }

        // 解码方式：主页「设置」或播放菜单里改过就记住；没改过按构建默认
        // （默认 AVC，-Pcodec=hevc 出默认 HEVC 版，与 BuildConfig.PREFER_HEVC 一致）
        String savedCodec = Sp.get(PREF_CODEC, "");
        if ("7".equals(savedCodec)) codecPref = 7;
        else if ("12".equals(savedCodec)) codecPref = 12;
        else codecPref = com.dsfish.bilitv.BuildConfig.PREFER_HEVC ? 12 : 7;

        if (!TextUtils.isEmpty(title)) {
            setTitle(title);
        }

        // B 站 CDN 校验 Referer / UA
        headers.put("Referer", "https://www.bilibili.com");
        headers.put("User-Agent", Http.UA_PC);

        initPlayer();
        initTouch();
        logAudioCapabilities();
        applyAspect();
        load();
        // 弹幕与底部进度条跟随屏幕垂直同步逐帧刷新
        startDmLoop();
    }

    /** 盒子解码器清单固定，直接写日志；不要运行时调 MediaCodecUtil */
    private void logAudioCapabilities() {
        android.util.Log.i("BiliTV", "audio decoders: ac3/eac3/dtshd=有 flac=无（固定配置）");
    }

    // ================= 弹幕与底部进度条 =================

    private boolean dmLoopRunning = false;

    /** 每帧回调：弹幕位置 + 底部进度条 */
    private final android.view.Choreographer.FrameCallback dmFrame =
            new android.view.Choreographer.FrameCallback() {
                @Override
                public void doFrame(long frameTimeNanos) {
                    tick(frameTimeNanos);
                    if (dmLoopRunning) {
                        android.view.Choreographer.getInstance().postFrameCallback(this);
                    }
                }
            };

    // ================= 观看历史（B 站「历史记录」） =================

    /** 每 15 秒把当前进度写进历史记录 */
    private final Runnable historyTick = new Runnable() {
        @Override
        public void run() {
            reportProgress();
            if (historyOn) historyHandler.postDelayed(this, 15_000);
        }
    };

    /** 起播 / 继续播放时启动心跳；直播不报 */
    private void startHistoryReport() {
        if (MODE_LIVE.equals(mode) || !Sp.isLogin()) return;
        historyOn = true;
        historyHandler.removeCallbacks(historyTick);
        // 先看 15 秒再报，点进去立刻退出不会留下记录
        historyHandler.postDelayed(historyTick, 15_000);
    }

    private void stopHistoryReport() {
        historyOn = false;
        historyHandler.removeCallbacks(historyTick);
    }

    private String historyResetKey() {
        if (!TextUtils.isEmpty(bvid)) {
            return "hist_reset_" + bvid + (cid > 0 ? "_" + cid : "");
        }
        if (epId > 0) return "hist_reset_ep_" + epId;
        return "";
    }

    /** 把指定秒数上报一次（后台线程，失败静默，不影响播放） */
    private void reportProgressSec(long sec) {
        if (MODE_LIVE.equals(mode) || !Sp.isLogin()) return;
        final long aid = historyAid;
        final long c = cid;
        final long ep = epId;
        if (aid <= 0 && ep <= 0) return;
        final long safeSec = Math.max(0, sec);
        // 走后台专用线程：上报失败要重试好几秒，不能占着列表/取流的线程
        Async.fire(new Async.Task<Void>() {
            @Override
            public Void run() throws Exception {
                BiliApi.reportHistory(aid, c, ep, safeSec);
                return null;
            }
        });
    }

    /** 把当前进度上报一次 */
    private void reportProgress() {
        if (player == null || !prepared) return;
        long posMs = player.getCurrentPosition();
        if (posMs <= 0) return;
        reportProgressSec(posMs / 1000);
    }

    private void startDmLoop() {
        if (dmLoopRunning) return;
        dmLoopRunning = true;
        android.view.Choreographer.getInstance().postFrameCallback(dmFrame);
    }

    private void stopDmLoop() {
        dmLoopRunning = false;
        android.view.Choreographer.getInstance().removeFrameCallback(dmFrame);
    }

    private void tick(long frameTimeNanos) {
        if (player == null) return;
        final long actualPos;
        if (MODE_LIVE.equals(mode)) {
            actualPos = android.os.SystemClock.elapsedRealtime() - liveClockStart;
        } else {
            actualPos = player.getCurrentPosition();
        }
        long displayPos = actualPos;
        if (keySeekActive) {
            updateKeySeekPreview(false);
            displayPos = keySeekPreviewPos;
        }
        if (danmakuView != null) danmakuView.update(actualPos);
        updateBottomProgress(displayPos);
        updateTimeText(displayPos);
        updateClock();
        updatePauseMark();
        // 控制条关了之后自带的缓冲圈也没了，这里自己补一个。
        // 只在 visibility 真变时写（每帧 setVisibility 会在布局属性每帧变化的盒子上
        // 触发无谓的 requestLayout / 属性动画同步）
        if (loading != null && prepared) {
            boolean buffering = player.getPlaybackState() == Player.STATE_BUFFERING;
            int want = buffering ? View.VISIBLE : View.GONE;
            if (loading.getVisibility() != want) loading.setVisibility(want);
        }
    }

    /** 暂停时显示小电视水印 + 完整标题，播放中隐藏 */
    private void updatePauseMark() {
        if (pauseMark == null) return;
        // 缓冲中优先显示「加载」那只小电视：两个图标都画在画面正中，同时出来会叠成一坨
        boolean buffering = player != null && player.getPlaybackState() == Player.STATE_BUFFERING;
        boolean paused = prepared && player != null && !player.getPlayWhenReady() && !buffering;
        int want = paused ? View.VISIBLE : View.GONE;
        if (pauseMark.getVisibility() != want) pauseMark.setVisibility(want);

        // 暂停时左上角显示完整标题（自动换行，最多 4 行）
        if (titleText != null) {
            if (paused) {
                // 每帧都会调用，只有标题/集数变了才重建字符串
                String key = (title == null ? "" : title) + "#" + curPage + "#"
                        + pages.size() + "#" + pagesIsSeason;
                if (!key.equals(titleKey)) {
                    titleKey = key;
                    String t = currentFullTitle();
                    titleText.setText(TextUtils.isEmpty(t) ? "" : t);
                }
            }
            if (titleText.getVisibility() != want) titleText.setVisibility(want);
        }
        // 标题占了左上角，把顶部的提示（已暂停 / 清晰度 等）压到标题下方
        alignHudUnderTitle(paused);
    }

    /** 暂停时标题在左上角，顶部提示条自动挪到标题下面，避免叠在一起 */
    private void alignHudUnderTitle(boolean paused) {
        if (hudText == null) return;
        android.view.ViewGroup.LayoutParams lp = hudText.getLayoutParams();
        if (!(lp instanceof android.widget.FrameLayout.LayoutParams)) return;
        android.widget.FrameLayout.LayoutParams flp = (android.widget.FrameLayout.LayoutParams) lp;
        int want = dp(32);
        if (paused && titleText != null && titleText.getVisibility() == View.VISIBLE
                && titleText.getHeight() > 0) {
            want = Math.max(dp(32), titleText.getTop() + titleText.getHeight() + dp(10));
        }
        if (flp.topMargin != want) {
            flp.topMargin = want;
            hudText.setLayoutParams(flp);
        }
    }

    /** 当前播放内容的完整标题：合集时带上「第 N 集 分集名」 */
    private String currentFullTitle() {
        StringBuilder sb = new StringBuilder();
        if (!TextUtils.isEmpty(title)) sb.append(title);
        if (pages.size() > 1 && curPage >= 1 && curPage <= pages.size()) {
            BiliApi.Pg g = pages.get(curPage - 1);
            String ep = pagesIsSeason
                    ? ("第" + g.page + "集")
                    : ("P" + g.page);
            if (!TextUtils.isEmpty(g.part) && !sb.toString().contains(g.part)) {
                sb.append(sb.length() > 0 ? "\n" : "").append(ep).append(" ").append(g.part);
            }
        }
        return sb.toString();
    }

    /** 底部细进度条：直播不显示 */
    private void updateBottomProgress(long pos) {
        if (bottomBar == null) return;
        // 手指/鼠标正在拖这条进度条：位置由 updateTouchSeek 给，别被播放进度每帧拽回去
        if (touchSeeking) return;
        if (MODE_LIVE.equals(mode)) {
            if (bottomBar.getVisibility() != View.GONE) bottomBar.setVisibility(View.GONE);
            return;
        }
        // 播完了直接走满：接口给的时长和实际时长有几百毫秒差，按比例算会停在 99%
        if (player != null && player.getPlaybackState() == Player.STATE_ENDED) {
            if (bottomBar.getVisibility() != View.VISIBLE) bottomBar.setVisibility(View.VISIBLE);
            bottomBar.setRatio(1f);
            return;
        }
        long dur = totalDurationMs > 0 ? totalDurationMs : player.getDuration();
        if (dur <= 0) {
            if (bottomBar.getVisibility() != View.GONE) bottomBar.setVisibility(View.GONE);
            return;
        }
        if (bottomBar.getVisibility() != View.VISIBLE) bottomBar.setVisibility(View.VISIBLE);
        bottomBar.setRatio(dur <= 0 ? 0f : (float) pos / (float) dur);
    }

    /** 秒 → mm:ss（超过 1 小时按总分钟数算，用户要的是「分:秒」） */
    private static String fmtMinSec(long sec) {
        if (sec < 0) sec = 0;
        return String.format(java.util.Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    /**
     * 进度条左上方的小字：已播放 / 总时长，格式 mm:ss。
     * 只在「暂停、拖动进度后 3 秒内、播完」时显示，正常播放时隐藏（用户要求）。
     * 秒数没变化时不刷新文字。
     */
    private void updateTimeText(long pos) {
        if (timeText == null) return;
        if (MODE_LIVE.equals(mode)) {
            if (timeText.getVisibility() != View.GONE) timeText.setVisibility(View.GONE);
            return;
        }
        long dur = totalDurationMs > 0 ? totalDurationMs
                : (player == null ? 0 : player.getDuration());
        if (dur <= 0 || !prepared || player == null) {
            if (timeText.getVisibility() != View.GONE) timeText.setVisibility(View.GONE);
            return;
        }
        // 遥控器长按快进中：显示预览目标位置，而不是当前实际播放位置
        if (keySeekActive) {
            long s = keySeekPreviewPos / 1000;
            if (s != timeShownSec) {
                timeShownSec = s;
                timeText.setText(fmtMinSec(s) + " / " + fmtMinSec(dur / 1000));
            }
            if (timeText.getVisibility() != View.VISIBLE) timeText.setVisibility(View.VISIBLE);
            return;
        }
        // 触摸拖动进度条中：显示的是手指指向的位置，不是当前播放位置
        if (touchSeeking) {
            long s = touchSeekMs / 1000;
            if (s != timeShownSec) {
                timeShownSec = s;
                timeText.setText(fmtMinSec(s) + " / " + fmtMinSec(dur / 1000));
            }
            if (timeText.getVisibility() != View.VISIBLE) timeText.setVisibility(View.VISIBLE);
            return;
        }

        boolean ended = player.getPlaybackState() == Player.STATE_ENDED;
        boolean paused = !player.getPlayWhenReady();
        boolean recentSeek = android.os.SystemClock.elapsedRealtime() < timeShowUntil;
        if (!ended && !paused && !recentSeek) {
            if (timeText.getVisibility() != View.GONE) timeText.setVisibility(View.GONE);
            return;
        }

        // 播完按满时长显示，跟进度条走满保持一致
        if (ended) pos = dur;
        long posSec = Math.max(0, pos) / 1000;
        long durSec = dur / 1000;
        if (posSec != timeShownSec) {
            timeShownSec = posSec;
            timeText.setText(fmtMinSec(posSec) + " / " + fmtMinSec(durSec));
        }
        if (timeText.getVisibility() != View.VISIBLE) timeText.setVisibility(View.VISIBLE);
    }

    /** 上次算过「是否整点」的秒，避免每帧都读 Calendar */
    private long clockCalcSec = -1;
    private boolean clockTopOfHour = false;

    /** 画面右上角系统时间：暂停时一直显示，整点（00 分 00~10 秒）也显示 10 秒 */
    private void updateClock() {
        if (clockText == null) return;
        long now = System.currentTimeMillis();
        long sec = now / 1000;
        if (sec != clockCalcSec) {
            clockCalcSec = sec;
            java.util.Calendar c = java.util.Calendar.getInstance();
            clockTopOfHour = c.get(java.util.Calendar.MINUTE) == 0
                    && c.get(java.util.Calendar.SECOND) < 10;
        }
        boolean paused = prepared && player != null && !player.getPlayWhenReady();
        if (!paused && !clockTopOfHour) {
            if (clockText.getVisibility() != View.GONE) clockText.setVisibility(View.GONE);
            clockShownMin = -1;
            return;
        }
        // 只显示到分，分钟没变就不刷新文字
        long minute = now / 60_000;
        if (minute != clockShownMin) {
            clockShownMin = minute;
            clockText.setText(clockFmt.format(new java.util.Date(now)));
        }
        if (clockText.getVisibility() != View.VISIBLE) clockText.setVisibility(View.VISIBLE);
    }

    /** 视频 / 番剧弹幕：按 cid 拉弹幕列表 */
    private void loadDanmaku(final long oid) {
        if (danmakuView == null || oid <= 0 || MODE_LIVE.equals(mode)) return;
        if (oid == dmOid && dmLoaded) return;      // 同一集只是换清晰度，不用重拉
        dmOid = oid;
        dmLoaded = false;
        danmakuView.clear();
        Async.go(new Async.Task<List<Danmaku.Item>>() {
            @Override
            public List<Danmaku.Item> run() throws Exception {
                return Danmaku.list(oid);
            }
        }, new Async.Callback<List<Danmaku.Item>>() {
            @Override
            public void onSuccess(List<Danmaku.Item> items) {
                if (destroyed || oid != dmOid || danmakuView == null) return;
                dmLoaded = true;
                danmakuView.setData(items);
                android.util.Log.i("BiliTV", "danmaku oid=" + oid + " total=" + items.size()
                        + " " + DmSettings.summary());
            }

            @Override
            public void onError(Exception e) {
                android.util.Log.w("BiliTV", "danmaku load failed oid=" + oid + " " + e);
            }
        });
    }

    /** 直播实时弹幕：WebSocket 长连接，收到就上屏 */
    private void startLiveDanmaku() {
        if (danmakuView == null || !MODE_LIVE.equals(mode) || roomId <= 0) return;
        if (!foreground || destroyed || isFinishing()) return;
        if (liveDanmaku != null) return;            // 换清晰度不用重连
        danmakuView.clear();
        liveClockStart = android.os.SystemClock.elapsedRealtime();
        liveDanmaku = new LiveDanmaku();
        liveDanmaku.start(roomId, new LiveDanmaku.Listener() {
            @Override
            public void onDanmaku(final String text, final int mode, final int color) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (danmakuView == null) return;
                        Danmaku.Item it = new Danmaku.Item();
                        it.timeMs = android.os.SystemClock.elapsedRealtime() - liveClockStart;
                        it.mode = mode;
                        it.color = color;
                        it.text = text;
                        danmakuView.addItem(it);
                    }
                });
            }

            @Override
            public void onState(String state) {
                android.util.Log.i("BiliTV", "live danmaku " + state);
            }
        });
    }

    private void stopLiveDanmaku() {
        if (liveDanmaku != null) {
            liveDanmaku.stop();
            liveDanmaku = null;
        }
    }

    // ================= 播放列表 / 接下来播放 =================

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 是否处于「暂停」状态（播完不算，播完有自己的面板） */
    private boolean isPausedNow() {
        return prepared && player != null && !player.getPlayWhenReady()
                && player.getPlaybackState() != Player.STATE_ENDED;
    }

    /** 右侧面板：播放列表（按 P）+ 相关视频。单 P 视频没有分 P 时整个面板就是相关视频 */
    private void showNextPanel(String titleText) {
        if (nextPanel == null) return;
        if (!MODE_VIDEO.equals(mode)) {
            if ("播放列表".equals(titleText)) showHud("只有普通视频有播放列表");
            return;
        }
        if (pages.size() > 1) {
            String unit = pagesIsSeason ? " 集（当前 第" + curPage + "集）" : " P（当前 P" + curPage + "）";
            titleText = (titleText == null ? "播放列表" : titleText)
                    + " · 共 " + pages.size() + unit;
        } else {
            // 单 P / 非分P 视频：面板显示相关视频
            titleText = "接下来播放".equals(titleText) ? "接下来播放 · 相关视频" : "相关视频";
        }
        nextTitle.setText(titleText);
        if (nextPageView != null) {
            nextPageView.setVisibility(pages.size() > 1 ? View.VISIBLE : View.GONE);
        }
        if (nextHint != null) {
            nextHint.setText(pages.size() > 1
                    ? "上下键选集/相关视频 · 左右键翻页 · 菜单键关闭"
                    : "上下键选择 · 确定播放 · 菜单键关闭");
        }
        // 打开时定位到当前集所在页
        listPage = pages.size() > 1 ? (curPage - 1) / PAGE_SIZE : 0;
        loadRelatedIfNeeded();
        fillNextRows();
        // 播放页 / 直播页不加任何过渡动画：面板直接显示（保持原效果）
        nextPanel.setVisibility(View.VISIBLE);
        // 焦点默认落在当前 P 上（单 P 视频落在相关视频第一条），方便就近选下一集
        View focus = null;
        for (int i = 0; i < nextItems.getChildCount(); i++) {
            View v = nextItems.getChildAt(i);
            if (v.getTag() != null && Boolean.TRUE.equals(v.getTag())) {
                focus = v;
                break;
            }
        }
        if (focus == null) focus = firstFocusableInNextItems();
        if (focus != null) focus.requestFocus();
    }

    private void hideNextPanel() {
        if (nextPanel == null) return;
        stopAutoNext();
        nextPanel.setVisibility(View.GONE);
        if (playerView != null) playerView.requestFocus();
    }

    /** 还有没有下一 P（单 P / 最后一个 P 都没有下一条） */
    private boolean hasNextItem() {
        return pages.size() > 1 && curPage < pages.size();
    }

    /** 播完自动切下一条：按用户设置的秒数倒计时（0 秒立即切换，关闭则只停在面板） */
    private void startAutoNext() {
        stopAutoNext();
        int delay = PlaySettings.autoNextSec();
        if (delay < 0) return;
        if (delay == 0) {
            // 用 post 而不是在 ExoPlayer 状态回调里直接 load，避开 stop() 的重入
            handler.post(autoNextNow);
            return;
        }
        autoNextLeft = delay;
        updateAutoNextTitle();
        handler.postDelayed(autoNextTick, 1000);
    }

    private void stopAutoNext() {
        autoNextLeft = 0;
        handler.removeCallbacks(autoNextTick);
        handler.removeCallbacks(autoNextNow);
    }

    private final Runnable autoNextNow = new Runnable() {
        @Override
        public void run() {
            if (destroyed || isFinishing()) return;
            // v3.2.1：0 秒档不再要求面板可见 —— 播完直接切下一条，不闪面板
            playNextInList();
        }
    };

    private void updateAutoNextTitle() {
        if (nextTitle == null || autoNextLeft <= 0) return;
        String next = nextItemTitle();
        nextTitle.setText("接下来播放：" + next + "（" + autoNextLeft + " 秒后自动切换）");
    }

    private final Runnable autoNextTick = new Runnable() {
        @Override
        public void run() {
            if (nextPanel == null || nextPanel.getVisibility() != View.VISIBLE || autoNextLeft <= 0) {
                return;
            }
            autoNextLeft--;
            if (autoNextLeft <= 0) {
                autoNextLeft = 0;
                playNextInList();
                return;
            }
            updateAutoNextTitle();
            handler.postDelayed(this, 1000);
        }
    };

    /** 下一条的标题：只认下一个 P */
    private String nextItemTitle() {
        if (pages.size() > 1 && curPage < pages.size()) {
            BiliApi.Pg g = pages.get(curPage);       // 列表下标 = page - 1
            if (pagesIsSeason) {
                return "第" + g.page + "集" + (TextUtils.isEmpty(g.part) ? "" : " " + g.part);
            }
            return TextUtils.isEmpty(g.part) ? ("P" + g.page) : ("P" + g.page + " " + g.part);
        }
        return "暂无下一条";
    }

    /** 播完（或用户没操作）时切下一条：只按 P 顺序走 */
    private void playNextInList() {
        if (pages.size() > 1 && curPage < pages.size()) {
            playPage(curPage + 1);
            return;
        }
        stopAutoNext();
        if (nextTitle != null) nextTitle.setText("没有下一条了");
    }

    private void fillNextRows() {
        nextItems.removeAllViews();
        // 多 P：先列分 P，下面再挂「相关视频」；单 P：直接列相关视频
        if (pages.size() > 1) {
            fillPageRows();
            appendRelatedSection();
            return;
        }
        if (nextPageView != null) nextPageView.setVisibility(View.GONE);
        appendRelatedSection();
    }

    private View firstFocusableInNextItems() {
        if (nextItems == null) return null;
        for (int i = 0; i < nextItems.getChildCount(); i++) {
            View v = nextItems.getChildAt(i);
            if (v.isFocusable()) return v;
        }
        return null;
    }

    /** 拉当前视频的相关推荐（每个 bvid 只拉一次；失败可手动重试） */
    private void loadRelatedIfNeeded() {
        if (!MODE_VIDEO.equals(mode) || TextUtils.isEmpty(bvid)) return;
        if (bvid.equals(relatedBvid)) return;
        relatedBvid = bvid;
        relatedItems.clear();
        relatedError = false;
        relatedLoading = true;
        final int seq = ++relatedSeq;
        final String want = bvid;
        Async.go(new Async.Task<List<CardItem>>() {
            @Override
            public List<CardItem> run() throws Exception {
                return BiliApi.related(want);
            }
        }, new Async.Callback<List<CardItem>>() {
            @Override
            public void onSuccess(List<CardItem> list) {
                if (destroyed || isFinishing()) return;
                if (seq != relatedSeq || !want.equals(relatedBvid)) return;
                relatedLoading = false;
                relatedItems.clear();
                if (list != null) relatedItems.addAll(list);
                if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE) {
                    appendRelatedSection();
                    focusRelatedIfNeeded();
                }
            }

            @Override
            public void onError(Exception e) {
                if (destroyed || isFinishing()) return;
                if (seq != relatedSeq || !want.equals(relatedBvid)) return;
                relatedLoading = false;
                relatedError = true;
                if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE) {
                    appendRelatedSection();
                    focusRelatedIfNeeded();
                }
            }
        });
    }

    /** 结果晚到时面板已开着但还没有可聚焦行（单 P 加载中）：把焦点交给第一条相关视频 */
    private void focusRelatedIfNeeded() {
        if (nextPanel == null || nextPanel.getVisibility() != View.VISIBLE) return;
        if (nextItems.hasFocus()) return;
        final View f = firstFocusableInNextItems();
        if (f != null) f.post(new Runnable() {
            @Override
            public void run() {
                if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE
                        && !nextItems.hasFocus()) {
                    f.requestFocus();
                }
            }
        });
    }

    /** 只重建「相关视频」那一块（tag = RELATED_TAG），分 P 行与焦点不动 */
    private void appendRelatedSection() {
        if (nextItems == null) return;
        for (int i = nextItems.getChildCount() - 1; i >= 0; i--) {
            View v = nextItems.getChildAt(i);
            if (RELATED_TAG.equals(v.getTag())) nextItems.removeViewAt(i);
        }
        boolean pagesAbove = pages.size() > 1;
        if (relatedLoading && relatedItems.isEmpty()) {
            nextItems.addView(relatedNote(pagesAbove ? "相关视频 · 加载中…" : "正在加载相关视频…"));
            return;
        }
        if (relatedError && relatedItems.isEmpty()) {
            TextView retry = relatedNote("相关视频加载失败 · 按确定重试");
            retry.setFocusable(true);
            retry.setFocusableInTouchMode(true);
            retry.setBackgroundResource(R.drawable.bg_playlist_row);
            retry.setPadding(dp(14), dp(11), dp(14), dp(11));
            retry.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    relatedBvid = "";
                    relatedError = false;
                    relatedItems.clear();
                    loadRelatedIfNeeded();
                    appendRelatedSection();
                }
            });
            nextItems.addView(retry);
            return;
        }
        if (relatedItems.isEmpty()) {
            nextItems.addView(relatedNote(bvid != null && bvid.equals(relatedBvid)
                    ? "没有相关视频" : "相关视频未加载"));
            return;
        }
        if (pagesAbove) nextItems.addView(relatedNote("相关视频"));
        for (int i = 0; i < relatedItems.size(); i++) {
            final CardItem c = relatedItems.get(i);
            if (c == null || TextUtils.isEmpty(c.bvid)) continue;
            TextView row = new TextView(this);
            row.setTag(RELATED_TAG);
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
            sb.append(TextUtils.isEmpty(c.title) ? c.bvid : c.title);
            StringBuilder meta = new StringBuilder();
            if (!TextUtils.isEmpty(c.author)) meta.append(c.author);
            if (!TextUtils.isEmpty(c.badge)) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(c.badge);
            }
            if (meta.length() > 0) {
                int st = sb.length();
                sb.append("\n").append(meta);
                sb.setSpan(new android.text.style.ForegroundColorSpan(0xFFAAAAAA),
                        st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.AbsoluteSizeSpan(dp(12)),
                        st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            row.setText(sb);
            row.setTextSize(15);
            row.setTextColor(0xFFFFFFFF);
            row.setMaxLines(3);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setPadding(dp(14), dp(11), dp(14), dp(11));
            row.setBackgroundResource(R.drawable.bg_playlist_row);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setId(View.generateViewId());
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    playVideo(c.bvid, c.title);
                    if (c.mid > 0) upMid = c.mid;       // 换视频后 UP 主也跟着换
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(2);
            nextItems.addView(row, lp);
        }
    }

    /** 相关视频区的说明 / 加载中 / 失败提示行（不可聚焦，除重试时由调用方打开） */
    private TextView relatedNote(String text) {
        TextView tv = new TextView(this);
        tv.setTag(RELATED_TAG);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTextColor(0xFFFF9EC4);
        tv.setPadding(dp(12), dp(12), dp(12), dp(6));
        tv.setFocusable(false);
        return tv;
    }

    /** 分P 列表：只渲染当前页（PAGE_SIZE 条），左右键整页翻 */
    private void fillPageRows() {
        final int total = pages.size();
        final int from = listPage * PAGE_SIZE;
        final int to = Math.min(total, from + PAGE_SIZE);
        if (nextPageView != null) {
            nextPageView.setVisibility(View.VISIBLE);
            int pageCount = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
            nextPageView.setText("第 " + (listPage + 1) + " / " + pageCount + " 页"
                    + " · " + (from + 1) + "-" + to + " / " + total + " 集"
                    + " · 左右键翻页");
        }
        View curRow = null;
        for (int i = from; i < to; i++) {
            final BiliApi.Pg g = pages.get(i);
            final boolean cur = g.page == curPage;
            String name;
            if (pagesIsSeason) {
                name = "第" + g.page + "集" + (TextUtils.isEmpty(g.part) ? "" : " " + g.part);
            } else {
                name = TextUtils.isEmpty(g.part) ? ("P" + g.page) : ("P" + g.page + " " + g.part);
            }
            String sub = g.durationMs > 0 ? BiliApi.formatDuration(g.durationMs / 1000) : "";
            TextView row = new TextView(this);
            row.setTag(cur ? Boolean.TRUE : null);
            row.setSelected(cur);
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
            sb.append(cur ? "▶ " : "   ").append(name);
            if (!sub.isEmpty()) {
                int st = sb.length();
                sb.append("   ").append(sub);
                sb.setSpan(new android.text.style.ForegroundColorSpan(0xFFAAAAAA),
                        st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.AbsoluteSizeSpan(dp(12)),
                        st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            row.setText(sb);
            row.setTextSize(16);
            row.setTextColor(cur ? 0xFFFFFFFF : 0xFFE8E8E8);
            row.setMaxLines(1);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setPadding(dp(14), dp(11), dp(14), dp(11));
            row.setBackgroundResource(R.drawable.bg_playlist_row);
            row.setFocusable(true);
            // v2.7：手指 / 鼠标点在某一集上，焦点也落到那一集，遥控器接着上下走
            row.setFocusableInTouchMode(true);
            row.setId(View.generateViewId());
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!cur) playPage(g.page);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(2);
            nextItems.addView(row, lp);
            if (cur) curRow = row;
        }
        // 上下焦点不越出本页顶部；末格 ↓ 留给焦点系统（下面还接着「相关视频」）
        int n = nextItems.getChildCount();
        for (int i = 0; i < n; i++) {
            View v = nextItems.getChildAt(i);
            if (i == 0) v.setNextFocusUpId(v.getId());
        }
        if (nextScroll != null) nextScroll.scrollTo(0, 0);
        final View focus = curRow != null ? curRow : (n > 0 ? nextItems.getChildAt(0) : null);
        if (focus != null) focus.post(new Runnable() {
            @Override public void run() { focus.requestFocus(); }
        });
    }

    /** 播放列表左右翻页 */
    private void turnListPage(boolean next) {
        if (pages.size() <= PAGE_SIZE) return;
        int pageCount = (pages.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int target = listPage + (next ? 1 : -1);
        if (target < 0 || target >= pageCount) return;
        listPage = target;
        fillNextRows();
        if (nextItems.getChildCount() > 0) nextItems.getChildAt(0).requestFocus();
    }

    /** 切到同一个视频的某个分 P */
    private void playPage(int page) {
        if (pages.isEmpty()) return;
        BiliApi.Pg target = null;
        for (BiliApi.Pg g : pages) {
            if (g.page == page) {
                target = g;
                break;
            }
        }
        if (target == null) return;
        if (!TextUtils.isEmpty(target.bvid) && !target.bvid.equals(bvid)) {
            // 合集：换一集就是换一个视频（列表会跟着重新拉）
            hideNextPanel();
            playVideo(target.bvid, target.part);
            return;
        }
        curPage = page;
        hideNextPanel();
        stopHistoryReport();
        applyAspect();
        stopForReload();                // 旧流立刻停掉：别让用户对着「还在播的旧画面」按空键
        historyAid = 0;
        videoSourceW = 0;
        videoSourceH = 0;
        cid = target.cid;
        totalDurationMs = target.durationMs;
        timeShownSec = -1;
        noDolby = false;
        decoderFallback = 0;            // 新的一条流重新给 HEVC 一次机会
        pendingSeekMs = -1;             // 换 P / 换视频从头播，别把上一条的进度带过来
        historyResumePending = false;
        historyResumeApplied = false;
        historyResumeAppliedAt = 0;
        resetHistoryOnExit = false;
        prepared = false;
        currentVideoQn = DEFAULT_VIDEO_QN;
        videoQns.clear();
        qnIndex = 0;
        dmOid = 0;
        dmLoaded = false;
        if (danmakuView != null) danmakuView.clear();
        if (infoText != null) infoText.setVisibility(View.GONE);
        showHud("P" + page + (TextUtils.isEmpty(target.part) ? "" : " " + target.part));
        load();
    }

    /** 在当前界面里换一个视频继续播（相关推荐点选） */
    private void playVideo(String newBvid, String newTitle) {
        if (TextUtils.isEmpty(newBvid)) return;
        hideNextPanel();
        stopHistoryReport();
        applyAspect();                  // 换视频先恢复默认画面框，竖屏回调会再按实际比例收窄
        stopForReload();
        historyAid = 0;
        videoSourceW = 0;
        videoSourceH = 0;
        bvid = newBvid;
        title = newTitle;
        if (!TextUtils.isEmpty(title)) setTitle(title);
        cid = 0;
        totalDurationMs = 0;
        timeShownSec = -1;
        noDolby = false;
        decoderFallback = 0;            // 新的一条流重新给 HEVC 一次机会
        pendingSeekMs = -1;             // 换 P / 换视频从头播，别把上一条的进度带过来
        historyResumePending = false;
        historyResumeApplied = false;
        historyResumeAppliedAt = 0;
        resetHistoryOnExit = false;
        prepared = false;
        currentVideoQn = DEFAULT_VIDEO_QN;
        videoQns.clear();
        qnIndex = 0;
        dmOid = 0;
        dmLoaded = false;
        pages.clear();
        pagesBvid = "";
        pagesIsSeason = false;
        curPage = 1;
        // 换了视频：相关视频缓存的 bvid 对不上，清掉重拉；UP 主 mid 也清掉按新 bvid 再查
        relatedBvid = "";
        relatedItems.clear();
        relatedSeq++;
        relatedLoading = false;
        relatedError = false;
        upMid = 0;
        stopAutoNext();
        if (danmakuView != null) danmakuView.clear();
        if (infoText != null) infoText.setVisibility(View.GONE);
        load();
    }

    /**
     * 竖屏视频按投稿原始宽高比显示，忽略播放流里的 SAR。
     * ExoPlayer 2.18 的 PlayerView 不公开改 AspectRatioFrameLayout 的接口，
     * 反射拿到内部 contentFrame 后 setAspectRatio；在视频尺寸回调和 READY 时各调一次。
     */
    private void forceSourceAspect() {
        if (playerView == null || videoSourceW <= 0 || videoSourceH <= 0) return;
        // 只要明显竖屏（高 > 宽 * 1.2），横屏视频不干预
        if (videoSourceH < videoSourceW * 6 / 5) return;
        try {
            playerView.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
            java.lang.reflect.Field f = PlayerView.class.getDeclaredField("contentFrame");
            f.setAccessible(true);
            AspectRatioFrameLayout frame = (AspectRatioFrameLayout) f.get(playerView);
            if (frame != null) {
                frame.setAspectRatio((float) videoSourceW / (float) videoSourceH);
            }
        } catch (Exception e) {
            android.util.Log.w("BiliTV", "force source aspect failed: " + e.getMessage());
        }
    }

    /**
     * 画面比例 / 显示方式。0 自适应 / 1 拉伸铺满 / 2 裁剪铺满 / 3 固定 4:3。
     * FIT 完整显示留黑边，FILL 拉伸，ZOOM 等比裁剪铺满。
     */
    private void applyAspect() {
        if (playerView == null) return;
        int idx = AspectSettings.index();
        if (idx == 3) {
            // 4:3 要按屏幕高度算：16:9 屏上是 1440x1080 居中，左右留黑边。
            // 按宽度算会得到 1920x1440（比屏幕还高），反而看不出黑边。
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            int w = Math.round(sh * 4f / 3f);
            int h = sh;
            if (w > sw) { w = sw; h = Math.round(sw * 3f / 4f); }
            playerView.setLayoutParams(new FrameLayout.LayoutParams(
                    w, h, android.view.Gravity.CENTER));
            playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        } else {
            playerView.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            int mode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
            if (idx == 1) mode = AspectRatioFrameLayout.RESIZE_MODE_FILL;
            else if (idx == 2) mode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
            playerView.setResizeMode(mode);
        }
    }

    private void initPlayer() {
        // 编码由 codecPref 决定（12 = HEVC 优先、7 = AVC 优先），实际用哪路看接口给了什么轨道；
        // AV1 一律跳过（S905L 没有 AV1 硬解，软解也解不动 1080P）
        DefaultTrackSelector selector = new DefaultTrackSelector(this);
        selector.setParameters(selector.getParameters().buildUpon()
                .setForceHighestSupportedBitrate(false)
                .build());

        player = new ExoPlayer.Builder(this)
                .setTrackSelector(selector)
                .setLoadControl(MODE_LIVE.equals(mode)
                        // 直播是无限流：缓冲给小一点，起播快、不吃盒子那点内存，
                        // 大缓冲只会把画面越拖越落后于实时
                        ? new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(6_000, 30_000, 1_200, 2_500)
                        .build()
                        : new DefaultLoadControl.Builder()
                        // 1080P60 按 5~6 Mbps 算，120 秒最多要在内存里囤 80~90MB，
                        // 加上弹幕贴图（16MB）和 Glide，2GB 盒子很容易被 OOM / 内存清理杀掉。
                        // 20/50 秒对点播完全够用，起播还更快
                        .setBufferDurationsMs(20_000, 50_000, 2_500, 5_000)
                        .build())
                .build();

        playerView.setPlayer(player);
        // 不要自带的大控制条（三角播放/快进图案），底部只用一条细进度条
        playerView.setUseController(false);
        playerView.setControllerShowTimeoutMs(4000);
        playerView.requestFocus();

        // 只记录加载失败（逐分片日志太吵，已移除）
        player.addAnalyticsListener(new com.google.android.exoplayer2.analytics.AnalyticsListener() {
            @Override
            public void onLoadError(com.google.android.exoplayer2.analytics.AnalyticsListener.EventTime eventTime,
                                    com.google.android.exoplayer2.source.LoadEventInfo loadEventInfo,
                                    com.google.android.exoplayer2.source.MediaLoadData mediaLoadData,
                                    java.io.IOException error, boolean wasCanceled) {
                android.util.Log.e("BiliTV", "loadError " + loadEventInfo.uri + " -> " + error);
            }
        });

        player.addListener(new Player.Listener() {
            @Override
            public void onVideoSizeChanged(com.google.android.exoplayer2.video.VideoSize vs) {
                // 竖屏视频的 B 站播放流带 SAR，ExoPlayer 算出的显示尺寸接近 1:1
                // （实测 1080x1560 的投稿被它当成 1080x1088），画面被横向拉胖。
                // 默认档位下改用「投稿接口给的原始宽高」强制画面框比例。
                if (AspectSettings.index() == 0) forceSourceAspect();
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                // 播放中保持屏幕常亮：盒子长时间播视频会进屏保/休眠，现象和「黑屏崩了」很像。
                // 暂停/退后台就允许息屏，别把屏幕永久点亮
                if (playerView != null) playerView.setKeepScreenOn(playWhenReady);
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) {
                    loading.setVisibility(View.GONE);
                    prepared = true;
                    startHistoryReport();       // 开始给 B 站报观看进度（直播内部跳过）
                    if (AspectSettings.index() == 0) forceSourceAspect();
                    // 换清晰度/换编码/切后台回来：新流起播后回到原来的进度，别让用户从头再看
                    if (pendingSeekMs >= 0 && player != null) {
                        long p = pendingSeekMs;
                        pendingSeekMs = -1;
                        // 已播到片尾（重播 / 断流续播回点在尾部）时别 seek 过尾，否则会卡在 ENDED 附近
                        long dur = player.getDuration();
                        if (dur > 0 && p > dur - 1500) p = Math.max(0, dur - 1500);
                        player.seekTo(p);
                        if (historyResumePending) {
                            historyResumePending = false;
                            historyResumeApplied = true;
                            historyResumeAppliedAt = android.os.SystemClock.elapsedRealtime();
                        }
                        android.util.Log.i("BiliTV", "seek back to " + p + " after reload");
                    }
                    // 连播 10 秒 = 这条流用当前解码方式站得住，把「异常退出」标记撤掉。
                    // 真的崩了（native SIGSEGV 抓不到）标记会留着，下次启动自动退回 AVC
                    handler.removeCallbacks(clearPlayingMark);
                    handler.postDelayed(clearPlayingMark, 10_000);
                } else if (state == Player.STATE_BUFFERING) {
                    loading.setVisibility(View.VISIBLE);
                } else if (state == Player.STATE_ENDED) {
                    if (MODE_LIVE.equals(mode)) {
                        // FLV 是单条长连接，CDN 掐断时 ExoPlayer 会当成「播完」，按断流重连
                        retryLive("直播流结束");
                    } else {
                        // 播完了：先把进度报满，再把「接下来播放」推上来
                        reportProgress();
                        stopHistoryReport();
                        if (MODE_VIDEO.equals(mode)) {
                            int autoSec = PlaySettings.autoNextSec();
                            if (hasNextItem() && autoSec == 0) {
                                // v3.2.1：0 秒档 = 播完立刻切下一条，不铺面板（以前会闪一帧面板）
                                // 用 post 而不是在 ExoPlayer 状态回调里直接 load，避开 stop() 的重入
                                handler.post(autoNextNow);
                            } else {
                                showNextPanel("接下来播放");
                                if (hasNextItem() && autoSec > 0) {
                                    startAutoNext();   // 按设置延迟自动切下一条（关闭则只停在面板）
                                }
                            }
                        }
                    }
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                android.util.Log.e("BiliTV", "player error " + error.getErrorCodeName()
                        + " / " + error.getMessage(), error);
                // 直播节点抖动（SSLException / unexpected end of stream）：换源重连
                if (MODE_LIVE.equals(mode)) {
                    // 直播也是 HEVC 硬解：解码类错误先降到 AVC 再重连，
                    // 否则会拿同一个编码一路重试到上限才放弃
                    if (currentCodec == 12 && isVideoCodecError(error)) {
                        // 直播的「异常退出」标记只在整页销毁时清；这里只是本次会话临时降级，
                        // 不清标记的话下次启动会被 checkLastPlayCrash 当成崩溃，把用户偏好
                        // 永久改成 AVC 并误报（2.5.1 及以前的问题）。清掉，偏好不落盘。
                        // 注意别改本地的 codecPref——load() 把它当「用户偏好」传给 liveUrl；
                        // 会话内的降级由 reloadCodecOverride 在取流那一步替掉。
                        reloadCodecOverride = 7;
                        Sp.putSync("playing", "");
                        android.util.Log.w("BiliTV", "live HEVC decode error, retry as AVC");
                    }
                    retryLive("直播源中断");
                    return;
                }
                // 杜比 / Hi-Res 音轨在这台机器上起不来时，自动退回 AAC 重试一次
                if (!noDolby && ("DOLBY".equals(currentAudioCodec)
                        || "FLAC".equals(currentAudioCodec))) {
                    noDolby = true;
                    android.util.Log.w("BiliTV", currentAudioCodec + " audio failed, retry with AAC");
                    Toast.makeText(PlayerActivity.this,
                            ("FLAC".equals(currentAudioCodec) ? "Hi-Res 音轨" : "杜比音轨")
                                    + "不可用，已切换到 AAC", Toast.LENGTH_LONG).show();
                    load(false);
                    return;
                }
                // 解码器起不来：这台盒子的 HEVC 硬解对部分 1080P 档位会初始化失败，
                // 先换 AVC，再不行就降一档清晰度，都不写进用户设置。
                if (isVideoCodecError(error)) {
                    // 只有「这一路流真的是 HEVC」才值得退 AVC：
                    // codecPref 是偏好，接口没给 HEVC 轨道时实际播的是 AVC，按偏好判断会白降一次
                    if (decoderFallback == 0 && currentCodec == 12) {
                        decoderFallback = 1;
                        codecPref = 7;
                        android.util.Log.w("BiliTV", "video codec error ("
                                + error.getErrorCodeName() + ") on HEVC, retry with AVC");
                        Toast.makeText(PlayerActivity.this,
                                "HEVC 解码失败，已自动改用 AVC", Toast.LENGTH_LONG).show();
                        load(false);
                        return;
                    }
                    if (decoderFallback < 2 && lowerOneQn()) {
                        decoderFallback = 2;
                        android.util.Log.w("BiliTV", "decoder init failed, lower qn to index " + qnIndex);
                        Toast.makeText(PlayerActivity.this,
                                "解码失败，已降低一档清晰度重试", Toast.LENGTH_LONG).show();
                        load(false);
                        return;
                    }
                    decoderFallback = 2;
                }
                // CDN 断流 / 分片读不出来（不是解码器的问题）：先换备用地址重播，
                // 别像以前那样直接甩一句「播放失败」把用户扔在那里
                if (isIoError(error) && retryVod("播放中断")) return;
                loading.setVisibility(View.GONE);
                Toast.makeText(PlayerActivity.this,
                        "播放失败：" + error.getErrorCodeName(), Toast.LENGTH_LONG).show();
                showInfo("播放失败，按菜单键换清晰度重试");
            }
        });

        handler.postDelayed(diag, 3000);
    }

    /** 是否是「解码器起不来」这类错误 */
    private boolean isDecoderInitError(PlaybackException e) {
        if (e == null) return false;
        if (e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || e.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED) {
            return true;
        }
        Throwable t = e.getCause();
        int guard = 0;
        while (t != null && guard++ < 8) {
            if (t.getClass().getName().contains("DecoderInitializationException")) return true;
            t = t.getCause();
        }
        return false;
    }

    /**
     * 「这一路视频解不出来」的判定，比 isDecoderInitError 宽一档。
     * HEVC 在这台机器上不只会在初始化时失败，跑到一半报 DECODING_FAILED /
     * FORMAT_EXCEEDS_CAPABILITIES 也常见，这些同样该退回 AVC，而不是只弹个 toast。
     */
    private boolean isVideoCodecError(PlaybackException e) {
        if (e == null) return false;
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
                return true;
            default:
                return isDecoderInitError(e);
        }
    }

    /** 清晰度降一档（accept_quality 是从高到低，index 越大越低） */
    private boolean lowerOneQn() {
        if (MODE_LIVE.equals(mode)) return false;
        if (videoQns == null || videoQns.isEmpty()) return false;
        if (qnIndex >= videoQns.size() - 1) return false;
        qnIndex++;
        return true;
    }

    /**
     * 起播前必须先停掉上一条流。
     * 否则换 P / 换清晰度时旧画面继续走，而 prepared=false 又把确定/左右键全吞掉，
     * 取流那 5~15 秒里用户只会觉得「按什么都没反应」。
     */
    private void stopForReload() {
        cancelKeySeek();
        if (player != null) {
            player.setPlayWhenReady(false);
            player.stop();
        }
        prepared = false;
    }

    /** 连播 10 秒后撤掉「异常退出」标记；真崩了标记会留到下次启动 */
    private final Runnable clearPlayingMark = new Runnable() {
        @Override
        public void run() {
            Sp.putSync("playing", "");
            // 播稳 10 秒才算「这个地址是好的」：换源计数归零，
            // 否则一小时里偶发断三次就会撞到上限不再重试
            vodRetry = 0;
            vodCandIdx = 0;
            // 直播同理：起播成功不等于稳了，稳住 10 秒才把重连轮数和已试列表清空
            liveRetry = 0;
            liveTried.clear();
        }
    };

    /** 起播卡住时每 3 秒打印一次状态，正常播放时不输出 */
    private final Runnable diag = new Runnable() {        @Override
        public void run() {
            if (player != null && player.getPlaybackState() != Player.STATE_READY) {
                android.util.Log.i("BiliTV", "diag state=" + player.getPlaybackState()
                        + " pos=" + player.getCurrentPosition()
                        + " bufPos=" + player.getBufferedPosition()
                        + " bufDur=" + player.getTotalBufferedDuration());
            }
            handler.postDelayed(this, 3000);
        }
    };

    /** 取流结果 */
    private static class Res {
        String url;
        /** 接口给的视频标题（Intent 里没带标题时用它补上，暂停时显示完整标题） */
        String title;
        /** 视频轨 / 音频轨直链（fMP4），优先用它们合并播放 */
        String vUrl;
        String aUrl;
        /** 视频轨 / 音频轨候选地址，加载失败时回退 */
        List<String> vUrls = new ArrayList<>();
        List<String> aUrls = new ArrayList<>();
        /** MP4 兜底的全部候选地址（断流时按它换源） */
        List<String> mp4Urls = new ArrayList<>();
        int qn;
        boolean preview;
        /** 实际选中的视频编码：7 = AVC，12 = HEVC（AVC 缺失时回退） */
        int codec = 7;
        /** 实际选中的音频轨：AAC / DOLBY */
        String audioCodec = "AAC";
        /** 直播流是否为 HLS（false = FLV） */
        boolean hls = true;
        /** 直播候选地址（接口给的多个 host，最快那个排最前） */
        List<String> liveUrls = new ArrayList<>();
        /** 弹幕 oid（cid），0 = 没有弹幕 */
        long oid;
        /** 分P 列表（只在换视频的那一次加载里带回来） */
        List<BiliApi.Pg> pages;
        /** 视频时长（毫秒），分轨播放时 ExoPlayer 拿不到，进度条用它 */
        long durationMs;
        /** 可选档位（首次请求就带回来，避免二次请求） */
        List<Integer> accept = new ArrayList<>();
        /** 视频 aid（历史上报用；番剧为 0） */
        long aid;
        /** 投稿原始宽高（竖屏视频要按这个比例显示，不能用流里的 SAR） */
        int width;
        int height;
    }

    /**
     * 直播断流（或 FLV 被掐断当成播完）时的重连：
     * 先把同一路流的其他 host 试完，都用过了才重新向接口取一次地址（可能换到别的 CDN 节点）。
     * 连续失败超过 LIVE_RETRY_MAX 次就停，免得节点全挂时无限重试。
     */
    private void retryLive(String why) {
        if (liveRetry >= LIVE_RETRY_MAX) {
            loading.setVisibility(View.GONE);
            showHud(why + "，已重连 " + LIVE_RETRY_MAX + " 次仍未成功");
            return;
        }
        // 先把刚失败的这一路记下来：换源时跳过已经试过的 host，
        // 否则每次 load() 都会把强制源排到候选表第 0 位、下标归零，永远只在头两个源之间来回
        if (liveCands != null && liveCandIdx >= 0 && liveCandIdx < liveCands.size()) {
            liveTried.add(liveCands.get(liveCandIdx));
        }
        int next = -1;
        if (liveCands != null) {
            for (int i = liveCandIdx + 1; i < liveCands.size(); i++) {
                if (!liveTried.contains(liveCands.get(i))) {
                    next = i;
                    break;
                }
            }
        }
        if (next >= 0) {
            liveCandIdx = next;
            liveForceUrl = liveCands.get(next);
            String host = android.net.Uri.parse(liveForceUrl).getHost();
            android.util.Log.w("BiliTV", "live switch host " + (liveCandIdx + 1) + "/"
                    + liveCands.size() + " -> " + host);
            showHud(why + "，换源重试（" + (liveCandIdx + 1) + "/" + liveCands.size() + "）");
        } else {
            liveRetry++;
            liveTried.clear();
            liveCands = new ArrayList<>();
            liveCandIdx = 0;
            liveForceUrl = null;
            android.util.Log.w("BiliTV", "live reload stream, retry=" + liveRetry);
            showHud(why + "，重新拉流（" + liveRetry + "/" + LIVE_RETRY_MAX + "）");
        }
        load(false);
    }

    /** 候选列表里取第 idx 个（列表为空返回 null；下标越界就绕回开头） */
    private static String nextCand(List<String> list, int idx) {
        if (list == null || list.isEmpty()) return null;
        return list.get(((idx % list.size()) + list.size()) % list.size());
    }

    /**
     * 点播播放中断（CDN 断流 / 分片读不出来）的换源重试。
     *
     * 以前这种情况只弹一句「播放失败」，备用地址就在手里却没用。现在按 lastRes 里
     * 已经拿到的候选地址换下一个重播，进度跳回断点；次数用完才认输。
     * 返回 true 表示已经接管（调用方不要再去弹失败提示）。
     */
    private boolean retryVod(String why) {
        if (!foreground || player == null || lastRes == null) return false;
        if (vodRetry >= VOD_RETRY_MAX) return false;
        Res r = lastRes;
        long pos = player.getCurrentPosition();
        if (pos > 2_000) pendingSeekMs = pos;

        int n = Math.max(Math.max(r.vUrls.size(), r.aUrls.size()), r.mp4Urls.size());
        vodRetry++;
        if (n <= 1) {
            // 接口只给了一个地址：只能整条链路重取一次（可能换到别的 CDN 节点）
            android.util.Log.w("BiliTV", "vod " + why + " (single cand) reload #" + vodRetry
                    + " pos=" + pos);
            showHud(why + "，重新取流（" + vodRetry + "/" + VOD_RETRY_MAX + "）");
            stopForReload();
            // 保留换源计数：以前 load() 一进来就把 vodRetry 清零，界面永远停在（1/4）无限重取
            load(false);
            lastRes = r;    // load() 会清空它，这里放回去：下一轮出错还能接着重试同一个视频
            return true;
        }

        vodCandIdx = (vodCandIdx + 1) % n;
        String v = nextCand(r.vUrls, vodCandIdx);
        String a = nextCand(r.aUrls, vodCandIdx);
        String mp4 = nextCand(r.mp4Urls, vodCandIdx);
        android.util.Log.w("BiliTV", "vod " + why + " -> cand #" + vodCandIdx + "/" + n
                + " host=" + android.net.Uri.parse(v != null ? v : (mp4 == null ? "" : mp4)).getHost()
                + " pos=" + pos);
        showHud(why + "，换源重试（" + vodRetry + "/" + VOD_RETRY_MAX + "）");
        stopForReload();
        // 清晰度列表要传副本：applyQnList 会先 clear 传入的那个 list
        play(mp4 == null ? r.url : mp4, v, a, r.vUrls, r.aUrls, false,
                currentVideoQn, r.preview, new ArrayList<>(videoQns), currentCodec,
                currentAudioCodec, false);
        return true;
    }

    /** 是否是「网络 / 分片读不动」这类错误（换源能救，不是解码器的问题） */
    private boolean isIoError(PlaybackException e) {
        if (e == null) return false;
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_IO_UNSPECIFIED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
            case PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE:
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
            case PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND:
            case PlaybackException.ERROR_CODE_IO_NO_PERMISSION:
            case PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED:
            case PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE:
                return true;
            default:
                return false;
        }
    }

    private void load() {
        load(true);
    }

    /**
     * @param resetVodRetry true = 用户主动换档/换P/回前台/新视频，换源计数重新开始；
     *                      false = 断流/解码失败后的自动重试，保留 vodRetry 直到播稳 10 秒
     */
    private void load(boolean resetVodRetry) {
        final int seq = ++loadSeq;      // 连点清晰度时，只有最后一次请求的结果算数
        prepared = false;
        if (resetVodRetry) {
            vodRetry = 0;
            vodCandIdx = 0;
        }
        lastRes = null;
        // 每次发请求都挂上「回前台要重新加载」：请求期间被压到后台时，结果会被 play() 丢掉，
        // 靠这个标记回来再取一次（以前只有 onStop 那一刻恰好 prepared=false 才挂）
        needReloadOnResume = true;
        loading.setVisibility(View.VISIBLE);
        showInfo("");

        final boolean isLive = MODE_LIVE.equals(mode);
        final int qn;
        if (isLive) {
            qn = LIVE_QNS[qnIndex];
        } else if (videoQns.isEmpty()) {
            // 首次：请求 1080P60，接口自动降级到可用最高档
            qn = DEFAULT_VIDEO_QN;
        } else {
            qn = videoQns.get(qnIndex);
        }
        // 会话内的临时降级（直播 HEVC 解码失败 → 本次会话改拿 AVC）优先于用户偏好
        final int wantCodec = reloadCodecOverride != 0 ? reloadCodecOverride : codecPref;
        // 后台线程只读快照，避免和主线程上的 retryLive 并发改 liveTried
        final java.util.Set<String> liveTriedSnapshot = new java.util.HashSet<>(liveTried);
        // 杜比音效关闭时，首次取流就直接让接口返回 AAC，避免先拿杜比轨再丢弃重取一遍
        final boolean wantDolby = Sp.getBool("dolby_on", false) && !noDolby;

        Async.go(new Async.Task<Res>() {
            @Override
            public Res run() throws Exception {
                Res r = new Res();
                if (isLive) {
                    BiliApi.LiveUrl lu = BiliApi.liveUrl(roomId, qn, wantCodec);
                    r.hls = lu.hls;
                    r.codec = "hevc".equalsIgnoreCase(lu.codec) ? 12 : 7;
                    r.qn = qn;
                    // 同一路流接口通常给 2~4 个 host，先并发探测挑响应最快的，
                    // 其余按顺序留着，播放中断时自动换下一个（见 onPlayerError）
                    List<String> cands = new ArrayList<>(lu.candidates);
                    if (cands.isEmpty() && !TextUtils.isEmpty(lu.url)) cands.add(lu.url);
                    String picked;
                    if (!TextUtils.isEmpty(liveForceUrl) && cands.remove(liveForceUrl)) {
                        picked = liveForceUrl;          // 上一次失败后指定的下一个源
                    } else {
                        // 强制源不在新列表里：优先挑这一轮还没试过的 host
                        List<String> fresh = new ArrayList<>();
                        for (String u : cands) {
                            if (!liveTriedSnapshot.contains(u)) fresh.add(u);
                        }
                        picked = BiliApi.pickUrlFast(fresh.isEmpty() ? new ArrayList<>(cands) : fresh);
                    }
                    if (!TextUtils.isEmpty(picked)) {
                        cands.remove(picked);
                        cands.add(0, picked);
                    }
                    r.liveUrls = cands;
                    r.url = cands.isEmpty() ? lu.url : cands.get(0);
                    android.util.Log.i("BiliTV", "live hosts=" + cands.size()
                            + " pick=" + android.net.Uri.parse(r.url).getHost());
                    return r;
                }
                if (MODE_PGC.equals(mode)) {
                    if (epId <= 0) throw new Exception("缺少剧集信息");
                    BiliApi.PgcUrl p = BiliApi.pgcUrl(epId, qn, wantDolby, wantCodec);
                    // 优先 DASH（1080P 高码率只有 DASH 通道有），MP4 仅兜底
                    r.vUrl = p.videoUrl;
                    r.aUrl = p.audioUrl;
                    r.vUrls = p.videoUrls;
                    r.aUrls = p.audioUrls;
                    r.mp4Urls = p.urls;             // MP4 兜底的全部候选（断流换源用）
                    r.url = TextUtils.isEmpty(p.videoUrl) ? BiliApi.pickUrl(p.urls) : "";
                    r.qn = p.videoId > 0 ? p.videoId : p.quality;
                    r.preview = p.preview;
                    r.codec = p.videoCodec > 0 ? p.videoCodec : 7;
                    r.audioCodec = p.audioCodec;
                    r.accept = p.accept;
                    r.oid = p.cid > 0 ? p.cid : BiliApi.pgcCid(epId);
                    r.durationMs = p.durationMs > 0 ? p.durationMs : BiliApi.pgcEpDuration(epId);
                    return r;
                }
                BiliApi.VideoInfo vi = BiliApi.videoInfo(bvid);
                // 播放分P 时 cid 已经指定，别再退回第一 P
                long c = cid > 0 ? cid : vi.cid;
                BiliApi.VideoUrl v = BiliApi.videoUrl(bvid, c, qn, wantDolby, wantCodec);
                r.pages = vi.pages;
                r.title = vi.title;
                r.aid = vi.aid;
                r.width = vi.width;
                r.height = vi.height;
                r.vUrl = v.videoUrl;
                r.aUrl = v.audioUrl;
                r.vUrls = v.videoUrls;
                r.aUrls = v.audioUrls;
                r.mp4Urls = v.urls;             // MP4 兜底的全部候选（断流换源用）
                r.url = TextUtils.isEmpty(v.videoUrl) ? BiliApi.pickUrl(v.urls) : "";
                r.qn = v.videoId > 0 ? v.videoId : v.quality;
                r.codec = v.videoCodec > 0 ? v.videoCodec : 7;
                r.audioCodec = v.audioCodec;
                r.accept = v.accept;
                r.oid = c;
                // 单 P / 分 P：view 接口顶层的 duration 是**整个稿件所有分 P 的总和**
                // （例：5 个 80 多分钟的 P → duration=26503 秒 = 441 分钟），
                // 拿它当当前这一 P 的总时长会让进度条和「已播 / 总时长」全错。
                // 优先用当前 cid 对应那一 P 的时长；匹配不到才退回顶层 duration。
                long pageDurMs = 0;
                if (vi.pages != null) {
                    for (BiliApi.Pg g : vi.pages) {
                        if (g != null && g.cid == c && g.durationMs > 0) {
                            pageDurMs = g.durationMs;
                            break;
                        }
                    }
                }
                r.durationMs = pageDurMs > 0 ? pageDurMs
                        : (vi.durationMs > 0 ? vi.durationMs : BiliApi.videoDuration(bvid));
                return r;
            }
        }, new Async.Callback<Res>() {
            @Override
            public void onSuccess(Res result) {
                if (destroyed || isFinishing()) return;
                if (seq != loadSeq) {           // 已经有更新的请求了，这次结果作废
                    android.util.Log.i("BiliTV", "drop stale load #" + seq + " (now #" + loadSeq + ")");
                    return;
                }
                if (TextUtils.isEmpty(result.url) && TextUtils.isEmpty(result.vUrl)) {
                    loading.setVisibility(View.GONE);
                    showInfo("未获取到播放地址");
                    return;
                }
                totalDurationMs = result.durationMs;
                historyAid = result.aid;
                videoSourceW = result.width;
                videoSourceH = result.height;
                // 换了一个视频才刷新分P 列表（同一视频切 P 不重拉）
                if (result.pages != null && !result.pages.isEmpty()
                        && bvid != null && !bvid.equals(pagesBvid)) {
                    pagesBvid = bvid;
                    pages.clear();
                    pages.addAll(result.pages);
                    pagesIsSeason = !pages.isEmpty()
                            && !TextUtils.isEmpty(pages.get(0).bvid);
                    curPage = 1;
                    for (BiliApi.Pg g : pages) {
                        // 合集按 bvid 认当前是哪一集，分P 按 cid
                        if (pagesIsSeason ? bvid.equals(g.bvid) : g.cid == result.oid) {
                            curPage = g.page;
                            break;
                        }
                    }
                }
                if (TextUtils.isEmpty(title) && !TextUtils.isEmpty(result.title)) {
                    title = result.title;           // 没带标题时补上，暂停能看到完整标题
                }
                cid = result.oid;                   // 历史上报要 cid（视频=弹幕 oid）
                if (isLive) {
                    liveCands = result.liveUrls == null ? new ArrayList<String>() : result.liveUrls;
                    liveCandIdx = 0;
                    // 注意：不在这里清 reloadCodecOverride。直播 HEVC 解码失败降 AVC 后要一直
                    // 保持到页面销毁（或用户主动改设置，见 applySettings），否则重连一次又拿 HEVC
                }
                if (!isLive) {
                    // 杜比兜底（v3.2.0 起取流阶段就按 dolby_on 选轨了，正常路径不会走到这里）：
                    // 万一拿到 DOLBY 轨但开关是关的，置 noDolby 后重取一次 AAC。
                    // v3.2.1：条件补 !noDolby —— 以前缺这一条，若重取后服务端仍回 DOLBY 会无限重取
                    if (!noDolby && "DOLBY".equals(result.audioCodec)
                            && !Sp.getBool("dolby_on", false)) {
                        noDolby = true;
                        result.audioCodec = "AAC";
                        result.aUrl = "";
                        load(false);
                        return;
                    }
                }
                if (!isLive) lastRes = result;      // 断流换源要按这份结果重播
                play(result.url, result.vUrl, result.aUrl, result.vUrls, result.aUrls,
                        isLive, result.qn, result.preview, result.accept, result.codec,
                        result.audioCodec, result.hls);
                // 后台期间才回来的结果会被 play() 跳过（needReloadOnResume 这时才置位），
                // 这时别先开弹幕线程，回前台 load() 时 onSuccess 会再开一次
                if (!foreground) return;
                if (isLive) {
                    startLiveDanmaku();
                } else {
                    loadDanmaku(result.oid);
                }
            }

            @Override
            public void onError(Exception e) {
                if (destroyed || isFinishing()) return;
                if (seq != loadSeq) return;     // 旧请求的失败不要清掉新请求的转圈
                loading.setVisibility(View.GONE);
                showInfo(e.getMessage() == null ? "加载失败" : e.getMessage());
            }
        });
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return def;
        }
    }

    private void play(String url, String vUrl, String aUrl,
                      List<String> vUrls, List<String> aUrls,
                      boolean isLive, int actualQn, boolean preview,
                      List<Integer> accept, int codec, String audioCodec, boolean hls) {
        // 用户在取流过程中退出播放页时，onDestroy 已经把 player 释放并置空，
        // 这里不能再用（否则 null.setMediaSource 直接崩）
        if (destroyed || player == null) return;
        if (!foreground) {
            // 页面已经退到后台（被空间/详情页压住，或按了 Home）：这时候起播会和前台页面
            // 抢同一路 HEVC 硬解，回来还会黑屏。等 onResume 重新加载
            needReloadOnResume = true;
            android.util.Log.i("BiliTV", "play skipped: activity not foreground");
            return;
        }
        currentCodec = codec;
        // 起播前落盘「正在播什么、用的什么编码」：native 解码器崩溃抓不到，
        // 但下次启动看到这个标记还在，就知道上一轮是异常退出，自动退回 AVC
        Sp.putSync("playing", (bvid == null ? "" : bvid) + "|" + cid + "|" + codec + "|"
                + System.currentTimeMillis());
        HttpDataSource.Factory dsFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(Http.UA_PC)
                .setDefaultRequestProperties(headers)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000)
                .setAllowCrossProtocolRedirects(true);

        // 视频/番剧的候选地址已在 BiliApi 里按「设置 → CDN 线路」换过源，这里只记一条日志
        if (!isLive) {
            android.util.Log.i("BiliTV", "cdn=" + com.dsfish.bilitv.util.CdnSettings.host()
                    + " cands=" + (vUrls == null ? 0 : vUrls.size())
                    + " mainHost=" + android.net.Uri.parse(vUrl == null ? "" : vUrl).getHost());
        }

        MediaSource source;
        if (isLive && hls) {
            // HLS 直播
            source = new HlsMediaSource.Factory(dsFactory)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(url)));
        } else if (isLive) {
            // FLV 直播
            source = new ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(url)));
        } else if (!TextUtils.isEmpty(vUrl) && !TextUtils.isEmpty(aUrl)) {
            // 番剧/影视高码率：视频轨 + 音频轨都是 fMP4 单文件，
            // 直接当渐进式流读（文件开头就是 ftyp+moov），再合并音视频。
            // 不用 DashMediaSource —— 实测它不会去加载 initialization 段，导致有数据解不出样本。
            // 探测选中的地址真正拉流时可能被掐断，逐个回退到备用 CDN
            DataSource.Factory vFactory = (vUrls != null && vUrls.size() > 1)
                    ? new FallbackDataSourceFactory(vUrls, dsFactory, "video") : dsFactory;
            DataSource.Factory aFactory = (aUrls != null && aUrls.size() > 1)
                    ? new FallbackDataSourceFactory(aUrls, dsFactory, "audio") : dsFactory;
            MediaSource video = new ProgressiveMediaSource.Factory(vFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(vUrl)));
            MediaSource audio = new ProgressiveMediaSource.Factory(aFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(aUrl)));
            source = new MergingMediaSource(video, audio);
        } else {
            // MP4 直链
            source = new ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(url)));
        }

        if (destroyed || player == null) return;    // 构建 source 期间可能被销毁
        player.setMediaSource(source);
        player.prepare();
        player.setPlayWhenReady(true);

        if (isLive) {
            currentAudioCodec = audioCodec == null ? "AAC" : audioCodec;
            showHud("直播 · " + LIVE_QN_NAMES[qnIndex]
                    + " · " + (codec == 12 ? "HEVC/H.265" : "AVC/H.264")
                    + (hls ? " · HLS" : " · FLV"));
            android.util.Log.i("BiliTV", "live qn=" + actualQn
                    + " codec=" + (codec == 12 ? "HEVC" : "AVC") + " hls=" + hls);
        } else {
            currentVideoQn = actualQn;
            String name = BiliApi.qnName(actualQn);
            // 档位降级不再提示（用户嫌啰嗦）：只保留「仅试看片段」这一条必须让人知道的
            String note = preview ? "（需要大会员，当前仅试看片段）" : "";
            String prefix = MODE_PGC.equals(mode) ? "番剧 · " : "视频 · ";
            String via = !TextUtils.isEmpty(vUrl) ? " · 分轨" : " · MP4";
            String codecName = codec == 12 ? "HEVC/H.265" : "AVC/H.264";
            currentAudioCodec = audioCodec == null ? "AAC" : audioCodec;
            String audioName;
            if ("DOLBY".equals(currentAudioCodec)) audioName = "杜比 E-AC-3";
            else if ("FLAC".equals(currentAudioCodec)) audioName = "Hi-Res 无损";
            else audioName = "AAC";
            showHud(prefix + name + " · " + codecName + " · " + audioName + via + note);
            android.util.Log.i("BiliTV", "actual qn=" + actualQn + " name=" + name
                    + " preview=" + preview
                    + " codec=" + codecName + " audio=" + currentAudioCodec
                    + " merge=" + (!TextUtils.isEmpty(vUrl) && !TextUtils.isEmpty(aUrl))
                    + " accept=" + accept);
            applyQnList(accept);
        }
    }

    /** 用接口返回的可选档位填充清晰度列表（不再二次请求） */
    private void applyQnList(List<Integer> accept) {
        videoQns.clear();
        if (accept != null) {
            // 只保留 ≤1080P60 的档位，降序
            for (Integer q : accept) {
                if (q != null && q <= DEFAULT_VIDEO_QN && !videoQns.contains(q)) {
                    videoQns.add(q);
                }
            }
            java.util.Collections.sort(videoQns, java.util.Collections.reverseOrder());
        }
        if (videoQns.isEmpty()) {
            videoQns.add(DEFAULT_VIDEO_QN);
            videoQns.add(80);
            videoQns.add(64);
            videoQns.add(32);
            videoQns.add(16);
        }
        // 定位到当前实际档位
        qnIndex = Math.max(0, videoQns.indexOf(currentVideoQn));
    }

    private void showInfo(String s) {
        infoText.setText(s);
        infoText.setVisibility(TextUtils.isEmpty(s) ? View.GONE : View.VISIBLE);
    }

    private void showHud(String s) {
        hudText.setText(s);
        hudText.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideHud);
        handler.postDelayed(hideHud, 4000);
    }

    private final Runnable hideHud = new Runnable() {
        @Override
        public void run() {
            hudText.setVisibility(View.GONE);
        }
    };

    // ================= v2.7 触摸 / 鼠标 =================
    //
    // 和遥控器完全并行：这里只「外加」手势，原有按键路径一行没动。
    //   · 底部进度条：条还是那条 1.8dp 的细线（ThinProgressBar 没改），
    //     只是把屏幕最下面 56dp 当成热区，按下即跳、按住左右拖动跟手，松手生效
    //   · 单击画面 = 暂停 / 继续（等同确定键）
    //   · 双击画面左 / 右半边 = 快退 / 快进 15 秒（等同左右键）
    //   · 长按画面 = 播放列表（等同下键）
    //   · 鼠标右键 = 播放设置面板（等同菜单键）；滚轮 = 快进 / 快退 15 秒

    private void initTouch() {
        touchHandler = new Handler(Looper.getMainLooper());
    }

    /** 手指/鼠标按下：抬起来还是按着不动，决定是单击、双击还是长按 */
    private boolean handleTapGesture(MotionEvent ev) {
        final int action = ev.getActionMasked();
        long now = android.os.SystemClock.elapsedRealtime();
        float slop = dp(24);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                touchDownX = ev.getX();
                touchDownY = ev.getY();
                touchDownAt = now;
                // 上一次抬手还不到 300ms：这一次就算双击的一半，先把「单击暂停」撤掉
                if (lastTapUpAt > 0 && now - lastTapUpAt <= DOUBLE_TAP_MS
                        && Math.abs(ev.getX() - lastTapX) <= dp(96)) {
                    cancelSingleTap();
                    doubleTapPending = true;
                }
                scheduleLongPress();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(ev.getX() - touchDownX) > slop
                        || Math.abs(ev.getY() - touchDownY) > slop) {
                    cancelLongPress();
                }
                return true;
            case MotionEvent.ACTION_UP:
                cancelLongPress();
                float dx2 = ev.getX() - touchDownX;
                float dy2 = ev.getY() - touchDownY;
                boolean tap = dx2 * dx2 + dy2 * dy2 <= slop * slop
                        && now - touchDownAt <= 600;
                if (tap) {
                    if (doubleTapPending) {
                        doubleTapPending = false;
                        lastTapUpAt = 0;
                        int w = playerView == null ? 0 : playerView.getWidth();
                        seekByTouch(ev.getX() < w / 2f ? -TOUCH_SEEK_STEP : TOUCH_SEEK_STEP);
                    } else {
                        lastTapX = ev.getX();
                        lastTapUpAt = now;
                        scheduleSingleTap();
                    }
                } else {
                    doubleTapPending = false;
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelLongPress();
                cancelSingleTap();
                doubleTapPending = false;
                return true;
            default:
                return true;
        }
    }

    private void scheduleSingleTap() {
        cancelSingleTap();
        tapRunnable = new Runnable() {
            @Override
            public void run() {
                tapRunnable = null;
                togglePlayByTouch();
            }
        };
        touchHandler.postDelayed(tapRunnable, SINGLE_TAP_MS);
    }

    private void cancelSingleTap() {
        if (tapRunnable != null) {
            touchHandler.removeCallbacks(tapRunnable);
            tapRunnable = null;
        }
    }

    private void scheduleLongPress() {
        cancelLongPress();
        longPressRunnable = new Runnable() {
            @Override
            public void run() {
                longPressRunnable = null;
                doubleTapPending = false;
                lastTapUpAt = 0;
                openPlaylistByTouch();
            }
        };
        touchHandler.postDelayed(longPressRunnable, LONG_PRESS_MS);
    }

    private void cancelLongPress() {
        if (longPressRunnable != null) {
            touchHandler.removeCallbacks(longPressRunnable);
            longPressRunnable = null;
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();

        // 播放列表面板开着：落在面板上的交给行自己点，点画面空白处 = 关面板
        if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE) {
            if (ev.getX() >= nextPanel.getLeft()) return super.dispatchTouchEvent(ev);
            if (action == MotionEvent.ACTION_DOWN) hideNextPanel();
            return true;
        }

        // 鼠标右键 = 菜单键（播放设置面板）
        if (action == MotionEvent.ACTION_DOWN
                && (ev.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
            showSettingsDialog();
            return true;
        }

        // 底部进度条热区：按下就开始拖，松手才 seek（拖动过程只改画面上的进度条）
        if (action == MotionEvent.ACTION_DOWN && inSeekZone(ev.getY()) && canTouchSeek()) {
            touchSeeking = true;
            updateTouchSeek(ev.getX());
            return true;
        }
        if (touchSeeking) {
            if (action == MotionEvent.ACTION_MOVE) {
                updateTouchSeek(ev.getX());
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                endTouchSeek(action == MotionEvent.ACTION_UP);
            }
            return true;
        }

        // 其余手势：单击暂停 / 双击左右两侧 ±15 秒 / 长按播放列表
        return handleTapGesture(ev);
    }

    /** 鼠标滚轮：一格 15 秒，方向与遥控器左右键一致（往上滚 = 快进） */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_SCROLL) {
            float v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v != 0f) {
                seekByTouch(v > 0 ? TOUCH_SEEK_STEP : -TOUCH_SEEK_STEP);
                return true;
            }
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    private int contentHeight() {
        if (playerView != null && playerView.getHeight() > 0) return playerView.getHeight();
        return getResources().getDisplayMetrics().heightPixels;
    }

    private boolean inSeekZone(float y) {
        return y >= contentHeight() - dp(SEEK_TOUCH_DP);
    }

    /** 直播没有可拖的进度；没起播 / 时长还没拿到时也不接 */
    private boolean canTouchSeek() {
        if (MODE_LIVE.equals(mode)) return false;
        if (!prepared || player == null) return false;
        return touchDurationMs() > 0;
    }

    private long touchDurationMs() {
        long dur = totalDurationMs > 0 ? totalDurationMs : (player == null ? 0 : player.getDuration());
        return dur > 0 ? dur : 0;
    }

    /** 拖动中：进度条跟手 + 左下角小字实时显示目标时间（不新加任何控件） */
    private void updateTouchSeek(float x) {
        int w = playerView == null ? 0 : playerView.getWidth();
        long dur = touchDurationMs();
        if (w <= 0 || dur <= 0) return;
        float ratio = x / (float) w;
        if (ratio < 0f) ratio = 0f;
        if (ratio > 1f) ratio = 1f;
        touchSeekMs = (long) (ratio * dur);
        if (bottomBar != null) {
            if (bottomBar.getVisibility() != View.VISIBLE) bottomBar.setVisibility(View.VISIBLE);
            bottomBar.setRatio(ratio);
        }
        if (timeText != null) {
            long posSec = touchSeekMs / 1000;
            long durSec = dur / 1000;
            if (posSec != timeShownSec) {
                timeShownSec = posSec;
                timeText.setText(fmtMinSec(posSec) + " / " + fmtMinSec(durSec));
            }
            timeText.setVisibility(View.VISIBLE);
        }
    }

    private void endTouchSeek(boolean commit) {
        touchSeeking = false;
        if (!commit || player == null) return;
        player.seekTo(touchSeekMs);
        // 松手后 3 秒内继续显示「已播放 / 总时长」，和遥控器拖动后的表现一致
        timeShowUntil = android.os.SystemClock.elapsedRealtime() + 3_000;
        showHud("跳转到 " + fmtMinSec(touchSeekMs / 1000));
    }

    /** 单击：暂停 / 继续，和确定键同一套副作用（暂停上报历史、继续重启心跳） */
    private void togglePlayByTouch() {
        if (!prepared || player == null) return;
        if (player.getPlayWhenReady()) {
            player.setPlayWhenReady(false);
            reportProgress();
            stopHistoryReport();
            if (hudText != null) hudText.setVisibility(View.GONE);
        } else {
            player.setPlayWhenReady(true);
            timeShowUntil = 0;
            startHistoryReport();
            showHud("播放中");
        }
    }

    private void seekByTouch(long deltaMs) {
        if (!prepared || player == null || MODE_LIVE.equals(mode)) return;
        long pos = player.getCurrentPosition() + deltaMs;
        long dur = player.getDuration();
        if (pos < 0) pos = 0;
        if (dur > 0 && pos > dur) pos = dur;
        player.seekTo(pos);
        timeShowUntil = android.os.SystemClock.elapsedRealtime() + 3_000;
        showHud(deltaMs > 0 ? "快进 15 秒" : "快退 15 秒");
    }

    /** 长按：播放列表（和按下键完全一样；直播 / 番剧按各自规则提示） */
    private void openPlaylistByTouch() {
        if (MODE_LIVE.equals(mode)) {
            showHud("直播没有播放列表");
            return;
        }
        if (!prepared) return;
        showNextPanel("播放列表");
    }

    // ================= 遥控器长按快进：预览 + 分段加速 =================

    /** 长按时间对应的预览偏移量（毫秒）。
     *  0~2 秒：30 秒/秒；2~5 秒：60 秒/秒；5 秒后：120 秒/秒。
     *  按视频总时长封顶速度：≤10 分钟最高 30 秒/秒，10~30 分钟最高 60 秒/秒，更长才到 120 秒/秒。
     *  最短保持单击步长 10 秒。 */
    private static long keySeekOffsetFor(long heldMs, long durationMs) {
        long maxRate;
        if (durationMs > 0 && durationMs <= 10 * 60_000L) {
            maxRate = 30;
        } else if (durationMs > 0 && durationMs <= 30 * 60_000L) {
            maxRate = 60;
        } else {
            maxRate = 120;
        }
        long offset = Math.min(Math.max(0, heldMs), 2_000) * 30;
        long second = Math.min(Math.max(heldMs - 2_000, 0), 3_000);
        offset += second * Math.min(60, maxRate);
        long third = Math.max(heldMs - 5_000, 0);
        offset += third * maxRate;
        if (offset < KEY_SEEK_TAP_STEP) offset = KEY_SEEK_TAP_STEP;
        return offset;
    }

    private String keySeekDeltaText(long deltaMs) {
        long sec = Math.max(0, deltaMs) / 1000;
        if (sec < 60) return sec + " 秒";
        return fmtMinSec(sec);
    }

    private void updateKeySeekPreview(boolean force) {
        if (!keySeekActive || player == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (!force && keySeekLastUiAt > 0 && now - keySeekLastUiAt < KEY_SEEK_UI_INTERVAL_MS) {
            return;
        }
        keySeekLastUiAt = now;
        long dur = player.getDuration();
        if (dur <= 0) dur = totalDurationMs;
        long held = Math.max(0, now - keySeekDownAt);
        long offset = keySeekOffsetFor(held, dur);
        long target = keySeekStartPos + keySeekDir * offset;
        if (target < 0) target = 0;
        if (dur > 0 && target > dur) target = dur;
        keySeekPreviewPos = target;
        long delta = target - keySeekStartPos;
        String text = (delta >= 0 ? "快进 " : "快退 ") + keySeekDeltaText(Math.abs(delta));
        if (!text.equals(keySeekHudText)) {
            keySeekHudText = text;
            showHud(text);
        }
    }

    private void startKeySeek(int dir) {
        if (!prepared || player == null || MODE_LIVE.equals(mode)) return;
        long dur = player.getDuration();
        if (dur <= 0) dur = totalDurationMs;
        long pos = Math.max(0, player.getCurrentPosition());
        if (dur > 0 && pos > dur) pos = dur;
        keySeekActive = true;
        keySeekDir = dir;
        keySeekStartPos = pos;
        keySeekPreviewPos = pos;
        keySeekDownAt = android.os.SystemClock.elapsedRealtime();
        keySeekLastUiAt = 0;
        keySeekHudText = "";
        updateKeySeekPreview(true);
    }

    private void finishKeySeek() {
        if (!keySeekActive) return;
        updateKeySeekPreview(true);
        long target = keySeekPreviewPos;
        long delta = target - keySeekStartPos;
        keySeekActive = false;
        keySeekHudText = "";
        if (player != null && prepared) {
            player.seekTo(target);
        }
        timeShowUntil = android.os.SystemClock.elapsedRealtime() + 3_000;
        showHud((delta >= 0 ? "快进 " : "快退 ") + keySeekDeltaText(Math.abs(delta)));
    }

    private void cancelKeySeek() {
        keySeekActive = false;
        keySeekDir = 0;
        keySeekHudText = "";
    }

    // ================= 遥控器 =================

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // 列表面板开着时，方向键和确定键都交给焦点系统，
        // 不要触发快进快退、暂停和 UP 主空间
        if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE) {
            // 左右键：整页翻；上下键和确定键交给焦点系统。
            // 焦点已经落在「相关视频」行上时左右键不翻分P页，避免把正在选的相关视频顶掉
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                View f = getCurrentFocus();
                if (f != null && RELATED_TAG.equals(f.getTag())) return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                turnListPage(false);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                turnListPage(true);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                    || keyCode == KeyEvent.KEYCODE_ENTER) {
                return super.onKeyDown(keyCode, event);
            }
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE: {
                // 按一下暂停，再按一下继续
                if (!prepared) return true;
                if (player.getPlayWhenReady()) {
                    player.setPlayWhenReady(false);
                    reportProgress();           // 暂停时把进度写进历史
                    stopHistoryReport();
                    // 画面正中已有双竖线水印 + 右上角时间，不再弹「已暂停」提示
                    if (hudText != null) hudText.setVisibility(View.GONE);
                } else {
                    player.setPlayWhenReady(true);
                    timeShowUntil = 0;          // 继续播放：时长文字立刻隐藏
                    startHistoryReport();
                    showHud("播放中");
                }
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: {
                if (!prepared || MODE_LIVE.equals(mode)) return true;
                // 首次按下进入预览；长按的重复事件不重复触发，由 tick() 按按住时间推进预览
                if (!keySeekActive && event.getRepeatCount() == 0) startKeySeek(1);
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND: {
                if (!prepared || MODE_LIVE.equals(mode)) return true;
                if (!keySeekActive && event.getRepeatCount() == 0) startKeySeek(-1);
                return true;
            }
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: {
                if (prepared) {
                    player.setPlayWhenReady(!player.getPlayWhenReady());
                }
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                // 下键 = 播放列表（分P 视频）= 相关推荐（单 P），播放中也能直接开，
                // 不用像以前那样先暂停再按菜单键
                if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE) {
                    return super.onKeyDown(keyCode, event);
                }
                if (!prepared) return true;
                if (MODE_LIVE.equals(mode)) {
                    showHud("直播没有播放列表");
                    return true;
                }
                showNextPanel("播放列表");
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_UP: {
                // v2.6 起上键统一走 onKeyDown：打开 UP 主空间
                // （以前在 dispatchKeyEvent 里越级拦截，列表开着时又走 super 交给焦点系统，
                //  两条路容易打架；现在只有这一处，列表开着时上面那段放行给 super）
                if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE) {
                    return super.onKeyDown(keyCode, event);
                }
                if (MODE_LIVE.equals(mode) || MODE_PGC.equals(mode)) {
                    showHud("直播/番剧不支持查看 UP 主空间");
                    return true;
                }
                openUpSpace();
                return true;
            }
            case KeyEvent.KEYCODE_MENU: {
                // 面板开着 → 先关掉
                if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE) {
                    hideNextPanel();
                    return true;
                }
                // 菜单键固定是「清晰度 / 解码 / 弹幕 / 画面比例」设置面板，
                // 播放列表挪到下键，避免同一个键两种含义
                showSettingsDialog();
                return true;
            }
            case KeyEvent.KEYCODE_BACK: {
                if (nextPanel != null && nextPanel.getVisibility() == View.VISIBLE) {
                    boolean counting = autoNextLeft > 0;
                    hideNextPanel();
                    if (counting) showHud("已取消自动播放");
                    return true;
                }
                // 2 秒内连按两次返回键才退出，单次只提示
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - lastBackAt <= 2000) {
                    // 从历史自动定位到上次进度后，第一次按返回还在 2 秒内并确认退出：清进度，下次从头播
                    if (firstBackInResumeWindow && historyResumeApplied && !resetHistoryOnExit) {
                        resetHistoryOnExit = true;
                        String key = historyResetKey();
                        if (!TextUtils.isEmpty(key)) Sp.putSync(key, "1");
                    }
                    finish();
                    Anim.close(this, Anim.NONE);
                    return true;
                }
                lastBackAt = now;
                firstBackInResumeWindow = historyResumeApplied
                        && now - historyResumeAppliedAt <= 2000;
                showHud("再按一次返回键退出");
                return true;
            }
            default:
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keySeekActive) {
            int dir = 0;
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                dir = 1;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                    || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
                dir = -1;
            }
            if (dir == keySeekDir) {
                finishKeySeek();
                return true;
            }
        }
        return super.onKeyUp(keyCode, event);
    }

    // ================= 播放设置面板（菜单键） =================

    /**
     * 菜单键弹出的设置面板：清晰度 + 解码方式 + 弹幕（开关 / 字号 / 透明度 / 同屏上限）。
     * 遥控器上下键移动、确定键选中，点「确定」才生效；弹幕设置立即生效，
     * 清晰度或解码方式变了才重新加载。
     */
    private void showSettingsDialog() {
        final boolean isLive = MODE_LIVE.equals(mode);

        // ---------- 清晰度候选 ----------
        final List<Integer> qns = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        if (isLive) {
            for (int i = 0; i < LIVE_QNS.length; i++) {
                qns.add(LIVE_QNS[i]);
                labels.add(LIVE_QN_NAMES[i]);
            }
        } else {
            for (Integer q : videoQns) {
                if (q != null) {
                    qns.add(q);
                    labels.add(BiliApi.qnName(q));
                }
            }
            if (qns.isEmpty()) {
                qns.add(DEFAULT_VIDEO_QN);
                labels.add(BiliApi.qnName(DEFAULT_VIDEO_QN));
            }
        }
        final int qnSel = Math.max(0, Math.min(qnIndex, qns.size() - 1));

        final OptionPanel panel = new OptionPanel(this);
        final OptionPanel.Group gQn = panel.addGroup("清晰度",
                labels.toArray(new String[0]), qnSel);
        // 面板里显示的是用户偏好（codecPref），不是会话内的临时降级——
        // 用户看到自己选的是 HEVC，就不会以为设置被改了
        final OptionPanel.Group gCodec = panel.addGroup("解码方式",
                new String[]{"HEVC / H.265（硬解）", "AVC / H.264（硬解）"},
                codecPref == 12 ? 0 : 1);
        panel.addNote("选哪种编码就只用哪种；该编码没有可用轨道/流时才会自动换另一种。");
        final OptionPanel.Group gAspect = panel.addGroup("画面比例",
                AspectSettings.NAMES, AspectSettings.index());
        panel.addNote("自适应完整显示留黑边；裁剪铺满保持比例但会切掉边缘。");

        final OptionPanel.Group gDmOn = panel.addGroup("弹幕", DmSettings.ON_NAMES, DmSettings.onIndex());
        final OptionPanel.Group gDmSize = panel.addGroup("弹幕字号", DmSettings.SIZE_NAMES, DmSettings.sizeIndex());
        final OptionPanel.Group gDmAlpha = panel.addGroup("弹幕透明度", DmSettings.ALPHA_NAMES, DmSettings.alphaIndex());
        final OptionPanel.Group gDmMax = panel.addGroup("同屏弹幕上限", DmSettings.MAX_NAMES, DmSettings.maxIndex());
        panel.addNote(isLive
                ? "直播弹幕走实时长连接，换清晰度时不会重连。"
                : "同屏达到上限后，新弹幕直接丢弃，不会排队。");

        final androidx.appcompat.app.AlertDialog dialog =
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("播放设置")
                        .setView(panel.view())
                        .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                applySettings(qns.get(gQn.selected()),
                                        gCodec.selected() == 0 ? 12 : 7,
                                        gAspect.selected(),
                                        gDmOn.selected(), gDmSize.selected(),
                                        gDmAlpha.selected(), gDmMax.selected());
                            }
                        })
                        .setNegativeButton("取消", null)
                        .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                // 背景和播放列表用同一份半透明底色（FF6699 粉 + 半透明白描边）
                if (dialog.getWindow() != null) {
                    dialog.getWindow().setBackgroundDrawableResource(
                            R.drawable.bg_playlist_panel);
                }
                // 底部「取消 / 确定」：AlertDialog 这两个按钮在盒子（类 TV 输入）上拿不到焦点，
                // 遥控器下键走到最后一排就顶死，只能鼠标点。这里手动放开焦点并接一条上下通道。
                final android.widget.Button pos = dialog.getButton(
                        android.content.DialogInterface.BUTTON_POSITIVE);
                final android.widget.Button neg = dialog.getButton(
                        android.content.DialogInterface.BUTTON_NEGATIVE);
                for (android.widget.Button b : new android.widget.Button[]{pos, neg}) {
                    if (b == null) continue;
                    b.setFocusable(true);
                    b.setFocusableInTouchMode(true);
                }
                panel.setTailNextDownId(android.R.id.button1);
                dialog.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
                    @Override
                    public boolean onKey(android.content.DialogInterface d, int keyCode,
                                         android.view.KeyEvent e) {
                        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                        android.view.View focus = dialog.getCurrentFocus();
                        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP
                                && (focus == pos || focus == neg)) {
                            panel.requestLastFocus();
                            return true;
                        }
                        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && pos != null) {
                            // 焦点已经在面板最后一排、下面没有可聚焦项：直接交给「确定」
                            android.view.View next = focus == null
                                    ? null : focus.focusSearch(android.view.View.FOCUS_DOWN);
                            if (next == null || next == focus) {
                                pos.requestFocus();
                                return true;
                            }
                        }
                        return false;
                    }
                });
                panel.requestFirstFocus();
            }
        });
        // 播放 / 直播界面零动画：不设窗口动画（默认 AppCompat 弹窗会带缩放淡入淡出）
        if (dialog.getWindow() != null) {
            android.view.WindowManager.LayoutParams dlp = dialog.getWindow().getAttributes();
            dlp.windowAnimations = 0;
            dialog.getWindow().setAttributes(dlp);
        }
        dialog.show();
    }

    /** 设置面板点「确定」后生效 */
    private void applySettings(int qn, int codec, int aspect,
                               int dmOn, int dmSize, int dmAlpha, int dmMax) {
        final boolean isLive = MODE_LIVE.equals(mode);
        boolean needReload = false;

        // 画面比例：立即生效，不用重新加载
        if (aspect != AspectSettings.index()) {
            AspectSettings.save(aspect);
            applyAspect();
        }

        // 弹幕设置：立即生效，不用重新加载
        DmSettings.save(dmOn, dmSize, dmAlpha, dmMax);
        if (danmakuView != null) {
            danmakuView.applySettings(DmSettings.on(), DmSettings.sizeSp(),
                    DmSettings.alpha(), DmSettings.max());
        }

        if (codec != codecPref) {
            codecPref = codec;
            Sp.put(PREF_CODEC, String.valueOf(codec));
            needReload = true;
        }
        // 用户手动点了「确定」（哪怕没换编码）就重来：会话内的临时降级（直播 HEVC→AVC、
        // 杜比起不来改 AAC）都作废，按当前编码/杜比设置重新取流
        if (reloadCodecOverride != 0 || noDolby) {
            reloadCodecOverride = 0;
            noDolby = false;
            needReload = true;
        }

        int newIndex;
        if (isLive) {
            newIndex = 0;
            for (int i = 0; i < LIVE_QNS.length; i++) {
                if (LIVE_QNS[i] == qn) newIndex = i;
            }
        } else {
            newIndex = videoQns.indexOf(qn);
            if (newIndex < 0) newIndex = 0;
        }
        if (newIndex != qnIndex) {
            qnIndex = newIndex;
            needReload = true;
        }

        if (needReload) {
            liveForceUrl = null;
            liveCands = new ArrayList<>();
            liveCandIdx = 0;
            liveRetry = 0;
            liveTried.clear();
            String qnName = isLive ? LIVE_QN_NAMES[qnIndex] : BiliApi.qnName(qn);
            showHud("已应用：" + qnName + (codec == 12 ? " · HEVC" : " · AVC")
                    + " · " + DmSettings.summary());
            if (player != null) {
                // 直播也要先停：旧 HEVC 解码器还没释放就建新的，盒子上直接
                // 报 0xfffffff4（资源不足）。点播顺便记进度，回来跳回去
                long pos = (!isLive && prepared) ? player.getCurrentPosition() : 0;
                if (!isLive && pos > 2_000) pendingSeekMs = pos;   // 记下进度，新流起播后跳回去
                stopForReload();
            }
            load();
        } else {
            showHud(DmSettings.summary());
        }
    }

    /** 打开 UP 主空间；mid 未知时先查 */
    private void openUpSpace() {
        if (upMid > 0) {
            com.dsfish.bilitv.ui.SpaceActivity.start(this, upMid, "");
            return;
        }
        if (TextUtils.isEmpty(bvid)) {
            showHud("无法获取 UP 主信息");
            return;
        }
        showHud("正在获取 UP 主信息…");
        Async.go(new Async.Task<Long>() {
            @Override
            public Long run() throws Exception {
                return BiliApi.videoMid(bvid);
            }
        }, new Async.Callback<Long>() {
            @Override
            public void onSuccess(Long mid) {
                if (destroyed || isFinishing()) return;
                upMid = mid == null ? 0 : mid;
                if (upMid > 0) {
                    com.dsfish.bilitv.ui.SpaceActivity.start(PlayerActivity.this, upMid, "");
                } else {
                    showHud("无法获取 UP 主信息");
                }
            }

            @Override
            public void onError(Exception e) {
                if (destroyed || isFinishing()) return;
                showHud("获取 UP 主信息失败");
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        foreground = false;
        cancelKeySeek();
        stopAutoNext();
        // 触摸手势的延时任务（单击判定 / 长按判定）别在后台偷偷放出来
        cancelSingleTap();
        cancelLongPress();
        doubleTapPending = false;
        // 切后台 / 退出前把进度写进历史记录；快速返回退出时清成 0
        if (resetHistoryOnExit) {
            resetHistoryOnExit = false;
            stopHistoryReport();
            reportProgressSec(0);
        } else {
            reportProgress();
            stopHistoryReport();
        }
        stopDmLoop();
        if (player != null) player.setPlayWhenReady(false);
        stopLiveDanmaku();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 盒子只有一路 HEVC 硬解实例：本页被「空间 / 详情页」压在下面时如果不放手，
        // 新页面起播会 MediaCodec 初始化失败（error 0xfffffff4 = 资源不足）。
        // 这里 stop() 把解码器还回去，回到本页时再原地续播。
        // 直播以前漏了这一段：退到后台一直攥着解码器，回来还是静止画面
        if (danmakuView != null) danmakuView.releaseCache();   // 16MB 贴图先还给系统
        if (player == null) return;
        // 注意：下面 stop() 的 STATE_IDLE 回调是异步的，状态要等回到主线程才变；
        // 这里先把 prepared 置回 false，避免回到本页前那几条迟到的 STATE_READY 又把
        // 已经放掉解码器的会话标成「在播」（以前只在直播分支置了，点播漏了）
        boolean wasPrepared = prepared;
        prepared = false;
        if (MODE_LIVE.equals(mode)) {
            needReloadOnResume = true;
            resumePosMs = -1;               // 直播没有续播位置，回来整条重载
        } else {
            // 点播：不管停的时候是否已经起播，回来都重新走一遍 load()——
            // load() 里的取流结果（新的 CDN 地址）会顺带按 pendingSeekMs 跳回刚才的位置。
            // 起播了的：把断点挪进 pendingSeekMs（load() 里不会被清掉）；
            // 还没起播（取流中）被压下去的：回来直接重取，不需要记位置。
            if (wasPrepared) {
                long pos = Math.max(0, player.getCurrentPosition());
                pendingSeekMs = pos;
                resumePosMs = pos;
            }
            needReloadOnResume = true;
        }
        player.setPlayWhenReady(false);
        player.stop();
        android.util.Log.i("BiliTV", "onStop: release codec, resumePos="
                + resumePosMs + " reload=" + needReloadOnResume);
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        startDmLoop();
        if (MODE_LIVE.equals(mode) && player != null && prepared) {
            startLiveDanmaku();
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
            needReloadOnResume = false;
            return;
        }
        if (player != null && needReloadOnResume) {
            needReloadOnResume = false;
            resumePosMs = -1;
            android.util.Log.i("BiliTV", "onResume: reload (pendingSeekMs=" + pendingSeekMs + ")");
            load();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        // 正常退出：撤掉「异常退出」标记（真崩了走不到这里，标记留给下次启动判断）
        Sp.putSync("playing", "");
        if (danmakuView != null) danmakuView.releaseCache();
        stopHistoryReport();
        stopDmLoop();
        stopLiveDanmaku();
        handler.removeCallbacksAndMessages(null);
        // v3.2.1：这两条队列以前漏清 —— 页面销毁后 tapRunnable / historyTick 仍可能触发
        if (touchHandler != null) touchHandler.removeCallbacksAndMessages(null);
        historyHandler.removeCallbacksAndMessages(null);
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
