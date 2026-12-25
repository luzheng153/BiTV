package com.dsfish.bilitv.player;

import android.app.Activity;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.Async;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放列表下半区的「相关视频」：按 bvid 加载、失败重试、渲染行、焦点落点，
 * 以及预取下一集 / 下一条时等相关推荐第一条的回调。
 */
final class PlaylistRelatedController {

    interface Host {
        boolean isVideoMode();

        String getBvid();

        boolean isAlive();

        boolean isPanelOpen();

        void playVideo(String bvid, String title);

        void setUpMid(long mid);
    }

    interface OnFirstRelated {
        void onFirstRelated(CardItem item);
    }

    private static final String RELATED_TAG = "related";

    private final Activity activity;
    private final LinearLayout nextItems;
    private final Host host;

    /** 相关视频（右侧面板下半区；单 P 视频整个面板就是它） */
    private final List<CardItem> relatedItems = new ArrayList<>();
    private String relatedBvid = "";
    private int relatedSeq = 0;
    private Async.Job relatedJob;
    private boolean relatedLoading = false;
    private boolean relatedError = false;
    /** 等相关推荐加载完的调用方；预取与「跳过充电专属」可能同时在等，用列表避免后到的覆盖前一个 */
    private static final class Waiter {
        final OnFirstRelated cb;
        final java.util.Set<String> exclude;

        Waiter(OnFirstRelated cb, java.util.Set<String> exclude) {
            this.cb = cb;
            this.exclude = exclude;
        }
    }

    private final List<Waiter> relatedWaiters = new ArrayList<>();
    /** 上一次渲染时上方是否有分 P 行：重试时沿用，避免滚动面板状态变化 */
    private boolean pagesAbove = false;

    PlaylistRelatedController(Activity activity, LinearLayout nextItems, Host host) {
        this.activity = activity;
        this.nextItems = nextItems;
        this.host = host;
    }

    boolean isRelatedTag(Object tag) {
        return RELATED_TAG.equals(tag);
    }

    /** 单 P / 最后一 P 播完后，下一条是相关推荐第一条；这里提前触发相关推荐加载并回调第一条。 */
    void requestFirstRelated(OnFirstRelated cb) {
        requestRelated(cb, null);
    }

    /** 同 requestFirstRelated，但跳过 exclude 里的 bvid（充电专属自动跳过时用，避免来回切同几个视频）。 */
    void requestFirstRelatedExcluding(OnFirstRelated cb, java.util.Set<String> exclude) {
        requestRelated(cb, exclude);
    }

    private void requestRelated(OnFirstRelated cb, java.util.Set<String> exclude) {
        if (cb == null || !host.isVideoMode()) return;
        final String bvid = host.getBvid();
        if (TextUtils.isEmpty(bvid)) return;
        if (bvid.equals(relatedBvid)) {
            if (relatedLoading) {
                relatedWaiters.add(new Waiter(cb, exclude));
            } else {
                // 已经加载过但不是加载中：直接回调当前结果（为空 / 失败时回 null），避免调用方停在等待
                cb.onFirstRelated(pickRelated(exclude));
            }
            return;
        }
        relatedWaiters.add(new Waiter(cb, exclude));
        loadIfNeeded();
    }

    /** 从已加载的相关推荐里挑第一条不在 exclude 里的视频；exclude 为 null 时就是第一条。 */
    private CardItem pickRelated(java.util.Set<String> exclude) {
        for (CardItem c : relatedItems) {
            if (c == null || TextUtils.isEmpty(c.bvid)) continue;
            if (exclude != null && exclude.contains(c.bvid)) continue;
            return c;
        }
        return null;
    }

    private void notifyWaiters(boolean success) {
        if (relatedWaiters.isEmpty()) return;
        List<Waiter> waiters = new ArrayList<>(relatedWaiters);
        relatedWaiters.clear();
        for (Waiter w : waiters) {
            w.cb.onFirstRelated(success ? pickRelated(w.exclude) : null);
        }
    }

