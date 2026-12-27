package com.maoge.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 直播源仓库：内置、点播配置 lives、JS/PY 脚本分类下的每个接口都独立加载，
 * 不跨接口聚合同名频道；接口内部仍保留同名频道的多线路。
 */
public final class LiveRepository {

    public interface Callback {
        void onResult(List<LiveGroup> groups, String error);
    }

    private LiveRepository() {
    }

    /** 接口数量：每个设置项都是一个独立节目源。 */
    public static int sourceCount(Context context, String mode) {
        if (IptvServer.MODE.equals(mode)) return 1;
        if (Prefs.LIVE_MODE_CONFIG.equals(mode)) return 1;
        return sourceUrls(context.getApplicationContext(), mode).size();
    }

    public static int clampSourceIndex(Context context, String mode, int index) {
        int count = sourceCount(context, mode);
        if (count == 0) return 0;
        return Math.min(Math.max(0, index), count - 1);
    }

    /** 优先展示用户给接口起的名称；未命名则回退到 直播自定义N/脚本N/内置N。 */
    public static String sourceLabel(Context context, String mode, int index) {
        if (IptvServer.MODE.equals(mode)) return IptvServer.LABEL;
        if (Prefs.LIVE_MODE_CONFIG.equals(mode)) return "点播配置源";
        String url = urlAt(context, mode, index);
        if (url != null && !url.isEmpty()) {
            String name = Prefs.sourceName(context, slotOf(mode), url);
            if (name != null && !name.isEmpty()) return name;
        }
        return defaultLabel(context, mode, index);
    }

    /** 直播源 / 脚本类型对应的接口类型，名称按类型分开保存。 */
    private static String slotOf(String mode) {
        return Prefs.LIVE_MODE_SCRIPT.equals(mode) ? Prefs.SLOT_LIVE_SCRIPT : Prefs.SLOT_LIVE;
    }

    /** 某个位置上的接口地址；设置页选择默认接口时用。 */
    public static String sourceUrl(Context context, String mode, int index) {
        return urlAt(context.getApplicationContext(), mode, index);
    }

    /** 每次进入直播的默认源：茂哥直播；没有则退回第一个内置源。 */
    public static int defaultLiveIndex(Context context) {
        Context app = context.getApplicationContext();
        List<String> urls = Prefs.liveUrls(app);
        for (int i = 0; i < urls.size(); i++) {
            String name = Prefs.sourceName(app, Prefs.SLOT_LIVE, urls.get(i));
            if (name != null && name.contains("茂哥直播")) return i;
        }
        int i = urls.indexOf(BuiltinConfig.remoteLive());
        return i < 0 ? 0 : i;
    }

    /** 直播源顺序里的一个条目：模式（内置 / 脚本）与对应列表下标。 */
    static final class SourceRef {
        final String mode;
        final int index;

        SourceRef(String mode, int index) {
            this.mode = mode;
            this.index = index;
        }
    }

