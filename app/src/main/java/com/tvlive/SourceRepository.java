package com.tvlive;

import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 直播源仓库：从内置地址拉取并解析频道列表。
 * 支持多镜像自动切换，后台线程执行，结果回调到主线程。
 */
public class SourceRepository {

    /** 内置直播源地址（可通过 setSourceUrl 覆盖）。 */
    public static final String DEFAULT_URL =
            "https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt";

    /** 主地址失败时依次尝试的镜像。 */
    private static final String[] MIRRORS = {
            "https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt",
            "https://ghproxy.net/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt",
            "https://cdn.jsdelivr.net/gh/lml1971/tv@main/tv.txt"
    };

    public interface Callback {
        void onResult(List<Channel> channels, String error);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean loading = new AtomicBoolean(false);
    private volatile String sourceUrl = DEFAULT_URL;

    public void setSourceUrl(String url) {
        if (url != null && url.startsWith("http")) {
            sourceUrl = url.trim();
        }
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public boolean isLoading() {
        return loading.get();
    }

    public void loadAsync(final Callback callback) {
        if (!loading.compareAndSet(false, true)) {
            return;
        }
        Executors.newSingleThreadExecutor().execute(() -> {
            List<String> candidates = new ArrayList<>();
            candidates.add(sourceUrl);
            for (String m : MIRRORS) {
                if (!m.equals(sourceUrl)) {
                    candidates.add(m);
                }
            }
            String lastError = null;
            for (String url : candidates) {
                try {
                    String body = fetch(url);
                    List<Channel> list = PlaylistParser.parse(body);
                    if (!list.isEmpty()) {
                        loading.set(false);
                        postResult(callback, list, null);
                        return;
                    }
                    lastError = "源内容为空";
                } catch (Exception e) {
                    lastError = e.getMessage() == null ? "网络错误" : e.getMessage();
                }
            }
            loading.set(false);
            postResult(callback, new ArrayList<>(), lastError);
        });
    }

    private void postResult(Callback cb, List<Channel> list, String err) {
        main.post(() -> cb.onResult(list, err));
    }

    private static String fetch(String urlStr) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            conn.connect();
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new Exception("HTTP " + code);
            }
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = br.read(buf)) > 0) {
                sb.append(buf, 0, n);
            }
            br.close();
            return sb.toString();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
