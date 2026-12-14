package com.maoge.tv;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * nanoTV 本地 HLS 代理：把插件解析出的 m3u8 挂到 127.0.0.1，
 * 重写分片 / 密钥 / 变体地址，并把插件给出的请求头注入到上游请求。
 */
public final class NanoHls {

    private static final String TAG = "NanoHls";
    /** 插件未提供 expiresAt 时，每隔多少秒强制刷新一次上游地址，防止播放一会后过期卡死。 */
    private static final int NO_EXPIRY_REFRESH_SEC = 200;
    private static final Pattern URI_ATTR =
            Pattern.compile("URI=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHARSET =
            Pattern.compile("charset=([^;\\s]+)", Pattern.CASE_INSENSITIVE);

    private static volatile NanoHls instance;

    /** 把代理关键事件（拉取成功/失败）透出到播放页诊断，便于定位“解析成功但不出图像”。 */
    public interface Logger {
        void onLog(String line);
    }

    private static volatile Logger logger;

    public static void setLogger(Logger l) {
        logger = l;
    }

    private static void log(String s) {
        Logger l = logger;
        if (l != null) {
            try {
                l.onLog(s);
            } catch (Exception ignored) {
            }
        }
    }

    private static String head(String s, int n) {
        if (s == null) return "";
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }

    private final ServerSocket server;
    private final int port;
    private final OkHttpClient client;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private volatile boolean closed = false;

    public static NanoHls get(Context context) {
        NanoHls h = instance;
        if (h == null) {
            synchronized (NanoHls.class) {
                if (instance == null) {
                    instance = new NanoHls(context.getApplicationContext());
                }
                h = instance;
            }
        }
        return h;
    }

    private NanoHls(Context context) {
        try {
            server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            port = server.getLocalPort();
        } catch (IOException e) {
            throw new RuntimeException("本地 HLS 代理启动失败：" + e.getMessage(), e);
        }
        client = Net.api();
        Thread t = new Thread(this::acceptLoop, "nano-hls");
        t.setDaemon(true);
        t.start();
    }

    public static final class Session {
        String id;
        String manifestUrl = "";
        List<String> manifestUrls = new ArrayList<>();
        Map<String, String> headers = new LinkedHashMap<>();
        List<String> allowedHosts = new ArrayList<>();
        List<String> credentialHosts = new ArrayList<>();
        long expiresAt = 0;
        long lastRefreshAt = 0;
        boolean validateFirstSegment = false;
        boolean manifestOkLogged;
    }

    /** 创建一个播放会话，返回会话 ID。 */
    public String openSession(JSONObject options) throws Exception {
        Session s = new Session();
        s.id = UUID.randomUUID().toString().replace("-", "");
        s.manifestUrl = options.optString("manifestURL", options.optString("url", ""));
        s.manifestUrls = stringList(options.optJSONArray("manifestURLs"));
        s.headers = stringMap(options.optJSONObject("headers"));
        s.allowedHosts = stringList(options.optJSONArray("allowedHosts"));
        s.credentialHosts = stringList(options.optJSONArray("credentialHosts"));
        s.expiresAt = options.optLong("expiresAt", 0);
        s.lastRefreshAt = System.currentTimeMillis() / 1000L;
        s.validateFirstSegment = options.optBoolean("validateFirstSegment", false);
        if (s.manifestUrl.isEmpty() && s.manifestUrls.isEmpty()) {
            throw new Exception("插件没有提供播放地址");
        }
        sessions.put(s.id, s);
        return s.id;
    }

    public String manifestUrl(String sessionId) {
        return baseUrl() + "/hls/" + sessionId + "/m.m3u8";
    }

    public boolean isOpen(String sessionId) {
        if (sessionId == null) return false;
        Session s = sessions.get(sessionId);
        return s != null;
    }

    public void close(String sessionId) {
        if (sessionId != null) sessions.remove(sessionId);
    }

    public void closeAll() {
        sessions.clear();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    // ---------------- HTTP 服务 ----------------

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket sock = server.accept();
                Thread t = new Thread(() -> handle(sock), "nano-hls-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (closed) return;
                Log.w(TAG, "accept: " + e.getMessage());
            }
        }
    }

