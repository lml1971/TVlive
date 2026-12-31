package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 内置接口远程配置：启动时拉取一次，成功则写入本地缓存；
 * 下次启动即便网络失败也继续沿用，做到不升级版本也能换源。
 * 拉取线路与检查更新一致（多镜像加速竞速）。
 *
 * 文档格式（每行一条，键=值，# 或 // 开头为注释）：
 *   live=名称|https://...        # 内置直播源
 *   vod=名称|https://...         # 内置点播接口（聚合 / 仓库 / 配置）
 *   vod_web=名称|https://...     # 内置网页点播（地址本身就是网页，直接全屏打开）
 *   live_script=名称|https://... # 内置直播脚本
 *   vod_script=名称|https://...  # 内置点播脚本
 * 各类键都可以写多行，数量不限制；名称与地址用 | 或 ｜ 分隔，省略名称则只写地址。
 * 名称会显示在直播 / 点播的接口列表里，用户选中哪一个，软件就只让哪一个工作。
 */
final class BuiltinConfig {

    private static final String TAG = "BuiltinConfig";
    private static final String RAW = Obf.d(
            "JTMgJlAIHx1BRH0JDidQAFFjJDchVhxTURlcMhJMbnZPBHRycRQTF3UEExYXQCIOFjwUaAUVcxoBH1BDRz8RCiUdDVk5");
    private static final String SP = "builtin_cfg";

    /** 一条内置接口：名称 + 地址，四类内置接口共用。 */
    static final class LiveSource {
        final String name;
        final String url;

        LiveSource(String name, String url) {
            this.name = name == null ? "" : name;
            this.url = url;
        }
    }

    private static volatile boolean loading;
    // 内置接口列表（整体替换，读写线程安全），缓存里按行存成 名称|地址。
    private static volatile List<LiveSource> lives = new ArrayList<>();
    private static volatile List<LiveSource> vods = new ArrayList<>();
    private static volatile List<LiveSource> vodWebs = new ArrayList<>();
    private static volatile List<LiveSource> liveScripts = new ArrayList<>();
    private static volatile List<LiveSource> vodScripts = new ArrayList<>();

    private BuiltinConfig() {
    }

    /** 默认直播源使用茂哥直播。 */
    static String live() {
        return remoteLive();
    }

    /** 远程下发的第一个直播源（茂哥直播）；作为每次进入直播的默认源。 */
    static String remoteLive() {
        return first(lives);
    }

    /** 全部内置直播源（含远程配置里的 WebViewTV频道）。 */
    static List<String> liveUrls() {
        return urls(lives);
    }

    /** 兼容旧调用：返回第一个内置点播接口地址，没有则空串。 */
    static String vod() {
        return first(vods);
    }

    /** 全部内置点播接口地址（可无限多）。 */
    static List<String> vodUrls() {
        return urls(vods);
    }

    /** 远程配置的网页点播接口：地址本身就是网页，点播线路里直接全屏打开。 */
    static List<LiveSource> vodWebSources() {
        return vodWebs;
    }

    /** 内置点播接口的名称；未命名或非内置源返回空串。 */
    static String vodName(String url) {
        return nameOf(vods, url);
    }

    /** 兼容旧调用：返回第一个内置直播脚本地址，没有则空串。 */
    static String liveScript() {
        return first(liveScripts);
    }

    /** 全部内置直播脚本地址（可无限多）。 */
    static List<String> liveScriptUrls() {
        return urls(liveScripts);
    }

    /** 兼容旧调用：返回第一个内置点播脚本地址，没有则空串。 */
    static String vodScript() {
        return first(vodScripts);
    }

    /** 全部内置点播脚本地址（可无限多）。 */
    static List<String> vodScriptUrls() {
        return urls(vodScripts);
    }

    /** 任意一类内置接口的名称；不是内置接口返回空串。 */
    static String name(String url) {
        String n = nameOf(lives, url);
        if (!n.isEmpty()) return n;
        n = nameOf(vods, url);
        if (!n.isEmpty()) return n;
        n = nameOf(liveScripts, url);
        if (!n.isEmpty()) return n;
        return nameOf(vodScripts, url);
    }

