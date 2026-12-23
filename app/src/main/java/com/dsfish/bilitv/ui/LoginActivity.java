package com.dsfish.bilitv.ui;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.PlaySettings;
import com.dsfish.bilitv.util.Sp;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

import java.util.EnumMap;
import java.util.Map;

/** 扫码登录：手机 B 站 App 扫码，遥控器返回键退出 */
public class LoginActivity extends AppCompatActivity {

    private ImageView qrImage;
    private TextView statusText;
    private TextView btnRefresh;

    private String qrKey;
    private boolean polling = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable pollTask;
    private Async.Job qrJob;
    private Async.Job pollJob;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        Sp.init(this);
        Http.ensureBuvid();

        qrImage = findViewById(R.id.qr_image);
        statusText = findViewById(R.id.status_text);
        btnRefresh = findViewById(R.id.btn_refresh);

        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestQr();
            }
        });
        btnRefresh.setOnFocusChangeListener(FocusEffect.INSTANCE);

        requestQr();
    }

    private void requestQr() {
        stopPoll();
        if (qrJob != null) qrJob.cancel();
        statusText.setText(R.string.login_hint);
        qrJob = Async.go(this, new Async.Task<BiliApi.QrCode>() {
            @Override
            public BiliApi.QrCode run() throws Exception {
                return BiliApi.qrGenerate();
            }
        }, new Async.Callback<BiliApi.QrCode>() {
            @Override
            public void onSuccess(BiliApi.QrCode q) {
                // 请求在路上时用户可能已经按返回退出：页面销毁后不能再起轮询，
                // 否则 startPoll() 会把 polling 置回 true，每 3 秒无限请求并泄漏 Activity
                if (isFinishing() || isDestroyed()) return;
                qrKey = q.key;
                qrImage.setImageBitmap(makeQr(q.url, 720));
                startPoll();
            }

            @Override
            public void onError(Exception e) {
                if (isFinishing() || isDestroyed()) return;
                statusText.setText("二维码获取失败，按确定键重试");
                btnRefresh.requestFocus();
            }
        });
    }

    private void startPoll() {
        if (isFinishing() || isDestroyed()) return;
        polling = true;
        pollTask = new Runnable() {
            @Override
            public void run() {
                if (!polling || isFinishing() || isDestroyed()) return;
                if (pollJob != null) pollJob.cancel();
                pollJob = Async.go(LoginActivity.this, new Async.Task<BiliApi.QrStatus>() {
                    @Override
                    public BiliApi.QrStatus run() throws Exception {
                        return BiliApi.qrPoll(qrKey);
                    }
                }, new Async.Callback<BiliApi.QrStatus>() {
                    @Override
                    public void onSuccess(BiliApi.QrStatus st) {
                        if (isFinishing() || isDestroyed()) return;
                        handleStatus(st);
                    }

                    @Override
                    public void onError(Exception e) {
                        // 网络抖动，继续轮询（页面已退出就别再排下一次）
                        if (isFinishing() || isDestroyed()) return;
                        handler.postDelayed(pollTask, 3000);
                    }
                });
            }
        };
        handler.postDelayed(pollTask, 3000);
    }

    private void handleStatus(BiliApi.QrStatus st) {
        if (!polling) return;
        switch (st.code) {
            case 0: {
                // 登录成功，Cookie 已由 Http.saveCookies 落盘
                stopPoll();
                PlaySettings.forceOff();     // 已登录账号禁止开启免登录 1080P
                statusText.setText(R.string.login_success);
                Toast.makeText(this, R.string.login_success, Toast.LENGTH_SHORT).show();
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        Anim.backOut(LoginActivity.this);
                    }
                }, 800);
                return;
            }
            case 86090:
                statusText.setText(R.string.login_scanned);
                handler.postDelayed(pollTask, 2000);
                return;
            case 86101:
                statusText.setText(R.string.login_wait);
                handler.postDelayed(pollTask, 3000);
                return;
            case 86038:
            default:
                stopPoll();
                statusText.setText(R.string.login_expired);
                btnRefresh.requestFocus();
                return;
        }
    }

    private void stopPoll() {
        polling = false;
        if (pollTask != null) handler.removeCallbacks(pollTask);
        if (pollJob != null) {
            pollJob.cancel();
            pollJob = null;
        }
    }

    @Override
    protected void onDestroy() {
        stopPoll();
        if (qrJob != null) {
            qrJob.cancel();
            qrJob = null;
        }
        handler.removeCallbacksAndMessages(null);   // 撤掉登录成功后延迟 800ms 的返回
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

    private static Bitmap makeQr(String content, int size) {
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.MARGIN, 1);
            BitMatrix matrix = new MultiFormatWriter()
                    .encode(content, BarcodeFormat.QR_CODE, size, size, hints);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    pixels[y * w + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }
}
