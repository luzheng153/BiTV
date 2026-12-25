package com.dsfish.bilitv.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.player.PlayerActivity;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;

import java.util.ArrayList;
import java.util.List;

/**
 * UP 主个人空间：展示头像/昵称/签名/粉丝数，下方是该 UP 主的投稿视频列表。
 * 遥控器：方向键选卡片，OK 播放，返回键退出。
 */
public class SpaceActivity extends AppCompatActivity {

    public static final String EXTRA_MID = "mid";
    public static final String EXTRA_NAME = "name";

    private static final int SPAN = 4;
    private static final String NEED_LOGIN = "投稿列表需要登录，按确定键登录";
    private static final String NO_VIDEOS = "该 UP 主暂无投稿视频";
    /** 空态按确定键的意图：由显示空态的调用方指定，不再根据当前菜单 / 是否登录反推 */
    private static final int EMPTY_NONE = 0;
    private static final int EMPTY_RETRY = 1;
    private static final int EMPTY_LOGIN = 2;
    private int emptyMode = EMPTY_NONE;

    private RecyclerView recycler;
    private TextView emptyView;
    private ImageView face;
    /** 头像外框：UP 主直播时可聚焦、可点进直播间 */
    private View faceBox;
    private TextView nameText, signText, statText, btnBack, btnFollow;
    private TextView tabVideos;
    private HorizontalScrollView subMenuScroll;
    private LinearLayout subMenuContainer;
    /** 粉色「正在直播」角标 + 直播间号 */
    private TextView liveBadge;
    private long liveRoomId = 0;
    private String liveTitle = "";

    private CardAdapter adapter;
    private long mid;
    private String upName;
    private int pageNo = 1;
    private boolean loading = false;
    private boolean hasMore = true;
    private boolean firstLoad = true;
    private Async.Job upInfoJob;
    private Async.Job liveStatusJob;
    private Async.Job listJob;
    private Async.Job followJob;
    private Async.Job collectionsJob;
    /** 当前登录账号是否已关注该 UP 主（用于乐观切换与失败回滚） */
    private boolean following = false;
    /** 名片接口返回前按钮保持不可见，避免把已关注的 UP 主先误显示成「关注」 */
    private boolean followStateKnown = false;
    /** 关注 / 取关请求进行中，防止连续点击把两次相反操作并发出去 */
    private boolean followBusy = false;
    private boolean lastLoginState;

    /** 顶部统一横向菜单：selectedCollection == null 表示「全部视频投稿」，否则是对应合集 / 系列 */
    private final List<BiliApi.UpCollection> collections = new ArrayList<>();
    private final List<TextView> collectionTabs = new ArrayList<>();
    private BiliApi.UpCollection selectedCollection;
    private boolean collectionsLoaded = false;
    private boolean collectionsLoading = false;
    /** 仅在进入空间首屏时让列表自动拿焦点；切换菜单时焦点留在菜单上 */
    private boolean focusListWhenLoaded = true;
    /** 列表请求代号：切换菜单 / 重载后旧请求结果直接丢弃 */
    private int listSeq = 0;

