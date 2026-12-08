package com.maoge.tv;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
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

        adapter = new EpisodeAdapter();
        rvEpisodes.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        rvEpisodes.setAdapter(adapter);
        refreshEpisodes();

        findViewById(R.id.btnBackTop).setOnClickListener(v -> finish());
        findViewById(R.id.btnPrev).setOnClickListener(v -> step(-1));
        findViewById(R.id.btnNext).setOnClickListener(v -> step(1));
        findViewById(R.id.btnPlayPause).setOnClickListener(v -> togglePlay());
        findViewById(R.id.btnRetry).setOnClickListener(v -> playCurrent());
        findViewById(R.id.btnScreen).setOnClickListener(v -> toggleResize());
        playerView.setOnClickListener(v -> togglePlay());

        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src == null || src.episodes.isEmpty()) {
            Util.toast(this, "没有可播放的剧集");
            finish();
            return;
        }
        if (episodeIndex < 0 || episodeIndex >= src.episodes.size()) episodeIndex = 0;
        playCurrent();
        findViewById(R.id.btnPlayPause).requestFocus();
    }

    private void playCurrent() {
        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src == null || src.episodes.isEmpty()) return;
        if (episodeIndex < 0 || episodeIndex >= src.episodes.size()) episodeIndex = 0;
        VodDetail.Episode ep = src.episodes.get(episodeIndex);
        playingRaw = ep.url;
        Players.ParsedUrl p = Players.parse(ep.url);
        String[] modes = Players.modes(p.url);
        attemptMode = 0;
        startPlayer(p, modes[0]);

        tvTitle.setText(detail.name);
        tvEpisode.setText(src.name + " · " + ep.name);
        adapter.notifyDataSetChanged();
        rvEpisodes.scrollToPosition(episodeIndex);
        VodSession.sourceIndex = sourceIndex;
        VodSession.episodeIndex = episodeIndex;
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
