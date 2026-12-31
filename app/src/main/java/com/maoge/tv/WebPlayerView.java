package com.maoge.tv;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.widget.FrameLayout;

import com.tencent.smtt.export.external.extension.proxy.ProxyWebChromeClientExtension;
import com.tencent.smtt.export.external.extension.proxy.ProxyWebViewClientExtension;
import com.tencent.smtt.export.external.interfaces.IX5WebChromeClient;

/**
 * 直播与点播共用的网页播放器。X5 WebView 自身可在 X5 / 系统内核间切换；
 * 若 X5 组件创建或加载失败，再显式回退原生 WebView。
 */
public class WebPlayerView extends FrameLayout {

    interface Listener {
        default void onPageFinished(String url) {
        }

        default void onVideoPlaying() {
        }

        default void onError(String message) {
        }

        default void onFullscreenChanged(boolean fullscreen) {
        }
    }

    private static final String TAG = "WebPlayerView";
    private static final String BLANK = "about:blank";
    /** 全屏按键最多补发 3 次，避免反复按键拖慢老设备上的网页播放。 */
    private static final int FULLSCREEN_MAX_TRY = 3;
    private static final int FULLSCREEN_RETRY_MS = 1500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private View engineView;
    private com.tencent.smtt.sdk.WebView x5View;
    private android.webkit.WebView systemView;
    private Listener listener;
    private OnTouchListener contentTouchListener;
    private View customView;
    private android.webkit.WebChromeClient.CustomViewCallback systemFullscreenCallback;
    private IX5WebChromeClient.CustomViewCallback x5FullscreenCallback;
    private boolean pageFullscreen;
    private boolean reportedFullscreen;
    private boolean destroyed;
    private String loadedUrl = BLANK;
    private String fullscreenUrl = "";
    private int fullscreenAttempts;
    private boolean enteringFullscreen;

