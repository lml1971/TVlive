package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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
 *   live_script=名称|https://... # 内置直播脚本
 *   vod_script=名称|https://...  # 内置点播脚本
 * 四类键都可以写多行，数量不限制；名称与地址用 | 或 ｜ 分隔，省略名称则只写地址。
 * 名称会显示在直播 / 点播的接口列表里，用户选中哪一个，软件就只让哪一个工作。
 */
final class BuiltinConfig {

    private static final String TAG = "BuiltinConfig";
    private static final String RAW = Obf.d(
            "JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiEqOGcaBQEdW0kwAxc9WREOPyIyJQxaVVNSXXwIAiJdVkM4LjgiSlweRk5a");
    private static final String SP = "builtin_cfg";
    /** WebViewTV频道快照的本地缓存文件；换快照版本时改这个文件名即可。 */
    private static final String CHANNELS_CACHE = "wvt_channels_v1.json";
    // WebViewTV 公开频道快照，固定版本以避免上游变动；地址不以明文写入包内。
    private static final String WEBVIEW_TV_FULL = Obf.d(
            "JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiU/PGcaCwUCAR5iSjQuUS9IKDAAIG9bRlcZHWYHWnwDShd8djJuElMECwceawNXfgEaRSsiZzMXBAMHAhhiU1AqVlZCJSY6OEZeQx0FAGNKACNaF0ASKjU/TV5RXFIAORYMJQ==");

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
    private static volatile List<LiveSource> liveScripts = new ArrayList<>();
    private static volatile List<LiveSource> vodScripts = new ArrayList<>();

    private BuiltinConfig() {
    }

    /** 默认直播源使用茂哥直播。 */
    static String live() {
        return remoteLive();
    }

    /** 远程下发的直播源（茂哥直播）；作为每次进入直播的默认源。 */
    static String remoteLive() {
        return first(lives);
    }

    /** 内置直播源只有茂哥直播。 */
    static List<String> liveUrls() {
        return urls(lives);
    }

    static boolean isWebViewTvFull(String url) {
        return WEBVIEW_TV_FULL.equals(url == null ? "" : url.trim());
    }

    /**
     * WebViewTV频道快照：固定版本内容不会变，首次拉取后写入本地缓存，
     * 之后开机直接读缓存，不再等待网络。
     */
    static String webviewTvChannels(Context app) throws IOException {
        // 进程内只读一次盘：快照固定不变，重复进入直播直接用内存副本
        String mem = channelsMemory;
        if (mem != null) return mem;
        File f = new File(app.getFilesDir(), CHANNELS_CACHE);
        String cached = readText(f);
        // 缓存必须是完整 JSON 数组，写盘中断的半截内容一律丢弃重下
        if (cached != null && isJsonArray(cached)) {
            channelsMemory = cached;
            return cached;
        }
        // gh-proxy 排在队首，其余镜像与直连同时竞速，取最先返回的有效内容
        String text = GhMirrors.fetchRawText(app, WEBVIEW_TV_FULL,
                GhMirrors.ghProxy(WEBVIEW_TV_FULL));
        if (text == null || !isJsonArray(text)) {
            throw new IOException("WebViewTV频道下载失败");
        }
        writeText(f, text);
        channelsMemory = text;
        return text;
    }

    /** 进程内的快照文本，避免每次进入直播都读文件。 */
    private static volatile String channelsMemory;

    private static boolean isJsonArray(String text) {
        try {
            new org.json.JSONArray(text.trim());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String readText(File f) {
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
            return new String(data, 0, off, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w(TAG, "read channels cache failed: " + e.getMessage());
            return null;
        }
    }

    private static void writeText(File f, String text) {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "write channels cache failed: " + e.getMessage());
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(f)) tmp.delete();
    }

    /** 兼容旧调用：返回第一个内置点播接口地址，没有则空串。 */
    static String vod() {
        return first(vods);
    }

    /** 全部内置点播接口地址（可无限多）。 */
    static List<String> vodUrls() {
        return urls(vods);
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
        if (isWebViewTvFull(url)) return "WebViewTV频道";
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
        // 固定两路源：直播只留茂哥直播、点播只留大师兄脚本。旧缓存读出来也一并过滤，
        // 软件退出再进入不会把已移除的源带回来。
        lives = keepMaogeLive(parseLives(Obf.unseal(sp.getString("live", ""))));
        vods = new ArrayList<>();
        liveScripts = new ArrayList<>();
        vodScripts = keepDashixiong(parseLives(Obf.unseal(sp.getString("vod_script", ""))));
        synchronized (BuiltinConfig.class) {
            if (loading) return;
            loading = true;
        }
        final long stamp = System.currentTimeMillis();
        new Thread(() -> {
            try {
                // 与检查更新/下载一致：多镜像加速竞速，先拿到合法内容的胜出
                apply(app, GhMirrors.fetchRawText(app, RAW + "?t=" + stamp));
            } catch (Exception e) {
                Log.w(TAG, "builtin config fetch failed: " + e.getMessage());
            } finally {
                synchronized (BuiltinConfig.class) {
                    loading = false;
                }
            }
        }, "builtin-config").start();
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
        List<LiveSource> newLiveScripts = new ArrayList<>();
        List<LiveSource> newVodScripts = new ArrayList<>();
        // 文档里没写的类型沿用上次缓存，避免改一类配置把其它类清空
        boolean hasLives = false, hasVods = false, hasLiveScripts = false, hasVodScripts = false;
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
        // 持久化前同样只留茂哥直播与大师兄脚本，缓存里不再出现其它源
        if (hasLives) lives = keepMaogeLive(newLives);
        if (hasVods) vods = new ArrayList<>();
        if (hasLiveScripts) liveScripts = new ArrayList<>();
        if (hasVodScripts) vodScripts = keepDashixiong(newVodScripts);
        app.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString("live", Obf.seal(joinSources(lives)))
                .putString("vod", Obf.seal(joinSources(vods)))
                .putString("live_script", Obf.seal(joinSources(liveScripts)))
                .putString("vod_script", Obf.seal(joinSources(vodScripts)))
                .apply();
        return true;
    }

    /** 直播源只保留“茂哥直播”；远程改名时退回第一条，避免完全没有直播源。 */
    private static List<LiveSource> keepMaogeLive(List<LiveSource> src) {
        List<LiveSource> out = new ArrayList<>();
        LiveSource pick = null;
        for (LiveSource s : src) {
            if (s.name.contains("茂哥直播")) {
                pick = s;
                break;
            }
        }
        if (pick == null && !src.isEmpty()) pick = src.get(0);
        if (pick != null) out.add(pick);
        return out;
    }

    /** 点播源只保留“大师兄”脚本；远程改名时退回第一条。 */
    private static List<LiveSource> keepDashixiong(List<LiveSource> src) {
        List<LiveSource> out = new ArrayList<>();
        LiveSource pick = null;
        for (LiveSource s : src) {
            if (s.name.contains("大师兄")) {
                pick = s;
                break;
            }
        }
        if (pick == null && !src.isEmpty()) pick = src.get(0);
        if (pick != null) out.add(pick);
        return out;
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
