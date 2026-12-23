package com.dsfish.bilitv.api;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 弹幕接口。
 *
 * 主通道：/x/v1/dm/list.so?oid=<cid>&type=1
 * 实测返回的是经典 XML（<d p="出现秒,模式,字号,颜色,...">文本</d>），而且带 Content-Encoding: deflate
 * （raw deflate，没有 zlib 头），所以 Http.getBytes 自己解压。
 * 兜底：https://comment.bilibili.com/<cid>.xml。
 * 另外手写了一个极简 protobuf 读取器（DmSegMobileReply），接口哪天改成 protobuf 也能直接用。
 *
 * oid 用视频/剧集的 cid。直播弹幕是 WebSocket 长连接协议，本 App 不支持。
 */
public class Danmaku {

    public static class Item {
        /** 出现时间（毫秒） */
        public long timeMs;
        /** 1/2/3 = 滚动，4 = 底部，5 = 顶部，6 = 逆向滚动 */
        public int mode = 1;
        /** RGB 颜色（不含 alpha） */
        public int color = 0xFFFFFF;
        public String text = "";
    }

    /** 拉取并解析弹幕，按时间升序返回 */
    public static List<Item> list(long oid) throws Exception {
        List<Item> items = new ArrayList<>();
        String via = "none";
        String err = null;
        try {
            byte[] data = Http.getBytes(
                    BiliApi.API + "/x/v1/dm/list.so?oid=" + oid + "&type=1", BiliApi.REF_WWW);
            // 实测这个接口返回的是 XML（deflate 压缩）；万一哪天换成 protobuf，也能自动识别
            if (looksLikeXml(data)) {
                items = parseXml(new String(data, "UTF-8"));
                via = "xml";
            } else {
                items = parseProto(data);
                via = "protobuf";
            }
        } catch (Exception e) {
            err = String.valueOf(e.getMessage());
        }
        if (items.isEmpty()) {
            try {
                byte[] data = Http.getBytes(
                        "https://comment.bilibili.com/" + oid + ".xml", BiliApi.REF_WWW);
                if (looksLikeXml(data)) {
                    items = parseXml(new String(data, "UTF-8"));
                    via = "xml-fallback";
                } else {
                    items = parseProto(data);
                    via = "protobuf-fallback";
                }
            } catch (Exception e) {
                com.dsfish.bilitv.AppLog.w("BiliTV", "danmaku failed oid=" + oid + " first=" + err + " " + e);
            }
        }
        com.dsfish.bilitv.AppLog.i("BiliTV", "danmaku oid=" + oid + " via=" + via
                + " count=" + items.size() + (err == null ? "" : " err=" + err));
        Collections.sort(items, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return a.timeMs < b.timeMs ? -1 : (a.timeMs > b.timeMs ? 1 : 0);
            }
        });
        return items;
    }

    /** 去掉空白后以 < 开头就是 XML */
    private static boolean looksLikeXml(byte[] data) {
        if (data == null) return false;
        for (byte b : data) {
            if (b == ' ' || b == '\n' || b == '\r' || b == '\t') continue;
            return b == '<';
        }
        return false;
    }

    // ================= protobuf =================
    // DmSegMobileReply { repeated DanmakuElem elems = 1; }
    // DanmakuElem { id=1, progress=2(ms), mode=3, fontsize=4, color=5,
    //               midHash=6, content=7, ctime=8, weight=9, action=10,
    //               pool=11, idStr=12, attr=13 }

    private static List<Item> parseProto(byte[] data) {
        List<Item> out = new ArrayList<>();
        if (data == null || data.length == 0) return out;
        Reader r = new Reader(data);
        while (r.hasMore()) {
            long tag = r.varint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 1 && wire == 2) {
                Item it = parseElem(r.bytes());
                if (it != null) out.add(it);
            } else {
                r.skip(wire);
            }
        }
        return out;
    }

    private static Item parseElem(byte[] data) {
        Reader r = new Reader(data);
        Item it = new Item();
        boolean hasText = false;
        while (r.hasMore()) {
            long tag = r.varint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            switch (field) {
                case 2:  // progress：出现时间（毫秒）
                    it.timeMs = r.varint();
                    break;
                case 3:  // mode
                    it.mode = (int) r.varint();
                    break;
                case 5:  // color
                    it.color = (int) r.varint() & 0xFFFFFF;
                    break;
                case 7:  // content
                    it.text = r.string();
                    hasText = true;
                    break;
                default:
                    r.skip(wire);
                    break;
            }
        }
        if (!hasText || it.text.isEmpty()) return null;
        // 高级弹幕 / 代码弹幕 / BAS 需要专门渲染，直接跳过
        if (it.mode == 7 || it.mode == 8 || it.mode == 9) return null;
        return it;
    }

    /** 极简 protobuf 读取器 */
    private static class Reader {
        private final byte[] buf;
        private int pos;

        Reader(byte[] buf) {
            this.buf = buf;
        }

        boolean hasMore() {
            return pos < buf.length;
        }

        long varint() {
            long result = 0;
            int shift = 0;
            while (pos < buf.length) {
                int b = buf[pos++] & 0xFF;
                result |= ((long) (b & 0x7F)) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
                if (shift > 63) break;
            }
            return result;
        }

        byte[] bytes() {
            int len = (int) varint();
            if (len < 0 || pos + len > buf.length) {
                pos = buf.length;
                return new byte[0];
            }
            byte[] out = new byte[len];
            System.arraycopy(buf, pos, out, 0, len);
            pos += len;
            return out;
        }

        String string() {
            try {
                return new String(bytes(), "UTF-8");
            } catch (Exception e) {
                return "";
            }
        }

        void skip(int wire) {
            switch (wire) {
                case 0:
                    varint();
                    break;
                case 1:
                    pos = Math.min(buf.length, pos + 8);
                    break;
                case 2:
                    bytes();
                    break;
                case 5:
                    pos = Math.min(buf.length, pos + 4);
                    break;
                default:
                    pos = buf.length;
                    break;
            }
        }
    }

    // ================= XML 兜底 =================
    // <d p="出现秒,模式,字号,颜色,发送时间,池,uid,弹幕id">文本</d>

    private static List<Item> parseXml(String xml) throws Exception {
        List<Item> out = new ArrayList<>();
        if (xml == null || xml.isEmpty()) return out;
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new ByteArrayInputStream(xml.getBytes("UTF-8")), "UTF-8");
        int ev = p.getEventType();
        int guard = 0;
        while (ev != XmlPullParser.END_DOCUMENT && guard++ < 300000) {
            try {
                if (ev == XmlPullParser.START_TAG && "d".equals(p.getName())) {
                    String attr = p.getAttributeValue(null, "p");
                    String text = p.nextText();
                    if (attr != null && text != null && !text.isEmpty()) {
                        String[] parts = attr.split(",");
                        Item it = new Item();
                        try {
                            it.timeMs = (long) (Double.parseDouble(parts[0]) * 1000);
                            it.mode = Integer.parseInt(parts[1]);
                            it.color = Integer.parseInt(parts[3]) & 0xFFFFFF;
                        } catch (Exception ignored) {
                        }
                        it.text = text;
                        if (it.mode != 7 && it.mode != 8 && it.mode != 9) out.add(it);
                    }
                }
                ev = p.next();
            } catch (Exception e) {
                // 个别节点（CDATA / 实体拼接 / 截断）解析不动时，已经拿到的先留着用，
                // 别把整包弹幕一起丢掉
                com.dsfish.bilitv.AppLog.w("BiliTV", "dm xml stop at " + out.size() + ": " + e.getMessage());
                break;
            }
        }
        return out;
    }
}

