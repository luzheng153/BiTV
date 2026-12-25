package com.dsfish.bilitv.api;

import android.text.TextUtils;

import com.dsfish.bilitv.util.ActiveCalls;
import com.dsfish.bilitv.util.CookieHeader;
import com.dsfish.bilitv.util.Sp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.Dns;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import java.io.Closeable;

/** HTTP 客户端：统一 UA / Referer / Cookie，buvid 自动生成 */
public class Http {

    public static final String UA_PC =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/120.0.0.0 Safari/537.36";

    /** 默认超时：接口 JSON 请求 */
    private static final int CONNECT_TIMEOUT_SEC = 12;
    private static final int READ_TIMEOUT_SEC = 20;
    private static final int WRITE_TIMEOUT_SEC = 12;
    /** CDN 探测 / 测速的短超时 */
    private static final int PROBE_TIMEOUT_SEC = 4;
    private static final int SPEED_TIMEOUT_SEC = 5;

    /** 全局共享连接池：API、CDN 探测、测速复用同一条 TLS/HTTP 连接，不重复握手 */
    private static final ConnectionPool SHARED_POOL =
            new ConnectionPool(5, 5, TimeUnit.MINUTES);
    /** 全局共享 DNS 缓存：B 站接口与 CDN 域名重复查询直接命中内存 */
    private static final Dns SHARED_DNS = new DnsCache();

    private static OkHttpClient client;

    public static synchronized OkHttpClient client() {
        if (client == null) {
            client = baseClientBuilder().build();
        }
        return client;
    }

    private static OkHttpClient webSocketClient;

    /** 直播弹幕 WebSocket：复用统一连接池 / DNS 缓存 / 线程池，只把读超时设为 0（长连接靠业务心跳）。 */
    public static synchronized OkHttpClient webSocketClient() {
        if (webSocketClient == null) {
            webSocketClient = client().newBuilder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(0, TimeUnit.MILLISECONDS)
                    .build();
        }
        return webSocketClient;
    }

