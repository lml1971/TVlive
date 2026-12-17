package com.maoge.tv;

import androidx.annotation.NonNull;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class Net {

    public static final String UA = "Mozilla/5.0 (Linux; Android 9; SmartTV) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";

    private static volatile OkHttpClient apiClient;
    private static volatile OkHttpClient playerClient;
    private static volatile OkHttpClient quickClient;

    /**
     * 本地 HLS 代理跑在 127.0.0.1，必须直连。系统/VPN 设置的全局代理若接管回环地址，
     * 会导致 ExoPlayer 拉不到本地 m3u8，表现为“解析成功但一直缓冲/不出图像”。
     */
    private static final ProxySelector LOOPBACK_DIRECT = new ProxySelector() {
        private final ProxySelector def = ProxySelector.getDefault();

        @Override
        public List<Proxy> select(URI uri) {
            String host = uri == null ? null : uri.getHost();
            if (host != null && (host.equals("127.0.0.1")
                    || host.equalsIgnoreCase("localhost")
                    || host.startsWith("127."))) {
                return Collections.singletonList(Proxy.NO_PROXY);
            }
            if (def == null) return Collections.singletonList(Proxy.NO_PROXY);
            try {
                return def.select(uri);
            } catch (Exception e) {
                return Collections.singletonList(Proxy.NO_PROXY);
            }
        }

        @Override
        public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
            if (def != null) {
                try {
                    def.connectFailed(uri, sa, ioe);
                } catch (Exception ignored) {
                }
            }
        }
    };

    private Net() {
    }

    public static OkHttpClient api() {
        if (apiClient == null) {
            synchronized (Net.class) {
                if (apiClient == null) {
                    apiClient = new OkHttpClient.Builder()
                            .connectTimeout(9, TimeUnit.SECONDS)
                            .readTimeout(18, TimeUnit.SECONDS)
                            .writeTimeout(18, TimeUnit.SECONDS)
                            .callTimeout(30, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .retryOnConnectionFailure(true)
                            .build();
                }
            }
        }
        return apiClient;
    }

    public static OkHttpClient player() {
        if (playerClient == null) {
            synchronized (Net.class) {
                if (playerClient == null) {
                    playerClient = api().newBuilder()
                            .callTimeout(0, TimeUnit.MILLISECONDS)
                            .readTimeout(20, TimeUnit.SECONDS)
                            .proxySelector(LOOPBACK_DIRECT)
                            .build();
                }
            }
        }
        return playerClient;
    }

    public static String get(String url) throws IOException {
        return getWithHeaders(url, null);
    }

    public static String getQuick(String url) throws IOException {
        return getQuickWithHeaders(url, null);
    }

    public static String get(String url, String referer) throws IOException {
        Players.ParsedUrl parsed = Players.parse(url);
        if (referer != null && !referer.isEmpty()) parsed.headers.put("Referer", referer);
        return GET(api(), parsed.url, parsed.headers);
    }

    private static String getWithHeaders(String url, Map<String, String> headers) throws IOException {
        Players.ParsedUrl parsed = Players.parse(url);
        if (headers != null) parsed.headers.putAll(headers);
        return GET(api(), parsed.url, parsed.headers);
    }

    private static String getQuickWithHeaders(String url, Map<String, String> headers) throws IOException {
        Players.ParsedUrl parsed = Players.parse(url);
        if (headers != null) parsed.headers.putAll(headers);
        if (quickClient == null) {
            synchronized (Net.class) {
                if (quickClient == null) {
                    quickClient = api().newBuilder()
                            .callTimeout(13, TimeUnit.SECONDS)
                            .readTimeout(13, TimeUnit.SECONDS)
                            .connectTimeout(7, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return GET(quickClient, parsed.url, parsed.headers);
    }

    private static String GET(OkHttpClient client, String url, Map<String, String> headers) throws IOException {
        if (LocalConfig.isLocal(url)) return readLocal(url);
        try {
            return execute(client, url, headers, false);
        } catch (IOException e) {
            if (!isNetworkError(e)) throw e; // HTTP 404/403 这类状态错误不重试
        }
        IOException last;
        // 第二轮：强制 HTTP/1.1 且不复用连接，规避老 CMS 的 keep-alive 重置（connection closed）
        OkHttpClient h1 = client.newBuilder()
                .protocols(Collections.singletonList(okhttp3.Protocol.HTTP_1_1))
                .build();
        try {
            return execute(h1, url, headers, true);
        } catch (IOException e) {
            last = e;
        }
        // 第三轮：绕过系统/VPN 的 HTTP 代理直连
        OkHttpClient direct = h1.newBuilder().proxy(Proxy.NO_PROXY).build();
        try {
            return execute(direct, url, headers, true);
        } catch (IOException e) {
            last = e;
        }
        // 第四轮：老 CMS 的证书链/TLS 版本不兼容（Read error: ssl=...），用宽松 TLS 再试
        if (isSslError(last)) {
            try {
                return execute(insecure(direct), url, headers, true);
            } catch (IOException e) {
                last = e;
            }
        }
        // 第五轮：很多 CMS 同时提供 http，https 握手失败时回退 http
        if (url.startsWith("https://")) {
            return execute(direct, "http://" + url.substring(8), headers, true);
        }
        throw last;
    }

    private static boolean isSslError(IOException e) {
        String m = e.getMessage();
        if (m == null) return false;
        String s = m.toLowerCase();
        return s.contains("ssl") || s.contains("certificate") || s.contains("handshake")
                || s.contains("tls") || s.contains("protocol");
    }

    /** 仅在前面几轮都失败后才使用：兼容老采集站的证书/TLS 问题，不用于账号类请求。 */
    private static OkHttpClient insecure(OkHttpClient base) {
        try {
            final javax.net.ssl.X509TrustManager tm = new javax.net.ssl.X509TrustManager() {
                @Override
                public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a) {
                }

                @Override
                public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a) {
                }

                @Override
                public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                    return new java.security.cert.X509Certificate[0];
                }
            };
            javax.net.ssl.SSLContext sc = javax.net.ssl.SSLContext.getInstance("TLS");
            sc.init(null, new javax.net.ssl.TrustManager[]{tm}, new java.security.SecureRandom());
            return base.newBuilder()
                    .sslSocketFactory(sc.getSocketFactory(), tm)
                    .hostnameVerifier((h, s) -> true)
                    .build();
        } catch (Exception e) {
            return base;
        }
    }

    private static String execute(OkHttpClient client, String url, Map<String, String> headers,
                                  boolean noReuse) throws IOException {
        Request.Builder b = new Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Accept", "*/*")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
        if (noReuse) b.header("Connection", "close");
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey() != null && !header.getKey().trim().isEmpty()
                        && header.getValue() != null) {
                    b.header(header.getKey(), header.getValue());
                }
            }
        }
        try (Response resp = client.newCall(b.build()).execute()) {
            if (!resp.isSuccessful()) {
                throw new IOException("HTTP " + resp.code());
            }
            ResponseBody body = resp.body();
            if (body == null) return "";
            return decode(body.bytes(), body.contentType());
        } catch (IOException e) {
            // 把出错的主机名带进提示，便于判断是“源失效”还是“某类站点统一被网络拦截”
            String msg = e.getMessage();
            if (msg == null || msg.isEmpty()) msg = e.getClass().getSimpleName();
            String host = hostOf(url);
            if (!msg.startsWith("HTTP ") && !host.isEmpty() && !msg.contains(host)) {
                throw new IOException(msg + " [" + host + "]", e);
            }
            throw e;
        }
    }

    private static boolean isNetworkError(IOException e) {
        String m = e.getMessage();
        return m == null || !m.startsWith("HTTP ");
    }

    private static String hostOf(String url) {
        try {
            String h = new URI(url).getHost();
            return h == null ? "" : h;
        } catch (Exception e) {
            return "";
        }
    }

    /** Try several mirrors for gh-proxy style urls. */
    public static String getSmart(String url) throws IOException {
        return smart(url, false);
    }

    public static String getSmartQuick(String url) throws IOException {
        return smart(url, true);
    }

    private static String smart(String url, boolean quick) throws IOException {
        Players.ParsedUrl parsed = Players.parse(url);
        List<String> candidates = new ArrayList<>();
        candidates.add(parsed.url);
        String m = stripProxy(parsed.url);
        if (!m.equals(parsed.url)) candidates.add(m);
        IOException last = null;
        for (String u : candidates) {
            try {
                return quick ? getQuickWithHeaders(u, parsed.headers)
                        : getWithHeaders(u, parsed.headers);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null ? new IOException("empty url") : last;
    }

    static String stripProxy(String url) {
        String[] prefixes = {
                Obf.d("JTMgJlAIHx1RRn4VESRLAA8uKDl5"), Obf.d("JTMgJhkdH1VeAyMXDDNKV0IiKns="),
                Obf.d("JTMgJlAIHx1RRn4VESRLAA8iNTN5"), Obf.d("JTMgJhkdH1VeAyMXDDNKV04/IHs="),
                Obf.d("JTMgJlAIHx1RRycNFikdFE4oPi14W0tKHQ=="), Obf.d("JTMgJlAIHx1RRiMXDDNKV08oM3s=")
        };
        for (String p : prefixes) {
            if (url.startsWith(p)) return url.substring(p.length());
        }
        return url;
    }

    public static JSONObject getJson(String url) throws IOException, JSONException {
        String text = getSmart(url);
        text = JsonUtil.clean(text);
        return new JSONObject(text);
    }

    private static String decode(byte[] data, MediaType type) {
        if (data == null) return "";
        Charset cs = null;
        if (type != null) cs = type.charset(StandardCharsets.UTF_8);
        String text;
        if (cs != null) {
            text = new String(data, cs);
        } else {
            text = decodeUtf8OrGbk(data);
        }
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
        return text;
    }

    private static String decodeUtf8OrGbk(byte[] data) {
        CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return dec.decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException e) {
            try {
                return new String(data, Charset.forName("GB18030"));
            } catch (Exception ex) {
                return new String(data, StandardCharsets.UTF_8);
            }
        }
    }

    /** 读取设置里导入的本地接口文件（file:// 地址）。 */
    private static String readLocal(String fileUrl) throws IOException {
        Context c = App.ctx();
        if (c == null) throw new IOException("本地文件不可用，请重新选择");
        return decode(LocalConfig.readBytes(c, fileUrl), null);
    }

    public static Request.Builder request(String url, Map<String, String> headers) {
        Request.Builder b = new Request.Builder().url(url).header("User-Agent", UA);
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    b.header(e.getKey(), e.getValue());
                }
            }
        }
        return b;
    }

    @NonNull
    public static String encode(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
