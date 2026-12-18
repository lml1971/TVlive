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

        /** 点播接口里内置的直播频道；可能晚于 onResult 到达，失败时不会调用。 */
        default void onExtra(List<LiveGroup> groups) {
        }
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
        // 点播配置里的直播源统一叫“点播配置源”，多份时带序号
        if (Prefs.LIVE_MODE_CONFIG.equals(mode)) {
            int count = sourceCount(context, mode);
            return count > 1 ? "点播配置源 " + (index + 1) : "点播配置源";
        }
        String url = urlAt(context, mode, index);
        if (url != null && !url.isEmpty()) {
            String name = Prefs.sourceName(context, url);
            if (name != null && !name.isEmpty()) return name;
        }
        return defaultLabel(mode, index);
    }

    /** 每次进入直播的默认源：远程内置（茂哥直播）；没有则退回第一个内置源。 */
    public static int defaultLiveIndex(Context context) {
        Context app = context.getApplicationContext();
        int i = Prefs.liveUrls(app).indexOf(BuiltinConfig.remoteLive());
        return i < 0 ? 0 : i;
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
                // 内置源先出画面；点播接口内置的直播频道在后台补齐后再追加
                if (Prefs.LIVE_MODE_BUILTIN.equals(m)) {
                    List<LiveGroup> extra = configLiveGroups(app);
                    if (!extra.isEmpty()) cb.onExtra(extra);
                }
            }
        }, "live-loader").start();
    }

    /** 点播接口里内置的直播频道，统一并成一组“点播配置源”。 */
    private static List<LiveGroup> configLiveGroups(Context app) {
        List<String> urls = Prefs.vodUrls(app);
        if (urls.isEmpty()) return new ArrayList<>();
        String key = urls.toString();
        if (key.equals(configLiveKey) && configLiveCache != null) return configLiveCache;
        LiveGroup group = new LiveGroup("点播配置源");
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String url : urls) {
            if (url == null || url.trim().isEmpty()) continue;
            try {
                String text = Net.getSmartQuick(url.trim());
                List<LiveGroup> parsed = ConfigLives.parse(app, url.trim(), text);
                for (LiveGroup g : parsed) {
                    if (g == null || VodFilter.isAdult(g.name)) continue;
                    for (Channel c : g.channels) {
                        if (!seen.add(c.key())) continue;
                        Channel copy = new Channel(c.name, group.name);
                        copy.urls.addAll(c.urls);
                        copy.web = c.web;
                        copy.logo = c.logo;
                        group.channels.add(copy);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        List<LiveGroup> out = new ArrayList<>();
        if (!group.channels.isEmpty()) out.add(group);
        configLiveKey = key;
        configLiveCache = out;
        return out;
    }

    private static String configLiveKey = "";
    private static List<LiveGroup> configLiveCache;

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

    /** 内置直播分类中的一个接口；央视直播页会解析成频道墙，其它网页按“网页直播”处理。 */
    private static String loadBuiltin(Context app, String url, List<LiveGroup> all) {
        final boolean snapshot = BuiltinConfig.isWebViewTvFull(url);
        try {
            // 快照源优先读本地缓存，避免开机时等待境外网络
            String text = snapshot ? BuiltinConfig.webviewTvChannels(app) : Net.getSmart(url);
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
            List<LiveGroup> parsed = LiveParser.parse(text, url);
            if (snapshot) {
                // 内置频道只保留央视、国家、卫视三个分组。
                List<LiveGroup> selected = new ArrayList<>();
                for (int i = 0; i < parsed.size() && i < 3; i++) {
                    selected.add(parsed.get(i));
                }
                parsed = selected;
                // 该源以官方网页为主，但保留少数 M3U8/FLV 等原生直链线路。
                for (LiveGroup group : parsed) {
                    for (Channel channel : group.channels) {
                        for (String source : channel.urls) {
                            if (!WebPage.isMediaUrl(source)) {
                                channel.web = true;
                                break;
                            }
                        }
                    }
                }
                // 混合频道按用户设置决定默认线路：电视上优先直链可走硬解。
                orderWebLines(app, parsed);
            }
            merge(all, parsed);
            return null;
        } catch (Exception e) {
            // 快照源不能退化成“网页直播”，否则会把 JSON 地址当成播放页打开
            if (snapshot) return rootMessage(e);
            // 网页可能有防抓取/需要 JS，直连失败时只要地址形态像网页就交给 WebView 打开
            if (WebPage.looksLikeUrl(url)) {
                all.add(webGroup(app, url));
                return null;
            }
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /** 网页与直链并存的频道，按用户偏好重排线路；纯网页或纯直链频道保持不变。 */
    private static void orderWebLines(Context app, List<LiveGroup> groups) {
        boolean preferDirect = Prefs.webPreferDirect(app);
        for (LiveGroup group : groups) {
            for (Channel channel : group.channels) {
                if (!channel.web || channel.urls.size() < 2) continue;
                List<String> media = new ArrayList<>();
                List<String> web = new ArrayList<>();
                for (String url : channel.urls) {
                    if (WebPage.isMediaUrl(url)) media.add(url);
                    else web.add(url);
                }
                if (media.isEmpty() || web.isEmpty()) continue;
                List<String> ordered = preferDirect ? media : web;
                ordered.addAll(preferDirect ? web : media);
                channel.urls.clear();
                channel.urls.addAll(ordered);
            }
        }
    }

    /**
     * 接口地址本身就是网页（如 https://tv.cctv.com/live/）：不再按频道列表解析，
     * 而是生成一个可直接全屏打开的网页频道，名称沿用接口名。
     */
    private static LiveGroup webGroup(Context app, String url) {
        String name = WebPage.name(app, url, "网页直播");
        LiveGroup g = new LiveGroup("网页直播");
        Channel c = new Channel(name, "网页直播");
        c.web = true;
        c.addUrl(url);
        g.channels.add(c);
        return g;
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
