package com.dsfish.bilitv.api;

import android.text.TextUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import com.dsfish.bilitv.api.BiliApi.*;
import static com.dsfish.bilitv.api.BiliApi.REF_WWW;
import static com.dsfish.bilitv.api.ApiUtils.shortUrl;
import static com.dsfish.bilitv.api.ApiUtils.firstNonEmpty;

final class PlayUrlSupport {
    /** DASH 选轨结果（番剧 / 普通视频共用） */
    static class DashPick {
        JSONObject video;
        JSONObject audio;
        int videoCodec;
        String audioCodec = "AAC";
        final List<Integer> accept = new ArrayList<>();
    }

    /**
     * 从 dash 对象里挑一条视频轨 + 一条音频轨。
     * 视频：AVC(codecid=7) / HEVC(codecid=12) 都能硬解，AV1(13) 没有解码器直接跳过；
     *      选哪种就只用哪种，只有该编码一条轨道都没有时才回退另一种。
     * 音频：优先杜比（ec-3 / ac-3，盒子硬解），其次码率最高的 AAC；flac 盒子没有解码器，跳过。
     * allowDolby=false 时跳过杜比轨，直接选 AAC。
     */
    static DashPick pickDash(JSONObject dash, int qn, boolean allowDolby,
                                     int preferCodec, String tag) {
        DashPick pick = new DashPick();
        List<JSONObject> avc = new ArrayList<>();
        List<JSONObject> hevc = new ArrayList<>();
        JSONArray vids = dash.optJSONArray("video");
        if (vids != null) {
            for (int i = 0; i < vids.length(); i++) {
                JSONObject v = vids.optJSONObject(i);
                if (v == null) continue;
                int codec = v.optInt("codecid");
                if (codec == 7) avc.add(v);
                else if (codec == 12) hevc.add(v);
            }
        }
        sortTracksDesc(avc);
        sortTracksDesc(hevc);
        boolean preferHevc = preferCodec == 12;
        List<JSONObject> chosen = preferHevc ? hevc : avc;
        JSONObject first = pickTrack(chosen, qn);
        if (first != null) {
            pick.video = first;
            pick.videoCodec = preferHevc ? 12 : 7;
        } else {
            List<JSONObject> other = preferHevc ? avc : hevc;
            pick.video = pickTrack(other, qn);
            pick.videoCodec = preferHevc ? 7 : 12;
            chosen = other;
        }
        if (pick.video != null) {
            for (JSONObject v : chosen) {
                int id = v.optInt("id");
                if (id > 0 && !pick.accept.contains(id)) pick.accept.add(id);
            }
            // 把选中轨道的 profile/level 也记下来：HEVC 崩的时候才能对上「哪一类流会崩」
            com.dsfish.bilitv.AppLog.i("BiliTV", "dash track id=" + pick.video.optInt("id")
                    + " " + pick.video.optString("codecs")
                    + " " + pick.video.optInt("width") + "x" + pick.video.optInt("height")
                    + "@" + pick.video.optString("frame_rate")
                    + " bw=" + pick.video.optInt("bandwidth"));
        }

        JSONArray auds = dash.optJSONArray("audio");
        if (auds != null) {
            JSONObject bestAac = null;
            JSONObject bestDolby = null;
            JSONObject bestFlac = null;
            StringBuilder all = new StringBuilder();
            for (int i = 0; i < auds.length(); i++) {
                JSONObject a = auds.optJSONObject(i);
                if (a == null) continue;
                String codecs = a.optString("codecs");
                int bw = a.optInt("bandwidth");
                all.append('[').append(a.optInt("id")).append(' ')
                        .append(codecs).append(' ').append(bw).append("] ");
                if (codecs == null) continue;
                if (codecs.startsWith("mp4a")) {
                    if (bestAac == null || bw > bestAac.optInt("bandwidth")) bestAac = a;
                } else if (codecs.startsWith("ec-3") || codecs.startsWith("eac3")
                        || codecs.startsWith("ac-3") || codecs.startsWith("ac3")) {
                    if (bestDolby == null || bw > bestDolby.optInt("bandwidth")) bestDolby = a;
                } else if (codecs.startsWith("fLaC") || codecs.startsWith("flac")
                        || codecs.startsWith("FLAC")) {
                    // Hi-Res（30251，24bit FLAC 无损）
                    if (bestFlac == null || bw > bestFlac.optInt("bandwidth")) bestFlac = a;
                }
            }

            // 盒子解码器是固定的：AML.google.ac3/eac3/dtshd 有硬解；FLAC 只有编码器。
            // 不要在运行时调 MediaCodecUtil 探测：Android 6 的 ART 会和 ExoPlayer 自身的
            // 解码器查询并发触发 native SIGSEGV（21:07 / 21:09 的卡退就是这么来的）。
            com.dsfish.bilitv.AppLog.i("BiliTV", tag + " audio tracks: " + all
                    + " | 本机解码器 ac3/eac3/dtshd=有 flac=无");

            boolean dolbyOk = allowDolby && bestDolby != null;
            boolean flacOk = false;   // 没有 FLAC 解码器，先不下发 Hi-Res 音轨
            if (flacOk) {
                // Hi-Res 优先：无损，码率最高；解不了才往下退
                pick.audio = bestFlac;
                pick.audioCodec = "FLAC";
            } else if (dolbyOk) {
                pick.audio = bestDolby;
                pick.audioCodec = "DOLBY";
            } else if (bestAac != null) {
                pick.audio = bestAac;
                pick.audioCodec = "AAC";
            }
            if (bestFlac != null && !flacOk) {
                com.dsfish.bilitv.AppLog.i("BiliTV", tag + " Hi-Res 音轨存在但本机无 FLAC 解码器，已跳过");
            }
        }
        return pick;
    }

