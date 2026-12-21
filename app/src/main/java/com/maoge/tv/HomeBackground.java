package com.maoge.tv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import com.bumptech.glide.Glide;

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

    static boolean isVideoUrl(String url) {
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

    /**
     * 应用启动页背景：自定义图片 / 视频作为铺满全屏的底层，内容与模块透明叠在上面；
     * 未设置或加载失败时露出内置渐变。
     */
    static void apply(Context context, View view) {
        if (view == null) return;
        int style = Math.max(0, Math.min(LABELS.length - 1, Prefs.homeBackgroundStyle(context)));
        int alpha = Math.round(Prefs.homeBackgroundAlpha(context) * 255f / 100f);
        String custom = style == STYLE_CUSTOM ? Prefs.homeBackgroundCustomUrl(context) : "";
        boolean video = !custom.isEmpty() && isVideoUrl(custom);

        view.setBackground(gradient(style == STYLE_CUSTOM ? 0 : style, alpha));
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;

        VideoBackgroundView oldVideo = find(group, VideoBackgroundView.class);
        ImageView oldImage = find(group, ImageView.class);

        if (custom.isEmpty()) {
            if (oldVideo != null) group.removeView(oldVideo);
            if (oldImage != null) group.removeView(oldImage);
            return;
        }

        if (video) {
            if (oldImage != null) group.removeView(oldImage);
            if (oldVideo != null && custom.equals(oldVideo.getUrl())) {
                oldVideo.setAlpha(Prefs.homeBackgroundAlpha(context) / 100f);
                oldVideo.setVisibility(View.VISIBLE);
                return;
            }
            if (oldVideo != null) group.removeView(oldVideo);
            VideoBackgroundView videoView = new VideoBackgroundView(context, custom);
            videoView.setAlpha(Prefs.homeBackgroundAlpha(context) / 100f);
            group.addView(videoView, 0, matchParent());
            return;
        }

        if (oldVideo != null) group.removeView(oldVideo);
        if (oldImage != null && custom.equals(oldImage.getTag())) {
            oldImage.setAlpha(Prefs.homeBackgroundAlpha(context) / 100f);
            oldImage.setVisibility(View.VISIBLE);
            return;
        }
        if (oldImage != null) group.removeView(oldImage);
        ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setAlpha(Prefs.homeBackgroundAlpha(context) / 100f);
        image.setContentDescription("");
        image.setTag(custom);
        group.addView(image, 0, matchParent());
        Glide.with(image).load(custom).dontAnimate().into(image);
    }

    private static ViewGroup.LayoutParams matchParent() {
        return new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static <T extends View> T find(ViewGroup group, Class<T> type) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (type.isInstance(child)) return type.cast(child);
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
