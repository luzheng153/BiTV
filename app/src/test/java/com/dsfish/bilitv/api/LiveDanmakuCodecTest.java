package com.dsfish.bilitv.api;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class LiveDanmakuCodecTest {

    private static final class RecordingListener implements LiveDanmakuCodec.Listener {
        final List<String> authReplies = new ArrayList<>();
        final List<String> other = new ArrayList<>();
        final List<String> danmaku = new ArrayList<>();
        int brotli;

        @Override
        public void onDanmaku(String text, int mode, int color) {
            danmaku.add(text + "/" + mode + "/" + color);
        }

        @Override
        public void onOtherCmd(String cmd) {
            other.add(cmd);
        }

        @Override
        public void onAuthReply(String text) {
            authReplies.add(text);
        }

        @Override
        public void onBrotliIgnored() {
            brotli++;
        }
    }

    @Test
    public void packetWritesBigEndianHeader() {
        byte[] p = LiveDanmakuCodec.packet(LiveDanmakuCodec.OP_AUTH, "hi".getBytes(StandardCharsets.UTF_8), 1);
        assertEquals(18, p.length);
        assertEquals(18, LiveDanmakuCodec.readInt(p, 0));
        assertEquals(16, LiveDanmakuCodec.readShort(p, 4));
        assertEquals(1, LiveDanmakuCodec.readShort(p, 6));
        assertEquals(LiveDanmakuCodec.OP_AUTH, LiveDanmakuCodec.readInt(p, 8));
        assertEquals(1, LiveDanmakuCodec.readInt(p, 12));
        assertEquals("6869", LiveDanmakuCodec.hex(p, 18).substring(32));
    }

    @Test
    public void handleDispatchesAuthReplyAndUnknownPacket() {
        RecordingListener l = new RecordingListener();
        byte[] a = LiveDanmakuCodec.packet(LiveDanmakuCodec.OP_AUTH_REPLY,
                "{\"code\":0}".getBytes(StandardCharsets.UTF_8), 1);
        byte[] b = LiveDanmakuCodec.packet(99, new byte[0], 1);
        byte[] both = new byte[a.length + b.length];
        System.arraycopy(a, 0, both, 0, a.length);
        System.arraycopy(b, 0, both, a.length, b.length);

        LiveDanmakuCodec.handle(both, l);
        assertEquals(1, l.authReplies.size());
        assertEquals("{\"code\":0}", l.authReplies.get(0));
        assertEquals(1, l.other.size());
        assertTrue(l.other.get(0).contains("op=99"));
        assertTrue(l.other.get(0).contains("len=16"));
    }

    @Test
    public void handleInflatesZlibNotifyPackets() throws Exception {
        byte[] inner = LiveDanmakuCodec.packet(LiveDanmakuCodec.OP_AUTH_REPLY,
                "ok".getBytes(StandardCharsets.UTF_8), 1);
        Deflater deflater = new Deflater();
        deflater.setInput(inner);
        deflater.finish();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[64];
        while (!deflater.finished()) {
            int n = deflater.deflate(buf);
            bos.write(buf, 0, n);
        }
        deflater.end();
        byte[] compressed = bos.toByteArray();
        byte[] outer = LiveDanmakuCodec.packet(LiveDanmakuCodec.OP_NOTIFY, compressed, 2);

        RecordingListener l = new RecordingListener();
        LiveDanmakuCodec.handle(outer, l);
        assertEquals(1, l.authReplies.size());
        assertEquals("ok", l.authReplies.get(0));
    }

    @Test
    public void handleMarksBrotliNotifyIgnored() {
        byte[] outer = LiveDanmakuCodec.packet(LiveDanmakuCodec.OP_NOTIFY, new byte[]{1, 2}, 3);
        RecordingListener l = new RecordingListener();
        LiveDanmakuCodec.handle(outer, l);
        assertEquals(1, l.brotli);
    }

    @Test
    public void truncatedPacketDoesNotCrash() {
        RecordingListener l = new RecordingListener();
        LiveDanmakuCodec.handle(new byte[]{0, 0, 0, 50, 0, 16}, l);
        assertNotNull(l);
        assertEquals(0, l.authReplies.size());
        assertEquals(0, l.other.size());
    }
}