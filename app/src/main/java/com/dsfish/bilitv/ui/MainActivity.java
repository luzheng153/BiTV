package com.dsfish.bilitv.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.player.PlayerActivity;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.CacheCleaner;
import com.dsfish.bilitv.util.CdnSettings;
import com.dsfish.bilitv.util.DmSettings;
import com.dsfish.bilitv.util.PlaySettings;
import com.dsfish.bilitv.util.RecommendSettings;
import com.dsfish.bilitv.util.Sp;

import java.util.ArrayList;
import java.util.List;

/** 主界面：推荐 / 热门 / 排行榜 / 直播 / 关注开播 / 番剧 / 影视 / 动态 / 搜索 / 历史，遥控器方向键导航 */
public class MainActivity extends AppCompatActivity {

    private static final int TAB_RCMD = 0;
    private static final int TAB_HOT = 1;
    private static final int TAB_RANK = 2;
    private static final int TAB_LIVE = 3;
    private static final int TAB_FOLLOW = 4;
    /** 番剧（2.2 起和影视合并成 Tab 栏上的一个「影视」，这里是它的两个子状态之一） */
    private static final int TAB_BANGUMI = 6;
    /** 影视（同上，另一个子状态） */
    private static final int TAB_FILM = 7;
    private static final int TAB_DYNAMIC = 8;
    private static final int TAB_SEARCH = 9;
    private static final int TAB_HISTORY = 10;
    private static final int TAB_FAV = 11;

    /** 搜索结果的二级菜单：视频 / 直播 / 用户 / 番剧 / 影视 */
    private static final String[] SEARCH_TYPES = {
            "video", "live", "bili_user", "media_bangumi", "media_ft"};
    private static final String[] SEARCH_NAMES = {"视频", "直播", "用户", "番剧", "影视"};
    private int searchType = 0;
    private LinearLayout searchTabs;
    private TextView[] searchTabViews;

    /** 搜索排序：综合 / 播放量 / 最新发布 */
    private static final String[] SEARCH_ORDERS = {"totalrank", "click", "pubdate"};
    private static final String[] SEARCH_ORDER_NAMES = {"默认排序", "播放量", "最新发布"};
    private int searchOrder = 0;
    private LinearLayout searchSortTabs;
    private TextView[] searchOrderViews;

    /** 直播分区：一级频道 + 二级分区（piliplus 接口）；-1 = 默认推荐流 */
    private LinearLayout liveTabs;
    private LinearLayout liveSubTabs;
    private List<BiliApi.LiveArea> liveAreas = new ArrayList<>();
    private int liveParentIdx = -1;
    private int liveChildIdx = 0;
    private boolean liveAreasLoaded = false;
    private List<TextView> liveParentViews = new ArrayList<>();
    private List<TextView> liveChildViews = new ArrayList<>();

    private static final int SPAN = 4;   // 推荐/直播等每行 4 列（1080p）

    /** v2.7：手指按下点（用来区分「点一下」和「拖动滚动」） */
    private float touchDownX, touchDownY;

    // ================= v2.8：菜单行「焦点移到哪，列表就刷到哪」 =================

    /** 焦点驱动的选中统一去抖 220ms：连按 ←→ 不在半路发一堆请求 */
    private static final long MENU_SELECT_DELAY = 220;
    private static final int MENU_NONE = 0;
    private static final int MENU_RANK = 1;
    private static final int MENU_WEEKLY = 2;
    private static final int MENU_LIVE_PARENT = 3;
    private static final int MENU_LIVE_CHILD = 4;
    private static final int MENU_HOT = 5;
    private static final int MENU_SEARCH_TYPE = 6;
    private static final int MENU_SEARCH_ORDER = 7;

    private int pendingMenuKind = MENU_NONE;
    private int pendingMenuIdx = 0;
    /** 我们自己 requestFocus（重建菜单行）时置 true：别反过来再触发一次选中 */
    private boolean suppressMenuFocus = false;
    /** 这次选中是「焦点滑过去」触发的（不弹 Toast，不抢列表焦点） */
    private boolean menuSelectFromFocus = false;
    /** v3.0：直播菜单行焦点停在哪一格（焦点移动不再刷列表，回菜单行按它恢复落点） */
    private int liveParentFocusIdx = -1;
    private int liveChildFocusIdx = 0;

    private final Runnable menuSelectTask = new Runnable() {
        @Override
        public void run() {
            int kind = pendingMenuKind;
            int idx = pendingMenuIdx;
            pendingMenuKind = MENU_NONE;
            if (kind == MENU_NONE) return;
            menuSelectFromFocus = true;
            try {
                switch (kind) {
                    case MENU_RANK:
                        selectRank(idx);
                        break;
                    case MENU_WEEKLY:
                        selectWeekly(idx);
                        break;
                    case MENU_LIVE_PARENT:
                        selectLiveParent(idx);
                        break;
                    case MENU_LIVE_CHILD:
                        selectLiveChild(idx);
                        break;
                    case MENU_HOT:
                        selectHotMode(idx);
                        break;
                    case MENU_SEARCH_TYPE:
                        selectSearchType(idx);
                        break;
                    case MENU_SEARCH_ORDER:
                        selectSearchOrder(idx);
                        break;
                    default:
                        break;
                }
            } finally {
                menuSelectFromFocus = false;
            }
        }
    };

    /** 菜单项拿到焦点 → 停手 220ms 就把它选上（下面的列表跟着刷） */
    private void scheduleMenuSelect(int kind, int idx) {
        if (suppressMenuFocus) return;
        pendingMenuKind = kind;
        pendingMenuIdx = idx;
        if (recycler == null) return;
        recycler.removeCallbacks(menuSelectTask);
        recycler.postDelayed(menuSelectTask, MENU_SELECT_DELAY);
    }

    /** 取消还排着的那次「焦点选中」（切 Tab 时用，别让旧页面的菜单把新页面刷了） */
    private void cancelMenuSelect() {
        pendingMenuKind = MENU_NONE;
        if (recycler != null) recycler.removeCallbacks(menuSelectTask);
    }

    /**
     * Tab 栏的**显示顺序**（和 activity_main.xml 里的 TextView 顺序一一对应）。
     * 实际功能仍用上面的 TAB_* 常量，这样调整位置不用动接口逻辑。
     * 顺序：搜索 / 推荐 / 动态 / 关注开播 / 直播 / 历史 / 收藏 / 热门 / 排行榜 / 番剧 / 影视
     * （v2.6.1：删掉「分区」Tab；「番剧」从影视二级菜单提成独立 Tab，影视不再带二级菜单）
     */
    private static final int[] TAB_IDS = {
            TAB_SEARCH, TAB_RCMD, TAB_DYNAMIC, TAB_FOLLOW, TAB_LIVE, TAB_HISTORY,
            TAB_FAV, TAB_HOT, TAB_RANK, TAB_BANGUMI, TAB_FILM
    };

    /**
     * 排行榜分类：完全照抄 PiliPlus 的 lib/models/common/rank_type.dart（21 项，顺序一致）。
     * KIND 决定走哪个接口（PiliPlus lib/pages/rank/zone/controller.dart 的三分支）：
     *   0 = rid 有值 → /x/web-interface/ranking/v2?rid=VALUE&type=all
     *   1 = seasonType == 1（番剧）→ /pgc/web/rank/list?day=3&season_type=VALUE，读 result.list
     *   2 = 其余 seasonType → /pgc/season/rank/web/list?day=3&season_type=VALUE，读 data.list
     * PiliPlus 的 rid 是 1001~1024 这套新分区号，不是网页版侧栏的 1/3/4/5/36…
     */
    private static final String[] RANK_NAMES = {
            "全站", "番剧", "国创", "动画", "音乐", "舞蹈", "游戏", "知识", "科技",
            "运动", "汽车", "美食", "动物", "鬼畜", "时尚", "娱乐", "影视",
            "记录", "电影", "剧集", "综艺"
    };
    private static final int[] RANK_KIND = {
            0, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 2, 2, 2
    };
    private static final int[] RANK_VALUE = {
            0, 1, 4, 1005, 1003, 1004, 1008, 1010, 1012,
            1018, 1013, 1020, 1024, 1007, 1014, 1002, 1001,
            3, 2, 5, 7
    };
    private static final int RANK_DEFAULT = 0;   // 默认「全站」

    private int rankIdx = RANK_DEFAULT;
    /** 分类切换序号：晚回来的旧分类结果靠这个丢弃 */
    private int rankSeq = 0;
    private LinearLayout rankTabs;
    private List<TextView> rankTabViews = new ArrayList<>();
    /** 分类行连按时延后发请求（见 scheduleRankReload） */
    /** 页面销毁后，迟到的列表异步回调不能再碰 adapter / recycler（主界面是 launcher，一般不回栈） */
    private volatile boolean destroyedMain = false;

    private final Runnable rankReloadTask = new Runnable() {
        @Override
        public void run() {
            reloadRankList();
        }
    };

    private static final int REQ_SEARCH = 1001;

    // ================= 热门：热门视频 / 每周必看（2.4） =================

    private static final int HOT_VIDEO = 0;
    private static final int HOT_WEEKLY = 1;
    /** 期数行最多铺几期：接口给 402 期，全排出来遥控器要走 400 下，只留最近这些 */
    private static final int WEEKLY_MAX = 24;

    private int hotMode = HOT_VIDEO;
    private LinearLayout hotTabs, weeklyTabs;
    private TextView hotVideoTab, hotWeeklyTab;
    private final List<TextView> weeklyTabViews = new ArrayList<>();
    /** 期数列表（首次拉过一次就一直留着，切 Tab 不重复请求） */
    private List<BiliApi.Series> weeklySeries = null;
    private int weeklyIdx = 0;
    /** 换期序号：晚回来的旧期结果靠这个丢弃；切热门/每周必看也会 +1 */
    private int hotSeq = 0;
    private final Runnable weeklyReloadTask = new Runnable() {
        @Override
        public void run() {
            reloadHotList();
        }
    };
    /** 搜索输入页取消返回后，等 onResume 完成再抢焦点到推荐标签 */
    private boolean focusRcmdOnResume = false;

    private RecyclerView recycler;
    private TextView emptyView;
    private TextView[] tabs;
    private ImageView userFace;
    /** 右上角账号区域（已登录显示头像，未登录显示「登录」） */
    private View userArea;
    private TextView userLoginTip;

    private CardAdapter adapter;
    private int currentTab = -1;
    /** 推荐页两次返回退出的时间戳 */
    private long lastBackAt = 0;
    /** 正在加载数据的 Tab（-1 = 空闲）。按 Tab 记而不是一个全局 boolean：
     *  否则 A 的请求还在飞时切到 B，B 的 loadMore 会被这个标志直接挡掉，
     *  而 A 的结果回来又因为 tab 不匹配被丢弃 —— B 就永远停在空白页 */
    private int loadingTab = -1;
    /** 列表加载代际：切 Tab / 换分类 / 换排序 / 点当前 Tab 刷新时自增，在飞的旧请求回来发现对不上就整份丢弃 */
    private int listSeq = 0;
    private boolean hasMore = true;
    private int pageNo = 1;
    private String dynOffset = "";
    private boolean firstLoad = true;

    /** 搜索关键词、历史翻页游标 */
    private String keyword = "";
    private long hisMax = 0;
    private long hisViewAt = 0;
    private String hisBusiness = "";
    /** 在最后一行按下键触发了加载：数据回来后自动往下翻一行 */
    private boolean pendingDownAfterLoad = false;
    /** v3.0.2：目标行还没布局出来时，先平滑滚出一点让它现身，再由 onScrolled 接力聚焦 */
    private int pendingFocusPos = -1;

