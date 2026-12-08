package com.maoge.tv;

import org.json.JSONObject;

import java.util.regex.Pattern;

public final class JsonUtil {

    private static final Pattern TRAILING_COMMA = Pattern.compile(",\\s*([}\\]])");

    private JsonUtil() {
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
