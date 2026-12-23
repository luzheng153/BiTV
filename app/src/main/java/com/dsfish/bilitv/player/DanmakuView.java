package com.dsfish.bilitv.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.util.LruCache;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;

import com.dsfish.bilitv.api.Danmaku;

import java.util.ArrayList;
import java.util.List;

/**
 * 弹幕渲染层：直接画在视频上方，不拦截遥控器按键。
 *
 * 位置完全由播放进度驱动 —— 每帧调用 update(playerPosition)，
 * 所以暂停时弹幕会跟着停住，快进/快退后自动重新对齐。
 *
 * 性能（针对 S905L 这类低端盒子）：
 * - 文字在「上屏那一刻」渲染成一张贴图并缓存，之后每帧只做 drawBitmap，
 *   避免每帧对 10 条弹幕做 20 次描边文字光栅化（描边文字在 HWUI 里走路径渲染，最费）；
 * - 只重绘画面顶部 80% 的弹幕区，不惊动视频下方的整块窗口；
 * - 进度不变（暂停）且没有新增/移除时直接跳过重绘。
 *
 * 规则：
 * - 滚动弹幕匀速横穿屏幕（7 秒走完屏宽），同一行不重叠；
 * - 顶部 / 底部弹幕居中停留 4 秒；
 * - 同屏条数达到上限时，新弹幕直接丢弃（不排队），保证不超上限；
 * - 只画在画面上方 80% 区域，不压住底部控制条。
 */
public class DanmakuView extends View {

    /** 滚动弹幕横穿屏幕耗时 */
    private static final float SCROLL_MS = 7000f;
    /** 顶部 / 底部弹幕停留时长 */
    private static final long FIXED_MS = 4000L;
    /** 行高 = 字号 × 该系数 */
    private static final float ROW_RATIO = 1.35f;
    /** 只占用画面上方 80% */
    private static final float AREA_RATIO = 0.80f;
    /** 底部固定弹幕占几行 */
    private static final int BOTTOM_ROWS = 3;
    /** 寻址阈值：进度前后跳变超过该值视为快进/快退，重新对齐 */
    private static final long SEEK_MS = 700L;
    /** 贴图缓存上限（按内存算，约 16MB，超出按 LRU 淘汰） */
    private static final int CACHE_BYTES = 16 * 1024 * 1024;
    /** 单张贴图最大宽度，防止超长弹幕吃内存 */
    private static final int BMP_MAX_W = 2048;

    private static class Active {
        Danmaku.Item item;
        Bitmap bmp;
        int padLeft;
        long startPos;
        float width;
        int row;
        boolean fixed;
    }

    private final List<Danmaku.Item> all = new ArrayList<>();
    private final List<Active> active = new ArrayList<>();

    private int nextIndex = 0;
    private long lastPos = -1;

    private boolean enabled = true;
    private float textSizePx = 48f;
    private int alphaPct = 80;
    private int maxCount = 10;

    /** 只用于量文字 / 一次性渲染贴图，不参与逐帧绘制 */
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 逐帧贴图用的画笔，只改 alpha */
    private final Paint bitmapPaint = new Paint();

    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(CACHE_BYTES) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    /** 预渲染线程：提前把 3 秒内要上屏的弹幕画成贴图，避免上屏瞬间占用 UI 线程 */
    private final java.util.concurrent.ExecutorService prefetcher =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.Set<String> queued =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    /** 每次清缓存递增；排队中的预渲染任务凭它判断结果是否已过期，避免清完又被写回 LRU */
    private volatile int cacheEpoch = 0;
    /** 预渲染线程专用的画笔（Paint 不是线程安全的，不能和 UI 线程共用） */
    private final Paint bgFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 预渲染提前量 */
    private static final long PREFETCH_AHEAD_MS = 3000L;
    /** 单帧最多提交几条预渲染，防止刷爆线程池 */
    private static final int PREFETCH_MAX = 16;

    private int rowCount = 1;
    private float rowHeight = 60f;
    private float rowTop = 0f;
    private float speed = 0.25f;
    private long[] rowFreeAt = new long[1];

    public DanmakuView(Context context) {
        super(context);
        init();
    }