    /**
     * 直播源显示顺序：内置直播源（茂哥直播在最前，聚合直播紧跟其后）→ 自定义直播源 →
     * 脚本源（内置 + 自定义）→ WebViewTV 网页源 → 点播配置源（质量更差，放最后）。
     */
    static List<SourceRef> orderedSources(Context context) {
        Context app = context.getApplicationContext();
        List<String> lives = Prefs.liveUrls(app);
        List<String> scripts = Prefs.liveScripts(app);
        java.util.Set<String> builtinLives = new java.util.HashSet<>(BuiltinConfig.liveUrls());
        java.util.Set<String> builtinScripts =
                new java.util.HashSet<>(BuiltinConfig.liveScriptUrls());
        List<SourceRef> out = new ArrayList<>();

        // 1. 内置直播源（茂哥直播保持原位置；WebViewTV 网页源留到最后）
        int maogePos = -1;
        for (int i = 0; i < lives.size(); i++) {
            String url = lives.get(i);
            if (!builtinLives.contains(url) || isWebViewTv(app, url)) continue;
            out.add(new SourceRef(Prefs.LIVE_MODE_BUILTIN, i));
            if (maogePos < 0 && isMaogeLive(app, url)) maogePos = out.size();
        }
        // 2. 聚合直播紧跟在茂哥直播下面；找不到茂哥直播时放在内置源之后
        out.add(maogePos < 0 ? out.size() : maogePos, new SourceRef(IptvServer.MODE, 0));
        // 3. 自定义直播源
        for (int i = 0; i < lives.size(); i++) {
            if (!builtinLives.contains(lives.get(i))) {
                out.add(new SourceRef(Prefs.LIVE_MODE_BUILTIN, i));
            }
        }
        // 4. 脚本源：内置脚本 → 自定义脚本
        for (int i = 0; i < scripts.size(); i++) {
            if (builtinScripts.contains(scripts.get(i))) {
                out.add(new SourceRef(Prefs.LIVE_MODE_SCRIPT, i));
            }
        }
        for (int i = 0; i < scripts.size(); i++) {
            if (!builtinScripts.contains(scripts.get(i))) {
                out.add(new SourceRef(Prefs.LIVE_MODE_SCRIPT, i));
            }
        }
        // 5. WebViewTV 网页直播源最不稳定、部分设备不支持，排在靠后
        for (int i = 0; i < lives.size(); i++) {
            String url = lives.get(i);
            if (builtinLives.contains(url) && isWebViewTv(app, url)) {
                out.add(new SourceRef(Prefs.LIVE_MODE_BUILTIN, i));
            }
        }
        // 6. 点播配置里自带的直播频道：质量更差，单独作为一条直播源放到最后
        out.add(new SourceRef(Prefs.LIVE_MODE_CONFIG, 0));
        return out;
    }

    private static boolean isMaogeLive(Context app, String url) {
        if (url == null) return false;
        if (url.equals(BuiltinConfig.remoteLive())) return true;
        String name = Prefs.sourceName(app, Prefs.SLOT_LIVE, url);
        return name != null && name.contains("茂哥直播");
    }

    private static boolean isWebViewTv(Context app, String url) {
        String name = Prefs.sourceName(app, Prefs.SLOT_LIVE, url);
        return name != null && name.toLowerCase(java.util.Locale.US).contains("webviewtv");
    }

    private static String defaultLabel(Context context, String mode, int index) {
        if (IptvServer.MODE.equals(mode)) return IptvServer.LABEL;
        // 自定义接口未命名时按“直播自定义N”显示，内置源保持原有命名
        String custom = Prefs.customLabel(context, urlAt(context, mode, index), true);
        if (!custom.isEmpty()) return custom;
        if (Prefs.LIVE_MODE_SCRIPT.equals(mode)) return "脚本" + (index + 1);
        return "内置" + (index + 1);
    }

    private static String urlAt(Context context, String mode, int index) {
        if (IptvServer.MODE.equals(mode)) return IptvServer.MODE;
        List<String> urls = sourceUrls(context.getApplicationContext(), mode);
        if (index < 0 || index >= urls.size()) return null;
        return urls.get(index);
    }
    /** 每次只加载选中的一个接口，不把不同接口的频道合并到一起。 */
    public static void load(Context context, String mode, int index, Callback cb) {
        final Context app = context.getApplicationContext();
        final String m = (mode == null || mode.isEmpty()) ? Prefs.LIVE_MODE_BUILTIN : mode;
        new Thread(() -> {
            List<String> urls = sourceUrls(app, m);
            int selected = clampSourceIndex(app, m, index);
            // 新装设备还没有内置配置缓存：先等首次远程配置（最多几秒），免得误报没有接口
            if (urls.isEmpty() && (Prefs.LIVE_MODE_BUILTIN.equals(m) || Prefs.LIVE_MODE_SCRIPT.equals(m))) {
                BuiltinConfig.awaitFirstLoad(2500L);
                urls = sourceUrls(app, m);
                selected = clampSourceIndex(app, m, index);
            }
            List<LiveGroup> all = new ArrayList<>();
            String error = null;
            try {
                if (IptvServer.MODE.equals(m)) {
                    all.addAll(IptvServer.loadGroups(app));
                } else if (Prefs.LIVE_MODE_CONFIG.equals(m)) {
                    // 点播配置里自带的直播频道：独立成源，按接口/分组单独显示
                    all.addAll(configLiveGroups(app));
                    if (all.isEmpty()) error = "点播配置里没有直播源";
                } else if (urls.isEmpty()) {
                    error = "没有可用的直播接口";
                } else if (Prefs.LIVE_MODE_SCRIPT.equals(m)) {
                    error = loadOneScript(app, urls.get(selected), all);
                } else {
                    error = loadBuiltin(app, urls.get(selected), all);
                }
            } catch (Exception e) {
                error = rootMessage(e);
            }
            if (all.isEmpty()) {
                cb.onResult(all, error == null ? "直播源为空" : error);
            } else {
                cb.onResult(all, null);
            }
        }, "live-loader").start();
    }

