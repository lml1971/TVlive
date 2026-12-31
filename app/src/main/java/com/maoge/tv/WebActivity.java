package com.maoge.tv;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

/**
 * 网页点播 / 网页接口播放页：接口地址本身是网页时，用铺满屏幕的 WebView 打开。
 * 自动播放页面里的 video，并支持网页自己的全屏播放；按返回键退出。
 * 电视端提供虚拟鼠标光标，遥控方向键移动、OK 点击，解决手机版网页无法用遥控操作的问题。
 */
public class WebActivity extends BaseActivity {

    private static final float[] WEB_SPEEDS = {0.75f, 1f, 1.25f, 1.5f, 2f, 3f};

    private WebPlayerView webView;
    private View root;
    private View titleBox;
    private View cursor;
    private TextView speedChip;
    private int cursorSize;
    private float cursorX;
    private float cursorY;
    private float webRate = 1f;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final String url = getIntent().getStringExtra("url");
        String name = getIntent().getStringExtra("name");
        if (url == null || url.trim().isEmpty()) {
            Util.toast(this, "网页地址为空");
            finish();
            return;
        }
        setContentView(R.layout.activity_web);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = findViewById(R.id.webRoot);
        titleBox = findViewById(R.id.webTitleBox);
        TextView tvName = findViewById(R.id.tvWebName);
        if (name != null && !name.trim().isEmpty()) tvName.setText(name.trim());
        else tvName.setText("网页播放");
        // 标题只短暂显示，随后整页全屏
        handler.postDelayed(() -> titleBox.setVisibility(View.GONE), 4000);

