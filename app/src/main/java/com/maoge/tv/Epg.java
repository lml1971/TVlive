package com.maoge.tv;

import android.content.Context;
import android.util.Log;
import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * XMLTV 节目单（融合超级直播的 EPG 能力）：
 * 后台下载 51zmt / epg.pw 节目单，只保留当前直播列表里频道名匹配的节目，
 * 结果落盘缓存，12 小时内不重复下载；频道名按 CCTV 编号、清晰度后缀等归一化匹配。
 */
final class Epg {

    private static final String TAG = "Epg";
    private static final String CACHE = "epg_cache.json";
    private static final String[] SOURCES = {
            "http://epg.51zmt.top:8000/e.xml.gz",
            "https://epg.pw/xmltv/epg_CN.xml.gz",
            "http://epg.51zmt.top:8000/e.xml"
    };
    /** 节目单缓存有效期：超时后后台静默更新。 */
    private static final long TTL = 12L * 3600 * 1000;
    /** 只保留前后这段时间的节目，避免整份 XMLTV 占用过多内存。 */
    private static final long WINDOW_BEFORE = 6L * 3600 * 1000;
    private static final long WINDOW_AFTER = 42L * 3600 * 1000;
    private static final int MAX_PER_CHANNEL = 300;

    private static final Map<String, List<Program>> DATA = new HashMap<>();
    private static final List<Runnable> WAITERS = new ArrayList<>();
    private static long loadedAt;
    private static boolean loading;
    private static boolean attempted;

    private static final Pattern PUNCT = Pattern.compile("[\\s\\-_/\\\\|·•,，.。:：()（）\\[\\]【】]+");
    private static final Pattern CCTV = Pattern.compile("^cctv(\\d{1,2})(\\+?)");
    private static final Pattern TAIL = Pattern.compile("(频道|电视台|电视|台)$");
    private static final String[] CN_NUM = {
            "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九",
            "一", "二", "三", "四", "五", "六", "七", "八", "九", "十"
    };
    private static final String[] CN_DIGIT = {
            "11", "12", "13", "14", "15", "16", "17", "18", "19",
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"
    };

    static final class Program {
        final String title;
        final long start;
        final long stop;

        Program(String title, long start, long stop) {
            this.title = title == null ? "" : title;
            this.start = start;
            this.stop = stop;
        }
    }

    private Epg() {
    }

    /** 当前是否有可查询的节目单（含磁盘缓存）。 */
    static synchronized boolean ready() {
        return !DATA.isEmpty();
    }

    /** 是否已经尝试过下载（失败也算），用于区分“加载中”和“暂无节目单”。 */
    static synchronized boolean attempted() {
        return attempted;
    }

