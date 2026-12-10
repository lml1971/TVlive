package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 解析点播配置里的 lives：外链直接抓取，脚本执行后取频道。
 * 多仓配置会继续读取子配置的 lives；外链并行抓取，并带整体时间预算，
 * 避免个别脚本/外链卡住导致直播源一直加载不出来。
 */
public final class ConfigLives {

    private static final String TAG = "ConfigLives";
    private static final int MAX_CONFIGS = 4;
    private static final int MAX_ITEMS = 48;
    private static final long BUDGET_MS = 35000L;
    private static final long URL_BUDGET_MS = 15000L;
    private static final long SUB_BUDGET_MS = 10000L;

    private ConfigLives() {
    }

    public static List<LiveGroup> parse(Context c, String configUrl, String configText) {
        List<LiveGroup> all = new ArrayList<>();
        if (configText == null || configText.trim().isEmpty()) return all;
        JSONObject root = parseRoot(configText);
        if (root == null) return all;

        final long deadline = System.currentTimeMillis() + BUDGET_MS;
        ExecutorService pool = Executors.newFixedThreadPool(6, r -> {
            Thread t = new Thread(r, "config-live");
            t.setDaemon(true);
            return t;
        });
        try {
            List<JSONObject> items = new ArrayList<>();
            addLives(root, items);

            List<String> subs = subConfigs(root, configUrl);
            if (!subs.isEmpty()) {
                List<Future<JSONObject>> futures = new ArrayList<>();
                for (final String sub : subs) {
                    futures.add(pool.submit(() -> {
                        try {
                            return parseRoot(Net.getSmartQuick(sub));
                        } catch (Exception e) {
                            Log.w(TAG, "子配置失败 " + sub + " " + e.getMessage());
                            return null;
                        }
                    }));
                }
                long subDeadline = Math.min(deadline, System.currentTimeMillis() + SUB_BUDGET_MS);
                for (Future<JSONObject> f : futures) {
                    long remain = subDeadline - System.currentTimeMillis();
                    if (remain <= 0) {
                        f.cancel(true);
                        continue;
                    }
                    try {
                        JSONObject child = f.get(remain, TimeUnit.MILLISECONDS);
                        if (child != null) addLives(child, items);
                    } catch (Exception e) {
                        f.cancel(true);
                    }
                }
            }

            resolve(c, configUrl, items, all, deadline, pool);
        } finally {
            pool.shutdownNow();
        }
        return all;
    }

