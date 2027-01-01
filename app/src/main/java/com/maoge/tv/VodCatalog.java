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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 点播目录：线路（配置）与站点（源）分开缓存。
 * 启动时只读缓存、不扫描；只有切换线路或手动刷新时才扫描该线路。
 */
public final class VodCatalog {

    public static final class Line {
        public final String name;
        public final String url;
        /** 网页点播：地址本身是一个网页，选中后直接用全屏 WebView 打开。 */
        public final boolean web;

        public Line(String name, String url) {
            this(name, url, false);
        }

        public Line(String name, String url, boolean web) {
            this.name = name;
            this.url = url;
            this.web = web;
        }
    }

    public interface LinesCallback {
        void onDone(List<Line> lines, String error);
    }

    public interface Listener {
        void onProgress(int done, int total, List<VodSite> sites);

        void onDone(List<VodSite> sites, String error);
    }

    private static final long TTL = 6 * 60 * 60 * 1000L;
    private static final int SCHEMA = 11;
    private static final String LINES_FILE = "vod_lines.json";
    private static final String SITES_PREFIX = "vod_sites_v2_";

    private static volatile List<Line> linesMemory;
    private static volatile long linesTime;
    private static final Map<String, List<VodSite>> sitesMemory = new ConcurrentHashMap<>();
    private static final Map<String, Long> sitesTime = new ConcurrentHashMap<>();

    private static volatile boolean linesLoading;
    private static final List<LinesCallback> linesCallbacks = new CopyOnWriteArrayList<>();
    private static final Set<String> sitesLoading = Collections.synchronizedSet(new HashSet<String>());
    private static final Map<String, List<Listener>> sitesCallbacks = new ConcurrentHashMap<>();

    private VodCatalog() {
    }

    // ---------------- 线路 ----------------

    public static List<Line> peekLines(Context c) {
        List<Line> m = linesMemory;
        if (m != null) return m;
        long[] ts = new long[1];
        List<Line> list = readLines(c, ts);
        if (list != null) {
            linesMemory = list;
            linesTime = ts[0];
        }
        return list;
    }

    public static boolean isLinesFresh(Context c) {
        List<Line> m = linesMemory;
        long t = m != null ? linesTime : readLinesTime(c);
        return t > 0 && System.currentTimeMillis() - t < TTL;
    }

    public static void loadLines(Context c, boolean force, LinesCallback cb) {
        final Context app = c.getApplicationContext();
        List<Line> cached = peekLines(app);
        if (!force && cached != null && !cached.isEmpty() && isLinesFresh(app)) {
            cb.onDone(cached, null);
            return;
        }
        linesCallbacks.add(cb);
        if (linesLoading) return;
        linesLoading = true;
        new Thread(() -> {
            List<Line> out = new ArrayList<>();
            String error = null;
            try {
                out = fetchLines(app);
                if (out.isEmpty()) {
                    List<Line> stale = readLines(app, new long[1]);
                    if (stale != null && !stale.isEmpty()) {
                        out = stale;
                        error = "本次没有拿到线路，已使用缓存";
                    } else {
                        error = BuiltinConfig.order().isEmpty()
                                ? "内置接口配置未加载，请联网后点刷新"
                                : "点播聚合里没有可用的线路";
                    }
                } else {
                    saveLines(app, out);
                    linesMemory = out;
                    linesTime = System.currentTimeMillis();
                }
            } catch (Exception e) {
                List<Line> stale = readLines(app, new long[1]);
                if (stale != null && !stale.isEmpty()) {
                    out = stale;
                    error = "线路刷新失败，已用缓存：" + e.getMessage();
                } else {
                    error = "线路加载失败：" + e.getMessage();
                }
            } finally {
                linesLoading = false;
            }
            for (LinesCallback x : linesCallbacks) {
                try {
                    x.onDone(out, error);
                } catch (Exception ignored) {
                }
            }
            linesCallbacks.clear();
        }, "vod-lines").start();
    }