    public DanmakuView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DanmakuView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        // 纯展示：不抢焦点、不吃点击，遥控器按键照常传给播放器
        setClickable(false);
        setFocusable(false);
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(Color.BLACK);
        // 贴图和屏幕 1:1，关掉双线性过滤省一次采样
        bitmapPaint.setFilterBitmap(false);
        applySettings(enabled, 24, alphaPct, maxCount);
    }

    /** 应用设置：开关 / 字号(sp) / 透明度(0-100) / 同屏上限 */
    public void applySettings(boolean on, int sizeSp, int alpha, int max) {
        enabled = on;
        alphaPct = Math.max(0, Math.min(100, alpha));
        maxCount = Math.max(1, max);
        textSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp,
                getResources().getDisplayMetrics());
        fillPaint.setTextSize(textSizePx);
        strokePaint.setTextSize(textSizePx);
        strokePaint.setStrokeWidth(Math.max(2f, textSizePx * 0.08f));
        bgFill.setTextSize(textSizePx);
        bgStroke.setTextSize(textSizePx);
        bgStroke.setStrokeWidth(Math.max(2f, textSizePx * 0.08f));
        bgStroke.setColor(Color.BLACK);
        // 字号变了，旧贴图全部作废
        active.clear();
        dropCache();
        recomputeRows();
        invalidate();
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 载入弹幕（按时间升序） */
    public void setData(List<Danmaku.Item> items) {
        all.clear();
        if (items != null) all.addAll(items);
        active.clear();
        nextIndex = 0;
        lastPos = -1;
        invalidate();
    }

    /** 直播模式：实时追加一条弹幕（时间轴用外部喂进来的时钟） */
    public void addItem(Danmaku.Item it) {
        if (it == null || it.text == null || it.text.isEmpty()) return;
        all.add(it);
        if (all.size() > 3000) {
            // 只保留最近的，避免长时间直播越积越多
            all.subList(0, 1000).clear();
            nextIndex = Math.max(0, nextIndex - 1000);
        }
    }

    public void clear() {
        all.clear();
        active.clear();
        nextIndex = 0;
        lastPos = -1;
        invalidate();
    }

    public int totalCount() {
        return all.size();
    }

    public int activeCount() {
        return active.size();
    }

    /** 播放进度变化时调用 */
    public void update(long pos) {
        if (!enabled) {
            // 关着弹幕时不要推进 lastPos：否则重新打开时 seek=false，
            // 关闭期间积压的弹幕（nextIndex 还停在关闭前）会一次性全刷出来
            if (!active.isEmpty()) {
                active.clear();
                invalidate();
            }
            lastPos = -1;
            return;
        }
        if (all.isEmpty() || getWidth() <= 0 || getHeight() <= 0) {
            if (!active.isEmpty()) {
                active.clear();
                invalidate();
            }
            lastPos = pos;
            return;
        }

        boolean changed = false;
        // 快进 / 快退都不该把跳过的弹幕一次性补上（尤其固定弹幕会刷一屏）
        boolean seek = lastPos < 0 || Math.abs(pos - lastPos) > SEEK_MS;
        if (seek) {
            active.clear();
            // lowerBound 取第一条 timeMs >= pos 的弹幕，跳过的全部丢弃
            nextIndex = lowerBound(pos);
            java.util.Arrays.fill(rowFreeAt, 0L);
            changed = true;
        }
        boolean moved = pos != lastPos;
        lastPos = pos;

        // 生成：时间点已到的弹幕依次上屏
        while (nextIndex < all.size() && all.get(nextIndex).timeMs <= pos) {
            Danmaku.Item it = all.get(nextIndex++);
            if (it.text == null || it.text.isEmpty()) continue;
            if (active.size() >= maxCount) continue;   // 达到上限，丢弃
            if (spawn(it, pos)) changed = true;
        }

        // 清理：已经滚出屏幕 / 停留结束的
        for (int i = active.size() - 1; i >= 0; i--) {
            if (isDone(active.get(i), pos)) {
                active.remove(i);
                changed = true;
            }
        }
        // 暂停且画面无变化时不必重绘
        if (moved || changed) invalidateDanmaku();
        prefetch(pos);
    }

    /** 提前把接下来要上屏的弹幕渲染好，上屏时直接命中缓存，不卡 UI 线程 */
    private void prefetch(long pos) {
        int done = 0;
        for (int i = nextIndex; i < all.size() && done < PREFETCH_MAX; i++) {
            Danmaku.Item it = all.get(i);
            if (it.timeMs > pos + PREFETCH_AHEAD_MS) break;
            if (it.text == null || it.text.isEmpty()) continue;
            final String text;
            final int color;
            final String key;
            try {
                text = it.text;
                color = it.color;
                key = keyOf(text, color);
            } catch (Exception e) {
                continue;
            }
            Bitmap hit = cache.get(key);
            if (hit != null && !hit.isRecycled()) continue;
            final int epoch = cacheEpoch;
            final String queueKey = epoch + "|" + key;
            if (!queued.add(queueKey)) continue;
            done++;
            try {
                prefetcher.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            rasterize(text, color, bgFill, bgStroke, epoch);
                        } catch (Throwable ignored) {
                            // 预渲染失败无所谓，上屏时会同步补画
                        } finally {
                            queued.remove(queueKey);
                        }
                    }
                });
            } catch (Exception e) {
                queued.remove(queueKey);
            }
        }
    }

    /** 只把弹幕区标脏，不重绘整个窗口 */
    private void invalidateDanmaku() {
        int w = getWidth();
        int bottom = (int) (getHeight() * AREA_RATIO) + 4;
        if (w <= 0 || bottom <= 0) {
            invalidate();
            return;
        }
        invalidate(0, 0, w, bottom);
    }

    private boolean spawn(Danmaku.Item it, long pos) {
        int row = pickRow(pos, it.mode == 4);
        if (row < 0) return false;            // 没有空行，丢弃
        Bitmap bmp = rasterize(it.text, it.color, fillPaint, strokePaint);
        if (bmp == null) return false;

        Active a = new Active();
        a.item = it;
        a.startPos = pos;
        a.bmp = bmp;
        a.padLeft = Math.max(2, (int) Math.ceil(strokePaint.getStrokeWidth()));
        a.width = bmp.getWidth() - a.padLeft * 2;
        a.fixed = it.mode == 4 || it.mode == 5;
        a.row = row;
        active.add(a);
        if (a.fixed) {
            rowFreeAt[row] = pos + FIXED_MS;
        } else {
            // 上一条的尾巴完全进入屏幕后，这一行才允许放下一条
            rowFreeAt[row] = pos + (long) ((a.width + textSizePx) / speed);
        }
        return true;
    }

    /**
     * 把一条弹幕（描边 + 填充）渲染成贴图并缓存。
     * 命中缓存时几乎零成本，重复内容（常见短句）能显著复用。
     * UI 线程用 fillPaint/strokePaint，预渲染线程用 bgFill/bgStroke，
     * 两套画笔互不干扰（Paint 不是线程安全的）。
     */
    private String keyOf(String text, int color) {
        return getWidth() + "|" + (int) textSizePx + "|" + (color & 0xFFFFFF) + "|" + text;
    }

    private Bitmap rasterize(String text, int color, Paint fp, Paint sp) {
        return rasterize(text, color, fp, sp, cacheEpoch);
    }

    private Bitmap rasterize(String text, int color, Paint fp, Paint sp, int epoch) {
        if (epoch != cacheEpoch) return null;
        String key = keyOf(text, color);
        Bitmap hit = cache.get(key);
        if (hit != null && !hit.isRecycled()) return hit;

        // 每帧共用的画笔不能改，复制两份：超长弹幕自动缩字号，保证整句都画得下
        TextPaint f = new TextPaint(fp);
        Paint st = new Paint(sp);
        // 上限取「屏幕宽 - 边距」，超长弹幕按屏宽缩字号，整句都放得下
        float maxW = Math.min(BMP_MAX_W - 24f, getWidth() - 32f);
        if (maxW < 200f) maxW = 200f;
        float tw = f.measureText(text);
        float size = textSizePx;
        if (tw > maxW) {
            size = Math.max(textSizePx * 0.6f, textSizePx * (maxW / tw));
            f.setTextSize(size);
            st.setTextSize(size);
            st.setStrokeWidth(Math.max(1.5f, size * 0.08f));
            tw = f.measureText(text);
            if (tw > maxW) {
                text = TextUtils.ellipsize(text, f, maxW, TextUtils.TruncateAt.END).toString();
                tw = f.measureText(text);
            }
        }

        int pad = Math.max(2, (int) Math.ceil(st.getStrokeWidth()));
        int bw = (int) Math.ceil(tw) + pad * 2;
        if (bw <= 0) return null;
        int bh = Math.max(1, (int) Math.ceil(size * 1.28f));

        Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            return null;                       // 记忆紧张就丢掉这条，不影响播放
        }
        Canvas c = new Canvas(bmp);
        Paint.FontMetrics fm = f.getFontMetrics();
        float baseline = (bh - (fm.bottom - fm.top)) / 2f - fm.top;
        f.setColor(color | 0xFF000000);
        st.setColor(Color.BLACK);
        // 先描黑边再填色，白色弹幕在亮画面上也能看清
        c.drawText(text, pad, baseline, st);
        c.drawText(text, pad, baseline, f);
        // 绘制期间缓存可能被 applySettings / releaseCache / onSizeChanged 清过：
        // UI 线程调用时 epoch 不会变；预渲染任务过期就丢掉，不写回缓存
        if (epoch != cacheEpoch) return null;
        cache.put(key, bmp);
        return bmp;
    }

    private void dropCache() {
        cacheEpoch++;
        cache.evictAll();
        queued.clear();
    }

    /**
     * 页面不可见时把贴图缓存还给系统。
     * 单这一项上限就是 16MB；播放页被空间/详情页压在下面时不清，
     * 叠两三层播放页就能把 2GB 盒子的堆吃穿。
     * 缓存淘汰不 recycle（正在上屏的 Active 还引用着），所以这里安全。
     */
    public void releaseCache() {
        active.clear();
        dropCache();
        lastPos = -1;       // 回来时按当前进度重新对齐，不会把跳过的弹幕一次性补上
        if (rowFreeAt != null) java.util.Arrays.fill(rowFreeAt, 0L);
        invalidate();
    }

    /** 找一条空闲行；bottom=true 时只在底部几行里找 */
    private int pickRow(long pos, boolean bottom) {
        int scrollEnd = Math.max(1, rowCount - BOTTOM_ROWS);
        int from = bottom ? scrollEnd : 0;
        int to = bottom ? rowCount : scrollEnd;
        for (int i = from; i < to; i++) {
            if (rowFreeAt[i] <= pos) return i;
        }
        return -1;
    }

    private boolean isDone(Active a, long pos) {
        long dt = pos - a.startPos;
        if (dt < 0) return false;
        if (a.fixed) return dt > FIXED_MS;
        return dt > (long) ((getWidth() + a.width) / speed);
    }

    /** 第一个 timeMs >= pos 的下标 */
    private int lowerBound(long pos) {
        int lo = 0, hi = all.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (all.get(mid).timeMs < pos) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private void recomputeRows() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        rowHeight = textSizePx * ROW_RATIO;
        rowTop = textSizePx * 0.4f;
        speed = w / SCROLL_MS;
        int usable = (int) (h * AREA_RATIO - rowTop);
        rowCount = Math.max(1, (int) (usable / rowHeight));
        if (rowFreeAt.length != rowCount) {
            long[] old = rowFreeAt;
            rowFreeAt = new long[rowCount];
            System.arraycopy(old, 0, rowFreeAt, 0, Math.min(old.length, rowCount));
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw) dropCache();     // 贴图宽度依赖屏宽
        recomputeRows();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!enabled || active.isEmpty()) return;
        int w = getWidth();
        bitmapPaint.setAlpha((int) (alphaPct * 255 / 100));
        for (int i = 0; i < active.size(); i++) {
            Active a = active.get(i);
            if (a.bmp == null || a.bmp.isRecycled()) continue;
            long dt = lastPos - a.startPos;
            if (dt < 0) continue;
            float x = a.fixed ? (w - a.width) / 2f : w - dt * speed;
            float top = rowTop + a.row * rowHeight + (rowHeight - a.bmp.getHeight()) / 2f;
            // 贴地取整，避免半像素采样带来的模糊和额外开销
            canvas.drawBitmap(a.bmp, Math.round(x) - a.padLeft, Math.round(top), bitmapPaint);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        dropCache();
        prefetcher.shutdownNow();
    }
}
