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
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.net.URLDecoder;
import java.util.LinkedHashMap;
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
        int bar = s.indexOf('|');
        if (bar > 0) {
            p.url = s.substring(0, bar).trim();
            String headerPart = s.substring(bar + 1);
            for (String kv : headerPart.split("&")) {
                int eq = kv.indexOf('=');
                if (eq <= 0) continue;
                String k = kv.substring(0, eq).trim();
                String v = kv.substring(eq + 1).trim();
                if (k.isEmpty()) continue;
                try {
                    v = URLDecoder.decode(v, "UTF-8");
                } catch (Exception ignored) {
                }
                p.headers.put(k, v);
            }
        } else {
            p.url = s;
        }
        return p;
    }

    /** Mime types to try, in order. A null element means "let ExoPlayer sniff". */
    public static String[] modes(String url) {
        String u = url == null ? "" : url.toLowerCase(Locale.US);
        // RTSP 直播/摄像头：交给 RtspMediaSource，并强制 RTP-over-TCP 提高 WiFi 稳定性
        if (u.startsWith("rtsp://") || u.contains(".sdp")) {
            return new String[]{MimeTypes.APPLICATION_RTSP};
        }
        // 有些接口把格式放在参数里（?type=m3u8 / format=m3u8），也按 HLS 处理
        if (u.contains("m3u8") || u.contains(".m3u")) return new String[]{MimeTypes.APPLICATION_M3U8};
        if (u.contains(".mpd")) return new String[]{MimeTypes.APPLICATION_MPD};
        if (u.contains(".mp4") || u.contains(".m4v")) return new String[]{MimeTypes.APPLICATION_MP4};
        if (u.contains(".flv")) return new String[]{"video/x-flv"};
        if (u.contains(".ts") || u.contains(".m2ts")) return new String[]{"video/mp2t"};
        if (u.contains(".mkv")) return new String[]{MimeTypes.APPLICATION_MATROSKA};
        if (u.contains(".webm")) return new String[]{MimeTypes.APPLICATION_WEBM};
        if (u.contains(".mov") || u.contains(".3gp") || u.contains(".m4s")) return new String[]{MimeTypes.APPLICATION_MP4};
        if (u.contains(".mp3")) return new String[]{MimeTypes.AUDIO_MPEG};
        if (u.contains(".m4a") || u.contains(".aac")) return new String[]{MimeTypes.AUDIO_AAC};
        if (u.contains("=m3u8") || u.contains("=mpd")) {
            return u.contains("=mpd")
                    ? new String[]{MimeTypes.APPLICATION_MPD}
                    : new String[]{MimeTypes.APPLICATION_M3U8};
        }
        // php / no extension: many live sources answer with an HLS playlist, so try HLS first.
        return new String[]{MimeTypes.APPLICATION_M3U8, null};
    }

    /** 是否为 RTSP 地址，用于在 UI/缓冲策略上区别对待。 */
    public static boolean isRtsp(String url) {
        return url != null && url.trim().toLowerCase(Locale.US).startsWith("rtsp://");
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
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(4000, 30000, 800, 3000)
                .setBackBuffer(15000, false)
                .build();
        return build(ctx, headers, loadControl);
    }

    private static ExoPlayer build(Context ctx, Map<String, String> headers,
                                   DefaultLoadControl loadControl) {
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
        // RTSP 强制 RTP-over-TCP：UDP 在 WiFi/盒子下易丢包导致起播失败或马赛克。
        // 该改动仅限 RTSP 专属工厂，不影响 HLS / HTTP 等其它播放链路。
        DefaultMediaSourceFactory factory = new DefaultMediaSourceFactory(http)
                .setRtspMediaSourceFactory(new RtspMediaSource.Factory().setForceUseRtpTcp(true));
        ExoPlayer player = new ExoPlayer.Builder(ctx)
                .setMediaSourceFactory(factory)
                .setLoadControl(loadControl)
                // 直播时自动微调播放速率，保持贴近直播边沿，避免越播越落后、
                // 累积到源端删除旧分片后出现卡死。
                .setLivePlaybackSpeedControl(new DefaultLivePlaybackSpeedControl.Builder().build())
                .build();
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
