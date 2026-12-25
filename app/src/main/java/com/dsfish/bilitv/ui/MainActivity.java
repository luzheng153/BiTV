package com.dsfish.bilitv.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.player.PlayerActivity;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.CacheCleaner;
import com.dsfish.bilitv.util.NetworkMonitor;
import com.dsfish.bilitv.util.PlaySettings;
import com.dsfish.bilitv.util.Sp;

/** 主界面：推荐 / 热门 / 排行榜 / 直播 / 关注开播 / 番剧 / 影视 / 动态 / 搜索 / 历史，遥控器方向键导航 */
public class MainActivity extends AppCompatActivity implements HomeControllerProvider {

    static final int TAB_RCMD = 0;
    static final int TAB_HOT = 1;
    static final int TAB_RANK = 2;
    static final int TAB_LIVE = 3;
    static final int TAB_FOLLOW = 4;
    /** 番剧（2.2 起和影视合并成 Tab 栏上的一个「影视」，这里是它的两个子状态之一） */
    static final int TAB_BANGUMI = 6;
    /** 影视（同上，另一个子状态） */
    static final int TAB_FILM = 7;
    static final int TAB_DYNAMIC = 8;
    static final int TAB_SEARCH = 9;
    static final int TAB_HISTORY = 10;
    static final int TAB_FAV = 11;

    static final int SPAN = 4;   // 推荐/直播等每行 4 列（1080p）

    /** 页面销毁后，迟到的列表异步回调不能再碰 adapter / recycler（主界面是 launcher，一般不回栈） */
    private volatile boolean destroyedMain = false;

    /** 生命周期统一判断：正在销毁 / 已销毁 / destroyedMain 时都不再更新 UI */
    private boolean isUiAlive() {
        return !destroyedMain && !isFinishing() && !isDestroyed();
    }

    private RecyclerView recycler;
    private TextView emptyView;
    private TextView[] tabs;

    private CardAdapter adapter;
    private SettingsDialogController settings;
    private HotController hot;
    private RankController rank;
    private SearchController search;
    private HomeFocusNavigator focusNav;
    private HomeFeedLoader feed;
    private UserHeaderController userHeader;
    private LiveTabController live;
    private MainTabController tabController;
    private MainSearchEntry searchEntry;
    private MainInputRouter inputRouter;
    private RecommendCardMenuController recommendCardMenu;
    /** 推荐页返回后再创建其余 Tab / 设置控制器，避免抢首屏请求；只做一次 */
    private boolean secondaryControllersWarmed = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 盒子休眠/网络恢复后的首页缓存修复 */
    private NetworkMonitor networkMonitor;
    private BroadcastReceiver screenReceiver;
    private boolean screenOffSeen = false;
    private boolean networkChangedWhilePaused = false;
    private boolean resumed = false;
    private PowerManager powerManager;
    private boolean screenInteractiveAtPause = true;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        Sp.init(this);
        MainStartup.checkLastPlayCrash(this);
        Http.ensureBuvid();
        MainStartup.handleIntent(this);

        recycler = findViewById(R.id.recycler);
        emptyView = findViewById(R.id.empty_view);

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

        // 搜索二级菜单 / 热门二级菜单 / 排行榜分类菜单都延后到首次进入对应 Tab 时再创建，
        // 启动阶段只准备推荐流与焦点导航，避免首屏前做无关视图初始化。
        userHeader = new UserHeaderController(this, new UserHeaderHost());

