package com.maoge.tv;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * 网页点播 / 网页接口播放页：接口地址本身是网页时，用铺满屏幕的 WebView 打开。
 * 自动播放页面里的 video，并支持网页自己的全屏播放；按返回键退出。
 */
public class WebActivity extends BaseActivity {

    private WebView webView;
    private View root;
    private View titleBox;
    private View fullscreenBox;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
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
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        webView.setBackgroundColor(android.graphics.Color.BLACK);
        webView.setKeepScreenOn(true);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String pageUrl) {
                enterImmersive();
                autoplayVideo(view);
                handler.postDelayed(() -> autoplayVideo(view), 3000);
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                Util.toast(WebActivity.this, "网页打开失败：" + description);
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (fullscreenBox != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                FrameLayout box = new FrameLayout(WebActivity.this);
                box.setBackgroundColor(android.graphics.Color.BLACK);
                box.addView(view, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
                ((ViewGroup) root).addView(box, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
                fullscreenBox = box;
                fullscreenCallback = callback;
                titleBox.setVisibility(View.GONE);
                enterImmersive();
            }

            @Override
            public void onHideCustomView() {
                hideFullscreen();
            }
        });
        webView.loadUrl(url.trim());
        enterImmersive();
    }

    /** 让网页里的 video 自动开始播放。 */
    private void autoplayVideo(WebView view) {
        try {
            view.evaluateJavascript(
                    "(function(){try{var vs=document.getElementsByTagName('video');"
                            + "for(var i=0;i<vs.length;i++){var v=vs[i];"
                            + "v.setAttribute('playsinline','');v.setAttribute('webkit-playsinline','');"
                            + "v.muted=false;var p=v.play();if(p&&p.catch)p.catch(function(){});}"
                            + "}catch(e){}})();", null);
        } catch (Exception ignored) {
        }
    }

    private void hideFullscreen() {
        if (fullscreenBox == null) return;
        ((ViewGroup) root).removeView(fullscreenBox);
        fullscreenBox = null;
        if (fullscreenCallback != null) {
            WebChromeClient.CustomViewCallback cb = fullscreenCallback;
            fullscreenCallback = null;
            cb.onCustomViewHidden();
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
        if (fullscreenBox != null) {
            hideFullscreen();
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
