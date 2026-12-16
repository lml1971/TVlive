package com.maoge.tv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

final class HomeBackground {

    private static final String[] LABELS = {"深空蓝", "暮光紫", "孔雀绿", "落日橙"};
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

    static void apply(Context context, View view) {
        if (view == null) return;
        int style = Math.max(0, Math.min(COLORS.length - 1, Prefs.homeBackgroundStyle(context)));
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, COLORS[style]);
        drawable.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        drawable.setAlpha(Math.round(Prefs.homeBackgroundAlpha(context) * 255f / 100f));
        view.setBackground(drawable);
    }
}