    /**
     * 点播线路顺序完全由远程配置文件的书写顺序决定：点播接口、点播脚本、网页点播按配置里
     * 出现的先后交替排列；用户自己添加的接口按添加顺序排在后面。
     */
    private static List<Line> fetchLines(Context app) throws Exception {
        // 新装设备本地还没有内置接口缓存：等首次远程配置落地（最多几秒），
        // 否则这里会因为内置列表为空而误报“没有可用的线路”。
        if (BuiltinConfig.order().isEmpty()) {
            BuiltinConfig.awaitFirstLoad(2500L);
        }
        List<Line> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Exception lastError = null;

        // 1. 远程配置文件里的点播接口：严格按书写顺序
        for (BuiltinConfig.OrderEntry e : BuiltinConfig.order()) {
            if (BuiltinConfig.KIND_VOD_SCRIPT.equals(e.kind)) {
                addScriptLine(app, out, seen, e.url);
            } else if (BuiltinConfig.KIND_VOD_WEB.equals(e.kind)) {
                addWebLine(app, out, seen, e.url, e.name);
            } else if (BuiltinConfig.KIND_VOD.equals(e.kind)) {
                try {
                    out.addAll(fetchConfigLines(app, Collections.singletonList(e.url), seen));
                } catch (Exception ex) {
                    lastError = ex;
                }
            }
        }
        // 2. 自定义脚本
        List<String> customScripts = new ArrayList<>();
        addSource(customScripts, Prefs.customVodScript(app));
        customScripts.addAll(Prefs.extraVodScripts(app));
        for (String script : customScripts) {
            addScriptLine(app, out, seen, script);
        }
        // 3. 自定义接口
        List<String> customSources = new ArrayList<>();
        addSource(customSources, Prefs.customVodUrl(app));
        customSources.addAll(Prefs.extraVods(app));
        try {
            out.addAll(fetchConfigLines(app, customSources, seen));
        } catch (Exception e) {
            lastError = e;
        }
        if (out.isEmpty() && lastError != null) throw lastError;
        return out;
    }

    private static void addSource(List<String> list, String url) {
        if (url == null) return;
        String s = url.trim();
        if (!s.isEmpty() && !list.contains(s)) list.add(s);
    }

    /** 脚本逐条成为独立线路；名称优先用用户自定义名称，其次远程配置名称。 */
    private static void addScriptLine(Context app, List<Line> out, Set<String> seen, String script) {
        String s = script == null ? "" : script.trim();
        if (s.isEmpty() || !seen.add(s)) return;
        String label = Prefs.sourceName(app, Prefs.SLOT_VOD_SCRIPT, s);
        if (label.isEmpty()) label = Prefs.customLabel(app, s, false);
        if (label.isEmpty()) label = "点播脚本";
        out.add(new Line(label, s));
    }

    /** 网页点播线路：地址本身就是网页，名称优先用远程配置里写的名称。 */
    private static void addWebLine(Context app, List<Line> out, Set<String> seen,
                                   String url, String builtinName) {
        String s = url == null ? "" : url.trim();
        if (s.isEmpty() || !seen.add(s)) return;
        String label = Prefs.sourceName(app, Prefs.SLOT_VOD, s);
        if (label.isEmpty() && builtinName != null) label = builtinName.trim();
        if (label.isEmpty()) label = WebPage.name(app, Prefs.SLOT_VOD, s, "网页点播");
        out.add(new Line(label, s, true));
    }

