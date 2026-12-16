package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;

import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.NativeJSON;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 直播脚本：JS / PY 脚本返回直播源。返回值可以是 TXT / M3U 文本，
 * 也可以是频道 JSON（lives / channels / list 数组）。
 */
public final class LiveScript {

    private static final String TAG = "LiveScript";
    private static final String PRELUDE = "function req(u,o){return __net.req(u,o?JSON.stringify(o):'');}"
            + "function get(u,o){return req(u,o);}"
            + "function post(u,o){o=o||{};o.method='POST';return req(u,o);}"
            + "function md5(s){return __net.md5(s);}"
            + "function base64(s){return __net.base64(s);}"
            + "function base64Encode(s){return __net.base64(s);}"
            + "function base64Decode(s){return __net.base64Decode(s);}"
            + "function joinUrl(a,b){return __net.joinUrl(a,b);}"
            + "function log(s){__net.log(String(s));}"
            + "var console={log:log,warn:log,error:log};";
    /** 单次脚本最多执行 2000 万条指令，超时/死循环立即中止，防止线程被永久占用。 */
    private static final int MAX_INSTRUCTIONS = 20_000_000;
    /**
     * 脚本并发固定 2 个线程、最多排队 2 个：以前是固定 2 线程 + 无界队列，
     * 脚本里的网络请求卡住时（cancel 打断不了 socket 读）刷新任务会越排越多，
     * 后台刷新拿到的地址早已过期，表现就是播一会后卡顿黑屏。
     * 队列满时由调用线程自己执行（背压），结果不会再“排队排到失效”。
     */
    private static final ExecutorService EXEC = new ThreadPoolExecutor(
            2, 2, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2),
            r -> {
                Thread t = new Thread(r, "live-script");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.CallerRunsPolicy());

    static {
        // 全局指令计数观察器：脚本死循环不会再无限跑，Future 取消也能真正让它停下来。
        // 若此前已经有 Rhino 上下文（先用过点播脚本），全局工厂无法替换，这里退化为仅固定线程池。
        try {
            org.mozilla.javascript.ContextFactory.initGlobal(
                    new org.mozilla.javascript.ContextFactory() {
                        @Override
                        protected org.mozilla.javascript.Context makeContext() {
                            org.mozilla.javascript.Context cx = super.makeContext();
                            cx.setInstructionObserverThreshold(MAX_INSTRUCTIONS);
                            return cx;
                        }

                        @Override
                        protected void observeInstructionCount(org.mozilla.javascript.Context cx,
                                                              int instructionCount) {
                            throw new RuntimeException("script timeout");
                        }
                    });
        } catch (Throwable ignored) {
            // 忽略：不影响脚本执行，只是没有指令数上限
        }
    }

    private LiveScript() {
    }

    public static String fetch(Context c, String scriptUrl) throws Exception {
        final String url = scriptUrl == null ? "" : scriptUrl.trim();
        if (url.isEmpty()) return "";
        String low = url.toLowerCase();
        if (low.contains(".py")) return runPython(c, url);
        return runJs(c, url);
    }

    /** 配置 lives 的脚本接口：init(ext) + liveContent(url)。 */
    public static String fetchApi(Context c, String api, String ext, String url) throws Exception {
        final String u = api == null ? "" : api.trim();
        if (u.isEmpty()) return "";
        String low = u.toLowerCase();
        if (low.contains(".py")) return runPythonApi(c, u, ext, url);
        return runJsApi(c, u, ext, url);
    }

    private static String loadCode(Context c, String url) throws Exception {
        String cached = LiveCache.code(c, url);
        if (cached != null) return cached;
        try {
            String code = com.maoge.tv.Net.getSmart(url);
            if (code != null && !code.trim().isEmpty()) LiveCache.saveCode(c, url, code);
            return code;
        } catch (Exception e) {
            // 脚本地址暂时不可达时，用旧源码执行，频道仍由脚本实时请求
            String stale = LiveCache.anyCode(c, url);
            if (stale != null) return stale;
            throw e;
        }
    }

    // ---------------- JS ----------------

    private static String runJs(Context ctx, String url) throws Exception {
        final String code = loadCode(ctx, url);
        Future<String> f = EXEC.submit(() -> {
            org.mozilla.javascript.Context cx = org.mozilla.javascript.Context.enter();
            try {
                cx.setOptimizationLevel(-1);
                cx.setLanguageVersion(org.mozilla.javascript.Context.VERSION_ES6);
                Scriptable scope = cx.initStandardObjects();
                ScriptableObject.putProperty(scope, "__net",
                        org.mozilla.javascript.Context.javaToJS(new Net(), scope));
                cx.evaluateString(scope, PRELUDE, "prelude", 1, null);
                cx.evaluateString(scope, code, "live-script", 1, null);
                Object out = callAny(cx, scope, new String[]{
                        "live", "getLive", "liveContent", "getLives", "getChannels", "channels"});
                if (!hasResult(out)) out = propertyAny(scope);
                return toText(cx, scope, out);
            } finally {
                org.mozilla.javascript.Context.exit();
            }
        });
        try {
            String raw = f.get(30, TimeUnit.SECONDS);
            return normalize(raw);
        } catch (Exception e) {
            f.cancel(true);
            throw new Exception("直播脚本执行失败：" + rootMessage(e));
        }
    }

