package com.maoge.tv;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class VodCatalog {

    public interface Listener {
        void onProgress(int done, int total, List<VodSite> sites);

        void onDone(List<VodSite> sites, String error);
    }

    private static final long TTL = 6 * 60 * 60 * 1000L;
    private static final String FILE = "vod_sites.json";

    private static volatile List<VodSite> memory;
    private static volatile long memoryTime;
    private static volatile boolean loading;
    private static final List<Listener> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    private VodCatalog() {
    }

    public static List<VodSite> peek(Context c) {
        List<VodSite> m = memory;
        if (m != null) return m;
        long[] ts = new long[1];
        List<VodSite> list = readCache(c, ts);
        if (list != null) {
            memory = list;
            memoryTime = ts[0];
        }
        return list;
    }

    public static boolean isFresh(Context c) {
        List<VodSite> m = memory;
        long t = m != null ? memoryTime : readTime(c);
        return t > 0 && System.currentTimeMillis() - t < TTL;
    }

    public static boolean isLoading() {
        return loading;
    }

    public static void load(Context c, boolean force, Listener l) {
        Context app = c.getApplicationContext();
        List<VodSite> cached = peek(app);
        if (!force && cached != null && !cached.isEmpty() && isFresh(app)) {
            l.onDone(cached, null);
            return;
        }
        listeners.add(l);
        if (loading) return;
        loading = true;
        new Thread(() -> {
            List<VodSite> out;
            String error = null;
            try {
                List<VodSite> fresh = scan(app, new Listener() {
                    @Override
                    public void onProgress(int done, int total, List<VodSite> sites) {
                        broadcastProgress(done, total, sites);
                    }

                    @Override
                    public void onDone(List<VodSite> sites, String err) {
                    }
                });
                if (fresh.isEmpty()) {
                    List<VodSite> stale = readCache(app, new long[1]);
                    if (stale != null && !stale.isEmpty()) {
                        out = stale;
                        error = "本次刷新没有拿到可用站点，已使用缓存";
                    } else {
                        out = new ArrayList<>();
                        error = "没有解析到可用的点播站点";
                    }
                } else {
                    saveCache(app, fresh);
                    memory = fresh;
                    memoryTime = System.currentTimeMillis();
                    out = fresh;
                }
            } catch (Exception e) {
                List<VodSite> stale = readCache(app, new long[1]);
                if (stale != null && !stale.isEmpty()) {
                    out = stale;
                    error = "刷新失败，已用缓存：" + e.getMessage();
                } else {
                    out = new ArrayList<>();
                    error = "点播聚合加载失败：" + e.getMessage();
                }
            } finally {
                loading = false;
            }
            for (Listener x : listeners) {
                try {
                    x.onDone(out, error);
                } catch (Exception ignored) {
                }
            }
            listeners.clear();
        }, "vod-catalog").start();
    }

    private static void broadcastProgress(int done, int total, List<VodSite> sites) {
        for (Listener x : listeners) {
            try {
                x.onProgress(done, total, sites);
            } catch (Exception ignored) {
            }
        }
    }

    private static List<VodSite> scan(Context app, Listener l) throws Exception {
        List<Config> configs = loadConfigs(app);
        if (configs.isEmpty()) throw new IOException("点播聚合里没有配置地址");

        final int total = configs.size();
        final List<VodSite> sites = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger done = new AtomicInteger();
        final CountDownLatch latch = new CountDownLatch(total);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        l.onProgress(0, total, new ArrayList<>());

        for (Config cfg : configs) {
            pool.execute(() -> {
                try {
                    String text = Net.getSmartQuick(cfg.url);
                    List<VodSite> part = parseConfig(text, cfg);
                    if (!part.isEmpty()) sites.addAll(part);
                } catch (Exception ignored) {
                } finally {
                    int d = done.incrementAndGet();
                    if (d % 2 == 0 || d == total) {
                        l.onProgress(d, total, new ArrayList<>(sites));
                    }
                    latch.countDown();
                }
            });
        }
        latch.await(9, TimeUnit.MINUTES);
        pool.shutdownNow();

        LinkedHashMap<String, VodSite> dedup = new LinkedHashMap<>();
        synchronized (sites) {
            for (VodSite s : sites) {
                String key = s.kind + "|" + s.api + "|" + s.ext;
                if (s.isCsp() || s.isJar()) key += "|" + s.spiderJar + "|" + s.jar;
                if (!dedup.containsKey(key)) dedup.put(key, s);
            }
        }
        List<VodSite> out = new ArrayList<>(dedup.values());
        Collections.sort(out, new Comparator<VodSite>() {
            @Override
            public int compare(VodSite a, VodSite b) {
                int ka = kindOrder(a), kb = kindOrder(b);
                if (ka != kb) return ka - kb;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    private static int kindOrder(VodSite s) {
        if (s.isCms()) return 0;
        if (s.isDrpy()) return 1;
        if (s.isJs()) return 2;
        if (s.isPy()) return 3;
        if (s.isJar()) return 4;
        if (s.isCsp()) return 5;
        return 6;
    }

    static class Config {
        String name;
        String url;

        Config(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    private static List<Config> loadConfigs(Context app) throws Exception {
        List<Config> out = new ArrayList<>();
        String text = Net.getSmart(Prefs.vodUrl(app));
        JSONObject root = new JSONObject(JsonUtil.clean(text));
        JSONArray urls = root.optJSONArray("urls");
        if (urls != null) {
            for (int i = 0; i < urls.length(); i++) {
                Object o = urls.opt(i);
                if (o instanceof JSONObject) {
                    JSONObject j = (JSONObject) o;
                    String u = JsonUtil.optString(j, "url", "api", "config");
                    String n = JsonUtil.optString(j, "name", "title");
                    if (!u.isEmpty()) out.add(new Config(n.isEmpty() ? ("配置" + (i + 1)) : n, u));
                } else if (o instanceof String) {
                    String u = (String) o;
                    if (!u.trim().isEmpty()) out.add(new Config("配置" + (i + 1), u.trim()));
                }
            }
        }
        if (out.isEmpty() && (root.has("sites") || root.has("lives"))) {
            out.add(new Config("自定义点播", Prefs.vodUrl(app)));
        }
        int idx = 1;
        for (String line : Prefs.extraVods(app)) {
            String name = "追加" + idx;
            String url = line;
            int comma = line.indexOf(',');
            if (comma > 0) {
                String left = line.substring(0, comma).trim();
                String right = line.substring(comma + 1).trim();
                if (right.startsWith("http")) {
                    name = left.isEmpty() ? name : left;
                    url = right;
                }
            }
            if (url.startsWith("http")) out.add(new Config(name, url));
            idx++;
        }
        return out;
    }

    private static List<VodSite> parseConfig(String text, Config cfg) {
        List<VodSite> out = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(JsonUtil.clean(text));
            String spiderRaw = JsonUtil.optString(root, "spider");
            String spiderUrl = "";
            String spiderMd5 = "";
            if (!spiderRaw.isEmpty()) {
                String[] parts = spiderRaw.split(";");
                if (parts.length > 0) spiderUrl = resolveUrl(cfg.url, parts[0]);
                for (int i = 1; i < parts.length; i++) {
                    if ("md5".equalsIgnoreCase(parts[i].trim()) && i + 1 < parts.length) {
                        spiderMd5 = parts[i + 1].trim();
                        break;
                    }
                }
                if (spiderMd5.isEmpty() && parts.length == 2
                        && parts[1].trim().length() == 32) {
                    spiderMd5 = parts[1].trim();
                }
            }
            Object sitesObj = root.opt("sites");
            List<JSONObject> arr = new ArrayList<>();
            if (sitesObj instanceof JSONArray) {
                JSONArray a = (JSONArray) sitesObj;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null) arr.add(o);
                }
            } else if (sitesObj instanceof JSONObject) {
                JSONObject o = (JSONObject) sitesObj;
                JSONArray names = o.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        JSONObject v = o.optJSONObject(names.optString(i));
                        if (v != null) {
                            if (!v.has("key")) v.put("key", names.optString(i));
                            arr.add(v);
                        }
                    }
                }
            }
            for (JSONObject s : arr) {
                VodSite site = toSite(s, cfg, spiderUrl, spiderMd5);
                if (site != null) out.add(site);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 只把“像 URL”的字段按配置地址解析，JSON/普通字符串原样保留。 */
    private static String resolveUrl(String base, String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        String low = s.toLowerCase(Locale.US);
        if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("//")
                || low.startsWith("./") || low.startsWith("../") || s.startsWith("/")) {
            return Util.abs(base, s);
        }
        return s;
    }

    private static boolean isJarRef(String apiRaw, String jarField) {
        String low = apiRaw.toLowerCase(Locale.US);
        if (low.startsWith("jar_")) return true;
        if (low.contains(".jar;")) return true;
        if (low.endsWith(".jar") || low.contains(".jar?")) return true;
        return !jarField.isEmpty() && !low.startsWith("http");
    }

    private static boolean isDrpyRef(String apiLow, String extLow, int type) {
        if (apiLow.contains("drpy")) return true;
        if (!extLow.isEmpty() && extLow.endsWith(".js") && !extLow.equals(apiLow)) return true;
        return false;
    }

    private static VodSite toSite(JSONObject s, Config cfg, String spiderUrl, String spiderMd5) {
        String name = JsonUtil.optString(s, "name", "title");
        String key = JsonUtil.optString(s, "key", "id");
        String apiRaw = JsonUtil.optString(s, "api", "api_url");
        String extRaw = JsonUtil.optString(s, "ext", "extend");
        String jarRaw = JsonUtil.optString(s, "jar");
        int type = s.optInt("type", -1);
        if (apiRaw.isEmpty()) return null;

        String api = resolveUrl(cfg.url, apiRaw);
        String ext = resolveUrl(cfg.url, extRaw);
        String jarField = resolveUrl(cfg.url, jarRaw);

        String lowApi = api.toLowerCase(Locale.US);
        String lowRaw = apiRaw.toLowerCase(Locale.US);
        String lowExt = ext.toLowerCase(Locale.US);

        String kind;
        String jarUrl = "";
        String jarClass = "";
        if (lowRaw.startsWith("csp_") || lowRaw.startsWith("sp_")) {
            kind = VodSite.KIND_CSP;
        } else if (isJarRef(apiRaw, jarRaw)) {
            kind = VodSite.KIND_JAR;
            int semi = apiRaw.indexOf(';');
            if (semi > 0) {
                jarUrl = resolveUrl(cfg.url, apiRaw.substring(0, semi));
                jarClass = apiRaw.substring(semi + 1).trim();
            } else if (lowRaw.contains(".jar")) {
                jarUrl = api;
            } else {
                jarUrl = jarField;
                jarClass = apiRaw;
            }
            if (jarClass.isEmpty() && extRaw.startsWith("com.")) jarClass = extRaw.trim();
        } else if (type == 4 || lowRaw.startsWith("py_") || lowRaw.endsWith(".py")
                || lowRaw.contains(".py?") || lowExt.endsWith(".py")) {
            kind = VodSite.KIND_PY;
        } else if (isDrpyRef(lowRaw, lowExt, type)) {
            kind = VodSite.KIND_DRPY;
        } else if (lowRaw.endsWith(".js") || lowRaw.contains(".js?")
                || lowRaw.contains("/js/") || lowRaw.contains("/lib/")) {
            kind = VodSite.KIND_JS;
        } else if (lowRaw.startsWith("http") && type != 4) {
            kind = VodSite.KIND_CMS;
        } else {
            kind = VodSite.KIND_OTHER;
        }

        if (VodSite.KIND_JS.equals(kind) && ext.isEmpty()) ext = api;

        VodSite site = new VodSite();
        site.name = VodSite.cleanName(name.isEmpty() ? key : name);
        if (site.name.isEmpty()) site.name = cfg.name;
        site.key = Util.md5(kind + "|" + api + "|" + ext);
        site.type = String.valueOf(type);
        site.api = api;
        site.ext = ext;
        site.jar = jarField;
        site.jarClass = jarClass;
        site.spiderJar = spiderUrl;
        site.spiderMd5 = spiderMd5;
        if (VodSite.KIND_JAR.equals(kind) && site.jar.isEmpty()) site.jar = jarUrl;
        if (VodSite.KIND_CSP.equals(kind) && !jarField.isEmpty()) site.jar = jarField;
        site.configName = cfg.name;
        site.configUrl = cfg.url;
        site.kind = kind;
        site.searchable = s.optInt("searchable", 1) != 0;
        return site;
    }

    private static File cacheFile(Context c) {
        return new File(c.getCacheDir(), FILE);
    }

    private static long readTime(Context c) {
        try {
            JSONObject o = new JSONObject(readText(cacheFile(c)));
            return o.optLong("time", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private static List<VodSite> readCache(Context c, long[] timeOut) {
        try {
            JSONObject root = new JSONObject(readText(cacheFile(c)));
            long time = root.optLong("time", 0);
            JSONArray arr = root.optJSONArray("sites");
            if (arr == null) return null;
            List<VodSite> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                VodSite s = new VodSite();
                s.name = VodSite.cleanName(o.optString("name"));
                s.key = o.optString("key");
                s.type = o.optString("type");
                s.api = o.optString("api");
                s.ext = o.optString("ext");
                s.jar = o.optString("jar");
                s.spiderJar = o.optString("spiderJar");
                s.spiderMd5 = o.optString("spiderMd5");
                s.jarClass = o.optString("jarClass");
                s.configName = o.optString("configName");
                s.configUrl = o.optString("configUrl");
                s.kind = o.optString("kind", "cms");
                s.searchable = o.optBoolean("searchable", true);
                if (!s.api.isEmpty()) out.add(s);
            }
            if (timeOut != null) timeOut[0] = time;
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static void saveCache(Context c, List<VodSite> sites) {
        try {
            JSONObject root = new JSONObject();
            root.put("time", System.currentTimeMillis());
            JSONArray arr = new JSONArray();
            for (VodSite s : sites) {
                JSONObject o = new JSONObject();
                o.put("name", s.name);
                o.put("key", s.key);
                o.put("type", s.type);
                o.put("api", s.api);
                o.put("ext", s.ext);
                o.put("jar", s.jar);
                o.put("spiderJar", s.spiderJar);
                o.put("spiderMd5", s.spiderMd5);
                o.put("jarClass", s.jarClass);
                o.put("configName", s.configName);
                o.put("configUrl", s.configUrl);
                o.put("kind", s.kind);
                o.put("searchable", s.searchable);
                arr.put(o);
            }
            root.put("sites", arr);
            File f = cacheFile(c);
            File tmp = new File(f.getParentFile(), FILE + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                try {
                    if (f.exists()) //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    //noinspection ResultOfMethodCallIgnored
                    tmp.renameTo(f);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static String readText(File f) throws IOException {
        if (!f.exists()) throw new IOException("no cache");
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }

    public static void clear(Context c) {
        memory = null;
        memoryTime = 0;
        File f = cacheFile(c);
        if (f.exists()) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }
}
