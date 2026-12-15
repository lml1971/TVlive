package com.maoge.tv;

import android.app.Activity;
import android.graphics.Color;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.text.Layout;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 直播 / 点播共用的顶部状态层：
 * - 跑马灯与右上角日期时间互斥：跑马灯滚动时隐藏日期时间，一轮结束显示日期时间；
 * - 右下角实时网速；
 * - 每次页面可见时重新拉取跑马灯文本，拉取成功才开始滚动。
 */
final class Hud {

    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat dateFmt =
            new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault());

    private final View marqueeBar;
    private final TextView marquee;
    private final TextView dateTime;
    private final TextView speed;

    private boolean active;
    private boolean speedVisible = true;
    private long lastRxBytes = -1;
    private String lastSpeedText = "";
    private String lastDateText = "";
    private String lastMarqueeText = "";

    Hud(Activity activity) {
        this.activity = activity;
        marqueeBar = activity.findViewById(R.id.marqueeBar);
        marquee = activity.findViewById(R.id.tvMarquee);
        dateTime = activity.findViewById(R.id.tvDateTime);
        speed = activity.findViewById(R.id.tvSpeed);
    }

    /** 页面可见时调用：重新拉取文本，成功后开始跑马灯。 */
    void start() {
        if (marqueeBar == null || marquee == null || dateTime == null) return;
        handler.removeCallbacksAndMessages(null);
        if (marquee != null) marquee.animate().cancel();
        active = true;
        marqueeBar.setVisibility(View.GONE);
        dateTime.setVisibility(View.VISIBLE);
        lastMarqueeText = "";
        Notice.load(activity, ok -> activity.runOnUiThread(() -> {
            if (!active) return;
            if (ok && Notice.text() != null && !Notice.text().isEmpty()) {
                runCycle();
            } else {
                showDateTime();
            }
        }));
    }

    /** 页面不可见时调用：停止动画并显示日期时间。 */
    void stop() {
        active = false;
        handler.removeCallbacksAndMessages(null);
        if (marquee != null) marquee.animate().cancel();
        if (marqueeBar != null) marqueeBar.setVisibility(View.GONE);
        showDateTime();
    }

    void tick() {
        updateDate();
        updateSpeed();
    }

    void setSpeedVisible(boolean visible) {
        speedVisible = visible;
        if (speed != null) {
            if (visible && !lastSpeedText.isEmpty()) speed.setText(lastSpeedText);
            speed.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void runCycle() {
        if (!active || marqueeBar == null || marquee == null) return;
        String text = Notice.text();
        if (text == null || text.trim().isEmpty()) {
            showDateTime();
            return;
        }
        if (!text.equals(lastMarqueeText)) {
            lastMarqueeText = text;
            marquee.setText(text);
            applyMarqueeStyle();
        }
        marqueeBar.setVisibility(View.VISIBLE);
        if (dateTime != null) dateTime.setVisibility(View.GONE);
        marquee.post(this::animate);
    }

    /** 字号与颜色随远程配置走；配置缺省时保持布局里的默认样式。 */
    private void applyMarqueeStyle() {
        if (marquee == null) return;
        float sp = Notice.sizeSp();
        if (sp > 0) {
            marquee.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        }
        String color = Notice.colorHex();
        if (color != null && !color.isEmpty()) {
            try {
                marquee.setTextColor(Color.parseColor(color));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void animate() {
        if (!active || marqueeBar == null || marquee == null) return;
        int parent = marqueeBar.getWidth();
        // wrap_content 在 FrameLayout 中会被限制为屏宽，长公告因此只显示/滚动前半段。
        // 先按原始文本计算不受父布局限制的完整宽度，再请求重新布局。
        int fullWidth = (int) Math.ceil(Layout.getDesiredWidth(
                marquee.getText(), marquee.getPaint()))
                + marquee.getCompoundPaddingLeft() + marquee.getCompoundPaddingRight();
        fullWidth = Math.max(1, fullWidth);
        if (marquee.getWidth() != fullWidth) {
            ViewGroup.LayoutParams lp = marquee.getLayoutParams();
            lp.width = fullWidth;
            marquee.setLayoutParams(lp);
            marquee.post(this::animate);
            return;
        }
        int tw = marquee.getWidth();
        if (parent <= 0 || tw <= 0) {
            handler.postDelayed(this::animate, 1000);
            return;
        }
        float density = activity.getResources().getDisplayMetrics().density;
        long duration = (long) ((parent + tw) / density
                / Math.max(20, Notice.speedDp()) * 1000f);
        marquee.setTranslationX(parent);
        marquee.animate()
                .translationX(-tw)
                .setDuration(Math.max(5000L, duration))
                .setInterpolator(new LinearInterpolator())
                .withEndAction(() -> {
                    if (!active) return;
                    marqueeBar.setVisibility(View.GONE);
                    showDateTime();
                    // 间隔期间显示日期时间，下一轮再滚动
                    handler.postDelayed(this::runCycle, Notice.intervalMs());
                })
                .start();
    }

    private void showDateTime() {
        if (dateTime != null) dateTime.setVisibility(View.VISIBLE);
    }

    private void updateDate() {
        if (dateTime == null) return;
        String text = dateFmt.format(new Date());
        if (!text.equals(lastDateText)) {
            lastDateText = text;
            dateTime.setText(text);
        }
    }

    private void updateSpeed() {
        if (speed == null) return;
        long now = rxBytes();
        if (now < 0 || lastRxBytes < 0) {
            // 部分电视盒子不支持 TrafficStats，或第一次采样，先显示 0 避免整块消失
            if (now >= 0) lastRxBytes = now;
            if (!"0 KB/s".equals(lastSpeedText)) {
                lastSpeedText = "0 KB/s";
                if (speedVisible) speed.setText(lastSpeedText);
            }
            return;
        }
        if (now >= lastRxBytes) {
            String text = formatSpeed(now - lastRxBytes);
            if (!text.equals(lastSpeedText)) {
                lastSpeedText = text;
                if (speedVisible) speed.setText(text);
            }
        }
        lastRxBytes = now;
    }

    private long rxBytes() {
        try {
            long b = TrafficStats.getUidRxBytes(Process.myUid());
            return b < 0 ? TrafficStats.getTotalRxBytes() : b;
        } catch (Throwable e) {
            return TrafficStats.getTotalRxBytes();
        }
    }

    private String formatSpeed(long bytesPerSec) {
        if (bytesPerSec < 1024) return "0 KB/s";
        if (bytesPerSec < 1024 * 1024) return (bytesPerSec / 1024) + " KB/s";
        return String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1048576.0);
    }
}
