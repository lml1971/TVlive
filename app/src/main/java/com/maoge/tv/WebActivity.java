package com.maoge.tv;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * 网页点播 / 网页接口播放页：接口地址本身是网页时，用铺满屏幕的 WebView 打开。
 * 自动播放页面里的 video，并支持网页自己的全屏播放；按返回键退出。
 */
public class WebActivity extends BaseActivity {

    private WebPlayerView webView;
    private View root;
    private View titleBox;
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
                enterImmersive();
            }
        });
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
