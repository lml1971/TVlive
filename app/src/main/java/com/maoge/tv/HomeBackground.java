package com.maoge.tv;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;

final class HomeBackground {

    /** 自定义图片样式：下标 0~3 是内置渐变，4 使用用户填写的图片。 */
    static final int STYLE_CUSTOM = 4;

    private static final String[] LABELS = {"深空蓝", "暮光紫", "孔雀绿", "落日橙", "自定义"};
    private static final int[][] COLORS = {
            {0xFF173454, 0xFF091726, 0xFF03070D},
            {0xFF3B2458, 0xFF1B132D, 0xFF08060F},
            {0xFF164A42, 0xFF0B2928, 0xFF041211},
            {0xFF59371F, 0xFF2A1912, 0xFF100906}
    };

    private HomeBackground() {
    }

    static int count() {
        return LABELS.length;
    }

    static String label(int style) {
        return LABELS[Math.max(0, Math.min(LABELS.length - 1, style))];
    }

    /** 应用启动页背景：自定义图片加载失败或未设置时回退到深空蓝渐变。 */
    static void apply(Context context, View view) {
        if (view == null) return;
        int style = Math.max(0, Math.min(LABELS.length - 1, Prefs.homeBackgroundStyle(context)));
        int alpha = Math.round(Prefs.homeBackgroundAlpha(context) * 255f / 100f);
        String custom = style == STYLE_CUSTOM ? Prefs.homeBackgroundCustomUrl(context) : "";
        // 先铺渐变兜底，图片加载完成后再替换，避免切换时闪黑
        view.setBackground(gradient(style == STYLE_CUSTOM ? 0 : style, alpha));
        if (custom.isEmpty()) return;
        final String url = custom;
        final int imageAlpha = alpha;
        Glide.with(view).asDrawable().load(url).into(new CustomTarget<Drawable>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource,
                                        @Nullable Transition<? super Drawable> transition) {
                // 加载期间用户可能又改了样式，过期结果直接丢弃
                if (Prefs.homeBackgroundStyle(context) != STYLE_CUSTOM
                        || !url.equals(Prefs.homeBackgroundCustomUrl(context))) {
                    return;
                }
                resource.setAlpha(imageAlpha);
                view.setBackground(resource);
            }

            @Override
            public void onLoadCleared(@Nullable Drawable placeholder) {
            }
        });
    }

    private static GradientDrawable gradient(int style, int alpha) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, COLORS[style]);
        drawable.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        drawable.setAlpha(alpha);
        return drawable;
    }
}