    /**
     * 崩溃自愈。
     * 解码器 native 崩溃（SIGSEGV）Java 层完全抓不到，只能靠「起播前落的标记」判断：
     * PlayerActivity 每次 setMediaSource 前会同步写 playing 标记，正常播满 10 秒或正常退出会清掉。
     * 启动时标记还在 = 上一轮是异常退出，先把解码退回 AVC，避免同一个视频连续崩。
     */
    private void checkLastPlayCrash() {
        String mark = Sp.get("playing", "");
        if (TextUtils.isEmpty(mark)) return;
        Sp.putSync("playing", "");
        android.util.Log.w("BiliTV", "last play did not finish: " + mark);
        // 偏好没落过盘的按构建默认算（默认 AVC）；只有明确选了 HEVC 时异常退出才需要降级
        if (prefCodec() == 12) {
            Sp.put("codec_pref", "7");
            android.widget.Toast.makeText(this, "上次播放异常退出，已自动切换到 AVC 解码",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** 用户偏好编码：7 = AVC，12 = HEVC；没设置过按构建默认（默认 AVC 版 / -Pcodec=hevc 出 HEVC 版） */
    private int prefCodec() {
        String saved = Sp.get("codec_pref", "");
        if ("7".equals(saved)) return 7;
        if ("12".equals(saved)) return 12;
        return com.dsfish.bilitv.BuildConfig.PREFER_HEVC ? 12 : 7;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        Sp.init(this);
        checkLastPlayCrash();
        Http.ensureBuvid();
        autoCleanCache();

        // 支持外部按 season_id / ep_id 直接打开剧集详情页，或按 bvid 直接播放视频
        // 例：adb shell am start -n com.dsfish.bilitv/.ui.MainActivity --el season_id 46085
        //     adb shell am start -n com.dsfish.bilitv/.ui.MainActivity --es bvid BV1SvyNzfEB1
        String openBvid = getIntent() == null ? null : getIntent().getStringExtra("bvid");
        if (!TextUtils.isEmpty(openBvid)) {
            // 标题留空，播放页会用接口返回的真实标题补上
            PlayerActivity.startVideo(this, openBvid, null);
        }
        long openSeason = getIntent() == null ? 0 : getIntent().getLongExtra("season_id", 0);
        long openEp = getIntent() == null ? 0 : getIntent().getLongExtra("ep_id", 0);
        long openMid = getIntent() == null ? 0 : getIntent().getLongExtra("mid", 0);
        long openRoom = getIntent() == null ? 0 : getIntent().getLongExtra("room_id", 0);
        if (openRoom > 0) {
            PlayerActivity.startLive(this, openRoom, "直播");
        } else if (openMid > 0) {
            SpaceActivity.start(this, openMid, "");
        } else if (openSeason > 0) {
            SeasonActivity.start(this, openSeason, "");
        } else if (openEp > 0) {
            SeasonActivity.startByEp(this, openEp, "");
        }

        recycler = findViewById(R.id.recycler);
        emptyView = findViewById(R.id.empty_view);
        userFace = findViewById(R.id.user_face);
        userArea = findViewById(R.id.user_area);
        userLoginTip = findViewById(R.id.user_login_tip);

        tabs = new TextView[]{
                findViewById(R.id.tab_search),
                findViewById(R.id.tab_rcmd),
                findViewById(R.id.tab_dynamic),
                findViewById(R.id.tab_follow),
                findViewById(R.id.tab_live),
                findViewById(R.id.tab_history),
                findViewById(R.id.tab_fav),
                findViewById(R.id.tab_hot),
                findViewById(R.id.tab_rank),
                findViewById(R.id.tab_bangumi),
                findViewById(R.id.tab_film)
        };
        for (int i = 0; i < tabs.length; i++) {
            final int idx = TAB_IDS[i];
            tabs[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 搜索图标：直接进输入页，不再经过「按确定键输入」的空态页；
                    // 只有真的输入了关键词（onActivityResult）才切到搜索结果页
                    if (idx == TAB_SEARCH) {
                        openSearchInput();
                        return;
                    }
                    // 点当前 Tab 也刷新
                    // v2.8：Tab 只认「确定键 / 点一下」，按完焦点仍留在 Tab 上，
                    // 不再自动把焦点丢进下面的列表（要不要进列表由用户按 ↓ 决定）
                    switchTab(idx, false, true);
                }
            });
            tabs[i].setOnFocusChangeListener(new FocusEffect());
        }

        // 搜索结果二级菜单：视频 / 直播 / 用户 / 番剧 / 影视
        searchTabs = findViewById(R.id.search_tabs);
        int[] stIds = {R.id.st_video, R.id.st_live, R.id.st_user, R.id.st_bangumi, R.id.st_film};
        searchTabViews = new TextView[stIds.length];
        for (int i = 0; i < stIds.length; i++) {
            final int st = i;
            TextView tv = findViewById(stIds[i]);
            searchTabViews[i] = tv;
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectSearchType(st);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    new FocusEffect().onFocusChange(v, hasFocus);
                    if (hasFocus) scheduleMenuSelect(MENU_SEARCH_TYPE, st);
                }
            });
        }
        updateSearchTabStyle();

        // 搜索排序行：默认排序 / 播放量 / 最新发布
        searchSortTabs = findViewById(R.id.search_sort_tabs);
        int[] soIds = {R.id.so_default, R.id.so_click, R.id.so_pubdate};
        searchOrderViews = new TextView[soIds.length];
        for (int i = 0; i < soIds.length; i++) {
            final int so = i;
            TextView tv = findViewById(soIds[i]);
            searchOrderViews[i] = tv;
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectSearchOrder(so);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    new FocusEffect().onFocusChange(v, hasFocus);
                    if (hasFocus) scheduleMenuSelect(MENU_SEARCH_ORDER, so);
                }
            });
        }
        updateSearchOrderStyle();

        // 热门二级菜单：热门视频 / 每周必看（期数行在选中每周必看后才渲染）
        hotTabs = findViewById(R.id.hot_tabs);
        weeklyTabs = findViewById(R.id.weekly_tabs);
        hotVideoTab = findViewById(R.id.hot_video);
        hotWeeklyTab = findViewById(R.id.hot_weekly);
        hotVideoTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectHotMode(HOT_VIDEO);
            }
        });
        hotVideoTab.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                new FocusEffect().onFocusChange(v, hasFocus);
                if (hasFocus) scheduleMenuSelect(MENU_HOT, HOT_VIDEO);
            }
        });
        hotWeeklyTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectHotMode(HOT_WEEKLY);
            }
        });
        hotWeeklyTab.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                new FocusEffect().onFocusChange(v, hasFocus);
                if (hasFocus) scheduleMenuSelect(MENU_HOT, HOT_WEEKLY);
            }
        });
        updateHotTabStyle();

        // 排行榜分类菜单：21 个分类，横向滚动 + 手动焦点路由
        rankTabs = findViewById(R.id.rank_tabs);
        renderRankTabs();

        // 设置里可以把「收藏」整格藏掉
        applyFavTabVisibility();

        // 直播分区菜单容器（子项在分区数据回来后动态渲染）
        liveTabs = findViewById(R.id.live_tabs);
        liveSubTabs = findViewById(R.id.live_sub_tabs);

        userArea.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 已登录 → 弹出账号菜单（含退出登录）；未登录 → 去扫码登录
                if (Sp.isLogin()) {
                    showUserMenu();
                } else {
                    openLogin();
                }
            }
        });
        userArea.setOnFocusChangeListener(new FocusEffect());

        TextView settingsBtn = findViewById(R.id.settings_btn);
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCodecSettings();
            }
        });
        settingsBtn.setOnFocusChangeListener(new FocusEffect());

        adapter = new CardAdapter(this, false, new CardAdapter.OnItemClick() {
            @Override
            public void onClick(CardItem item) {
                openItem(item);
            }
        });
        // v3.0.1：焦点落到卡片上后稍等一下（等 RecyclerView 自己那次滚动完成），再把列表往上顶一点
        adapter.setOnCardFocus(new CardAdapter.OnCardFocus() {
            @Override
            public void onCardFocus(final View card) {
                if (recycler == null) return;
                recycler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        // 60ms 内焦点已经又挪走了：这张旧卡片的补偿滚动作废（否则连按时会多滚一截）
                        if (!card.isFocused()) return;
                        keepCardAboveBottom(card);
                    }
                }, 60);
            }
        });
        recycler.setAdapter(adapter);
        recycler.setItemAnimator(null);
        recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView rv, int dx, int dy) {
                LinearLayoutManager lm2 = (LinearLayoutManager) rv.getLayoutManager();
                // v3.0.2：平滑滚出目标行后接力聚焦（不再用 scrollToPositionWithOffset 瞬间跳一整行）
                if (pendingFocusPos >= 0 && lm2 != null) {
                    View pv = lm2.findViewByPosition(pendingFocusPos);
                    if (pv != null) {
                        final int target = pendingFocusPos;
                        pendingFocusPos = -1;
                        // 在 onScrolled 里直接 requestFocus 会重入 ViewFlinger，post 到下一拍更稳
                        recycler.post(new Runnable() {
                            @Override
                            public void run() {
                                RecyclerView.LayoutManager lm3 = recycler.getLayoutManager();
                                if (!(lm3 instanceof LinearLayoutManager)) return;
                                View tv = lm3.findViewByPosition(target);
                                if (tv != null) tv.requestFocus();
                            }
                        });
                    }
                }
                if (dy <= 0) return;
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                if (lm == null) return;
                int last = lm.findLastVisibleItemPosition();
                if (last >= adapter.getItemCount() - 5) {
                    loadMore();
                }
            }
        });

        emptyView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onEmptyClicked();
            }
        });

        switchTab(TAB_RCMD, false);
        updateUser();
        refreshUserName();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 已登录账号禁止开启「免登录查看1080P视频」：登录态不管从哪进来，回来都强制关掉
        if (Sp.isLogin()) PlaySettings.forceOff();
        if (focusRcmdOnResume) {
            focusRcmdOnResume = false;
            recycler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    TextView rcmd = tabView(TAB_RCMD);
                    if (rcmd != null) rcmd.requestFocus();
                }
            }, 300);
        }
        updateUser();
    }

    /**
     * 返回键 = 焦点反向回退一级（TV 遥控器惯例，和方向上键对称）。
     * 内容区卡片 / 空态 / 任何菜单行（直播一二级、排行榜分类、热门与期数、搜索与排序）
     * → 当前 Tab 标签；Tab 栏任意位置 → 左上角搜索图标；已在搜索图标 → 2 秒内连按两次退出。
     */
    private void handleBackHome() {
        View f = getCurrentFocus();

        // v2.8.1：菜单行也算「内容区下面那一级」，退回「当前」Tab（原来是掉到推荐 Tab，整页被切走）
        if (inContentArea(f) || inAnyMenuRow(f)) {
            TextView ct = tabView(currentTab);
            if (ct != null) {
                ct.requestFocus();
                return;
            }
        }

        // 焦点在 Tab 栏（含左上角搜索 / 头像 / 设置）或焦点丢失 → 回到推荐 Tab（主页）。
        // 焦点已经在推荐标签上 → 双击退出。
        TextView rcmdTab = tabView(TAB_RCMD);
        if (f == rcmdTab && f != null) {
            doubleBackExit();
            return;
        }
        if (currentTab != TAB_RCMD) {
            switchTab(TAB_RCMD, false, false);
        }
        // switchTab 里未登录时会把焦点给空态页，这里再显式抢回到推荐标签
        if (rcmdTab != null) rcmdTab.requestFocus();
    }

    /** 焦点是不是在任意一行菜单里（顶栏下面那几级：直播一二级 / 排行榜分类 / 热门与期数 / 搜索与排序） */
    private boolean inAnyMenuRow(View v) {
        if (v == null) return false;
        return inLiveParentTabs(v) || inLiveSubTabs(v) || inRankTabs(v)
                || inHotTabs(v) || inWeeklyTabs(v)
                || inSearchTabs(v) || inSearchOrderTabs(v);
    }

    /** 焦点是不是在内容区（卡片、RecyclerView 本身、空态页） */
    private boolean inContentArea(View v) {
        if (v == null) return false;
        if (v == recycler || v == emptyView) return true;
        View p = v;
        while (p != null) {
            if (p == recycler) return true;
            Object parent = p.getParent();
            if (!(parent instanceof View)) return false;
            p = (View) parent;
        }
        return false;
    }

    /** 推荐主页连按两次返回才退出 */
    private void doubleBackExit() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastBackAt <= 2000) {
            finish();
            return;
        }
        lastBackAt = now;
        Toast.makeText(this, "再按一次返回退出", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        handleBackHome();
    }

    /** 空态页按 OK：搜索去输入，未登录去登录，其余重试 */
    private void onEmptyClicked() {
        if (currentTab == TAB_SEARCH) {
            openSearchInput();
        } else if (!Sp.isLogin()) {
            openLogin();
        } else {
            loadMore();
        }
    }

    private void openSearchInput() {
        Intent i = new Intent(this, SearchActivity.class);
        i.putExtra(SearchActivity.EXTRA_KEYWORD, keyword);
        startActivityForResult(i, REQ_SEARCH);
        Anim.open(this, Anim.PAGE_IN);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SEARCH && resultCode == RESULT_OK && data != null) {
            String kw = data.getStringExtra(SearchActivity.EXTRA_KEYWORD);
            if (!TextUtils.isEmpty(kw)) {
                keyword = kw;
                searchType = 0;             // 新关键词从「视频」开始
                searchOrder = 0;            // 排序也回到默认
                updateSearchTabStyle();
                updateSearchOrderStyle();
                currentTab = -1;
                switchTab(TAB_SEARCH, true, true);
            }
        } else if (requestCode == REQ_SEARCH) {
            // 输入页按返回取消：回推荐 Tab。系统的焦点恢复发生在 onResume 之后，
            // 所以这里只挂标志，onResume 里延迟抢焦点。
            switchTab(TAB_RCMD, false, false);
            focusRcmdOnResume = true;
        }
    }

    // ================= Tab 切换 =================

    private void switchTab(int idx, boolean focusList) {
        switchTab(idx, focusList, false);
    }

    /** 焦点是不是顶部整条栏里（Tab 标签 / 搜索图标 / 设置 / 头像都算） */
    private boolean inTopBar(View v) {
        while (v != null) {
            if (v.getId() == R.id.tab_bar) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /**
     * v2.7：顶栏按下键 → 落到网格第一行「正下方」那一列。
     *
     * 以前这里交给系统焦点搜索，它只认最左边那一张，从「影视 / 设置」按下去会横跳一整屏回到
     * 第一列，路径和方位对不上。现在按顶栏控件横向中心落在第几列来算：
     * 左边的 Tab 下左边的卡，右边的 Tab 下右边的卡，方向和落点是一条直线。
     */
    private boolean focusGridUnderTopBar(View from) {
        if (from == null || recycler == null || adapter == null) return false;
        if (adapter.getItemCount() == 0) return false;
        RecyclerView.LayoutManager anyLm = recycler.getLayoutManager();
        if (!(anyLm instanceof LinearLayoutManager)) return false;
        LinearLayoutManager lm = (LinearLayoutManager) anyLm;
        int first = lm.findFirstVisibleItemPosition();
        if (first == RecyclerView.NO_POSITION) return false;
        int rowStart = first - (first % SPAN);
        int target = Math.min(adapter.getItemCount() - 1, rowStart + columnUnderTopBar(from));
        View v = lm.findViewByPosition(target);
        if (v == null) return false;
        v.requestFocus();
        return true;
    }

    /** 顶栏按下 ↑ 的镜像：第一行卡片往上，回到「正上方」那个 Tab（同样讲方位，不横跳） */
    private boolean focusTopBarAboveCard(View card) {
        if (card == null) return false;
        int[] cl = new int[2];
        card.getLocationInWindow(cl);
        float cx = cl[0] + card.getWidth() / 2f;

        View best = null;
        float bestDist = Float.MAX_VALUE;
        if (tabs != null) {
            for (TextView t : tabs) {
                if (t == null || t.getVisibility() != View.VISIBLE) continue;
                float d = Math.abs(centerX(t) - cx);
                if (d < bestDist) { bestDist = d; best = t; }
            }
        }
        View settings = findViewById(R.id.settings_btn);
        if (settings != null && settings.getVisibility() == View.VISIBLE) {
            float d = Math.abs(centerX(settings) - cx);
            if (d < bestDist) { bestDist = d; best = settings; }
        }
        if (userArea != null && userArea.getVisibility() == View.VISIBLE) {
            float d = Math.abs(centerX(userArea) - cx);
            if (d < bestDist) { bestDist = d; best = userArea; }
        }
        if (best == null) return false;
        best.requestFocus();
        return true;
    }

    private float centerX(View v) {
        int[] l = new int[2];
        v.getLocationInWindow(l);
        return l[0] + v.getWidth() / 2f;
    }

    /** 顶栏控件横向中心落在网格的第几列（0 起）：压在哪个格子上就是哪一格 */
    private int columnUnderTopBar(View from) {
        int[] fl = new int[2];
        from.getLocationInWindow(fl);
        float cx = fl[0] + from.getWidth() / 2f;

        int[] rl = new int[2];
        recycler.getLocationInWindow(rl);
        int left = rl[0] + recycler.getPaddingLeft();
        int usable = recycler.getWidth() - recycler.getPaddingLeft() - recycler.getPaddingRight();
        if (usable <= 0) return 0;
        float cellW = usable / (float) SPAN;
        int col = (int) Math.floor((cx - left) / cellW);
        if (col < 0) col = 0;
        if (col > SPAN - 1) col = SPAN - 1;
        return col;
    }

    /** 当前页面顶栏下面有没有菜单行（直播 / 排行榜 / 热门 / 搜索） */
    private boolean pageHasMenuRows() {
        return (liveTabs != null && liveTabs.getVisibility() == View.VISIBLE && !liveParentViews.isEmpty())
                || (rankTabs != null && rankTabs.getVisibility() == View.VISIBLE && !rankTabViews.isEmpty())
                || (hotTabs != null && hotTabs.getVisibility() == View.VISIBLE)
                || (searchTabs != null && searchTabs.getVisibility() == View.VISIBLE);
    }

    /** 焦点是不是在列表（网格卡片或 RecyclerView 本身）里 */
    private boolean inGrid(View f) {
        if (f == null || recycler == null) return false;
        return f == recycler || recycler.findContainingItemView(f) != null;
    }

    /**
     * 焦点是不是落在网格「当前第一可见行」里。
     * 用第一可见行而不是第 0 行：列表滚下去以后，屏幕上最上面那一行才是「第一行」，
     * 从那里按 ↑ 才该回菜单；中间那几行按 ↑ 只该往上挪一行。
     */
    private boolean isFirstGridRow(View f) {
        if (f == null || recycler == null) return false;
        RecyclerView.LayoutManager anyLm = recycler.getLayoutManager();
        if (!(anyLm instanceof LinearLayoutManager)) return false;
        LinearLayoutManager lm = (LinearLayoutManager) anyLm;
        int first = lm.findFirstVisibleItemPosition();
        if (first == RecyclerView.NO_POSITION) first = 0;
        int rowStart = first - (first % SPAN);
        if (f == recycler) return lm.findViewByPosition(rowStart) != null;
        View item = recycler.findContainingItemView(f);
        if (item == null) return false;
        int pos = recycler.getChildAdapterPosition(item);
        if (pos < 0) return false;
        return pos >= rowStart && pos < rowStart + SPAN;
    }

    /** 把焦点放到顶部某个 Tab 上 */
    private void focusTab(int tabId) {
        TextView t = tabView(tabId);
        if (t != null) t.requestFocus();
    }

    /** 把焦点放到二级分区菜单「焦点停过的那一格」上（v3.0：不跟着选中走） */
    private void focusLiveChildTab() {
        int i = (liveChildFocusIdx >= 0 && liveChildFocusIdx < liveChildViews.size())
                ? liveChildFocusIdx : liveChildIdx;
        if (i >= 0 && i < liveChildViews.size()) {
            liveChildViews.get(i).requestFocus();
        } else if (!liveChildViews.isEmpty()) {
            liveChildViews.get(0).requestFocus();
        }
    }

    /** 把焦点放到网格第一可见行的第一格（菜单行按 ↓ 进列表就落这儿） */
    private void focusFirstGridItem() {
        if (recycler == null || adapter == null) return;
        if (emptyView != null && emptyView.getVisibility() == View.VISIBLE) {
            emptyView.requestFocus();
            return;
        }
        RecyclerView.LayoutManager anyLm = recycler.getLayoutManager();
        if (anyLm instanceof LinearLayoutManager) {
            LinearLayoutManager lm = (LinearLayoutManager) anyLm;
            int first = lm.findFirstVisibleItemPosition();
            if (first == RecyclerView.NO_POSITION) first = 0;
            int rowStart = first - (first % SPAN);
            View v = lm.findViewByPosition(rowStart);
            if (v != null) {
                v.requestFocus();
                return;
            }
        }
        if (recycler.getChildCount() > 0) recycler.getChildAt(0).requestFocus();
    }

    /** 当前焦点是不是在搜索二级菜单里 */
    private boolean inSearchTabs(View v) {
        while (v != null) {
            if (v == searchTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 焦点是不是在搜索排序行里 */
    private boolean inSearchOrderTabs(View v) {
        while (v != null) {
            if (v == searchSortTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 焦点是否在直播一级频道菜单里 */
    private boolean inLiveParentTabs(View v) {
        while (v != null) {
            if (v == liveTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 焦点是否在直播二级分区菜单里 */
    private boolean inLiveSubTabs(View v) {
        while (v != null) {
            if (v == liveSubTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** v2.7：手指 / 鼠标点一下，焦点跟到那个控件上（Tab、搜索、设置、头像、卡片都算） */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        boolean handled = super.dispatchTouchEvent(ev);
        if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
            float dx = ev.getX() - touchDownX;
            float dy = ev.getY() - touchDownY;
            // 拖动过（滚动列表）就不抢焦点，只有「点一下」才跟
            if (dx * dx + dy * dy <= 40f * 40f) {
                View target = TouchSupport.findFocusableUnder(
                        getWindow().getDecorView(), ev.getX(), ev.getY());
                if (target != null && target != getCurrentFocus()) target.requestFocusFromTouch();
            }
        } else if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchDownX = ev.getX();
            touchDownY = ev.getY();
            pendingFocusPos = -1;
        }
        return handled;
    }

    /** v2.7：鼠标滚轮 = 滚指针底下的列表 / 横向菜单行（手指拖动 RecyclerView 本身就能滚） */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (TouchSupport.handleWheel(this, ev, recycler)) return true;
        return super.dispatchGenericMotionEvent(ev);
    }

    /**
     * 搜索结果页上下键路由，焦点链：
     * 顶部 Tab ↓ → 二级菜单 ↓ → 排序行 ↓ → 列表；↑ 反向逐级回退。
     * 不拦截的话遥控器会直接跳到顶部 Tab 栏，二级菜单/排序行永远选不中。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean first = event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0;
        // 按了不是「下」的键：取消还没完成的平滑翻行接力，免得焦点被旧目标抢走
        if (first && event.getKeyCode() != KeyEvent.KEYCODE_DPAD_DOWN) {
            pendingFocusPos = -1;
        }
        // v2.7 + v2.8：顶栏按 ↓
        //   页面下面有菜单行（直播 / 排行榜 / 热门 / 搜索）→ 先落到一级菜单，再 ↓ 到二级菜单，再 ↓ 进列表
        //   没有菜单行（推荐 / 动态 / 历史 / 收藏 / 番剧 / 影视 …）→ 直接落到「正下方」那一列卡片
        if (first && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
            View topFocus = getCurrentFocus();
            if (inTopBar(topFocus) && !pageHasMenuRows() && focusGridUnderTopBar(topFocus)) return true;
        }
        // 镜像：网格第一行 ↑ 回到正上方的 Tab（有菜单行的页面仍先逐级回菜单）
        if (first && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
            View cur = getCurrentFocus();
            if (!pageHasMenuRows() && inGrid(cur) && isFirstGridRow(cur) && focusTopBarAboveCard(cur)) {
                return true;
            }
        }
        if (first && currentTab == TAB_LIVE
                && liveTabs != null && liveTabs.getVisibility() == View.VISIBLE
                && !liveParentViews.isEmpty()) {
            // 直播分区页焦点链：顶部 Tab ↓ → 一级频道 ↓ → 二级分区 ↓ → 列表；↑ 逐级反向
            View f = getCurrentFocus();
            boolean subVisible = liveSubTabs != null
                    && liveSubTabs.getVisibility() == View.VISIBLE && !liveChildViews.isEmpty();
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
                if (isFirstGridRow(f)) {            // 列表第一行 ↑ → 二级分区 → 一级频道
                    if (subVisible) focusLiveChildTab();
                    else focusLiveParentTab();
                    return true;
                }
                if (subVisible && inLiveSubTabs(f)) {
                    focusLiveParentTab();
                    return true;
                }
                if (inLiveParentTabs(f)) {          // 一级频道 ↑ → 顶部「直播」Tab
                    focusTab(TAB_LIVE);
                    return true;
                }
            } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (inTopBar(f)) {                   // 顶部 Tab ↓ → 一级频道
                    focusLiveParentTab();
                    return true;
                }
                if (inLiveParentTabs(f)) {           // 一级频道 ↓ → 二级分区（推荐没有二级就直接进列表）
                    if (subVisible) focusLiveChildTab();
                    else focusFirstGridItem();
                    return true;
                }
                if (subVisible && inLiveSubTabs(f)) { // 二级分区 ↓ → 列表第一行
                    focusFirstGridItem();
                    return true;
                }
            } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                    || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
                // 菜单行内的左右焦点移动手动路由（系统焦点搜索在动态标签上会静默失败）
                int delta = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
                if (inLiveParentTabs(f)) {
                    moveLiveFocus(liveParentViews, f, delta);
                    return true;
                }
                if (subVisible && inLiveSubTabs(f)) {
                    moveLiveFocus(liveChildViews, f, delta);
                    return true;
                }
            }
        }
        // 排行榜页焦点链：顶部Tab ↓ → 分类行 ↓ → 网格；↑ 反向；分类行内 ←→ 换榜
        if (first && rankTabs != null && rankTabs.getVisibility() == View.VISIBLE
                && rankTabViews != null && !rankTabViews.isEmpty()) {
            View f = getCurrentFocus();
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
                if (isFirstGridRow(f)) {             // 网格第一行 ↑ → 分类行（停在当前选中项上）
                    focusRankTab();
                    return true;
                }
                if (inRankTabs(f)) {                 // 分类行 ↑ → 顶部「排行」Tab
                    focusTab(TAB_RANK);
                    return true;
                }
            } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (inTopBar(f)) {                   // 顶部栏（Tab / 设置 / 头像）↓ → 分类行
                    focusRankTab();
                    return true;
                }
                if (inRankTabs(f)) {                 // 分类行 ↓ → 网格
                    focusFirstGridItem();
                    return true;
                }
            } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                    || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
                // 21 项一屏放不下，左右由我们手工路由并换榜（系统焦点搜索在动态标签上会静默失败）
                if (inRankTabs(f)) {
                    moveRankFocus(event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    return true;
                }
            }
        }
        // 热门页焦点链：顶部Tab ↓ → 二级菜单 ↓（每周必看再多一层期数行）→ 网格；↑ 反向
        if (first
                && hotTabs != null && hotTabs.getVisibility() == View.VISIBLE) {
            View f = getCurrentFocus();
            boolean weeklyRow = hotMode == HOT_WEEKLY && weeklyTabs != null
                    && weeklyTabs.getVisibility() == View.VISIBLE && !weeklyTabViews.isEmpty();
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
                // 网格第一行 ↑ → 期数行（每周必看）或二级菜单
                if (isFirstGridRow(f)) {
                    if (weeklyRow) focusWeeklyTab();
                    else focusHotTab();
                    return true;
                }
                // 期数行 ↑ → 二级菜单
                if (weeklyRow && inWeeklyTabs(f)) {
                    focusHotTab();
                    return true;
                }
                // 二级菜单 ↑ → 顶部「热门」Tab
                if (inHotTabs(f)) {
                    focusTab(TAB_HOT);
                    return true;
                }
            } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
                // 焦点落在 RecyclerView 本身时 ↓ 回菜单行（别让系统往下滚）
                if (f == recycler) {
                    if (weeklyRow) focusWeeklyTab();
                    else focusHotTab();
                    return true;
                }
                // 顶部 Tab ↓ → 二级菜单
                if (inTopBar(f)) {
                    focusHotTab();
                    return true;
                }
                // 二级菜单 ↓ → 期数行（每周必看）或网格
                if (inHotTabs(f)) {
                    if (weeklyRow) focusWeeklyTab();
                    else focusFirstGridItem();
                    return true;
                }
                // 期数行 ↓ → 网格
                if (weeklyRow && inWeeklyTabs(f)) {
                    focusFirstGridItem();
                    return true;
                }
            } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                    || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
                int delta = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
                // 期数行 24 项，左右手工路由并换期（停手 400ms 才真正拉数据）
                if (weeklyRow && inWeeklyTabs(f)) {
                    moveWeeklyFocus(delta);
                    return true;
                }
                // 二级菜单只有两格，左右手工互切（v2.8：焦点过去就切，确定键也认）
                if (inHotTabs(f)) {
                    TextView target = f == hotVideoTab ? hotWeeklyTab : hotVideoTab;
                    if (target != null) target.requestFocus();
                    return true;
                }
            }
        }
        if (first
                && searchTabs != null && searchTabs.getVisibility() == View.VISIBLE
                && searchTabViews != null) {
            View f = getCurrentFocus();
            boolean sortVisible = searchSortTabs != null
                    && searchSortTabs.getVisibility() == View.VISIBLE;
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
                // 列表第一行 ↑ → 排序行（没有排序行就回二级菜单）
                if (isFirstGridRow(f)) {
                    if (sortVisible) searchOrderViews[searchOrder].requestFocus();
                    else searchTabViews[searchType].requestFocus();
                    return true;
                }
                // 排序行 ↑ → 二级菜单
                if (sortVisible && inSearchOrderTabs(f)) {
                    searchTabViews[searchType].requestFocus();
                    return true;
                }
                // 二级菜单 ↑ → 顶部 Tab
                if (inSearchTabs(f)) {
                    focusTab(currentTab);
                    return true;
                }
            } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
                // 焦点落在 RecyclerView 本身（搜索刚回来时常发生）↓ → 二级菜单
                if (f == recycler) {
                    searchTabViews[searchType].requestFocus();
                    return true;
                }
                // 顶部 Tab ↓ → 二级菜单
                if (inTopBar(f)) {
                    searchTabViews[searchType].requestFocus();
                    return true;
                }
                // 二级菜单 ↓ → 排序行（没有排序行就回网格）
                if (inSearchTabs(f)) {
                    if (sortVisible) searchOrderViews[searchOrder].requestFocus();
                    else focusFirstGridItem();
                    return true;
                }
                // 排序行 ↓ → 网格
                if (sortVisible && inSearchOrderTabs(f)) {
                    focusFirstGridItem();
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /** 切换搜索排序：清空列表重新从第 1 页拉 */
    private void selectSearchOrder(int so) {
        if (so == searchOrder) return;
        searchOrder = so;
        updateSearchOrderStyle();
        reloadSearchList(false);
        if (!menuSelectFromFocus) {
            Toast.makeText(this, "排序：" + SEARCH_ORDER_NAMES[so], Toast.LENGTH_SHORT).show();
        }
    }

    /** 排序行选中态：选中的粉色加粗，其余半透明 */
    private void updateSearchOrderStyle() {
        if (searchOrderViews == null) return;
        for (int i = 0; i < searchOrderViews.length; i++) {
            if (searchOrderViews[i] == null) continue;
            boolean on = i == searchOrder;
            searchOrderViews[i].setSelected(on);
            searchOrderViews[i].setAlpha(on ? 1.0f : 0.6f);
            searchOrderViews[i].setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
        }
    }

    // ================= 排行榜分类菜单 =================

    /** 一次性生成 21 个分类标签（数据是写死的，不用等接口） */
    private void renderRankTabs() {
        if (rankTabs == null) return;
        rankTabs.removeAllViews();
        rankTabViews.clear();
        for (int i = 0; i < RANK_NAMES.length; i++) {
            final int idx = i;
            TextView tv = new TextView(this);
            tv.setText(RANK_NAMES[i]);
            applySubTabStyle(tv, i == rankIdx);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectRank(idx);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    new FocusEffect().onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        scrollRankIntoView(v);
                        scheduleMenuSelect(MENU_RANK, idx);   // v2.8：焦点到哪就换哪个榜
                    }
                }
            });
            rankTabs.addView(tv);
            rankTabViews.add(tv);
        }
    }

    /** 点分类：换榜 + 重拉第一页（同 Tab 内切换，不能被 loadingTab 挡掉） */
    private void selectRank(int idx) {
        if (idx < 0 || idx >= RANK_NAMES.length) return;
        boolean changed = idx != rankIdx;
        rankIdx = idx;
        rankSeq++;               // 让在飞的旧分类结果作废
        if (recycler != null) recycler.removeCallbacks(rankReloadTask);  // 取消等着的那次
        updateRankTabStyle();
        if (loadingTab == TAB_RANK) loadingTab = -1;
        reloadRankList();
        if (changed) {
            if (!menuSelectFromFocus) {
                Toast.makeText(this, "排行榜：" + RANK_NAMES[idx], Toast.LENGTH_SHORT).show();
            }
        }
    }

    /** 排行榜列表重新拉第 1 页（切分类用） */
    private void reloadRankList() {
        listSeq++;
        loadingTab = -1;
        adapter.clear();
        pageNo = 1;
        hasMore = true;
        firstLoad = true;
        hideEmpty();
        loadMore();
        // 数据回来后由 loadMore 的 onSuccess 决定要不要把焦点落到第一格：
        // 焦点还在分类行上时不抢，按 ↓ 自己进网格。
    }

    /**
     * 遥控器连按 → 分类变、但先不发请求：停手 400ms 才真正拉。
     * 否则从「全站」一路往右走到「综艺」会连发 20 个请求，容易被接口限流（实测连发会 404）。
     */
    private void scheduleRankReload() {
        if (recycler == null) return;
        recycler.removeCallbacks(rankReloadTask);
        recycler.postDelayed(rankReloadTask, 400);
    }

    /** 分类选中态：选中的粉色，其余半透明（和影视二级菜单同款） */
    private void updateRankTabStyle() {
        if (rankTabViews == null) return;
        for (int i = 0; i < rankTabViews.size(); i++) {
            TextView tv = rankTabViews.get(i);
            if (tv == null) continue;
            boolean on = i == rankIdx;
            tv.setSelected(on);
            tv.setAlpha(on ? 1.0f : 0.6f);
            tv.setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
        }
    }

    private boolean inRankTabs(View v) {
        while (v != null) {
            if (v == rankTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 分类行内左右移动焦点；越界不动，目标自动滚进可视区 */
    private void moveRankFocus(int delta) {
        int idx = rankIdx + delta;
        if (idx < 0 || idx >= rankTabViews.size()) return;
        rankIdx = idx;                    // 焦点走到哪，走的就是哪个榜
        rankSeq++;                        // 在飞的旧分类结果立刻作废
        updateRankTabStyle();
        rankTabViews.get(idx).requestFocus();
        scheduleRankReload();             // 连按不连发，停手才拉
    }

    /** 把焦点放到当前选中的分类上 */
    private void focusRankTab() {
        if (rankIdx >= 0 && rankIdx < rankTabViews.size()) {
            rankTabViews.get(rankIdx).requestFocus();
        } else if (rankTabs != null && rankTabs.getChildCount() > 0) {
            rankTabs.getChildAt(0).requestFocus();
        }
    }

    /** 让某个分类标签滚进可视范围（21 项一屏放不下，靠遥控器走） */
    private void scrollRankIntoView(View v) {
        View sc = findViewById(R.id.rank_tabs_scroll);
        if (!(sc instanceof android.widget.HorizontalScrollView) || v == null) return;
        android.widget.HorizontalScrollView hs = (android.widget.HorizontalScrollView) sc;
        int left = v.getLeft() - dp2(24);
        int right = v.getRight() + dp2(24);
        int viewLeft = hs.getScrollX();
        int viewRight = viewLeft + hs.getWidth();
        if (left < viewLeft) {
            hs.smoothScrollTo(Math.max(0, left), 0);
        } else if (right > viewRight) {
            hs.smoothScrollTo(Math.max(0, right - hs.getWidth()), 0);
        }
    }

    // ================= 热门：热门视频 / 每周必看（2.4） =================

    /** 当前选中的期号；期数还没拉回来时返回 0，loadMore 会退回普通热门 */
    private int weeklyNumber() {
        if (weeklySeries == null || weeklySeries.isEmpty()) return 0;
        if (weeklyIdx < 0 || weeklyIdx >= weeklySeries.size()) return 0;
        return weeklySeries.get(weeklyIdx).number;
    }

    /** 点二级菜单：切「热门视频」/「每周必看」 */
    private void selectHotMode(int m) {
        if (m == hotMode) return;
        hotMode = m;
        hotSeq++;                                  // 在飞的旧结果作废
        if (recycler != null) recycler.removeCallbacks(weeklyReloadTask);
        updateHotTabStyle();
        boolean weekly = m == HOT_WEEKLY;
        if (weeklyTabs != null) weeklyTabs.setVisibility(weekly ? View.VISIBLE : View.GONE);
        View weeklyScroll = findViewById(R.id.weekly_tabs_scroll);
        if (weeklyScroll != null) weeklyScroll.setVisibility(weekly ? View.VISIBLE : View.GONE);
        if (weekly) loadWeeklySeries();            // 有缓存就直接渲染，不再请求
        // 期数还没到就先显示「加载中」，别先闪一屏热门视频；到了再由 onSuccess 重拉
        if (!weekly || weeklySeries != null) reloadHotList();
        else showEmpty(getString(R.string.loading));
        if (!menuSelectFromFocus) {
            Toast.makeText(this, weekly ? "每周必看" : "热门视频", Toast.LENGTH_SHORT).show();
        }
    }

    /** 热门列表重新拉第 1 页（换模式、换期共用） */
    private void reloadHotList() {
        if (currentTab != TAB_HOT) return;
        listSeq++;
        loadingTab = -1;
        adapter.clear();
        pageNo = 1;
        hasMore = true;
        firstLoad = true;
        hideEmpty();
        loadMore();
        // 焦点还在菜单行上时不抢，按 ↓ 自己进网格
    }

    /** 期数列表只拉一次，之后缓存在内存里；切 Tab 不会重复请求 */
    private void loadWeeklySeries() {
        if (weeklySeries != null) {
            renderWeeklyTabs();
            return;
        }
        Async.go(new Async.Task<List<BiliApi.Series>>() {
            @Override
            public List<BiliApi.Series> run() throws Exception {
                return BiliApi.popularSeriesList();
            }
        }, new Async.Callback<List<BiliApi.Series>>() {
            @Override
            public void onSuccess(List<BiliApi.Series> list) {
                weeklySeries = list == null ? new ArrayList<BiliApi.Series>() : list;
                if (weeklySeries.isEmpty()) {
                    Toast.makeText(MainActivity.this, "每周必看期数获取失败", Toast.LENGTH_SHORT).show();
                    // 退回普通热门，别让整页停在空白
                    hotMode = HOT_VIDEO;
                    hotSeq++;
                    updateHotTabStyle();
                    if (weeklyTabs != null) weeklyTabs.setVisibility(View.GONE);
                    View ws = findViewById(R.id.weekly_tabs_scroll);
                    if (ws != null) ws.setVisibility(View.GONE);
                    reloadHotList();
                    return;
                }
                android.util.Log.i("BiliTV", "weekly series n=" + weeklySeries.size()
                        + " first=" + weeklySeries.get(0).name);
                renderWeeklyTabs();
                // 期数回来之前不知道拉哪一期，这里补一次
                if (currentTab == TAB_HOT && hotMode == HOT_WEEKLY) reloadHotList();
            }

            @Override
            public void onError(Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                Toast.makeText(MainActivity.this, "每周必看：" + msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 期数行：只铺最新 WEEKLY_MAX 期（接口一共 402 期，遥控器走不完） */
    private void renderWeeklyTabs() {
        if (weeklyTabs == null) return;
        weeklyTabs.removeAllViews();
        weeklyTabViews.clear();
        if (weeklySeries == null || weeklySeries.isEmpty()) return;
        int n = Math.min(weeklySeries.size(), WEEKLY_MAX);
        for (int i = 0; i < n; i++) {
            final int idx = i;
            BiliApi.Series s = weeklySeries.get(i);
            TextView tv = new TextView(this);
            tv.setText("第" + s.number + "期");
            applySubTabStyle(tv, i == weeklyIdx);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectWeekly(idx);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    new FocusEffect().onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        scrollWeeklyIntoView(v);
                        scheduleMenuSelect(MENU_WEEKLY, idx);   // v2.8：焦点到哪期就换哪期
                    }
                }
            });
            weeklyTabs.addView(tv);
            weeklyTabViews.add(tv);
        }
        updateWeeklyTabStyle();
    }

    /** 点某一期：换期 + 重拉第一页 */
    private void selectWeekly(int idx) {
        if (weeklySeries == null || idx < 0 || idx >= weeklySeries.size()) return;
        if (idx == weeklyIdx) return;
        weeklyIdx = idx;
        hotSeq++;
        if (recycler != null) recycler.removeCallbacks(weeklyReloadTask);
        updateWeeklyTabStyle();
        reloadHotList();
        BiliApi.Series s = weeklySeries.get(idx);
        if (!menuSelectFromFocus) {
            Toast.makeText(this, "第" + s.number + "期 " + s.subject, Toast.LENGTH_SHORT).show();
        }
    }

    /** 期数行连按时延后发请求（400ms，照排行榜分类行的做法） */
    private void scheduleWeeklyReload() {
        if (recycler == null) return;
        recycler.removeCallbacks(weeklyReloadTask);
        recycler.postDelayed(weeklyReloadTask, 400);
    }

    /** 二级菜单选中态：选中粉色加粗，其余半透明 */
    private void updateHotTabStyle() {
        if (hotVideoTab == null || hotWeeklyTab == null) return;
        hotVideoTab.setSelected(hotMode == HOT_VIDEO);
        hotVideoTab.setAlpha(hotMode == HOT_VIDEO ? 1.0f : 0.6f);
        hotVideoTab.setTextColor(hotMode == HOT_VIDEO ? 0xFFFF9EC4 : 0xFFEDEDED);
        hotWeeklyTab.setSelected(hotMode == HOT_WEEKLY);
        hotWeeklyTab.setAlpha(hotMode == HOT_WEEKLY ? 1.0f : 0.6f);
        hotWeeklyTab.setTextColor(hotMode == HOT_WEEKLY ? 0xFFFF9EC4 : 0xFFEDEDED);
    }

    /** 期数选中态 */
    private void updateWeeklyTabStyle() {
        for (int i = 0; i < weeklyTabViews.size(); i++) {
            TextView tv = weeklyTabViews.get(i);
            if (tv == null) continue;
            boolean on = i == weeklyIdx;
            tv.setSelected(on);
            tv.setAlpha(on ? 1.0f : 0.6f);
            tv.setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
        }
    }

    private boolean inHotTabs(View v) {
        return v != null && hotTabs != null && v.getParent() == hotTabs;
    }

    private boolean inWeeklyTabs(View v) {
        while (v != null) {
            if (v == weeklyTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 期数行内左右移动焦点；越界不动 */
    private void moveWeeklyFocus(int delta) {
        int idx = weeklyIdx + delta;
        if (idx < 0 || idx >= weeklyTabViews.size()) return;
        weeklyIdx = idx;
        hotSeq++;                                  // 在飞的旧期结果立刻作废
        updateWeeklyTabStyle();
        weeklyTabViews.get(idx).requestFocus();
        scheduleWeeklyReload();                    // 连按不连发，停手才拉
    }

    /** 把焦点放到当前选中的期上 */
    private void focusWeeklyTab() {
        if (weeklyIdx >= 0 && weeklyIdx < weeklyTabViews.size()) {
            weeklyTabViews.get(weeklyIdx).requestFocus();
        } else if (weeklyTabs != null && weeklyTabs.getChildCount() > 0) {
            weeklyTabs.getChildAt(0).requestFocus();
        }
    }

    /** 把焦点放到二级菜单当前项上 */
    private void focusHotTab() {
        TextView t = hotMode == HOT_WEEKLY ? hotWeeklyTab : hotVideoTab;
        if (t != null) t.requestFocus();
    }

    /** 期数标签滚进可视范围 */
    private void scrollWeeklyIntoView(View v) {
        View sc = findViewById(R.id.weekly_tabs_scroll);
        if (!(sc instanceof android.widget.HorizontalScrollView) || v == null) return;
        android.widget.HorizontalScrollView hs = (android.widget.HorizontalScrollView) sc;
        int left = v.getLeft() - dp2(24);
        int right = v.getRight() + dp2(24);
        int viewLeft = hs.getScrollX();
        int viewRight = viewLeft + hs.getWidth();
        if (left < viewLeft) {
            hs.smoothScrollTo(Math.max(0, left), 0);
        } else if (right > viewRight) {
            hs.smoothScrollTo(Math.max(0, right - hs.getWidth()), 0);
        }
    }

    // ================= 直播分区 =================

    /** 首次进直播 Tab 拉分区树，渲染一级菜单（推荐 + 各频道） */
    private void loadLiveAreas() {
        Async.go(new Async.Task<List<BiliApi.LiveArea>>() {
            @Override
            public List<BiliApi.LiveArea> run() throws Exception {
                return BiliApi.liveAreaList();
            }
        }, new Async.Callback<List<BiliApi.LiveArea>>() {
            @Override
            public void onSuccess(List<BiliApi.LiveArea> areas) {
                if (destroyedMain) return;
                liveAreas = areas == null ? new ArrayList<BiliApi.LiveArea>() : areas;
                android.util.Log.i("BiliTV", "liveAreas loaded n=" + liveAreas.size()
                        + " thread=" + Thread.currentThread().getName());
                renderLiveParentTabs();
                renderLiveSubTabs();
            }

            @Override
            public void onError(Exception e) {
                // 失败要把标记放回去，否则「直播分区」这一栏永远空着，只能重启 App
                liveAreasLoaded = false;
                Toast.makeText(MainActivity.this, "分区列表获取失败", Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 一级菜单：第一项「推荐」（原有推荐流），后面是各频道 */
    private void renderLiveParentTabs() {
        if (liveTabs == null) return;
        android.util.Log.i("BiliTV", "renderLiveParent n=" + (liveAreas.size() + 1)
                + " vis=" + liveTabs.getVisibility() + " thread=" + Thread.currentThread().getName());
        liveTabs.removeAllViews();
        liveParentViews.clear();
        String[] names = new String[liveAreas.size() + 1];
        names[0] = "推荐";
        for (int i = 0; i < liveAreas.size(); i++) names[i + 1] = liveAreas.get(i).name;
        for (int i = 0; i < names.length; i++) {
            final int idx = i - 1;      // 0 = 推荐 = liveParentIdx -1
            TextView tv = new TextView(this);
            tv.setText(names[i]);
            applySubTabStyle(tv, liveParentIdx == idx);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectLiveParent(idx);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    new FocusEffect().onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        liveParentFocusIdx = idx;
                        scrollLiveIntoView(R.id.live_tabs_scroll, v);   // v3.0：只跟焦点滚，不刷列表
                    }
                }
            });
            tv.setPadding(tv.getPaddingLeft(), dp2(6), tv.getPaddingRight(), dp2(6));
            liveTabs.addView(tv);
            liveParentViews.add(tv);
        }
        android.util.Log.i("BiliTV", "renderLiveParent children=" + liveTabs.getChildCount());
    }

    /** 二级菜单：「全部」+ 该频道下的二级分区 */
    private void renderLiveSubTabs() {
        if (liveSubTabs == null) return;
        liveSubTabs.removeAllViews();
        liveChildViews.clear();
        if (liveParentIdx < 0 || liveParentIdx >= liveAreas.size()) return;
        BiliApi.LiveArea parent = liveAreas.get(liveParentIdx);
        String[] names = new String[parent.children.size() + 1];
        names[0] = "全部";
        for (int i = 0; i < parent.children.size(); i++) names[i + 1] = parent.children.get(i).name;
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView tv = new TextView(this);
            tv.setText(names[i]);
            applySubTabStyle(tv, liveChildIdx == idx);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectLiveChild(idx);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    new FocusEffect().onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        liveChildFocusIdx = idx;
                        scrollLiveIntoView(R.id.live_sub_tabs_scroll, v);   // v3.0：只跟焦点滚，不刷列表
                    }
                }
            });
            liveSubTabs.addView(tv);
            liveChildViews.add(tv);
        }
    }

    /** 二级菜单标签样式（跟搜索二级菜单同款，选中粉色） */
    private void applySubTabStyle(TextView tv, boolean on) {
        android.util.TypedValue sp17 = new android.util.TypedValue();
        tv.setTextSize(17);
        tv.setPadding(dp2(16), dp2(7), dp2(16), dp2(7));
        tv.setMaxLines(1);
        tv.setSingleLine(true);
        tv.setBackgroundResource(R.drawable.bg_tab);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(false);
        tv.setSelected(on);
        tv.setAlpha(on ? 1.0f : 0.6f);
        tv.setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
    }

    private int dp2(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 菜单行内左右移动焦点；目标越界不动 */
    private void moveLiveFocus(List<TextView> views, View current, int delta) {
        int idx = views.indexOf(current);
        if (idx < 0) return;
        int target = idx + delta;
        if (target < 0 || target >= views.size()) return;
        views.get(target).requestFocus();
    }

    /** 把焦点放到一级菜单焦点所在的那一格（v3.0：焦点不再等于选中，回来按焦点格恢复） */
    private void focusLiveParentTab() {
        int i = (liveParentFocusIdx >= 0 ? liveParentFocusIdx : liveParentIdx) + 1;
        if (i < 0) i = liveParentIdx + 1;
        if (i >= 0 && i < liveParentViews.size()) {
            liveParentViews.get(i).requestFocus();
        } else if (liveTabs != null && liveTabs.getChildCount() > 0) {
            liveTabs.getChildAt(0).requestFocus();
        }
    }

    /**
     * 换一级频道（v2.8：焦点滑过去就换，按确定键也换）。
     * 焦点原样留在菜单行上——用户是「在菜单里逛」，不该被丢进下面的列表。
     */
    private void selectLiveParent(int idx) {
        if (idx == liveParentIdx) return;
        boolean keepFocus = inLiveParentTabs(getCurrentFocus());
        liveParentIdx = idx;
        liveChildIdx = 0;
        liveChildFocusIdx = 0;
        liveParentFocusIdx = idx;
        View parentScroll = findViewById(R.id.live_tabs_scroll);
        int keepScrollX = parentScroll == null ? 0 : parentScroll.getScrollX();
        suppressMenuFocus = true;
        try {
            renderLiveParentTabs();
            renderLiveSubTabs();
        } finally {
            suppressMenuFocus = false;
        }
        // 重建后横向滚动会被冲回 0，按原位置放回去，别让整行「刷」一下跳到最左
        if (parentScroll != null) parentScroll.scrollTo(keepScrollX, 0);
        View liveSubScroll = findViewById(R.id.live_sub_tabs_scroll);
        if (liveSubScroll != null) {
            liveSubScroll.setVisibility(idx >= 0 ? View.VISIBLE : View.GONE);
        }
        if (liveSubTabs != null) {
            liveSubTabs.setVisibility(idx >= 0 ? View.VISIBLE : View.GONE);
        }
        reloadSearchList(false);
        // 重建过菜单行，焦点会掉到窗口默认位置，放回原来那一格
        if (keepFocus) {
            int i = idx + 1;
            if (i >= 0 && i < liveParentViews.size()) liveParentViews.get(i).requestFocus();
        }
    }

    private void selectLiveChild(int idx) {
        if (liveParentIdx < 0 || idx == liveChildIdx) return;
        liveChildIdx = idx;
        liveChildFocusIdx = idx;
        updateLiveTabStyles();
        reloadSearchList(false);
    }

    /** 只改一二级菜单的选中样式，不重建行（重建会把横向滚动和焦点一起冲掉） */
    private void updateLiveTabStyles() {
        for (int i = 0; i < liveParentViews.size(); i++)
            applySubTabStyle(liveParentViews.get(i), liveParentIdx == i - 1);
        for (int i = 0; i < liveChildViews.size(); i++)
            applySubTabStyle(liveChildViews.get(i), liveChildIdx == i);
    }

    /** 横向菜单行：让拿到焦点的那一格滚进可视范围，且与左右边缘始终保持一格距离（v3.0） */
    private void scrollLiveIntoView(int scrollId, View v) {
        View sc = findViewById(scrollId);
        if (!(sc instanceof android.widget.HorizontalScrollView) || v == null) return;
        android.widget.HorizontalScrollView hs = (android.widget.HorizontalScrollView) sc;
        int width = hs.getWidth();
        if (width <= 0) return;
        int margin = Math.max(dp2(24), v.getWidth());   // 预滚一格，焦点永远差一个 tab 到边
        int left = v.getLeft() - margin;
        int right = v.getRight() + margin;
        int viewLeft = hs.getScrollX();
        int viewRight = viewLeft + width;
        if (left < viewLeft) {
            hs.smoothScrollTo(Math.max(0, left), 0);
        } else if (right > viewRight) {
            hs.smoothScrollTo(Math.max(0, right - width), 0);
        }
    }

    /**
     * 直播分区 / 搜索分类 / 搜索排序共用：清空列表，从第 1 页重拉。
     * moveFocus=false：不是遥控器点（比如「切直播 Tab 时 liveAreasLoaded 刚好还在飞」）时
     * 别抢焦点，等用户自己按方向键；二级菜单被重建时（liveParentTabs 被 removeAllViews）
     * 焦点是会掉到窗口默认位置，所以用户主动切换时仍然要把它交给列表第一格。
     */
    private void reloadSearchList(boolean moveFocus) {
        listSeq++;               // 同 Tab 换分类 / 排序 / 频道：在飞的旧请求作废
        loadingTab = -1;
        adapter.clear();
        pageNo = 1;
        hasMore = true;
        firstLoad = true;
        hideEmpty();
        loadMore();
        if (!moveFocus) return;
        recycler.post(new Runnable() {
            @Override
            public void run() {
                if (recycler.getChildCount() > 0) recycler.getChildAt(0).requestFocus();
            }
        });
    }

    /** 切换搜索结果的二级分类：清空列表重新从第 1 页拉 */
    private void selectSearchType(int st) {
        if (st == searchType) return;
        searchType = st;
        updateSearchTabStyle();
        // 和 selectRank / reloadHotList / reloadSearchList 同一套：作废旧请求并清 loadingTab，
        // 以前这里不清，旧请求在飞时切分类会卡住新请求、旧结果回来还会覆盖新列表
        reloadSearchList(!menuSelectFromFocus);   // v2.8：焦点滑过菜单时不抢列表焦点
    }

    /** 二级菜单选中态：选中的粉色加粗，其余半透明 */
    private void updateSearchTabStyle() {
        if (searchTabViews == null) return;
        for (int i = 0; i < searchTabViews.length; i++) {
            if (searchTabViews[i] == null) continue;
            boolean on = i == searchType;
            searchTabViews[i].setSelected(on);
            searchTabViews[i].setAlpha(on ? 1.0f : 0.6f);
            searchTabViews[i].setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
        }
    }

    /** 按逻辑 Tab id 拿到对应的标签控件（显示顺序和 id 不再一致） */
    private TextView tabView(int id) {
        for (int i = 0; i < TAB_IDS.length; i++) {
            if (TAB_IDS[i] == id) return tabs[i];
        }
        return null;
    }

    /**
     * @param force 已处于该 Tab 时也强制重载（点当前 Tab 刷新用）
     */
    private void switchTab(int idx, boolean focusList, boolean force) {
        if (idx == currentTab && !force) return;
        // 切 Tab / 点当前 Tab 刷新：上一个请求还在飞的整份作废（listSeq 对不上直接丢弃），
        // loadingTab 一并复位；否则点当前 Tab 时 loadMore() 会被 loadingTab == currentTab 直接挡掉
        listSeq++;
        loadingTab = -1;
        pendingFocusPos = -1;
        pendingDownAfterLoad = false;
        currentTab = idx;
        // v2.8：上一个页面的菜单还排着一次「焦点选中」的话作废，别让旧菜单把新页面刷了
        cancelMenuSelect();
        // 二级菜单只在搜索结果页出现
        boolean showSub = idx == TAB_SEARCH && !TextUtils.isEmpty(keyword);
        boolean showLive = idx == TAB_LIVE;
        boolean showRank = idx == TAB_RANK;
        boolean showHot = idx == TAB_HOT;
        boolean showWeekly = showHot && hotMode == HOT_WEEKLY;
        if (searchTabs != null) searchTabs.setVisibility(showSub ? View.VISIBLE : View.GONE);
        if (searchSortTabs != null) searchSortTabs.setVisibility(showSub ? View.VISIBLE : View.GONE);
        // 热门的二级菜单行 + 每周必看期数行（外层 HorizontalScrollView 也要显隐）
        if (hotTabs != null) hotTabs.setVisibility(showHot ? View.VISIBLE : View.GONE);
        if (weeklyTabs != null) weeklyTabs.setVisibility(showWeekly ? View.VISIBLE : View.GONE);
        View weeklyScroll = findViewById(R.id.weekly_tabs_scroll);
        if (weeklyScroll != null) weeklyScroll.setVisibility(showWeekly ? View.VISIBLE : View.GONE);
        if (!showHot && recycler != null) {
            recycler.removeCallbacks(weeklyReloadTask);   // 走了就别等那次延迟的请求
        }
        // 排行榜分类行（外层 HorizontalScrollView 也要显隐，否则内层 VISIBLE 也看不见）
        if (rankTabs != null) rankTabs.setVisibility(showRank ? View.VISIBLE : View.GONE);
        View rankScroll = findViewById(R.id.rank_tabs_scroll);
        if (rankScroll != null) rankScroll.setVisibility(showRank ? View.VISIBLE : View.GONE);
        if (!showRank && recycler != null) {
            recycler.removeCallbacks(rankReloadTask);   // 走了就别等那次延迟的请求
        }
        // 外层 scroll 容器也要跟着显隐（XML 初始都是 gone），否则内层 VISIBLE 也看不见
        if (liveTabs != null) liveTabs.setVisibility(showLive ? View.VISIBLE : View.GONE);
        View liveScroll = findViewById(R.id.live_tabs_scroll);
        if (liveScroll != null) liveScroll.setVisibility(showLive ? View.VISIBLE : View.GONE);
        View liveSubScroll = findViewById(R.id.live_sub_tabs_scroll);
        if (liveSubScroll != null) {
            liveSubScroll.setVisibility(showLive && liveParentIdx >= 0
                    ? View.VISIBLE : View.GONE);
        }
        if (liveSubTabs != null) {
            liveSubTabs.setVisibility(showLive && liveParentIdx >= 0 ? View.VISIBLE : View.GONE);
        }
        if (showLive && !liveAreasLoaded) {
            liveAreasLoaded = true;
            loadLiveAreas();
        }
        for (int i = 0; i < tabs.length; i++) {
            boolean on = TAB_IDS[i] == idx;
            tabs[i].setSelected(on);
            tabs[i].setAlpha(on ? 1.0f : 0.55f);
        }

        // 动态只展示投稿视频，用网格卡片布局
        // v3.2.1：GridLayoutManager 只在第一次切 Tab 时创建，复用同一个实例，
        // 不再每切一次 Tab 就 new 一个（省掉重新布局 + 焦点状态重建的开销）；
        // 换 Tab 需要回到列表顶部，用 scrollToPosition(0) 显式复位。
        if (!(recycler.getLayoutManager() instanceof GridLayoutManager)) {
            recycler.setLayoutManager(new GridLayoutManager(this, SPAN));
        } else {
            recycler.scrollToPosition(0);
        }

        adapter.clear();
        adapter.setDynamicMode(false);
        pageNo = 1;
        dynOffset = "";
        hisMax = 0;
        hisViewAt = 0;
        hisBusiness = "";
        hasMore = true;
        firstLoad = true;
        if (idx == TAB_DYNAMIC && !Sp.isLogin()) {
            showEmpty(getString(R.string.not_login) + "，按确定键登录");
            emptyView.requestFocus();
            return;
        }
        if (idx == TAB_FOLLOW && !Sp.isLogin()) {
            showEmpty("关注开播需要登录，按确定键登录");
            emptyView.requestFocus();
            return;
        }
        if (idx == TAB_HISTORY && !Sp.isLogin()) {
            showEmpty(getString(R.string.history_need_login));
            emptyView.requestFocus();
            return;
        }
        if (idx == TAB_SEARCH) {
            if (TextUtils.isEmpty(keyword)) {
                showEmpty(getString(R.string.search_hint));
                emptyView.requestFocus();
                return;
            }
            // 标签上保持放大镜图标，不把关键词显示到 UI 上
        }
        if (idx == TAB_FAV) {
            if (!Sp.isLogin()) {
                showEmpty("收藏需要登录，按确定键登录");
                emptyView.requestFocus();
                return;
            }
            // 收藏夹是一整份列表，没有分页，别让滚动监听再往下翻
            hasMore = false;
            loadFavFolders(focusList);
            return;
        }

        loadMore();
        if (focusList) {
            recycler.post(new Runnable() {
                @Override
                public void run() {
                    focusFirstItem();
                }
            });
        }
    }

    /**
     * 收藏 Tab：拉登录账号的收藏夹列表（自己创建的 + 收藏别人的，接口一次给全）。
     * created 列表本身不带封面，补贴前 16 个的封面（够铺 4 列 4 行，一般一屏看完）。
     */
    private void loadFavFolders(final boolean focusList) {
        if (loadingTab == TAB_FAV) return;
        loadingTab = TAB_FAV;
        showEmpty(getString(R.string.loading));

        Async.go(new Async.Task<List<BiliApi.FavFolder>>() {
            @Override
            public List<BiliApi.FavFolder> run() throws Exception {
                List<BiliApi.FavFolder> fs = BiliApi.favFolders();
                int n = Math.min(fs.size(), 16);
                for (int i = 0; i < n; i++) {
                    BiliApi.FavFolder f = fs.get(i);
                    if (TextUtils.isEmpty(f.cover)) f.cover = BiliApi.favFolderCover(f.id);
                }
                return fs;
            }
        }, new Async.Callback<List<BiliApi.FavFolder>>() {
            @Override
            public void onSuccess(List<BiliApi.FavFolder> fs) {
                if (destroyedMain) return;
                if (loadingTab == TAB_FAV) loadingTab = -1;
                if (currentTab != TAB_FAV) return;
                List<CardItem> items = new ArrayList<>();
                for (BiliApi.FavFolder f : fs) {
                    CardItem c = new CardItem();
                    c.type = CardItem.TYPE_FOLDER;
                    c.mediaId = f.id;
                    c.title = f.title;
                    c.cover = f.cover;
                    c.priv = f.priv;
                    // 作者位：别人的收藏夹标出收藏者，自己的留空
                    c.author = f.mine ? "" : ("@" + (f.upperName == null ? "" : f.upperName));
                    // 时长位拿来显示视频数
                    c.badge = f.mediaCount + " 个视频";
                    if (!f.mine) c.corner = "收藏";
                    else if (f.priv) c.corner = "私密";
                    items.add(c);
                }
                if (items.isEmpty()) {
                    showEmpty("还没有收藏夹");
                    emptyView.requestFocus();
                    return;
                }
                hideEmpty();
                adapter.addAll(items);
                firstLoad = false;
                if (focusList) {
                    recycler.post(new Runnable() {
                        @Override
                        public void run() {
                            focusFirstItem();
                        }
                    });
                }
            }

            @Override
            public void onError(Exception e) {
                if (destroyedMain) return;
                if (loadingTab == TAB_FAV) loadingTab = -1;
                if (currentTab != TAB_FAV) return;
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                showEmpty(getString(R.string.load_failed) + "\n" + msg);
                emptyView.requestFocus();
            }
        });
    }

    private void loadMore() {
        if (currentTab == TAB_FAV) return;   // 收藏走 loadFavFolders()
        if (loadingTab == currentTab || !hasMore) return;
        loadingTab = currentTab;
        if (firstLoad) {
            showEmpty(getString(R.string.loading));
        }

        final int tab = currentTab;
        final int pn = pageNo;
        final String offset = dynOffset;
        final long hMax = hisMax;
        final long hViewAt = hisViewAt;
        final String hBiz = hisBusiness;
        // 列表代际：切 Tab / 换分类 / 换排序 / 换频道后，旧请求回来对不上就整份丢弃
        final int lSeq = listSeq;
        // 直播频道 / 分区、搜索条件也在发起请求时锁定，后台线程不再直接读会被主线程改的字段
        final int lParentIdx = liveParentIdx;
        final int lChildIdx = liveChildIdx;
        final List<BiliApi.LiveArea> lAreas = liveAreas;
        final String sKeyword = keyword;
        final int sType = searchType;
        final int sOrder = searchOrder;
        // 热门：模式（热门视频 / 每周必看）和期号在发起请求时锁定
        final int hMode = hotMode;
        final int hSeq = hotSeq;
        final int hNumber = weeklyNumber();
        // 排行榜：名额 + 分类序号在发起请求时锁定，回来时对不上就丢弃
        final int rSeq = rankSeq;
        final int rIdx = rankIdx;
        final int rKind = (rIdx >= 0 && rIdx < RANK_KIND.length) ? RANK_KIND[rIdx] : 0;
        final int rVal = (rIdx >= 0 && rIdx < RANK_VALUE.length) ? RANK_VALUE[rIdx] : 0;
        final String rLabel = (rIdx >= 0 && rIdx < RANK_NAMES.length) ? RANK_NAMES[rIdx] : "";

        Async.go(new Async.Task<BiliApi.Page>() {
            @Override
            public BiliApi.Page run() throws Exception {
                switch (tab) {
                    case TAB_RCMD:
                        return BiliApi.recommend(pn);
                    case TAB_HOT:
                        if (hMode == HOT_WEEKLY && hNumber > 0) {
                            return BiliApi.popularSeriesOne(hNumber);
                        }
                        return BiliApi.popular(pn);
                    case TAB_RANK:
                        // 分类由 PiliPlus 的三分支决定：视频榜 / PGC 总榜（番剧）/ PGC 分类榜
                        if (rKind == 1) return BiliApi.pgcRank(rVal, pn, rLabel);
                        if (rKind == 2) return BiliApi.pgcSeasonRank(rVal, rLabel, pn);
                        return BiliApi.ranking(rVal, pn);
                    case TAB_LIVE:
                        // 选了分区就拉分区直播间，否则走系统推荐流
                        if (lParentIdx >= 0 && lParentIdx < lAreas.size()) {
                            BiliApi.LiveArea p = lAreas.get(lParentIdx);
                            int cid = 0;
                            if (lChildIdx > 0 && lChildIdx <= p.children.size()) {
                                cid = p.children.get(lChildIdx - 1).id;
                            }
                            return BiliApi.liveAreaRooms(p.id, cid, pn);
                        }
                        // 2.4 起推荐位走 PiliPlus 同款 App feed 接口（失败自动退回旧 liveList）
                        return BiliApi.liveRecommend(pn);
                    case TAB_FOLLOW:
                        return BiliApi.liveFollow(pn);
                    case TAB_BANGUMI:
                        return BiliApi.pgcRank(1, pn);
                    case TAB_FILM:
                        return BiliApi.pgcRank(2, pn);
                    case TAB_DYNAMIC:
                        return BiliApi.dynamic(offset);
                    case TAB_SEARCH:
                        return BiliApi.search(sKeyword, SEARCH_TYPES[sType],
                                SEARCH_ORDERS[sOrder], pn);
                    case TAB_HISTORY:
                        return BiliApi.history(hMax, hViewAt, hBiz);
                    default:
                        return new BiliApi.Page();
                }
            }
        }, new Async.Callback<BiliApi.Page>() {
            @Override
            public void onSuccess(BiliApi.Page page) {
                if (destroyedMain) return;
                // 切 Tab / 换分类 / 换排序 / 换频道后回来的旧结果：整份丢弃（loadingTab 也不碰）
                if (lSeq != listSeq) return;
                // 排行榜切了分类：在飞的旧分类结果整份丢弃（连 loadingTab 都不碰，那是新请求的）
                if (tab == TAB_RANK && rSeq != rankSeq) return;
                // 热门切了模式 / 期号：在飞的旧结果同样丢弃
                if (tab == TAB_HOT && hSeq != hotSeq) return;
                boolean sameTab = tab == currentTab;
                if (sameTab && loadingTab == tab) loadingTab = -1;
                if (sameTab) firstLoad = false;
                if (!sameTab) return;   // 期间切了 Tab，丢弃（loadingTab 也不能碰，那是新 Tab 的）

                List<CardItem> items = page.items;
                if (items.isEmpty() && adapter.getItemCount() == 0) {
                    showEmpty(emptyTextFor(tab));
                    return;
                }
                hideEmpty();
                int keepFocus = focusedItemPosition();
                final int anchorPos = firstVisiblePosition();
                final int anchorTop = firstChildTop();
                // 云端历史翻页时相邻两页可能重一条，按 bvid / epId 去重；
                // 关注开播按 roomid 去重（2.8.2：接口有时回重复房间，列表不能重复堆卡）
                if (tab == TAB_HISTORY || tab == TAB_FOLLOW) {
                    java.util.Set<String> seen = new java.util.HashSet<>();
                    for (CardItem c : adapter.getData()) seen.add(historyKey(c));
                    List<CardItem> uniq = new java.util.ArrayList<>(items.size());
                    for (CardItem c : items) {
                        if (seen.add(historyKey(c))) uniq.add(c);
                    }
                    // 关注开播：一整页都是老卡片 = 关注的主播已经全在列表里了，到此为止
                    if (tab == TAB_FOLLOW && uniq.isEmpty() && !items.isEmpty()) {
                        hasMore = false;
                    }
                    items = uniq;
                }
                adapter.addAll(items);
                // 追加数据会让 RecyclerView 重排：电视上焦点常掉回列表顶部，视野直接跳到开头。
                // 记下追加前的可视锚点（第一条的位置 + 偏移）和焦点位置，插完原样还原。
                restoreAfterInsert(anchorPos, anchorTop, keepFocus);
                // 关注开播已经「一页全拉完」，任何情况下都不再往下翻（否则会反复请求同一批数据）
                hasMore = tab == TAB_FOLLOW ? false : page.hasMore;
                if (pendingDownAfterLoad) {
                    pendingDownAfterLoad = false;
                    if (hasMore || adapter.getItemCount() > keepFocus + SPAN) {
                        View f = getCurrentFocus();
                        View itemView = f == null ? null : recycler.findContainingItemView(f);
                        View target = itemView;
                        if (target == null && recycler.getChildCount() > 0) {
                            target = recycler.getChildAt(0);
                        }
                        if (target != null) {
                            final int p0 = recycler.getChildAdapterPosition(target);
                            final int targetPos = p0 + SPAN;
                            if (p0 >= 0 && targetPos < adapter.getItemCount()) {
                                // 等恢复锚点的那次 post 执行完，再平滑滚到新一页的第一行
                                recycler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        RecyclerView.LayoutManager lmx = recycler.getLayoutManager();
                                        if (!(lmx instanceof LinearLayoutManager)) return;
                                        View from = ((LinearLayoutManager) lmx).findViewByPosition(p0);
                                        if (from == null) {
                                            View cf = getCurrentFocus();
                                            from = cf == null ? null : recycler.findContainingItemView(cf);
                                        }
                                        if (from != null) smoothScrollNextRowIntoView(targetPos, from);
                                    }
                                }, 80);
                            }
                        }
                    }
                }
                pageNo = page.nextPage > 0 ? page.nextPage : pn + 1;
                dynOffset = page.nextOffset;
                if (tab == TAB_HISTORY) {
                    try {
                        hisMax = Long.parseLong(page.nextOffset);
                    } catch (Exception ignored) {
                    }
                    hisViewAt = page.nextViewAt;
                    hisBusiness = page.nextBusiness == null ? "" : page.nextBusiness;
                }

                if (adapter.getItemCount() == items.size()) {
                    // 用户已用返回键把焦点退回顶部栏时，数据回来不要再抢回卡片。
                    // post 一次等 LayoutManager 布局完成，否则 findViewByPosition(0) 为 null、
                    // 焦点落到 RecyclerView 本身，上下键就跳到顶部 Tab 而不是二级菜单。
                    View ff = getCurrentFocus();
                    if (ff == null || inContentArea(ff)) {
                        recycler.post(new Runnable() {
                            @Override
                            public void run() {
                                focusFirstItem();
                            }
                        });
                    }
                }
            }

            @Override
            public void onError(Exception e) {
                if (destroyedMain) return;
                if (lSeq != listSeq) return;
                if (tab == TAB_RANK && rSeq != rankSeq) return;
                if (tab == TAB_HOT && hSeq != hotSeq) return;
                boolean sameTab = tab == currentTab;
                if (sameTab && loadingTab == tab) loadingTab = -1;
                if (sameTab) firstLoad = false;
                if (!sameTab) return;   // 别的 Tab 的失败别弹到当前 Tab 上，loadingTab 也不碰
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (adapter.getItemCount() == 0) {
                    showEmpty(getString(R.string.load_failed) + "\n" + msg);
                } else {
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    /** 当前焦点所在卡片在适配器里的位置，没有就返回 -1 */
    private int focusedItemPosition() {
        View f = getCurrentFocus();
        if (f == null || recycler == null) return -1;
        View item = recycler.findContainingItemView(f);
        if (item == null) return -1;
        return recycler.getChildAdapterPosition(item);
    }

    /** 列表第一个子项的顶部偏移（相对列表顶部） */
    private int firstChildTop() {
        if (recycler == null || recycler.getChildCount() == 0) return 0;
        return recycler.getChildAt(0).getTop();
    }

    /** 追加数据后把可视锚点和焦点还原，避免列表跳回顶部 */
    private void restoreAfterInsert(final int anchorPos, final int anchorTop, final int focusPos) {
        if (recycler == null) return;
        // v3.0.2：scrollToPositionWithOffset 的 offset 会再加一次 paddingTop + item 上边距，
        // 直接传 child.getTop() 会让列表每次加载完都往下“回弹”16px；这里预先扣掉
        int topMargin = 0;
        if (recycler.getChildCount() > 0) {
            android.view.ViewGroup.LayoutParams raw = recycler.getChildAt(0).getLayoutParams();
            if (raw instanceof android.view.ViewGroup.MarginLayoutParams) {
                topMargin = ((android.view.ViewGroup.MarginLayoutParams) raw).topMargin;
            }
        }
        final int restoreOffset = anchorTop - recycler.getPaddingTop() - topMargin;
        recycler.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.LayoutManager lm = recycler.getLayoutManager();
                if (lm instanceof LinearLayoutManager) {
                    ((LinearLayoutManager) lm).scrollToPositionWithOffset(anchorPos, restoreOffset);
                }
                recycler.post(new Runnable() {
                    @Override
                    public void run() {
                        RecyclerView.LayoutManager lm2 = recycler.getLayoutManager();
                        if (lm2 == null || focusPos < 0) return;
                        View fv = lm2.findViewByPosition(focusPos);
                        if (fv == null || fv.isFocused()) return;
                        // 焦点已经被用户移到别的卡片 / 顶部栏时不要抢回来
                        View cf = getCurrentFocus();
                        if (cf == null || cf == recycler) fv.requestFocus();
                    }
                });
            }
        });
    }

    /** 网格里按「下」：目标行还没布局出来时自己滚过去，别让原生焦点搜索把焦点弹回顶部 */
    private boolean stepDownInList(View focused) {
        if (recycler == null) return false;
        View item = recycler.findContainingItemView(focused);
        if (item == null) return false;
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (lm == null) return false;
        int pos = recycler.getChildAdapterPosition(item);
        if (pos < 0) return false;

        int next = pos + SPAN;
        if (next < adapter.getItemCount()) {
            if (lm.findViewByPosition(next) == null) {
                // 目标行在视口外：平滑滚到它，再聚焦
                smoothScrollNextRowIntoView(next, item);
                return true;
            }
            return false;   // 已经可见，交给系统正常处理
        }
        // 已经在最后一行
        if (hasMore && loadingTab != currentTab) {
            pendingDownAfterLoad = true;
            loadMore();
            return true;
        }
        return false;
    }

    /**
     * v3.0.1：焦点卡片会放大 1.06 倍，底边比布局边界多出 3% 高度，落在最下面那一行时
     * 底部粉色光圈会被屏幕下沿裁掉。这里把列表往上滚一点，让整张卡片（含底部光圈）完整露出来。
     */
    private void keepCardAboveBottom(View item) {
        if (recycler == null || item == null) return;
        if (item.getParent() != recycler) return;      // 已经回收滚出屏幕的卡片不处理
        int rvH = recycler.getHeight();
        int cardH = item.getHeight();
        if (rvH <= 0 || cardH <= 0) return;
        // 焦点放大 1.06 倍（见 FocusEffect.SCALE）：卡片底边只多出 3% 高度（实测约 11px）；
        // 列表底部留了 6dp（12px）padding，系统滚动一般已留出余量，这里只兜底补最小的差额，
        // 不再整屏往上顶（只在真的会被屏幕下沿裁掉时挪一点点）
        int over = (int) Math.ceil(cardH * 0.03f);
        int dy = item.getBottom() + over - rvH;
        if (dy > 0) recycler.smoothScrollBy(0, dy);
    }

    /**
     * v3.0.2：目标行还没布局出来时，先平滑滚出一小段让它的顶边进入视口，
     * 布局出来后由 onScrolled 里接力 requestFocus，剩下交给 RecyclerView 原生焦点平滑滚动。
     * 以前用 scrollToPositionWithOffset 直接整行瞬移，用户按下键停手时会看到卡片 UI 猛地上跳一整格。
     */
    private void smoothScrollNextRowIntoView(final int pos, View fromItem) {
        if (recycler == null || fromItem == null) return;
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return;
        View already = lm.findViewByPosition(pos);
        if (already != null) {
            already.requestFocus();
            return;
        }
        int topMargin = 0, bottomMargin = 0;
        android.view.ViewGroup.LayoutParams raw = fromItem.getLayoutParams();
        if (raw instanceof android.view.ViewGroup.MarginLayoutParams) {
            topMargin = ((android.view.ViewGroup.MarginLayoutParams) raw).topMargin;
            bottomMargin = ((android.view.ViewGroup.MarginLayoutParams) raw).bottomMargin;
        }
        int nextTopEst = fromItem.getBottom() + bottomMargin + topMargin;
        int visibleBottom = recycler.getHeight() - recycler.getPaddingBottom();
        int gap = nextTopEst - visibleBottom + 2;   // 多带 2px，确保下一行进入布局
        if (gap < 2) gap = 2;
        pendingFocusPos = pos;
        recycler.smoothScrollBy(0, gap);
    }


    private void maybeLoadMoreByFocus() {
        if (!hasMore || loadingTab == currentTab) return;
        View f = getCurrentFocus();
        if (f == null || recycler == null) return;
        View item = recycler.findContainingItemView(f);
        if (item == null) return;
        int pos = recycler.getChildAdapterPosition(item);
        if (pos >= 0 && pos >= adapter.getItemCount() - SPAN - 1) {
            loadMore();
        }
    }

    /** 历史条目去重用的键：投稿用 bvid，番剧用 epId；直播用 roomId */
    private String historyKey(CardItem c) {
        if (c == null) return "";
        if (c.type == CardItem.TYPE_LIVE && c.roomId > 0) return "l:" + c.roomId;
        if (c.bvid != null && c.bvid.length() > 0) return "b:" + c.bvid;
        return "e:" + c.epId;
    }

    private String emptyTextFor(int tab) {
        switch (tab) {
            case TAB_SEARCH: return "没有找到相关" + SEARCH_NAMES[searchType];
            case TAB_HISTORY: return getString(R.string.history_empty);
            default: return getString(R.string.no_more);
        }
    }

    private void showEmpty(String text) {
        emptyView.setText(text);
        emptyView.setVisibility(View.VISIBLE);
        recycler.setVisibility(View.GONE);
    }

    private void hideEmpty() {
        emptyView.setVisibility(View.GONE);
        recycler.setVisibility(View.VISIBLE);
    }

    private void focusFirstItem() {
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (lm == null || adapter.getItemCount() == 0) {
            recycler.requestFocus();
            return;
        }
        View v = lm.findViewByPosition(0);
        if (v != null) {
            v.requestFocus();
        } else {
            recycler.scrollToPosition(0);
            recycler.post(new Runnable() {
                @Override
                public void run() {
                    RecyclerView.LayoutManager lm2 = recycler.getLayoutManager();
                    if (lm2 != null) {
                        View v2 = lm2.findViewByPosition(0);
                        if (v2 != null) v2.requestFocus();
                    }
                }
            });
        }
    }

    private int firstVisiblePosition() {
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (lm instanceof GridLayoutManager) {
            return ((GridLayoutManager) lm).findFirstVisibleItemPosition();
        }
        if (lm instanceof LinearLayoutManager) {
            return ((LinearLayoutManager) lm).findFirstVisibleItemPosition();
        }
        return 0;
    }

    // ================= 打开条目 =================

    private void openItem(CardItem item) {
        if (item.type == CardItem.TYPE_FOLDER) {
            // 收藏夹：进去看这个夹子里的视频
            FavActivity.start(this, item.mediaId, item.title);
            return;
        }
        if (item.invalid) {
            Toast.makeText(this, "该视频已失效", Toast.LENGTH_SHORT).show();
            return;
        }
        if (item.type == CardItem.TYPE_USER) {
            // 搜索到的 UP 主：进个人空间
            SpaceActivity.start(this, item.mid, item.title);
            return;
        }
        if (item.isLive()) {
            PlayerActivity.startLive(this, item.roomId, item.title);
            return;
        }
        if (item.isPgc()) {
            // 番剧/影视：先进详情页选集；历史卡片带上已看进度，选中上次那集时续播
            if (item.seasonId > 0) {
                SeasonActivity.start(this, item.seasonId, item.title, item.progressMs);
            } else {
                SeasonActivity.startByEp(this, item.epId, item.title, item.progressMs);
            }
            return;
        }
        if (item.type == CardItem.TYPE_VIDEO && !TextUtils.isEmpty(item.bvid)) {
            // 历史卡片带进度：进入播放后直接跳到上次看到的位置（已看完时 progressMs=0，从头播）
            PlayerActivity.startVideo(this, item.bvid, item.title, item.mid,
                    item.cid, item.progressMs);
            return;
        }
        Toast.makeText(this, "该动态暂不支持播放", Toast.LENGTH_SHORT).show();
    }

    /** 启动时检查缓存：超过 200 MB 自动清一次（后台线程，不挡首屏） */
    private void autoCleanCache() {
        Async.go(new Async.Task<Long>() {
            @Override
            public Long run() throws Exception {
                return CacheCleaner.autoCleanIfNeeded(getApplicationContext());
            }
        }, new Async.Callback<Long>() {
            @Override
            public void onSuccess(Long freed) {
                if (freed != null && freed > 0) {
                    Toast.makeText(MainActivity.this,
                            "已自动清理 " + CacheCleaner.format(freed) + " 缓存",
                            Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onError(Exception e) {
            }
        });
    }

    /** 设置页「现在清理一次」 */
    private void cleanCacheNow() {
        Toast.makeText(this, "正在清理缓存…", Toast.LENGTH_SHORT).show();
        Async.go(new Async.Task<Long>() {
            @Override
            public Long run() throws Exception {
                long before = CacheCleaner.size(getApplicationContext());
                CacheCleaner.clear(getApplicationContext());
                return before;
            }
        }, new Async.Callback<Long>() {
            @Override
            public void onSuccess(Long before) {
                long size = before == null ? 0 : before;
                Toast.makeText(MainActivity.this,
                        size > 0 ? "已清理 " + CacheCleaner.format(size) + " 缓存" : "缓存已经是空的",
                        Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(Exception e) {
                Toast.makeText(MainActivity.this, "清理失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void openLogin() {
        startActivity(new Intent(this, LoginActivity.class));
        Anim.open(this, Anim.PAGE_IN);
    }

    /** 一级设置菜单上次停在的项：从二级面板退回时焦点回到它，而不是永远跳回第一项 */
    private int settingsMenuIndex = -1;

    /**
     * 一级设置菜单的唯一实例。
     * 二级面板退回时**必须复用**这一个，不能每次 showCodecSettings() 新开一个 ——
     * 旧窗口没关、新窗口又压上来，点几次设置就叠几层，返回键一次只关得掉一层（2.5.1 修）。
     */
    private androidx.appcompat.app.AlertDialog settingsDialog;

    /** 一级菜单的行，复用弹窗时用来把焦点摆回原来那一项 */
    private android.widget.TextView[] settingsRows;

    /**
     * 主页「设置」：先选分类，再进二级面板。
     * 全部分类都存 Sp，播放器打开时读取；播放中按菜单键改的是同一份数据。
     *
     * 一级菜单用 OptionPanel 的行（不是 AlertDialog.setItems 的 ListView）：
     * 盒子上的 ListView 拿不到「行」焦点，从二级面板退回来也恢复不到原来那一项。
     */
    private void showCodecSettings() {
        // 已经在显示：二级面板退回来（确定 / 取消 / 返回）都走这里，只把焦点摆回原来那一项，
        // 绝不再 new 一个弹窗 —— 以前每退一次就多开一层同款菜单，越点叠得越多。
        if (settingsDialog != null && settingsDialog.isShowing()) {
            // 弹窗已经在显示、视图早量过了，定位一次就够。这里不挂延迟重试：
            // 用户按返回退回一级菜单后立刻按下键时，延迟那几拍会把焦点抢回原来那项。
            if (settingsRows != null && settingsRows.length > 0) {
                int i = settingsMenuIndex < 0 ? 0 : settingsMenuIndex;
                if (i >= settingsRows.length) i = 0;
                settingsFocusToken++;              // 作废可能还挂着的旧重试
                settingsRows[i].requestFocus();
            }
            return;
        }
        // 先把「要落到哪一项」定下来 —— 弹窗 show 的瞬间框架会把焦点给第一行，
        // 那一行会把自己的下标写进 settingsMenuIndex，晚了就读不到原来那项了。
        final int wantIdx = settingsMenuIndex < 0 ? 0 : settingsMenuIndex;
        final String[] items = {"播放（解码 / CDN / 连播 / 1080P）", "杜比音效", "弹幕", "首页推荐源",
                "界面（收藏 Tab 显示 / 隐藏）", "缓存 / 关于"};
        final OptionPanel panel = new OptionPanel(this);
        final android.widget.TextView[] rows = new android.widget.TextView[items.length];
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            rows[i] = panel.addAction(items[i], new android.view.View.OnClickListener() {
                @Override
                public void onClick(android.view.View v) {
                    settingsMenuIndex = idx;
                    switch (idx) {
                        case 0: showPlaySettings(); break;
                        case 1: showDolbySettings(); break;
                        case 2: showDanmakuSettings(); break;
                        case 3: showRecommendSettings(); break;
                        case 4: showUiSettings(); break;
                        default: showCacheSettings(); break;
                    }
                }
            });
            // 记住「最后一次停在的项」：二级面板返回、以及从「关闭」按上键回来，都落回这一项
            rows[i].setOnFocusChangeListener(new android.view.View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(android.view.View v, boolean hasFocus) {
                    if (hasFocus) settingsMenuIndex = idx;
                }
            });
        }
        final androidx.appcompat.app.AlertDialog dialog =
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("设置  ·  BiTV v" + com.dsfish.bilitv.BuildConfig.VERSION_NAME)
                        .setView(panel.view())
                        .setNegativeButton("关闭", null)
                        .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                // 「关闭」按钮在盒子上默认拿不到焦点，手动放开 + 把最后一排的下键指过去
                final android.widget.Button neg = dialog.getButton(
                        android.content.DialogInterface.BUTTON_NEGATIVE);
                if (neg != null) {
                    neg.setFocusable(true);
                    neg.setFocusableInTouchMode(true);
                }
                panel.setTailNextDownId(android.R.id.button2);
                dialog.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
                    @Override
                    public boolean onKey(android.content.DialogInterface dlg, int keyCode,
                                         android.view.KeyEvent e) {
                        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP
                                && dialog.getCurrentFocus() == neg) {
                            // 从「关闭」按上键回到刚才那一项
                            settingsFocusRow(rows, settingsMenuIndex);
                            return true;
                        }
                        return false;
                    }
                });
                // 从二级面板退回时焦点回到刚才点的那一项；首次打开落到第一项
                settingsFocusRow(rows, wantIdx);
            }
        });
        settingsRows = rows;
        settingsDialog = dialog;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                // 关闭后清掉引用，下次点「设置」才会重新建
                if (settingsDialog == dialog) settingsDialog = null;
                settingsRows = null;
            }
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setWindowAnimations(R.style.DialogAnim);
        }
        dialog.show();
    }

    /** 每次 settingsFocusRow 递增：延迟重试只认最后一次请求，旧的作废 */
    private int settingsFocusToken;

    /** 一级设置菜单：把焦点摆到第 idx 项（越界就当第一项） */
    private void settingsFocusRow(final android.widget.TextView[] rows, int idx) {
        if (idx < 0 || idx >= rows.length) idx = 0;
        final android.widget.TextView row = rows[idx];
        final int token = ++settingsFocusToken;
        // 弹窗刚 show 时子 View 还没量完，requestFocus 会落空；隔几拍重试，抢到焦点就停。
        // 但重试必须先确认焦点没被挪走 —— 从二级面板按返回退回一级菜单后，用户立刻按下键，
        // 焦点已经移到下一行，这时 120/350ms 那一拍再 requestFocus 就会把焦点抢回原来那项，
        // 看起来就是「按下键焦点反而往上跳」（2.6 的回归）。
        for (final int delay : new int[]{0, 120, 350}) {
            row.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (token != settingsFocusToken) return;          // 有更新的定位请求，交给它
                    if (row.hasFocus()) return;
                    if (settingsFocusMovedElsewhere(row)) return;     // 用户自己按走了，别抢回来
                    row.requestFocus();
                }
            }, delay);
        }
    }

    /**
     * 一级设置弹窗的焦点是否已经被用户挪到同窗口的别的控件上（别的行 / 关闭按钮）。
     * 用 windowToken 判断「在同一个弹窗里」：弹窗刚 show、焦点还在 Activity 上时不算。
     */
    private boolean settingsFocusMovedElsewhere(android.view.View row) {
        if (settingsDialog == null || !settingsDialog.isShowing()) return false;
        android.view.View f = settingsDialog.getCurrentFocus();
        if (f == null || f == row) return false;
        Object token = f.getWindowToken();
        return token != null && token == row.getWindowToken();
    }

    /** CDN 测速：每条线路最多下这么多字节 / 最多测这么久（照 PiliPlus 的 8MB/15s 砍半，省流量） */
    private static final long SPEED_MAX_BYTES = 3L * 1024 * 1024;

    private static final long SPEED_MAX_MS = 6000;

    /** 每次打开测速面板自增，用来把旧的测速线程作废（面板关了再开不会串台） */
    private int speedTestSeq;

    /** 二级：播放相关 */
    private void showPlaySettings() {
        final OptionPanel panel = new OptionPanel(this);
        final OptionPanel.Group gCodec = panel.addGroup("默认解码方式",
                new String[]{"HEVC / H.265 优先", "AVC / H.264 优先（默认）"},
                prefCodec() == 7 ? 1 : 0);
        panel.addNote("选哪种编码就只用哪种；该编码没有可用轨道/流时才会自动换另一种。");
        // CDN 测速改成按钮：焦点落在这一行、按 OK 才开始测（以前是「开启 / 关闭」开关，
        // 而且一进面板就自动跑满 12 条线路、约 30MB 流量，拦不住）。结果仍然长在下面每条线路右侧。
        final OptionPanel.Group[] gCdnRef = new OptionPanel.Group[1];
        panel.addAction("开始测速（每条线路下 3MB，共约 30MB 流量）",
                new android.view.View.OnClickListener() {
                    @Override
                    public void onClick(android.view.View v) {
                        OptionPanel.Group g = gCdnRef[0];
                        if (g == null) return;
                        g.setAllSubs("测速中…");
                        panel.refresh();
                        startCdnSpeedTest(panel, g);
                    }
                });
        final OptionPanel.Group gCdn = panel.addGroup("CDN 线路", CdnSettings.NAMES,
                CdnSettings.index(), new String[CdnSettings.NAMES.length]);
        gCdnRef[0] = gCdn;
        panel.addNote("右侧是模拟下载速度（每条线路下 3MB 片段算，最多等 6 秒）；"
                + "看着快不等于一定能播，个别线路会 403。改完按确定，下次播放才生效。");
        final OptionPanel.Group gAutoNext = panel.addGroup("播放列表自动播放",
                PlaySettings.AUTO_NEXT_NAMES, PlaySettings.autoNextIndex());
        panel.addNote("播完会弹出「接下来播放」并倒计时，这段时间按返回键可取消；分P 视频按 P 顺序走。选择 0 秒时播完立即切换。");
        // 免登录 1080P（照 PiliPlus 的 p1080 / try_look=1）：未登录默认关、可手动开；
        // 已登录账号固定关闭、禁止开启（整组只留一行，避免误选）。
        final boolean loggedIn = Sp.isLogin();
        final OptionPanel.Group gP1080;
        if (loggedIn) {
            gP1080 = panel.addGroup("免登录查看1080P视频",
                    new String[]{"关闭（已登录账号，禁止开启）"}, 0);
        } else {
            gP1080 = panel.addGroup("免登录查看1080P视频",
                    new String[]{"开启", "关闭（默认）"},
                    PlaySettings.p1080Pref() ? 0 : 1);
        }
        panel.addNote(loggedIn
                ? "已登录账号：清晰度按账号权限来，此项固定关闭、不可开启。"
                : "仅未登录时可选：开启后取流会附带 try_look=1 向 B 站申请 1080P 试看档，"
                + "能否拿到 1080P 以服务端实际返回为准；默认关闭，下次播放生效。");

        showPanelDialog("播放", panel, new Runnable() {
            @Override
            public void run() {
                boolean avc = gCodec.selected() == 1;
                Sp.put("codec_pref", avc ? "7" : "12");
                CdnSettings.save(gCdn.selected());
                int autoNextSec = PlaySettings.AUTO_NEXT_SECONDS[gAutoNext.selected()];
                PlaySettings.setAutoNextSec(autoNextSec);
                boolean p1080 = !Sp.isLogin() && gP1080.selected() == 0;
                PlaySettings.setP1080(p1080);
                Toast.makeText(MainActivity.this,
                        (avc ? "AVC 优先" : "HEVC 优先") + " · " + CdnSettings.summary()
                                + " · 自动连播" + (autoNextSec < 0 ? "关" : "开（" + autoNextSec + "秒）")
                                + " · 免登录1080P" + (p1080 ? "开" : "关"),
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    /**
     * CDN 测速：由面板里的「开始测速」按钮触发（v2.6 起不再随面板自动跑），
     * 结果直接显示在下面每条线路右侧。
     *
     * 逐条串行测，不并发 —— 并发会互相抢带宽，12 条一起跑出来的数字没意义。
     * 放独立线程跑：既不像占 4 线程池那样挤占列表/取流，也不像 Async.fire 单线程队列那样
     * 把播放进度上报堵在 70 多秒的测速后面；面板关掉（onDismiss 里 speedTestSeq++）就停。
     */
    private void startCdnSpeedTest(final OptionPanel panel, final OptionPanel.Group gCdn) {
        speedTestSeq++;
        final int seq = speedTestSeq;
        Async.detached(new Async.Task<Void>() {
            @Override
            public Void run() {
                String sample;
                try {
                    sample = BiliApi.cdnSpeedSample();
                } catch (Exception e) {
                    android.util.Log.w("BiliTV", "cdn speed sample failed: " + e.getMessage());
                    final String msg = "测速失败";
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (seq != speedTestSeq) return;
                            gCdn.setAllSubs(msg);
                            panel.refresh();
                        }
                    });
                    return null;
                }
                for (int i = 0; i < CdnSettings.NAMES.length; i++) {
                    if (seq != speedTestSeq) return null;
                    String url = BiliApi.speedTestUrl(sample, CdnSettings.HOSTS[i]);
                    String text = url == null
                            ? "不可用"
                            : Http.speedTest(url, BiliApi.REF_WWW, SPEED_MAX_BYTES, SPEED_MAX_MS);
                    final int idx = i;
                    final String res = text;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (seq != speedTestSeq) return;
                            gCdn.setSub(idx, res);
                            panel.refresh();
                        }
                    });
                }
                return null;
            }
        });
    }

    /** 一级设置：杜比音效开关（首页设置里直接可改，播放器菜单不再放这一项） */
    private void showDolbySettings() {
        final OptionPanel panel = new OptionPanel(this);
        final OptionPanel.Group gDolby = panel.addGroup("杜比音效（E-AC-3）",
                new String[]{"开启（有杜比轨就用，音质更好）", "关闭（默认，只用 AAC）"},
                Sp.getBool("dolby_on", false) ? 0 : 1);
        panel.addNote("盒子有 AML 杜比硬解（AML.google.ec3.decoder），起不来会自动退回 AAC；"
                + "Hi-Res 无损是 FLAC，本机没有解码器，暂不支持。");
        showPanelDialog("杜比音效", panel, new Runnable() {
            @Override
            public void run() {
                Sp.putBool("dolby_on", gDolby.selected() == 0);
                Toast.makeText(MainActivity.this,
                        "杜比音效已" + (gDolby.selected() == 0 ? "开启" : "关闭"),
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 二级：弹幕 */
    private void showDanmakuSettings() {
        final OptionPanel panel = new OptionPanel(this);
        final OptionPanel.Group gDmOn = panel.addGroup("弹幕", DmSettings.ON_NAMES, DmSettings.onIndex());
        final OptionPanel.Group gDmSize = panel.addGroup("弹幕字号", DmSettings.SIZE_NAMES, DmSettings.sizeIndex());
        final OptionPanel.Group gDmAlpha = panel.addGroup("弹幕透明度", DmSettings.ALPHA_NAMES, DmSettings.alphaIndex());
        final OptionPanel.Group gDmMax = panel.addGroup("同屏弹幕上限", DmSettings.MAX_NAMES, DmSettings.maxIndex());
        panel.addNote("同屏达到上限后，新弹幕直接丢弃，不会排队。视频/番剧用弹幕列表，直播用实时长连接。");

        showPanelDialog("弹幕", panel, new Runnable() {
            @Override
            public void run() {
                DmSettings.save(gDmOn.selected(), gDmSize.selected(),
                        gDmAlpha.selected(), gDmMax.selected());
                Toast.makeText(MainActivity.this, DmSettings.summary(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 二级：首页推荐源 */
    private void showRecommendSettings() {
        final OptionPanel panel = new OptionPanel(this);
        final OptionPanel.Group gRcmd = panel.addGroup("首页推荐来源",
                RecommendSettings.NAMES, RecommendSettings.index());
        panel.addNote("默认 App 端；Web 端、桌面端走网页推荐接口。切换后自动刷新推荐。");

        showPanelDialog("首页推荐源", panel, new Runnable() {
            @Override
            public void run() {
                boolean changed = gRcmd.selected() != RecommendSettings.index();
                RecommendSettings.save(gRcmd.selected());
                Toast.makeText(MainActivity.this,
                        RecommendSettings.summary(), Toast.LENGTH_SHORT).show();
                if (changed) switchTab(TAB_RCMD, false, true);
            }
        });
    }

    /** 二级：界面（目前只有「收藏 Tab 显示 / 隐藏」） */
    private void showUiSettings() {
        final OptionPanel panel = new OptionPanel(this);
        final OptionPanel.Group gFav = panel.addGroup("收藏 Tab",
                new String[]{"显示（默认）", "隐藏（Tab 栏少一格）"},
                Sp.getBool("fav_tab_hidden", false) ? 1 : 0);
        panel.addNote("隐藏只影响 Tab 栏这一格，收藏夹和收藏的视频不会动；嫌 Tab 太多可以关掉，"
                + "随时能在设置里改回来。");

        showPanelDialog("界面", panel, new Runnable() {
            @Override
            public void run() {
                boolean hidden = gFav.selected() == 1;
                Sp.putBool("fav_tab_hidden", hidden);
                applyFavTabVisibility();
                Toast.makeText(MainActivity.this,
                        hidden ? "已隐藏收藏 Tab" : "已显示收藏 Tab",
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 设置里「隐藏收藏 Tab」：整格 GONE，焦点搜索会自动跳过；正在收藏页则退回推荐页 */
    private void applyFavTabVisibility() {
        boolean hidden = Sp.getBool("fav_tab_hidden", false);
        if (tabs != null) {
            for (int i = 0; i < tabs.length && i < TAB_IDS.length; i++) {
                if (TAB_IDS[i] == TAB_FAV && tabs[i] != null) {
                    tabs[i].setVisibility(hidden ? View.GONE : View.VISIBLE);
                }
            }
        }
        if (hidden && currentTab == TAB_FAV) {
            switchTab(TAB_RCMD, false, true);
        }
    }

    /** 二级：缓存 */
    private void showCacheSettings() {
        final OptionPanel panel = new OptionPanel(this);
        final OptionPanel.Group gCache = panel.addGroup("缓存",
                new String[]{"自动管理（超过 200 MB 启动时清理）", "现在清理一次"}, 0);
        panel.addNote("缓存只存封面图，清掉不影响登录和偏好。\n\n"
                + "BiTV v" + com.dsfish.bilitv.BuildConfig.VERSION_NAME
                + "（versionCode " + com.dsfish.bilitv.BuildConfig.VERSION_CODE + "）\n"
                + "小米盒子4 / Android TV 专用，调试签名，仅供自用。");

        showPanelDialog("缓存", panel, new Runnable() {
            @Override
            public void run() {
                if (gCache.selected() == 1) cleanCacheNow();
            }
        });
    }

    /**
     * 二级面板通用：点确定保存后退回一级菜单（焦点仍停在这一项，方便连着改几项）；
     * 返回 / 取消也退回一级菜单。
     */
    /** 二级面板只有一个：防止极端情况（连点两下 / 焦点错乱）叠出两层同款面板 */
    private androidx.appcompat.app.AlertDialog panelDialog;

    private void showPanelDialog(String title, final OptionPanel panel, final Runnable onOk) {
        if (panelDialog != null && panelDialog.isShowing()) return;
        final androidx.appcompat.app.AlertDialog dialog =
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle(title)
                        .setView(panel.view())
                        .setPositiveButton("确定", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                onOk.run();
                                d.dismiss();
                                backToSettingsMenu();
                            }
                        })
                        .setNegativeButton("取消", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                d.dismiss();
                                backToSettingsMenu();
                            }
                        })
                        .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                // 和播放页设置面板同一个坑：AlertDialog 的「取消 / 确定」在盒子（TV 输入）上
                // 拿不到焦点，下键走到最后一排就顶死。手动放开焦点并接一条上下通道。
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
        // 遥控器返回键：AlertDialog 走 cancel，这里接住并回到一级设置
        dialog.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(android.content.DialogInterface d) {
                backToSettingsMenu();
            }
        });
        panelDialog = dialog;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (panelDialog == dialog) panelDialog = null;
                speedTestSeq++;   // 面板关了：还在跑的测速下一轮检查就退出
            }
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setWindowAnimations(R.style.DialogAnim);
        }
        dialog.show();
    }

    /** 二级面板退出来后回到一级设置菜单（避免直接掉回主页） */
    private void backToSettingsMenu() {
        if (isFinishing() || isDestroyed()) return;
        new android.os.Handler(getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing() && !isDestroyed()) showCodecSettings();
            }
        });
    }

    /** 已登录时点右上角头像：账号菜单（退出登录 / 取消） */
    private void showUserMenu() {
        String name = Sp.get("uname", "");
        String title = TextUtils.isEmpty(name) ? "已登录" : name;
        // v3.2.1：改用 OptionPanel 两行 —— AlertDialog.setItems 的 ListView 在盒子上拿不到行焦点
        // （一级设置菜单早就因此换掉了，账号菜单一直漏着）
        final OptionPanel panel = new OptionPanel(this);
        final android.widget.TextView rowLogout = panel.addAction("退出登录",
                new android.view.View.OnClickListener() {
                    @Override
                    public void onClick(android.view.View v) {
                        if (userMenuDialog != null && userMenuDialog.isShowing()) userMenuDialog.dismiss();
                        doLogout();
                    }
                });
        panel.addAction("取消", new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                if (userMenuDialog != null && userMenuDialog.isShowing()) userMenuDialog.dismiss();
            }
        });
        final androidx.appcompat.app.AlertDialog dialog =
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle(title)
                        .setView(panel.view())
                        .setNegativeButton("取消", null)
                        .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                // 「取消」按钮手动放开焦点 + 面板最后一排下键指过去（和二级设置面板同一套）
                final android.widget.Button neg = dialog.getButton(
                        android.content.DialogInterface.BUTTON_NEGATIVE);
                if (neg != null) {
                    neg.setFocusable(true);
                    neg.setFocusableInTouchMode(true);
                }
                panel.setTailNextDownId(android.R.id.button2);
                dialog.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
                    @Override
                    public boolean onKey(android.content.DialogInterface dlg, int keyCode,
                                         android.view.KeyEvent e) {
                        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP
                                && dialog.getCurrentFocus() == neg) {
                            rowLogout.requestFocus();
                            return true;
                        }
                        return false;
                    }
                });
                // 弹窗刚 show 时子 View 可能还没量完，requestFocus 会落空：隔一拍补一次
                for (int delay : new int[]{0, 120}) {
                    rowLogout.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!dialog.isShowing()) return;
                            android.view.View f = dialog.getCurrentFocus();
                            if (f == rowLogout || f == neg) return;
                            if (f != null && f != rowLogout
                                    && f.getWindowToken() == rowLogout.getWindowToken()) return;
                            rowLogout.requestFocus();
                        }
                    }, delay);
                }
            }
        });
        userMenuDialog = dialog;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (userMenuDialog == dialog) userMenuDialog = null;
            }
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setWindowAnimations(R.style.DialogAnim);
        }
        dialog.show();
    }

    /** 账号菜单弹窗（防止连点叠两层，也方便内部 dismiss） */
    private androidx.appcompat.app.AlertDialog userMenuDialog;

    private void doLogout() {
        Toast.makeText(this, "正在退出登录…", Toast.LENGTH_SHORT).show();
        Async.go(new Async.Task<Void>() {
            @Override
            public Void run() {
                BiliApi.logout();
                return null;
            }
        }, new Async.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                onLoggedOut();
            }

            @Override
            public void onError(Exception e) {
                onLoggedOut();
            }
        });
    }

    private void onLoggedOut() {
        lastUserRefreshAt = 0;      // 退出登录后，下次登录回来立刻重新拉一次昵称
        refreshUserName();
        Toast.makeText(this, "已退出登录", Toast.LENGTH_SHORT).show();
        // 重新加载当前 Tab：动态 / 历史 / 关注开播会提示需要登录
        int keep = currentTab;
        if (keep >= 0) {
            currentTab = -1;
            switchTab(keep, false);
        }
    }

    // ================= 遥控器按键 =================

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_MENU: {
                // 搜索结果页：菜单键循环切换 视频/直播/用户/番剧/影视
                if (currentTab == TAB_SEARCH && searchTabs != null
                        && searchTabs.getVisibility() == View.VISIBLE) {
                    selectSearchType((searchType + 1) % SEARCH_TYPES.length);
                    Toast.makeText(this, "搜索分类：" + SEARCH_NAMES[searchType],
                            Toast.LENGTH_SHORT).show();
                    return true;
                }
                // 直播页：菜单键循环切换 一级频道（推荐 → 各频道 → 推荐）
                if (currentTab == TAB_LIVE && liveTabs != null
                        && liveTabs.getVisibility() == View.VISIBLE && !liveAreas.isEmpty()) {
                    int next = liveParentIdx + 1;
                    if (next >= liveAreas.size()) next = -1;
                    selectLiveParent(next);
                    Toast.makeText(this, "频道：" + (next < 0 ? "推荐" : liveAreas.get(next).name),
                            Toast.LENGTH_SHORT).show();
                    return true;
                }
                // 菜单键：循环切换 Tab（跳过设置里被隐藏的 Tab，否则会切到看不见的收藏页）
                int pos = 0;
                for (int i = 0; i < TAB_IDS.length; i++) {
                    if (TAB_IDS[i] == currentTab) pos = i;
                }
                int next = currentTab;
                for (int step = 1; step <= TAB_IDS.length; step++) {
                    int cand = TAB_IDS[(pos + step) % TAB_IDS.length];
                    if (cand == TAB_FAV && Sp.getBool("fav_tab_hidden", false)) continue;
                    next = cand;
                    break;
                }
                switchTab(next, true);
                TextView nt = tabView(next);
                if (nt != null) nt.requestFocus();
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_UP: {
                // 列表第一行按上 → 焦点回 Tab 栏。
                // v2.8：只看「当前第一可见行」，并且只有页面没有菜单行时才回 Tab；
                // 有菜单行（直播/排行榜/热门/搜索）的页面已经在上面的 dispatchKeyEvent 里逐级回退过了。
                View focused = getCurrentFocus();
                if (!pageHasMenuRows() && isFirstGridRow(focused) && inGrid(focused)) {
                    TextView ct = tabView(currentTab);
                    if (ct != null) ct.requestFocus();
                    return true;
                }
                break;
            }
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                // 在 Tab 栏按下 → 有菜单行先进菜单，没有菜单行落到正下方那一列
                View focused = getCurrentFocus();
                if (focused != null && isTab(focused)) {
                    if (pageHasMenuRows()) {
                        if (currentTab == TAB_LIVE) {
                            focusLiveParentTab();
                        } else if (currentTab == TAB_RANK) {
                            focusRankTab();
                        } else if (currentTab == TAB_HOT) {
                            focusHotTab();
                        } else if (currentTab == TAB_SEARCH && searchTabViews != null) {
                            searchTabViews[searchType].requestFocus();
                        }
                        return true;
                    }
                    if (emptyView.getVisibility() == View.VISIBLE) {
                        emptyView.requestFocus();
                    } else if (!focusGridUnderTopBar(focused)) {
                        focusFirstItem();
                    }
                    return true;
                }
                if (focused != null && stepDownInList(focused)) {
                    return true;
                }
                // 焦点已经到列表最后几项时补货：滚动到底时 onScrolled 不会再来，
                // 光靠滚动监听会卡在最后一页（历史记录尤其明显）
                maybeLoadMoreByFocus();
                break;
            }
            case KeyEvent.KEYCODE_BACK: {
                // 按住不放会连发 ACTION_DOWN：以前第二次就满足「2 秒内两次」直接退出
                if (event.getRepeatCount() > 0) return true;
                handleBackHome();
                return true;
            }
            default:
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    private boolean isTab(View v) {
        for (TextView t : tabs) {
            if (t == v) return true;
        }
        return false;
    }

    // ================= 用户状态 =================

    /** v3.2.1：右上角昵称/头像请求节流：onResume 每次回来都发 nav 请求太浪费，60 秒内只查一次 */
    private static final long USER_REFRESH_MIN_MS = 60_000L;
    private long lastUserRefreshAt = 0;

    private void updateUser() {
        if (!Sp.isLogin()) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastUserRefreshAt > 0 && now - lastUserRefreshAt < USER_REFRESH_MIN_MS) return;
        lastUserRefreshAt = now;
        Async.go(new Async.Task<String>() {
            @Override
            public String run() throws Exception {
                return BiliApi.navName();
            }
        }, new Async.Callback<String>() {
            @Override
            public void onSuccess(String name) {
                refreshUserName();
            }

            @Override
            public void onError(Exception e) {
            }
        });
    }

    /** 右上角账号区域：已登录显示头像，未登录显示「登录」两个字 */
    private void refreshUserName() {
        boolean login = Sp.isLogin();
        String face = Sp.get("face", "");
        int pad = (int) (18 * getResources().getDisplayMetrics().density);

        if (login && !TextUtils.isEmpty(face)) {
            userLoginTip.setVisibility(View.GONE);
            userFace.setVisibility(View.VISIBLE);
            userArea.setPadding(0, 0, 0, 0);
            Glide.with(this)
                    .load(face)
                    .apply(new RequestOptions().circleCrop()
                            .placeholder(R.drawable.bg_face)
                            .error(R.drawable.bg_face))
                    .into(userFace);
            return;
        }

        // 未登录（或拿不到头像）：显示文字
        Glide.with(this).clear(userFace);
        userFace.setVisibility(View.GONE);
        userArea.setPadding(pad, 0, pad, 0);
        if (login) {
            // 已登录但没有头像：显示昵称首字
            String name = Sp.get("uname", "");
            userLoginTip.setText(TextUtils.isEmpty(name) ? "我" : name.substring(0, 1));
        } else {
            userLoginTip.setText("登录");
        }
        userLoginTip.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onDestroy() {
        destroyedMain = true;
        cancelMenuSelect();     // 撤掉还没执行的「焦点选中菜单项」延迟任务
        if (recycler != null) {
            recycler.removeCallbacks(rankReloadTask);
            recycler.removeCallbacks(weeklyReloadTask);
        }
        super.onDestroy();
    }
}
