package com.maoge.tv;

import android.content.Context;
import android.net.Uri;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Players {

    private Players() {
    }

    public static class ParsedUrl {
        public String url = "";
        public final Map<String, String> headers = new LinkedHashMap<>();
    }

    public static ParsedUrl parse(String raw) {
        ParsedUrl p = new ParsedUrl();
        if (raw == null) return p;
        String s = raw.trim();
        int marker = indexOfIgnoreCase(s, "#headers#");
        int bar = s.indexOf('|');
        int split = marker >= 0 ? marker : bar;
        if (split <= 0) {
            p.url = s;
            return p;
        }
        p.url = s.substring(0, split).trim();
        String headerPart = s.substring(split + (marker >= 0 ? 9 : 1)).trim();
        parseHeaders(headerPart, p.headers);
        return p;
    }

    /** 同时兼容 |k=v&x=y、#headers#{JSON} 与旧式 k:v,k:v 请求头。 */
    private static void parseHeaders(String raw, Map<String, String> out) {
        if (raw == null || raw.trim().isEmpty()) return;
        String text = raw.trim();
        if (text.startsWith("{")) {
            try {
                org.json.JSONObject json = new org.json.JSONObject(text);
                java.util.Iterator<String> keys = json.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    putHeader(out, key, json.optString(key, ""));
                }
                return;
            } catch (Exception ignored) {
                // 非标准 JSON 继续走旧式分隔解析。
            }
        }
        for (String part : text.replace("{", "").replace("}", "").split("[,&]")) {
            int eq = part.indexOf('=');
            int colon = part.indexOf(':');
            int split = eq > 0 && colon > 0 ? Math.min(eq, colon) : Math.max(eq, colon);
            if (split <= 0) continue;
            putHeader(out, part.substring(0, split).replace("\"", "").trim(),
                    part.substring(split + 1).replace("\"", "").trim());
        }
    }

    private static void putHeader(Map<String, String> out, String key, String value) {
        if (key == null || key.trim().isEmpty() || value == null) return;
        String name = key.trim();
        if ("http-user-agent".equalsIgnoreCase(name)) name = "User-Agent";
        else if ("http-referrer".equalsIgnoreCase(name) || "http-referer".equalsIgnoreCase(name)) {
            name = "Referer";
        }
        String decoded = value.trim();
        try {
            decoded = URLDecoder.decode(decoded, "UTF-8");
        } catch (Exception ignored) {
        }
        out.put(name, decoded);
    }

    private static int indexOfIgnoreCase(String text, String needle) {
        return text.toLowerCase(Locale.US).indexOf(needle.toLowerCase(Locale.US));
    }

    /** 自动模式下，EXO 不原生支持的流协议先交给系统内核。 */
    static int initialEngine(Context context, String url) {
        String preference = Prefs.playerEngine(context);
        if (Prefs.PLAYER_SYSTEM.equals(preference)) return PlayerEngine.SYSTEM;
        String value = url == null ? "" : url.trim().toLowerCase(Locale.US);
        if (Prefs.PLAYER_AUTO.equals(preference)
                && (value.startsWith("rtsp://") || value.startsWith("rtp://")
                || value.startsWith("udp://") || value.startsWith("rtmp://"))) {
            return PlayerEngine.SYSTEM;
        }
        return PlayerEngine.EXO;
    }

    /** Mime types to try, in order. A null element means "let ExoPlayer sniff". */
    public static String[] modes(String url) {
        String u = url == null ? "" : url.toLowerCase(Locale.US);
        // 有些接口把格式放在参数里（?type=m3u8 / format=m3u8），也按 HLS 处理
        if (u.contains("m3u8")) return new String[]{MimeTypes.APPLICATION_M3U8};
        if (u.contains(".mpd")) return new String[]{MimeTypes.APPLICATION_MPD};
        if (u.contains(".mp4") || u.contains(".m4v")) return new String[]{MimeTypes.APPLICATION_MP4};
        if (u.contains(".flv")) return new String[]{"video/x-flv"};
        if (u.contains(".ts") || u.contains(".m2ts")) return new String[]{"video/mp2t"};
        if (u.contains(".mkv")) return new String[]{MimeTypes.APPLICATION_MATROSKA};
        if (u.contains(".mp3")) return new String[]{MimeTypes.AUDIO_MPEG};
        if (u.contains(".m4a") || u.contains(".aac")) return new String[]{MimeTypes.AUDIO_AAC};
        // php / no extension: many live sources answer with an HLS playlist, so try HLS first.
        return new String[]{MimeTypes.APPLICATION_M3U8, null};
    }

    public static ExoPlayer build(Context ctx, Map<String, String> headers) {
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(15000, 90000, 1200, 3000)
                .build();
        return build(ctx, headers, loadControl);
    }

    /**
     * 直播专用：缓冲门槛更低（一旦卡顿能更快恢复），并限制最大缓冲，
     * 避免直播越播越落后；长时间播放由 setWakeMode 保持网络唤醒。
     */
    public static ExoPlayer buildLive(Context ctx, Map<String, String> headers) {
        return buildLive(ctx, headers, null);
    }

    public static ExoPlayer buildLive(Context ctx, Map<String, String> headers, String url) {
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(4000, 30000, 800, 1000)
                .setBackBuffer(15000, false)
                .build();
        return build(ctx, headers, loadControl, isCctvStream(url));
    }

    private static boolean isCctvStream(String url) {
        if (url == null) return false;
        String host = Uri.parse(url).getHost();
        if (host == null) return false;
        host = host.toLowerCase(java.util.Locale.ROOT);
        return host.endsWith(".cntv.cn") || host.endsWith(".cctv.com");
    }

    private static ExoPlayer build(Context ctx, Map<String, String> headers,
                                   DefaultLoadControl loadControl) {
        return build(ctx, headers, loadControl, false);
    }

    private static ExoPlayer build(Context ctx, Map<String, String> headers,
                                   DefaultLoadControl loadControl, boolean cctv) {
        OkHttpDataSource.Factory http = new OkHttpDataSource.Factory(Net.player());
        String userAgent = Net.UA;
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if ("User-Agent".equalsIgnoreCase(header.getKey())
                        && !header.getValue().isEmpty()) {
                    userAgent = header.getValue();
                    break;
                }
            }
        }
        http.setUserAgent(userAgent);
        if (headers != null && !headers.isEmpty()) {
            http.setDefaultRequestProperties(headers);
        }
        DefaultMediaSourceFactory factory = new DefaultMediaSourceFactory(http);
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(ctx)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                .setEnableDecoderFallback(true);
        if (cctv) {
            // 系统内核也花屏说明共用硬解异常；央视流优先只使用设备提供的软件解码器。
            // 个别系统没有软件解码器时保留原列表，避免直接无法播放。
            renderers.setMediaCodecSelector((mimeType, requiresSecure, requiresTunneling) -> {
                List<MediaCodecInfo> all = MediaCodecSelector.DEFAULT.getDecoderInfos(
                        mimeType, requiresSecure, requiresTunneling);
                List<MediaCodecInfo> software = new ArrayList<>();
                for (MediaCodecInfo decoder : all) {
                    if (decoder.softwareOnly) software.add(decoder);
                }
                return software.isEmpty() ? all : software;
            });
            renderers.forceDisableMediaCodecAsynchronousQueueing();
        }
        ExoPlayer.Builder builder = new ExoPlayer.Builder(ctx, renderers)
                .setMediaSourceFactory(factory)
                .setLoadControl(loadControl);
        if (!cctv) {
            // 其他直播仍微调播放速率；央视保持固定速率，避免兼容设备的时间戳问题。
            builder.setLivePlaybackSpeedControl(new DefaultLivePlaybackSpeedControl.Builder().build());
        }
        ExoPlayer player = builder.build();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();
        player.setAudioAttributes(attrs, true);
        player.setHandleAudioBecomingNoisy(true);
        // 电视盒子空闲时 CPU/WiFi 会休眠，直播表现为“播放一会就断流”
        player.setWakeMode(C.WAKE_MODE_NETWORK);
        return player;
    }

    public static MediaItem item(ParsedUrl p, String mime) {
        MediaItem.Builder b = new MediaItem.Builder().setUri(Uri.parse(p.url));
        if (mime != null) b.setMimeType(mime);
        return b.build();
    }
}
