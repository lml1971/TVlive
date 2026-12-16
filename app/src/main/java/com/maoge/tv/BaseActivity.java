package com.maoge.tv;

import android.content.Context;
import android.content.res.Configuration;
import android.util.DisplayMetrics;

import androidx.appcompat.app.AppCompatActivity;

/** 大屏保持原尺寸，小屏按同一比例缩放 dp 图标和 sp 字体，并保留系统显示/字体设置。 */
public abstract class BaseActivity extends AppCompatActivity {

    private static final float LARGE_SCREEN_SHORT_SIDE_DP = 540f;
    private static final float MIN_SCALE = 0.78f;

    @Override
    protected void attachBaseContext(Context base) {
        Configuration current = base.getResources().getConfiguration();
        float shortSideDp = Math.min(current.screenWidthDp, current.screenHeightDp);
        if (shortSideDp <= 0 || shortSideDp >= LARGE_SCREEN_SHORT_SIDE_DP) {
            super.attachBaseContext(base);
            return;
        }
        float scale = Math.max(MIN_SCALE, shortSideDp / LARGE_SCREEN_SHORT_SIDE_DP);
        DisplayMetrics metrics = base.getResources().getDisplayMetrics();
        Configuration override = new Configuration(current);
        override.densityDpi = Math.max(1, Math.round(metrics.densityDpi * scale));
        super.attachBaseContext(base.createConfigurationContext(override));
    }
}
