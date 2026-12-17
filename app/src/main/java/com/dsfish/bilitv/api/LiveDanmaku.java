package com.dsfish.bilitv.api;

import com.dsfish.bilitv.util.Sp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.zip.Inflater;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * 直播实时弹幕（WebSocket 长连接）。
 *
 * 流程：
 * 1. BiliApi.liveDanmuInfo(roomId) 拿 token 和 wss 地址（需要 WBI 签名）；
 * 2. 连 wss://host:port/sub，发认证包（op=7，protover=2 表示 zlib 压缩）；
 * 3. 服务端推 op=5 的通知包，DANMAKU_MSG 里取文本 / 模式 / 颜色；
 * 4. 每 30 秒发一次心跳（op=2）保活。
 *
 * 协议包头 16 字节：总长(4) 头长(2) 版本(2) 操作码(4) 序号(4)，大端。
 * 版本：0/1 = 明文，2 = zlib，3 = brotli（我们只要 2，避开 brotli 依赖）。
 * 操作码：2 心跳、3 心跳回、5 通知、7 认证、8 认证回。
 */
public class LiveDanmaku {

    public interface Listener {
        /** 收到一条弹幕 */
        void onDanmaku(String text, int mode, int color);

        /** 连接状态变化（仅日志用） */
        void onState(String state);
    }

    private static final int OP_HEARTBEAT = 2;
    private static final int OP_NOTIFY = 5;
    private static final int OP_AUTH = 7;
    private static final int OP_AUTH_REPLY = 8;

    private WebSocket ws;
    /** 复用的 OkHttp 实例：每次重连都 new 一个的话，连接池和线程池会一路累积 */
    private OkHttpClient wsClient;
    private ScheduledExecutorService heart;
    private volatile boolean closed = false;
    private long roomId;
    private Listener listener;
    private String token = "";
    private int retries = 0;
    /** 已收到的弹幕条数（每 20 条打一次日志） */
    private int received = 0;
    /** 已收到的 WebSocket 帧数 */
    private int frames = 0;
    private int cmds = 0;
    private static final int MAX_RETRY = 3;

