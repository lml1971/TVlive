package com.maoge.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

/**
 * 首页「直播 / 点播」模块卡片：约 10% 透明的淡绿玻璃底，边缘带淡阴影，
 * 表面有几颗忽隐忽现的水珠，焦点态描边提亮。
 */
public class GlassCardLayout extends LinearLayout {

    private static final float RADIUS_DP = 20f;

    /** 水珠：x 比例、y 比例、半径(dp)、相位，位置固定但透明度周期变化。 */
    private static final float[][] DROPS = {
            {0.16f, 0.24f, 7f, 0.0f},
            {0.30f, 0.72f, 4f, 1.2f},
            {0.48f, 0.16f, 5f, 2.5f},
            {0.68f, 0.44f, 8f, 3.4f},
            {0.82f, 0.78f, 5f, 4.6f},
            {0.56f, 0.62f, 3f, 5.4f},
            {0.88f, 0.30f, 4f, 0.8f}
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dropPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bodyPath = new Path();
    private final RectF bodyRect = new RectF();
    private final RectF innerRect = new RectF();
    private final Shader[] dropShaders = new Shader[DROPS.length];
    private Shader bodyShader;
    private Shader sheenShader;
    private ValueAnimator animator;
    private float phase;
    private boolean focused;

    public GlassCardLayout(Context context) {
        this(context, null);
    }

    public GlassCardLayout(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        // 背景全部由 onDraw 绘制，必须显式允许走 onDraw
        setWillNotDraw(false);
        dotPaint.setColor(0xCCFFFFFF);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float inset = dp(1.5f);
        bodyRect.set(inset, inset, w - inset, h - inset);
        bodyPath.reset();
        bodyPath.addRoundRect(bodyRect, dp(RADIUS_DP), dp(RADIUS_DP), Path.Direction.CW);
        for (int i = 0; i < DROPS.length; i++) {
            float r = dp(DROPS[i][2]);
            dropShaders[i] = new RadialGradient(0, 0, r,
                    new int[]{0xC2EAFFF7, 0x6AD9FFF1, 0x0AF2FFFA},
                    new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
        }
        rebuildShaders();
    }

    /** 玻璃底和高光只跟尺寸/焦点有关，缓存起来避免每帧新建。 */
    private void rebuildShaders() {
        bodyShader = new LinearGradient(0, bodyRect.top, 0, bodyRect.bottom,
                focused ? 0x33ABF2D8 : 0x26ABF2D8,
                focused ? 0x1AABF2D8 : 0x12ABF2D8, Shader.TileMode.CLAMP);
        sheenShader = new LinearGradient(bodyRect.left, bodyRect.top,
                bodyRect.right, bodyRect.bottom,
                focused ? 0x16FFFFFF : 0x0DFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (bodyRect.isEmpty()) return;
        float radius = dp(RADIUS_DP);

        // 1. 玻璃底：淡绿渐变，整体约 10% 透明度，焦点时略亮
        paint.setShader(bodyShader);
        canvas.drawPath(bodyPath, paint);

        // 2. 左上角一抹高光，增强毛玻璃质感
        paint.setShader(sheenShader);
        canvas.drawPath(bodyPath, paint);
        paint.setShader(null);

        // 3. 水珠：透明度按正弦周期起伏，看起来忽隐忽现
        canvas.save();
        canvas.clipPath(bodyPath);
        for (int i = 0; i < DROPS.length; i++) {
            Shader shader = dropShaders[i];
            if (shader == null) continue;
            float[] drop = DROPS[i];
            float fade = 0.15f + 0.85f * (0.5f + 0.5f * (float) Math.sin(phase + drop[3]));
            float bob = (float) Math.sin(phase * 0.6f + drop[3]) * dp(1.5f);
            float cx = bodyRect.left + bodyRect.width() * drop[0];
            float cy = bodyRect.top + bodyRect.height() * drop[1] + bob;
            float r = dp(drop[2]);
            dropPaint.setShader(shader);
            dropPaint.setAlpha((int) (255 * fade * 0.85f));
            canvas.save();
            canvas.translate(cx, cy);
            canvas.drawCircle(0, 0, r, dropPaint);
            dotPaint.setAlpha((int) (255 * fade * 0.45f));
            canvas.drawCircle(-r * 0.32f, -r * 0.34f, r * 0.22f, dotPaint);
            canvas.restore();
        }
        canvas.restore();

        // 4. 边缘淡阴影：向内收的一圈深色描边
        canvas.save();
        canvas.clipPath(bodyPath);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(16));
        paint.setColor(0x3800070C);
        innerRect.set(bodyRect);
        innerRect.inset(dp(8), dp(8));
        canvas.drawRoundRect(innerRect, radius - dp(6), radius - dp(6), paint);
        canvas.restore();

        // 5. 玻璃边框：焦点态更亮更粗
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(focused ? dp(2) : dp(1));
        paint.setColor(focused ? 0xD19BF5DA : 0x469BF5DA);
        canvas.drawPath(bodyPath, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction,
                                  @Nullable android.graphics.Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        focused = gainFocus;
        if (!bodyRect.isEmpty()) rebuildShaders();
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startDrops();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopDrops();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == View.VISIBLE) startDrops();
        else stopDrops();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (changedView != this) return;
        if (visibility == View.VISIBLE) startDrops();
        else stopDrops();
    }

    private void startDrops() {
        if (animator != null) return;
        if (getVisibility() != View.VISIBLE || getWindowVisibility() != View.VISIBLE) return;
        animator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
        animator.setDuration(7200);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void stopDrops() {
        if (animator == null) return;
        animator.cancel();
        animator = null;
    }
}
