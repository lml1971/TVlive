package com.maoge.tv;

import android.content.Context;
import android.content.pm.PackageManager;
import android.text.TextUtils;
import android.util.Base64;
import android.widget.Toast;

import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class Util {

    private Util() {
    }

    public static int dp(Context c, float dp) {
        return Math.round(dp * c.getResources().getDisplayMetrics().density);
    }

    public static void toast(Context c, String msg) {
        if (c == null || TextUtils.isEmpty(msg)) return;
        Toast.makeText(c.getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
    }

    public static boolean isTv(Context c) {
        PackageManager pm = c.getPackageManager();
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                || pm.hasSystemFeature("android.hardware.type.television");
    }

    /** 解析 TVBox 图片地址携带的 @Referer，并为豆瓣图床补齐请求头。 */
    public static Object imageUrl(String url) {
        if (url == null || url.trim().isEmpty()) return "";
        String value = url.trim();
        String referer = "";
        int marker = value.toLowerCase(Locale.US).lastIndexOf("@referer=");
        if (marker > 0) {
            referer = value.substring(marker + "@referer=".length()).trim();
            value = value.substring(0, marker).trim();
        }
        if (value.startsWith("//")) value = "https:" + value;
        String low = value.toLowerCase(Locale.US);
        if (!referer.isEmpty() || low.contains("doubanio.com") || low.contains("douban.com")) {
            return new GlideUrl(value, new LazyHeaders.Builder()
                    .addHeader("Referer", referer.isEmpty() ? "https://movie.douban.com/" : referer)
                    .addHeader("User-Agent", Net.UA)
                    .build());
        }
        return value;
    }

    public static String md5(String s) {
        return md5(s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8));
    }

    public static String md5(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(data == null ? new byte[0] : data);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(data == null ? 0 : data.length);
        }
    }

    public static String b64(String s) {
        return Base64.encodeToString(s.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    public static String unb64(String s) {
        try {
            return new String(Base64.decode(s, Base64.DEFAULT), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** Resolve a possibly relative url against a base url. */
    public static String abs(String base, String rel) {
        if (rel == null) return "";
        rel = rel.trim();
        if (rel.isEmpty()) return "";
        String low = rel.toLowerCase(Locale.US);
        if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("//")
                || low.startsWith("data:") || low.startsWith("rtmp")) {
            if (low.startsWith("//")) {
                String scheme = "http:";
                if (base != null && base.toLowerCase(Locale.US).startsWith("https://")) scheme = "https:";
                return scheme + rel;
            }
            return rel;
        }
        if (base == null || base.isEmpty()) return rel;
        try {
            URI b = URI.create(base);
            URI r = b.resolve(rel);
            return r.toString();
        } catch (Exception ignored) {
            int idx = base.lastIndexOf('/');
            if (idx > 8) return base.substring(0, idx + 1) + rel;
            return rel;
        }
    }

    public static String stripHtml(String s) {
        if (s == null) return "";
        return s.replaceAll("<[^>]+>", "").replace("&nbsp;", " ").trim();
    }

    public static String time() {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
    }

    public static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
