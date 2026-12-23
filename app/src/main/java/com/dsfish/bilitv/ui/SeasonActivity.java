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
 * 番剧 / 影视详情：上方是封面、标题、评分、简介，下方是剧集列表。
 * 遥控器：方向键选集，OK 播放，返回键退出。
 */
public class SeasonActivity extends AppCompatActivity {

    public static final String EXTRA_SEASON = "season";
    public static final String EXTRA_EP = "ep";
    public static final String EXTRA_NAME = "name";
    /** 历史卡片带的续播位置（毫秒）与对应的 ep_id */
    public static final String EXTRA_RESUME_MS = "resume_ms";
    public static final String EXTRA_RESUME_EP = "resume_ep";

    private static final int SPAN = 4;

    private RecyclerView recycler;
    private TextView emptyView;
    private ImageView cover;
    private TextView nameText, subText, descText, btnBack;

    private CardAdapter adapter;
    private long seasonId;
    private long epId;
    /** 历史卡片进入时带的续播位置（毫秒，0 = 从头播） */
    private long resumeMs;
    private long resumeEpId;
    private String seasonName;
    private Async.Job loadJob;

    public static void start(Context c, long seasonId, String name) {
        start(c, seasonId, name, 0);
    }

    public static void start(Context c, long seasonId, String name, long resumeMs) {
        Intent i = new Intent(c, SeasonActivity.class);
        i.putExtra(EXTRA_SEASON, seasonId);
        i.putExtra(EXTRA_NAME, name);
        i.putExtra(EXTRA_RESUME_MS, resumeMs);
        c.startActivity(i);
        Anim.open(c, Anim.PAGE_IN);
    }

    /** 只有 ep_id（历史记录里的番剧）时用 */
    public static void startByEp(Context c, long epId, String name) {
        startByEp(c, epId, name, 0);
    }

    public static void startByEp(Context c, long epId, String name, long resumeMs) {
        Intent i = new Intent(c, SeasonActivity.class);
        i.putExtra(EXTRA_EP, epId);
        i.putExtra(EXTRA_NAME, name);
        i.putExtra(EXTRA_RESUME_MS, resumeMs);
        i.putExtra(EXTRA_RESUME_EP, epId);
        c.startActivity(i);
        Anim.open(c, Anim.PAGE_IN);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_season);

        Sp.init(this);
        Http.ensureBuvid();

        seasonId = getIntent().getLongExtra(EXTRA_SEASON, 0);
        epId = getIntent().getLongExtra(EXTRA_EP, 0);
        seasonName = getIntent().getStringExtra(EXTRA_NAME);
        resumeMs = getIntent().getLongExtra(EXTRA_RESUME_MS, 0);
        resumeEpId = getIntent().getLongExtra(EXTRA_RESUME_EP, 0);

        recycler = findViewById(R.id.recycler);
        emptyView = findViewById(R.id.empty_view);
        cover = findViewById(R.id.cover);
        nameText = findViewById(R.id.name);
        subText = findViewById(R.id.sub);
        descText = findViewById(R.id.desc);
        btnBack = findViewById(R.id.btn_back);