    /** 轨道按档位 id 从高到低排序 */
    static void sortTracksDesc(List<JSONObject> tracks) {
        if (tracks == null || tracks.size() < 2) return;
        java.util.Collections.sort(tracks, new java.util.Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return b.optInt("id") - a.optInt("id");
            }
        });
    }

    /** 在已降序的轨道里取不超过 qn 的最高档；全都高于 qn 时退到最低档 */
    static JSONObject pickTrack(List<JSONObject> sortedDesc, int qn) {
        if (sortedDesc == null || sortedDesc.isEmpty()) return null;
        for (JSONObject v : sortedDesc) {
            if (v.optInt("id") <= qn) return v;
        }
        // 全部轨道都高于请求档位（接口只给 4K/HDR 时会这样）：
        // 宁可返回 null 让上层走 MP4 兜底，也不要把 4K60 HEVC 塞给 S905L 把解码器压垮
        com.dsfish.bilitv.AppLog.w("BiliTV", "no track <= qn " + qn + ", lowest offered="
                + sortedDesc.get(sortedDesc.size() - 1).optInt("id"));
        return null;
    }

    /** 取轨道的主地址 + 备用地址 */
    static List<String> trackCandidates(JSONObject track) {
        List<String> cands = new ArrayList<>();
        String main = firstNonEmpty(track.optString("base_url"), track.optString("baseUrl"));
        if (!TextUtils.isEmpty(main)) cands.add(main);
        JSONArray backups = track.optJSONArray("backup_url");
        if (backups == null) backups = track.optJSONArray("backupUrl");
        if (backups != null) {
            for (int i = 0; i < backups.length(); i++) {
                String b = backups.optString(i);
                if (!TextUtils.isEmpty(b) && !cands.contains(b)) cands.add(b);
            }
        }
        return cands;
    }

    private static final int PROBE_THREADS = 6;
    private static final int PROBE_QUEUE_CAPACITY = 24;
    private static final long PROBE_WAIT_MS = 6000L;

    /**
     * CDN 探测共享线程池：daemon 线程不阻止进程退出，有界队列避免并发起播/预取/测速时无限堆积；
     * 队列满时由调用线程兜底执行，形成背压而不是直接拒绝探测任务。
     */
    private static final ExecutorService PROBE_POOL = createProbePool();

    private static ExecutorService createProbePool() {
        final AtomicInteger index = new AtomicInteger(1);
        ThreadFactory factory = new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "bili-cdn-probe-" + index.getAndIncrement());
                t.setDaemon(true);
                return t;
            }
        };
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                PROBE_THREADS, PROBE_THREADS, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(PROBE_QUEUE_CAPACITY),
                factory, new ThreadPoolExecutor.CallerRunsPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static void cancelRemaining(List<Future<String>> futures) {
        for (Future<String> future : futures) {
            if (future != null && !future.isDone()) future.cancel(true);
        }
    }

    /** CDN 优选结果缓存（抽成纯 Java 工具类，便于单测）。 */
    private static final com.dsfish.bilitv.util.CdnPreferCache PREF_CACHE =
            new com.dsfish.bilitv.util.CdnPreferCache();

    private static String hostOf(String url) {
        return com.dsfish.bilitv.util.CdnPreferCache.hostOf(url);
    }

    /** 命中优选缓存且当前候选列表仍包含该 host 时，把对应 URL 提到最前并返回。 */
    private static String takePreferred(List<String> urls) {
        String cached = PREF_CACHE.takePreferred(urls, System.currentTimeMillis());
        if (cached != null) moveToFront(urls, cached);
        return cached;
    }

    private static void rememberPreferred(List<String> urls, String winnerUrl) {
        PREF_CACHE.rememberPreferred(urls, winnerUrl, System.currentTimeMillis());
    }

    /** 网络切换 / 切换 CDN 线路后清空 CDN 优选结果，下次起播重新探测。 */
    public static void clearPreferredHosts() {
        PREF_CACHE.clear();
    }

    /**
     * 并发探测候选地址，返回最先连通的那个（全部不通则返回第一个）。
     * B 站 CDN 主地址常 302 到很慢的调度节点，串行逐个探测会把起播拖到一分钟以上。
     * 同一组 host 在 TTL 内直接复用上次最快节点，不再重复探测。
     */
    public static String pickUrlFast(List<String> urls) {
        if (urls == null || urls.isEmpty()) return "";
        if (urls.size() == 1) return urls.get(0);
        String cached = takePreferred(urls);
        if (cached != null) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "cdn prefer hit " + hostOf(cached));
            return cached;
        }

        final CompletionService<String> completion = new ExecutorCompletionService<>(PROBE_POOL);
        final List<Future<String>> futures = new ArrayList<>(urls.size());
        for (final String u : urls) {
            futures.add(completion.submit(new Callable<String>() {
                @Override
                public String call() {
                    if (Thread.currentThread().isInterrupted()) return null;
                    boolean ok = Http.probe(u, REF_WWW);
                    // 只记录失败，成功的不打（否则日志刷屏会被系统折叠）
                    if (!ok) com.dsfish.bilitv.AppLog.w("BiliTV", "probe fail " + shortUrl(u));
                    return ok ? u : null;
                }
            }));
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PROBE_WAIT_MS);
        try {
            for (int i = 0; i < futures.size(); i++) {
                long remainNanos = deadline - System.nanoTime();
                if (remainNanos <= 0) break;
                Future<String> done = completion.poll(remainNanos, TimeUnit.NANOSECONDS);
                if (done == null) break;
                String w = done.get();
                if (w != null) {
                    cancelRemaining(futures);
                    rememberPreferred(urls, w);
                    return w;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException ignored) {
        } finally {
            cancelRemaining(futures);
        }
        return urls.get(0);
    }

    static void moveToFront(List<String> list, String first) {
        if (list == null || list.size() < 2 || TextUtils.isEmpty(first)) return;
        int idx = list.indexOf(first);
        if (idx > 0) {
            list.remove(idx);
            list.add(0, first);
        }
    }

    /** 从 durl 里取出主地址 + 备用 CDN 地址（只取第一段） */
    static List<String> durlCandidates(JSONArray durl) {
        List<String> list = new ArrayList<>();
        if (durl == null || durl.length() == 0) return list;
        JSONObject d = durl.optJSONObject(0);
        if (d == null) return list;
        String main = d.optString("url");
        if (!TextUtils.isEmpty(main)) list.add(main);
        JSONArray backups = d.optJSONArray("backup_url");
        if (backups != null) {
            for (int i = 0; i < backups.length(); i++) {
                String b = backups.optString(i);
                if (!TextUtils.isEmpty(b) && !list.contains(b)) list.add(b);
            }
        }
        return list;
    }

    /**
     * 依次探测候选地址，返回第一个能连通的。
     * 番剧/影视的主 CDN 常在非标准端口（4483）上，部分网络不通，必须能回退备用 CDN。
     */
    public static String pickUrl(List<String> urls) {
        if (urls == null || urls.isEmpty()) return "";
        String cached = takePreferred(urls);
        if (cached != null) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "cdn prefer hit " + hostOf(cached));
            return cached;
        }
        for (String u : urls) {
            if (Http.probe(u, REF_WWW)) {
                rememberPreferred(urls, u);
                return u;
            }
        }
        return urls.get(0);
    }

}

