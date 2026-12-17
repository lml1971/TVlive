package com.maoge.tv;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;


/** Media3 与系统 MediaPlayer 的统一封装，供直播和点播共用。 */
final class PlayerEngine {

    static final int EXO = 0;
    static final int SYSTEM = 1;

    interface Listener {
        void onReady();

        void onEnded();

        void onError(String reason);

        default void onBuffering() {
        }
    }

    private final Context context;
    private final FrameLayout container;
    private final int engine;
    private final Listener listener;
    private final int generation = 1;

    private ExoPlayer exo;
    private PlayerView exoView;
    private MediaPlayer media;
    private SurfaceView surfaceView;
    private Players.ParsedUrl pendingUrl;
    private boolean live;
    private boolean prepared;
    private boolean buffering;
    private boolean ended;
    private boolean released;
    private boolean playWhenReady = true;
    private float speed = 1f;
    private int resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
    private int videoWidth;
    private int videoHeight;

    private final ViewGroup.OnLayoutChangeListener surfaceLayoutListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> layoutSurface();

    PlayerEngine(Context context, FrameLayout container, int engine, Listener listener) {
        this.context = context;
        this.container = container;
        this.engine = engine;
        this.listener = listener;
        if (engine == SYSTEM) createSystemView();
        else createExo();
    }