        if (!TextUtils.isEmpty(seasonName)) nameText.setText(seasonName);

        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Anim.backOut(SeasonActivity.this);
            }
        });
        btnBack.setOnFocusChangeListener(FocusEffect.INSTANCE);

        adapter = new CardAdapter(this, false, new CardAdapter.OnItemClick() {
            @Override
            public void onClick(CardItem item) {
                if (item.epId > 0) {
                    long resume = (resumeMs > 0 && resumeEpId > 0 && item.epId == resumeEpId)
                            ? resumeMs : 0;
                    PlayerActivity.startPgc(SeasonActivity.this, seasonId, item.epId,
                            item.title, resume);
                }
            }
        });
        recycler.setLayoutManager(new GridLayoutManager(this, SPAN));
        recycler.setAdapter(adapter);
        recycler.setItemAnimator(null);

        emptyView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                load();
            }
        });

        load();
    }

    private void load() {
        showEmpty(getString(R.string.loading));
        if (loadJob != null) loadJob.cancel();
        loadJob = Async.go(this, new Async.Task<BiliApi.Season>() {
            @Override
            public BiliApi.Season run() throws Exception {
                if (seasonId > 0) return BiliApi.pgcSeason(seasonId);
                if (epId > 0) return BiliApi.pgcSeasonByEp(epId);
                throw new Exception("缺少番剧信息");
            }
        }, new Async.Callback<BiliApi.Season>() {
            @Override
            public void onSuccess(BiliApi.Season season) {
                if (isFinishing() || isDestroyed()) return;
                seasonId = season.seasonId;
                if (!TextUtils.isEmpty(season.title)) nameText.setText(season.title);

                StringBuilder s = new StringBuilder();
                if (!TextUtils.isEmpty(season.rating)) s.append("评分 ").append(season.rating);
                if (!TextUtils.isEmpty(season.subtitle)) {
                    if (s.length() > 0) s.append(" · ");
                    s.append(season.subtitle);
                }
                s.append(" · 共 ").append(season.episodes.size()).append(" 集");
                subText.setText(s.toString());

                if (!TextUtils.isEmpty(season.evaluate)) {
                    descText.setVisibility(View.VISIBLE);
                    descText.setText(season.evaluate.trim());
                } else {
                    descText.setVisibility(View.GONE);
                }
                if (!TextUtils.isEmpty(season.cover)) {
                    CardAdapter.loadImage(SeasonActivity.this, cover, season.cover);
                }

                List<CardItem> items = new ArrayList<>();
                for (BiliApi.Ep ep : season.episodes) {
                    CardItem c = new CardItem();
                    c.type = CardItem.TYPE_VIDEO;
                    c.seasonId = season.seasonId;
                    c.epId = ep.epId;
                    c.bvid = ep.bvid;
                    c.title = epTitle(ep);
                    c.cover = ep.cover;
                    c.badge = BiliApi.formatDuration(ep.durationMs / 1000);
                    c.corner = ep.badge;
                    c.author = "";
                    items.add(c);
                }
                adapter.clear();
                adapter.addAll(items);
                hideEmpty();
                focusFirstItem();
            }

            @Override
            public void onError(Exception e) {
                if (isFinishing() || isDestroyed()) return;
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                showEmpty(UiTexts.loadFailed(SeasonActivity.this, msg));
            }
        });
    }

    /** 剧集标题：数字序号补成「第 N 话」 */
    private static String epTitle(BiliApi.Ep ep) {
        String idx = ep.index == null ? "" : ep.index.trim();
        String longTitle = ep.longTitle == null ? "" : ep.longTitle.trim();
        String head;
        if (idx.isEmpty()) {
            head = "";
        } else if (isNumber(idx)) {
            head = "第" + idx + "话";
        } else {
            head = idx;
        }
        if (head.isEmpty()) return longTitle;
        if (longTitle.isEmpty()) return head;
        return head + " " + longTitle;
    }

    private static boolean isNumber(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return !s.isEmpty();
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

    /** v2.7：鼠标滚轮滚剧集网格 */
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
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            // 列表首行按上 → 焦点回「返回」按钮。
            // 必须看「当前焦点条目」是不是首行：以前用 findFirstVisibleItemPosition() < SPAN，
            // 首行还可见时第二行按上也会直接跳到返回按钮
            View focused = getCurrentFocus();
            if (focused != null && focused.getParent() == recycler) {
                LinearLayoutManager lm = (LinearLayoutManager) recycler.getLayoutManager();
                int pos = recycler.getChildAdapterPosition(focused);
                if (lm != null && pos >= 0 && pos < SPAN) {
                    btnBack.requestFocus();
                    return true;
                }
            }
        }
        return super.onKeyDown(keyCode, event);
    }
}


