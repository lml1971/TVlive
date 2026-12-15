package com.maoge.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * 内置接口远程配置：启动时从 mgcftvjh 仓库根目录拉取一次，
 * 成功则写入本地缓存，下次启动即便网络失败也继续沿用，做到不升级版本也能换源。
 * 拉取线路与检查更新一致（多镜像加速竞速）。
 * 文档格式（每行一条，缺省项留空则该项不可用）：
 *   live=https://...        # 内置直播接口
 *   vod=https://...         # 内置点播聚合接口
 *   live_script=https://... # 内置直播脚本
 *   vod_script=https://...  # 内置点播脚本
 */
final class BuiltinConfig {

    private static final String TAG = "BuiltinConfig";
    private static final String RAW =
            "https://raw.githubusercontent.com/lml1971/mgcftvjh/refs/heads/main/builtin.txt";
    private static final String SP = "builtin_cfg";

    private static volatile boolean loading;
    private static String live = "";
    private static String vod = "";
    private static String liveScript = "";
    private static String vodScript = "";

    private BuiltinConfig() {
    }

    static String live() {
        return live;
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
        live = sp.getString("live", "");
        vod = sp.getString("vod", "");
        liveScript = sp.getString("live_script", "");
        vodScript = sp.getString("vod_script", "");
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
        String l = live, v = vod, ls = liveScript, vs = vodScript;
        boolean any = false;
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//")) continue;
            int eq = s.indexOf('=');
            if (eq <= 0) continue;
            String key = s.substring(0, eq).trim().toLowerCase();
            String val = s.substring(eq + 1).trim();
            if (val.isEmpty()) continue;
            switch (key) {
                case "live":
                case "直播":
                    l = val;
                    any = true;
                    break;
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
        live = l;
        vod = v;
        liveScript = ls;
        vodScript = vs;
        app.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString("live", l)
                .putString("vod", v)
                .putString("live_script", ls)
                .putString("vod_script", vs)
                .apply();
        return true;
    }
}
