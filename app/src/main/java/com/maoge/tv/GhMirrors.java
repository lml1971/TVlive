package com.maoge.tv;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * GitHub 镜像源：检查更新与下载时并发测速所有线路，选最快可达者。
 * 线路列表与说明见设置页「GitHub 镜像源」面板（图片参考）。
 *
 * 两类线路：
 * - 前缀代理：在任意 GitHub URL（raw / api / release 资产）前拼接前缀，可用于查询和下载；
 * - raw 重写：仅把 raw.githubusercontent.com 换成 githack 系 host，只对 raw 文件有效。
 * 测速探针统一用公开发布库最新 Release 里的小文件（SHA256.txt），因此所有线路都能参与测速；
 * 查询版本清单、查询 release 和下载 APK 时只使用前缀代理 + 直连。
 */
public final class GhMirrors {

    private static final String TAG = "GhMirrors";

    public static final String HOME = Obf.d("JTMgJlAIHx1RRycNFikdGk4gaDg7TwMJBQcBBzMPIkUc");
    /**
     * 源码库已转私有，Release 改发布到公开的发布库：匿名可读，镜像也能代理，
     * 私有库的 API 与资产地址匿名一律 404，不能再用来检查更新。
     */
    private static final String RELEASES_API = Obf.d(
            "JTMgJlAIHx1XXjpLBCJHEVQvaTc5Th1CV0ZBIEoPJl9IGHp2ewJ1XllEUwMhAA8uUgpEYjUxOkZTQ1dFAT8EFy5ADQ==");
    /** 更新清单：随每次 Release 上传的小文件，走镜像即可检查更新，不受 api.github.com 限流影响。 */
    private static final String LATEST_JSON = Obf.d(
            "JTMgJlAIHx1RRycNFikdGk4gaDg7TwMJBQcBBzMPIkUcDD8iODNCQVUdREs/AAI4VgoOISYgM1BGH1ZZWT0JDCpXVk0sMzElVxxaQVlA");
    /** 测速探针：最新 Release 里稳定存在的小文件，所有前缀镜像都能代理。 */
    private static final String PROBE_FILE = Obf.d(
            "JTMgJlAIHx1RRycNFikdGk4gaDg7TwMJBQcBBzMPIkUcDD8iODNCQVUdREs/AAI4VgoOISYgM1BGH1ZZWT0JDCpXVnIFBmZjFRxESkI=");
    private static final long PROBE_TIMEOUT_MS = 10_000L;
    private static final long FETCH_TIMEOUT_MS = 12_000L;
    private static final int DIRECT_INDEX = -1;
    private static final String DIRECT_NAME = "直连";

    static final class Line {
        final String name;
        final String prefix;
        final String rewrite;

        Line(String name, String prefix, String rewrite) {
            this.name = name;
            this.prefix = prefix;
            this.rewrite = rewrite;
        }

        boolean isPrefix() {
            return prefix != null && !prefix.isEmpty();
        }

        /** 返回该线路代理后的 URL；不能代理目标时返回 null。 */
        String proxy(String url) {
            if (url == null || url.isEmpty()) return null;
            if (isPrefix()) return prefix + url;
            if (url.contains("raw.githubusercontent.com")) {
                return url.replaceFirst("raw\\.githubusercontent\\.com", rewrite);
            }
            return null;
        }
    }

    /** 顺序与设置页展示一致。 */
    static final Line[] LINES = {
            new Line("gh-proxy.org",       Obf.d("JTMgJlAIHx1RRn4VESRLAA8iNTN5"), null),
            new Line("gh-proxy.com",       Obf.d("JTMgJlAIHx1RRn4VESRLAA8uKDl5"), null),
            new Line("ghfile.geekery.cn",  Obf.d("JTMgJlAIHx1RRjUMDy4dHkQoLDEkWhxTXBk="), null),
            new Line("ghfast.top",         Obf.d("JTMgJlAIHx1RRjUEED8dDU49aA=="), null),
            new Line("gh.3w.pm",           Obf.d("JTMgJlAIHx1RRn1WFGVDFA4="), null),
            new Line("cors.isteed.cc",     Obf.d("JTMgJlAIHx1VQSEWTSJADUQoI3o1QB0="), null),
            new Line("ghproxy.net",        Obf.d("JTMgJlAIHx1RRiMXDDNKV08oM3s="), null),
            new Line("raw.githack.com",    null, "raw.githack.com"),
            new Line("rawcdn.githack.com", null, "rawcdn.githack.com"),
            new Line("githack.com",        Obf.d("JTMgJlAIHx1RRycNAihYV0IiKns="), null),
    };

