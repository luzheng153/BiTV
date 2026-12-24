package com.dsfish.bilitv.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.dsfish.bilitv.R;
import com.dsfish.bilitv.model.CardItem;

import java.util.ArrayList;
import java.util.List;

/** 通用卡片适配器：推荐 / 直播 / 动态共用 */
public class CardAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface OnItemClick {
        void onClick(CardItem item);
    }

    /** v3.0.1：卡片拿到焦点时的回调（主界面用来把列表往上顶一点，露出卡片底部光圈） */
    public interface OnCardFocus {
        void onCardFocus(View card);
    }

    private static final int VT_CARD = 0;
    private static final int VT_DYNAMIC = 1;
    private static final int VT_ZONE = 2;

    private final Context ctx;
    private final List<CardItem> data = new ArrayList<>();
    private final OnItemClick click;
    private static final FocusEffect FOCUS_EFFECT = FocusEffect.INSTANCE;
    private boolean dynamicMode;
    private OnCardFocus cardFocus;

    public void setOnCardFocus(OnCardFocus l) {
        this.cardFocus = l;
    }

    public CardAdapter(Context ctx, boolean dynamicMode, OnItemClick click) {
        this.ctx = ctx;
        this.dynamicMode = dynamicMode;
        this.click = click;
    }

    public void setDynamicMode(boolean d) {
        this.dynamicMode = d;
    }

    public List<CardItem> getData() {
        return data;
    }

    public void clear() {
        int count = data.size();
        if (count == 0) return;
        data.clear();
        notifyItemRangeRemoved(0, count);
    }

    public void addAll(List<CardItem> items) {
        if (items == null || items.isEmpty()) return;
        int start = data.size();
        data.addAll(items);
        notifyItemRangeInserted(start, items.size());
    }

    /** 按位置移除一条（推荐负反馈成功后使用），越界时忽略。 */
    public CardItem removeAt(int position) {
        if (position < 0 || position >= data.size()) return null;
        CardItem removed = data.remove(position);
        notifyItemRemoved(position);
        return removed;
    }

    @Override
    public int getItemViewType(int position) {
        CardItem it = data.get(position);
        if (it.type == CardItem.TYPE_ZONE) return VT_ZONE;
        if (dynamicMode) return VT_DYNAMIC;
        return VT_CARD;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout;
        if (viewType == VT_DYNAMIC) layout = R.layout.item_dynamic;
        else if (viewType == VT_ZONE) layout = R.layout.item_zone;
        else layout = R.layout.item_card;
        View v = LayoutInflater.from(ctx).inflate(layout, parent, false);
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                FOCUS_EFFECT.onFocusChange(view, hasFocus);
                if (hasFocus && cardFocus != null) cardFocus.onCardFocus(view);
            }
        });
        final RecyclerView.ViewHolder holder;
        if (viewType == VT_DYNAMIC) holder = new DynHolder(v);
        else if (viewType == VT_ZONE) holder = new ZoneHolder(v);
        else holder = new CardHolder(v);
        // 监听器随 ViewHolder 复用，点击时按当前位置取卡片，避免每次绑定都 new 一个监听器
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION || pos >= data.size()) return;
                // v2.7：手指 / 鼠标点到哪张，焦点就跟到哪张，遥控器可以接着从这儿走
                view.requestFocusFromTouch();
                if (click != null) click.onClick(data.get(pos));
            }
        });
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        CardItem item = data.get(position);
        if (holder instanceof CardHolder) {
            ((CardHolder) holder).bind(item);
        } else if (holder instanceof DynHolder) {
            ((DynHolder) holder).bind(item);
        } else if (holder instanceof ZoneHolder) {
            ((ZoneHolder) holder).bind(item);
        }
    }

    @Override
    public int getItemCount() {
        return data.size();
    }

    /**
     * 列表封面：在 1080P 四列网格下卡片约 460×260px，动态封面 400×224px，
     * 按 480×270 采样并使用 RGB_565，避免把 1080P 原图整张解码进内存。
     */
    private static final RequestOptions IMG_OPT = new RequestOptions()
            .override(480, 270)
            .format(DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
            .placeholder(R.drawable.bg_card)
            .error(R.drawable.bg_card);

    /** 字体是否支持该字符的缓存，避免每条标题重复测量 */
    private static final java.util.HashMap<Character, Boolean> GLYPH_OK = new java.util.HashMap<>();
    private static android.text.TextPaint glyphPaint;

    private static boolean hasGlyph(char c) {
        Boolean ok = GLYPH_OK.get(c);
        if (ok != null) return ok;
        if (glyphPaint == null) {
            glyphPaint = new android.text.TextPaint();
            glyphPaint.setTextSize(24);
        }
        boolean r;
        try {
            r = glyphPaint.hasGlyph(String.valueOf(c));
        } catch (Throwable t) {
            r = true;   // 异常时不误删
        }
        GLYPH_OK.put(c, r);
        return r;
    }

    /**
     * 清理字体显示不出来的字符（emoji、生僻符号、零宽字符等），
     * 否则 Android 6 的中文字体会把它们渲染成方框。
     */
    static String clean(String s) {
        if (TextUtils.isEmpty(s)) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isSurrogate(c)) continue;                 // emoji
            if (c < 0x20 || (c >= 0x7F && c < 0xA0)) continue;      // 控制字符
            if (c >= 0x200B && c <= 0x200F) continue;               // 零宽字符
            if (c >= 0xFE00 && c <= 0xFE0F) continue;               // 变体选择符
            if (c == 0xFEFF || c == 0xFFFD) continue;
            if (c > 0x7F && !hasGlyph(c)) continue;                 // 字体不支持 → 丢弃
            sb.append(c);
        }
        return sb.toString().trim();
    }

    static void loadImage(Context c, ImageView iv, String url) {
        if (c == null || iv == null) return;
        if (TextUtils.isEmpty(url)) {
            Glide.with(c).clear(iv);
            iv.setImageDrawable(null);
            return;
        }
        Glide.with(c).load(url).apply(IMG_OPT).into(iv);
    }

    /**
     * 最后观看时间的口语化写法：
     * 今天 20:15 / 昨天 09:30 / 12月05日 / 2025-12-05
     */
    static String watchTimeText(long sec) {
        if (sec <= 0) return "";
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.setTimeInMillis(sec * 1000L);
        String hm = String.format(java.util.Locale.US, "%02d:%02d",
                t.get(java.util.Calendar.HOUR_OF_DAY), t.get(java.util.Calendar.MINUTE));
        boolean sameYear = now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR);
        if (sameYear
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "今天 " + hm;
        }
        java.util.Calendar y = (java.util.Calendar) now.clone();
        y.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (sameYear
                && y.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "昨天 " + hm;
        }
        int m = t.get(java.util.Calendar.MONTH) + 1;
        int d = t.get(java.util.Calendar.DAY_OF_MONTH);
        if (sameYear) {
            return String.format(java.util.Locale.US, "%d月%02d日", m, d);
        }
        return String.format(java.util.Locale.US, "%d-%02d-%02d", t.get(java.util.Calendar.YEAR), m, d);
    }

    /**
     * 搜索结果里的发布时间：尽量短，副标题一行放得下。
     * 今天 HH:mm / 昨天 HH:mm / 3天前 / 2个月前 / 2024-05-01
     */
    static String pubTimeText(long sec) {
        if (sec <= 0) return "";
        long days = (System.currentTimeMillis() - sec * 1000L) / 86400000L;
        if (days < 0) days = 0;
        if (days <= 3) {
            String hm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                    .format(new java.util.Date(sec * 1000L));
            if (days == 0) return "今天 " + hm;
            if (days == 1) return "昨天 " + hm;
            return days + "天前";
        }
        // 超过 3 天：今年只写 月-日，跨年写 年-月-日
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.setTimeInMillis(sec * 1000L);
        int m = t.get(java.util.Calendar.MONTH) + 1;
        int d = t.get(java.util.Calendar.DAY_OF_MONTH);
        int y = t.get(java.util.Calendar.YEAR);
        int thisYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
        if (y == thisYear) {
            return String.format(java.util.Locale.US, "%02d-%02d", m, d);
        }
        return String.format(java.util.Locale.US, "%04d-%02d-%02d", y, m, d);
    }

    // ================= 卡片式（推荐/直播） =================

    static class CardHolder extends RecyclerView.ViewHolder {
        ImageView cover;
        TextView badge, duration, title, sub;

        CardHolder(View v) {
            super(v);
            cover = v.findViewById(R.id.cover);
            badge = v.findViewById(R.id.badge);
            duration = v.findViewById(R.id.duration);
            title = v.findViewById(R.id.title);
            sub = v.findViewById(R.id.sub);
        }

        void bind(CardItem it) {
            loadImage(itemView.getContext(), cover, it.cover);
            title.setText(clean(it.title));
            StringBuilder s = new StringBuilder();
            if (!TextUtils.isEmpty(it.author)) s.append(clean(it.author));
            // 副标题：历史显示最后观看时间；搜索结果显示发布时间；其余显示时长/观看数
            String tail;
            if (it.watchAt > 0) tail = watchTimeText(it.watchAt);
            else if (it.pubAt > 0) tail = pubTimeText(it.pubAt);
            else tail = clean(it.duration);
            if (!TextUtils.isEmpty(tail)) {
                if (s.length() > 0) s.append(" · ");
                s.append(tail);
            }
            sub.setText(s.toString());

            if (it.isLive()) {
                // 直播间：右上角分区角标，右下观看人数
                badge.setVisibility(View.VISIBLE);
                badge.setText(it.badge);
                duration.setVisibility(TextUtils.isEmpty(it.duration) ? View.GONE : View.VISIBLE);
                duration.setText(it.duration);
            } else {
                // 视频：右下显示时长；右上角显示排行榜名次或番剧/会员角标
                if (it.rank > 0) {
                    badge.setVisibility(View.VISIBLE);
                    badge.setText("No." + it.rank);
                } else if (!TextUtils.isEmpty(it.corner)) {
                    badge.setVisibility(View.VISIBLE);
                    badge.setText(clean(it.corner));
                } else {
                    badge.setVisibility(View.GONE);
                }
                duration.setVisibility(TextUtils.isEmpty(it.badge) ? View.GONE : View.VISIBLE);
                duration.setText(it.badge);
            }
        }
    }

    // ================= 分区入口 =================

    static class ZoneHolder extends RecyclerView.ViewHolder {
        TextView zoneName;

        ZoneHolder(View v) {
            super(v);
            zoneName = v.findViewById(R.id.zone_name);
        }

        void bind(CardItem it) {
            zoneName.setText(clean(it.title));
        }
    }

    // ================= 动态式 =================

    static class DynHolder extends RecyclerView.ViewHolder {
        TextView author, text, title, sub;
        ImageView cover;
        View mediaBox;

        DynHolder(View v) {
            super(v);
            author = v.findViewById(R.id.author);
            text = v.findViewById(R.id.text);
            title = v.findViewById(R.id.title);
            sub = v.findViewById(R.id.sub);
            cover = v.findViewById(R.id.cover);
            mediaBox = v.findViewById(R.id.media_box);
        }

        void bind(CardItem it) {
            author.setText(clean(it.author));
            if (TextUtils.isEmpty(it.text)) {
                text.setVisibility(View.GONE);
            } else {
                text.setVisibility(View.VISIBLE);
                text.setText(clean(it.text));
            }

            if (it.type == CardItem.TYPE_TEXT && TextUtils.isEmpty(it.cover)) {
                mediaBox.setVisibility(View.GONE);
                return;
            }
            mediaBox.setVisibility(View.VISIBLE);
            loadImage(itemView.getContext(), cover, it.cover);
            title.setText(clean(it.title));

            StringBuilder s = new StringBuilder();
            if (it.isLive()) s.append(clean(it.badge)).append(" · ");
            if (!TextUtils.isEmpty(it.duration)) s.append(clean(it.duration));
            else if (!TextUtils.isEmpty(it.badge)) s.append(clean(it.badge));
            sub.setText(s.toString());
        }
    }
}
