package com.maoge.tv;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * nanoTV 宿主兼容层：在隐藏 WebView 里运行 nanoTV 插件（原生 async/await），
 * 通过 JavascriptInterface 同步桥接宿主 API，播放地址由 NanoHls 本地代理提供。
 */
public final class NanoHost {

    public static final String SCHEME = "nanotv://";
    private static final String TAG = "NanoHost";
    private static final String PREFS = "nano_host";
    private static final Pattern CHARSET =
            Pattern.compile("charset=([^;\\s]+)", Pattern.CASE_INSENSITIVE);

    private static volatile NanoHost instance;
    /** 插件 HTTP 请求共享线程池，避免每次调用都新建裸线程。 */
    private static final ExecutorService HTTP_POOL = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "nano-http");
        t.setDaemon(true);
        return t;
    });

    /** 插件内部日志（host.log）监听，用于把解析阶段实时展示到播放页，便于定位卡点。 */
    public interface PluginLogger {
        void onLog(String line);
    }

    private static volatile PluginLogger pluginLogger;

    public static void setPluginLogger(PluginLogger logger) {
        pluginLogger = logger;
    }

    /** Java 侧诊断日志走同一通道，便于在播放页一次截图定位 JS→Java→播放器的卡点。 */
    public static void diag(String s) {
        PluginLogger l = pluginLogger;
        if (l != null) {
            try {
                l.onLog(s);
            } catch (Exception ignored) {
            }
        }
    }

    public static final class Resolved {
        public final String sessionId;
        public final String url;

        Resolved(String sessionId, String url) {
            this.sessionId = sessionId == null ? "" : sessionId;
            this.url = url == null ? "" : url;
        }
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Pending> pendings = new ConcurrentHashMap<>();
    private final Map<String, Runnable> timers = new ConcurrentHashMap<>();
    private final AtomicInteger seq = new AtomicInteger();
    private final SecureRandom random = new SecureRandom();
    private final SharedPreferences storage;
    private final NanoHls hls;

    private volatile WebView webView;
    private volatile CountDownLatch readyLatch;
    private volatile String loadedUrl;
    private volatile List<LiveGroup> cachedGroups;
    private volatile ViewGroup hostContainer;

    private NanoHost(Context context) {
        app = context.getApplicationContext();
        storage = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        hls = NanoHls.get(app);
    }

    public static NanoHost get(Context context) {
        NanoHost h = instance;
        if (h == null) {
            synchronized (NanoHost.class) {
                if (instance == null) {
                    instance = new NanoHost(context);
                }
                h = instance;
            }
        }
        return h;
    }

    public static boolean isPlugin(String code) {
        return code != null && code.contains("nanoTV-declaration") && code.contains("nanoService");
    }

    public static boolean isNanoUrl(String raw) {
        return raw != null && raw.startsWith(SCHEME);
    }

    public static String channelIdOf(String raw) {
        if (raw == null) return "";
        return raw.startsWith(SCHEME) ? raw.substring(SCHEME.length()) : raw;
    }

    public static List<LiveGroup> load(Context context, String url, String code) throws Exception {
        return get(context).doLoad(url, code);
    }

    public static Resolved resolve(Context context, String channelId) throws Exception {
        return get(context).doResolve(channelId);
    }

    public static void mediaActivity(Context context, String sessionId, String kind) {
        if (sessionId == null || sessionId.isEmpty()) return;
        final NanoHost h = instance;
        if (h == null) return;
        Thread t = new Thread(() -> {
            try {
                h.doActivity(sessionId, kind);
            } catch (Exception e) {
                Log.w(TAG, "mediaActivity " + kind + ": " + e.getMessage());
            }
        }, "nano-activity");
        t.setDaemon(true);
        t.start();
    }

    public static void invalidate(Context context, String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) return;
        NanoHost h = instance;
        if (h != null) h.hls.close(sessionId);
    }

    public static JSONObject refreshSession(String sessionId) throws Exception {
        return refreshSession(sessionId, 40_000L);
    }

    /** 带等待上限的刷新：本地代理用它避免一次插件刷新把 m3u8 请求拖到播放器超时。 */
    public static JSONObject refreshSession(String sessionId, long timeoutMs) throws Exception {
        NanoHost h = instance;
        if (h == null) return null;
        return h.doRefresh(sessionId, timeoutMs);
    }

    public static void stop(Context context) {
        NanoHost h = instance;
        if (h == null) return;
        h.doStop();
        instance = null;
    }

    // ---------------- 引擎与插件 ----------------

    private synchronized List<LiveGroup> doLoad(String url, String code) throws Exception {
        ensureReady();
        if (url != null && url.equals(loadedUrl) && cachedGroups != null && !cachedGroups.isEmpty()) {
            return cachedGroups;
        }
        if (code == null || code.trim().isEmpty()) throw new Exception("nanoTV 插件内容为空");
        final String pluginCode = code;
        runOnMain(() -> {
            WebView w = webView;
            if (w == null) throw new IllegalStateException("nanoTV 引擎不可用");
            w.evaluateJavascript(
                    "try{window.nanoService&&window.nanoService.stop&&window.nanoService.stop()}catch(e){}",
                    null);
            w.evaluateJavascript("window.__nanoRefreshFns={};window.__nanoTimerFns={};", null);
            w.evaluateJavascript(pluginCode, null);
            w.evaluateJavascript(GLUE, null);
        });
        hls.closeAll();
        cancelAllTimers();
        try {
            invoke("start", "[]", 60000);
            String channels = invoke("channels", "[]", 60000);
            List<LiveGroup> groups = parseChannels(channels);
            if (groups.isEmpty()) throw new Exception("nanoTV 插件没有返回频道");
            loadedUrl = url;
            cachedGroups = groups;
            return groups;
        } catch (Exception e) {
            loadedUrl = null;
            cachedGroups = null;
            throw e;
        }
    }

    private Resolved doResolve(String channelId) throws Exception {
        ensureReady();
        if (cachedGroups == null) throw new Exception("nanoTV 插件尚未加载");
        PluginLogger l0 = pluginLogger;
        if (l0 != null) {
            try {
                l0.onLog("doResolve " + channelId);
            } catch (Exception ignored) {
            }
        }
        JSONObject req = new JSONObject();
        req.put("channelID", channelId);
        req.put("query", new JSONObject());
        String json = invoke("resolve", "[" + req + "]", 20000);
        diag("java:resolve-return len=" + (json == null ? 0 : json.length())
                + " head=" + head(json, 120));
        JSONObject obj;
        try {
            obj = new JSONObject(json);
        } catch (Exception e) {
            diag("java:resolve-parse-err");
            throw new Exception("插件返回内容无法解析");
        }
        String sessionId = obj.optString("sessionID", "");
        String url = obj.optString("url", "");
        if (url.isEmpty() && !sessionId.isEmpty()) url = hls.manifestUrl(sessionId);
        diag("java:resolved url=" + url + " session=" + sessionId);
        if (url.isEmpty()) {
            String err = obj.optString("error", "");
            throw new Exception(err.isEmpty() ? "插件没有返回播放地址" : err);
        }
        return new Resolved(sessionId, url);
    }

    private void doActivity(String sessionId, String kind) throws Exception {
        if (webView == null) return;
        String k = kind == null ? "closed" : kind;
        JSONObject event = new JSONObject();
        event.put("sessionID", sessionId);
        event.put("kind", k);
        try {
            invoke("mediaActivity", "[" + event + "]", 20000);
        } finally {
            // "closed" 表示会话彻底结束：通知插件后同时释放本地代理会话。
            // 以前只通知插件、不释放代理会话，每换一次台/重新解析就留下一个永久会话，
            // 播得越久会话越多、插件刷新负载越重，最后拖成卡顿黑屏。
            if ("closed".equals(k)) hls.close(sessionId);
        }
    }

    private JSONObject doRefresh(String sessionId) throws Exception {
        return doRefresh(sessionId, 40_000L);
    }

    private JSONObject doRefresh(String sessionId, long timeoutMs) throws Exception {
        ensureReady();
        String id = "r" + seq.incrementAndGet();
        Pending p = new Pending();
        pendings.put(id, p);
        final String js = "window.__nanoRefresh&&window.__nanoRefresh("
                + JSONObject.quote(sessionId) + "," + JSONObject.quote(id) + ")";
        try {
            runOnMain(() -> {
                WebView w = webView;
                if (w == null) throw new IllegalStateException("nanoTV 引擎不可用");
                w.evaluateJavascript(js, null);
            });
            if (!p.latch.await(Math.max(1000L, timeoutMs), TimeUnit.MILLISECONDS)) {
                throw new Exception("nanoTV 刷新超时");
            }
            if (!p.ok) throw new Exception(errorOf(p.payload));
            String payload = p.payload == null ? "null" : p.payload.trim();
            if (payload.isEmpty() || "null".equals(payload)) return null;
            return new JSONObject(payload);
        } finally {
            pendings.remove(id);
        }
    }

    private String invoke(String name, String argsJson, long timeoutMs) throws Exception {
        final String id = "c" + seq.incrementAndGet();
        Pending p = new Pending();
        pendings.put(id, p);
        final String js = "__nanoInvoke(" + JSONObject.quote(id) + ","
                + JSONObject.quote(name) + "," + JSONObject.quote(argsJson) + ")";
        try {
            runOnMain(() -> {
                WebView w = webView;
                if (w == null) throw new IllegalStateException("nanoTV 引擎不可用");
                // ValueCallback：JS 执行完必回调，用于确认 JS 是否真的被执行。
                w.evaluateJavascript(js, ret -> {
                    PluginLogger l = pluginLogger;
                    if (l != null) {
                        try {
                            l.onLog("cb " + name + " " + ret);
                        } catch (Exception ignored) {
                        }
                    }
                });
            });
            if (!p.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                throw new Exception("nanoTV " + name + " 超时");
            }
            if (!p.ok) throw new Exception(errorOf(p.payload));
            return p.payload == null ? "null" : p.payload;
        } finally {
            pendings.remove(id);
        }
    }

    private List<LiveGroup> parseChannels(String json) throws Exception {
        List<LiveGroup> groups = new ArrayList<>();
        if (json == null) return groups;
        String text = json.trim();
        if (text.isEmpty() || "null".equals(text)) return groups;
        JSONArray arr;
        if (text.startsWith("{")) {
            JSONObject root = new JSONObject(text);
            arr = root.optJSONArray("channels");
            if (arr == null) arr = root.optJSONArray("list");
            if (arr == null) throw new Exception("nanoTV 频道列表格式不正确");
        } else {
            arr = new JSONArray(text);
        }
        Map<String, LiveGroup> map = new LinkedHashMap<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject c = arr.optJSONObject(i);
            if (c == null) continue;
            String id = c.optString("id", "");
            if (id.isEmpty()) continue;
            String name = c.optString("name", id);
            String group = c.optString("group", "");
            if (group.isEmpty()) group = "nanoTV";
            LiveGroup g = map.get(group);
            if (g == null) {
                g = new LiveGroup(group);
                map.put(group, g);
                groups.add(g);
            }
            Channel ch = new Channel(name, group);
            String logo = c.optString("logo", "");
            if (!logo.isEmpty()) ch.logo = logo;
            ch.addUrl(SCHEME + id);
            g.channels.add(ch);
        }
        return groups;
    }

    // ---------------- WebView ----------------

    /**
     * 把隐藏 WebView 挂到真实视图层级（1px）。未 attach 的 WebView 在部分设备/ROM 上
     * 事件循环、Promise 或 @JavascriptInterface 回调可能不推进，导致 resolve 卡在
     * 「ok resolve」之后不回 Java。挂到视图层级后引擎行为更稳定。
     */
    public void attachTo(ViewGroup container) {
        hostContainer = container;
        main.post(() -> {
            WebView w = webView;
            if (w != null && container != null && w.getParent() == null) {
                try {
                    container.addView(w, new ViewGroup.LayoutParams(1, 1));
                } catch (Exception ignored) {
                }
            }
        });
    }

    public void detach() {
        hostContainer = null;
        main.post(() -> {
            WebView w = webView;
            if (w != null && w.getParent() instanceof ViewGroup) {
                try {
                    ((ViewGroup) w.getParent()).removeView(w);
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void ensureReady() throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("nanoTV 引擎不能在主线程初始化");
        }
        runOnMain(() -> {
            if (webView == null) createWebView();
            WebView w = webView;
            if (w != null) {
                // 确保 WebView 处于活动状态，避免后台被暂停导致 JS 不执行。
                try {
                    w.onResume();
                    w.resumeTimers();
                } catch (Exception ignored) {
                }
            }
        });
        CountDownLatch latch = readyLatch;
        if (latch != null && !latch.await(25, TimeUnit.SECONDS)) {
            throw new Exception("nanoTV 引擎初始化超时");
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void createWebView() {
        WebView w = new WebView(app);
        WebSettings st = w.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setMediaPlaybackRequiresUserGesture(false);
        st.setAllowFileAccess(false);
        st.setAllowContentAccess(false);
        st.setCacheMode(WebSettings.LOAD_NO_CACHE);
        st.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        w.addJavascriptInterface(new Bridge(), "__nb");
        final CountDownLatch latch = new CountDownLatch(1);
        readyLatch = latch;
        w.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                latch.countDown();
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                if (message != null) {
                    Log.d(TAG, message.message() + " @" + message.lineNumber());
                }
                return true;
            }
        });
        w.setBackgroundColor(0x00000000);
        webView = w;
        ViewGroup c = hostContainer;
        if (c != null) {
            try {
                c.addView(w, new ViewGroup.LayoutParams(1, 1));
            } catch (Exception ignored) {
            }
        }
        w.loadDataWithBaseURL("https://nanotv.local/",
                "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>nanoTV</title></head>"
                        + "<body></body></html>", "text/html", "utf-8", null);
    }

    private void runOnMain(Runnable r) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
            return;
        }
        final CountDownLatch done = new CountDownLatch(1);
        final Exception[] err = new Exception[1];
        main.post(() -> {
            try {
                r.run();
            } catch (Exception e) {
                err[0] = e;
            } finally {
                done.countDown();
            }
        });
        if (!done.await(20, TimeUnit.SECONDS)) throw new Exception("WebView 线程等待超时");
        if (err[0] != null) throw err[0];
    }

    private void doStop() {
        cancelAllTimers();
        Runnable task = () -> {
            WebView w = webView;
            webView = null;
            readyLatch = null;
            if (w != null) {
                try {
                    w.evaluateJavascript(
                            "try{window.nanoService&&window.nanoService.stop&&window.nanoService.stop()}catch(e){}",
                            null);
                } catch (Exception ignored) {
                }
                try {
                    w.destroy();
                } catch (Exception ignored) {
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else main.post(task);
        hls.closeAll();
        loadedUrl = null;
        cachedGroups = null;
        for (Pending p : pendings.values()) {
            p.ok = false;
            p.payload = "{\"error\":\"nanoTV 引擎已停止\"}";
            p.latch.countDown();
        }
        pendings.clear();
    }

    // ---------------- 定时器 ----------------

    private void scheduleTimer(String id, long ms) {
        final long interval = Math.max(50, ms);
        main.post(() -> {
            Runnable old = timers.remove(id);
            if (old != null) main.removeCallbacks(old);
            final Runnable[] tick = new Runnable[1];
            tick[0] = () -> {
                WebView w = webView;
                if (w != null) {
                    try {
                        w.evaluateJavascript(
                                "window.__nanoTimer&&window.__nanoTimer(" + JSONObject.quote(id) + ")",
                                null);
                    } catch (Exception ignored) {
                    }
                }
                main.postDelayed(tick[0], interval);
            };
            timers.put(id, tick[0]);
            main.postDelayed(tick[0], interval);
        });
    }

    private void cancelTimer(String id) {
        main.post(() -> {
            Runnable r = timers.remove(id);
            if (r != null) main.removeCallbacks(r);
        });
    }

    private void cancelAllTimers() {
        main.post(() -> {
            for (Runnable r : timers.values()) main.removeCallbacks(r);
            timers.clear();
        });
    }

    private void finish(String id, boolean ok, String payload) {
        // 关键诊断：确认 __nb.result 桥真的从 JS 回到了 Java（latch 是否能解锁全看这一步）。
        diag("java:result id=" + id + " ok=" + ok
                + " len=" + (payload == null ? 0 : payload.length()));
        Pending p = pendings.get(id);
        if (p == null) return;
        p.ok = ok;
        p.payload = payload == null ? "null" : payload;
        p.latch.countDown();
    }

    private static String head(String s, int n) {
        if (s == null) return "";
        String t = s.length() > n ? s.substring(0, n) + "…" : s;
        return t.replace('\n', ' ').replace('\r', ' ');
    }

    private static String errorOf(String payload) {
        if (payload == null) return "插件调用失败";
        try {
            JSONObject obj = new JSONObject(payload);
            String err = obj.optString("error", "");
            if (!err.isEmpty()) return err;
        } catch (Exception ignored) {
        }
        return payload;
    }

    private static final class Pending {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile boolean ok;
        volatile String payload = "null";
    }

    // ---------------- JS 桥 ----------------

    private final class Bridge {

        @JavascriptInterface
        public double now() {
            return System.currentTimeMillis();
        }

        @JavascriptInterface
        public void log(String s) {
            if (s == null) return;
            Log.i(TAG, s.length() > 1000 ? s.substring(0, 1000) : s);
            PluginLogger l = pluginLogger;
            if (l != null) {
                try {
                    l.onLog(s);
                } catch (Exception ignored) {
                }
            }
        }

        @JavascriptInterface
        public String randomHex(int count) {
            int n = Math.max(0, Math.min(count, 4096));
            byte[] bytes = new byte[n];
            random.nextBytes(bytes);
            return hex(bytes);
        }

        @JavascriptInterface
        public void httpAsync(final String id, final String json) {
            // 立即返回（不冻结主线程），OkHttp 在后台线程执行，结果经 evaluateJavascript 异步回送 JS Promise。
            HTTP_POOL.execute(() -> {
                String result;
                try {
                    result = http(json);
                } catch (Throwable t) {
                    // 连 Error 也捕获，确保回调一定执行，避免 JS Promise 永久挂起。
                    String m = t.getMessage() == null ? t.toString() : t.getMessage();
                    result = "{\"error\":\"" + m.replace("\\", "/").replace("\"", "'") + "\"}";
                }
                // Base64 编码回传，避免结果中的特殊字符（引号/反斜杠/U+2028 等）破坏 evaluateJavascript 的 JS 语法。
                final String b64 = Base64.encodeToString(result.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                main.post(() -> {
                    WebView w = webView;
                    if (w != null) {
                        w.evaluateJavascript("window.__nanoHttpDone(" + JSONObject.quote(id)
                                + "," + JSONObject.quote(b64) + ")", null);
                    }
                });
            });
        }

        @JavascriptInterface
        public String http(String json) {
            JSONObject out = new JSONObject();
            try {
                JSONObject req = new JSONObject(json == null ? "{}" : json);
                String url = req.optString("url", "");
                if (url.isEmpty()) throw new Exception("url 为空");
                String method = req.optString("method", "GET").toUpperCase(Locale.ROOT);
                JSONObject headers = req.optJSONObject("headers");
                String body = null;
                if (req.has("body") && !req.isNull("body")) {
                    body = req.optString("body", "");
                }
                int timeout = req.optInt("timeoutSeconds", 0);
                String encoding = req.optString("responseEncoding", "");

                OkHttpClient client = Net.api();
                if (timeout > 0) {
                    client = client.newBuilder()
                            .connectTimeout(Math.min(timeout, 10), TimeUnit.SECONDS)
                            .readTimeout(timeout, TimeUnit.SECONDS)
                            .callTimeout(timeout + 2L, TimeUnit.SECONDS)
                            .build();
                }
                Request.Builder b = new Request.Builder()
                        .url(url)
                        .header("User-Agent", Net.UA)
                        .header("Accept", "*/*")
                        .header("Accept-Encoding", "identity");
                String contentType = "";
                if (headers != null) {
                    java.util.Iterator<String> it = headers.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        String v = headers.optString(k, "");
                        if (k == null || k.isEmpty()) continue;
                        if ("content-type".equalsIgnoreCase(k)) contentType = v;
                        b.header(k, v);
                    }
                }
                if (body != null && !"GET".equals(method) && !"HEAD".equals(method)) {
                    RequestBody rb = RequestBody.create(body, MediaType.parse(
                            contentType.isEmpty() ? "application/json; charset=utf-8" : contentType));
                    b.method(method, rb);
                } else {
                    b.method(method, null);
                }
                try (Response resp = client.newCall(b.build()).execute()) {
                    ResponseBody rb = resp.body();
                    byte[] data = rb == null ? new byte[0] : rb.bytes();
                    out.put("status", resp.code());
                    out.put("url", resp.request().url().toString());
                    JSONObject hs = new JSONObject();
                    for (String name : resp.headers().names()) {
                        String v = resp.headers().get(name);
                        if (v != null) hs.put(name, v);
                    }
                    out.put("headers", hs);
                    if ("base64".equalsIgnoreCase(encoding)) {
                        out.put("body", Base64.encodeToString(data, Base64.NO_WRAP));
                    } else {
                        out.put("body", decodeText(data, resp.header("Content-Type")));
                    }
                }
            } catch (Exception e) {
                try {
                    out.put("error", e.getMessage() == null ? String.valueOf(e) : e.getMessage());
                } catch (Exception ignored) {
                }
            }
            return out.toString();
        }

        @JavascriptInterface
        public String digest(String alg, String text) throws Exception {
            String name = alg == null ? "md5" : alg.toLowerCase(Locale.ROOT);
            if (name.contains("sha256") || name.contains("sha-256")) name = "SHA-256";
            else if (name.contains("sha1") || name.contains("sha-1")) name = "SHA-1";
            else name = "MD5";
            MessageDigest md = MessageDigest.getInstance(name);
            return hex(md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
        }

        @JavascriptInterface
        public String seal(String json) throws Exception {
            JSONObject req = new JSONObject(json);
            byte[] key = Base64.decode(req.optString("key"), Base64.DEFAULT);
            byte[] data = Base64.decode(req.optString("data"), Base64.DEFAULT);
            if (key.length != 32) throw new Exception("AES-256 密钥长度必须为 32 字节");
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            byte[] enc = cipher.doFinal(data);
            byte[] out = new byte[nonce.length + enc.length];
            System.arraycopy(nonce, 0, out, 0, nonce.length);
            System.arraycopy(enc, 0, out, nonce.length, enc.length);
            return Base64.encodeToString(out, Base64.NO_WRAP);
        }

        @JavascriptInterface
        public String open(String json) throws Exception {
            JSONObject req = new JSONObject(json);
            byte[] key = Base64.decode(req.optString("key"), Base64.DEFAULT);
            byte[] data = Base64.decode(req.optString("data"), Base64.DEFAULT);
            if (key.length != 32) throw new Exception("AES-256 密钥长度必须为 32 字节");
            if (data.length < 13) throw new Exception("密文长度不正确");
            byte[] nonce = new byte[12];
            System.arraycopy(data, 0, nonce, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            byte[] plain = cipher.doFinal(data, 12, data.length - 12);
            return Base64.encodeToString(plain, Base64.NO_WRAP);
        }

        @JavascriptInterface
        public String rsaEncrypt(String json) throws Exception {
            JSONObject req = new JSONObject(json);
            byte[] spki = Base64.decode(req.optString("publicKey"), Base64.DEFAULT);
            byte[] data = Base64.decode(req.optString("data"), Base64.DEFAULT);
            PublicKey publicKey = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(spki));
            int modulus = ((RSAPublicKey) publicKey).getModulus().bitLength() / 8;
            int max = modulus - 2 * 32 - 2;
            if (max <= 0) throw new Exception("RSA 公钥长度不足");
            Cipher cipher;
            try {
                cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
                cipher.init(Cipher.ENCRYPT_MODE, publicKey,
                        new OAEPParameterSpec("SHA-256", "MGF1",
                                MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
            } catch (Exception e) {
                cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
                cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int offset = 0; offset < data.length; offset += max) {
                int len = Math.min(max, data.length - offset);
                out.write(cipher.doFinal(data, offset, len));
            }
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        }

        @JavascriptInterface
        public String bytesConvert(String data, String from, String to) throws Exception {
            String src = from == null ? "utf8" : from.toLowerCase(Locale.ROOT);
            String dst = to == null ? "utf8" : to.toLowerCase(Locale.ROOT);
            byte[] bytes;
            if ("base64".equals(src)) bytes = Base64.decode(data == null ? "" : data, Base64.DEFAULT);
            else if ("hex".equals(src)) bytes = fromHex(data == null ? "" : data);
            else bytes = (data == null ? "" : data).getBytes(StandardCharsets.UTF_8);
            if ("base64".equals(dst)) return Base64.encodeToString(bytes, Base64.NO_WRAP);
            if ("hex".equals(dst)) return hex(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }

        @JavascriptInterface
        public String storageGet(String key) {
            String v = storage.getString("k." + key, null);
            return v == null ? "" : v;
        }

        @JavascriptInterface
        public void storageSet(String key, String value) {
            storage.edit().putString("k." + key, value == null ? "null" : value).apply();
        }

        @JavascriptInterface
        public String openHls(String optionsJson) throws Exception {
            JSONObject options = new JSONObject(optionsJson == null ? "{}" : optionsJson);
            String sessionId = hls.openSession(options);
            JSONObject out = new JSONObject();
            out.put("sessionID", sessionId);
            out.put("url", hls.manifestUrl(sessionId));
            return out.toString();
        }

        @JavascriptInterface
        public boolean isOpen(String sessionId) {
            return hls.isOpen(sessionId);
        }

        @JavascriptInterface
        public void sleep(double ms) {
            try {
                Thread.sleep(Math.max(0, Math.min((long) ms, 15000)));
            } catch (InterruptedException ignored) {
            }
        }

        @JavascriptInterface
        public void startTimer(String id, double ms) {
            scheduleTimer(id, (long) ms);
        }

        @JavascriptInterface
        public void cancelTimer(String id) {
            NanoHost.this.cancelTimer(id);
        }

        @JavascriptInterface
        public void result(String id, boolean ok, String payload) {
            finish(id, ok, payload);
        }

        @JavascriptInterface
        public void refreshResult(String id, boolean ok, String payload) {
            finish(id, ok, payload);
        }
    }

    // ---------------- 编码工具 ----------------

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static String hex(byte[] data) {
        if (data == null) return "";
        char[] out = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            int v = data[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    private static byte[] fromHex(String hex) {
        if (hex == null) return new byte[0];
        String s = hex.trim();
        if ((s.length() & 1) == 1) s = "0" + s;
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static String decodeText(byte[] data, String contentType) {
        String charset = "UTF-8";
        if (contentType != null) {
            Matcher m = CHARSET.matcher(contentType);
            if (m.find()) {
                charset = m.group(1).trim().replace("\"", "").replace("'", "");
            }
        }
        try {
            return new String(data, java.nio.charset.Charset.forName(charset));
        } catch (Exception e) {
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    // ---------------- JS 胶水 ----------------

    private static final String GLUE = """
(function () {
    var rfns = window.__nanoRefreshFns = window.__nanoRefreshFns || {};
    var tfns = window.__nanoTimerFns = window.__nanoTimerFns || {};
    function call(name, args) {
        var svc = window.nanoService;
        if (!svc) {
            try { if (typeof nanoService !== 'undefined') svc = nanoService; } catch (e) {}
        }
        if (!svc || typeof svc[name] !== 'function') throw new Error('nanoService.' + name + ' 不可用');
        switch (name) {
            case 'start': return svc.start(window.__host);
            case 'channels': return svc.channels();
            case 'resolve': return svc.resolve(args[0] || {}, window.__host);
            case 'mediaActivity': return svc.mediaActivity(args[0] || {});
            default: return svc[name].apply(svc, args);
        }
    }
    window.__nanoInvoke = function (id, name, argsJson) {
        var args;
        try { args = JSON.parse(argsJson || '[]'); } catch (e) { args = []; }
        try { __nb.log('invoke ' + name); } catch (e) {}
        try {
            Promise.resolve(call(name, args)).then(function (v) {
                try { __nb.log('ok ' + name); } catch (e) {}
                var s;
                try { s = JSON.stringify(v === undefined ? null : v); }
                catch (e) { s = JSON.stringify({ error: '返回值无法序列化: ' + e }); }
                __nb.result(id, true, s || 'null');
            }, function (e) {
                try { __nb.log('err ' + name + ': ' + String((e && e.message) || e)); } catch (x) {}
                __nb.result(id, false, JSON.stringify({ error: String((e && e.message) || e) }));
            });
        } catch (e) {
            __nb.result(id, false, JSON.stringify({ error: String((e && e.message) || e) }));
        }
    };
    window.__nanoRefresh = function (sid, id) {
        var fn = rfns[sid];
        if (!fn) { __nb.refreshResult(id, false, JSON.stringify({ error: '没有可用的 refresh 回调' })); return; }
        Promise.resolve().then(fn).then(function (v) {
            var s;
            try { s = JSON.stringify(v === undefined ? null : v); } catch (e) { s = null; }
            __nb.refreshResult(id, true, s || 'null');
        }, function (e) {
            __nb.refreshResult(id, false, JSON.stringify({ error: String((e && e.message) || e) }));
        });
    };
    window.__nanoTimer = function (id) {
        var fn = tfns[id];
        if (!fn) return;
        try {
            Promise.resolve(fn()).catch(function (e) {
                try { __nb.log('定时任务异常: ' + e); } catch (x) {}
            });
        } catch (e) {}
    };
    var __httpSeq = 0;
    var __httpCbs = {};
    // 异步网络桥：返回 Promise，底层走 __nb.httpAsync（后台线程 OkHttp），主线程不再同步冻结。
    function httpRequest(o) {
        o = o || {};
        return new Promise(function (resolve, reject) {
            var id = 'h' + (++__httpSeq);
            __httpCbs[id] = { resolve: resolve, reject: reject };
            try { __nb.log('req ' + id + ' ' + String(o.url || '').substring(0, 45)); } catch (e) {}
            try {
                __nb.httpAsync(id, JSON.stringify(o));
            } catch (e) {
                delete __httpCbs[id];
                reject(e);
            }
        });
    }
    window.__nanoHttpDone = function (id, b64) {
        var cb = __httpCbs[id];
        delete __httpCbs[id];
        if (!cb) return;
        try { __nb.log('done ' + id); } catch (e) {}
        try {
            // Base64 解码（atob 转字节再按 UTF-8 解码），避免特殊字符破坏 JS。
            var bin = atob(b64 || '');
            var bytes = new Uint8Array(bin.length);
            for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
            var resultJson = new TextDecoder('utf-8').decode(bytes);
            var r = JSON.parse(resultJson || '{}');
            if (r && r.error) cb.reject(new Error(r.error));
            else cb.resolve(r);
        } catch (e) {
            cb.reject(e);
        }
    };
    function storageGet(k) {
        var v = __nb.storageGet(String(k));
        if (!v) return null;
        try { return JSON.parse(v); } catch (e) { return null; }
    }
    function storageSet(k, v) {
        var s;
        try { s = JSON.stringify(v === undefined ? null : v); } catch (e) { s = 'null'; }
        __nb.storageSet(String(k), s);
    }
    window.__host = {
        now: function () { return __nb.now(); },
        log: function (s) { try { __nb.log(String(s)); } catch (e) {} },
        randomHex: function (n) { return __nb.randomHex(n | 0); },
        http: { request: httpRequest },
        crypto: {
            digest: function (a, t) { return __nb.digest(String(a), String(t)); },
            seal: function (o) { return __nb.seal(JSON.stringify(o || {})); },
            open: function (o) { return __nb.open(JSON.stringify(o || {})); },
            rsaEncrypt: function (o) { return __nb.rsaEncrypt(JSON.stringify(o || {})); }
        },
        bytes: {
            convert: function (d, f, t) { return __nb.bytesConvert(String(d), String(f), String(t)); }
        },
        storage: { get: storageGet, set: storageSet },
        scheduler: {
            // 用 JS 原生 setTimeout 实现异步 sleep，避免 __nb.sleep 在主线程同步冻结 UI。
            sleep: function (ms) {
                return new Promise(function (res) { setTimeout(res, Math.max(0, ms | 0)); });
            },
            every: function (id, ms, fn) {
                tfns[String(id)] = fn;
                __nb.startTimer(String(id), Math.max(50, ms | 0));
                return id;
            },
            cancel: function (id) { delete tfns[String(id)]; __nb.cancelTimer(String(id)); }
        },
        media: {
            openHLS: function (o) {
                var res = JSON.parse(__nb.openHls(JSON.stringify(o || {})));
                if (res && res.error) throw new Error(res.error);
                if (o && typeof o.refresh === 'function' && res && res.sessionID) {
                    rfns[res.sessionID] = o.refresh;
                }
                return res;
            },
            isOpen: function (sid) { return !!__nb.isOpen(String(sid)); }
        }
    };
})();
""";
}