    /**
     * 按当前直播频道名加载/更新节目单。done 可能在任意线程回调，调用方自行切主线程。
     * 已有 12 小时内缓存时立即回调，不阻塞直播。
     */
    static void preload(Context context, List<String> channelNames, Runnable done) {
        final List<String> targets = new ArrayList<>();
        if (channelNames != null) {
            for (String n : channelNames) {
                String c = canon(n);
                if (!c.isEmpty() && !targets.contains(c)) targets.add(c);
            }
        }
        synchronized (Epg.class) {
            if (isFresh()) {
                if (done != null) done.run();
                return;
            }
            if (done != null) WAITERS.add(done);
            if (loading) return;
            if (targets.isEmpty()) {
                List<Runnable> callbacks = new ArrayList<>(WAITERS);
                WAITERS.clear();
                for (Runnable r : callbacks) {
                    try {
                        r.run();
                    } catch (Throwable ignored) {
                    }
                }
                return;
            }
            loading = true;
        }
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            boolean ok = false;
            try {
                // 磁盘缓存解析也放到后台，避免直播页首帧前卡主线程
                synchronized (Epg.class) {
                    if (loadedAt == 0) loadCache(app);
                }
                ok = isFresh() || fetch(targets);
            } catch (Throwable e) {
                Log.w(TAG, "epg sync failed: " + e);
            }
            synchronized (Epg.class) {
                loading = false;
                attempted = true;
                if (ok) loadedAt = System.currentTimeMillis();
                List<Runnable> callbacks = new ArrayList<>(WAITERS);
                WAITERS.clear();
                for (Runnable r : callbacks) {
                    try {
                        r.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "epg-sync").start();
    }

    private static boolean isFresh() {
        return !DATA.isEmpty() && loadedAt > 0
                && System.currentTimeMillis() - loadedAt < TTL;
    }

    /** 正在播出的节目，没有则返回 null。 */
    static synchronized Program now(String channel) {
        List<Program> list = lookup(channel);
        long t = System.currentTimeMillis();
        for (Program p : list) {
            if (p.start <= t && t < p.stop) return p;
        }
        return null;
    }

    /** 下一档节目，没有则返回 null。 */
    static synchronized Program next(String channel) {
        List<Program> list = lookup(channel);
        long t = System.currentTimeMillis();
        for (Program p : list) {
            if (p.start > t) return p;
        }
        return null;
    }

    /** 当天节目单（从当前时间前 1 小时开始），供“节目单”弹窗使用。 */
    static synchronized List<Program> day(String channel) {
        List<Program> list = lookup(channel);
        if (list.isEmpty()) return new ArrayList<>();
        long from = System.currentTimeMillis() - 3600_000L;
        List<Program> out = new ArrayList<>();
        for (Program p : list) {
            if (p.stop > from) out.add(p);
        }
        return out;
    }

    static String hm(long time) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(time);
    }

    private static List<Program> lookup(String channel) {
        String k = canon(channel);
        List<Program> list = DATA.get(k);
        return list == null ? Collections.emptyList() : list;
    }

    // ---- 频道名归一化与匹配 ----

    /** 把各种写法的频道名归一成可比较的 key，例如 CCTV-1 综合高清 -> cctv1。 */
    static String canon(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.US);
        if (s.isEmpty()) return "";
        // 兼容繁体频道名（部分直播源用繁体）
        s = s.replace("衛", "卫").replace("視", "视").replace("東", "东")
                .replace("臺", "台").replace("聞", "闻").replace("電", "电")
                .replace("劇", "剧").replace("綜", "综").replace("藝", "艺")
                .replace("體", "体").replace("財", "财").replace("紀", "纪")
                .replace("實", "实").replace("兒", "儿").replace("樂", "乐")
                .replace("國", "国").replace("軍", "军").replace("際", "际")
                .replace("頻", "频");
        s = s.replace("高清", "").replace("标清", "").replace("超清", "").replace("蓝光", "")
                .replace("4k", "").replace("8k", "").replace("uhd", "").replace("fhd", "").replace("hd", "");
        s = s.replace("中央电视台", "cctv").replace("央视", "cctv").replace("中央", "cctv");
        for (int i = 0; i < CN_NUM.length; i++) {
            s = s.replace(CN_NUM[i], CN_DIGIT[i]);
        }
        s = s.replace("套", "");
        s = PUNCT.matcher(s).replaceAll("");
        Matcher cctv = CCTV.matcher(s);
        if (cctv.find()) return "cctv" + cctv.group(1) + cctv.group(2);
        s = TAIL.matcher(s).replaceAll("");
        return s;
    }

    /** 在目标频道集合里找与 XMLTV 频道名匹配的 key。 */
    private static String match(Set<String> targets, String xmlName) {
        String x = canon(xmlName);
        if (x.isEmpty()) return null;
        if (targets.contains(x)) return x;
        boolean xCctv = x.startsWith("cctv");
        for (String t : targets) {
            if (xCctv != t.startsWith("cctv")) continue;
            if (xCctv) continue; // CCTV 已在 canon 阶段按编号归一，编号不同不能模糊匹配
            if (t.length() >= 4 && x.length() >= 4 && (t.contains(x) || x.contains(t))) return t;
        }
        return null;
    }

    // ---- 下载与解析 ----

