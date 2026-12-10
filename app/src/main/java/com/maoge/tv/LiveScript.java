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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 直播脚本：JS / PY 脚本返回直播源。返回值可以是 TXT / M3U 文本，
 * 也可以是频道 JSON（lives / channels / list 数组）。
 */
public final class LiveScript {

    private static final String TAG = "LiveScript";
    private static final ExecutorService EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "live-script");
        t.setDaemon(true);
        return t;
    });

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

    // ---------------- JS ----------------

    private static String runJs(Context ctx, String url) throws Exception {
        final String code = com.maoge.tv.Net.getSmart(url);
        Future<String> f = EXEC.submit(() -> {
            org.mozilla.javascript.Context cx = org.mozilla.javascript.Context.enter();
            try {
                cx.setOptimizationLevel(-1);
                cx.setLanguageVersion(org.mozilla.javascript.Context.VERSION_ES6);
                Scriptable scope = cx.initStandardObjects();
                ScriptableObject.putProperty(scope, "__net",
                        org.mozilla.javascript.Context.javaToJS(new Net(), scope));
                String prelude = "function req(u){return __net.req(u);}"
                        + "function get(u){return __net.req(u);}"
                        + "function md5(s){return __net.md5(s);}"
                        + "function base64(s){return __net.base64(s);}"
                        + "function joinUrl(a,b){return __net.joinUrl(a,b);}"
                        + "function log(s){__net.log(String(s));}";
                cx.evaluateString(scope, prelude, "prelude", 1, null);
                cx.evaluateString(scope, code, "live-script", 1, null);
                Object out = callAny(cx, scope, new String[]{
                        "live", "getLive", "liveContent", "getLives", "getChannels", "channels"});
                if (out == null) {
                    for (String n : new String[]{"live", "lives", "channels", "getLives"}) {
                        Object v = scope.get(n, scope);
                        if (v instanceof CharSequence
                                || v instanceof org.mozilla.javascript.NativeArray
                                || v instanceof org.mozilla.javascript.NativeObject) {
                            out = v;
                            break;
                        }
                    }
                }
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
        final String code = com.maoge.tv.Net.getSmart(url);
        Future<String> f = EXEC.submit(() -> {
            org.mozilla.javascript.Context cx = org.mozilla.javascript.Context.enter();
            try {
                cx.setOptimizationLevel(-1);
                cx.setLanguageVersion(org.mozilla.javascript.Context.VERSION_ES6);
                Scriptable scope = cx.initStandardObjects();
                ScriptableObject.putProperty(scope, "__net",
                        org.mozilla.javascript.Context.javaToJS(new Net(), scope));
                String prelude = "function req(u){return __net.req(u);}"
                        + "function get(u){return __net.req(u);}"
                        + "function md5(s){return __net.md5(s);}"
                        + "function base64(s){return __net.base64(s);}"
                        + "function joinUrl(a,b){return __net.joinUrl(a,b);}"
                        + "function log(s){__net.log(String(s));}";
                cx.evaluateString(scope, prelude, "prelude", 1, null);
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
                if (r != null) return r;
            }
            if (spiderObj instanceof Scriptable) {
                Scriptable sp = (Scriptable) spiderObj;
                Object m = sp.get(name, sp);
                if (m instanceof Function) {
                    Object r = tryCall(cx, sp, sp, (Function) m, arg);
                    if (r != null) return r;
                }
            }
        }
        return null;
    }

    private static Object tryCall(org.mozilla.javascript.Context cx, Scriptable thisObj, Scriptable scope,
                                  Function fn, String arg) {
        try {
            Object r = fn.call(cx, scope, thisObj, new Object[]{arg == null ? "" : arg});
            if (r != null && !String.valueOf(r).isEmpty()) return r;
        } catch (Exception e) {
            Log.w(TAG, "call with arg failed: " + e);
        }
        try {
            Object r = fn.call(cx, scope, thisObj, new Object[0]);
            if (r != null && !String.valueOf(r).isEmpty()) return r;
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
                    if (r != null) return r;
                } catch (Exception e) {
                    Log.w(TAG, "call " + name + " failed: " + e);
                }
            }
        }
        return null;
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
        String code = com.maoge.tv.Net.getSmart(url);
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
        String code = com.maoge.tv.Net.getSmart(url);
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
            try {
                return com.maoge.tv.Net.getSmart(url);
            } catch (Exception e) {
                return "";
            }
        }

        public String md5(String s) {
            return Util.md5(s == null ? "" : s);
        }

        public String base64(String s) {
            return Util.b64(s == null ? "" : s);
        }

        public String joinUrl(String base, String url) {
            return Util.abs(base == null ? "" : base, url == null ? "" : url);
        }

        public void log(String s) {
            Log.i(TAG, s);
        }
    }
}