    private static List<Line> fetchConfigLines(Context app, List<String> sources, Set<String> seen)
            throws Exception {
        List<Line> out = new ArrayList<>();
        Exception lastError = null;
        // 内置接口（可多条，可命名）+ 用户添加的接口全部加载，互不覆盖。
        for (String source : sources) {
            if (source == null || source.trim().isEmpty()) continue;
            String src = source.trim();
            // .js 规则文件按脚本线路处理；兼容旧版本里按普通接口保存的 js 地址
            if (isJsScript(src)) {
                if (seen.add(src)) {
                    String label = Prefs.sourceName(app, Prefs.SLOT_VOD_SCRIPT, src);
                    if (label.isEmpty()) label = Prefs.sourceName(app, Prefs.SLOT_VOD, src);
                    if (label.isEmpty()) label = Prefs.customLabel(app, src, false);
                    if (label.isEmpty()) label = "JS 脚本";
                    out.add(new Line(label, src));
                }
                continue;
            }
            if (CactusApi.isCactusUrl(src)) {
                if (seen.add(src)) {
                    out.add(new Line(WebPage.name(app, Prefs.SLOT_VOD, src, "CactusTV"), src, false));
                }
                continue;
            }
            try {
                String text = Net.getSmart(source);
                if (CactusApi.isCactus(text)) {
                    if (seen.add(source)) {
                        out.add(new Line(WebPage.name(app, Prefs.SLOT_VOD, source, "CactusTV"),
                                source, false));
                    }
                    continue;
                }
                if (WebPage.isPage(text)) {
                    if (seen.add(source)) out.add(webLine(app, source));
                    continue;
                }
                // 线路名优先用户自定义名称；未命名时统一显示“点播自定义N”
                String displayName = Prefs.sourceName(app, Prefs.SLOT_VOD, source);
                if (displayName.isEmpty()) displayName = Prefs.customLabel(app, source, false);
                List<Line> parsed = parseConfigText(text, source, displayName);
                // 裸域名接口解析不出配置时按网页点播处理（远程配置常见写法）
                if (parsed.isEmpty() && WebPage.looksLikeBareHost(source)) {
                    parsed = Collections.singletonList(webLine(app, source));
                }
                for (Line line : parsed) {
                    if (seen.add(line.url)) out.add(line);
                }
            } catch (Exception e) {
                // 网页可能有防抓取/需要 JS，直连失败时只要地址形态像网页就走网页点播
                if (WebPage.looksLikeUrl(source) || WebPage.looksLikeBareHost(source)) {
                    if (seen.add(source)) out.add(webLine(app, source));
                    continue;
                }
                lastError = e;
            }
        }
        if (out.isEmpty() && lastError != null) throw lastError;
        return out;
    }

    /** 点播接口地址本身就是网页：生成一条网页线路，名称沿用接口名。 */
    private static Line webLine(Context app, String url) {
        return new Line(WebPage.name(app, Prefs.SLOT_VOD, url, "网页点播"), url, true);
    }

