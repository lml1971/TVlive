package com.github.catvod.utils;

import java.net.URI;

/** TVBox UriUtil 兼容实现：相对地址解析。 */
public final class UriUtil {

    private UriUtil() {
    }

    public static String resolve(String base, String url) {
        if (url == null || url.isEmpty()) return url == null ? "" : url;
        if (url.startsWith("http://") || url.startsWith("https://")) return url;
        if (base == null || base.isEmpty()) return url;
        try {
            return URI.create(base).resolve(url).toString();
        } catch (Exception e) {
            if (base.endsWith("/") && url.startsWith("/")) return base + url.substring(1);
            if (!base.endsWith("/") && !url.startsWith("/")) return base + "/" + url;
            return base + url;
        }
    }
}
