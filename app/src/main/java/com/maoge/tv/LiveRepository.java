package com.maoge.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 直播源仓库：内置、点播配置 lives、JS/PY 脚本三种来源互斥加载，不再混合。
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
        final Context app = context.getApplicationContext();
        final String m = (mode == null || mode.isEmpty()) ? Prefs.LIVE_MODE_BUILTIN : mode;
        new Thread(() -> {
            List<LiveGroup> all = new ArrayList<>();
            String error = null;
            try {
                if (Prefs.LIVE_MODE_CONFIG.equals(m)) {
                    error = loadConfig(app, all);
                } else if (Prefs.LIVE_MODE_SCRIPT.equals(m)) {
                    error = loadScript(app, all);
                } else {
                    error = loadBuiltin(app, all);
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

    /** 内置直播源：内置 tv.txt + 用户添加的直播接口（内置始终保留）。 */
    private static String loadBuiltin(Context app, List<LiveGroup> all) {
        StringBuilder err = new StringBuilder();
        for (String url : Prefs.liveUrls(app)) {
            if (url == null || url.trim().isEmpty()) continue;
            try {
                String text = Net.getSmart(url.trim());
                merge(all, LiveParser.parse(text, url.trim()));
            } catch (Exception e) {
                if (err.length() > 0) err.append("；");
                err.append(e.getClass().getSimpleName()).append(": ").append(e.getMessage());
            }
        }
        return err.length() == 0 ? null : err.toString();
    }

    /** 点播配置里 lives 提供的直播源（含当前点播线路与多仓子配置）。 */
    private static String loadConfig(Context app, List<LiveGroup> all) {
        StringBuilder err = new StringBuilder();
        List<String> urls = new ArrayList<>();
        String last = Prefs.lastVodLine(app);
        if (last != null && !last.isEmpty()) urls.add(last);
        for (String u : Prefs.vodUrls(app)) {
            if (!urls.contains(u)) urls.add(u);
        }
        for (String url : urls) {
            try {
                String text = Net.getSmartQuick(url);
                merge(all, ConfigLives.parse(app, url, text));
            } catch (Exception e) {
                if (err.length() > 0) err.append("；");
                err.append(rootMessage(e));
            }
        }
        if (!all.isEmpty()) return null;
        return err.length() == 0 ? "点播配置里没有可用的直播源" : "配置直播加载失败：" + err;
    }

    /** 依次尝试用户添加的 JS / PY 脚本，并把结果合并；内置脚本始终参与加载。 */
    private static String loadScript(Context app, List<LiveGroup> all) {
        String firstError = null;
        for (String script : Prefs.liveScripts(app)) {
            if (script == null || script.trim().isEmpty()) continue;
            String err = loadOneScript(app, script.trim(), all);
            if (firstError == null && err != null) firstError = err;
        }
        return all.isEmpty()
                ? (firstError == null ? "未配置直播脚本，请到设置里添加" : firstError)
                : null;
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