    /** 拉取远程配置；已加载过则直接返回。失败时保留上次成功的缓存。 */
    static void load(final Context context) {
        final Context app = context.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        // 远程配置是明文，本地缓存一律按密文保存，读出来再解封
        lives = parseLives(Obf.unseal(sp.getString("live", "")));
        vods = parseLives(Obf.unseal(sp.getString("vod", "")));
        vodWebs = parseLives(Obf.unseal(sp.getString("vod_web", "")));
        liveScripts = parseLives(Obf.unseal(sp.getString("live_script", "")));
        vodScripts = parseLives(Obf.unseal(sp.getString("vod_script", "")));
        synchronized (BuiltinConfig.class) {
            if (loading) return;
            loading = true;
        }
        final long stamp = System.currentTimeMillis();
        new Thread(() -> {
            try {
                // 镜像可能返回错误页，只有能解析成配置的内容才算成功；新装设备没有缓存，
                // 一次失败就再也没有内置接口，所以这里再重试两轮。
                for (int attempt = 1; attempt <= 3; attempt++) {
                    String text = null;
                    try {
                        // 与检查更新/下载一致：多镜像加速竞速，先拿到合法内容的胜出
                        text = GhMirrors.fetchRawText(app, RAW + "?t=" + (stamp + attempt),
                                null, BuiltinConfig::isConfigText);
                    } catch (Exception e) {
                        Log.w(TAG, "builtin config fetch failed: " + e.getMessage());
                    }
                    if (apply(app, text)) return;
                    if (attempt < 3) {
                        try {
                            Thread.sleep(1500L * attempt);
                        } catch (InterruptedException ignored) {
                            return;
                        }
                    }
                }
                Log.w(TAG, "builtin config unavailable, keep cache");
            } finally {
                synchronized (BuiltinConfig.class) {
                    loading = false;
                    BuiltinConfig.class.notifyAll();
                }
            }
        }, "builtin-config").start();
    }

    /** 首次拉取还没结束（新装设备没有缓存）时最多等 millis，避免被误判成“没有接口”。 */
    static void awaitFirstLoad(long millis) {
        synchronized (BuiltinConfig.class) {
            if (!loading) return;
            try {
                BuiltinConfig.class.wait(Math.max(1, millis));
            } catch (InterruptedException ignored) {
            }
        }
    }

