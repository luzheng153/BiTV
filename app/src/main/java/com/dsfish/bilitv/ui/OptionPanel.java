package com.dsfish.bilitv.ui;

import android.content.Context;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.dsfish.bilitv.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 通用设置面板：若干个单选分组纵向排列，整体放进滚动容器。
 * 主页「设置」和播放中菜单键面板共用。
 *
 * 遥控器：上下键移动、确定键选中、点「确定」才生效。
 * 选中项用「●」标记（盒子字体里没有 ✓）。
 */
public class OptionPanel {

    /** 一个单选分组 */
    public static class Group {
        final String[] items;
        /** 每行右侧的附加信息（CDN 测速结果之类），null 表示不显示；长度与 items 一致 */
        final String[] subs;
        final List<TextView> rows = new ArrayList<>();
        int selected;

        Group(String[] items, int selected) {
            this(items, selected, null);
        }

        Group(String[] items, int selected, String[] subs) {
            this.items = items;
            this.selected = clamp(selected, items.length);
            this.subs = new String[items.length];
            if (subs != null) {
                int n = Math.min(subs.length, items.length);
                for (int i = 0; i < n; i++) this.subs[i] = subs[i];
            }
        }

        public int selected() {
            return selected;
        }

        /** 更新某一行的附加信息（异步结果回填用，调用后要 panel.refresh()） */
        public void setSub(int i, String s) {
            if (i >= 0 && i < subs.length) subs[i] = s;
        }

        /** 整组统一填一句（比如「测速失败」） */
        public void setAllSubs(String s) {
            for (int i = 0; i < subs.length; i++) subs[i] = s;
        }
    }

    private final Context ctx;
    private final LinearLayout root;
    private final ScrollView scroll;
    private final List<Group> groups = new ArrayList<>();
    private TextView firstFocus;
    /** 面板里最后一行（分组选项或菜单项），用来把「下键」指到底部按钮 */
    private TextView lastRow;

    public OptionPanel(Context ctx) {
        this.ctx = ctx;
        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(6), dp(24), dp(4));
        scroll = new ScrollView(ctx);
        scroll.addView(root);
    }

    /** 放进 AlertDialog 的 setView */
    public View view() {
        return scroll;
    }

    /** 弹窗显示后调用，让第一项拿到焦点 */
    public void requestFirstFocus() {
        if (firstFocus != null) firstFocus.requestFocus();
    }

    /**
     * 把最后一排的「下键」显式指到弹窗底部按钮（android.R.id.button1 = 确定）。
     * 面板整体是 ScrollView，焦点在最后一排再按下键时焦点搜索会原地打转，
     * 遥控器永远走不到「确定」，只能靠鼠标点 —— 盒子上等于改不了设置。
     * nextFocusDownId 在 Dialog 的按钮区不一定生效（盒子实测走到最后一行就顶死），
     * 所以再挂一个按键监听，直接 requestFocus。
     */
    public void setTailNextDownId(final int id) {
        if (lastRow == null) return;
        lastRow.setNextFocusDownId(id);
        lastRow.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return false;
                View target = v.getRootView().findViewById(id);
                if (target == null) return false;
                target.requestFocus();
                return true;
            }
        });
    }

    /** 从底部按钮按上键回来时，落到最后一组的选中项 */
    public void requestLastFocus() {
        for (int i = groups.size() - 1; i >= 0; i--) {
            Group g = groups.get(i);
            if (!g.rows.isEmpty()) {
                g.rows.get(clamp(g.selected, g.rows.size())).requestFocus();
                return;
            }
        }
    }

    public Group addGroup(String title, String[] items, int selected) {
        return addGroup(title, items, selected, null);
    }

    public Group addGroup(String title, String[] items, int selected, String[] subs) {
        root.addView(sectionTitle(title));
        final Group g = new Group(items, selected, subs);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView row = optionRow();
            g.rows.add(row);
            root.addView(row);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 手指点中的这一行顺手拿焦点，遥控器接着上下走不会跳回第一行
                    v.requestFocusFromTouch();
                    g.selected = idx;
                    refresh();
                }
            });
        }
        if (firstFocus == null && !g.rows.isEmpty()) {
            firstFocus = g.rows.get(g.selected);
        }
        groups.add(g);
        if (!g.rows.isEmpty()) lastRow = g.rows.get(g.rows.size() - 1);
        refresh();
        return g;
    }

    /**
     * 加一条「菜单项」（不是单选，点了就执行），返回这一行本身，方便调用方自己摆焦点。
     * 一级设置菜单用它 —— AlertDialog.setItems 那种列表在盒子上拿不到行焦点，
     * 返回上一级时也没法恢复到原来那一项。
     */
    public TextView addAction(String label, final View.OnClickListener onClick) {
        final TextView row = optionRow();
        row.setText("    " + label);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 手指点中的这一项顺手拿焦点，返回上一级时焦点也落得回来
                v.requestFocusFromTouch();
                onClick.onClick(v);
            }
        });
        root.addView(row);
        lastRow = row;
        if (firstFocus == null) firstFocus = row;
        return row;
    }

    public void addNote(String s) {
        root.addView(noteText(s));
    }

    public void refresh() {
        for (Group g : groups) {
            for (int i = 0; i < g.rows.size(); i++) {
                boolean on = i == g.selected;
                TextView row = g.rows.get(i);
                row.setSelected(on);
                String sub = g.subs[i];
                row.setText((on ? "● " : "    ") + g.items[i]
                        + (sub == null || sub.isEmpty() ? "" : "    " + sub));
            }
        }
    }

    private int dp(int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView sectionTitle(String s) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        tv.setTextSize(14);
        tv.setPadding(dp(4), dp(12), dp(4), dp(5));
        tv.setFocusable(false);
        return tv;
    }

    private TextView noteText(String s) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        tv.setTextSize(13);
        tv.setPadding(dp(4), dp(6), dp(4), dp(2));
        tv.setFocusable(false);
        return tv;
    }

    private TextView optionRow() {
        TextView tv = new TextView(ctx);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary));
        tv.setTextSize(17);
        tv.setPadding(dp(16), dp(8), dp(16), dp(8));
        tv.setBackgroundResource(R.drawable.bg_tab);
        tv.setFocusable(true);
        // 保持「触摸模式不抢焦点」：抢焦点会把按下点甩出控件，反倒点不动；
        // 点击时再 requestFocusFromTouch() 接回遥控器，见 optionRow 里的 onClick
        tv.setFocusableInTouchMode(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(3);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static int clamp(int idx, int len) {
        if (idx < 0) return 0;
        return idx >= len ? len - 1 : idx;
    }
}
