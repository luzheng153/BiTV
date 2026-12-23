package com.dsfish.bilitv.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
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

/**
 * UP 主个人空间：展示头像/昵称/签名/粉丝数，下方是该 UP 主的投稿视频列表。
 * 遥控器：方向键选卡片，OK 播放，返回键退出。
 */
public class SpaceActivity extends AppCompatActivity {

    public static final String EXTRA_MID = "mid";
    public static final String EXTRA_NAME = "name";

    private static final int SPAN = 4;

    private RecyclerView recycler;
    private TextView emptyView;
    private ImageView face;
    /** 头像外框：UP 主直播时可聚焦、可点进直播间 */
    private View faceBox;
    private TextView nameText, signText, statText, btnBack;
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
    private boolean lastLoginState;
    private static final String NEED_LOGIN = "投稿列表需要登录，按确定键登录";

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

        if (!TextUtils.isEmpty(upName)) nameText.setText(upName);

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
                if (!Sp.isLogin()) {
                    openLogin();
                    return;
                }
                loadMore();
            }
        });

        loadUpInfo();
        loadLiveStatus();
        loadMore();
    }

    private void loadUpInfo() {
        if (upInfoJob != null) upInfoJob.cancel();
        upInfoJob = Async.go(this, new Async.Task<BiliApi.Up>() {
            @Override
            public BiliApi.Up run() throws Exception {
                return BiliApi.upInfo(mid);
            }
        }, new Async.Callback<BiliApi.Up>() {
            @Override
            public void onSuccess(BiliApi.Up up) {
                if (isFinishing() || isDestroyed()) return;
                if (!TextUtils.isEmpty(up.name)) nameText.setText(up.name);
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
            }

            @Override
            public void onError(Exception e) {
                // 头部信息失败不影响视频列表
            }
        });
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
        // 投稿列表接口对未登录游客返回 HTTP 412（SpaceActivity 的说明也写明了需要登录），
        // 这里直接给明确提示，不再把原始 412 文案甩到空态页上
        if (!Sp.isLogin()) {
            firstLoad = false;
            if (adapter.getItemCount() == 0) showEmpty(NEED_LOGIN);
            return;
        }
        loading = true;
        if (firstLoad) showEmpty(getString(R.string.loading));

        final int pn = pageNo;
        if (listJob != null) listJob.cancel();
        listJob = Async.go(this, new Async.Task<BiliApi.Page>() {
            @Override
            public BiliApi.Page run() throws Exception {
                return BiliApi.upVideos(mid, pn);
            }
        }, new Async.Callback<BiliApi.Page>() {
            @Override
            public void onSuccess(BiliApi.Page page) {
                if (isFinishing() || isDestroyed()) return;
                loading = false;
                firstLoad = false;
                if (page.items.isEmpty() && adapter.getItemCount() == 0) {
                    showEmpty("该 UP 主暂无投稿视频");
                    return;
                }
                hideEmpty();
                adapter.addAll(page.items);
                hasMore = page.hasMore;
                pageNo = pn + 1;
                if (adapter.getItemCount() == page.items.size()) {
                    focusFirstItem();
                }
            }

            @Override
            public void onError(Exception e) {
                if (isFinishing() || isDestroyed()) return;
                loading = false;
                firstLoad = false;
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (adapter.getItemCount() == 0) {
                    showEmpty(UiTexts.loadFailed(SpaceActivity.this, msg));
                } else {
                    Toast.makeText(SpaceActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void openLogin() {
        startActivity(new Intent(SpaceActivity.this, LoginActivity.class));
        Anim.open(SpaceActivity.this, Anim.PAGE_IN);
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean loginNow = Sp.isLogin();
        if (loginNow == lastLoginState) return;
        lastLoginState = loginNow;
        if (listJob != null) {
            listJob.cancel();
            listJob = null;
        }
        loading = false;
        pageNo = 1;
        hasMore = true;
        adapter.clear();
        if (loginNow) {
            firstLoad = true;
            hideEmpty();
            loadMore();
        } else {
            firstLoad = false;
            showEmpty(NEED_LOGIN);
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
        upInfoJob = null;
        liveStatusJob = null;
        listJob = null;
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


