package com.maoge.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

/**
 * 首页「直播 / 点播」模块：只铺一层约 10% 透明的淡绿色，不做阴影、水珠和毛玻璃，
 * 让下面的自定义背景透上来；焦点态仅用一圈淡绿描边提示选中。
 */
public class GlassCardLayout extends LinearLayout {

    private static final float RADIUS_DP = 18f;
    /** 常态 10% 透明淡绿，焦点略提亮。 */
    private static final int FILL_NORMAL = 0x1A8FE6C0;
    private static final int FILL_FOCUSED = 0x338FE6C0;
    private static final int STROKE_FOCUSED = 0xCC9BF5DA;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bodyPath = new Path();
    private final RectF bodyRect = new RectF();
    private boolean focused;

    public GlassCardLayout(Context context) {
        this(context, null);
    }

    public GlassCardLayout(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        // 背景由 onDraw 绘制，必须显式允许走 onDraw
        setWillNotDraw(false);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        bodyRect.set(0, 0, w, h);
        bodyPath.reset();
        bodyPath.addRoundRect(bodyRect, dp(RADIUS_DP), dp(RADIUS_DP), Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (bodyRect.isEmpty()) return;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(focused ? FILL_FOCUSED : FILL_NORMAL);
        canvas.drawPath(bodyPath, paint);
        if (focused) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setColor(STROKE_FOCUSED);
            canvas.drawPath(bodyPath, paint);
        }
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction,
                                  @Nullable android.graphics.Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        focused = gainFocus;
        invalidate();
    }
}