        webView = findViewById(R.id.webView);
        webView.setListener(new WebPlayerView.Listener() {
            @Override
            public void onPageFinished(String url) {
                enterImmersive();
                // 网页重新加载后保持用户选过的倍速
                webView.setPlaybackRate(webRate);
            }

            @Override
            public void onVideoPlaying() {
                titleBox.setVisibility(View.GONE);
            }

            @Override
            public void onError(String message) {
                Util.toast(WebActivity.this, "网页打开失败：" + message);
            }

            @Override
            public void onFullscreenChanged(boolean fullscreen) {
                if (fullscreen) titleBox.setVisibility(View.GONE);
                setRemoteAssistVisible(!fullscreen);
                enterImmersive();
            }
        });
        setupRemoteAssist();
        try {
            webView.loadUrl(url.trim());
        } catch (Throwable e) {
            handler.removeCallbacksAndMessages(null);
            TextView hint = findViewById(R.id.tvWebHint);
            String message = e.getMessage() == null ? "网页播放内核不可用，请联网后重试" : e.getMessage();
            hint.setText(message);
            Util.toast(this, message);
        }
        enterImmersive();
    }

    /** 电视遥控：显示虚拟光标与网页倍速按钮，方向键移动光标，OK 点击网页。 */
    private void setupRemoteAssist() {
        ViewGroup rootView = (ViewGroup) root;
        cursorSize = dp(20);
        cursor = new View(this);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(0x44FFFFFF);
        ring.setStroke(dp(2), 0xFFFFFFFF);
        cursor.setBackground(ring);
        cursor.setClickable(false);
        cursor.setFocusable(false);
        rootView.addView(cursor, new FrameLayout.LayoutParams(cursorSize, cursorSize));

        speedChip = new TextView(this);
        speedChip.setText("倍速 " + formatRate(webRate));
        speedChip.setTextColor(Color.WHITE);
        speedChip.setTextSize(13);
        speedChip.setGravity(Gravity.CENTER);
        speedChip.setPadding(dp(14), dp(8), dp(14), dp(8));
        speedChip.setBackgroundResource(R.drawable.bg_chip);
        speedChip.setClickable(true);
        speedChip.setFocusable(false);
        speedChip.setOnClickListener(v -> showSpeedPicker());
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        slp.topMargin = dp(18);
        slp.rightMargin = dp(18);
        rootView.addView(speedChip, slp);

        root.post(() -> {
            cursorX = Math.max(0, root.getWidth() / 2f - cursorSize / 2f);
            cursorY = Math.max(0, root.getHeight() / 2f - cursorSize / 2f);
            applyCursor();
        });
    }

    private void setRemoteAssistVisible(boolean visible) {
        int v = visible ? View.VISIBLE : View.GONE;
        if (cursor != null) cursor.setVisibility(v);
        if (speedChip != null) speedChip.setVisibility(v);
    }

    private void applyCursor() {
        if (cursor == null) return;
        cursor.setX(cursorX);
        cursor.setY(cursorY);
    }

    private void moveCursor(int dx, int dy, int repeat) {
        if (cursor == null) return;
        int mult = repeat > 0 ? Math.min(repeat + 1, 4) : 1;
        float maxX = Math.max(0, root.getWidth() - cursorSize);
        float maxY = Math.max(0, root.getHeight() - cursorSize);
        cursorX = Math.max(0, Math.min(cursorX + dx * mult, maxX));
        cursorY = Math.max(0, Math.min(cursorY + dy * mult, maxY));
        applyCursor();
        // 光标顶到上下边缘时滚动网页，方便浏览长页面
        if (dy < 0 && cursorY <= 0) scrollWeb(-1);
        else if (dy > 0 && cursorY >= maxY) scrollWeb(1);
    }

    private void clickAtCursor() {
        if (cursor == null) return;
        float cx = cursorX + cursorSize / 2f;
        float cy = cursorY + cursorSize / 2f;
        if (speedChip != null && speedChip.getVisibility() == View.VISIBLE
                && hit(speedChip, cx, cy)) {
            showSpeedPicker();
            return;
        }
        if (webView != null) webView.tapAt(cx, cy);
    }

    private boolean hit(View v, float x, float y) {
        return x >= v.getX() && x <= v.getX() + v.getWidth()
                && y >= v.getY() && y <= v.getY() + v.getHeight();
    }

    private void scrollWeb(int dir) {
        if (webView == null) return;
        int h = root.getHeight() > 0 ? root.getHeight() : dp(640);
        webView.scrollContent(dir * h * 2 / 3);
    }

    private void showSpeedPicker() {
        if (isFinishing() || isDestroyed()) return;
        final String[] labels = new String[WEB_SPEEDS.length];
        int checked = 0;
        for (int i = 0; i < WEB_SPEEDS.length; i++) {
            labels[i] = formatRate(WEB_SPEEDS[i]);
            if (Math.abs(WEB_SPEEDS[i] - webRate) < 0.01f) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择网页倍速")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    applyRate(WEB_SPEEDS[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyRate(float rate) {
        webRate = rate <= 0 ? 1f : rate;
        if (speedChip != null) speedChip.setText("倍速 " + formatRate(webRate));
        if (webView != null) webView.setPlaybackRate(webRate);
        Util.toast(this, "网页倍速 " + formatRate(webRate));
    }

    private String formatRate(float rate) {
        if (Math.abs(rate - Math.round(rate)) < 0.01f) return Math.round(rate) + "x";
        String s = String.format(java.util.Locale.US, "%.2f", rate);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s + "x";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int kc = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int step = dp(22);
            switch (kc) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    moveCursor(-step, 0, event.getRepeatCount());
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    moveCursor(step, 0, event.getRepeatCount());
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    moveCursor(0, -step, event.getRepeatCount());
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    moveCursor(0, step, event.getRepeatCount());
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                case KeyEvent.KEYCODE_SPACE:
                    if (event.getRepeatCount() == 0) clickAtCursor();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    showSpeedPicker();
                    return true;
                case KeyEvent.KEYCODE_CHANNEL_UP:
                    scrollWeb(-1);
                    return true;
                case KeyEvent.KEYCODE_CHANNEL_DOWN:
                    scrollWeb(1);
                    return true;
                default:
                    break;
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            if (isRemoteKey(kc)) return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private static boolean isRemoteKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_SPACE
                || keyCode == KeyEvent.KEYCODE_CHANNEL_UP
                || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN;
    }

    private void enterImmersive() {
        try {
            root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.isFullscreen()) {
            webView.exitFullscreen();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
            webView.resumeTimers();
        }
        enterImmersive();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (webView != null) {
            try {
                webView.stopLoading();
                webView.destroy();
            } catch (Exception ignored) {
            }
            webView = null;
        }
    }
}
