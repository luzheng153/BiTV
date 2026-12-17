package com.dsfish.bilitv.api;

import android.text.TextUtils;

import com.dsfish.bilitv.util.Sp;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** HTTP 客户端：统一 UA / Referer / Cookie，buvid 自动生成 */
public class Http {

    public static final String UA_PC =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/120.0.0.0 Safari/537.36";

    private static OkHttpClient client;

    public static synchronized OkHttpClient client() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                    .connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .writeTimeout(12, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build();
        }
        return client;
    }

    /** 首次启动生成 buvid3（B 站风控必需） */
    public static void ensureBuvid() {
        if (TextUtils.isEmpty(Sp.get("buvid3", ""))) {
            String b = UUID.randomUUID().toString().toUpperCase().replace("-", "") + "infoc";
            Sp.put("buvid3", b);
            Sp.putLong("b_nut", System.currentTimeMillis() / 1000);
        }
    }

    public static String cookie() {
        StringBuilder sb = new StringBuilder();
        String login = Sp.get("cookie", "");
        if (!TextUtils.isEmpty(login)) sb.append(login).append("; ");
        // 登录态里可能已经带了 buvid3 / b_nut（saveCookies 会持久化服务端下发的那份），
        // 同名只留一份：本地生成的 buvid3 与服务端下发的不一致时，B 站风控会认错设备
        if (!containsCookie(login, "buvid3")) {
            sb.append("buvid3=").append(Sp.get("buvid3", "")).append("; ");
        }
        if (!containsCookie(login, "b_nut")) {
            sb.append("b_nut=").append(Sp.getLong("b_nut", 0));
        }
        String out = sb.toString();
        return out.endsWith("; ") ? out.substring(0, out.length() - 2) : out;
    }

    private static boolean containsCookie(String cookies, String name) {
        if (TextUtils.isEmpty(cookies)) return false;
        for (String c : cookies.split(";")) {
            if (c.trim().startsWith(name + "=")) return true;
        }
        return false;
    }

    /** GET JSON 文本 */
    public static String get(String url, String referer) throws IOException {
        Response resp = execute(url, referer);
        try {
            ResponseBody body = resp.body();
            if (!resp.isSuccessful() || body == null) {
                throw new IOException("HTTP " + resp.code());
            }
            return body.string();
        } finally {
            resp.close();
        }
    }

    /**
     * GET 二进制（弹幕用）。
     * B 站弹幕接口会无视 Accept-Encoding 直接回 Content-Encoding: deflate（而且是 raw deflate，
     * 没有 zlib 头），OkHttp 只会自动解 gzip，所以这里自己按响应头解压。
     */
    public static byte[] getBytes(String url, String referer) throws IOException {
        Response resp = execute(url, referer);
        try {
            ResponseBody body = resp.body();
            if (!resp.isSuccessful() || body == null) {
                throw new IOException("HTTP " + resp.code());
            }
            byte[] raw = body.bytes();
            String enc = resp.header("Content-Encoding");
            if (enc == null) enc = "";
            enc = enc.trim().toLowerCase(java.util.Locale.US);
            try {
                if (enc.contains("gzip") || isGzip(raw)) {
                    return readAll(new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(raw)));
                }
                if (enc.contains("deflate") || looksDeflate(raw)) {
                    try {
                        return readAll(new java.util.zip.InflaterInputStream(
                                new java.io.ByteArrayInputStream(raw)));
                    } catch (Exception e) {
                        // raw deflate（无 zlib 头）
                        java.util.zip.Inflater inf = new java.util.zip.Inflater(true);
                        try {
                            inf.setInput(raw);
                            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                            byte[] buf = new byte[4096];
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
                }
            } catch (Exception e) {
                android.util.Log.w("BiliTV", "decompress failed enc=" + enc + " " + e);
            }
            return raw;
        } finally {
            resp.close();
        }
    }

    private static boolean isGzip(byte[] b) {
        return b != null && b.length > 2 && (b[0] & 0xFF) == 0x1F && (b[1] & 0xFF) == 0x8B;
    }

    /** 没有响应头时的兜底判断：zlib 头（0x78 / 0x08 开头且校验通过） */
    private static boolean looksDeflate(byte[] b) {
        if (b == null || b.length < 2) return false;
        int cmf = b[0] & 0xFF;
        int flg = b[1] & 0xFF;
        return (cmf & 0x0F) == 8 && ((cmf << 8) + flg) % 31 == 0;
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }

    /** GET JSON 文本（带额外请求头，App 端推荐接口要伪装客户端头） */
    public static String getWithHeaders(String url, String referer,
                                        Map<String, String> extra) throws IOException {
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", UA_PC)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Cookie", cookie());
        if (!TextUtils.isEmpty(referer)) rb.header("Referer", referer);
        if (extra != null) {
            for (Map.Entry<String, String> e : extra.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    rb.header(e.getKey(), e.getValue());   // 同名头覆盖（如 User-Agent）
                }
            }
        }
        Response resp = client().newCall(rb.build()).execute();
        try {
            ResponseBody body = resp.body();
            if (!resp.isSuccessful() || body == null) throw new IOException("HTTP " + resp.code());
            return body.string();
        } finally {
            resp.close();
        }
    }

    /** GET 并把 Set-Cookie 里的登录凭据落盘（扫码登录用） */
    public static String getAndSaveCookies(String url, String referer) throws IOException {
        Response resp = execute(url, referer);
        try {
            saveCookies(resp.headers("Set-Cookie"));
            ResponseBody body = resp.body();
            if (!resp.isSuccessful() || body == null) {
                throw new IOException("HTTP " + resp.code());
            }
            return body.string();
        } finally {
            resp.close();
        }
    }

    /** POST（空表单），退出登录等需要 CSRF 的接口用 */
    public static String post(String url, String referer) throws IOException {
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", UA_PC)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Cookie", cookie())
                .post(new FormBody.Builder().build());

        if (!TextUtils.isEmpty(referer)) {
            rb.header("Referer", referer);
            try {
                HttpUrl u = HttpUrl.parse(referer);
                if (u != null) {
                    rb.header("Origin", u.scheme() + "://" + u.host());
                }
            } catch (Exception ignored) {
            }
        }

        Response resp = client().newCall(rb.build()).execute();
        try {
            ResponseBody body = resp.body();
            if (body == null) return "";
            return body.string();
        } finally {
            resp.close();
        }
    }

    /** POST（带表单参数），历史上报 / 收藏投币这类需要 CSRF 的接口用 */
    public static String postForm(String url, String referer, Map<String, String> form) throws IOException {
        FormBody.Builder fb = new FormBody.Builder();
        if (form != null) {
            for (Map.Entry<String, String> e : form.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) fb.add(e.getKey(), e.getValue());
            }
        }

        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", UA_PC)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", cookie())
                .post(fb.build());

        if (!TextUtils.isEmpty(referer)) {
            rb.header("Referer", referer);
            try {
                HttpUrl u = HttpUrl.parse(referer);
                if (u != null) {
                    rb.header("Origin", u.scheme() + "://" + u.host());
                }
            } catch (Exception ignored) {
            }
        }

        Response resp = client().newCall(rb.build()).execute();
        try {
            ResponseBody body = resp.body();
            if (body == null) return "";
            return body.string();
        } finally {
            resp.close();
        }
    }

    private static OkHttpClient probeClient;

    private static OkHttpClient speedClient;

    /**
     * CDN 测速：模拟下载一段视频数据来算速度（照 PiliPlus 的 CDN 测速做法）。
     *
     * 发 Range 请求只取前 maxBytes 字节，边读边计时，读够 maxBytes 或超过 maxMs 立刻断开，
     * 结果是「已下载字节 ÷ 用时」，不是整段文件的平均速度；只用于横向比较各条线路。
     *
     * 读数不足 maxBytes 就 EOF（样本很短 / 服务端提前截断）：结果不是「这条线路慢」，
     * 而是「这条线路这个样本只有这么多」—— 拿它除以用时会把慢线路算得飞快。
     * 所以退回不带 Range 的完整 GET 再试一次（最多读 maxBytes 或等满 maxMs）；还没下满就
     * 如实报错，不再把短读当成绩（2.5.1 及以前的问题）。
     *
     * 不抛异常：成功返回 "12.34 MB/s"，失败返回给人看的原因（4xx 单独提示，多半是
     * 这条线路不接受这个视频的签名）。
     */
    public static String speedTest(String url, String referer, long maxBytes, long maxMs) {
        if (TextUtils.isEmpty(url)) return "地址为空";
        if (speedClient == null) {
            speedClient = new OkHttpClient.Builder()
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build();
        }
        // 先按 Range 取（最省流量，命中 206）；不够 maxBytes 就退一次完整 GET
        Sample s = speedTestOnce(url, referer, maxBytes, maxMs, true);
        if (s.shortRead) {
            // Range 没下满就 EOF：退一次完整 GET 重新计时（不信任短读算出来的数）
            s = speedTestOnce(url, referer, maxBytes, maxMs, false);
        }
        return s.text;
    }

    /** 一次测速的结果：text 是给人看的文案；short=true 表示这次没测满 maxBytes 就 EOF，不可信 */
    private static final class Sample {
        final String text;
        final boolean shortRead;

        Sample(String text, boolean shortRead) {
            this.text = text;
            this.shortRead = shortRead;
        }
    }

    private static Sample speedTestOnce(String url, String referer, long maxBytes, long maxMs,
                                        boolean useRange) {
        Response resp = null;
        long start = android.os.SystemClock.elapsedRealtime();
        long bytes = 0;
        try {
            Request.Builder rb = new Request.Builder()
                    .url(url)
                    .header("User-Agent", UA_PC);
            if (useRange) rb.header("Range", "bytes=0-" + (maxBytes - 1));
            if (!TextUtils.isEmpty(referer)) rb.header("Referer", referer);
            resp = speedClient.newCall(rb.get().build()).execute();
            int code = resp.code();
            if (!resp.isSuccessful() && code != 206) {
                if (code >= 400 && code < 500) return new Sample("不可用（HTTP " + code + "）", false);
                return new Sample("HTTP " + code, false);
            }
            ResponseBody body = resp.body();
            if (body == null) return new Sample("无响应体", false);
            java.io.InputStream in = body.byteStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while (true) {
                n = in.read(buf);
                if (n <= 0) break;              // EOF
                bytes += n;
                long ms = android.os.SystemClock.elapsedRealtime() - start;
                if (bytes >= maxBytes || ms >= maxMs) break;
            }
            long ms = Math.max(1, android.os.SystemClock.elapsedRealtime() - start);
            boolean timedOut = ms >= maxMs;
            if (bytes < maxBytes && !timedOut) {
                // 没下满就 EOF：短样本/被截断，这次的数不可信，交回外层换完整 GET 或报错
                return new Sample("失败：样本不足（" + (bytes / 1024) + " KB）", true);
            }
            double mbps = bytes * 1000.0 / ms / 1048576.0;
            return new Sample(String.format(java.util.Locale.US, "%.2f MB/s", mbps), false);
        } catch (Exception e) {
            String m = e.getMessage();
            return new Sample("失败：" + (TextUtils.isEmpty(m) ? e.getClass().getSimpleName() : m), false);
        } finally {
            if (resp != null) resp.close();
        }
    }

    /**
     * 探测播放地址能否连通（主 CDN 不通时切换备用 CDN）。
     * 会跟随 302 跳转并要求最终响应为 2xx/206，超时 4 秒。
     */
    public static boolean probe(String url, String referer) {
        if (TextUtils.isEmpty(url)) return false;
        try {
            if (probeClient == null) {
                probeClient = new OkHttpClient.Builder()
                        .connectTimeout(4, TimeUnit.SECONDS)
                        .readTimeout(4, TimeUnit.SECONDS)
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .build();
            }
            Request.Builder rb = new Request.Builder()
                    .url(url)
                    .header("User-Agent", UA_PC)
                    .header("Range", "bytes=0-0");
            if (!TextUtils.isEmpty(referer)) rb.header("Referer", referer);
            Response resp = probeClient.newCall(rb.get().build()).execute();
            try {
                return resp.isSuccessful();
            } finally {
                resp.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static Response execute(String url, String referer) throws IOException {
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", UA_PC)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Cookie", cookie());

        if (!TextUtils.isEmpty(referer)) {
            rb.header("Referer", referer);
            try {
                HttpUrl u = HttpUrl.parse(referer);
                if (u != null) {
                    rb.header("Origin", u.scheme() + "://" + u.host());
                }
            } catch (Exception ignored) {
            }
        }
        return client().newCall(rb.build()).execute();
    }

    /** 从响应头里提取 Set-Cookie 中需要持久化的字段 */
    public static void saveCookies(List<String> setCookieHeaders) {
        if (setCookieHeaders == null || setCookieHeaders.isEmpty()) return;
        String saved = Sp.get("cookie", "");
        for (String h : setCookieHeaders) {
            String pair = h.split(";", 2)[0];
            if (pair.startsWith("SESSDATA=") || pair.startsWith("bili_jct=")
                    || pair.startsWith("DedeUserID=") || pair.startsWith("sid=")
                    || pair.startsWith("buvid3=")) {
                String name = pair.split("=", 2)[0];
                // 移除旧的同名 cookie 再追加
                saved = removeCookie(saved, name);
                saved = saved.isEmpty() ? pair : saved + "; " + pair;
            }
        }
        Sp.put("cookie", saved);
    }

    private static String removeCookie(String cookies, String name) {
        StringBuilder sb = new StringBuilder();
        for (String c : cookies.split(";")) {
            String t = c.trim();
            if (t.isEmpty() || t.startsWith(name + "=")) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(t);
        }
        return sb.toString();
    }
}
