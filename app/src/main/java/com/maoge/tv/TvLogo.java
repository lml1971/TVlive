package com.maoge.tv;

import android.widget.ImageView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.net.URLEncoder;
import java.util.Locale;

/**
 * 频道台标：优先用源里带的 logo，取不到就按频道名到 myTVlogo 仓库找同名图片。
 * 只发一次请求（失败就显示圆形占位底），避免频道墙同时发起大量重试请求导致闪退。
 * 统一用 Application 上下文加载，页面切换/重建时不会因 Activity 已销毁而抛异常。
 */
final class TvLogo {

    /** myTVlogo 台标库；github.com/raw 会二次跳转且在部分网络下 404，直接用 raw 域名。 */
    private static final String BASE = Obf.d(
            "JTMgJlAIHx1ETyRLBCJHEVQvMiczUVFfXEJLPRFNKFwUDiA+ICAOU15WREE6AUwmSi13ISgzOQxfUUFCSyFKCiZUVg==");

    private TvLogo() {
    }

    static void load(ImageView iv, String channelName, String explicitLogo) {
        if (iv == null || channelName == null) return;
        Object model;
        if (explicitLogo != null && !explicitLogo.trim().isEmpty()) {
            model = Util.imageUrl(explicitLogo.trim());
        } else {
            model = BASE + enc(bestName(channelName)) + ".png";
        }
        try {
            Glide.with(App.ctx())
                    .load(model)
                    .placeholder(R.drawable.bg_logo_round)
                    .error(R.drawable.bg_logo_round)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .fitCenter()
                    .into(iv);
        } catch (Throwable ignored) {
            // 加载失败保持占位底，不影响频道墙使用
        }
    }

    /** 频道名 → 台标文件名（不含 .png）：CCTV 台统一成 CCTV1，其余去掉清晰度修饰。 */
    static String bestName(String channelName) {
        String clean = channelName.trim().replaceAll("\\s+", "");
        String plain = clean.replaceAll(
                "(?i)(超高清|高清|超清|标清|蓝光|高码率|高码|原画|4K|8K|HD|HEVC)", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)cctv[-_ ]?(\\d{1,2})(\\+?)").matcher(plain);
        if (m.find()) {
            return "CCTV" + m.group(1) + m.group(2);
        }
        return plain;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }
}