    /** 远程文本是否像一份接口配置：至少有一行可识别的「键=值」。 */
    private static boolean isConfigText(String raw) {
        if (raw == null) return false;
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) continue;
            int eq = s.indexOf('=');
            if (eq <= 0) continue;
            String key = s.substring(0, eq).trim().toLowerCase();
            if (!key.equals("live") && !key.equals("直播")
                    && !key.equals("vod") && !key.equals("点播")
                    && !key.equals("vod_web") && !key.equals("点播网页")
                    && !key.equals("live_script") && !key.equals("直播脚本")
                    && !key.equals("vod_script") && !key.equals("点播脚本")) {
                continue;
            }
            if (!Obf.unseal(s.substring(eq + 1)).isEmpty()) return true;
        }
        return false;
    }

    private static boolean apply(Context app, String raw) {
        if (raw == null) return false;
        String check = raw.trim();
        if (check.isEmpty() || check.startsWith("<")
                || check.toLowerCase().contains("<html")) {
            return false;
        }
        List<LiveSource> newLives = new ArrayList<>();
        List<LiveSource> newVods = new ArrayList<>();
        List<LiveSource> newVodWebs = new ArrayList<>();
        List<LiveSource> newLiveScripts = new ArrayList<>();
        List<LiveSource> newVodScripts = new ArrayList<>();
        // 文档里没写的类型沿用上次缓存，避免改一类配置把其它类清空
        boolean hasLives = false, hasVods = false, hasVodWebs = false;
        boolean hasLiveScripts = false, hasVodScripts = false;
        boolean any = false;
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) continue;
            int eq = s.indexOf('=');
            if (eq <= 0) continue;
            String key = s.substring(0, eq).trim().toLowerCase();
            // 地址可以用 enc: 前缀写成密文，运行时自动解密；写明文同样兼容
            String val = Obf.unseal(s.substring(eq + 1));
            if (val.isEmpty()) continue;
            switch (key) {
                case "live":
                case "直播": {
                    LiveSource src = parseLiveLine(val);
                    if (src != null) {
                        newLives.add(src);
                        hasLives = true;
                        any = true;
                    }
                    break;
                }
                case "vod":
                case "点播": {
                    LiveSource src = parseLiveLine(val);
                    if (src != null) {
                        newVods.add(src);
                        hasVods = true;
                        any = true;
                    }
                    break;
                }
                case "vod_web":
                case "点播网页": {
                    LiveSource src = parseLiveLine(val);
                    if (src != null) {
                        newVodWebs.add(src);
                        hasVodWebs = true;
                        any = true;
                    }
                    break;
                }
                case "live_script":
                case "直播脚本": {
                    LiveSource src = parseLiveLine(val);
                    if (src != null) {
                        newLiveScripts.add(src);
                        hasLiveScripts = true;
                        any = true;
                    }
                    break;
                }
                case "vod_script":
                case "点播脚本": {
                    LiveSource src = parseLiveLine(val);
                    if (src != null) {
                        newVodScripts.add(src);
                        hasVodScripts = true;
                        any = true;
                    }
                    break;
                }
                default:
                    break;
            }
        }
        if (!any) return false;
        if (hasLives) lives = newLives;
        if (hasVods) vods = newVods;
        if (hasVodWebs) vodWebs = newVodWebs;
        if (hasLiveScripts) liveScripts = newLiveScripts;
        if (hasVodScripts) vodScripts = newVodScripts;
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        String nextLive = Obf.seal(joinSources(lives));
        String nextVod = Obf.seal(joinSources(vods));
        String nextVodWeb = Obf.seal(joinSources(vodWebs));
        String nextLiveScript = Obf.seal(joinSources(liveScripts));
        String nextVodScript = Obf.seal(joinSources(vodScripts));
        // 远程配置内容变化时清掉点播线路 / 脚本缓存，否则新加的网页接口要等缓存过期才出现
        boolean changed = (hasLives && !nextLive.equals(sp.getString("live", "")))
                || (hasVods && !nextVod.equals(sp.getString("vod", "")))
                || (hasVodWebs && !nextVodWeb.equals(sp.getString("vod_web", "")))
                || (hasLiveScripts && !nextLiveScript.equals(sp.getString("live_script", "")))
                || (hasVodScripts && !nextVodScript.equals(sp.getString("vod_script", "")));
        sp.edit()
                .putString("live", nextLive)
                .putString("vod", nextVod)
                .putString("vod_web", nextVodWeb)
                .putString("live_script", nextLiveScript)
                .putString("vod_script", nextVodScript)
                .apply();
        if (changed) {
            VodCatalog.clear(app);
            LiveCache.clear(app);
            Prefs.clearBadSites(app);
        }
        return true;
    }

    /** 解析一行接口：支持 名称|地址、名称｜地址、纯地址。 */
    private static LiveSource parseLiveLine(String val) {
        String s = val == null ? "" : val.trim();
        if (s.isEmpty()) return null;
        String name = "";
        String url = s;
        int sep = nameSeparator(s);
        if (sep > 0) {
            name = s.substring(0, sep).trim();
            url = s.substring(sep + 1).trim();
        }
        if (url.isEmpty()) return null;
        // 名称与地址分开写时，地址仍可能是 enc: 密文
        url = Obf.unseal(url);
        if (url.isEmpty()) return null;
        return new LiveSource(name, url);
    }

    /** 名称与地址的分隔符位置：英文 | 或中文 ｜，取靠前者；-1 表示没有。 */
    private static int nameSeparator(String s) {
        int a = s.indexOf('|');
        int b = s.indexOf('｜');
        if (a < 0) return b;
        if (b < 0) return a;
        return Math.min(a, b);
    }

    private static List<LiveSource> parseLives(String raw) {
        List<LiveSource> out = new ArrayList<>();
        if (raw == null) return out;
        for (String line : raw.split("\\r?\\n")) {
            LiveSource s = parseLiveLine(line);
            if (s != null) out.add(s);
        }
        return out;
    }

    private static String joinSources(List<LiveSource> list) {
        StringBuilder sb = new StringBuilder();
        for (LiveSource s : list) {
            if (sb.length() > 0) sb.append('\n');
            if (s.name.isEmpty()) sb.append(s.url);
            else sb.append(s.name).append('|').append(s.url);
        }
        return sb.toString();
    }

    private static String first(List<LiveSource> list) {
        return list.isEmpty() ? "" : list.get(0).url;
    }

    private static List<String> urls(List<LiveSource> list) {
        List<String> out = new ArrayList<>();
        for (LiveSource s : list) out.add(s.url);
        return out;
    }

    private static String nameOf(List<LiveSource> list, String url) {
        if (url == null) return "";
        String s = url.trim();
        if (s.isEmpty()) return "";
        for (LiveSource it : list) {
            if (it.url.equals(s)) return it.name;
        }
        return "";
    }
}