    private void createExo() {
        exoView = new PlayerView(context);
        exoView.setUseController(false);
        exoView.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER);
        exoView.setKeepContentOnPlayerReset(true);
        exoView.setResizeMode(resizeMode);
        container.addView(exoView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void prepareExo() {
        if (exo != null) return;
        exo = live ? Players.buildLive(context, pendingUrl.headers, pendingUrl.url)
                : Players.build(context, pendingUrl.headers);
        exoView.setPlayer(exo);
        exo.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (released) return;
                if (state == Player.STATE_READY) listener.onReady();
                else if (state == Player.STATE_BUFFERING) listener.onBuffering();
                else if (state == Player.STATE_ENDED) listener.onEnded();
            }

            @Override
            public void onPlayerError(androidx.media3.common.PlaybackException error) {
                if (!released) listener.onError(error.getErrorCodeName());
            }
        });
    }

    private void createSystemView() {
        surfaceView = new SurfaceView(context);
        surfaceView.setZOrderMediaOverlay(true);
        container.addView(surfaceView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        container.addOnLayoutChangeListener(surfaceLayoutListener);
        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                if (!released) prepareSystem(holder);
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                layoutSurface();
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                releaseMedia();
            }
        });
    }

    void start(Players.ParsedUrl url, String mime, boolean live) {
        this.pendingUrl = url;
        this.live = live;
        if (engine == SYSTEM) {
            SurfaceHolder holder = surfaceView.getHolder();
            if (holder.getSurface() != null && holder.getSurface().isValid()) {
                prepareSystem(holder);
            }
            return;
        }
        prepareExo();
        exo.setPlaybackSpeed(speed);
        exo.setMediaItem(Players.item(url, mime));
        exo.setPlayWhenReady(playWhenReady);
        exo.prepare();
    }

    private void prepareSystem(SurfaceHolder holder) {
        if (media != null || pendingUrl == null || released) return;
        final int token = generation;
        try {
            buffering = true;
            media = new MediaPlayer();
            media.setAudioStreamType(AudioManager.STREAM_MUSIC);
            media.setScreenOnWhilePlaying(true);
            media.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK);
            media.setOnPreparedListener(mp -> {
                if (released || token != generation || mp != media) return;
                prepared = true;
                buffering = false;
                ended = false;
                applySystemSpeed();
                if (playWhenReady) mp.start();
                listener.onReady();
            });
            media.setOnCompletionListener(mp -> {
                if (released || token != generation || mp != media) return;
                ended = true;
                listener.onEnded();
            });
            media.setOnErrorListener((mp, what, extra) -> {
                if (!released && token == generation && mp == media) {
                    listener.onError("MediaPlayer " + what + "/" + extra);
                }
                return true;
            });
            media.setOnInfoListener((mp, what, extra) -> {
                if (released || mp != media) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    buffering = true;
                    listener.onBuffering();
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    buffering = false;
                }
                return false;
            });
            media.setOnVideoSizeChangedListener((mp, width, height) -> {
                videoWidth = width;
                videoHeight = height;
                layoutSurface();
            });
            media.setDisplay(holder);
            media.setDataSource(context, Uri.parse(pendingUrl.url), pendingUrl.headers);
            media.prepareAsync();
        } catch (Throwable e) {
            if (!released && token == generation) {
                listener.onError(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
        }
    }

    private void applySystemSpeed() {
        if (media == null || !prepared || Build.VERSION.SDK_INT < 23) return;
        try {
            media.setPlaybackParams(media.getPlaybackParams().setSpeed(Math.max(0.1f, speed)));
        } catch (Exception ignored) {
        }
    }

    private void layoutSurface() {
        if (surfaceView == null || released) return;
        int parentWidth = container.getWidth();
        int parentHeight = container.getHeight();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surfaceView.getLayoutParams();
        int width = ViewGroup.LayoutParams.MATCH_PARENT;
        int height = ViewGroup.LayoutParams.MATCH_PARENT;
        if (resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FILL
                && parentWidth > 0 && parentHeight > 0 && videoWidth > 0 && videoHeight > 0) {
            float scaleX = parentWidth / (float) videoWidth;
            float scaleY = parentHeight / (float) videoHeight;
            float scale = resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    ? Math.max(scaleX, scaleY) : Math.min(scaleX, scaleY);
            width = Math.max(1, Math.round(videoWidth * scale));
            height = Math.max(1, Math.round(videoHeight * scale));
        }
        if (lp.width != width || lp.height != height) {
            lp.width = width;
            lp.height = height;
            lp.gravity = Gravity.CENTER;
            surfaceView.setLayoutParams(lp);
        }
    }

    void play() {
        playWhenReady = true;
        if (exo != null) exo.play();
        if (media != null && prepared) {
            try {
                media.start();
                ended = false;
            } catch (Exception ignored) {
            }
        }
    }

    void pause() {
        playWhenReady = false;
        if (exo != null) exo.pause();
        if (media != null && prepared) {
            try {
                media.pause();
            } catch (Exception ignored) {
            }
        }
    }

    void setPlayWhenReady(boolean value) {
        if (value) play();
        else pause();
    }

    boolean isPlaying() {
        if (exo != null) return exo.isPlaying();
        if (media != null && prepared) {
            try {
                return media.isPlaying();
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    long getCurrentPosition() {
        try {
            if (exo != null) return exo.getCurrentPosition();
            if (media != null && prepared) return media.getCurrentPosition();
        } catch (Exception ignored) {
        }
        return 0;
    }

    long getDuration() {
        try {
            if (exo != null) return exo.getDuration();
            if (media != null && prepared) return media.getDuration();
        } catch (Exception ignored) {
        }
        return 0;
    }

    void seekTo(long position) {
        try {
            if (exo != null) exo.seekTo(position);
            else if (media != null && prepared) {
                if (Build.VERSION.SDK_INT >= 26) media.seekTo(position, MediaPlayer.SEEK_CLOSEST_SYNC);
                else media.seekTo((int) Math.min(Integer.MAX_VALUE, Math.max(0, position)));
            }
        } catch (Exception ignored) {
        }
    }

    void setPlaybackSpeed(float value) {
        speed = value > 0 ? value : 1f;
        if (exo != null) exo.setPlaybackSpeed(speed);
        else applySystemSpeed();
    }

    int getPlaybackState() {
        if (exo != null) return exo.getPlaybackState();
        if (media == null) return Player.STATE_IDLE;
        if (ended) return Player.STATE_ENDED;
        return prepared && !buffering ? Player.STATE_READY : Player.STATE_BUFFERING;
    }

    boolean isCurrentMediaItemLive() {
        return exo != null ? exo.isCurrentMediaItemLive() : live;
    }

    void setResizeMode(int mode) {
        resizeMode = mode;
        if (exoView != null) exoView.setResizeMode(mode);
        layoutSurface();
    }

    ExoPlayer exoPlayer() {
        return exo;
    }

    void release() {
        if (released) return;
        released = true;
        if (exo != null) {
            try {
                exo.release();
            } catch (Exception ignored) {
            }
            exo = null;
        }
        releaseMedia();
        if (exoView != null) {
            exoView.setPlayer(null);
            container.removeView(exoView);
        }
        if (surfaceView != null) {
            container.removeOnLayoutChangeListener(surfaceLayoutListener);
            container.removeView(surfaceView);
        }
    }

    private void releaseMedia() {
        if (media == null) return;
        try {
            media.reset();
        } catch (Exception ignored) {
        }
        try {
            media.release();
        } catch (Exception ignored) {
        }
        media = null;
        prepared = false;
    }
}