    private GhMirrors() {
    }

    public static String[] names() {
        String[] out = new String[LINES.length];
        for (int i = 0; i < LINES.length; i++) out[i] = LINES[i].name;
        return out;
    }

    public interface Callback {
        /** bestIdx: -1 直连最快；-2 全部不可达；>=0 为 LINES 下标。 */
        void onDone(String text, int bestIdx);
    }

    /** 并发测速所有线路（含直连），选最快可达者，缓存并回调结果文案。 */
    public static void speedTest(Context ctx, Callback cb) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            List<int[]> ok = new ArrayList<>(); // [idx, latencyMs]
            ExecutorService pool = Executors.newFixedThreadPool(LINES.length + 1);
            try {
                CompletionService<long[]> cs = new ExecutorCompletionService<>(pool);
                int total = 0;
                for (int i = 0; i < LINES.length; i++) {
                    String u = LINES[i].proxy(PROBE_FILE);
                    if (u == null) continue;
                    final int idx = i;
                    final String url = u;
                    cs.submit(() -> new long[]{idx, probe(url)});
                    total++;
                }
                cs.submit(() -> new long[]{DIRECT_INDEX, probe(PROBE_FILE)});
                total++;
                long deadline = System.currentTimeMillis() + PROBE_TIMEOUT_MS;
                for (int i = 0; i < total; i++) {
                    long remain = deadline - System.currentTimeMillis();
                    if (remain <= 0) break;
                    Future<long[]> f = cs.poll(remain, TimeUnit.MILLISECONDS);
                    if (f == null) break;
                    long[] r = f.get();
                    if (r[1] > 0) ok.add(new int[]{(int) r[0], (int) r[1]});
                }
            } catch (Exception e) {
                Log.w(TAG, "speed test failed: " + e.getMessage());
            } finally {
                pool.shutdownNow();
            }
            int bestIdx = -2;
            int bestLat = Integer.MAX_VALUE;
            int bestPrefixIdx = -2;
            int bestPrefixLat = Integer.MAX_VALUE;
            for (int[] r : ok) {
                if (r[1] < bestLat) {
                    bestLat = r[1];
                    bestIdx = r[0];
                }
                if (r[0] >= 0 && LINES[r[0]].isPrefix() && r[1] < bestPrefixLat) {
                    bestPrefixLat = r[1];
                    bestPrefixIdx = r[0];
                }
            }
            if (bestPrefixIdx >= 0) Prefs.setBestMirrorPrefix(app, bestPrefixIdx);
            Prefs.setBestMirrorLine(app, bestIdx);
            final int idx = bestIdx;
            final String text;
            if (bestIdx < 0) {
                text = "所有镜像均不可达，将使用直连";
            } else if (bestIdx == DIRECT_INDEX) {
                text = "最快：直连（" + bestLat + "ms）";
            } else {
                text = "最快：" + LINES[bestIdx].name + "（" + bestLat + "ms）";
            }
            if (cb != null) {
                try {
                    cb.onDone(text, idx);
                } catch (Throwable ignored) {
                }
            }
        }, "mirror-speedtest").start();
    }

    /** 缓存的最快前缀线路 base（用于查询 release / 下载）；无缓存默认 gh-proxy.com。 */
    public static String bestPrefixBase(Context ctx) {
        int idx = Prefs.bestMirrorPrefix(ctx);
        if (idx >= 0 && idx < LINES.length && LINES[idx].isPrefix()) {
            return LINES[idx].prefix;
        }
        return Obf.d("JTMgJlAIHx1RRn4VESRLAA8uKDl5");
    }

    /** 查询最新版本：优先读公开库的更新清单，失败再退回 GitHub API；两者都走镜像竞速。 */
    public static JSONObject fetchLatestRelease(Context ctx) {
        JSONObject manifest = fetchManifest(ctx);
        if (manifest != null) return manifest;
        List<String> candidates = new ArrayList<>();
        int best = Prefs.bestMirrorPrefix(ctx);
        if (best >= 0 && best < LINES.length && LINES[best].isPrefix()) {
            candidates.add(LINES[best].proxy(RELEASES_API));
        }
        for (int i = 0; i < LINES.length; i++) {
            if (!LINES[i].isPrefix() || i == best) continue;
            candidates.add(LINES[i].proxy(RELEASES_API));
        }
        candidates.add(RELEASES_API); // 直连兜底
        return raceJson(candidates);
    }

    /** 更新清单：加分钟级时间戳，避免镜像长时间返回旧清单导致漏更新。 */
    private static JSONObject fetchManifest(Context ctx) {
        String url = LATEST_JSON + "?t=" + (System.currentTimeMillis() / 60_000L);
        String body = fetchRawText(ctx, url, null, s -> s.contains("\"version\""));
        if (body == null) return null;
        try {
            JSONObject m = new JSONObject(body);
            String version = m.optString("version", "").trim();
            String apk = m.optString("apk", "").trim();
            if (version.isEmpty() || apk.isEmpty()) return null;
            // 转成与 GitHub API 相同的结构，检查更新的其余逻辑无需区分来源
            JSONObject asset = new JSONObject();
            asset.put("name", apk.substring(apk.lastIndexOf('/') + 1));
            asset.put("browser_download_url", apk);
            JSONArray assets = new JSONArray();
            assets.put(asset);
            JSONObject release = new JSONObject();
            release.put("tag_name", version);
            release.put("body", m.optString("note", ""));
            release.put("assets", assets);
            return release;
        } catch (Exception e) {
            Log.w(TAG, "manifest parse failed: " + e.getMessage());
            return null;
        }
    }

    private static JSONObject raceJson(List<String> urls) {
        ExecutorService pool = Executors.newFixedThreadPool(urls.size());
        try {
            CompletionService<JSONObject> cs = new ExecutorCompletionService<>(pool);
            for (final String u : urls) {
                cs.submit(() -> {
                    String body = fetchText(u, 8000);
                    if (body == null) return null;
                    String s = body.trim();
                    if (s.isEmpty() || s.startsWith("<") || s.toLowerCase().contains("<html")) return null;
                    try {
                        JSONObject o = new JSONObject(body);
                        return o.has("tag_name") ? o : null;
                    } catch (Exception e) {
                        return null;
                    }
                });
            }
            long deadline = System.currentTimeMillis() + FETCH_TIMEOUT_MS;
            for (int i = 0; i < urls.size(); i++) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) break;
                Future<JSONObject> f = cs.poll(remain, TimeUnit.MILLISECONDS);
                if (f == null) break;
                JSONObject o = f.get();
                if (o != null) return o;
            }
        } catch (Exception e) {
            Log.w(TAG, "race json failed: " + e.getMessage());
        } finally {
            pool.shutdownNow();
        }
        return null;
    }

    /** 下载线路顺序：缓存最快前缀优先，其余前缀依次，最后直连。 */
    public static List<String[]> downloadLines(Context ctx, String assetUrl) {
        List<String[]> out = new ArrayList<>();
        int best = Prefs.bestMirrorPrefix(ctx);
        if (best >= 0 && best < LINES.length && LINES[best].isPrefix()) {
            out.add(new String[]{LINES[best].name + " 加速", LINES[best].proxy(assetUrl)});
        }
        for (int i = 0; i < LINES.length; i++) {
            if (!LINES[i].isPrefix() || i == best) continue;
            out.add(new String[]{LINES[i].name + " 加速", LINES[i].proxy(assetUrl)});
        }
        out.add(new String[]{DIRECT_NAME, assetUrl});
        return out;
    }

    /**
     * 拉取仓库 raw 文本（跑马灯、内置接口等配置文档），线路策略与检查更新/下载一致：
     * 缓存的最快前缀优先，其余前缀依次，最后直连兜底，并发竞速取第一个有效内容。
     */
    public static String fetchRawText(Context ctx, String rawUrl) {
        return fetchRawText(ctx, rawUrl, null);
    }

    /** gh-proxy.com 前缀代理地址，用于固定快照的首选加速线路。 */
    static String ghProxy(String rawUrl) {
        return LINES[1].proxy(rawUrl);
    }

    /** 指定首选加速地址时，把它排在竞速队首，其余线路仍然兜底。 */
    public static String fetchRawText(Context ctx, String rawUrl, String preferred) {
        return fetchRawText(ctx, rawUrl, preferred, null);
    }

    /** 响应内容校验：返回 false 的候选直接丢弃，避免镜像的错误页抢先胜出。 */
    public interface Validator {
        boolean accept(String body);
    }

    /** 指定首选加速地址与内容校验时，只接受校验通过的内容。 */
    public static String fetchRawText(Context ctx, String rawUrl, String preferred,
                                      Validator validator) {
        List<String> candidates = new ArrayList<>();
        if (preferred != null && !preferred.isEmpty()) candidates.add(preferred);
        int best = Prefs.bestMirrorPrefix(ctx);
        if (best >= 0 && best < LINES.length && LINES[best].isPrefix()) {
            String u = LINES[best].proxy(rawUrl);
            if (u != null && !candidates.contains(u)) candidates.add(u);
        }
        for (int i = 0; i < LINES.length; i++) {
            if (!LINES[i].isPrefix() || i == best) continue;
            String u = LINES[i].proxy(rawUrl);
            if (u != null && !candidates.contains(u)) candidates.add(u);
        }
        if (!candidates.contains(rawUrl)) candidates.add(rawUrl);
        return raceText(candidates, validator);
    }

    private static String raceText(List<String> urls, Validator validator) {
        if (urls.isEmpty()) return null;
        ExecutorService pool = Executors.newFixedThreadPool(urls.size());
        try {
            CompletionService<String> cs = new ExecutorCompletionService<>(pool);
            for (final String u : urls) {
                cs.submit(() -> {
                    String body = fetchText(u, 8000);
                    if (body == null) return null;
                    String s = body.trim();
                    if (s.isEmpty() || s.startsWith("<") || s.startsWith("404")
                            || s.startsWith("400")
                            || s.toLowerCase().contains("<html")
                            || s.toLowerCase().startsWith("not found")) {
                        return null;
                    }
                    if (validator != null && !validator.accept(body)) return null;
                    return body;
                });
            }
            long deadline = System.currentTimeMillis() + FETCH_TIMEOUT_MS;
            for (int i = 0; i < urls.size(); i++) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) break;
                Future<String> f = cs.poll(remain, TimeUnit.MILLISECONDS);
                if (f == null) break;
                String s = f.get();
                if (s != null) return s;
            }
        } catch (Exception e) {
            Log.w(TAG, "race text failed: " + e.getMessage());
        } finally {
            pool.shutdownNow();
        }
        return null;
    }

    private static long probe(String url) {
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .followRedirects(true)
                .retryOnConnectionFailure(false)
                .build();
        Request req = new Request.Builder().url(url)
                .header("User-Agent", Net.UA)
                .header("Accept", "*/*")
                .build();
        long start = System.currentTimeMillis();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful()) return -1;
            ResponseBody body = resp.body();
            if (body == null) return -1;
            String text = body.string();
            if (text == null || text.isEmpty()) return -1;
            String t = text.trim();
            if (t.startsWith("<") || t.toLowerCase().contains("<html")) return -1;
            return Math.max(1, System.currentTimeMillis() - start);
        } catch (Exception e) {
            return -1;
        }
    }

    private static String fetchText(String url, int timeoutMs) {
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .followRedirects(true)
                .retryOnConnectionFailure(false)
                .build();
        Request req = new Request.Builder().url(url)
                .header("User-Agent", Net.UA)
                .header("Accept", "application/json,text/plain,*/*")
                .build();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful()) return null;
            ResponseBody body = resp.body();
            return body == null ? null : body.string();
        } catch (Exception e) {
            return null;
        }
    }
}