    /** 建立连接（内部起线程取 token，失败只记日志，不影响播放） */
    public void start(final long roomId, final Listener listener) {
        closed = false;
        retries = 0;
        this.roomId = roomId;
        this.listener = listener;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BiliApi.DanmuInfo info = BiliApi.liveDanmuInfo(roomId);
                    token = info.token;
                    android.util.Log.i("BiliTV", "live danmaku token ok host=" + info.host
                            + " port=" + info.wssPort + " tokenLen=" + token.length());
                    // 取 token 期间用户可能已经退出直播间：这时 stop() 已经把 closed 置 true，
                    // 再 connect() 会建出一条永远没人关的连接（还带着心跳线程）
                    if (closed) {
                        android.util.Log.i("BiliTV", "live danmaku aborted before connect");
                        return;
                    }
                    connect(info);
                } catch (Exception e) {
                    android.util.Log.w("BiliTV", "live danmaku token failed " + e);
                    if (listener != null) listener.onState("token failed: " + e);
                }
            }
        }, "live-dm-token").start();
    }

    /** 断线后 3 秒重连，最多 3 次 */
    private void scheduleReconnect() {
        if (closed || retries >= MAX_RETRY) return;
        retries++;
        android.util.Log.i("BiliTV", "live danmaku reconnect #" + retries);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(3000);
                    if (closed) return;
                    BiliApi.DanmuInfo info = BiliApi.liveDanmuInfo(roomId);
                    token = info.token;
                    android.util.Log.i("BiliTV", "live danmaku token ok host=" + info.host
                            + " port=" + info.wssPort + " tokenLen=" + token.length());
                    connect(info);
                } catch (Exception e) {
                    android.util.Log.w("BiliTV", "live danmaku reconnect failed " + e);
                    // 取 token 失败也要继续排下一次：以前这里直接 return，重连链断掉，
                    // 「重连 3 次」实际只试了 1 次
                    scheduleReconnect();
                }
            }
        }, "live-dm-retry").start();
    }

    private void connect(BiliApi.DanmuInfo info) {
        if (closed) return;         // 已经退出直播间：别再建连接
        // 注意：不能开 OkHttp 的 pingInterval —— B 站弹幕服务器不回 WebSocket 协议级 ping，
        // 开了会在 20 秒后被判超时断开；保活靠我们自己的 op=2 业务心跳。
        if (wsClient == null) {
            wsClient = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(0, TimeUnit.MILLISECONDS)
                    .build();
        }
        OkHttpClient client = wsClient;

        String url = "wss://" + info.host + ":" + info.wssPort + "/sub";
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", Http.UA_PC)
                .header("Origin", "https://live.bilibili.com")
                .header("Referer", "https://live.bilibili.com/" + roomId)
                .build();

        final String authToken = token;
        final long rid = roomId;
        ws = client.newWebSocket(req, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket webSocket, Response response) {
                android.util.Log.i("BiliTV", "live danmaku connected " + url);
                if (listener != null) listener.onState("connected");
                try {
                    JSONObject j = new JSONObject();
                    j.put("uid", uid());
                    j.put("roomid", rid);
                    j.put("protover", 2);       // zlib，避开 brotli
                    j.put("platform", "web");
                    j.put("type", 2);
                    j.put("key", authToken);
                    webSocket.send(ByteString.of(packet(OP_AUTH, j.toString().getBytes("UTF-8"), 1)));
                } catch (Exception e) {
                    android.util.Log.w("BiliTV", "live danmaku auth failed " + e);
                }
                startHeartbeat(webSocket);
            }

            @Override
            public void onMessage(WebSocket webSocket, ByteString bytes) {
                try {
                    retries = 0;    // 收到服务器帧说明连接可用；否则整场直播累计断 3 次就再也不重连
                    byte[] raw = bytes.toByteArray();
                    frames++;
                    if (frames <= 3 || frames % 200 == 0) {
                        android.util.Log.i("BiliTV", "live danmaku frame #" + frames
                                + " len=" + raw.length + " head=" + hex(raw, 16));
                    }
                    handle(raw, LiveDanmaku.this.listener);
                } catch (Exception e) {
                    android.util.Log.w("BiliTV", "live danmaku parse error " + e);
                }
            }

            @Override
            public void onMessage(WebSocket webSocket, String text) {
                retries = 0;
                android.util.Log.i("BiliTV", "live danmaku text frame len=" + text.length());
                parseJson(text, LiveDanmaku.this.listener);
            }

            @Override
            public void onClosing(WebSocket webSocket, int code, String reason) {
                android.util.Log.i("BiliTV", "live danmaku closing " + code + " " + reason);
            }

            @Override
            public void onClosed(WebSocket webSocket, int code, String reason) {
                if (!closed) scheduleReconnect();
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                if (closed) return;
                android.util.Log.w("BiliTV", "live danmaku failure " + t);
                if (listener != null) listener.onState("failure: " + t);
                scheduleReconnect();
            }
        });
    }

    private void startHeartbeat(final WebSocket webSocket) {
        if (heart != null) heart.shutdownNow();
        heart = Executors.newSingleThreadScheduledExecutor();
        heart.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                try {
                    webSocket.send(ByteString.of(packet(OP_HEARTBEAT, "{}".getBytes("UTF-8"), 1)));
                } catch (Exception e) {
                    android.util.Log.w("BiliTV", "live danmaku heartbeat failed " + e);
                }
            }
        }, 30, 30, TimeUnit.SECONDS);
    }

    /** 断开连接并停心跳 */
    public void stop() {
        closed = true;
        if (heart != null) {
            heart.shutdownNow();
            heart = null;
        }
        if (ws != null) {
            try {
                ws.close(1000, "bye");
            } catch (Exception ignored) {
            }
            ws = null;
        }
    }

    private static long uid() {
        try {
            return Long.parseLong(Sp.get("uid", "0"));
        } catch (Exception e) {
            return 0;
        }
    }

    // ================= 协议 =================

    private static byte[] packet(int op, byte[] body, int version) {
        int len = 16 + body.length;
        ByteBuffer bb = ByteBuffer.allocate(len).order(ByteOrder.BIG_ENDIAN);
        bb.putInt(len);
        bb.putShort((short) 16);
        bb.putShort((short) version);
        bb.putInt(op);
        bb.putInt(1);
        bb.put(body);
        return bb.array();
    }

    private void handle(byte[] data, Listener listener) throws Exception {
        int off = 0;
        while (off + 16 <= data.length) {
            int total = readInt(data, off);
            int headerLen = readShort(data, off + 4);
            int version = readShort(data, off + 6);
            int op = readInt(data, off + 8);
            if (total <= 0 || off + total > data.length) break;
            int bodyLen = total - headerLen;
            if (bodyLen < 0) break;
            byte[] body = new byte[bodyLen];
            System.arraycopy(data, off + headerLen, body, 0, bodyLen);
            off += total;

            if (op == OP_NOTIFY) {
                if (version == 2) {
                    // zlib 压缩，里面可能拼了多个包
                    handle(inflate(body), listener);
                } else if (version == 3) {
                    // brotli：没引依赖，忽略（已用 protover=2，正常不会收到）
                    android.util.Log.w("BiliTV", "live danmaku got brotli packet, ignored");
                } else {
                    parseJson(new String(body, "UTF-8"), listener);
                }
            } else if (op == OP_AUTH_REPLY) {
                android.util.Log.i("BiliTV", "live danmaku auth reply "
                        + new String(body, "UTF-8"));
            } else if (op == 3) {
                // 心跳回包，正常
            } else {
                android.util.Log.i("BiliTV", "live danmaku packet op=" + op
                        + " version=" + version + " len=" + total);
            }
        }
    }

    private void parseJson(String text, Listener listener) {
        try {
            JSONObject o = new JSONObject(text);
            String cmd = o.optString("cmd", "");
            // B 站直播弹幕的指令是 DANMU_MSG（不是 DANMAKU_MSG），老版本也有 DANMAKU_MSG
            if (!cmd.startsWith("DANMU_MSG") && !cmd.startsWith("DANMAKU_MSG")) {
                if (cmds++ < 3) {
                    android.util.Log.i("BiliTV", "live danmaku other cmd=" + cmd);
                }
                return;
            }
            JSONArray info = o.optJSONArray("info");
            if (info == null || info.length() < 2) return;
            String content = info.optString(1, "");
            if (content.isEmpty()) return;
            int mode = 1;
            int color = 0xFFFFFF;
            JSONArray meta = info.optJSONArray(0);
            if (meta != null) {
                mode = meta.optInt(1, 1);
                color = meta.optInt(3, 0xFFFFFF) & 0xFFFFFF;
            }
            received++;
            if (received <= 2 || received % 100 == 0) {
                android.util.Log.i("BiliTV", "live danmaku recv #" + received
                        + " mode=" + mode + " text=" + content);
            }
            if (listener != null) listener.onDanmaku(content, mode, color);
        } catch (Exception e) {
            // 其它类型的通知（礼物、进场等）直接忽略
        }
    }

    private static byte[] inflate(byte[] data) throws Exception {
        Inflater inf = new Inflater();
        try {
            inf.setInput(data);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) break;
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } finally {
            inf.end();
        }
    }

    private static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, b.length); i++) {
            sb.append(String.format("%02x", b[i]));
        }
        return sb.toString();
    }

    private static int readInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    private static int readShort(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }
}
