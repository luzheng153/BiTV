package com.dsfish.bilitv.api;

import android.text.TextUtils;

import com.dsfish.bilitv.api.BiliApi.LiveUrl;
import com.dsfish.bilitv.util.LiveStreamRules;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 直播取流响应的解析与选流：只保留 AVC/HEVC，按 HLS(ts) → HLS(fmp4) → FLV 的优先级
 * 和编码偏好顺序选一组候选地址；不负责网络请求。
 */
final class LiveStreamResolver {

    private LiveStreamResolver() {
    }

    /**
     * 直播固定走 HLS(ts)：所选编码没有 HLS 就换另一种编码，
     * 两种编码都没有 HLS 才退 FLV(http_stream) 兜底。
     */
    static LiveUrl resolve(JSONObject o, int preferCodec) throws Exception {
        JSONObject data = o.getJSONObject("data");
        if (data.optInt("live_status", 0) != 1) {
            throw new Exception("主播未开播");
        }
        JSONObject play = data.optJSONObject("playurl_info");
        if (play == null) throw new Exception("无播放信息");
        JSONObject playurl = play.optJSONObject("playurl");
        if (playurl == null) throw new Exception("无播放地址");
        JSONArray streams = playurl.optJSONArray("stream");
        if (streams == null) throw new Exception("无流信息");

        LiveBucket hlsAvc = new LiveBucket();
        LiveBucket flvAvc = new LiveBucket();
        LiveBucket hlsHevc = new LiveBucket();
        LiveBucket flvHevc = new LiveBucket();
        // 只开了 fMP4 切片的房间（如甜米鸠 1820338599）没有 ts 流，单独兜底
        LiveBucket hlsAvc4 = new LiveBucket();
        LiveBucket hlsHevc4 = new LiveBucket();

        for (int i = 0; i < streams.length(); i++) {
            JSONObject st = streams.getJSONObject(i);
            String protocol = st.optString("protocol_name");
            JSONArray formats = st.optJSONArray("format");
            if (formats == null) continue;
            for (int j = 0; j < formats.length(); j++) {
                JSONObject fmt = formats.getJSONObject(j);
                String formatName = fmt.optString("format_name");
                JSONArray codecs = fmt.optJSONArray("codec");
                if (codecs == null) continue;
                for (int k = 0; k < codecs.length(); k++) {
                    JSONObject cd = codecs.getJSONObject(k);
                    String codecName = cd.optString("codec_name");
                    boolean isAvc = "avc".equalsIgnoreCase(codecName);
                    boolean isHevc = "hevc".equalsIgnoreCase(codecName);
                    // AV1 盒子解不了
                    if (!isAvc && !isHevc) continue;
                    // HLS 有两种切片：ts（老）/ fmp4（新，部分主播只开这个）；FLV 兜底
                    String kind = LiveStreamRules.streamKind(protocol, formatName);
                    if (kind == null) continue;
                    LiveBucket bucket;
                    if (LiveStreamRules.KIND_HLS_TS.equals(kind)) {
                        bucket = isAvc ? hlsAvc : hlsHevc;
                    } else if (LiveStreamRules.KIND_HLS_FMP4.equals(kind)) {
                        bucket = isAvc ? hlsAvc4 : hlsHevc4;
                    } else {
                        bucket = isAvc ? flvAvc : flvHevc;
                    }
                    buildUrls(cd, bucket);
                }
            }
        }

        LiveUrl r = new LiveUrl();
        String[] codecOrder = LiveStreamRules.codecOrder(preferCodec);
        // 先找 HLS(ts)，编码按偏好顺序
        for (String c : codecOrder) {
            LiveBucket bucket = "hevc".equals(c) ? hlsHevc : hlsAvc;
            if (bucket.urls.isEmpty()) continue;
            r.hls = true;
            r.codec = c;
            r.width = bucket.width;
            r.height = bucket.height;
            r.candidates.addAll(bucket.urls);
            r.url = r.candidates.get(0);
            return r;
        }
        // 再找 HLS(fmp4)：只开了这种切片的房间
        for (String c : codecOrder) {
            LiveBucket bucket = "hevc".equals(c) ? hlsHevc4 : hlsAvc4;
            if (bucket.urls.isEmpty()) continue;
            r.hls = true;
            r.codec = c;
            r.width = bucket.width;
            r.height = bucket.height;
            r.candidates.addAll(bucket.urls);
            r.url = r.candidates.get(0);
            return r;
        }
        // 最后退 FLV
        for (String c : codecOrder) {
            LiveBucket bucket = "hevc".equals(c) ? flvHevc : flvAvc;
            if (bucket.urls.isEmpty()) continue;
            r.hls = false;
            r.codec = c;
            r.width = bucket.width;
            r.height = bucket.height;
            r.candidates.addAll(bucket.urls);
            r.url = r.candidates.get(0);
            return r;
        }
        throw new Exception("未找到可用的直播流");
    }

    /** 同一路直播流的一组候选地址，外加接口给的原始宽高 */
    static class LiveBucket {
        final List<String> urls = new ArrayList<>();
        int width;
        int height;
    }

    /** 把一个 codec 节点下 url_info 里的所有 host 都拼出来（同一个流的多个节点） */
    static void buildUrls(JSONObject codec, LiveBucket out) {
        JSONArray urlInfo = codec.optJSONArray("url_info");
        if (urlInfo == null || urlInfo.length() == 0) return;
        String base = codec.optString("base_url");
        if (TextUtils.isEmpty(base)) return;
        for (int i = 0; i < urlInfo.length(); i++) {
            JSONObject u = urlInfo.optJSONObject(i);
            if (u == null) continue;
            String host = u.optString("host");
            String full = LiveStreamRules.fullUrl(host, base, u.optString("extra"));
            if (full == null) continue;
            if (!out.urls.contains(full)) out.urls.add(full);
        }
        if (out.width <= 0 || out.height <= 0) {
            JSONObject mi = codec.optJSONObject("media_info");
            if (mi != null) {
                out.width = mi.optInt("width", 0);
                out.height = mi.optInt("height", 0);
            }
        }
    }
}