    private static JSONObject parseRoot(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            return new JSONObject(JsonUtil.unpack(text));
        } catch (Exception e) {
            return null;
        }
    }

    private static void addLives(JSONObject root, List<JSONObject> items) {
        JSONArray lives = root.optJSONArray("lives");
        if (lives == null) return;
        for (int i = 0; i < lives.length() && items.size() < MAX_ITEMS; i++) {
            JSONObject o = lives.optJSONObject(i);
            if (o != null) items.add(o);
        }
    }

    private static List<String> subConfigs(JSONObject root, String configUrl) {
        List<String> subs = new ArrayList<>();
        JSONArray urls = root.optJSONArray("urls");
        if (urls == null) return subs;
        for (int i = 0; i < urls.length() && subs.size() < MAX_CONFIGS; i++) {
            Object o = urls.opt(i);
            String sub = "";
            if (o instanceof JSONObject) {
                JSONObject j = (JSONObject) o;
                sub = JsonUtil.optString(j, "url", "api", "config");
            } else if (o instanceof String) {
                sub = ((String) o).trim();
            }
            if (sub.isEmpty()) continue;
            sub = Util.abs(configUrl, sub);
            if (sub.toLowerCase(Locale.US).startsWith("http") && !subs.contains(sub)) {
                subs.add(sub);
            }
        }
        return subs;
    }

    private static void resolve(Context c, String configUrl, List<JSONObject> items,
                                List<LiveGroup> all, long deadline, ExecutorService pool) {
        List<Future<List<LiveGroup>>> tasks = new ArrayList<>();
        List<JSONObject> scripts = new ArrayList<>();

        for (JSONObject item : items) {
            String name = item.optString("name", "").trim();
            String api = item.optString("api", "").trim();
            String url = item.optString("url", "").trim();
            int type = item.optInt("type", 0);
            try {
                if (!api.isEmpty() && isScript(api, type)) {
                    scripts.add(item);
                    continue;
                }
                String target = "";
                if (!url.isEmpty()) {
                    target = Util.abs(configUrl, url);
                } else if (!api.isEmpty() && api.toLowerCase(Locale.US).startsWith("http")) {
                    target = Util.abs(configUrl, api);
                }
                if (!target.isEmpty()) {
                    final String u = target;
                    tasks.add(pool.submit(() -> fetchUrl(u)));
                    continue;
                }
                JSONArray channels = item.optJSONArray("channels");
                if (channels != null) {
                    String text = inlineJson(name, channels);
                    LiveRepository.merge(all,
                            LiveParser.parse(LiveScript.normalize(text), configUrl));
                }
            } catch (Exception e) {
                Log.w(TAG, "live skip: " + name + " " + e);
            }
        }

        long urlDeadline = Math.min(deadline, System.currentTimeMillis() + URL_BUDGET_MS);
        for (Future<List<LiveGroup>> f : tasks) {
            long remain = urlDeadline - System.currentTimeMillis();
            if (remain <= 0) {
                f.cancel(true);
                continue;
            }
            try {
                LiveRepository.merge(all, f.get(remain, TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                f.cancel(true);
                Log.w(TAG, "外链直播超时或失败：" + e.getMessage());
            }
        }

        // 脚本类串行执行：Python 桥接使用全局模块状态，不能并发。
        for (JSONObject item : scripts) {
            if (System.currentTimeMillis() > deadline) {
                Log.w(TAG, "直播脚本预算用尽，跳过剩余脚本");
                break;
            }
            String name = item.optString("name", "").trim();
            String api = item.optString("api", "").trim();
            String url = item.optString("url", "").trim();
            String ext = extString(item.opt("ext"));
            try {
                String text = LiveScript.fetchApi(c, api, ext, url);
                if (text == null || text.trim().isEmpty()) {
                    Log.w(TAG, "live empty: " + name);
                    continue;
                }
                LiveRepository.merge(all,
                        LiveParser.parse(LiveScript.normalize(text), url.isEmpty() ? api : url));
            } catch (Exception e) {
                Log.w(TAG, "live failed: " + name + " " + e);
            }
        }
    }

    private static List<LiveGroup> fetchUrl(String url) {
        try {
            String text = Net.getSmartQuick(url);
            if (text == null || text.trim().isEmpty()) return null;
            return LiveParser.parse(LiveScript.normalize(text), url);
        } catch (Exception e) {
            Log.w(TAG, "外链失败 " + url + " " + e.getMessage());
            return null;
        }
    }

    private static boolean isScript(String api, int type) {
        String low = api.toLowerCase(Locale.US);
        if (low.contains(".py") || low.contains(".js")) return true;
        return type == 3 && (low.startsWith("http://") || low.startsWith("https://"));
    }

    private static String inlineJson(String name, JSONArray channels) {
        try {
            JSONObject g = new JSONObject();
            g.put("name", name.isEmpty() ? "默认" : name);
            g.put("channels", channels);
            JSONArray arr = new JSONArray();
            arr.put(g);
            JSONObject root = new JSONObject();
            root.put("lives", arr);
            return root.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String extString(Object ext) {
        if (ext == null) return "";
        if (ext instanceof JSONObject || ext instanceof JSONArray) return ext.toString();
        String s = String.valueOf(ext).trim();
        return "null".equals(s) ? "" : s;
    }
}
