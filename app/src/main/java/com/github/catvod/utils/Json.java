package com.github.catvod.utils;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Map;

/** TVBox Json 工具兼容实现。 */
public final class Json {

    private Json() {
    }

    /** 把 JsonObject 参数拼到 url 上。 */
    public static String link(String url, JsonObject params) {
        if (url == null) return "";
        if (params == null || params.size() == 0) return url;
        StringBuilder sb = new StringBuilder(url);
        sb.append(url.contains("?") ? '&' : '?');
        boolean first = true;
        for (Map.Entry<String, JsonElement> e : params.entrySet()) {
            if (!first) sb.append('&');
            first = false;
            sb.append(encode(e.getKey())).append('=').append(encode(
                    e.getValue() == null || e.getValue().isJsonNull() ? "" : e.getValue().getAsString()));
        }
        return sb.toString();
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }
}