    public static void start(Context c, long mid, String name) {
        if (mid <= 0) {
            Toast.makeText(c, "无法获取 UP 主信息", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(c, SpaceActivity.class);
        i.putExtra(EXTRA_MID, mid);
        i.putExtra(EXTRA_NAME, name);
        c.startActivity(i);
        Anim.open(c, Anim.PAGE_IN);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_space);

        Sp.init(this);
        Http.ensureBuvid();
        lastLoginState = Sp.isLogin();

        mid = getIntent().getLongExtra(EXTRA_MID, 0);
        upName = getIntent().getStringExtra(EXTRA_NAME);

        recycler = findViewById(R.id.recycler);
        emptyView = findViewById(R.id.empty_view);
        face = findViewById(R.id.face);
        faceBox = findViewById(R.id.face_box);
        liveBadge = findViewById(R.id.live_badge);
        nameText = findViewById(R.id.name);
        signText = findViewById(R.id.sign);
        statText = findViewById(R.id.stat);
        btnBack = findViewById(R.id.btn_back);
        btnFollow = findViewById(R.id.btn_follow);
        tabVideos = findViewById(R.id.tab_videos);
        subMenuScroll = findViewById(R.id.submenu_scroll);
        subMenuContainer = findViewById(R.id.submenu_container);

        if (!TextUtils.isEmpty(upName)) nameText.setText(upName);

        bindVideosTab();
        updateMenuStyles();

        btnFollow.setOnFocusChangeListener(FocusEffect.INSTANCE);
        btnFollow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onFollowClicked();
            }
        });

        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Anim.backOut(SpaceActivity.this);
            }
        });
        btnBack.setOnFocusChangeListener(FocusEffect.INSTANCE);

        adapter = new CardAdapter(this, false, new CardAdapter.OnItemClick() {
            @Override
            public void onClick(CardItem item) {
                if (item.type == CardItem.TYPE_VIDEO && !TextUtils.isEmpty(item.bvid)) {
                    PlayerActivity.startVideo(SpaceActivity.this, item.bvid, item.title, item.mid);
                }
            }
        });
        recycler.setLayoutManager(new GridLayoutManager(this, SPAN));
        recycler.setAdapter(adapter);
        recycler.setItemAnimator(null);

        recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView rv, int dx, int dy) {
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
                switch (emptyMode) {
                    case EMPTY_LOGIN:
                        openLogin();
                        break;
                    case EMPTY_RETRY:
                        retryList();
                        break;
                    default:
                        break;
                }
            }
        });

        loadUpInfo();
        loadLiveStatus();
        loadMore();
        // 合集 / 系列列表独立加载，不阻塞「全部视频投稿」首屏
        loadCollections();
    }

    private void loadUpInfo() {
        if (upInfoJob != null) upInfoJob.cancel();
        // 刷新 / 切换账号后，在新状态返回前不让旧按钮承接点击
        followStateKnown = false;
        btnFollow.setVisibility(View.INVISIBLE);
        upInfoJob = Async.go(this, new Async.Task<BiliApi.Up>() {
            @Override
            public BiliApi.Up run() throws Exception {
                return BiliApi.upInfo(mid);
            }
        }, new Async.Callback<BiliApi.Up>() {
            @Override
            public void onSuccess(BiliApi.Up up) {
                if (isFinishing() || isDestroyed()) return;
                if (!TextUtils.isEmpty(up.name)) {
                    upName = up.name;
                    nameText.setText(up.name);
                }
                if (!TextUtils.isEmpty(up.sign)) {
                    signText.setText(up.sign);
                    signText.setVisibility(View.VISIBLE);
                } else {
                    signText.setVisibility(View.GONE);
                }
                StringBuilder s = new StringBuilder();
                if (up.fans > 0) s.append(BiliApi.formatCount(up.fans)).append("粉丝");
                if (up.archiveCount > 0) {
                    if (s.length() > 0) s.append(" · ");
                    s.append(up.archiveCount).append("个投稿");
                }
                statText.setText(s.toString());
                if (!TextUtils.isEmpty(up.face)) {
                    CardAdapter.loadImage(SpaceActivity.this, face, up.face);
                }
                if (isSelf(mid)) {
                    btnFollow.setVisibility(View.GONE);
                } else {
                    setFollowingUi(up.following);
                    followStateKnown = true;
                    btnFollow.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onError(Exception e) {
                // 头部信息失败不影响视频列表；按钮回到未关注兜底，避免永远不可见
                if (!isSelf(mid)) {
                    setFollowingUi(false);
                    followStateKnown = true;
                    btnFollow.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    private void setFollowingUi(boolean followed) {
        following = followed;
        btnFollow.setText(followed ? "取关" : "关注");
        btnFollow.setBackgroundResource(followed
                ? R.drawable.bg_followed : R.drawable.bg_follow);
        btnFollow.setContentDescription(followed
                ? "已关注，按确定键取消关注" : "未关注，按确定键关注");
    }

    private void onFollowClicked() {
        if (followBusy || !followStateKnown) return;
        if (!Sp.isLogin()) {
            openLogin();
            return;
        }

        final boolean previous = following;
        final boolean target = !previous;
        // 先立即切换按钮，再在后台提交；失败时回滚并提示
        setFollowingUi(target);
        followBusy = true;

        if (followJob != null) followJob.cancel();
        followJob = Async.go(this, new Async.Task<Void>() {
            @Override
            public Void run() throws Exception {
                BiliApi.modifyFollow(mid, target);
                return null;
            }
        }, new Async.Callback<Void>() {
            @Override
            public void onSuccess(Void ignored) {
                followBusy = false;
                followJob = null;
                Toast.makeText(SpaceActivity.this,
                        target ? "已关注" : "已取消关注", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(Exception e) {
                followBusy = false;
                followJob = null;
                setFollowingUi(previous);
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                Toast.makeText(SpaceActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private boolean isSelf(long targetMid) {
        if (targetMid <= 0) return false;
        try {
            long me = Long.parseLong(Sp.get("uid", ""));
            return me > 0 && me == targetMid;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // ================= 顶部横向菜单：全部视频投稿 + 各合集 / 系列 =================

    private void bindVideosTab() {
        tabVideos.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectVideos();
            }
        });
        tabVideos.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                FocusEffect.scale(v, hasFocus);
                if (hasFocus) revealMenuItem(v);
            }
        });
    }

    private void selectVideos() {
        if (selectedCollection == null) {
            if (adapter.getItemCount() == 0 && !loading) loadMore();
            return;
        }
        selectedCollection = null;
        updateMenuStyles();
        focusListWhenLoaded = false;
        resetList();
        loadMore();
    }

    private boolean containsCollection(BiliApi.UpCollection target) {
        if (target == null) return false;
        for (BiliApi.UpCollection c : collections) {
            if (c.key().equals(target.key())) return true;
        }
        return false;
    }

    private void selectCollection(BiliApi.UpCollection target, boolean reload) {
        if (target == null) return;
        boolean changed = selectedCollection == null
                || !selectedCollection.key().equals(target.key());
        selectedCollection = target;
        updateMenuStyles();
        if (!reload) return;
        // 同一菜单项且已有内容时不重复清空；空态 / 失败后再点则重试
        if (!changed && adapter.getItemCount() > 0) return;
        focusListWhenLoaded = false;
        resetList();
        loadMore();
    }

    private void loadCollections() {
        if (collectionsLoading) return;
        if (collectionsJob != null) collectionsJob.cancel();
        collectionsLoading = true;
        collectionsLoaded = false;
        collections.clear();
        clearCollectionTabs();

        collectionsJob = Async.go(this, new Async.Task<List<BiliApi.UpCollection>>() {
            @Override
            public List<BiliApi.UpCollection> run() throws Exception {
                return BiliApi.upCollections(mid);
            }
        }, new Async.Callback<List<BiliApi.UpCollection>>() {
            @Override
            public void onSuccess(List<BiliApi.UpCollection> list) {
                collectionsLoading = false;
                collectionsJob = null;
                if (isFinishing() || isDestroyed()) return;
                collectionsLoaded = true;
                collections.clear();
                if (list != null) collections.addAll(list);
                buildCollectionMenu();
                if (selectedCollection != null && !containsCollection(selectedCollection)) {
                    selectedCollection = null;
                    updateMenuStyles();
                    resetList();
                    loadMore();
                }
            }

            @Override
            public void onError(Exception e) {
                collectionsLoading = false;
                collectionsJob = null;
                if (isFinishing() || isDestroyed()) return;
                // 合集 / 系列加载失败时保留「全部视频投稿」正常可用，不打断当前列表
                collectionsLoaded = false;
            }
        });
    }

    private void clearCollectionTabs() {
        collectionTabs.clear();
        for (int i = subMenuContainer.getChildCount() - 1; i >= 0; i--) {
            if (subMenuContainer.getChildAt(i) != tabVideos) {
                subMenuContainer.removeViewAt(i);
            }
        }
    }

    private void buildCollectionMenu() {
        clearCollectionTabs();
        for (int i = 0; i < collections.size(); i++) {
            final BiliApi.UpCollection c = collections.get(i);
            TextView tv = new TextView(this);
            tv.setText(c.menuLabel());
            tv.setTextSize(18);
            tv.setTextColor(tabVideos.getCurrentTextColor());
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setMaxWidth(dp(320));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(14), dp(4), dp(14), dp(4));
            tv.setBackgroundResource(R.drawable.bg_tab);
            tv.setFocusable(true);
            tv.setFocusableInTouchMode(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            tv.setLayoutParams(lp);
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    FocusEffect.scale(v, hasFocus);
                    if (hasFocus) revealMenuItem(v);
                }
            });
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (collectionsLoading) return;
                    selectCollection(c, true);
                }
            });
            subMenuContainer.addView(tv);
            collectionTabs.add(tv);
        }
        updateMenuStyles();
    }

    private void revealMenuItem(final View item) {
        if (subMenuScroll == null || item == null) return;
        subMenuScroll.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                int x = Math.max(0, item.getLeft() - dp(48));
                subMenuScroll.smoothScrollTo(x, 0);
            }
        });
    }

    private void updateMenuStyles() {
        boolean videos = selectedCollection == null;
        tabVideos.setSelected(videos);
        tabVideos.setAlpha(videos ? 1.0f : 0.55f);
        for (int i = 0; i < collectionTabs.size() && i < collections.size(); i++) {
            boolean active = selectedCollection != null
                    && collections.get(i).key().equals(selectedCollection.key());
            TextView tv = collectionTabs.get(i);
            tv.setSelected(active);
            tv.setAlpha(active ? 1.0f : 0.55f);
        }
    }

    private int selectedCollectionIndex() {
        if (selectedCollection == null) return -1;
        for (int i = 0; i < collections.size(); i++) {
            if (collections.get(i).key().equals(selectedCollection.key())) return i;
        }
        return -1;
    }

    private void restoreMenuFocusIfLost() {
        View focused = getCurrentFocus();
        if (focused != null && focused.getVisibility() == View.VISIBLE) return;
        int idx = selectedCollectionIndex();
        if (idx >= 0 && idx < collectionTabs.size()) {
            collectionTabs.get(idx).requestFocus();
        } else {
            tabVideos.requestFocus();
        }
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    /**
     * 查这个 UP 主是否在直播：在播就把头像下方的粉色「正在直播」角标亮起来，
     * 头像本身变成可聚焦、可点击的入口，点一下直接进直播间。
     */
    private void loadLiveStatus() {
        if (liveStatusJob != null) liveStatusJob.cancel();
        liveStatusJob = Async.go(this, new Async.Task<BiliApi.UpLive>() {
            @Override
            public BiliApi.UpLive run() throws Exception {
                return BiliApi.upLiveStatus(mid);
            }
        }, new Async.Callback<BiliApi.UpLive>() {
            @Override
            public void onSuccess(final BiliApi.UpLive live) {
                if (isFinishing() || isDestroyed()) return;
                if (live == null || !live.living || live.roomId <= 0) return;
                liveRoomId = live.roomId;
                liveTitle = TextUtils.isEmpty(live.title) ? "直播间" : live.title;
                liveBadge.setVisibility(View.VISIBLE);
                faceBox.setFocusable(true);
                faceBox.setFocusableInTouchMode(false);
                faceBox.setContentDescription("正在直播，按确定进入直播间");
                faceBox.setOnFocusChangeListener(FocusEffect.INSTANCE);
                faceBox.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        PlayerActivity.startLive(SpaceActivity.this, liveRoomId, liveTitle);
                    }
                });
            }

            @Override
            public void onError(Exception e) {
                // 查不到直播状态就当没在播，不影响页面
            }
        });
    }

    private void loadMore() {
        if (loading || !hasMore) return;
        final BiliApi.UpCollection coll = selectedCollection;
        final boolean collectionMode = coll != null;
        // 「全部视频投稿」接口对未登录游客返回 HTTP 412；
        // 合集和系列接口游客也能看，不拦登录
        if (!collectionMode && !Sp.isLogin()) {
            firstLoad = false;
            if (adapter.getItemCount() == 0) {
                showEmpty(NEED_LOGIN, EMPTY_LOGIN);
                emptyView.requestFocus();
            }
            return;
        }
        if (collectionMode && coll.id <= 0) return;

        loading = true;
        if (firstLoad) showEmpty(getString(R.string.loading), EMPTY_NONE);

        final int pn = pageNo;
        final int seq = listSeq;
        if (listJob != null) listJob.cancel();
        listJob = Async.go(this, new Async.Task<BiliApi.Page>() {
            @Override
            public BiliApi.Page run() throws Exception {
                if (collectionMode) {
                    return BiliApi.upCollectionVideos(mid, coll, pn);
                }
                return BiliApi.upVideos(mid, pn);
            }
        }, new Async.Callback<BiliApi.Page>() {
            @Override
            public void onSuccess(BiliApi.Page page) {
                if (isFinishing() || isDestroyed() || seq != listSeq) return;
                loading = false;
                firstLoad = false;
                if (page.items.isEmpty() && adapter.getItemCount() == 0) {
                    // 空结果没有下一页：不能保留 hasMore=true，否则点空态会拿同一页反复请求
                    hasMore = page.hasMore;
                    String empty = collectionMode
                            ? "该" + (coll.season ? "合集" : "系列") + "暂无视频"
                            : NO_VIDEOS;
                    showEmpty(empty, EMPTY_NONE);
                    return;
                }
                hideEmpty();
                if (collectionMode && !TextUtils.isEmpty(upName)) {
                    for (CardItem it : page.items) {
                        if (TextUtils.isEmpty(it.author)) it.author = upName;
                    }
                }
                adapter.addAll(page.items);
                hasMore = page.hasMore;
                pageNo = pn + 1;
                if (focusListWhenLoaded && adapter.getItemCount() == page.items.size()) {
                    focusListWhenLoaded = false;
                    focusFirstItem();
                } else if (!focusListWhenLoaded && adapter.getItemCount() == page.items.size()) {
                    restoreMenuFocusIfLost();
                }
            }

            @Override
            public void onError(Exception e) {
                if (isFinishing() || isDestroyed() || seq != listSeq) return;
                loading = false;
                firstLoad = false;
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (adapter.getItemCount() == 0) {
                    showEmpty(UiTexts.loadFailed(SpaceActivity.this, msg), EMPTY_RETRY);
                    focusEmptyIfNeeded();
                } else {
                    Toast.makeText(SpaceActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void resetList() {
        if (listJob != null) {
            listJob.cancel();
            listJob = null;
        }
        listSeq++;
        loading = false;
        firstLoad = true;
        hasMore = true;
        pageNo = 1;
        adapter.clear();
        recycler.scrollToPosition(0);
    }

    private void openLogin() {
        startActivity(new Intent(SpaceActivity.this, LoginActivity.class));
        Anim.open(SpaceActivity.this, Anim.PAGE_IN);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!collectionsLoaded && !collectionsLoading) loadCollections();
        boolean loginNow = Sp.isLogin();
        if (loginNow == lastLoginState) return;
        lastLoginState = loginNow;
        if (followJob != null) {
            followJob.cancel();
            followJob = null;
        }
        followBusy = false;
        // 关注关系随账号变化，登录 / 退出后重新拉一次名片与按钮状态
        loadUpInfo();

        // 合集 / 系列不依赖登录；正在看合集时保持当前菜单与列表
        if (selectedCollection != null) return;

        resetList();
        if (loginNow) {
            focusListWhenLoaded = true;
            hideEmpty();
            loadMore();
        } else {
            firstLoad = false;
            showEmpty(NEED_LOGIN, EMPTY_LOGIN);
            emptyView.requestFocus();
        }
    }

    /** 空态页按确定重试：重置分页后从第 1 页重新拉当前菜单。 */
    private void retryList() {
        if (loading) return;
        if (selectedCollection == null && !Sp.isLogin()) {
            showEmpty(NEED_LOGIN, EMPTY_LOGIN);
            emptyView.requestFocus();
            return;
        }
        resetList();
        focusListWhenLoaded = true;
        hideEmpty();
        loadMore();
    }

    private void showEmpty(String text, int mode) {
        emptyMode = mode;
        emptyView.setText(text);
        emptyView.setVisibility(View.VISIBLE);
        recycler.setVisibility(View.GONE);
    }

    private void hideEmpty() {
        emptyMode = EMPTY_NONE;
        emptyView.setVisibility(View.GONE);
        recycler.setVisibility(View.VISIBLE);
    }

    /** 失败空态出现后把焦点放到空态上；只从空焦点 / 列表 / 空态本身接管，不抢菜单的焦点。 */
    private void focusEmptyIfNeeded() {
        View f = getCurrentFocus();
        if (f == null || f == recycler || f == emptyView
                || (f != null && recycler.findContainingItemView(f) != null)) {
            emptyView.requestFocus();
        }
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

    /** v2.7：鼠标滚轮滚 UP 主视频网格 */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (TouchSupport.handleWheel(this, ev, recycler)) return true;
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    protected void onDestroy() {
        if (upInfoJob != null) upInfoJob.cancel();
        if (liveStatusJob != null) liveStatusJob.cancel();
        if (listJob != null) listJob.cancel();
        if (followJob != null) followJob.cancel();
        if (collectionsJob != null) collectionsJob.cancel();
        listSeq++;
        upInfoJob = null;
        liveStatusJob = null;
        listJob = null;
        followJob = null;
        collectionsJob = null;
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            Anim.backOut(this);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}