    /** 点播接口里内置的直播频道：每个接口、每个分组各自成组，不再合并成一组“点播配置源”。 */
    private static List<LiveGroup> configLiveGroups(Context app) {
        List<String> urls = Prefs.vodUrls(app);
        if (urls.isEmpty()) return new ArrayList<>();
        StringBuilder cacheKey = new StringBuilder();
        for (int i = 0; i < urls.size(); i++) {
            String url = urls.get(i);
            if (url == null || url.trim().isEmpty()) continue;
            cacheKey.append(vodSourceName(app, url.trim(), i)).append('|')
                    .append(url.trim()).append('\n');
        }
        String key = cacheKey.toString();
        if (key.equals(configLiveKey) && configLiveCache != null) return configLiveCache;
        List<LiveGroup> out = new ArrayList<>();
        boolean multiple = urls.size() > 1;
        for (int i = 0; i < urls.size(); i++) {
            String url = urls.get(i);
            if (url == null || url.trim().isEmpty()) continue;
            String source = vodSourceName(app, url.trim(), i);
            try {
                String text = Net.getSmartQuick(url.trim());
                List<LiveGroup> parsed = ConfigLives.parse(app, url.trim(), text);
                for (LiveGroup g : parsed) {
                    if (g == null || VodFilter.isAdult(g.name)) continue;
                    String groupName = multiple
                            ? source + " · " + (g.name.isEmpty() ? "直播" : g.name) : g.name;
                    if (groupName.isEmpty()) groupName = source;
                    LiveGroup group = new LiveGroup(groupName);
                    java.util.Set<String> seen = new java.util.HashSet<>();
                    for (Channel c : g.channels) {
                        if (c == null || VodFilter.isAdult(c.name)) continue;
                        if (!seen.add(c.key())) continue;
                        Channel copy = new Channel(c.name, group.name);
                        copy.urls.addAll(c.urls);
                        copy.web = c.web;
                        copy.logo = c.logo;
                        group.channels.add(copy);
                    }
                    if (!group.channels.isEmpty()) out.add(group);
                }
            } catch (Exception ignored) {
            }
        }
        configLiveKey = key;
        configLiveCache = out;
        return out;
    }

    /** 点播接口在直播源里的显示名：自定义名称 → 内置名称 → 点播配置N。 */
    private static String vodSourceName(Context app, String url, int index) {
        String name = Prefs.sourceName(app, Prefs.SLOT_VOD, url);
        if (name == null || name.isEmpty()) name = BuiltinConfig.vodName(url);
        if (name == null || name.isEmpty()) name = "点播配置" + (index + 1);
        return name;
    }

    private static String configLiveKey = "";
    private static List<LiveGroup> configLiveCache;

    private static List<String> sourceUrls(Context app, String mode) {
        if (IptvServer.MODE.equals(mode)) {
            return java.util.Collections.singletonList(IptvServer.MODE);
        }
        if (Prefs.LIVE_MODE_CONFIG.equals(mode)) {
            return java.util.Collections.singletonList(Prefs.LIVE_MODE_CONFIG);
        }
        if (Prefs.LIVE_MODE_SCRIPT.equals(mode)) return Prefs.liveScripts(app);
        return Prefs.liveUrls(app);
    }

    /**
     * 解析后的通用整理：仅 JSON 频道表（如 WebViewTV频道）里出现网页地址时标记为网页直播，
     * 起播交给 WebView。m3u / txt 源的线路顺序保持源文件原样（测速软件已提前排好），
     * 不做任何重排，也不把无扩展名直链误判成网页。
     */
    private static List<LiveGroup> prepareParsed(List<LiveGroup> parsed, boolean jsonDoc) {
        if (!jsonDoc) return parsed;
        for (LiveGroup group : parsed) {
            for (Channel channel : group.channels) {
                for (String url : channel.urls) {
                    if (!WebPage.isMediaUrl(url)) {
                        channel.web = true;
                        break;
                    }
                }
            }
        }
        return parsed;
    }

