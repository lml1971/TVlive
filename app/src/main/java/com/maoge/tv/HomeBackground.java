package com.maoge.tv;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;

import java.util.Locale;

final class HomeBackground {

    /** 自定义样式：下标 0~3 是内置渐变，4 使用用户填写的图片 / 视频。 */
    static final int STYLE_CUSTOM = 4;

    private static final String[] LABELS = {"深空蓝", "暮光紫", "孔雀绿", "落日橙", "自定义"};
    private static final int[][] COLORS = {
            {0xFF173454, 0xFF091726, 0xFF03070D},
            {0xFF3B2458, 0xFF1B132D, 0xFF08060F},
            {0xFF164A42, 0xFF0B2928, 0xFF041211},
            {0xFF59371F, 0xFF2A1912, 0xFF100906}
    };
    private static final String[] VIDEO_EXT = {
            ".mp4", ".m4v", ".webm", ".mkv", ".mov", ".3gp", ".flv", ".m3u8"
    };

    private HomeBackground() {
    }

    static int count() {
        return LABELS.length;
    }

    static String label(int style) {
        return LABELS[Math.max(0, Math.min(LABELS.length - 1, style))];
    }

    /** 按扩展名判断是不是视频背景；地址带参数也能识别。 */
    static boolean isVideoUrl(String url) {
        if (url == null) return false;
        return isVideoName(url);
    }

    /** 给本地文件选择用：按文件名判断是否视频。 */
    static boolean isVideoName(String name) {
        if (name == null) return false;
        String low = name.toLowerCase(Locale.US);
        int cut = low.indexOf('?');
        if (cut > 0) low = low.substring(0, cut);
        cut = low.indexOf('#');
        if (cut > 0) low = low.substring(0, cut);
        for (String ext : VIDEO_EXT) {
            if (low.endsWith(ext)) return true;
        }
        return false;
    }

    /** 应用启动页背景：图片走 Glide，视频加一层循环播放的静音视频层。 */
    static void apply(Context context, View view) {
        if (view == null) return;
        int style = Math.max(0, Math.min(LABELS.length - 1, Prefs.homeBackgroundStyle(context)));
        int alpha = Math.round(Prefs.homeBackgroundAlpha(context) * 255f / 100f);
        String custom = style == STYLE_CUSTOM ? Prefs.homeBackgroundCustomUrl(context) : "";
        boolean video = !custom.isEmpty() && isVideoUrl(custom);

        // 先铺渐变兜底：视频加载失败或图片未就绪时仍能正常显示
        view.setBackground(gradient(style == STYLE_CUSTOM ? 0 : style, alpha));

        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        VideoBackgroundView old = findVideo(group);

        if (!video) {
            if (old != null) group.removeView(old);
            if (custom.isEmpty()) return;
            loadImage(context, group, custom, alpha);
            return;
        }

        // 同一个视频只更新透明度，避免每次 onResume 都重新解码
        if (old != null && custom.equals(old.getUrl())) {
            old.setAlpha(Prefs.homeBackgroundAlpha(context) / 100f);
            old.setVisibility(View.VISIBLE);
            return;
        }
        if (old != null) group.removeView(old);
        VideoBackgroundView videoView = new VideoBackgroundView(context, custom);
        videoView.setAlpha(Prefs.homeBackgroundAlpha(context) / 100f);
        group.addView(videoView, 0, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private static void loadImage(Context context, ViewGroup group, String url, int alpha) {
        final String targetUrl = url;
        final int imageAlpha = alpha;
        Glide.with(group).asDrawable().load(url).into(new CustomTarget<Drawable>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource,
                                        @Nullable Transition<? super Drawable> transition) {
                // 加载期间用户可能又改了样式，过期结果直接丢弃
                if (Prefs.homeBackgroundStyle(context) != STYLE_CUSTOM
                        || !targetUrl.equals(Prefs.homeBackgroundCustomUrl(context))
                        || isVideoUrl(Prefs.homeBackgroundCustomUrl(context))) {
                    return;
                }
                resource.setAlpha(imageAlpha);
                group.setBackground(resource);
            }

            @Override
            public void onLoadCleared(@Nullable Drawable placeholder) {
            }
        });
    }

    private static VideoBackgroundView findVideo(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof VideoBackgroundView) return (VideoBackgroundView) child;
        }
        return null;
    }

    private static GradientDrawable gradient(int style, int alpha) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, COLORS[style]);
        drawable.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        drawable.setAlpha(alpha);
        return drawable;
    }
}
