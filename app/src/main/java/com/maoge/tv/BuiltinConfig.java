package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 内置接口远程配置：启动时从 mgcftvjh 仓库根目录拉取一次，
 * 成功则写入本地缓存，下次启动即便网络失败也继续沿用，做到不升级版本也能换源。
 * 拉取线路与检查更新一致（多镜像加速竞速）。
 *
 * 文档格式（每行一条，键=值，# 或 // 开头为注释）：
 *   live=名称|https://...   # 内置直播源，可写多条，名称与地址用 | 分隔（省略名称则只写地址）
 *   vod=https://...         # 内置点播聚合/仓库源地址
 *   live_script=https://... # 内置直播脚本
 *   vod_script=https://...  # 内置点播脚本
 */
final class BuiltinConfig {

    private static final String TAG = "BuiltinConfig";
    private static final String RAW = Obf.d(
            "JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiEqOGcaBQEdW0kwAxc9WREOPyIyJQxaVVNSXXwIAiJdVkM4LjgiSlweRk5a");
    private static final String SP = "builtin_cfg";

    /** 一条内置直播源：名称 + 地址。 */
    static final class LiveSource {
        final String name;
        final String url;

        LiveSource(String name, String url) {
            this.name = name == null ? "" : name;
            this.url = url;
        }
    }

    private static volatile boolean loading;
    // 内置直播源列表（整体替换，读写线程安全），缓存里按行存成 名称|地址。
    private static volatile List<LiveSource> lives = new ArrayList<>();
    private static String vod = "";
    private static String liveScript = "";
    private static String vodScript = "";

    private BuiltinConfig() {
    }

    /** 兼容旧调用：返回第一个内置直播源地址，没有则空串。 */
    static String live() {
        List<LiveSource> l = lives;
        return l.isEmpty() ? "" : l.get(0).url;
    }

    /** 全部内置直播源地址（保持配置里的先后顺序）。 */
    static List<String> liveUrls() {
        List<String> out = new ArrayList<>();
        for (LiveSource s : lives) out.add(s.url);
        return out;
    }

    /** 内置直播源的自定义名称；未命名或非内置源返回空串。 */
    static String liveName(String url) {
        if (url == null) return "";
        String s = url.trim();
        for (LiveSource it : lives) {
            if (it.url.equals(s)) return it.name;
        }
        return "";
    }

    static String vod() {
        return vod;
    }

    static String liveScript() {
        return liveScript;
    }

    static String vodScript() {
        return vodScript;
    }

    /** 拉取远程配置；已加载过则直接返回。失败时保留上次成功的缓存。 */
    static void load(final Context context) {
        final Context app = context.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        // 远程配置是明文，本地缓存一律按密文保存，读出来再解封
        lives = parseLives(Obf.unseal(sp.getString("live", "")));
        vod = Obf.unseal(sp.getString("vod", ""));
        liveScript = Obf.unseal(sp.getString("live_script", ""));
        vodScript = Obf.unseal(sp.getString("vod_script", ""));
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
        String v = vod, ls = liveScript, vs = vodScript;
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
                    // 直播源可多条，逐行累积，不去重（允许同名不同源）
                    LiveSource src = parseLiveLine(val);
                    if (src != null) {
                        newLives.add(src);
                        any = true;
                    }
                    break;
                }
                case "vod":
                case "点播":
                    v = val;
                    any = true;
                    break;
                case "live_script":
                case "直播脚本":
                    ls = val;
                    any = true;
                    break;
                case "vod_script":
                case "点播脚本":
                    vs = val;
                    any = true;
                    break;
                default:
                    break;
            }
        }
        if (!any) return false;
        lives = newLives;
        vod = v;
        liveScript = ls;
        vodScript = vs;
        app.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString("live", Obf.seal(joinLives(newLives)))
                .putString("vod", Obf.seal(v))
                .putString("live_script", Obf.seal(ls))
                .putString("vod_script", Obf.seal(vs))
                .apply();
        return true;
    }

    /** 解析一行直播源：支持 名称|地址、名称｜地址、纯地址。 */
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

    private static String joinLives(List<LiveSource> list) {
        StringBuilder sb = new StringBuilder();
        for (LiveSource s : list) {
            if (sb.length() > 0) sb.append('\n');
            if (s.name.isEmpty()) sb.append(s.url);
            else sb.append(s.name).append('|').append(s.url);
        }
        return sb.toString();
    }
}