    /** 频道表是否是 JSON 文档。 */
    private static boolean isJsonDoc(String text) {
        if (text == null) return false;
        String s = text.trim();
        return s.startsWith("[") || s.startsWith("{");
    }

    /** 内置直播分类中的一个接口；央视直播页会解析成频道墙，其它网页按“网页直播”处理。 */
    private static String loadBuiltin(Context app, String url, List<LiveGroup> all) {
        try {
            String text = Net.getSmart(url);
            if (CctvLive.isLivePage(url)) {
                List<LiveGroup> groups = CctvLive.parse(text);
                if (!groups.isEmpty()) {
                    merge(all, groups);
                    return null;
                }
            }
            if (WebPage.isPage(text)) {
                all.add(webGroup(app, url));
                return null;
            }
            merge(all, prepareParsed(LiveParser.parse(text, url), isJsonDoc(text)));
            return null;
        } catch (Exception e) {
            // 网页可能有防抓取/需要 JS，直连失败时只要地址形态像网页就交给 WebView 打开
            if (WebPage.looksLikeUrl(url)) {
                all.add(webGroup(app, url));
                return null;
            }
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /**
     * 接口地址本身就是网页（如 https://tv.cctv.com/live/）：不再按频道列表解析，
     * 而是生成一个可直接全屏打开的网页频道，名称沿用接口名。
     */
    private static LiveGroup webGroup(Context app, String url) {
        String name = WebPage.name(app, Prefs.SLOT_LIVE, url, "网页直播");
        LiveGroup g = new LiveGroup("网页直播");
        Channel c = new Channel(name, "网页直播");
        c.web = true;
        c.addUrl(url);
        g.channels.add(c);
        return g;
    }

    private static String loadOneScript(Context app, String script, List<LiveGroup> all) {
        String firstError = null;
        String code = null;
        try {
            code = Net.getSmart(script);
        } catch (Exception e) {
            firstError = rootMessage(e);
        }
        if (code != null && NanoHost.isPlugin(code)) {
            try {
                List<LiveGroup> groups = NanoHost.load(app, script, code);
                merge(all, groups);
                if (!all.isEmpty()) return null;
                firstError = "nanoTV 插件没有返回频道";
            } catch (Exception e) {
                firstError = "nanoTV 插件 " + rootMessage(e);
            }
        } else {
            try {
                String text = LiveScript.fetch(app, script);
                if (text != null && !text.trim().isEmpty()) {
                    merge(all, LiveParser.parse(text, script));
                }
            } catch (Exception e) {
                firstError = rootMessage(e);
            }
            if (!all.isEmpty()) return null;
        }

        try {
            String text = ServerLive.fetch(app, script);
            if (text != null && !text.trim().isEmpty()) {
                merge(all, LiveParser.parse(text, script));
            }
        } catch (Exception e) {
            String second = "本地服务 " + rootMessage(e);
            return firstError == null ? second : firstError + "；" + second;
        }
        return all.isEmpty() ? "直播脚本没有返回频道" : null;
    }

    static void merge(List<LiveGroup> all, List<LiveGroup> parsed) {
        if (parsed == null) return;
        LinkedHashMap<String, LiveGroup> map = new LinkedHashMap<>();
        for (LiveGroup g : all) map.put(g.name, g);
        for (LiveGroup g : parsed) {
            if (g == null || VodFilter.isAdult(g.name)) continue;
            LiveGroup target = map.get(g.name);
            if (target == null) {
                target = new LiveGroup(g.name);
                map.put(g.name, target);
                all.add(target);
            }
            for (Channel c : g.channels) {
                if (c == null || VodFilter.isAdult(c.name)) continue;
                Channel exist = null;
                for (Channel t : target.channels) {
                    if (t.name.equals(c.name)) {
                        exist = t;
                        break;
                    }
                }
                if (exist == null) {
                    target.channels.add(c);
                } else {
                    for (String u : c.urls) exist.addUrl(u);
                    if (exist.logo == null) exist.logo = c.logo;
                }
            }
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
