package com.maoge.tv;

import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class JsonUtil {

    private static final Pattern TRAILING_COMMA = Pattern.compile(",\\s*([}\\]])");
    private static final Pattern BASE64 = Pattern.compile("^[A-Za-z0-9+/=\\s]+$");

    private JsonUtil() {
    }

    /**
     * 通用解包：兼容 base64 / gzip / zip / JSONP / {"data":"..."} 这类"加密配置"。
     * 真正的 AES/RSA 私有加密无法通用破解，需要配置自带 jar 或规则来解。
     */
    public static String unpack(String raw) {
        if (raw == null) return "";
        String text = raw.trim();
        if (text.isEmpty()) return text;
        if (text.charAt(0) == '\uFEFF') text = text.substring(1).trim();
        String json = clean(text);
        if (!json.startsWith("{") && !json.startsWith("[")) {
            String decoded = fromBase64(text, 0);
            if (decoded != null) json = clean(decoded);
        }
        return digEnvelope(json);
    }

    private static String fromBase64(String s, int depth) {
        if (depth > 2 || s.length() < 16 || !BASE64.matcher(s).matches()) return null;
        try {
            byte[] data = Base64.decode(s.replaceAll("\\s", ""), Base64.DEFAULT);
            return fromBytes(data, depth);
        } catch (Exception e) {
            return null;
        }
    }

    private static String fromBytes(byte[] data, int depth) {
        if (data == null || data.length == 0) return null;
        try {
            if (data.length > 2 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B) {
                return fromBytes(gunzip(data), depth + 1);
            }
            if (data.length > 2 && data[0] == 'P' && data[1] == 'K') {
                byte[] one = unzipFirst(data);
                if (one != null) return fromBytes(one, depth + 1);
                return null;
            }
            String s = new String(data, StandardCharsets.UTF_8).trim();
            if (s.startsWith("{") || s.startsWith("[")) return s;
            return fromBase64(s, depth + 1);
        } catch (Exception e) {
            return null;
        }
    }

    /** {"data":"<base64 或 json>"} 这种外层包装，取出真正的配置。 */
    private static String digEnvelope(String json) {
        if (!json.startsWith("{")) return json;
        try {
            JSONObject o = new JSONObject(json);
            if (o.has("sites") || o.has("urls") || o.has("lives") || o.has("spider")) return json;
            for (String k : new String[]{"data", "content", "config", "result"}) {
                String v = o.optString(k, "");
                if (v.length() < 20) continue;
                String inner = unpack(v);
                if (inner.startsWith("{") || inner.startsWith("[")) return inner;
            }
        } catch (Exception ignored) {
        }
        return json;
    }

    private static byte[] gunzip(byte[] data) throws Exception {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 8 * 1024 * 1024) break;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static byte[] unzipFirst(byte[] data) throws Exception {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                if (e.getName().endsWith(".json") || e.getName().endsWith(".txt")) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    int total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 8 * 1024 * 1024) break;
                        out.write(buf, 0, n);
                    }
                    return out.toByteArray();
                }
            }
        }
        return null;
    }

    /** Clean BOM, // and block comments, trailing commas, and stray text around the json body. */
    public static String clean(String raw) {
        if (raw == null) return "";
        String text = raw.trim();
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
        if (text.startsWith("{") || text.startsWith("[")) return TRAILING_COMMA.matcher(text).replaceAll("$1");

        StringBuilder sb = new StringBuilder(text.length());
        boolean inStr = false;
        boolean esc = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char n = i + 1 < text.length() ? text.charAt(i + 1) : 0;
            if (inStr) {
                sb.append(c);
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') {
                inStr = true;
                sb.append(c);
            } else if (c == '/' && n == '/') {
                while (i < text.length() && text.charAt(i) != '\n') i++;
                sb.append('\n');
            } else if (c == '/' && n == '*') {
                i += 2;
                while (i + 1 < text.length()
                        && !(text.charAt(i) == '*' && text.charAt(i + 1) == '/')) i++;
                i++;
            } else {
                sb.append(c);
            }
        }
        String cleaned = TRAILING_COMMA.matcher(sb.toString()).replaceAll("$1").trim();
        if (!cleaned.startsWith("{") && !cleaned.startsWith("[")) {
            int first = cleaned.indexOf('{');
            int last = cleaned.lastIndexOf('}');
            if (first >= 0 && last > first) cleaned = cleaned.substring(first, last + 1);
        }
        return cleaned;
    }

    public static String optString(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            String v = o.optString(k, "");
            if (v != null && !v.isEmpty() && !"null".equalsIgnoreCase(v)) return v;
        }
        return "";
    }

    public static int optInt(JSONObject o, int def, String... keys) {
        if (o == null) return def;
        for (String k : keys) {
            if (o.has(k)) return o.optInt(k, def);
        }
        return def;
    }
}
