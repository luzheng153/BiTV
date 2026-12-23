package com.dsfish.bilitv.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;

/**
 * 默认网络变化监听（minSdk 23 没有 registerDefaultNetworkCallback，使用 API 21 的 NetworkRequest）。
 * 只在「网络可用 / 切换到另一张网」时回调一次，避免 onLost → onAvailable 触发两次重载。
 */
public final class NetworkMonitor {

    public interface Listener {
        void onNetworkChanged();
    }

    private final ConnectivityManager cm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ConnectivityManager.NetworkCallback callback;
    private Network lastNetwork;
    private Listener listener;

    public NetworkMonitor(Context context) {
        cm = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null) {
            try {
                lastNetwork = cm.getActiveNetwork();
            } catch (Exception ignored) {
            }
        }
    }

    public void start(final Listener l) {
        if (cm == null || callback != null) return;
        listener = l;
        callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(final Network network) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (listener == null) return;
                        Network old = lastNetwork;
                        if (old != null && old.equals(network)) return;
                        lastNetwork = network;
                        listener.onNetworkChanged();
                    }
                });
            }

            @Override
            public void onLost(final Network network) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (lastNetwork != null && lastNetwork.equals(network)) {
                            lastNetwork = null;
                        }
                    }
                });
            }
        };
        try {
            NetworkRequest req = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.registerNetworkCallback(req, callback);
        } catch (Exception e) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "network monitor unavailable: " + e);
            callback = null;
            listener = null;
        }
    }

    public void stop() {
        listener = null;
        if (cm != null && callback != null) {
            try {
                cm.unregisterNetworkCallback(callback);
            } catch (Exception ignored) {
            }
        }
        callback = null;
    }
}
