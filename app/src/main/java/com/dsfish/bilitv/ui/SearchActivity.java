package com.dsfish.bilitv.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.view.Gravity;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Sp;

import java.util.ArrayList;
import java.util.List;

/** 搜索输入页：用遥控器调出系统输入法输入关键词 */
public class SearchActivity extends AppCompatActivity {

    public static final String EXTRA_KEYWORD = "keyword";

    /** 历史搜索：SharedPreferences 里按 "\n" 拼成一行，最多记住 12 个（一屏 3 列 × 4 行） */
    private static final String SP_HISTORY = "search_history";
    private static final int HISTORY_MAX = 12;
    private static final int HISTORY_PER_ROW = 3;

    private EditText input;
    private TextView btnSearch;
    private TextView btnCancel;
    private TextView btnClearHistory;
    private TextView historyLabel;
    private LinearLayout historyBox;
    private final List<String> history = new ArrayList<>();

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search);
        Sp.init(this);

        input = findViewById(R.id.input);
        btnSearch = findViewById(R.id.btn_search);
        btnCancel = findViewById(R.id.btn_cancel);
        btnClearHistory = findViewById(R.id.btn_clear_history);
        historyLabel = findViewById(R.id.history_label);
        historyBox = findViewById(R.id.history_box);

        // 预填上次的关键词
        String last = getIntent().getStringExtra(EXTRA_KEYWORD);
        if (!TextUtils.isEmpty(last)) input.setText(last);

        btnSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                submit();
            }
        });
        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Anim.backOut(SearchActivity.this);
            }
        });

        btnSearch.setOnFocusChangeListener(FocusEffect.INSTANCE);
        btnCancel.setOnFocusChangeListener(FocusEffect.INSTANCE);
        btnClearHistory.setOnFocusChangeListener(FocusEffect.INSTANCE);
        input.setNextFocusDownId(R.id.btn_search);
        btnSearch.setNextFocusUpId(R.id.input);
        btnCancel.setNextFocusUpId(R.id.input);

        btnClearHistory.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearHistory();
            }
        });

        // 键盘上的"搜索"动作
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || actionId == EditorInfo.IME_ACTION_DONE) {
                    submit();
                    return true;
                }
                return false;
            }
        });

        // 输入框直接吃掉回车/搜索键（Activity.onKeyDown 拿不到，EditText 会先消费）
        input.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_ENTER
                        || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                        || keyCode == KeyEvent.KEYCODE_SEARCH) {
                    submit();
                    return true;
                }
                // 向下键：收起输入法，焦点移到"开始搜索"按钮
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    hideIme();
                    btnSearch.requestFocus();
                    return true;
                }
                // 向上键：输入框在第一行，往上没有别的东西（历史词在下方）
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    return true;
                }
                return false;
            }
        });

        loadHistory();
        renderHistory();
        input.requestFocus();
    }

    // ================= 历史搜索 =================

    private void loadHistory() {
        history.clear();
        String raw = Sp.get(SP_HISTORY, "");
        if (TextUtils.isEmpty(raw)) return;
        for (String s : raw.split("\n")) {
            String t = s.trim();
            if (!TextUtils.isEmpty(t) && !history.contains(t)) history.add(t);
            if (history.size() >= HISTORY_MAX) break;
        }
    }

    private void saveHistory() {
        StringBuilder sb = new StringBuilder();
        for (String s : history) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(s);
        }
        Sp.put(SP_HISTORY, sb.toString());
    }

    /** 记一条：放最前面，去重，超出 12 条丢掉最旧的 */
    private void addHistory(String kw) {
        if (TextUtils.isEmpty(kw)) return;
        history.remove(kw);
        history.add(0, kw);
        while (history.size() > HISTORY_MAX) history.remove(history.size() - 1);
        saveHistory();
    }

    private void clearHistory() {
        history.clear();
        saveHistory();
        renderHistory();
        Toast.makeText(this, "已清除搜索历史", Toast.LENGTH_SHORT).show();
    }

    /** 一屏 4×3 的关键词块，点一下直接搜 */
    private void renderHistory() {
        historyBox.removeAllViews();
        boolean empty = history.isEmpty();
        historyLabel.setVisibility(empty ? View.GONE : View.VISIBLE);
        btnClearHistory.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) return;

        int firstChipId = 0;
        LinearLayout row = null;
        for (int i = 0; i < history.size(); i++) {
            if (i % HISTORY_PER_ROW == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                // 明确给成「屏宽 - 左右 48dp 内边距」，否则父布局的水平居中会让
                // 每行只包住文字，chip 挤在屏幕中间
                int rowW = getResources().getDisplayMetrics().widthPixels - dp(96);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        rowW, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = dp(6);
                historyBox.addView(row, rlp);
            }
            final String kw = history.get(i);
            TextView chip = new TextView(this);
            chip.setText(kw);
            chip.setTextSize(14);
            chip.setTextColor(0xFFE8E8E8);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), dp(9), dp(12), dp(9));
            chip.setBackgroundResource(R.drawable.bg_card);
            chip.setFocusable(true);
            chip.setFocusableInTouchMode(false);
            chip.setOnFocusChangeListener(FocusEffect.INSTANCE);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    input.setText(kw);
                    submit();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp(6);
            chip.setId(View.generateViewId());
            if (i == 0) firstChipId = chip.getId();
            chip.setNextFocusUpId(btnClearHistory.getId());
            row.addView(chip, lp);

            // 行没排满时补空占位，保证每个词固定 1/3 宽（否则最后一行会一个词占满整行）
            boolean rowEnd = (i % HISTORY_PER_ROW == HISTORY_PER_ROW - 1)
                    || i == history.size() - 1;
            if (rowEnd) {
                int filled = (i % HISTORY_PER_ROW) + 1;
                for (int k = filled; k < HISTORY_PER_ROW; k++) {
                    View gap = new View(this);
                    gap.setFocusable(false);
                    LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(0, 1, 1f);
                    glp.rightMargin = dp(6);
                    row.addView(gap, glp);
                }
            }
        }
        // 明确上下左右：输入框 ↓ 开始搜索 ↓ 清除全部 ↓ 历史词，避免遥控器乱跳
        if (firstChipId != 0) {
            btnSearch.setNextFocusDownId(btnClearHistory.getId());
            btnClearHistory.setNextFocusDownId(firstChipId);
            btnClearHistory.setNextFocusUpId(btnSearch.getId());
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void hideIme() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    private void submit() {
        String kw = input.getText().toString().trim();
        if (TextUtils.isEmpty(kw)) {
            Toast.makeText(this, "请输入关键词", Toast.LENGTH_SHORT).show();
            return;
        }
        addHistory(kw);
        hideIme();                 // 不收键盘的话，返回主页后第一次方向键会被输入法吃掉
        Intent i = new Intent();
        i.putExtra(EXTRA_KEYWORD, kw);
        setResult(RESULT_OK, i);
        Anim.backOut(this);
    }

    /**
     * 遥控器「确定 / 回车」直接提交。
     * 输入法弹出时按键会先被 IME 吃掉，所以在 Activity 这一层拦一道：
     * 只有在已经输入了内容时才拦，空输入框按确定仍然用来唤出输入法。
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0) {
            int code = event.getKeyCode();
            boolean isOk = code == KeyEvent.KEYCODE_DPAD_CENTER
                    || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
            if (isOk && input.hasFocus()
                    && input.getText().toString().trim().length() > 0) {
                // 只在输入框本身有焦点时才把 OK 键截成「提交搜索」。
                // 以前不看焦点：输入框里还有字时，焦点在「取消」或历史词上按 OK
                // 也只会再搜一次，这两个控件等于按不动。
                submit();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            Anim.backOut(this);
            return true;
        }
        // 输入框未聚焦在键盘时，按回车直接提交
        if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                && input.isFocused()) {
            submit();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
