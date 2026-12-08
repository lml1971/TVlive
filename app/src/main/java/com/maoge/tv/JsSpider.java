package com.maoge.tv;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.mozilla.javascript.BaseFunction;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.NativeArray;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Best-effort Javascript spider host (Rhino). Supports plain TVBox-style rule scripts
 * that define search()/detail() or rule.search()/rule.detail(). ES-module based drpy
 * bundles are not supported and will report a clear error.
 */
public final class JsSpider {

    private static final String TAG = "JsSpider";
    private static final ExecutorService EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "js-spider");
        t.setDaemon(true);
        return t;
    });

    private JsSpider() {
    }

    public static class Result {
        public final List<VodItem> items = new ArrayList<>();
        public String error;
    }

    public static Result search(VodSite site, String keyword) {
        Result out = new Result();
        Callable<String> task = () -> {
            try {
                Scriptable scope = newScope();
                evalScript(scope, site);
                Object res = callRule(scope, "search", new Object[]{keyword, 1});
                if (res == null) res = callGlobal(scope, "search", new Object[]{keyword, 1});
                return jsonOf(scope, res);
            } finally {
                Context.exit();
            }
        };
        Future<String> f = EXEC.submit(task);
        try {
            String json = f.get(25, TimeUnit.SECONDS);
            if (json == null || json.trim().isEmpty() || "null".equals(json.trim())) {
                out.error = "脚本没有返回搜索结果";
                return out;
            }
            parseItems(json, site, out.items);
        } catch (Exception e) {
            f.cancel(true);
            out.error = describe(e);
        }
        return out;
    }

    public static VodDetail detail(VodSite site, String id) {
        final VodDetail detail = new VodDetail();
        detail.site = site;
        detail.id = id;
        Callable<String> task = () -> {
            try {
                Scriptable scope = newScope();
                evalScript(scope, site);
                Object res = callRule(scope, "detail", new Object[]{id});
                if (res == null) res = callGlobal(scope, "detail", new Object[]{id});
                return jsonOf(scope, res);
            } finally {
                Context.exit();
            }
        };
        Future<String> f = EXEC.submit(task);
        try {
            String json = f.get(25, TimeUnit.SECONDS);
            if (json != null && !json.trim().isEmpty() && !"null".equals(json.trim())) {
                fillDetail(detail, json);
            }
        } catch (Exception ignored) {
        }
        return detail;
    }

    private static String describe(Exception e) {
        Throwable t = e;
        while (t.getCause() != null) t = t.getCause();
        String msg = t.getMessage();
        if (msg == null) msg = t.getClass().getSimpleName();
        if (msg.contains("import") || msg.contains("SyntaxError")) {
            return "该JS脚本是 ES Module / drpy 专用格式，内置引擎无法执行";
        }
        if (msg.length() > 120) msg = msg.substring(0, 120);
        return "JS 执行失败：" + msg;
    }

    private static void evalScript(Scriptable scope, VodSite site) throws Exception {
        String ruleUrl = site.ext != null && !site.ext.isEmpty() ? site.ext : site.api;
        if (ruleUrl == null || ruleUrl.isEmpty()) throw new Exception("缺少JS地址");
        String ruleCode = Net.get(ruleUrl);
        if (ruleCode == null || ruleCode.trim().isEmpty()) throw new Exception("JS下载为空");

        if (site.api != null && !site.api.equals(ruleUrl) && site.api.toLowerCase().endsWith(".js")) {
            String lib = Net.get(site.api);
            if (lib != null && !lib.trim().isEmpty()) {
                Context cx = Context.getCurrentContext();
                cx.evaluateString(scope, lib, "lib.js", 1, null);
            }
        }
        Context cx = Context.getCurrentContext();
        cx.evaluateString(scope, ruleCode, "rule.js", 1, null);
    }

    private static Scriptable newScope() {
        Context cx = Context.enter();
        cx.setOptimizationLevel(-1);
        cx.setLanguageVersion(Context.VERSION_ES6);
        Scriptable scope = cx.initStandardObjects();
        put(scope, "req", new Fn((c, s, t, a) -> req(a)));
        put(scope, "joinUrl", new Fn((c, s, t, a) -> Util.abs(str(a, 0), str(a, 1))));
        put(scope, "md5", new Fn((c, s, t, a) -> Util.md5(str(a, 0))));
        put(scope, "base64", new Fn((c, s, t, a) -> Util.b64(str(a, 0))));
        put(scope, "base64Encode", new Fn((c, s, t, a) -> Util.b64(str(a, 0))));
        put(scope, "base64Decode", new Fn((c, s, t, a) -> Util.unb64(str(a, 0))));
        put(scope, "pdfh", new Fn((c, s, t, a) -> pdfh(str(a, 0), str(a, 1))));
        put(scope, "pdfa", new Fn((c, s, t, a) -> c.evaluateString(s, "[]", "pdfa", 1, null)));
        put(scope, "log", new Fn((c, s, t, a) -> {
            Log.d(TAG, str(a, 0));
            return null;
        }));
        put(scope, "getProxyUrl", new Fn((c, s, t, a) -> str(a, 0)));
        Object console = cx.evaluateString(scope,
                "({log:function(){},error:function(){},warn:function(){}})", "console", 1, null);
        ScriptableObject.putProperty(scope, "console", console);
        return scope;
    }

    private static void put(Scriptable scope, String name, Object value) {
        ScriptableObject.putProperty(scope, name, value);
    }

    private static String str(Object[] args, int i) {
        if (args == null || i >= args.length || args[i] == null) return "";
        if (args[i] == Context.getUndefinedValue()) return "";
        return Context.toString(args[i]);
    }

    private static Object req(Object[] args) throws Exception {
        String url = str(args, 0);
        String method = "GET";
        String body = null;
        Request.Builder b = new Request.Builder().url(url).header("User-Agent", Net.UA);
        if (args.length > 1 && args[1] instanceof Scriptable) {
            Scriptable opt = (Scriptable) args[1];
            Object m = ScriptableObject.getProperty(opt, "method");
            if (m != Scriptable.NOT_FOUND && m != null) method = Context.toString(m);
            Object bd = ScriptableObject.getProperty(opt, "body");
            if (bd != Scriptable.NOT_FOUND && bd != null) body = Context.toString(bd);
            Object hs = ScriptableObject.getProperty(opt, "headers");
            if (hs instanceof Scriptable) {
                Scriptable h = (Scriptable) hs;
                for (Object id : h.getIds()) {
                    String k = String.valueOf(id);
                    Object v = ScriptableObject.getProperty(h, k);
                    if (v != Scriptable.NOT_FOUND && v != null) b.header(k, Context.toString(v));
                }
            }
        }
        if ("POST".equalsIgnoreCase(method)) {
            b.post(RequestBody.create(body == null ? "" : body,
                    MediaType.parse("application/x-www-form-urlencoded")));
        }
        try (Response resp = Net.api().newCall(b.build()).execute()) {
            if (resp.body() == null) return "";
            return resp.body().string();
        }
    }

    private static String pdfh(String html, String selector) {
        try {
            String css = selector;
            String attr = "";
            int and = selector.indexOf("&&");
            if (and >= 0) {
                css = selector.substring(0, and);
                attr = selector.substring(and + 2);
            }
            org.jsoup.nodes.Document doc = Jsoup.parse(html == null ? "" : html);
            Element el = css.trim().isEmpty() ? doc : doc.selectFirst(css.trim());
            if (el == null) return "";
            String a = attr.trim();
            if (a.isEmpty() || "Text".equalsIgnoreCase(a)) return el.text();
            if ("Html".equalsIgnoreCase(a)) return el.html();
            if ("outerHtml".equalsIgnoreCase(a)) return el.outerHtml();
            return el.attr(a);
        } catch (Exception e) {
            return "";
        }
    }

    private static Object callRule(Scriptable scope, String name, Object[] args) {
        Object rule = scope.get("rule", scope);
        if (!(rule instanceof Scriptable)) return null;
        Scriptable r = (Scriptable) rule;
        Object fn = r.get(name, r);
        if (!(fn instanceof Function)) return null;
        Context cx = Context.getCurrentContext();
        return ((Function) fn).call(cx, scope, r, args);
    }

    private static Object callGlobal(Scriptable scope, String name, Object[] args) {
        Object fn = scope.get(name, scope);
        if (!(fn instanceof Function)) return null;
        Context cx = Context.getCurrentContext();
        return ((Function) fn).call(cx, scope, scope, args);
    }

    private static String jsonOf(Scriptable scope, Object res) {
        if (res == null) return null;
        Context cx = Context.getCurrentContext();
        if (res instanceof String) return (String) res;
        ScriptableObject.putProperty(scope, "__jsResult", res);
        Object json = cx.evaluateString(scope, "JSON.stringify(__jsResult)", "json", 1, null);
        return json == null ? null : Context.toString(json);
    }

    private static void parseItems(String json, VodSite site, List<VodItem> out) {
        try {
            String t = json.trim();
            JSONArray arr = null;
            if (t.startsWith("[")) {
                arr = new JSONArray(t);
            } else if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                arr = o.optJSONArray("list");
                if (arr == null) {
                    JSONObject data = o.optJSONObject("data");
                    if (data != null) arr = data.optJSONArray("list");
                }
                if (arr == null) arr = new JSONArray().put(o);
            }
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                VodItem item = new VodItem();
                item.id = JsonUtil.optString(o, "vod_id", "id", "url");
                item.name = JsonUtil.optString(o, "vod_name", "name", "title");
                item.pic = JsonUtil.optString(o, "vod_pic", "pic");
                item.remarks = JsonUtil.optString(o, "vod_remarks", "remarks", "note");
                item.site = site;
                if (!item.name.isEmpty()) out.add(item);
            }
        } catch (Exception ignored) {
        }
    }

    private static void fillDetail(VodDetail d, String json) {
        try {
            String t = json.trim();
            JSONObject o;
            if (t.startsWith("[")) {
                JSONArray arr = new JSONArray(t);
                o = arr.optJSONObject(0);
            } else {
                o = new JSONObject(t);
                JSONObject data = o.optJSONObject("data");
                if (data != null && o.optJSONArray("list") == null) o = data;
            }
            if (o == null) return;
            d.name = JsonUtil.optString(o, "vod_name", "name", "title");
            d.pic = JsonUtil.optString(o, "vod_pic", "pic");
            d.desc = Util.stripHtml(JsonUtil.optString(o, "vod_content", "content", "desc", "des"));
            d.remarks = JsonUtil.optString(o, "vod_remarks", "remarks");
            String from = JsonUtil.optString(o, "vod_play_from", "play_from");
            String play = JsonUtil.optString(o, "vod_play_url", "play_url");
            String[] froms = from.isEmpty() ? new String[]{""} : from.split("\\$\\$\\$");
            String[] plays = play.isEmpty() ? new String[0] : play.split("\\$\\$\\$");
            for (int i = 0; i < plays.length; i++) {
                String flag = i < froms.length ? froms[i] : "";
                if (flag.isEmpty()) flag = "线路" + (i + 1);
                VodDetail.VodSource src = new VodDetail.VodSource(flag);
                for (String ep : plays[i].split("#")) {
                    String p = ep.trim();
                    if (p.isEmpty()) continue;
                    int dollar = p.indexOf('$');
                    String n = dollar > 0 ? p.substring(0, dollar) : "第" + (src.episodes.size() + 1) + "集";
                    String u = dollar > 0 ? p.substring(dollar + 1) : p;
                    if (u.startsWith("http")) src.episodes.add(new VodDetail.Episode(n, u));
                }
                if (!src.episodes.isEmpty()) d.sources.add(src);
            }
        } catch (Exception ignored) {
        }
    }

    private static class Fn extends BaseFunction {
        interface Body {
            Object call(Context cx, Scriptable scope, Scriptable thisObj, Object[] args) throws Exception;
        }

        private final Body body;

        Fn(Body body) {
            this.body = body;
        }

        @Override
        public Object call(Context cx, Scriptable scope, Scriptable thisObj, Object[] args) {
            try {
                return body.call(cx, scope, thisObj, args);
            } catch (Exception e) {
                throw Context.throwAsScriptRuntimeEx(e);
            }
        }
    }
}
