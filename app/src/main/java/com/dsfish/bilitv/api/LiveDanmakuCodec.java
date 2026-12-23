package com.dsfish.bilitv.api;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.Inflater;

/**
 * B 站直播弹幕协议编解码：16 字节大端包头、zlib 解压、DANMU_MSG 文本解析。
 * 不持有连接 / 线程 / 定时器，便于 LiveDanmaku 只管连接生命周期与重连，也方便单测包格式。
 */
final class LiveDanmakuCodec {

    interface Listener {
        void onDanmaku(String text, int mode, int color);

        void onOtherCmd(String cmd);

        void onAuthReply(String text);

        void onBrotliIgnored();
    }

    static final int OP_HEARTBEAT = 2;
    static final int OP_HEARTBEAT_REPLY = 3;
    static final int OP_NOTIFY = 5;
    static final int OP_AUTH = 7;
    static final int OP_AUTH_REPLY = 8;

    private LiveDanmakuCodec() {
    }

    /** 组一个 16 字节协议头 + body 的包（大端：总长/头长/版本/操作码/序号）。 */
    static byte[] packet(int op, byte[] body, int version) {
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

    /** 解析一个或多个拼接在一起的协议包；压缩通知包递归展开。 */
    static void handle(byte[] data, Listener listener) {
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
                    byte[] inflated = inflate(body);
                    if (inflated != null) handle(inflated, listener);
                } else if (version == 3) {
                    // brotli：没引依赖，忽略（已用 protover=2，正常不会收到）
                    listener.onBrotliIgnored();
                } else {
                    parseJson(new String(body, java.nio.charset.StandardCharsets.UTF_8), listener);
                }
            } else if (op == OP_AUTH_REPLY) {
                listener.onAuthReply(new String(body, java.nio.charset.StandardCharsets.UTF_8));
            } else if (op == OP_HEARTBEAT_REPLY) {
                // 心跳回包，正常
            } else {
                listener.onOtherCmd("packet op=" + op + " version=" + version + " len=" + total);
            }
        }
    }

    static void parseJson(String text, Listener listener) {
        try {
            JSONObject o = new JSONObject(text);
            String cmd = o.optString("cmd", "");
            // B 站直播弹幕的指令是 DANMU_MSG（不是 DANMAKU_MSG），老版本也有 DANMAKU_MSG
            if (!cmd.startsWith("DANMU_MSG") && !cmd.startsWith("DANMAKU_MSG")) {
                listener.onOtherCmd(cmd);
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
            listener.onDanmaku(content, mode, color);
        } catch (Exception e) {
            // 其它类型的通知（礼物、进场等）直接忽略
        }
    }

    private static byte[] inflate(byte[] data) {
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
        } catch (Exception e) {
            return null;
        } finally {
            inf.end();
        }
    }

    static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, b.length); i++) {
            sb.append(String.format("%02x", b[i]));
        }
        return sb.toString();
    }

    static int readInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    static int readShort(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }
}