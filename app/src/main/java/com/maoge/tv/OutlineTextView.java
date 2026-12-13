package com.maoge.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.TextPaint;
import android.util.AttributeSet;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;

/**
 * 带黑色描边的文字：白色/浅绿文字在白色、红色等任何背景上都能看清。
 * 先用描边画笔绘制一遍，再正常填充。
 */
public class OutlineTextView extends AppCompatTextView {

    private int strokeColor = Color.BLACK;
    private float strokeWidthDp = 2f;

    public OutlineTextView(Context context) {
        super(context);
    }

    public OutlineTextView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public OutlineTextView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        TextPaint paint = getPaint();
        Paint.Style oldStyle = paint.getStyle();
        float oldWidth = paint.getStrokeWidth();
        int oldColor = paint.getColor();

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidthDp * getResources().getDisplayMetrics().density);
        paint.setColor(strokeColor);
        super.onDraw(canvas);

        paint.setStyle(oldStyle);
        paint.setStrokeWidth(oldWidth);
        paint.setColor(oldColor);
        super.onDraw(canvas);
    }
}