    private void handle(Socket sock) {
        try {
            sock.setSoTimeout(25000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    sock.getInputStream(), StandardCharsets.ISO_8859_1), 8192);
            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.trim().isEmpty()) return;
            String[] parts = requestLine.trim().split("\\s+");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.ROOT);
            String target = parts[1];
            Map<String, String> reqHeaders = new LinkedHashMap<>();
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                int idx = line.indexOf(':');
                if (idx <= 0) continue;
                reqHeaders.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim());
            }

            HttpUrl url = HttpUrl.parse(baseUrl() + target);
            if (url == null) {
                writeText(sock, 400, "Bad Request", "bad url");
                return;
            }
            List<String> segs = url.pathSegments();
            if (segs.size() < 3 || !"hls".equals(segs.get(0))) {
                writeText(sock, 404, "Not Found", "not found");
                return;
            }
            Session s = sessions.get(segs.get(1));
            if (s == null) {
                writeText(sock, 404, "Not Found", "session closed");
                return;
            }
            String action = segs.get(2);
            if ("m.m3u8".equals(action)) {
                serveManifest(sock, s, method);
            } else if ("p".equals(action)) {
                String encoded = url.queryParameter("u");
                if (encoded == null) {
                    writeText(sock, 400, "Bad Request", "missing u");
                    return;
                }
                String remote = decodeUrl(encoded);
                serveResource(sock, s, remote, reqHeaders, method);
            } else {
                writeText(sock, 404, "Not Found", "not found");
            }
        } catch (Exception e) {
            Log.w(TAG, "handle: " + e);
        } finally {
            try {
                sock.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void serveManifest(Socket sock, Session s, String method) throws IOException {
        try {
            Fetched f = fetchManifest(s);
            String body = rewritePlaylist(f.body, f.baseUrl, s);
            if (!s.manifestOkLogged) {
                s.manifestOkLogged = true;
                log("hls:manifest ok len=" + body.length() + " src=" + head(f.baseUrl, 70));
            }
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/vnd.apple.mpegurl; charset=utf-8");
            headers.put("Cache-Control", "no-cache, no-store");
            headers.put("Access-Control-Allow-Origin", "*");
            if ("HEAD".equals(method)) {
                headers.put("Content-Length", String.valueOf(data.length));
                writeHead(sock.getOutputStream(), 200, "OK", headers);
                sock.getOutputStream().flush();
            } else {
                writeFixed(sock.getOutputStream(), 200, "OK", headers, data);
            }
        } catch (Exception e) {
            Log.w(TAG, "manifest: " + e);
            log("hls:manifest err: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
            writeText(sock, 502, "Bad Gateway", "m3u8 拉取失败：" + e.getMessage());
        }
    }

    private static final class Fetched {
        final String body;
        final String baseUrl;

        Fetched(String body, String baseUrl) {
            this.body = body;
            this.baseUrl = baseUrl;
        }
    }

    private Fetched fetchManifest(Session s) throws IOException {
        maybeRefresh(s, false);
        IOException last = null;
        List<String> urls = manifestCandidates(s);
        for (String u : urls) {
            try {
                return fetchOne(u, s);
            } catch (IOException e) {
                last = e;
            }
        }
        if (maybeRefresh(s, true)) {
            for (String u : manifestCandidates(s)) {
                try {
                    return fetchOne(u, s);
                } catch (IOException e) {
                    last = e;
                }
            }
        }
        throw last == null ? new IOException("没有可用的播放地址") : last;
    }

    private Fetched fetchOne(String url, Session s) throws IOException {
        Request.Builder b = baseRequest(url, s.headers, null);
        try (Response resp = client.newCall(b.build()).execute()) {
            if (!resp.isSuccessful()) {
                throw new IOException("HTTP " + resp.code());
            }
            ResponseBody body = resp.body();
            if (body == null) throw new IOException("空响应");
            String ct = resp.header("Content-Type");
            String text = decodeText(body.bytes(), ct);
            if (!text.contains("#EXTM3U")) {
                throw new IOException("不是有效的 m3u8");
            }
            HttpUrl finalUrl = resp.request().url();
            return new Fetched(text, finalUrl.toString());
        }
    }

    private List<String> manifestCandidates(Session s) {
        List<String> urls = new ArrayList<>();
        if (s.manifestUrl != null && !s.manifestUrl.isEmpty()) urls.add(s.manifestUrl);
        for (String u : s.manifestUrls) {
            if (u != null && !u.isEmpty() && !urls.contains(u)) urls.add(u);
        }
        return urls;
    }

    private boolean maybeRefresh(Session s, boolean force) {
        long nowSec = System.currentTimeMillis() / 1000L;
        boolean expired = s.expiresAt > 0 && nowSec >= s.expiresAt - 5;
        // 插件没给过期时间时，按固定周期刷新一次上游地址，避免播放一会后地址过期卡死
        boolean stale = s.expiresAt == 0 && s.lastRefreshAt > 0
                && nowSec - s.lastRefreshAt >= NO_EXPIRY_REFRESH_SEC;
        if (!force && !expired && !stale) return false;
        try {
            JSONObject update = NanoHost.refreshSession(s.id);
            if (update == null) return false;
            applyUpdate(s, update);
            s.lastRefreshAt = nowSec;
            return true;
        } catch (Exception e) {
            Log.w(TAG, "refresh: " + e.getMessage());
            return false;
        }
    }

    private void applyUpdate(Session s, JSONObject update) {
        String url = update.optString("manifestURL", "");
        if (url.isEmpty()) url = update.optString("url", "");
        if (!url.isEmpty()) s.manifestUrl = url;
        JSONArray urls = update.optJSONArray("manifestURLs");
        if (urls != null) s.manifestUrls = stringList(urls);
        JSONObject headers = update.optJSONObject("headers");
        if (headers != null) s.headers = stringMap(headers);
        if (update.has("expiresAt")) s.expiresAt = update.optLong("expiresAt", 0);
        if (update.has("validateFirstSegment")) {
            s.validateFirstSegment = update.optBoolean("validateFirstSegment", false);
        }
    }

    // ---------------- m3u8 重写 ----------------

    private String rewritePlaylist(String body, String baseUrl, Session s) {
        String[] lines = body.split("\n", -1);
        StringBuilder out = new StringBuilder(body.length() + 1024);
        for (String raw : lines) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.trim();
            String rewritten = line;
            if (!trimmed.isEmpty()) {
                if (trimmed.startsWith("#")) {
                    rewritten = rewriteUriAttrs(line, baseUrl, s);
                } else {
                    rewritten = proxyUrl(resolveUrl(baseUrl, trimmed), s);
                }
            }
            out.append(rewritten).append("\r\n");
        }
        return out.toString();
    }

    private String rewriteUriAttrs(String line, String baseUrl, Session s) {
        Matcher m = URI_ATTR.matcher(line);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String value = m.group(1);
            String abs = resolveUrl(baseUrl, value);
            String replacement;
            if (isHttp(abs)) {
                replacement = "URI=\"" + proxyUrl(abs, s) + "\"";
            } else {
                replacement = m.group(0);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String proxyUrl(String absolute, Session s) {
        if (!isHttp(absolute)) return absolute;
        String b64 = Base64.encodeToString(absolute.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        return baseUrl() + "/hls/" + s.id + "/p?u=" + b64;
    }

    private String decodeUrl(String encoded) {
        try {
            byte[] data = Base64.decode(encoded, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            return new String(data, StandardCharsets.UTF_8);
        } catch (Exception e) {
            try {
                byte[] data = Base64.decode(encoded, Base64.URL_SAFE | Base64.DEFAULT);
                return new String(data, StandardCharsets.UTF_8);
            } catch (Exception ex) {
                return "";
            }
        }
    }

    private static String resolveUrl(String base, String link) {
        if (link == null || link.isEmpty()) return "";
        if (isHttp(link)) return link;
        try {
            HttpUrl b = HttpUrl.parse(base);
            if (b != null) {
                HttpUrl r = b.resolve(link);
                if (r != null) return r.toString();
            }
        } catch (Exception ignored) {
        }
        return link;
    }

    private static boolean isHttp(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.ROOT);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    // ---------------- 子资源代理 ----------------

    private void serveResource(Socket sock, Session s, String remote,
                               Map<String, String> reqHeaders, String method) throws IOException {
        if (!isHttp(remote)) {
            writeText(sock, 400, "Bad Request", "bad url");
            return;
        }
        HttpUrl target = HttpUrl.parse(remote);
        if (target == null || !hostAllowed(target.host(), s.allowedHosts)) {
            writeText(sock, 403, "Forbidden", "host not allowed");
            return;
        }
        boolean credential = hostAllowed(target.host(), s.credentialHosts);
        Map<String, String> headers = credential
                ? new LinkedHashMap<>(s.headers)
                : new LinkedHashMap<>();
        String range = headerValue(reqHeaders, "Range");
        Request.Builder b = baseRequest(remote, headers, range);
        try (Response resp = client.newCall(b.build()).execute()) {
            int code = resp.code();
            Map<String, String> out = new LinkedHashMap<>();
            copyHeader(resp.headers(), out, "Content-Type");
            copyHeader(resp.headers(), out, "Content-Range");
            copyHeader(resp.headers(), out, "Accept-Ranges");
            copyHeader(resp.headers(), out, "Content-Encoding");
            copyHeader(resp.headers(), out, "Cache-Control");
            copyHeader(resp.headers(), out, "Last-Modified");
            copyHeader(resp.headers(), out, "ETag");
            out.put("Access-Control-Allow-Origin", "*");
            ResponseBody body = resp.body();
            if (!resp.isSuccessful()) {
                byte[] data = body == null ? new byte[0] : body.bytes();
                writeFixed(sock.getOutputStream(), code, "Upstream", out, data);
                return;
            }
            OutputStream os = new BufferedOutputStream(sock.getOutputStream(), 64 * 1024);
            long length = body == null ? 0 : body.contentLength();
            boolean head = "HEAD".equals(method);
            if (head) {
                if (length >= 0) out.put("Content-Length", String.valueOf(length));
                writeHead(os, code, "OK", out);
                os.flush();
                return;
            }
            if (body == null) {
                out.put("Content-Length", "0");
                writeHead(os, code, "OK", out);
                os.flush();
                return;
            }
            if (length >= 0) {
                out.put("Content-Length", String.valueOf(length));
                writeHead(os, code, "OK", out);
                InputStream in = body.byteStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    os.write(buf, 0, n);
                }
            } else {
                out.put("Transfer-Encoding", "chunked");
                writeHead(os, code, "OK", out);
                InputStream in = body.byteStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    os.write(Integer.toHexString(n).getBytes(StandardCharsets.ISO_8859_1));
                    os.write('\r');
                    os.write('\n');
                    os.write(buf, 0, n);
                    os.write('\r');
                    os.write('\n');
                }
                os.write("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            }
            os.flush();
        }
    }

    private Request.Builder baseRequest(String url, Map<String, String> headers, String range) {
        Request.Builder b = new Request.Builder()
                .url(url)
                .header("User-Agent", Net.UA)
                .header("Accept", "*/*")
                .header("Accept-Encoding", "identity");
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    b.header(e.getKey(), e.getValue());
                }
            }
        }
        if (range != null && !range.isEmpty()) {
            b.header("Range", range);
        }
        return b;
    }

    private static void copyHeader(Headers from, Map<String, String> to, String name) {
        String v = from.get(name);
        if (v != null && !v.isEmpty()) to.put(name, v);
    }

    private static String headerValue(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) return e.getValue();
        }
        return null;
    }

    private static boolean hostAllowed(String host, List<String> allowed) {
        if (allowed == null || allowed.isEmpty()) return true;
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        for (String raw : allowed) {
            if (raw == null || raw.isEmpty()) continue;
            String x = raw.startsWith(".") ? raw.substring(1) : raw;
            x = x.toLowerCase(Locale.ROOT);
            if (h.equals(x) || h.endsWith("." + x)) return true;
        }
        return false;
    }

    // ---------------- 输出 ----------------

    private static void writeHead(OutputStream out, int code, String reason,
                                  Map<String, String> headers) throws IOException {
        StringBuilder sb = new StringBuilder(256);
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        for (Map.Entry<String, String> e : headers.entrySet()) {
            sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        }
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private static void writeFixed(OutputStream out, int code, String reason,
                                   Map<String, String> headers, byte[] body) throws IOException {
        Map<String, String> h = new LinkedHashMap<>(headers);
        h.put("Content-Length", String.valueOf(body == null ? 0 : body.length));
        writeHead(out, code, reason, h);
        if (body != null && body.length > 0) out.write(body);
        out.flush();
    }

    private static void writeText(Socket sock, int code, String reason, String text) {
        try {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Content-Type", "text/plain; charset=utf-8");
            writeFixed(sock.getOutputStream(), code, reason, h,
                    text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    // ---------------- 工具 ----------------

    private static List<String> stringList(JSONArray arr) {
        List<String> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            String v = arr.optString(i, "");
            if (!v.isEmpty()) list.add(v);
        }
        return list;
    }

    private static Map<String, String> stringMap(JSONObject obj) {
        Map<String, String> map = new LinkedHashMap<>();
        if (obj == null) return map;
        java.util.Iterator<String> it = obj.keys();
        while (it.hasNext()) {
            String k = it.next();
            String v = obj.optString(k, "");
            if (k != null && !k.isEmpty()) map.put(k, v);
        }
        return map;
    }

    private static String decodeText(byte[] data, String contentType) {
        String charset = "UTF-8";
        if (contentType != null) {
            Matcher m = CHARSET.matcher(contentType);
            if (m.find()) {
                charset = m.group(1).trim().replace("\"", "").replace("'", "");
            }
        }
        try {
            return new String(data, java.nio.charset.Charset.forName(charset));
        } catch (Exception e) {
            return new String(data, StandardCharsets.UTF_8);
        }
    }
}
