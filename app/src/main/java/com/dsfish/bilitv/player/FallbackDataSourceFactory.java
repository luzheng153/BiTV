package com.dsfish.bilitv.player;

import android.net.Uri;

import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.TransferListener;

import java.io.IOException;
import java.util.List;

/**
 * 带备用地址回退的数据源。
 *
 * B 站 CDN 常出现「探测能连通，但真正拉分片时连接被掐断（unexpected end of stream）」
 * 的情况。这里在 open 失败时自动换下一个备用地址重试，并记住上次成功的地址，
 * 后续分片直接用它，避免每个分片都重试一遍。
 */
public class FallbackDataSourceFactory implements DataSource.Factory {

    private final List<String> urls;
    private final DataSource.Factory delegate;
    private final String tag;
    /** 上次成功的地址下标（跨数据源共享） */
    private volatile int preferred = 0;

    public FallbackDataSourceFactory(List<String> urls, DataSource.Factory delegate, String tag) {
        this.urls = urls;
        this.delegate = delegate;
        this.tag = tag;
    }

    @Override
    public DataSource createDataSource() {
        return new DataSource() {

            private DataSource current;
            private TransferListener pendingListener;

            @Override
            public void addTransferListener(TransferListener transferListener) {
                // 记下来交给真正 open 的那个数据源。以前是空实现，
                // 结果 ExoPlayer 的带宽统计、加载耗时、分片重试日志全是空的
                if (transferListener != null) pendingListener = transferListener;
            }

            @Override
            public long open(DataSpec dataSpec) throws IOException {
                int n = urls.size();
                int start = Math.max(0, Math.min(preferred, n - 1));
                IOException last = null;
                for (int k = 0; k < n; k++) {
                    int i = (start + k) % n;
                    String u = urls.get(i);
                    if (u == null || u.isEmpty()) continue;
                    DataSource ds = null;
                    try {
                        DataSpec spec = dataSpec.buildUpon().setUri(Uri.parse(u)).build();
                        ds = delegate.createDataSource();
                        if (pendingListener != null) ds.addTransferListener(pendingListener);
                        long len = ds.open(spec);
                        current = ds;
                        if (i != preferred) {
                            com.dsfish.bilitv.AppLog.i("BiliTV", tag + " switch to url #" + i);
                            preferred = i;
                        }
                        return len;
                    } catch (IOException e) {
                        last = e;
                        com.dsfish.bilitv.AppLog.w("BiliTV", tag + " open fail #" + i + " pos="
                                + dataSpec.position + " : " + e);
                        // 失败的这个 delegate 可能已经建了 socket / 读缓冲，
                        // 不 close 的话每次重试都漏一个连接，长片会耗到连不上
                        if (ds != null) {
                            try {
                                ds.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }
                }
                if (last != null) throw last;
                throw new IOException("无可用播放地址");
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                return current.read(buffer, offset, length);
            }

            @Override
            public Uri getUri() {
                return current == null ? null : current.getUri();
            }

            @Override
            public void close() throws IOException {
                if (current != null) {
                    current.close();
                    current = null;
                }
            }
        };
    }
}