    /** 所有客户端共用的连接池、DNS 缓存、默认超时与重定向策略。 */
    private static OkHttpClient.Builder baseClientBuilder() {
        return new OkHttpClient.Builder()
                .connectionPool(SHARED_POOL)
                .dns(SHARED_DNS)
                .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
                .writeTimeout(WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(true);
    }

    /** 网络切换后清空 DNS 与连接池，避免继续复用切网前失效的解析结果和长连接。 */
    public static synchronized void onNetworkChanged() {
        if (SHARED_DNS instanceof DnsCache) ((DnsCache) SHARED_DNS).clear();
        SHARED_POOL.evictAll();
    }

    /** 带 TTL 的内存 DNS 缓存：避免同一批 CDN 域名反复走系统 DNS。 */
    private static final class DnsCache implements Dns {
        private static final long TTL_MS = 3 * 60 * 1000L;
        private static final int MAX_ENTRIES = 64;

        private static final class Entry {
            final List<InetAddress> addresses;
            final long expireAt;

            Entry(List<InetAddress> addresses, long expireAt) {
                this.addresses = addresses;
                this.expireAt = expireAt;
            }
        }

        private final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();

        void clear() {
            cache.clear();
        }

        @Override
        public List<InetAddress> lookup(String hostname) throws UnknownHostException {
            if (TextUtils.isEmpty(hostname)) {
                throw new UnknownHostException("hostname == null");
            }
            long now = System.currentTimeMillis();
            Entry hit = cache.get(hostname);
            if (hit != null && hit.expireAt > now) return hit.addresses;
            List<InetAddress> resolved = Dns.SYSTEM.lookup(hostname);
            if (resolved != null && !resolved.isEmpty()) {
                if (cache.size() >= MAX_ENTRIES) cache.clear();
                cache.put(hostname, new Entry(new ArrayList<>(resolved), now + TTL_MS));
            }
            return resolved;
        }
    }

    /** 统一 App 端请求头：UA / Accept / 语言 / Cookie（+ 可选 Referer、Origin）。 */
    private static Request.Builder apiRequest(String url, String referer, boolean withOrigin) {
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", UA_PC)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Cookie", cookie());
        if (!TextUtils.isEmpty(referer)) {
            rb.header("Referer", referer);
            if (withOrigin) {
                try {
                    HttpUrl u = HttpUrl.parse(referer);
                    if (u != null) rb.header("Origin", u.scheme() + "://" + u.host());
                } catch (Exception ignored) {
                }
            }
        }
        return rb;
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
        BoundResponse resp = execute(url, referer);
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
        BoundResponse resp = execute(url, referer);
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
                com.dsfish.bilitv.AppLog.w("BiliTV", "decompress failed enc=" + enc + " " + e);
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
        Request.Builder rb = apiRequest(url, referer, false);
        if (extra != null) {
            for (Map.Entry<String, String> e : extra.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    rb.header(e.getKey(), e.getValue());   // 同名头覆盖（如 User-Agent）
                }
            }
        }
        BoundResponse resp = executeBound(client().newCall(rb.build()));
        try {
            ResponseBody body = resp.body();
            if (!resp.isSuccessful() || body == null) throw new IOException("HTTP " + resp.code());
            return body.string();
        } finally {
            resp.close();
        }
    }

    /** GET 并把 Set-Cookie 里的登录凭据落盘（扫码登录用；普通请求现在也会自动合并 Set-Cookie） */
    public static String getAndSaveCookies(String url, String referer) throws IOException {
        return get(url, referer);
    }

    /** POST（空表单），退出登录等需要 CSRF 的接口用 */
    public static String post(String url, String referer) throws IOException {
        Request.Builder rb = apiRequest(url, referer, true)
                .post(new FormBody.Builder().build());
        BoundResponse resp = executeBound(client().newCall(rb.build()));
        try {
            if (!resp.isSuccessful()) throw new IOException("HTTP " + resp.code());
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

        Request.Builder rb = apiRequest(url, referer, true)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .post(fb.build());
        BoundResponse resp = executeBound(client().newCall(rb.build()));
        try {
            if (!resp.isSuccessful()) throw new IOException("HTTP " + resp.code());
            ResponseBody body = resp.body();
            if (body == null) return "";
            return body.string();
        } finally {
            resp.close();
        }
    }

    private static volatile OkHttpClient probeClient;
    private static volatile OkHttpClient speedClient;

    private static OkHttpClient probeClient() {
        OkHttpClient c = probeClient;
        if (c == null) {
            synchronized (Http.class) {
                c = probeClient;
                if (c == null) {
                    c = baseClientBuilder()
                            .connectTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                            .readTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                            .build();
                    probeClient = c;
                }
            }
        }
        return c;
    }

    private static OkHttpClient speedClient() {
        OkHttpClient c = speedClient;
        if (c == null) {
            synchronized (Http.class) {
                c = speedClient;
                if (c == null) {
                    c = baseClientBuilder()
                            .connectTimeout(SPEED_TIMEOUT_SEC, TimeUnit.SECONDS)
                            .readTimeout(SPEED_TIMEOUT_SEC, TimeUnit.SECONDS)
                            .build();
                    speedClient = c;
                }
            }
        }
        return c;
    }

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
        BoundResponse resp = null;
        long start = android.os.SystemClock.elapsedRealtime();
        long bytes = 0;
        try {
            Request.Builder rb = new Request.Builder()
                    .url(url)
                    .header("User-Agent", UA_PC);
            if (useRange) rb.header("Range", "bytes=0-" + (maxBytes - 1));
            if (!TextUtils.isEmpty(referer)) rb.header("Referer", referer);
            resp = executeBound(speedClient().newCall(rb.get().build()));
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
                // 关闭测速面板 / 离开设置页后 Thread.interrupt 与 OkHttp cancel 会生效：立刻停读
                if (Thread.currentThread().isInterrupted()) {
                    return new Sample("已取消", false);
                }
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
            Request.Builder rb = new Request.Builder()
                    .url(url)
                    .header("User-Agent", UA_PC)
                    .header("Range", "bytes=0-0");
            if (!TextUtils.isEmpty(referer)) rb.header("Referer", referer);
            BoundResponse resp = executeBound(probeClient().newCall(rb.get().build()));
            try {
                return resp.isSuccessful();
            } finally {
                resp.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static BoundResponse execute(String url, String referer) throws IOException {
        return executeBound(client().newCall(apiRequest(url, referer, true).build()));
    }

    /** 绑定了取消钩子的响应：只有 close()（读完 body）时才解绑。 */
    private static final class BoundResponse implements Closeable {
        private final Response response;
        private final Closeable hook;

        BoundResponse(Response response, Closeable hook) {
            this.response = response;
            this.hook = hook;
        }

        boolean isSuccessful() {
            return response.isSuccessful();
        }

        int code() {
            return response.code();
        }

        ResponseBody body() {
            return response.body();
        }

        String header(String name) {
            return response.header(name);
        }

        List<String> headers(String name) {
            return response.headers(name);
        }

        @Override
        public void close() {
            try {
                response.close();
            } finally {
                try {
                    hook.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 执行同步 Call，并把它登记到当前线程的取消钩子上（Async.Job.cancel 可立即断开）。
     * 钩子要等响应体读完、BoundResponse.close() 时才解绑：只绑到响应头返回的话，
     * 读 body 期间取消不掉，慢响应会继续占着 Async.POOL 的线程。
     */
    private static BoundResponse executeBound(final Call call) throws IOException {
        final Closeable hook = ActiveCalls.bind(new Runnable() {
            @Override
            public void run() {
                call.cancel();
            }
        });
        try {
            if (Thread.currentThread().isInterrupted()) call.cancel();
            Response resp = call.execute();
            saveResponseCookies(resp);
            return new BoundResponse(resp, hook);
        } catch (IOException | RuntimeException e) {
            try {
                hook.close();
            } catch (Exception ignored) {
            }
            throw e;
        }
    }

    /** 普通接口响应里带了新的登录 Cookie 也顺手合并落盘（以前只有扫码登录轮询会保存）。 */
    private static void saveResponseCookies(Response resp) {
        if (resp == null || resp.request() == null || resp.request().url() == null) return;
        String host = resp.request().url().host();
        if (host == null) return;
        String h = host.toLowerCase(java.util.Locale.US);
        if (!"bilibili.com".equals(h) && !h.endsWith(".bilibili.com")) return;
        List<String> setCookies = resp.headers("Set-Cookie");
        if (setCookies == null || setCookies.isEmpty()) return;
        saveCookies(setCookies);
    }

    /**
     * 从响应头里提取 Set-Cookie 中需要持久化的登录字段并合并到本地。
     * 空值 / deleted / Max-Age=0 / 已过期视为删除该字段。
     */
    public static void saveCookies(List<String> setCookieHeaders) {
        if (setCookieHeaders == null || setCookieHeaders.isEmpty()) return;
        String saved = Sp.get("cookie", "");
        String merged = CookieHeader.merge(saved, setCookieHeaders, System.currentTimeMillis());
        if (!merged.equals(saved)) Sp.put("cookie", merged);
    }
}