        TextView settingsBtn = findViewById(R.id.settings_btn);
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settings().showCodecSettings();
            }
        });
        settingsBtn.setOnFocusChangeListener(FocusEffect.INSTANCE);

        adapter = new CardAdapter(this, false, new CardAdapter.OnItemClick() {
            @Override
            public void onClick(CardItem item) {
                CardOpenRouter.open(MainActivity.this, item);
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
                        focusNav.keepCardAboveBottom(card);
                    }
                }, 60);
            }
        });
        recycler.setAdapter(adapter);
        recycler.setItemAnimator(null);
        focusNav = new HomeFocusNavigator(this, new FocusHost(), recycler, adapter, emptyView, tabs,
                userHeader.getUserArea(), this);
        feed = new HomeFeedLoader(this, new FeedHost(), recycler, adapter, emptyView, focusNav, this);
        recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView rv, int dx, int dy) {
                focusNav.onListScrolled(rv, dy);
            }
        });

        emptyView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onEmptyClicked();
            }
        });

        tabController = new MainTabController(this, new TabHost(), recycler, adapter, emptyView,
                tabs, this, feed, focusNav);
        searchEntry = new MainSearchEntry(this, this, tabController);
        recommendCardMenu = new RecommendCardMenuController(this,
                new RecommendCardMenuController.Host() {
                    @Override
                    public boolean isUiAlive() {
                        return MainActivity.this.isUiAlive();
                    }

                    @Override
                    public int getCurrentTab() {
                        return tabController.currentTab();
                    }
                }, adapter, feed, focusNav);
        inputRouter = new MainInputRouter(this, recycler, emptyView, tabController,
                focusNav, this, new MainInputRouter.CardMenuHost() {
                    @Override
                    public boolean isCardMenuShowing() {
                        return recommendCardMenu.isShowing();
                    }

                    @Override
                    public boolean showRecommendCardMenu(CardItem item) {
                        return recommendCardMenu.show(item);
                    }
                });

        tabController.switchTab(TAB_RCMD, false);
        // 本地头像先显示；联网刷新昵称延后到推荐页返回后，避免启动时和推荐请求抢线程池
        userHeader.refreshUserName();

        // 休眠前 OkHttp 的连接池/DNS 缓存可能还留着失效连接，网络变化或息屏唤醒后统一清掉并刷新当前页
        powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        networkMonitor = new NetworkMonitor(this);
        networkMonitor.start(new NetworkMonitor.Listener() {
            @Override
            public void onNetworkChanged() {
                onNetworkRecovered();
            }
        });
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent == null ? null : intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    screenOffSeen = true;
                } else if (Intent.ACTION_SCREEN_ON.equals(action) && screenOffSeen) {
                    screenOffSeen = false;
                    if (resumed) onNetworkRecovered();
                    else networkChangedWhilePaused = true;
                }
            }
        };
        IntentFilter screenFilter = new IntentFilter();
        screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
        screenFilter.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenReceiver, screenFilter);
    }

    /** 网络切换 / 盒子息屏唤醒：清 DNS、连接池与预取地址，然后刷新当前列表。 */
    private void onNetworkRecovered() {
        BiliApi.clearNetworkCaches();
        PlayerActivity.clearPrefetchCache();
        if (!isUiAlive()) return;
        if (resumed && feed != null) {
            networkChangedWhilePaused = false;
            feed.refreshCurrentTab();
        } else {
            networkChangedWhilePaused = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        // 已登录账号禁止开启「免登录查看1080P视频」：登录态不管从哪进来，回来都强制关掉
        if (Sp.isLogin()) PlaySettings.forceOff();
        if (searchEntry != null) searchEntry.onResume();
        userHeader.updateUser();
        boolean wokeFromSleep = !screenInteractiveAtPause
                && (powerManager == null || powerManager.isInteractive());
        screenInteractiveAtPause = true;
        if (screenOffSeen || networkChangedWhilePaused || wokeFromSleep) {
            screenOffSeen = false;
            networkChangedWhilePaused = false;
            BiliApi.clearNetworkCaches();
            PlayerActivity.clearPrefetchCache();
            if (feed != null) feed.refreshCurrentTab();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        screenInteractiveAtPause = powerManager == null || powerManager.isInteractive();
        super.onPause();
    }

    
    /** 空态页按 OK：按空态显示时记录的意图执行（重试当前列表 / 去搜索输入 / 去登录）。 */
    private void onEmptyClicked() {
        if (feed == null) return;
        switch (feed.emptyMode) {
            case HomeFeedLoader.EMPTY_RETRY:
                feed.retryCurrentList();
                break;
            case HomeFeedLoader.EMPTY_LOGIN:
                userHeader.openLogin();
                break;
            case HomeFeedLoader.EMPTY_SEARCH_INPUT:
                openSearchInput();
                break;
            default:
                break;
        }
    }

    private void openSearchInput() {
        if (searchEntry != null) searchEntry.open();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (searchEntry != null) searchEntry.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        boolean handled = super.dispatchTouchEvent(ev);
        if (inputRouter != null) inputRouter.afterTouch(ev);
        return handled;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (inputRouter != null && inputRouter.dispatchGenericMotionEvent(ev)) return true;
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (inputRouter != null && inputRouter.dispatchKeyEvent(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (inputRouter != null && inputRouter.handleKeyDown(keyCode, event)) return true;
        return super.onKeyDown(keyCode, event);
    }

    // ================= 非首屏控制器：首次使用时创建 =================

    @Override
    public LiveTabController live() {
        if (live == null) live = new LiveTabController(this, new LiveHost());
        return live;
    }

    @Override
    public HotController hot() {
        if (hot == null) hot = new HotController(this, new HotHost());
        return hot;
    }

    @Override
    public RankController rank() {
        if (rank == null) rank = new RankController(this, new RankHost());
        return rank;
    }

    @Override
    public SearchController search() {
        if (search == null) search = new SearchController(this, new SearchHost());
        return search;
    }

    @Override
    public LiveTabController liveIfCreated() {
        return live;
    }

    @Override
    public HotController hotIfCreated() {
        return hot;
    }

    @Override
    public RankController rankIfCreated() {
        return rank;
    }

    @Override
    public SearchController searchIfCreated() {
        return search;
    }

    private SettingsDialogController settings() {
        if (settings == null) settings = new SettingsDialogController(this, new SettingsHost());
        return settings;
    }

    /** 推荐页这一屏先回来并完成布局，再补齐其余 Tab 与设置控制器。 */
    public void onRecommendLoaded() {
        if (secondaryControllersWarmed) return;
        secondaryControllersWarmed = true;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!isUiAlive()) return;
                // 首屏已经出来：缓存清理走独立后台队列，账号昵称再联网刷新
                autoCleanCache();
                userHeader.onStartupReady();
                warmSecondaryControllers(0);
            }
        });
    }

    /** 非首屏控制器每帧只创建一个，避免推荐页刚出来时主线程一次性创建多个菜单造成掉帧。 */
    private void warmSecondaryControllers(final int step) {
        if (!isUiAlive()) return;
        switch (step) {
            case 0: live(); break;
            case 1: hot(); break;
            case 2: rank(); break;
            case 3: search(); break;
            case 4: settings(); break;
            default: return;
        }
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                warmSecondaryControllers(step + 1);
            }
        }, 16L);
    }

    // ================= 控制器 Host =================

    private final class TabHost implements MainTabController.Host {
        @Override
        public void openSearchInput() {
            MainActivity.this.openSearchInput();
        }
    }

    private final class RankHost implements RankController.Host {
        @Override
        public void reloadRankList() {
            feed.reloadCurrentList();
            // 数据回来后由 loadMore 的 onSuccess 决定要不要把焦点落到第一格：
            // 焦点还在分类行上时不抢，按 ↓ 自己进网格。
        }
    }

    private final class SearchHost implements SearchController.Host {
        @Override
        public void reloadSearchList(boolean moveFocus) {
            // 同 Tab 换分类 / 排序 / 频道：在飞的旧请求作废；
            // 焦点等第 1 页数据回来后再交给列表第一格（这里 post 时数据还没到，childCount=0 会落空）
            feed.reloadCurrentList(moveFocus);
        }
    }

    private final class HotHost implements HotController.Host {
        @Override
        public boolean isUiAlive() {
            return MainActivity.this.isUiAlive();
        }

        @Override
        public boolean isCurrentTabHot() {
            return tabController != null && tabController.currentTab() == TAB_HOT;
        }

        @Override
        public void reloadHotList() {
            // 热点列表重新拉第 1 页（换模式、换期共用）
            if (tabController == null || tabController.currentTab() != TAB_HOT) return;
            feed.reloadCurrentList();
            // 焦点还在菜单行上时不抢，按 ↓ 自己进网格
        }

        @Override
        public void showLoadingEmpty() {
            feed.showEmpty(getString(R.string.loading));
        }
    }

    private final class LiveHost implements LiveTabController.Host {
        @Override
        public boolean isUiAlive() {
            return MainActivity.this.isUiAlive();
        }

        @Override
        public void reloadList() {
            feed.reloadCurrentList(false);
        }
    }

    private final class SettingsHost implements SettingsDialogController.Host {
        @Override
        public boolean isUiAlive() {
            return MainActivity.this.isUiAlive();
        }

        @Override
        public int getPrefCodec() {
            return MainStartup.prefCodec();
        }

        @Override
        public void openCodecSettings() {
            settings().showCodecSettings();
        }

        @Override
        public void onRecommendSourceChanged() {
            tabController.switchTab(TAB_RCMD, false, true);
        }

        @Override
        public void onFavTabVisibilityChanged() {
            tabController.applyFavTabVisibility();
        }

        @Override
        public void onLoggedOut() {
            if (feed != null) feed.clearCache();
            userHeader.onLoggedOut();
        }
    }

    /** 首屏之后清理缓存：走独立的 FIRE 后台队列，不占用用户等待请求的 4 线程池 */
    private void autoCleanCache() {
        Async.fire(new Async.Task<Void>() {
            @Override
            public Void run() throws Exception {
                final long freed = CacheCleaner.autoCleanIfNeeded(getApplicationContext());
                if (freed > 0) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isUiAlive()) return;
                            Toast.makeText(MainActivity.this,
                                    "已自动清理 " + CacheCleaner.format(freed) + " 缓存",
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                }
                return null;
            }
        });
    }

    private final class UserHeaderHost implements UserHeaderController.Host {
        @Override
        public boolean isUiAlive() {
            return MainActivity.this.isUiAlive();
        }

        @Override
        public int getCurrentTab() {
            return tabController.currentTab();
        }

        @Override
        public void reopenCurrentTab(int tab) {
            tabController.reopenTab(tab);
        }

        @Override
        public void showUserMenu() {
            settings().showUserMenu();
        }
    }

    private final class FeedHost implements HomeFeedLoader.Host {
        @Override
        public boolean isUiAlive() {
            return MainActivity.this.isUiAlive();
        }

        @Override
        public int getCurrentTab() {
            return tabController.currentTab();
        }

        @Override
        public String getKeyword() {
            return search().getKeyword();
        }

        @Override
        public void onRecommendLoaded() {
            MainActivity.this.onRecommendLoaded();
        }
    }

    private final class FocusHost implements HomeFocusNavigator.Host {
        @Override
        public int getCurrentTab() {
            return tabController.currentTab();
        }

        @Override
        public int getLoadingTab() {
            return feed.getLoadingTab();
        }

        @Override
        public boolean hasMore() {
            return feed.hasMore();
        }

        @Override
        public void setPendingDownAfterLoad(boolean pending) {
            feed.setPendingDownAfterLoad(pending);
        }

        @Override
        public void loadMore() {
            feed.loadMore();
        }

        @Override
        public TextView findTabViewById(int tabId) {
            return tabController.tabView(tabId);
        }
    }

    @Override
    protected void onDestroy() {
        destroyedMain = true;
        resumed = false;
        if (networkMonitor != null) networkMonitor.stop();
        if (screenReceiver != null) {
            try {
                unregisterReceiver(screenReceiver);
            } catch (Exception ignored) {
            }
            screenReceiver = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
        if (feed != null) feed.destroy();
        if (hot != null) hot.destroy();
        if (rank != null) rank.destroy();
        if (live != null) live.destroy();
        if (userHeader != null) userHeader.destroy();
        if (recommendCardMenu != null) recommendCardMenu.destroy();
        if (settings != null) settings.destroy();
        super.onDestroy();
    }
}