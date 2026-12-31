package com.maoge.tv;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.SeekBar;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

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

    /** 仅设置、点播等普通页面开启；直播/播放器的自定义方向键逻辑不受影响。 */
    protected boolean dpadFocusFallback() {
        return false;
    }

    /** 子类可返回明确的目标焦点（如设置页的双列导航）；返回 null 时走系统 / 几何查找。 */
    protected View findDirectFocus(View current, int direction) {
        return null;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!dpadFocusFallback() || event.getAction() != KeyEvent.ACTION_DOWN) {
            return super.dispatchKeyEvent(event);
        }
        int direction = dpadDirection(event.getKeyCode());
        if (direction == 0) return super.dispatchKeyEvent(event);

        View before = getCurrentFocus();
        View direct = findDirectFocus(before, direction);
        if (direct != null) {
            if (direct == before) return true;
            if (direct.requestFocus()) return true;
        }
        boolean handled = super.dispatchKeyEvent(event);
        if (getCurrentFocus() != before) return true;
        // 系统焦点搜索在双列、横向滚动和列表边缘偶尔会原地不动，再按屏幕位置找一次。
        View target = findDirectionalFocus(before, direction);
        if (target != null && target.requestFocus()) return true;
        return handled;
    }

    private static int dpadDirection(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return View.FOCUS_LEFT;
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return View.FOCUS_RIGHT;
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return View.FOCUS_UP;
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return View.FOCUS_DOWN;
        return 0;
    }

    private View findDirectionalFocus(View current, int direction) {
        List<View> candidates = new ArrayList<>();
        collectFocusTargets(getWindow().getDecorView(), candidates);
        candidates.remove(current);
        if (candidates.isEmpty()) return null;

        Rect origin = new Rect();
        if (current == null || !current.getGlobalVisibleRect(origin)) {
            View first = null;
            int firstScore = Integer.MAX_VALUE;
            for (View candidate : candidates) {
                Rect rect = new Rect();
                if (!candidate.getGlobalVisibleRect(rect)) continue;
                int score = rect.top * 4 + rect.left;
                if (score < firstScore) {
                    first = candidate;
                    firstScore = score;
                }
            }
            return first;
        }

        View best = null;
        float bestScore = Float.MAX_VALUE;
        boolean horizontal = direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT;
        for (View candidate : candidates) {
            Rect rect = new Rect();
            if (!candidate.getGlobalVisibleRect(rect)) continue;
            float dx = rect.centerX() - origin.centerX();
            float dy = rect.centerY() - origin.centerY();
            if (direction == View.FOCUS_LEFT && dx >= 0) continue;
            if (direction == View.FOCUS_RIGHT && dx <= 0) continue;
            if (direction == View.FOCUS_UP && dy >= 0) continue;
            if (direction == View.FOCUS_DOWN && dy <= 0) continue;
            float major = Math.abs(horizontal ? dx : dy);
            float minor = Math.abs(horizontal ? dy : dx);
            boolean sameLane = horizontal
                    ? rect.top < origin.bottom && rect.bottom > origin.top
                    : rect.left < origin.right && rect.right > origin.left;
            float score = major + minor * (sameLane ? 2f : 8f);
            if (score < bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    protected static void collectFocusTargets(View view, List<View> out) {
        if (!view.isShown()) return;
        if (view.isFocusable() && view.isEnabled() && view.getWidth() > 0 && view.getHeight() > 0
                && (view.isClickable() || view instanceof EditText || view instanceof SeekBar)) {
            out.add(view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectFocusTargets(group.getChildAt(i), out);
            }
        }
    }
}