    private static String runJsApi(Context ctx, String url, String ext, String arg) throws Exception {
        final String code = loadCode(ctx, url);
        Future<String> f = EXEC.submit(() -> {
            org.mozilla.javascript.Context cx = org.mozilla.javascript.Context.enter();
            try {
                cx.setOptimizationLevel(-1);
                cx.setLanguageVersion(org.mozilla.javascript.Context.VERSION_ES6);
                Scriptable scope = cx.initStandardObjects();
                ScriptableObject.putProperty(scope, "__net",
                        org.mozilla.javascript.Context.javaToJS(new Net(), scope));
                cx.evaluateString(scope, PRELUDE, "prelude", 1, null);
                cx.evaluateString(scope, code, "live-api", 1, null);

                Object initFn = scope.get("init", scope);
                if (initFn instanceof Function) {
                    try {
                        ((Function) initFn).call(cx, scope, scope, new Object[]{extArg(cx, scope, ext)});
                    } catch (Exception e) {
                        Log.w(TAG, "init failed: " + e);
                    }
                }
                Object out = callWithArg(cx, scope, new String[]{
                        "liveContent", "getLive", "live", "getLives", "getChannels", "channels"}, arg);
                return toText(cx, scope, out);
            } finally {
                org.mozilla.javascript.Context.exit();
            }
        });
        try {
            String raw = f.get(40, TimeUnit.SECONDS);
            return normalize(raw);
        } catch (Exception e) {
            f.cancel(true);
            throw new Exception("直播脚本执行失败：" + rootMessage(e));
        }
    }

    private static Object extArg(org.mozilla.javascript.Context cx, Scriptable scope, String ext) {
        if (ext == null || ext.trim().isEmpty()) return "";
        try {
            return NativeJSON.parse(cx, scope, ext, null);
        } catch (Exception e) {
            return ext;
        }
    }

    private static Object callWithArg(org.mozilla.javascript.Context cx, Scriptable scope,
                                      String[] names, String arg) {
        Object spiderObj = scope.get("spider", scope);
        for (String name : names) {
            Object fn = scope.get(name, scope);
            if (fn instanceof Function) {
                Object r = tryCall(cx, scope, scope, (Function) fn, arg);
                if (hasResult(r)) return r;
            }
            for (String ownerName : new String[]{"spider", "rule"}) {
                Object owner = ownerName.equals("spider") ? spiderObj : scope.get(ownerName, scope);
                if (owner instanceof Scriptable) {
                    Scriptable sp = (Scriptable) owner;
                    Object m = sp.get(name, sp);
                    if (m instanceof Function) {
                        Object r = tryCall(cx, sp, scope, (Function) m, arg);
                        if (hasResult(r)) return r;
                    }
                }
            }
        }
        return null;
    }

    private static Object tryCall(org.mozilla.javascript.Context cx, Scriptable thisObj, Scriptable scope,
                                  Function fn, String arg) {
        try {
            Object r = fn.call(cx, scope, thisObj, new Object[]{arg == null ? "" : arg});
            if (hasResult(r)) return r;
        } catch (Exception e) {
            Log.w(TAG, "call with arg failed: " + e);
        }
        try {
            Object r = fn.call(cx, scope, thisObj, new Object[0]);
            if (hasResult(r)) return r;
        } catch (Exception e) {
            Log.w(TAG, "call failed: " + e);
        }
        return null;
    }

    private static Object callAny(org.mozilla.javascript.Context cx, Scriptable scope, String[] names) {
        for (String name : names) {
            Object fn = scope.get(name, scope);
            if (fn instanceof Function) {
                try {
                    Object r = ((Function) fn).call(cx, scope, scope, new Object[0]);
                    if (hasResult(r)) return r;
                } catch (Exception e) {
                    Log.w(TAG, "call " + name + " failed: " + e);
                }
            }
            for (String ownerName : new String[]{"spider", "rule"}) {
                Object owner = scope.get(ownerName, scope);
                if (!(owner instanceof Scriptable)) continue;
                Scriptable sp = (Scriptable) owner;
                Object method = sp.get(name, sp);
                if (!(method instanceof Function)) continue;
                try {
                    Object r = ((Function) method).call(cx, scope, sp, new Object[0]);
                    if (hasResult(r)) return r;
                } catch (Exception e) {
                    Log.w(TAG, "call " + ownerName + "." + name + " failed: " + e);
                }
            }
        }
        return null;
    }

