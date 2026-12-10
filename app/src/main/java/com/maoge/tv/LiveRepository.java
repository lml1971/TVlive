package com.maoge.tv;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

public final class LiveRepository {

    public interface Callback {
        void onResult(List<LiveGroup> groups, String error);
    }

    private LiveRepository() {
    }

    public static void load(Context context, Callback cb) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            List<LiveGroup> all = new ArrayList<>();
            StringBuilder err = new StringBuilder();

            String script = Prefs.liveScript(app);
            if (script != null && !script.isEmpty()) {
                try {
                    String text = LiveScript.fetch(app, script);
                    if (text != null && !text.trim().isEmpty()) {
                        merge(all, LiveParser.parse(text, script));
                    }
                } catch (Exception e) {
                    if (err.length() > 0) err.append("；");
                    err.append("直播脚本 ").append(e.getMessage());
                }
            }

            List<String> urls = new ArrayList<>();
            urls.add(Prefs.liveUrl(app));
            urls.addAll(Prefs.extraLives(app));

            for (String url : urls) {
                if (url == null || url.trim().isEmpty()) continue;
                try {
                    String text = Net.getSmart(url.trim());
                    List<LiveGroup> parsed = LiveParser.parse(text, url.trim());
                    merge(all, parsed);
                } catch (Exception e) {
                    if (err.length() > 0) err.append("；");
                    err.append(e.getClass().getSimpleName()).append(": ").append(e.getMessage());
                }
            }
            if (all.isEmpty()) {
                cb.onResult(all, err.length() == 0 ? "直播源为空" : err.toString());
            } else {
                cb.onResult(all, null);
            }
        }, "live-loader").start();
    }

    private static void merge(List<LiveGroup> all, List<LiveGroup> parsed) {
        if (parsed == null) return;
        LinkedHashMap<String, LiveGroup> map = new LinkedHashMap<>();
        for (LiveGroup g : all) map.put(g.name, g);
        for (LiveGroup g : parsed) {
            LiveGroup target = map.get(g.name);
            if (target == null) {
                target = new LiveGroup(g.name);
                map.put(g.name, target);
                all.add(target);
            }
            for (Channel c : g.channels) {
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
}