    private static List<Line> parseConfigText(String text, String sourceUrl, String displayName) throws Exception {
        List<Line> out = new ArrayList<>();
        String rawText = text == null ? "" : text.trim();
        if (rawText.startsWith("\uFEFF")) rawText = rawText.substring(1).trim();
        String body = JsonUtil.unpack(text).trim();
        // 纯文本接口文件：unpack 里的清洗会把 http:// 当成注释截断，这里直接用原文
        if (!body.startsWith("{") && !body.startsWith("[")) body = rawText;
        if (body.startsWith("[")) {
            // JSON 数组：每项可以是地址字符串或 {name,url} 对象
            JSONArray arr = new JSONArray(body);
            for (int i = 0; i < arr.length(); i++) {
                Object o = arr.opt(i);
                if (o instanceof JSONObject) {
                    JSONObject j = (JSONObject) o;
                    String u = JsonUtil.optString(j, "url", "api", "config");
                    String n = JsonUtil.optString(j, "name", "title");
                    if (!u.isEmpty()) out.add(new Line(n.isEmpty() ? ("配置" + (i + 1)) : n, u));
                } else if (o != null) {
                    String u = String.valueOf(o).trim();
                    if (!u.isEmpty()) out.add(new Line("配置" + (i + 1), u));
                }
            }
        } else if (body.startsWith("{")) {
            JSONObject root = new JSONObject(body);
            // 仓库源：{"storeHouse":[{"siteName":"名称","siteUrl":"地址"},...]}
            // 把仓库里每个 siteUrl 展开成一条独立的点播线路，名称取 siteName。
            JSONArray store = root.optJSONArray("storeHouse");
            if (store != null) {
                for (int i = 0; i < store.length(); i++) {
                    JSONObject j = store.optJSONObject(i);
                    if (j == null) continue;
                    String u = JsonUtil.optString(j, "siteUrl", "sourceUrl", "url", "api");
                    String n = JsonUtil.optString(j, "siteName", "sourceName", "name", "title");
                    if (!u.isEmpty()) out.add(new Line(n.isEmpty() ? ("仓库" + (i + 1)) : n, u));
                }
            }
            JSONArray urls = root.optJSONArray("urls");
            if (urls != null) {
                for (int i = 0; i < urls.length(); i++) {
                    Object o = urls.opt(i);
                    if (o instanceof JSONObject) {
                        JSONObject j = (JSONObject) o;
                        String u = JsonUtil.optString(j, "url", "api", "config");
                        String n = JsonUtil.optString(j, "name", "title");
                        if (!u.isEmpty()) out.add(new Line(n.isEmpty() ? ("配置" + (i + 1)) : n, u));
                    } else if (o instanceof String) {
                        String u = ((String) o).trim();
                        if (!u.isEmpty()) out.add(new Line("配置" + (i + 1), u));
                    }
                }
            }
            if (out.isEmpty()) {
                // 兼容 CatVodOpen 的 {"video":{"sites":[...]}} 包装：自身就是一条点播配置
                JSONObject eff = root;
                try {
                    eff = unwrapConfigRoot(body);
                } catch (Exception ignored) {
                }
                if (eff.has("sites") || eff.has("lives")) {
                    out.add(new Line("内置点播", sourceUrl));
                }
            }
        } else {
            // 纯文本接口文件：每行一个地址，支持 # 或 // 注释，支持“名称,地址”
            int idx = 1;
            for (String raw : body.split("\\r?\\n")) {
                String s = raw.trim();
                if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) continue;
                String name = "线路" + idx;
                String url = s;
                int comma = s.indexOf(',');
                if (comma > 0) {
                    String left = s.substring(0, comma).trim();
                    String right = s.substring(comma + 1).trim();
                    if (right.startsWith("http") || LocalConfig.isLocal(right)) {
                        if (!left.isEmpty()) name = left;
                        url = right;
                    }
                }
                if (!url.startsWith("http") && !LocalConfig.isLocal(url)) continue;
                out.add(new Line(name, url));
                idx++;
            }
        }
        return applyLineName(out, displayName);
    }

    /**
     * 内置点播接口的名称要能在“选择线路”里看到：
     * 一条接口本身就是一个配置时直接换名；聚合出多条线路时加“名称 · 原名称”前缀。
     */
    private static List<Line> applyLineName(List<Line> lines, String displayName) {
        if (displayName == null || displayName.isEmpty() || lines.isEmpty()) return lines;
        if (lines.size() == 1) {
            Line one = lines.get(0);
            return java.util.Collections.singletonList(new Line(displayName, one.url));
        }
        List<Line> out = new ArrayList<>();
        for (Line l : lines) {
            out.add(new Line(displayName + " · " + l.name, l.url));
        }
        return out;
    }

    // ---------------- 站点 ----------------

    public static List<VodSite> peekSites(Context c, String lineUrl) {
        if (lineUrl == null || lineUrl.isEmpty()) return null;
        List<VodSite> m = sitesMemory.get(lineUrl);
        if (m != null) return m;
        long[] ts = new long[1];
        List<VodSite> list = readSites(c, lineUrl, ts);
        if (list != null) {
            sitesMemory.put(lineUrl, list);
            sitesTime.put(lineUrl, ts[0]);
        }
        return list;
    }

    public static boolean isSitesFresh(Context c, String lineUrl) {
        List<VodSite> m = sitesMemory.get(lineUrl);
        Long mt = sitesTime.get(lineUrl);
        long t = m != null && mt != null ? mt : readSitesTime(c, lineUrl);
        return t > 0 && System.currentTimeMillis() - t < TTL;
    }

    /** 只加载/扫描这一条线路，缓存命中时同步回调。 */
    public static void loadSites(Context c, Line line, boolean force, Listener l) {
        final Context app = c.getApplicationContext();
        final String url = line.url;
        List<VodSite> cached = peekSites(app, url);
        if (!force && cached != null && !cached.isEmpty() && isSitesFresh(app, url)) {
            l.onDone(cached, null);
            return;
        }
        List<Listener> pend = sitesCallbacks.get(url);
        if (pend == null) {
            pend = new CopyOnWriteArrayList<>();
            sitesCallbacks.put(url, pend);
        }
        pend.add(l);
        if (sitesLoading.contains(url)) return;
        sitesLoading.add(url);
        new Thread(() -> {
            List<VodSite> out;
            String error = null;
            try {
                out = scanLine(app, line);
                if (out.isEmpty()) {
                    List<VodSite> stale = readSites(app, url, new long[1]);
                    if (stale != null && !stale.isEmpty()) {
                        out = stale;
                        error = "本线路没有扫描到可用站点，已使用缓存";
                    } else {
                        error = "本线路没有可用站点，换条线路试试";
                    }
                } else {
                    saveSites(app, url, out);
                    sitesMemory.put(url, out);
                    sitesTime.put(url, System.currentTimeMillis());
                }
            } catch (Exception e) {
                List<VodSite> stale = readSites(app, url, new long[1]);
                if (stale != null && !stale.isEmpty()) {
                    out = stale;
                    error = "扫描失败，已用缓存：" + e.getMessage();
                } else {
                    out = new ArrayList<>();
                    error = "扫描失败：" + e.getMessage();
                }
            } finally {
                sitesLoading.remove(url);
            }
            List<Listener> callbacks = sitesCallbacks.remove(url);
            if (callbacks != null) {
                for (Listener x : callbacks) {
                    try {
                        x.onDone(out, error);
                    } catch (Exception ignored) {
                    }
                }
            }
        }, "vod-sites").start();
    }

    private static List<VodSite> scanLine(Context app, Line line) throws Exception {
        if (isPythonScript(line.url)) {
            // 单个 .py 脚本直接生成一个 PY 站点，省去先下载再解析配置的步骤。
            VodSite site = new VodSite();
            String label = Prefs.sourceName(app, Prefs.SLOT_VOD_SCRIPT, line.url);
            if (label.isEmpty()) {
                label = BuiltinConfig.vodScriptUrls().contains(line.url)
                        ? "内置点播脚本" : "Python 脚本";
            }
            site.name = label;
            site.key = Util.md5(VodSite.KIND_PY + "|" + line.url + "|");
            site.type = "4";
            site.api = line.url;
            site.ext = "";
            site.configName = line.name;
            site.configUrl = line.url;
            site.kind = VodSite.KIND_PY;
            site.searchable = true;
            List<VodSite> out = new ArrayList<>();
            out.add(site);
            return out;
        }
        if (isJsScript(line.url)) {
            // 单个 .js 规则同样直接成为一个 JS 站点；JS 站点按片名搜索。
            VodSite site = new VodSite();
            String label = Prefs.sourceName(app, Prefs.SLOT_VOD_SCRIPT, line.url);
            if (label.isEmpty()) {
                label = BuiltinConfig.vodScriptUrls().contains(line.url)
                        ? "内置点播脚本" : "JS 脚本";
            }
            site.name = label;
            site.key = Util.md5(VodSite.KIND_JS + "|" + line.url + "|");
            site.type = "3";
            site.api = line.url;
            site.ext = line.url;
            site.configName = line.name;
            site.configUrl = line.url;
            site.kind = VodSite.KIND_JS;
            site.searchable = true;
            List<VodSite> out = new ArrayList<>();
            out.add(site);
            return out;
        }
        if (CactusApi.isCactusUrl(line.url)) {
            List<VodSite> out = new ArrayList<>();
            out.add(CactusApi.site(line.name, line.url));
            return out;
        }
        String text = Net.getSmartQuick(line.url);
        String trimmed = text == null ? "" : text.trim();
        if (CactusApi.isCactus(trimmed)) {
            List<VodSite> out = new ArrayList<>();
            out.add(CactusApi.site(line.name, line.url));
            return out;
        }
        List<VodSite> part;
        if (trimmed.startsWith("<")) {
            // 部分线路（如 http://肥猫.net/）返回网页而非 JSON，从中提取真实配置地址
            part = new ArrayList<>();
            for (String u : extractJsonLinks(trimmed)) {
                if (u.equals(line.url)) continue;
                try {
                    List<VodSite> p = parseConfig(Net.getSmartQuick(u), line);
                    if (!p.isEmpty()) {
                        part = p;
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
        } else {
            part = parseConfig(text, line);
        }
        Map<String, VodSite> dedup = new java.util.LinkedHashMap<>();
        for (VodSite s : part) {
            String key = s.kind + "|" + s.api + "|" + s.ext;
            if (s.isCsp() || s.isJar()) key += "|" + s.spiderJar + "|" + s.jar;
            if (!dedup.containsKey(key)) dedup.put(key, s);
        }
        // 保留接口自身的站点顺序，只去重，不再按类型或名称重排。
        return new ArrayList<>(dedup.values());
    }

    private static boolean isPythonScript(String url) {
        return url != null && url.toLowerCase(Locale.US).matches(".*\\.py([?#].*)?");
    }

    /** 单条 .js 规则文件：当作 JS 站点处理，不再按配置文本解析。 */
    private static boolean isJsScript(String url) {
        return url != null && url.toLowerCase(Locale.US).matches(".*\\.js([?#].*)?");
    }

    /** 从网页中提取 JSON 配置地址（用于返回 HTML 的线路）。 */
    private static List<String> extractJsonLinks(String html) {
        java.util.LinkedHashSet<String> urls = new java.util.LinkedHashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("https?://[^\\s\"'<>]+?\\.json(?:\\?[^\\s\"'<>]*)?")
                .matcher(html);
        while (m.find() && urls.size() < 3) urls.add(m.group());
        return new ArrayList<>(urls);
    }

    private static List<VodSite> parseConfig(String text, Line line) {
        List<VodSite> out = new ArrayList<>();
        try {
            String body = JsonUtil.unpack(text);
            // 兼容裸站点数组：[{...},{...}]
            if (body.startsWith("[")) {
                JSONArray a = new JSONArray(body);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o != null) {
                        VodSite site = toSite(o, line, "", "");
                        if (site != null) out.add(site);
                    }
                }
                return out;
            }
            // 兼容 XML 配置（<rss><site>...</site></rss> 等）
            String trimmed = body.trim();
            if (trimmed.startsWith("<")) {
                return parseXmlSites(trimmed, line);
            }
            // 兼容 CatVodOpen/TVBox 的外层包装：{"video":{"sites":[...]}} 等
            JSONObject root = unwrapConfigRoot(body);
            String spiderRaw = JsonUtil.optString(root, "spider");
            String spiderUrl = "";
            String spiderMd5 = "";
            if (!spiderRaw.isEmpty()) {
                String[] parts = spiderRaw.split(";");
                if (parts.length > 0) spiderUrl = resolveUrl(line.url, parts[0]);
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
            // sites 可能是字符串化的 JSON（部分接口二次封装）
            if (sitesObj instanceof String) {
                String sub = JsonUtil.unpack(((String) sitesObj).trim());
                try {
                    if (sub.startsWith("[")) sitesObj = new JSONArray(sub);
                    else if (sub.startsWith("{")) sitesObj = new JSONObject(sub);
                } catch (Exception ignored) {
                }
            }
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
            int hiddenCsp = 0;
            for (JSONObject s : arr) {
                String a = JsonUtil.optString(s, "api", "api_url").toLowerCase(Locale.US);
                if ((a.startsWith("csp_") || a.startsWith("sp_")) && spiderUrl.isEmpty()
                        && JsonUtil.optString(s, "jar").isEmpty()) {
                    hiddenCsp++;
                }
                VodSite site = toSite(s, line, spiderUrl, spiderMd5);
                if (site != null) out.add(site);
            }
            HIDDEN_CSP.put(line.url, hiddenCsp);
        } catch (Exception ignored) {
        }
        return out;
    }

    /**
     * 解开 CatVodOpen / TVBox 外层包装：{"video":{...}} / {"data":{...}} 等，
     * 最多下钻 3 层，遇到含 sites/lives 的节点即停。
     */
    private static JSONObject unwrapConfigRoot(String body) throws Exception {
        JSONObject root = new JSONObject(body);
        for (int i = 0; i < 3; i++) {
            if (root.has("sites") || root.has("lives")) break;
            JSONObject next = null;
            for (String k : new String[]{"video", "data", "config", "result", "content"}) {
                JSONObject o = root.optJSONObject(k);
                if (o == null) continue;
                if (o.has("sites") || o.has("lives") || o.has("video")
                        || o.has("data") || o.has("config")) {
                    next = o;
                    break;
                }
            }
            if (next == null) break;
            root = next;
        }
        return root;
    }

    /** 从 XML 配置中抽取站点（兼容 <rss><site>/<item> 列表）。 */
    private static List<VodSite> parseXmlSites(String text, Line line) {
        List<VodSite> out = new ArrayList<>();
        try {
            org.xmlpull.v1.XmlPullParser p = android.util.Xml.newPullParser();
            p.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            p.setInput(new java.io.StringReader(text));
            int ev;
            String tag = null;
            StringBuilder buf = null;
            java.util.Map<String, String> cur = null;
            while ((ev = p.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) {
                    String name = p.getName();
                    if ("site".equalsIgnoreCase(name) || "item".equalsIgnoreCase(name)) {
                        cur = new java.util.HashMap<>();
                        tag = null;
                        buf = null;
                    } else if (cur != null) {
                        tag = name;
                        buf = new StringBuilder();
                    }
                } else if (ev == org.xmlpull.v1.XmlPullParser.TEXT
                        || ev == org.xmlpull.v1.XmlPullParser.CDSECT) {
                    if (buf != null) buf.append(p.getText());
                } else if (ev == org.xmlpull.v1.XmlPullParser.END_TAG) {
                    String name = p.getName();
                    if ("site".equalsIgnoreCase(name) || "item".equalsIgnoreCase(name)) {
                        if (cur != null) {
                            JSONObject j = new JSONObject();
                            for (java.util.Map.Entry<String, String> e : cur.entrySet()) {
                                j.put(e.getKey(), e.getValue());
                            }
                            VodSite site = toSite(j, line, "", "");
                            if (site != null) out.add(site);
                        }
                        cur = null;
                    } else if (cur != null && tag != null) {
                        cur.put(tag, buf == null ? "" : buf.toString().trim());
                    }
                    tag = null;
                    buf = null;
                }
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
        if (!s.startsWith("{") && !s.startsWith("[")
                && (s.contains("/") || low.matches(".*\\.(js|py|jar|json|php|xml|txt)([?#].*)?$"))) {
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
        return !extLow.isEmpty() && extLow.endsWith(".js") && !extLow.equals(apiLow);
    }

    private static VodSite toSite(JSONObject s, Line line, String spiderUrl, String spiderMd5) {
        String name = JsonUtil.optString(s, "name", "title");
        String key = JsonUtil.optString(s, "key", "id");
        String apiRaw = JsonUtil.optString(s, "api", "api_url");
        String extRaw = JsonUtil.optString(s, "ext", "extend");
        String jarRaw = JsonUtil.optString(s, "jar");
        int type = s.optInt("type", -1);
        if (apiRaw.isEmpty()) return null;

        String api = resolveUrl(line.url, apiRaw);
        String ext = resolveUrl(line.url, extRaw);
        String jarField = resolveUrl(line.url, jarRaw);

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
                jarUrl = resolveUrl(line.url, apiRaw.substring(0, semi));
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
        if (site.name.isEmpty()) site.name = line.name;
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
        // 没有 spider jar 的 csp_/jar 站点无法运行，直接隐藏，避免用户反复踩坑
        if (VodSite.KIND_CSP.equals(kind) && site.spiderJar.isEmpty() && site.jar.isEmpty()) {
            return null;
        }
        if (VodSite.KIND_JAR.equals(kind) && site.jar.isEmpty() && site.spiderJar.isEmpty()) {
            return null;
        }
        site.configName = line.name;
        site.configUrl = line.url;
        site.kind = kind;
        site.searchable = s.optInt("searchable", 1) != 0;
        return site;
    }

    private static final Map<String, Integer> HIDDEN_CSP = new java.util.concurrent.ConcurrentHashMap<>();

    /** 该线路因缺少 spider 而被隐藏的 CSP 站点数，用于解释“怎么只剩 CMS”。 */
    public static int hiddenCsp(String lineUrl) {
        Integer n = HIDDEN_CSP.get(lineUrl);
        return n == null ? 0 : n;
    }

    // ---------------- 缓存文件 ----------------

    private static File linesFile(Context c) {
        return new File(c.getCacheDir(), LINES_FILE);
    }

    private static File sitesFile(Context c, String lineUrl) {
        return new File(c.getCacheDir(), SITES_PREFIX + Util.md5(lineUrl) + ".json");
    }

    private static long readLinesTime(Context c) {
        try {
            JSONObject o = new JSONObject(readText(linesFile(c)));
            return o.optLong("time", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private static List<Line> readLines(Context c, long[] timeOut) {
        try {
            JSONObject root = new JSONObject(readText(linesFile(c)));
            if (root.optInt("schema", 0) < SCHEMA) return null;
            // 远程配置里的接口顺序变了，缓存里的顺序就不算数了，立即按新顺序重排
            if (!orderStamp().equals(root.optString("order", ""))) return null;
            JSONArray arr = root.optJSONArray("lines");
            if (arr == null) return null;
            List<Line> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String url = o.optString("url");
                if (url.isEmpty()) continue;
                out.add(new Line(o.optString("name", "线路" + (i + 1)), url,
                        o.optBoolean("web", false)));
            }
            if (timeOut != null) timeOut[0] = root.optLong("time", 0);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** 接口顺序的指纹：远程配置改过排序，本地线路缓存就作废。 */
    private static String orderStamp() {
        return Util.md5(BuiltinConfig.orderKey());
    }

    private static void saveLines(Context c, List<Line> lines) {
        try {
            JSONObject root = new JSONObject();
            root.put("schema", SCHEMA);
            root.put("time", System.currentTimeMillis());
            root.put("order", orderStamp());
            JSONArray arr = new JSONArray();
            for (Line l : lines) {
                JSONObject o = new JSONObject();
                o.put("name", l.name);
                o.put("url", l.url);
                o.put("web", l.web);
                arr.put(o);
            }
            root.put("lines", arr);
            writeText(linesFile(c), root.toString());
        } catch (Exception ignored) {
        }
    }

    private static long readSitesTime(Context c, String lineUrl) {
        try {
            JSONObject o = new JSONObject(readText(sitesFile(c, lineUrl)));
            return o.optLong("time", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private static List<VodSite> readSites(Context c, String lineUrl, long[] timeOut) {
        try {
            JSONObject root = new JSONObject(readText(sitesFile(c, lineUrl)));
            if (root.optInt("schema", 0) < SCHEMA) return null;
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
            if (timeOut != null) timeOut[0] = root.optLong("time", 0);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static void saveSites(Context c, String lineUrl, List<VodSite> sites) {
        try {
            JSONObject root = new JSONObject();
            root.put("schema", SCHEMA);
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
            writeText(sitesFile(c, lineUrl), root.toString());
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

    private static void writeText(File f, String text) {
        try {
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(text.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                if (f.exists()) f.delete();
                //noinspection ResultOfMethodCallIgnored
                tmp.renameTo(f);
            }
        } catch (Exception ignored) {
        }
    }

    public static void clear(Context c) {
        linesMemory = null;
        linesTime = 0;
        sitesMemory.clear();
        sitesTime.clear();
        File dir = c.getCacheDir();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.startsWith(SITES_PREFIX) || n.equals(LINES_FILE)) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
    }

    public static void clearSites(Context c, String lineUrl) {
        if (lineUrl == null) return;
        sitesMemory.remove(lineUrl);
        sitesTime.remove(lineUrl);
        //noinspection ResultOfMethodCallIgnored
        sitesFile(c, lineUrl).delete();
    }
}