    /** 拉当前视频的相关推荐（每个 bvid 只拉一次；失败可手动重试）。 */
    void loadIfNeeded() {
        if (!host.isVideoMode()) return;
        final String bvid = host.getBvid();
        if (TextUtils.isEmpty(bvid)) return;
        if (bvid.equals(relatedBvid)) return;
        relatedBvid = bvid;
        relatedItems.clear();
        relatedError = false;
        relatedLoading = true;
        final int seq = ++relatedSeq;
        final String want = bvid;
        if (relatedJob != null) relatedJob.cancel();
        relatedJob = Async.go(activity, new Async.Task<List<CardItem>>() {
            @Override
            public List<CardItem> run() throws Exception {
                return BiliApi.related(want);
            }
        }, new Async.Callback<List<CardItem>>() {
            @Override
            public void onSuccess(List<CardItem> list) {
                if (!host.isAlive()) return;
                if (seq != relatedSeq || !want.equals(relatedBvid)) return;
                relatedLoading = false;
                relatedItems.clear();
                if (list != null) relatedItems.addAll(list);
                notifyWaiters(true);
                if (host.isPanelOpen()) {
                    append();
                    focusIfNeeded();
                }
            }

            @Override
            public void onError(Exception e) {
                if (!host.isAlive()) return;
                if (seq != relatedSeq || !want.equals(relatedBvid)) return;
                relatedLoading = false;
                relatedError = true;
                notifyWaiters(false);
                if (host.isPanelOpen()) {
                    append();
                    focusIfNeeded();
                }
            }
        });
    }

    /** 结果晚到时面板已开着但还没有可聚焦行（单 P 加载中）：把焦点交给第一条相关视频。 */
    void focusIfNeeded() {
        if (!host.isPanelOpen()) return;
        if (nextItems.hasFocus()) return;
        final View f = firstFocusable();
        if (f != null) f.post(new Runnable() {
            @Override
            public void run() {
                if (host.isPanelOpen() && !nextItems.hasFocus()) {
                    f.requestFocus();
                }
            }
        });
    }

    private View firstFocusable() {
        if (nextItems == null) return null;
        for (int i = 0; i < nextItems.getChildCount(); i++) {
            View v = nextItems.getChildAt(i);
            if (v.isFocusable()) return v;
        }
        return null;
    }

    /** 只重建「相关视频」那一块（tag = RELATED_TAG），分 P 行与焦点不动。 */
    void append() {
        append(pagesAbove);
    }

    void append(boolean paged) {
        if (nextItems == null) return;
        pagesAbove = paged;
        for (int i = nextItems.getChildCount() - 1; i >= 0; i--) {
            View v = nextItems.getChildAt(i);
            if (RELATED_TAG.equals(v.getTag())) nextItems.removeViewAt(i);
        }
        if (relatedLoading && relatedItems.isEmpty()) {
            nextItems.addView(relatedNote(paged ? "相关视频 · 加载中…" : "正在加载相关视频…"));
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
                    loadIfNeeded();
                    append();
                }
            });
            nextItems.addView(retry);
            return;
        }
        if (relatedItems.isEmpty()) {
            nextItems.addView(relatedNote(host.getBvid() != null && host.getBvid().equals(relatedBvid)
                    ? "没有相关视频" : "相关视频未加载"));
            return;
        }
        if (paged) nextItems.addView(relatedNote("相关视频"));
        for (int i = 0; i < relatedItems.size(); i++) {
            final CardItem c = relatedItems.get(i);
            if (c == null || TextUtils.isEmpty(c.bvid)) continue;
            TextView row = new TextView(activity);
            row.setTag(RELATED_TAG);
            SpannableStringBuilder sb = new SpannableStringBuilder();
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
                sb.setSpan(new ForegroundColorSpan(0xFFAAAAAA),
                        st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new AbsoluteSizeSpan(dp(12)),
                        st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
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
                    host.playVideo(c.bvid, c.title);
                    if (c.mid > 0) host.setUpMid(c.mid);       // 换视频后 UP 主也跟着换
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(2);
            nextItems.addView(row, lp);
        }
    }

    /** 相关视频区的说明 / 加载中 / 失败提示行（不可聚焦，除重试时由调用方打开）。 */
    private TextView relatedNote(String text) {
        TextView tv = new TextView(activity);
        tv.setTag(RELATED_TAG);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTextColor(0xFFFF9EC4);
        tv.setPadding(dp(12), dp(12), dp(12), dp(6));
        tv.setFocusable(false);
        return tv;
    }

    /** 换了一个视频：清空旧相关推荐，取消在飞请求 */
    void resetForVideo() {
        relatedBvid = "";
        relatedItems.clear();
        relatedSeq++;
        if (relatedJob != null) {
            relatedJob.cancel();
            relatedJob = null;
        }
        relatedLoading = false;
        relatedError = false;
        relatedWaiters.clear();
    }

    void destroy() {
        relatedWaiters.clear();
        relatedSeq++;
        if (relatedJob != null) {
            relatedJob.cancel();
            relatedJob = null;
        }
    }

    private int dp(float v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }
}