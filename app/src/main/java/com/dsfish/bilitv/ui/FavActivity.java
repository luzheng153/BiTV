package com.dsfish.bilitv.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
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
 * 某个收藏夹里的视频列表（2.2 新增）。
 * 遥控器：方向键选卡片，OK 播放，返回键退出；失效视频点一下只提示不播。
 */
public class FavActivity extends AppCompatActivity {

    public static final String EXTRA_MEDIA_ID = "media_id";
    public static final String EXTRA_TITLE = "title";

    private static final int SPAN = 4;

    private RecyclerView recycler;
    private TextView emptyView;
    private TextView nameText, statText, btnBack;

    private CardAdapter adapter;
    private long mediaId;
    private int pageNo = 1;
    private boolean loading = false;
    private boolean hasMore = true;
    private boolean firstLoad = true;
    private Async.Job loadJob;

    public static void start(Context c, long mediaId, String title) {
        if (mediaId <= 0) {
            Toast.makeText(c, "收藏夹信息异常", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(c, FavActivity.class);
        i.putExtra(EXTRA_MEDIA_ID, mediaId);
        i.putExtra(EXTRA_TITLE, title);
        c.startActivity(i);
        Anim.open(c, Anim.PAGE_IN);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fav);

        Sp.init(this);
        Http.ensureBuvid();

        mediaId = getIntent().getLongExtra(EXTRA_MEDIA_ID, 0);
        String title = getIntent().getStringExtra(EXTRA_TITLE);

        recycler = findViewById(R.id.recycler);
        emptyView = findViewById(R.id.empty_view);
        nameText = findViewById(R.id.name);
        statText = findViewById(R.id.stat);
        btnBack = findViewById(R.id.btn_back);

        if (!TextUtils.isEmpty(title)) nameText.setText(title);

        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Anim.backOut(FavActivity.this);
            }
        });
        btnBack.setOnFocusChangeListener(FocusEffect.INSTANCE);

        adapter = new CardAdapter(this, false, new CardAdapter.OnItemClick() {
            @Override
            public void onClick(CardItem item) {
                if (item.invalid) {
                    Toast.makeText(FavActivity.this, "该视频已失效", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (item.type == CardItem.TYPE_VIDEO && !TextUtils.isEmpty(item.bvid)) {
                    PlayerActivity.startVideo(FavActivity.this, item.bvid, item.title, item.mid);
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
                if (loading) return;
                loadMore();
            }
        });

        loadMore();
    }

    private void loadMore() {
        if (loading || !hasMore) return;
        loading = true;
        if (firstLoad) showEmpty(getString(R.string.loading));

        final int pn = pageNo;
        if (loadJob != null) loadJob.cancel();
        loadJob = Async.go(this, new Async.Task<BiliApi.Page>() {
            @Override
            public BiliApi.Page run() throws Exception {
                return BiliApi.favVideos(mediaId, pn);
            }
        }, new Async.Callback<BiliApi.Page>() {
            @Override
            public void onSuccess(BiliApi.Page page) {
                if (isFinishing() || isDestroyed()) return;
                loading = false;
                firstLoad = false;
                if (page.items.isEmpty() && adapter.getItemCount() == 0) {
                    // 先更新翻页状态再返回：否则 hasMore 一直为 true、pageNo 一直为 1，
                    // 点空态会反复请求第 1 页
                    hasMore = page.hasMore;
                    pageNo = pn + 1;
                    if (page.total > 0) statText.setText(page.total + " 个视频");
                    showEmpty(page.hasMore
                            ? "这一页没有可显示的视频，按确定键继续翻下一页"
                            : "这个收藏夹还没有视频（音频和合集暂不显示）");
                    return;
                }
                hideEmpty();
                adapter.addAll(page.items);
                hasMore = page.hasMore;
                pageNo = pn + 1;
                // 接口给了总数就显示总数（翻页时不会跳来跳去），否则显示已加载数
                if (page.total > 0) statText.setText(page.total + " 个视频");
                else statText.setText(adapter.getItemCount() + " 个视频");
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
                    showEmpty(UiTexts.loadFailed(FavActivity.this, msg));
                } else {
                    Toast.makeText(FavActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            }
        });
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
            btnBack.requestFocus();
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

    /** v2.7：鼠标滚轮滚收藏夹里的视频网格 */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (TouchSupport.handleWheel(this, ev, recycler)) return true;
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    protected void onDestroy() {
        if (loadJob != null) {
            loadJob.cancel();
            loadJob = null;
        }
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


