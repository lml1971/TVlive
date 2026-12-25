package com.maoge.tv;

import android.content.Context;
import android.view.KeyEvent;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 官方直播网页的站点适配，播放事件与全屏策略参考 WebViewTV 公开版本整理。
 */
final class WebSiteAdapter {

    /**
     * 伪装成电脑浏览器，但 Chrome 版本必须取设备真实内核版本。
     * 写死高版本会被网站当成伪造 UA，下发新版播放器后在老电视上直接卡顿。
     */
    static String userAgent(String defaultUa) {
        String version = "";
        if (defaultUa != null) {
            Matcher m = Pattern.compile("Chrome/([0-9]+(?:\\.[0-9]+)*)")
                    .matcher(defaultUa);
            if (m.find()) version = m.group(1);
        }
        if (version.isEmpty()) version = "80.0.0.0";
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + version + " Safari/537.36";
    }


    private static final WebSiteAdapter COMMON = new WebSiteAdapter("video", "", "");
    private static final WebSiteAdapter CCTV = new WebSiteAdapter("video",
            "[id*=\"player_pagefullscreen_\"],[id*=\"player_fullscreen_\"]", "");
    private static final WebSiteAdapter JLN = new WebSiteAdapter("#live-player", "",
            "var btn=document.getElementsByClassName('vjs-big-play-button')[0];"
                    + "if(btn){btn.click();}");

    private static volatile String template;

    final String selector;
    final String fullscreenButton;
    final String siteInit;
    final int fullscreenKey = KeyEvent.KEYCODE_F;

    private WebSiteAdapter(String selector, String fullscreenButton, String siteInit) {
        this.selector = selector;
        this.fullscreenButton = fullscreenButton;
        this.siteInit = siteInit;
    }

    static WebSiteAdapter forUrl(String url) {
        String u = url == null ? "" : url.toLowerCase(Locale.US);
        if (u.contains("jlntv.cn")) return JLN;
        if (u.contains("tv.cctv.com")) return CCTV;
        // 通用桌面播放器适配：播放后结合网页事件与原生按键进入全屏。
        if (u.contains("live.mgtv.com") || u.contains("gdtv.cn")
                || u.contains("sztv.com.cn") || u.contains("yangshipin.cn")) {
            return COMMON;
        }
        return COMMON;
    }

    String javascript(Context context) {
        try {
            return template(context)
                    .replace("%selector%", JSONObject.quote(selector))
                    .replace("%enter_fullscreen_button%", JSONObject.quote(fullscreenButton))
                    .replace("%site_init%", siteInit);
        } catch (IOException e) {
            throw new IllegalStateException("网页播放适配脚本读取失败", e);
        }
    }

    private static String template(Context context) throws IOException {
        String cached = template;
        if (cached != null) return cached;
        synchronized (WebSiteAdapter.class) {
            if (template != null) return template;
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    context.getAssets().open("webpage_adapter.js"), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            template = out.toString();
            return template;
        }
    }
}
