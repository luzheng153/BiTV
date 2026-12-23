package com.dsfish.bilitv.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.CacheCleaner;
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
    /** 推荐页返回后再创建其余 Tab / 设置控制器，避免抢首屏请求；只做一次 */
    private boolean secondaryControllersWarmed = false;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        Sp.init(this);
        MainStartup.checkLastPlayCrash(this);
        Http.ensureBuvid();
        autoCleanCache();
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
        settingsBtn.setOnFocusChangeListener(new FocusEffect());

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
        inputRouter = new MainInputRouter(this, recycler, emptyView, tabController,
                focusNav, this);

        tabController.switchTab(TAB_RCMD, false);
        userHeader.updateUser();
        userHeader.refreshUserName();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 已登录账号禁止开启「免登录查看1080P视频」：登录态不管从哪进来，回来都强制关掉
        if (Sp.isLogin()) PlaySettings.forceOff();
        if (searchEntry != null) searchEntry.onResume();
        userHeader.updateUser();
    }

    
    /** 空态页按 OK：搜索去输入，未登录去登录，其余重试 */
    private void onEmptyClicked() {
        if (tabController.currentTab() == TAB_SEARCH) {
            openSearchInput();
        } else if (!Sp.isLogin()) {
            userHeader.openLogin();
        } else {
            feed.loadMore();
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
        recycler.post(new Runnable() {
            @Override
            public void run() {
                if (!isUiAlive()) return;
                hot();
                rank();
                live();
                search();
                settings();
            }
        });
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

    /** 启动时检查缓存：超过 200 MB 自动清一次（后台线程，不挡首屏） */
    private void autoCleanCache() {
        Async.go(this, new Async.Task<Long>() {
            @Override
            public Long run() throws Exception {
                return CacheCleaner.autoCleanIfNeeded(getApplicationContext());
            }
        }, new Async.Callback<Long>() {
            @Override
            public void onSuccess(Long freed) {
                if (!isUiAlive()) return;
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
        if (feed != null) feed.destroy();
        if (hot != null) hot.destroy();
        if (rank != null) rank.destroy();
        if (live != null) live.destroy();
        if (userHeader != null) userHeader.destroy();
        if (settings != null) settings.destroy();
        super.onDestroy();
    }
}