    private static Object propertyAny(Scriptable scope) {
        for (String ownerName : new String[]{"", "spider", "rule"}) {
            Scriptable owner = scope;
            if (!ownerName.isEmpty()) {
                Object value = scope.get(ownerName, scope);
                if (!(value instanceof Scriptable)) continue;
                owner = (Scriptable) value;
            }
            for (String name : new String[]{"live", "lives", "channels", "getLives"}) {
                Object value = owner.get(name, owner);
                if ((value instanceof CharSequence
                        || value instanceof org.mozilla.javascript.NativeArray
                        || value instanceof org.mozilla.javascript.NativeObject) && hasResult(value)) {
                    return value;
                }
            }
        }
        return null;
    }

    private static boolean hasResult(Object value) {
        if (value == null || value == Scriptable.NOT_FOUND
                || value == org.mozilla.javascript.Context.getUndefinedValue()) return false;
        String text = String.valueOf(value).trim();
        return !text.isEmpty() && !"undefined".equals(text) && !"null".equals(text);
    }

    private static String toText(org.mozilla.javascript.Context cx, Scriptable scope, Object value) {
        if (value == null) return "";
        if (value instanceof CharSequence) return value.toString();
        if (value instanceof org.mozilla.javascript.NativeArray
                || value instanceof org.mozilla.javascript.NativeObject) {
            try {
                Object json = NativeJSON.stringify(cx, scope, value, null, null);
                return json == null ? "" : json.toString();
            } catch (Exception e) {
                return value.toString();
            }
        }
        return value.toString();
    }

    // ---------------- PY ----------------

