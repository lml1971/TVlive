package com.github.catvod.net;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** 兼容 jar 爬虫常用的 OkHttp 工具方法。 */
public final class OkHttp {

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final MediaType FORM = MediaType.parse("application/x-www-form-urlencoded");
    private static volatile OkHttpClient client;

    private OkHttp() {
    }

    public static OkHttpClient client() {
        if (client == null) {
            synchronized (OkHttp.class) {
                if (client == null) {
                    client = new OkHttpClient.Builder()
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(20, TimeUnit.SECONDS)
                            .writeTimeout(20, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .retryOnConnectionFailure(true)
                            .build();
                }
            }
        }
        return client;
    }

    public static String string(String url) {
        return string(url, null, null);
    }

    public static String string(String url, Map<String, String> headers) {
        return string(url, headers, null);
    }

    public static String string(String url, Map<String, String> headers, Map<String, String> params) {
        try {
            Request.Builder b = new Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 9; SmartTV)");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) b.header(e.getKey(), e.getValue());
                }
            }
            if (params != null && !params.isEmpty()) {
                FormBody.Builder fb = new FormBody.Builder();
                for (Map.Entry<String, String> e : params.entrySet()) {
                    fb.add(e.getKey(), e.getValue() == null ? "" : e.getValue());
                }
                b.post(fb.build());
            }
            try (Response resp = client().newCall(b.build()).execute()) {
                ResponseBody body = resp.body();
                return body == null ? "" : body.string();
            }
        } catch (Exception e) {
            return "";
        }
    }

    public static String get(String url) {
        return string(url);
    }

    public static String get(String url, Map<String, String> headers) {
        return string(url, headers);
    }

    public static String post(String url, Map<String, String> headers) {
        return string(url, headers, null);
    }

    public static String post(String url, String body) {
        return post(url, body, null);
    }

    public static String post(String url, String body, Map<String, String> headers) {
        try {
            RequestBody rb;
            String b = body == null ? "" : body;
            if (b.trim().startsWith("{") || b.trim().startsWith("[")) {
                rb = RequestBody.create(b, JSON);
            } else {
                rb = RequestBody.create(b, FORM);
            }
            Request.Builder r = new Request.Builder().url(url).post(rb)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 9; SmartTV)");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) r.header(e.getKey(), e.getValue());
                }
            }
            try (Response resp = client().newCall(r.build()).execute()) {
                ResponseBody rb2 = resp.body();
                return rb2 == null ? "" : rb2.string();
            }
        } catch (Exception e) {
            return "";
        }
    }

    public static Response newCall(String url, Map<String, String> headers) throws IOException {
        Request.Builder b = new Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 9; SmartTV)");
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) b.header(e.getKey(), e.getValue());
            }
        }
        return client().newCall(b.build()).execute();
    }
}
