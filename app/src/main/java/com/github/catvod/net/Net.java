package com.github.catvod.net;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * TVBox catvod Net 兼容实现：把第三方 jar 爬虫的网络调用转到本应用的 OkHttp。
 * 只保留 jar 实际引用的方法；WebSocket / 流式接口给出空实现，避免拖垮主流程。
 */
public class Net {

    private static final String TAG = "catvod.Net";
    private static final String UA = "Mozilla/5.0 (Linux; Android 9; SmartTV) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";
    private static final MediaType JSON = MediaType.parse("application/json;charset=utf-8");
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    private final Map<String, String> cookies = new HashMap<>();

    public String get(String url) {
        return get(url, 0);
    }

    public String get(String url, int flag) {
        return exec(url, "GET", null, null, null);
    }

    public String post(String url, String body) {
        return exec(url, "POST", body, JSON, null);
    }

    public String req(String url, String method) {
        String m = method == null || method.trim().isEmpty() ? "GET" : method.trim().toUpperCase();
        return exec(url, m, null, null, null);
    }

    public String json(String url, String json) {
        return exec(url, "POST", json, JSON, null);
    }

    /** 无本地缓存实现，保持与 TVBox 一致的空返回语义。 */
    public String peek(String url) {
        return "";
    }

    public Result[] batch(String json) {
        List<Result> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                Result r = new Result();
                if (o == null) {
                    r.error = "bad request item";
                    out.add(r);
                    continue;
                }
                String url = o.optString("url", "");
                String method = o.optString("method", "GET").toUpperCase();
                String body = o.optString("body", "");
                Map<String, String> headers = new HashMap<>();
                JSONObject h = o.optJSONObject("headers");
                if (h != null) {
                    Iterator<String> it = h.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        headers.put(k, h.optString(k));
                    }
                }
                try (Response resp = request(url, method, body.isEmpty() ? null : body, JSON, headers).execute()) {
                    r.code = resp.code();
                    ResponseBody rb = resp.body();
                    r.content = rb == null ? "" : rb.string();
                } catch (Exception e) {
                    r.error = e.getMessage();
                }
                out.add(r);
            }
        } catch (Exception e) {
            Log.w(TAG, "batch failed: " + e.getMessage());
        }
        return out.toArray(new Result[0]);
    }

    public String cached(String key, String url, Callable callable) {
        try {
            if (callable != null) {
                Object v = callable.call();
                if (v != null) return String.valueOf(v);
            }
        } catch (Throwable ignored) {
        }
        return get(url);
    }

    public void refresh(String key, String url, Callable callable) {
        try {
            if (callable != null) callable.call();
        } catch (Throwable ignored) {
        }
    }

    public void clearCache() {
    }

    public void clearCache(String key) {
    }

    public Net session() {
        return this;
    }

    public void close() {
    }

    public boolean setCookie(String url, String cookie) {
        if (url == null) return false;
        cookies.put(host(url), cookie == null ? "" : cookie);
        return true;
    }

    public String getCookie(String url) {
        if (url == null) return "";
        String v = cookies.get(host(url));
        return v == null ? "" : v;
    }

    public void sleep(long ms) {
        try {
            Thread.sleep(Math.max(0, ms));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void download(String url, String path, File file) {
        try (Response resp = request(url, "GET", null, null, null).execute();
             InputStream in = resp.body() == null ? null : resp.body().byteStream()) {
            if (in == null || file == null) return;
            File parent = file.getParentFile();
            if (parent != null) parent.mkdirs();
            try (OutputStream out = new FileOutputStream(file)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
        } catch (Exception e) {
            Log.w(TAG, "download failed: " + e.getMessage());
        }
    }

    /** WebSocket 未实现，返回 null，由调用方自行处理。 */
    public NetSocket connect(String url, String headers, NetSocket.Listener listener) {
        return null;
    }

    public String ws(String url, String msg) {
        return "";
    }

    public CompletableFuture<StreamResult> requestStreamAsync(String url, NetOptions options) {
        CompletableFuture<StreamResult> future = new CompletableFuture<>();
        new Thread(() -> {
            try (Response resp = request(url, "GET", null, null,
                    options == null ? null : options.headers).execute()) {
                StreamResult r = new StreamResult();
                r.code = resp.code();
                r.contentType = resp.header("Content-Type");
                Map<String, String> hs = new HashMap<>();
                for (String n : resp.headers().names()) hs.put(n, resp.header(n));
                r.headers = hs;
                future.complete(r);
            } catch (Exception e) {
                future.completeExceptionally(e);
            }
        }, "catvod-net-stream").start();
        return future;
    }

    // ---------------- 内部实现 ----------------

    private String exec(String url, String method, String body, MediaType type, Map<String, String> headers) {
        try (Response resp = request(url, method, body, type, headers).execute()) {
            ResponseBody rb = resp.body();
            return rb == null ? "" : rb.string();
        } catch (Exception e) {
            Log.w(TAG, method + " " + url + " failed: " + e.getMessage());
            return "";
        }
    }

    private Call request(String url, String method, String body, MediaType type,
                         Map<String, String> headers) {
        Request.Builder b = new Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Accept", "*/*");
        String cookie = getCookie(url);
        if (!cookie.isEmpty()) b.header("Cookie", cookie);
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) b.header(e.getKey(), e.getValue());
            }
        }
        if ("GET".equals(method) || "HEAD".equals(method)) {
            b.method(method, null);
        } else {
            b.method(method, RequestBody.create(body == null ? "" : body, type == null ? JSON : type));
        }
        return CLIENT.newCall(b.build());
    }

    private static String host(String url) {
        try {
            URI u = new URI(url);
            String h = u.getHost();
            return h == null ? url : h;
        } catch (Exception e) {
            return url;
        }
    }

    /** jar 里只读取 code/error 字段。 */
    public static class Result {
        public Object code;
        public String error;
        public String content = "";
    }

    /** 不定义抽象方法，保证 jar 内的实现类不会被 AbstractMethodError 打断。 */
    public interface Mapper {
    }

    public static class StreamResult {
        public int code;
        public String contentType;
        public Map<String, String> headers = new HashMap<>();

        public void close() {
        }
    }
}