    private final Runnable fullscreenTask = new Runnable() {
        @Override
        public void run() {
            if (!enteringFullscreen || destroyed || isFullscreen() || engineView == null) {
                cancelFullscreenAttempts();
                return;
            }
            String currentUrl = getUrl();
            if (!fullscreenUrl.isEmpty() && !currentUrl.isEmpty()
                    && !fullscreenUrl.equals(currentUrl)) {
                cancelFullscreenAttempts();
                return;
            }
            if (++fullscreenAttempts > FULLSCREEN_MAX_TRY) {
                cancelFullscreenAttempts();
                return;
            }
            engineView.requestFocus();
            long now = SystemClock.uptimeMillis();
            engineView.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                    WebSiteAdapter.forUrl(currentUrl).fullscreenKey, 0));
            handler.postDelayed(() -> {
                if (!destroyed && engineView != null) {
                    long upTime = SystemClock.uptimeMillis();
                    engineView.dispatchKeyEvent(new KeyEvent(now, upTime, KeyEvent.ACTION_UP,
                            WebSiteAdapter.forUrl(getUrl()).fullscreenKey, 0));
                }
            }, 50);
            handler.postDelayed(this, FULLSCREEN_RETRY_MS);
        }
    };

    public WebPlayerView(Context context) {
        super(context);
    }

    public WebPlayerView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public WebPlayerView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setContentTouchListener(OnTouchListener touchListener) {
        contentTouchListener = touchListener;
        if (engineView != null) engineView.setOnTouchListener(touchListener);
    }

    /** 电视遥控虚拟光标点击：把一次按下 / 抬起派发给网页，网页按触点完成点击。 */
    public void tapAt(float x, float y) {
        if (destroyed || engineView == null) return;
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            engineView.dispatchTouchEvent(down);
        } catch (Throwable ignored) {
        }
        MotionEvent up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, x, y, 0);
        up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            engineView.dispatchTouchEvent(up);
        } catch (Throwable ignored) {
        }
        down.recycle();
        up.recycle();
    }

    /** 设置网页里视频的倍速（HTML5 video.playbackRate）。 */
    public void setPlaybackRate(float rate) {
        float safe = rate <= 0 ? 1f : rate;
        evaluate("(function(){var vs=document.querySelectorAll('video');"
                + "for(var i=0;i<vs.length;i++){try{vs[i].playbackRate=" + safe + ";}catch(e){}}"
                + "return vs.length;})();");
    }

    /** 网页内容上下滚动（电视遥控翻页用）。 */
    public void scrollContent(int dy) {
        evaluate("(function(){window.scrollBy(0," + dy + ");})();");
    }

    public void loadUrl(String url) {        if (destroyed) return;
        final String target = url == null ? "" : url.trim();
        if (target.isEmpty()) throw new IllegalStateException("网页地址为空");
        cancelFullscreenAttempts();
        exitFullscreen();
        loadedUrl = target;
        try {
            ensureEngine();
            preparePage(target);
            loadEngine(target);
        } catch (Throwable first) {
            // X5 类已创建但内核加载失败时，再尝试一次原生 WebView。
            if (x5View != null) {
                Log.w(TAG, "X5 load failed, fallback to system WebView", first);
                try {
                    destroyEngine();
                    createSystemEngine();
                    preparePage(target);
                    loadEngine(target);
                    return;
                } catch (Throwable fallback) {
                    throw unavailable(fallback);
                }
            }
            if (first instanceof IllegalStateException) throw (IllegalStateException) first;
            throw unavailable(first);
        }
    }

    private void ensureEngine() {
        if (engineView != null) return;
        try {
            createX5Engine();
            Log.i(TAG, isX5Core() ? "使用腾讯 X5 网页内核" : "X5 组件使用系统网页内核");
            return;
        } catch (Throwable x5Error) {
            Log.w(TAG, "X5 unavailable, fallback to system WebView", x5Error);
            destroyEngine();
        }
        try {
            createSystemEngine();
            Log.i(TAG, "使用系统 WebView 网页内核");
        } catch (Throwable systemError) {
            destroyEngine();
            throw unavailable(systemError);
        }
    }

    private IllegalStateException unavailable(Throwable cause) {
        return new IllegalStateException("网页播放内核尚未就绪。请保持联网后重试；"
                + "若仍失败，请安装或启用系统 WebView。", cause);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void createX5Engine() {
        x5View = new com.tencent.smtt.sdk.WebView(getContext());
        engineView = x5View;
        com.tencent.smtt.sdk.WebSettings s = x5View.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(0); // MIXED_CONTENT_ALWAYS_ALLOW
        s.setCacheMode(com.tencent.smtt.sdk.WebSettings.LOAD_DEFAULT);
        configureEngineView();
        x5View.setWebViewClient(new com.tencent.smtt.sdk.WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(com.tencent.smtt.sdk.WebView view, String url) {
                return blockExternalApp(url);
            }

            @Override
            public void onPageStarted(com.tencent.smtt.sdk.WebView view, String url, Bitmap favicon) {
                onNewPage(url);
            }

            @Override
            public void onPageFinished(com.tencent.smtt.sdk.WebView view, String url) {
                pageFinished(url);
            }

            @Override
            public void onReceivedError(com.tencent.smtt.sdk.WebView view, int errorCode,
                                        String description, String failingUrl) {
                pageError(description, failingUrl);
            }
        });
        x5View.setWebChromeClient(new com.tencent.smtt.sdk.WebChromeClient() {
            @Override
            public void onProgressChanged(com.tencent.smtt.sdk.WebView view, int progress) {
                if (progress == 100) injectAdapter(view.getUrl());
            }

            @Override
            public void onShowCustomView(View view, IX5WebChromeClient.CustomViewCallback callback) {
                showCustomView(view);
                x5FullscreenCallback = callback;
            }

            @Override
            public void onHideCustomView() {
                hideCustomView();
            }
        });
        x5View.setWebViewClientExtension(new ProxyWebViewClientExtension() {
        });
        x5View.setWebChromeClientExtension(new ProxyWebChromeClientExtension() {
            @Override
            public void jsRequestFullScreen() {
                Log.d(TAG, "X5 jsRequestFullScreen");
            }

            @Override
            public void h5videoRequestFullScreen(String url) {
                Log.d(TAG, "X5 h5videoRequestFullScreen");
            }
        });
        x5View.addJavascriptInterface(new JsBridge(), "main");
        attachEngine();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void createSystemEngine() {
        systemView = new android.webkit.WebView(getContext());
        engineView = systemView;
        android.webkit.WebSettings s = systemView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(android.webkit.WebSettings.LOAD_DEFAULT);
        configureEngineView();
        systemView.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(android.webkit.WebView view, String url) {
                return blockExternalApp(url);
            }

            @Override
            public void onPageStarted(android.webkit.WebView view, String url, Bitmap favicon) {
                onNewPage(url);
            }

            @Override
            public void onPageFinished(android.webkit.WebView view, String url) {
                pageFinished(url);
            }

            @Override
            public void onReceivedError(android.webkit.WebView view, int errorCode,
                                        String description, String failingUrl) {
                pageError(description, failingUrl);
            }
        });
        systemView.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override
            public void onProgressChanged(android.webkit.WebView view, int progress) {
                if (progress == 100) injectAdapter(view.getUrl());
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                showCustomView(view);
                systemFullscreenCallback = callback;
            }

            @Override
            public void onHideCustomView() {
                hideCustomView();
            }
        });
        systemView.addJavascriptInterface(new JsBridge(), "main");
        attachEngine();
    }

    private void configureEngineView() {
        engineView.setBackgroundColor(Color.BLACK);
        engineView.setKeepScreenOn(true);
        engineView.setFocusable(true);
        engineView.setFocusableInTouchMode(true);
        engineView.setOnTouchListener(contentTouchListener);
    }

    private void attachEngine() {
        addView(engineView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private void preparePage(String url) {
        WebSiteAdapter adapter = WebSiteAdapter.forUrl(url);
        if (x5View != null) {
            x5View.getSettings().setUserAgentString(
                    WebSiteAdapter.userAgent(com.tencent.smtt.sdk.WebSettings
                            .getDefaultUserAgent(getContext())));
        } else if (systemView != null) {
            systemView.getSettings().setUserAgentString(
                    WebSiteAdapter.userAgent(android.webkit.WebSettings
                            .getDefaultUserAgent(getContext())));
        }
        loadedUrl = url;
        fullscreenUrl = "";
        Log.d(TAG, "打开官方网页：" + url + "，适配=" + adapter.selector);
    }

    private void loadEngine(String url) {
        if (x5View != null) x5View.loadUrl(url);
        else if (systemView != null) systemView.loadUrl(url);
        else throw new IllegalStateException("没有可用网页内核");
    }

    private boolean blockExternalApp(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase();
        if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("about:")
                || u.startsWith("data:") || u.startsWith("blob:")) return false;
        Log.i(TAG, "已拦截网页外部应用跳转：" + url);
        return true;
    }

    private void onNewPage(String url) {
        if (BLANK.equals(url)) return;
        cancelFullscreenAttempts();
        pageFullscreen = false;
        refreshFullscreenState();
    }

    private void pageFinished(String url) {
        if (destroyed || BLANK.equals(url)) return;
        injectAdapter(url);
        if (listener != null) listener.onPageFinished(url);
    }

    private void pageError(String description, String failingUrl) {
        String current = getUrl();
        if (failingUrl != null && !failingUrl.equals(loadedUrl) && !failingUrl.equals(current)) return;
        if (listener != null) listener.onError(description == null ? "网页打开失败" : description);
    }

    private void injectAdapter(String url) {
        if (destroyed || url == null || BLANK.equals(url)) return;
        String script = WebSiteAdapter.forUrl(url).javascript(getContext());
        evaluate(script);
    }

    private void evaluate(String script) {
        if (x5View != null) x5View.evaluateJavascript(script, null);
        else if (systemView != null) systemView.evaluateJavascript(script, null);
    }

    private void tryEnterFullscreen() {
        if (destroyed || enteringFullscreen || isFullscreen() || engineView == null) return;
        enteringFullscreen = true;
        fullscreenAttempts = 0;
        fullscreenUrl = getUrl();
        handler.postDelayed(fullscreenTask, 300);
    }

    private void cancelFullscreenAttempts() {
        enteringFullscreen = false;
        fullscreenAttempts = 0;
        handler.removeCallbacks(fullscreenTask);
    }

    private void showCustomView(View view) {
        cancelFullscreenAttempts();
        hideCustomView();
        customView = view;
        addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        if (engineView != null) engineView.setVisibility(View.INVISIBLE);
        refreshFullscreenState();
    }

    private void hideCustomView() {
        View old = customView;
        customView = null;
        android.webkit.WebChromeClient.CustomViewCallback systemCallback = systemFullscreenCallback;
        IX5WebChromeClient.CustomViewCallback x5Callback = x5FullscreenCallback;
        systemFullscreenCallback = null;
        x5FullscreenCallback = null;
        if (old != null) removeView(old);
        if (systemCallback != null) systemCallback.onCustomViewHidden();
        if (x5Callback != null) x5Callback.onCustomViewHidden();
        if (engineView != null && !destroyed) engineView.setVisibility(View.VISIBLE);
        refreshFullscreenState();
    }

    public boolean isFullscreen() {
        return customView != null || pageFullscreen;
    }

    public void exitFullscreen() {
        cancelFullscreenAttempts();
        if (isFullscreen()) {
            evaluate("(function(){try{if(window.wvt_exitFullscreen){window.wvt_exitFullscreen();}"
                    + "else if(document.exitFullscreen&&document.fullscreenElement)"
                    + "{document.exitFullscreen();}else if(document.webkitExitFullscreen"
                    + "&&document.webkitFullscreenElement){document.webkitExitFullscreen();}}"
                    + "catch(e){}})();");
            pageFullscreen = false;
        }
        hideCustomView();
        refreshFullscreenState();
    }

    private void refreshFullscreenState() {
        boolean fullscreen = isFullscreen();
        if (reportedFullscreen == fullscreen) return;
        reportedFullscreen = fullscreen;
        if (listener != null) listener.onFullscreenChanged(fullscreen);
    }

    public String getUrl() {
        if (x5View != null) {
            String url = x5View.getUrl();
            return url == null ? loadedUrl : url;
        }
        if (systemView != null) {
            String url = systemView.getUrl();
            return url == null ? loadedUrl : url;
        }
        return loadedUrl;
    }

    public boolean isX5Core() {
        return x5View != null && x5View.getX5WebViewExtension() != null;
    }

    public void reset() {
        cancelFullscreenAttempts();
        exitFullscreen();
        loadedUrl = BLANK;
        if (engineView == null) return;
        try {
            if (x5View != null) {
                x5View.stopLoading();
                x5View.loadUrl(BLANK);
            } else if (systemView != null) {
                systemView.stopLoading();
                systemView.loadUrl(BLANK);
            }
        } catch (Exception ignored) {
        }
    }

    public void stopLoading() {
        if (x5View != null) x5View.stopLoading();
        else if (systemView != null) systemView.stopLoading();
    }

    public void onResume() {
        if (x5View != null) x5View.onResume();
        else if (systemView != null) systemView.onResume();
    }

    public void onPause() {
        if (x5View != null) x5View.onPause();
        else if (systemView != null) systemView.onPause();
    }

    public void resumeTimers() {
        if (x5View != null) x5View.resumeTimers();
        else if (systemView != null) systemView.resumeTimers();
    }

    public void destroy() {
        if (destroyed) return;
        listener = null;
        cancelFullscreenAttempts();
        exitFullscreen();
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        destroyEngine();
    }

    private void destroyEngine() {
        if (engineView != null) {
            try {
                removeView(engineView);
                if (x5View != null) x5View.destroy();
                else if (systemView != null) systemView.destroy();
            } catch (Exception ignored) {
            }
        }
        engineView = null;
        x5View = null;
        systemView = null;
    }

    public final class JsBridge {
        @JavascriptInterface
        public void schemeEnterFullscreen() {
            handler.post(WebPlayerView.this::tryEnterFullscreen);
        }

        @JavascriptInterface
        public void notifyVideoPlaying() {
            handler.post(() -> {
                if (!destroyed && listener != null) listener.onVideoPlaying();
            });
        }

        @JavascriptInterface
        public void notifyFullscreen(boolean fullscreen) {
            handler.post(() -> {
                if (destroyed) return;
                pageFullscreen = fullscreen;
                if (fullscreen) cancelFullscreenAttempts();
                refreshFullscreenState();
            });
        }
    }
}