    private static String runPython(Context c, String url) throws Exception {
        if (!PySpider.available()) throw new Exception("Python 运行时不可用");
        String code = loadCode(c, url);
        final File f = new File(c.getFilesDir(), "live_" + Util.md5(url) + ".py");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(code.getBytes(StandardCharsets.UTF_8));
        }
        Future<String> task = EXEC.submit(() -> {
            PyObject mod = Python.getInstance().getModule("livespider");
            mod.callAttr("load", f.getAbsolutePath());
            for (String name : new String[]{"live", "getLive", "liveContent", "getChannels", "channels"}) {
                PyObject r = mod.callAttr("call", name);
                if (r != null) {
                    String s = r.toString();
                    if (s != null && !s.isEmpty() && !"None".equals(s)) return normalize(s);
                }
            }
            return "";
        });
        try {
            return task.get(18, TimeUnit.SECONDS);
        } catch (Exception e) {
            task.cancel(true);
            throw new Exception("直播脚本执行失败：" + rootMessage(e));
        }
    }

    private static String runPythonApi(Context c, String url, String ext, String arg) throws Exception {
        if (!PySpider.available()) throw new Exception("Python 运行时不可用");
        String code = loadCode(c, url);
        final File f = new File(c.getFilesDir(), "liveapi_" + Util.md5(url) + ".py");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(code.getBytes(StandardCharsets.UTF_8));
        }
        final String extend = ext == null ? "" : ext;
        final String argument = arg == null ? "" : arg;
        Future<String> task = EXEC.submit(() -> {
            PyObject mod = Python.getInstance().getModule("livespider");
            mod.callAttr("load", f.getAbsolutePath());
            mod.callAttr("init", extend);
            for (String name : new String[]{"liveContent", "getLive", "live", "getLives", "getChannels", "channels"}) {
                PyObject r = mod.callAttr("call_args", name, argument);
                if (r != null) {
                    String s = r.toString();
                    if (s != null && !s.isEmpty() && !"None".equals(s)) return normalize(s);
                }
            }
            return "";
        });
        try {
            return task.get(18, TimeUnit.SECONDS);
        } catch (Exception e) {
            task.cancel(true);
            throw new Exception("直播脚本执行失败：" + rootMessage(e));
        }
    }

    // ---------------- 结果转换 ----------------

    /** 把频道 JSON 转成 TXT 直播源；普通文本原样返回。 */
    static String normalize(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty()) return "";
        try {
            if (t.startsWith("{")) {
                JSONObject root = new JSONObject(JsonUtil.unpack(t));
                StringBuilder sb = new StringBuilder();
                JSONArray lives = root.optJSONArray("lives");
                if (lives != null) {
                    for (int i = 0; i < lives.length(); i++) {
                        JSONObject g = lives.optJSONObject(i);
                        if (g == null) continue;
                        String group = first(g, "name", "group", "title");
                        JSONArray chs = g.optJSONArray("channels");
                        appendChannels(sb, group, chs);
                    }
                }
                JSONArray flat = root.optJSONArray("channels");
                if (flat == null) flat = root.optJSONArray("list");
                if (flat != null) appendFlat(sb, flat);
                String out = sb.toString().trim();
                return out.isEmpty() ? t : out;
            }
            if (t.startsWith("[")) {
                StringBuilder sb = new StringBuilder();
                appendFlat(sb, new JSONArray(JsonUtil.unpack(t)));
                String out = sb.toString().trim();
                return out.isEmpty() ? t : out;
            }
        } catch (Exception ignored) {
        }
        return t;
    }

    private static void appendFlat(StringBuilder sb, JSONArray arr) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String group = first(o, "group", "tvGroup", "groupName");
            if (group.isEmpty()) group = "默认";
            String name = first(o, "name", "title", "channel");
            String url = urlsOf(o);
            if (name.isEmpty() || url.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(group).append(",#genre#\n").append(name).append(',').append(url);
        }
    }

    private static void appendChannels(StringBuilder sb, String group, JSONArray chs) {
        if (chs == null) return;
        boolean header = false;
        for (int i = 0; i < chs.length(); i++) {
            JSONObject o = chs.optJSONObject(i);
            if (o == null) continue;
            String name = first(o, "name", "title");
            String url = urlsOf(o);
            if (name.isEmpty() || url.isEmpty()) continue;
            if (!header) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(group.isEmpty() ? "默认" : group).append(",#genre#\n");
                header = true;
            }
            sb.append(name).append(',').append(url).append('\n');
        }
    }

    private static String urlsOf(JSONObject o) {
        Object u = o.opt("url");
        if (u instanceof JSONArray) {
            List<String> list = new ArrayList<>();
            JSONArray a = (JSONArray) u;
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "").trim();
                if (!s.isEmpty()) list.add(s);
            }
            return join(list);
        }
        String s = u == null ? "" : String.valueOf(u).trim();
        if (!s.isEmpty()) return s;
        JSONArray arr = o.optJSONArray("urls");
        if (arr != null) {
            List<String> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                String x = arr.optString(i, "").trim();
                if (!x.isEmpty()) list.add(x);
            }
            return join(list);
        }
        return "";
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append('#');
            sb.append(s);
        }
        return sb.toString();
    }

    private static String first(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "").trim();
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    /** 提供给 JS 的网络 / 编码工具。 */
    public static final class Net {
        public String req(String url) {
            return req(url, "");
        }

        public String req(String url, String optionsJson) {
            try {
                if (optionsJson == null || optionsJson.trim().isEmpty()) {
                    return com.maoge.tv.Net.getSmart(url);
                }
                JSONObject options = new JSONObject(optionsJson);
                String method = options.optString("method", "GET").toUpperCase();
                okhttp3.Request.Builder builder = new okhttp3.Request.Builder()
                        .url(url)
                        .header("User-Agent", com.maoge.tv.Net.UA);
                String contentType = options.optString("contentType", "");
                JSONObject headers = options.optJSONObject("headers");
                if (headers != null) {
                    java.util.Iterator<String> keys = headers.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        String value = headers.optString(key, "");
                        if ("content-type".equalsIgnoreCase(key)) contentType = value;
                        builder.header(key, value);
                    }
                }
                Object rawBody = options.opt("body");
                String body = rawBody == null || JSONObject.NULL.equals(rawBody)
                        ? "" : String.valueOf(rawBody);
                if ("GET".equals(method) || "HEAD".equals(method)) {
                    builder.method(method, null);
                } else {
                    if (contentType.isEmpty()) contentType = "application/x-www-form-urlencoded; charset=utf-8";
                    builder.method(method, okhttp3.RequestBody.create(body,
                            okhttp3.MediaType.parse(contentType)));
                }
                try (okhttp3.Response response = com.maoge.tv.Net.api().newCall(builder.build()).execute()) {
                    if (!response.isSuccessful() || response.body() == null) return "";
                    return response.body().string();
                }
            } catch (Exception e) {
                Log.w(TAG, "JS req failed: " + e.getMessage());
                return "";
            }
        }

        public String md5(String s) {
            return Util.md5(s == null ? "" : s);
        }

        public String base64(String s) {
            return Util.b64(s == null ? "" : s);
        }

        public String base64Decode(String s) {
            return Util.unb64(s == null ? "" : s);
        }

        public String joinUrl(String base, String url) {
            return Util.abs(base == null ? "" : base, url == null ? "" : url);
        }

        public void log(String s) {
            Log.i(TAG, s);
        }
    }
}