    private static boolean fetch(List<String> targets) {
        Set<String> targetSet = new HashSet<>(targets);
        IOException last = null;
        for (String url : SOURCES) {
            try {
                Map<String, List<Program>> parsed = downloadAndParse(url, targetSet);
                if (parsed.isEmpty()) continue;
                synchronized (Epg.class) {
                    DATA.clear();
                    DATA.putAll(parsed);
                }
                saveCache(App.ctx());
                Log.i(TAG, "epg loaded from " + url + " channels=" + parsed.size());
                return true;
            } catch (Exception e) {
                last = e instanceof IOException ? (IOException) e : new IOException(e);
                Log.w(TAG, "source failed " + url + ": " + e.getMessage());
            }
        }
        if (last != null) Log.w(TAG, "all epg sources failed: " + last.getMessage());
        return false;
    }

    private static Map<String, List<Program>> downloadAndParse(String url, Set<String> targets)
            throws Exception {
        OkHttpClient client = Net.api().newBuilder()
                .callTimeout(180, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .build();
        Request req = new Request.Builder().url(url)
                .header("User-Agent", Net.UA)
                .build();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful()) throw new IOException("HTTP " + resp.code());
            ResponseBody body = resp.body();
            if (body == null) throw new IOException("empty body");
            InputStream in = body.byteStream();
            // 先探测 gzip 魔数：有些源地址不带 .gz 也返回压缩内容
            java.io.BufferedInputStream bin = new java.io.BufferedInputStream(in, 64 * 1024);
            bin.mark(2);
            int b1 = bin.read();
            int b2 = bin.read();
            bin.reset();
            if (b1 == 0x1f && b2 == 0x8b) {
                in = new GZIPInputStream(bin, 64 * 1024);
            } else {
                in = bin;
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return parse(reader, targets);
            }
        }
    }

    private static Map<String, List<Program>> parse(Reader reader, Set<String> targets)
            throws Exception {
        Map<String, List<Program>> result = new HashMap<>();
        Map<String, Set<String>> channelNames = new HashMap<>();
        Map<String, String> channelKey = new HashMap<>();
        long now = System.currentTimeMillis();
        long from = now - WINDOW_BEFORE;
        long to = now + WINDOW_AFTER;

        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        p.setInput(reader);

        String channelId = null;
        Set<String> names = null;
        int event = p.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String tag = p.getName();
                if ("channel".equals(tag)) {
                    channelId = p.getAttributeValue(null, "id");
                    names = new HashSet<>();
                } else if ("display-name".equals(tag) && names != null) {
                    String text = readText(p);
                    if (!text.isEmpty()) names.add(text);
                    event = p.getEventType();
                    continue;
                } else if ("programme".equals(tag)) {
                    String ch = p.getAttributeValue(null, "channel");
                    String start = p.getAttributeValue(null, "start");
                    String stop = p.getAttributeValue(null, "stop");
                    String title = null;
                    int depth = p.getDepth();
                    while (true) {
                        event = p.next();
                        if (event == XmlPullParser.START_TAG && "title".equals(p.getName())) {
                            title = readText(p);
                        } else if (event == XmlPullParser.END_TAG && p.getDepth() == depth
                                && "programme".equals(p.getName())) {
                            break;
                        } else if (event == XmlPullParser.END_DOCUMENT) {
                            break;
                        }
                    }
                    String key = ch == null ? null : channelKey.get(ch);
                    long st = parseTime(start);
                    long sp = parseTime(stop);
                    if (key != null && title != null && !title.isEmpty()
                            && st > 0 && sp > st && sp > from && st < to) {
                        List<Program> list = result.get(key);
                        if (list == null) {
                            list = new ArrayList<>();
                            result.put(key, list);
                        }
                        if (list.size() < MAX_PER_CHANNEL) {
                            list.add(new Program(title, st, sp));
                        }
                    }
                    event = p.getEventType();
                    continue;
                }
            } else if (event == XmlPullParser.END_TAG) {
                if ("channel".equals(p.getName()) && channelId != null && names != null) {
                    if (!names.isEmpty()) {
                        channelNames.put(channelId, names);
                        for (String n : names) {
                            String key = match(targets, n);
                            if (key != null) {
                                channelKey.put(channelId, key);
                                break;
                            }
                        }
                    }
                    channelId = null;
                    names = null;
                }
            }
            event = p.next();
        }

        for (List<Program> list : result.values()) {
            Collections.sort(list, (a, b) -> Long.compare(a.start, b.start));
        }
        return result;
    }

    private static String readText(XmlPullParser p) throws Exception {
        StringBuilder sb = new StringBuilder();
        int depth = p.getDepth();
        while (true) {
            int event = p.next();
            if (event == XmlPullParser.TEXT) {
                sb.append(p.getText());
            } else if (event == XmlPullParser.END_TAG && p.getDepth() == depth) {
                break;
            } else if (event == XmlPullParser.END_DOCUMENT) {
                break;
            }
        }
        return sb.toString().trim();
    }

    private static long parseTime(String value) {
        if (value == null) return 0;
        String s = value.trim().replaceAll("\\s+", " ");
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("GMT+8"));
            return f.parse(s).getTime();
        } catch (Exception ignored) {
        }
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("GMT+8"));
            return f.parse(s).getTime();
        } catch (Exception ignored) {
            return 0;
        }
    }

    // ---- 磁盘缓存 ----

    private static File cacheFile(Context c) {
        return new File(c.getFilesDir(), CACHE);
    }

    private static void loadCache(Context c) {
        if (c == null) return;
        File f = cacheFile(c);
        if (!f.exists()) return;
        try {
            byte[] data = new byte[(int) f.length()];
            try (InputStream in = new FileInputStream(f)) {
                int off = 0;
                while (off < data.length) {
                    int n = in.read(data, off, data.length - off);
                    if (n < 0) break;
                    off += n;
                }
            }
            JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
            JSONObject channels = root.optJSONObject("channels");
            if (channels == null) return;
            Map<String, List<Program>> parsed = new HashMap<>();
            java.util.Iterator<String> it = channels.keys();
            while (it.hasNext()) {
                String key = it.next();
                JSONArray arr = channels.optJSONArray(key);
                if (arr == null) continue;
                List<Program> list = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONArray item = arr.optJSONArray(i);
                    if (item == null || item.length() < 3) continue;
                    list.add(new Program(item.optString(0), item.optLong(1), item.optLong(2)));
                }
                if (!list.isEmpty()) parsed.put(key, list);
            }
            if (!parsed.isEmpty()) {
                DATA.clear();
                DATA.putAll(parsed);
                loadedAt = root.optLong("at", f.lastModified());
            }
        } catch (Throwable e) {
            Log.w(TAG, "read epg cache failed: " + e);
        }
    }

    private static void saveCache(Context c) {
        if (c == null) return;
        try {
            JSONObject root = new JSONObject();
            root.put("at", loadedAt == 0 ? System.currentTimeMillis() : loadedAt);
            JSONObject channels = new JSONObject();
            Map<String, List<Program>> snapshot;
            synchronized (Epg.class) {
                snapshot = new HashMap<>(DATA);
            }
            for (Map.Entry<String, List<Program>> e : snapshot.entrySet()) {
                JSONArray arr = new JSONArray();
                for (Program p : e.getValue()) {
                    JSONArray item = new JSONArray();
                    item.put(p.title);
                    item.put(p.start);
                    item.put(p.stop);
                    arr.put(item);
                }
                channels.put(e.getKey(), arr);
            }
            root.put("channels", channels);
            File f = cacheFile(c);
            File tmp = new File(c.getFilesDir(), CACHE + ".tmp");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(f)) {
                try (OutputStream out = new FileOutputStream(f)) {
                    out.write(root.toString().getBytes(StandardCharsets.UTF_8));
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable e) {
            Log.w(TAG, "write epg cache failed: " + e);
        }
    }
}
