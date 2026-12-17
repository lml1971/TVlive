package com.maoge.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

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

    public static void load(Context context, Callback cb) {
        load(context, Prefs.liveMode(context), cb);
    }

    public static void load(Context context, String mode, Callback cb) {
        load(context, mode, Prefs.liveSourceIndex(context, mode), cb);
    }

    /** 接口数量：每个设置项都是一个独立节目源。 */
    public static int sourceCount(Context context, String mode) {
        return sourceUrls(context.getApplicationContext(), mode).size();
    }

    public static int clampSourceIndex(Context context, String mode, int index) {
        int count = sourceCount(context, mode);
        if (count == 0) return 0;
        return Math.min(Math.max(0, index), count - 1);
    }

    public static boolean isCustomSource(Context context, String mode, int index) {
        return Prefs.isCustomLiveSource(context, mode, urlAt(context, mode, index));
    }

    public static String sourceLabel(String mode, int index) {
        return defaultLabel(mode, index);
    }

    /** 优先展示用户给接口起的名称；未命名则回退到 脚本1/内置1/配置1… */
    public static String sourceLabel(Context context, String mode, int index) {
        String url = urlAt(context, mode, index);
        if (url != null && !url.isEmpty()) {
            String name = Prefs.sourceName(context, url);
            if (name != null && !name.isEmpty()) return name;
        }
        return defaultLabel(mode, index);
    }

    private static String defaultLabel(String mode, int index) {
        if (Prefs.LIVE_MODE_SCRIPT.equals(mode)) return "脚本" + (index + 1);
        if (Prefs.LIVE_MODE_CONFIG.equals(mode)) return "配置" + (index + 1);
        return "内置" + (index + 1);
    }

    private static String urlAt(Context context, String mode, int index) {
        List<String> urls = sourceUrls(context.getApplicationContext(), mode);
        if (index < 0 || index >= urls.size()) return null;
        return urls.get(index);
    }

    /** 每次只加载选中的一个接口，不把不同接口的频道合并到一起。 */
    public static void load(Context context, String mode, int index, Callback cb) {
        final Context app = context.getApplicationContext();
        final String m = (mode == null || mode.isEmpty()) ? Prefs.LIVE_MODE_BUILTIN : mode;
        final List<String> urls = sourceUrls(app, m);
        final int selected = clampSourceIndex(app, m, index);
        new Thread(() -> {
            List<LiveGroup> all = new ArrayList<>();
            String error = null;
            try {
                if (urls.isEmpty()) {
                    error = "没有可用的直播接口";
                } else if (Prefs.LIVE_MODE_CONFIG.equals(m)) {
                    error = loadConfig(app, urls.get(selected), all);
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

    private static List<String> sourceUrls(Context app, String mode) {
        if (Prefs.LIVE_MODE_SCRIPT.equals(mode)) return Prefs.liveScripts(app);
        if (Prefs.LIVE_MODE_CONFIG.equals(mode)) return configUrls(app);
        return Prefs.liveUrls(app);
    }

    private static List<String> configUrls(Context app) {
        List<String> urls = new ArrayList<>();
        String last = Prefs.lastVodLine(app);
        if (last != null && !last.trim().isEmpty()) urls.add(last.trim());
        for (String u : Prefs.vodUrls(app)) {
            if (u != null && !u.trim().isEmpty() && !urls.contains(u.trim())) urls.add(u.trim());
        }
        return urls;
    }

    /** 内置直播分类中的一个接口；接口地址直接是网页时按“网页直播”处理。 */
    private static String loadBuiltin(Context app, String url, List<LiveGroup> all) {
        try {
            String text = Net.getSmart(url);
            if (isWebPage(text)) {
                all.add(webGroup(app, url));
                return null;
            }
            merge(all, LiveParser.parse(text, url));
            return null;
        } catch (Exception e) {
            // 网页可能有防抓取/需要 JS，直连失败时只要地址形态像网页就交给 WebView 打开
            if (looksLikeWebUrl(url)) {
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
        String name = Prefs.sourceName(app, url);
        if (name == null || name.trim().isEmpty()) {
            try {
                java.net.URI u = new java.net.URI(url);
                name = u.getHost();
            } catch (Exception ignored) {
            }
        }
        if (name == null || name.trim().isEmpty()) name = "网页直播";
        name = name.trim();
        LiveGroup g = new LiveGroup("网页直播");
        Channel c = new Channel(name, "网页直播");
        c.web = true;
        c.addUrl(url);
        g.channels.add(c);
        return g;
    }

    /** 判断接口返回的是网页而不是频道列表：排除 m3u8 / XML 播放列表。 */
    private static boolean isWebPage(String text) {
        if (text == null) return false;
        String s = text.trim();
        if (s.startsWith("\uFEFF")) s = s.substring(1).trim();
        if (s.isEmpty()) return false;
        if (s.length() > 1024) s = s.substring(0, 1024);
        String low = s.toLowerCase(Locale.US);
        if (low.startsWith("<?xml") || low.startsWith("#extm3u")) return false;
        return low.startsWith("<!doctype html") || low.startsWith("<html")
                || low.contains("<head") || low.contains("<body");
    }

    /** 地址形态像网页：.html/.htm/.shtml 或目录形式（以 / 结尾）。 */
    private static boolean looksLikeWebUrl(String url) {
        if (url == null) return false;
        String low = url.trim().toLowerCase(Locale.US);
        int cut = low.indexOf('?');
        if (cut > 0) low = low.substring(0, cut);
        cut = low.indexOf('#');
        if (cut > 0) low = low.substring(0, cut);
        return low.endsWith(".html") || low.endsWith(".htm")
                || low.endsWith(".shtml") || low.endsWith("/");
    }

    /** 点播配置分类中的一个接口。 */
    private static String loadConfig(Context app, String url, List<LiveGroup> all) {
        try {
            String text = Net.getSmartQuick(url);
            merge(all, ConfigLives.parse(app, url, text));
            return all.isEmpty() ? "点播配置里没有可用的直播源" : null;
        } catch (Exception e) {
            return "配置直播加载失败：" + rootMessage(e);
        }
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
