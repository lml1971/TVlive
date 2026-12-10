package com.maoge.tv;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PlayerActivity extends AppCompatActivity {

    private VodDetail detail;
    private int sourceIndex = 0;
    private int episodeIndex = 0;
    private int resizeMode = 0;
    private boolean wasPlaying = false;

    private PlayerView playerView;
    private ExoPlayer player;
    private ProgressBar progress;
    private View errorBox;
    private TextView errorText;
    private TextView tvTitle;
    private TextView tvEpisode;
    private RecyclerView rvEpisodes;
    private View topBar;
    private View bottomBar;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService resolver = Executors.newSingleThreadExecutor();
    private int resolveSeq = 0;
    private final Runnable hideControls = () -> {
        if (errorBox.getVisibility() == View.VISIBLE) return;
        topBar.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            if (topBar != null) topBar.setVisibility(View.GONE);
        }).start();
        bottomBar.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            if (bottomBar != null) bottomBar.setVisibility(View.GONE);
        }).start();
    };

    private final List<VodDetail.Episode> episodes = new ArrayList<>();
    private EpisodeAdapter adapter;
    private int playToken = 0;
    private int attemptMode = 0;
    private String playingRaw = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        detail = VodSession.detail;
        sourceIndex = VodSession.sourceIndex;
        episodeIndex = VodSession.episodeIndex;
        if (detail == null || detail.sources.isEmpty()) {
            Util.toast(this, "播放信息已失效");
            finish();
            return;
        }
        if (sourceIndex < 0 || sourceIndex >= detail.sources.size()) sourceIndex = 0;

        playerView = findViewById(R.id.playerView);
        progress = findViewById(R.id.progress);
        errorBox = findViewById(R.id.errorBox);
        errorText = findViewById(R.id.errorText);
        tvTitle = findViewById(R.id.tvTitle);
        tvEpisode = findViewById(R.id.tvEpisode);
        rvEpisodes = findViewById(R.id.rvEpisodes);
        topBar = findViewById(R.id.topBar);
        bottomBar = findViewById(R.id.bottomBar);

        adapter = new EpisodeAdapter();
        rvEpisodes.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        rvEpisodes.setAdapter(adapter);
        refreshEpisodes();

        findViewById(R.id.btnBackTop).setOnClickListener(v -> finish());
        findViewById(R.id.btnPrev).setOnClickListener(v -> step(-1));
        findViewById(R.id.btnNext).setOnClickListener(v -> step(1));
        findViewById(R.id.btnRewind).setOnClickListener(v -> seekBy(-10000));
        findViewById(R.id.btnForward).setOnClickListener(v -> seekBy(10000));
        findViewById(R.id.btnPlayPause).setOnClickListener(v -> togglePlay());
        findViewById(R.id.btnRetry).setOnClickListener(v -> playCurrent());
        findViewById(R.id.btnScreen).setOnClickListener(v -> toggleResize());
        findViewById(R.id.btnQuality).setOnClickListener(v -> showQuality());
        playerView.setOnClickListener(v -> {
            if (bottomBar.getVisibility() != View.VISIBLE) {
                showControls();
            } else {
                togglePlay();
            }
        });

        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src == null || src.episodes.isEmpty()) {
            Util.toast(this, "没有可播放的剧集");
            finish();
            return;
        }
        if (episodeIndex < 0 || episodeIndex >= src.episodes.size()) episodeIndex = 0;
        playCurrent();
        findViewById(R.id.btnPlayPause).requestFocus();
        showControls();
    }

    private void showControls() {
        if (topBar == null) return;
        topBar.setVisibility(View.VISIBLE);
        topBar.setAlpha(1f);
        bottomBar.setVisibility(View.VISIBLE);
        bottomBar.setAlpha(1f);
        ui.removeCallbacks(hideControls);
        ui.postDelayed(hideControls, 4500);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int kc = event.getKeyCode();
            if (kc == KeyEvent.KEYCODE_MEDIA_REWIND) {
                seekBy(-10000);
                return true;
            }
            if (kc == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                seekBy(10000);
                return true;
            }
            boolean hidden = bottomBar == null || bottomBar.getVisibility() != View.VISIBLE;
            if (hidden && (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                seekBy(kc == KeyEvent.KEYCODE_DPAD_LEFT ? -10000 : 10000);
                return true;
            }
            if (hidden) {
                showControls();
                if (kc == KeyEvent.KEYCODE_DPAD_CENTER
                        || kc == KeyEvent.KEYCODE_ENTER
                        || kc == KeyEvent.KEYCODE_SPACE) {
                    return true;
                }
            } else {
                ui.removeCallbacks(hideControls);
                ui.postDelayed(hideControls, 4500);
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void seekBy(long deltaMs) {
        if (player == null) {
            Util.toast(this, "播放器未就绪");
            return;
        }
        long dur = player.getDuration();
        long pos = player.getCurrentPosition() + deltaMs;
        if (pos < 0) pos = 0;
        if (dur > 0 && pos > dur) pos = dur;
        player.seekTo(pos);
        showControls();
        Util.toast(this, (deltaMs > 0 ? "快进 " : "快退 ")
                + Math.abs(deltaMs) / 1000 + " 秒 · " + clock(pos));
    }

    private String clock(long ms) {
        long total = Math.max(0, ms) / 1000;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(java.util.Locale.US, "%02d:%02d", m, s);
    }

    private void showQuality() {
        if (detail == null || detail.sources.isEmpty()) {
            Util.toast(this, "暂无可切换的清晰度/线路");
            return;
        }
        String[] items = new String[detail.sources.size()];
        for (int i = 0; i < items.length; i++) {
            VodDetail.VodSource s = detail.sources.get(i);
            items[i] = s.name + "  ·  " + s.episodes.size() + " 集";
        }
        new AlertDialog.Builder(this)
                .setTitle("清晰度 / 线路")
                .setItems(items, (d, which) -> {
                    if (which == sourceIndex) return;
                    sourceIndex = which;
                    VodDetail.VodSource src = detail.source(sourceIndex);
                    if (src != null && !src.episodes.isEmpty()
                            && episodeIndex >= src.episodes.size()) {
                        episodeIndex = src.episodes.size() - 1;
                    }
                    refreshEpisodes();
                    playCurrent();
                })
                .setNeutralButton("画面比例", (d, w) -> showRatio())
                .setNegativeButton("取消", null)
                .show();
    }

    private void showRatio() {
        String[] items = {"自适应（原始比例）", "拉伸铺满", "裁剪铺满"};
        new AlertDialog.Builder(this)
                .setTitle("分辨率 / 画面比例")
                .setItems(items, (d, which) -> {
                    resizeMode = which;
                    applyResize();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyResize() {
        int mode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
        String label = "原始比例";
        if (resizeMode == 1) {
            mode = AspectRatioFrameLayout.RESIZE_MODE_FILL;
            label = "拉伸铺满";
        } else if (resizeMode == 2) {
            mode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
            label = "裁剪铺满";
        }
        playerView.setResizeMode(mode);
        Util.toast(this, "画面：" + label);
    }

    private void playCurrent() {
        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src == null || src.episodes.isEmpty()) return;
        if (episodeIndex < 0 || episodeIndex >= src.episodes.size()) episodeIndex = 0;
        final VodDetail.Episode ep = src.episodes.get(episodeIndex);
        final String raw = ep.url;

        tvTitle.setText(detail.name);
        tvEpisode.setText(src.name + " · " + ep.name);
        adapter.notifyDataSetChanged();
        rvEpisodes.scrollToPosition(episodeIndex);
        VodSession.sourceIndex = sourceIndex;
        VodSession.episodeIndex = episodeIndex;
        showControls();

        final VodSite site = detail.site != null ? detail.site : VodSession.site;
        if (site != null && site.isSpider()) {
            final int seq = ++resolveSeq;
            progress.setVisibility(View.VISIBLE);
            errorBox.setVisibility(View.GONE);
            resolver.execute(() -> {
                String resolved = SpiderHub.play(site, src.name, raw);
                runOnUiThread(() -> {
                    if (seq != resolveSeq) return;
                    startWith(resolved == null || resolved.isEmpty() ? raw : resolved);
                });
            });
        } else {
            startWith(raw);
        }
    }

    private void startWith(String raw) {
        playingRaw = raw;
        Players.ParsedUrl p = Players.parse(raw);
        String[] modes = Players.modes(p.url);
        attemptMode = 0;
        startPlayer(p, modes[0]);
    }

    private void startPlayer(Players.ParsedUrl p, String mime) {
        releasePlayer();
        final int token = ++playToken;
        progress.setVisibility(View.VISIBLE);
        errorBox.setVisibility(View.GONE);

        try {
            player = Players.build(this, p.headers);
        } catch (Exception e) {
            showError("播放器启动失败：" + e.getMessage());
            return;
        }
        playerView.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (token != playToken) return;
                if (state == Player.STATE_READY) {
                    progress.setVisibility(View.GONE);
                    errorBox.setVisibility(View.GONE);
                } else if (state == Player.STATE_ENDED) {
                    tvTitle.post(() -> {
                        if (token != playToken) return;
                        VodDetail.VodSource src = detail.source(sourceIndex);
                        if (src != null && episodeIndex + 1 < src.episodes.size()) {
                            step(1);
                        } else {
                            Util.toast(PlayerActivity.this, "播放结束");
                        }
                    });
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (token != playToken) return;
                tvTitle.post(() -> {
                    if (token != playToken) return;
                    String[] modes = Players.modes(Players.parse(playingRaw).url);
                    if (attemptMode + 1 < modes.length) {
                        attemptMode++;
                        startPlayer(Players.parse(playingRaw), modes[attemptMode]);
                        return;
                    }
                    showError("播放失败：" + error.getErrorCodeName());
                });
            }
        });
        try {
            player.setMediaItem(Players.item(p, mime));
            player.setPlayWhenReady(true);
            player.prepare();
        } catch (Exception e) {
            showError("播放失败：" + e.getMessage());
        }
    }

    private void showError(String msg) {
        progress.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        errorText.setText(msg + "\n可换线路或换一个站点");
    }

    private void step(int delta) {
        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src == null) return;
        int target = episodeIndex + delta;
        if (target < 0 || target >= src.episodes.size()) {
            Util.toast(this, "没有更多剧集了");
            return;
        }
        episodeIndex = target;
        playCurrent();
    }

    private void togglePlay() {
        if (player == null) return;
        if (player.isPlaying()) player.pause();
        else player.play();
    }

    private void toggleResize() {
        resizeMode = (resizeMode + 1) % 3;
        applyResize();
    }

    private void releasePlayer() {
        playToken++;
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        playerView.setPlayer(null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (player != null && player.isPlaying()) {
            wasPlaying = true;
            player.pause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (wasPlaying && player != null) {
            player.play();
            wasPlaying = false;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        resolveSeq++;
        resolver.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        releasePlayer();
    }

    private class EpisodeAdapter extends RecyclerView.Adapter<EpisodeAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            final TextView text;

            VH(View v) {
                super(v);
                text = v.findViewById(R.id.tvEpisode);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_episode, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            VodDetail.Episode ep = episodes.get(position);
            holder.text.setText(ep.name);
            holder.text.setSelected(position == episodeIndex);
            holder.text.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos >= 0) {
                    episodeIndex = pos;
                    playCurrent();
                }
            });
        }

        @Override
        public int getItemCount() {
            return episodes.size();
        }
    }

    private void refreshEpisodes() {
        episodes.clear();
        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src != null) episodes.addAll(src.episodes);
        if (adapter != null) adapter.notifyDataSetChanged();
    }
}
