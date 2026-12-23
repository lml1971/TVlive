package com.maoge.tv;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.NonNull;

/**
 * 启动页视频背景：无限循环、静音、按中心裁切铺满，窗口不可见时暂停。
 * 只作为首页根布局的第 0 个子 View 使用，失败时自动隐藏并露出渐变底。
 */
public class VideoBackgroundView extends TextureView implements TextureView.SurfaceTextureListener {

    private final String url;
    private MediaPlayer player;
    private Surface surface;

    public VideoBackgroundView(Context context, String url) {
        super(context);
        this.url = url;
        setSurfaceTextureListener(this);
        setFocusable(false);
        setClickable(false);
    }

    public String getUrl() {
        return url;
    }

    @Override
    public void onSurfaceTextureAvailable(@NonNull SurfaceTexture texture, int width, int height) {
        surface = new Surface(texture);
        openPlayer();
    }

    @Override
    public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture texture, int width, int height) {
        updateTransform();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture texture) {
        releaseAll();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(@NonNull SurfaceTexture texture) {
    }

    private void openPlayer() {
        releasePlayer();
        if (surface == null || !surface.isValid()) return;
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            mp.setSurface(surface);
            if (url.startsWith(LocalConfig.SCHEME)) {
                mp.setDataSource(url.substring(LocalConfig.SCHEME.length()));
            } else if (url.startsWith("content://")) {
                mp.setDataSource(getContext(), Uri.parse(url));
            } else {
                mp.setDataSource(url);
            }
            mp.setOnPreparedListener(ready -> {
                try {
                    // 部分电视 ROM 会在 prepare 后重置音量，准备完成必须再静音一次
                    ready.setVolume(0f, 0f);
                    ready.start();
                } catch (Exception ignored) {
                }
                updateTransform();
            });
            mp.setOnVideoSizeChangedListener((mp2, w, h) -> updateTransform());
            mp.setOnErrorListener((mp2, what, extra) -> {
                // 播放失败就隐藏视频层，露出下面的渐变底
                setVisibility(View.GONE);
                return true;
            });
            player = mp;
            mp.prepareAsync();
        } catch (Exception e) {
            releasePlayer();
            setVisibility(View.GONE);
        }
    }

    /** 按中心裁切铺满整个 View，避免视频变形或留黑边。 */
    private void updateTransform() {
        if (player == null) return;
        int vw;
        int vh;
        try {
            vw = player.getVideoWidth();
            vh = player.getVideoHeight();
        } catch (Exception e) {
            return;
        }
        int viewW = getWidth();
        int viewH = getHeight();
        if (vw <= 0 || vh <= 0 || viewW <= 0 || viewH <= 0) return;
        float scale = Math.max(viewW / (float) vw, viewH / (float) vh);
        float dx = (viewW - vw * scale) / 2f;
        float dy = (viewH - vh * scale) / 2f;
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate(dx, dy);
        setTransform(matrix);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateTransform();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (player == null) return;
        try {
            if (visibility == View.VISIBLE) {
                // 从点播/直播返回首页时再次静音，避免系统恢复播放把音量带回来
                player.setVolume(0f, 0f);
                if (!player.isPlaying()) player.start();
            } else if (player.isPlaying()) {
                player.pause();
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        releaseAll();
        super.onDetachedFromWindow();
    }

    private void releasePlayer() {
        MediaPlayer mp = player;
        player = null;
        if (mp == null) return;
        try {
            mp.setOnPreparedListener(null);
            mp.setOnVideoSizeChangedListener(null);
            mp.setOnErrorListener(null);
            if (mp.isPlaying()) mp.stop();
        } catch (Exception ignored) {
        }
        try {
            mp.release();
        } catch (Exception ignored) {
        }
    }

    private void releaseAll() {
        releasePlayer();
        if (surface != null) {
            try {
                surface.release();
            } catch (Exception ignored) {
            }
            surface = null;
        }
    }
}
