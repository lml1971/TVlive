package com.maoge.tv;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PlayerActivity extends BaseActivity {

    private static final String TAG = "PlayerActivity";

    private VodDetail detail;
    private int sourceIndex = 0;
    private int episodeIndex = 0;
    private boolean wasPlaying = false;

    private FrameLayout playerContainer;
    private PlayerEngine player;
    private ProgressBar progress;
    private View errorBox;
    private TextView errorText;
    private TextView tvTitle;
    private TextView tvEpisode;
    private RecyclerView rvEpisodes;
    private View topBar;
    private View bottomBar;
    private TextView tvFastSpeed;
    private long skipIntroMs = 0;
    private long skipOutroMs = 0;
    private boolean outroHandled = false;
    /** 片头/续播定位只对本次加载执行一次，避免 READY 反复触发 seek 把播放卡死。 */
    private boolean startSeekApplied = false;
    private boolean holdingSpeed = false;

    /** 时移定位：左右键沿进度条移动，确认后从该处播放。 */
    private View seekBox;
    private TextView tvSeekTarget;
    private ProgressBar seekBar;
    private boolean seeking = false;
    private long seekTargetMs = 0;
    private int seekStepCount = 0;
    private boolean seekStartedPlaying = false;
    private final Runnable autoCommitSeek = () -> commitSeek();

    /** 常驻倍速：点击选择 0.5x ~ 3x，切集后沿用。 */
    private TextView btnSpeed;
    private float playSpeed = 1f;
    private static final float[] SPEED_STEPS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f};

    private final Handler ui = new Handler(Looper.getMainLooper());

    /** 点播播放页状态层：跑马灯、日期时间、网速。 */
    private Hud hud;
    private final Runnable hudTick = new Runnable() {
        @Override
        public void run() {
            if (hud != null) hud.tick();
            ui.postDelayed(this, 1000);
        }
    };
    private final ExecutorService resolver = Executors.newSingleThreadExecutor();
    private final ExecutorService autoExecutor = Executors.newSingleThreadExecutor();
    private int resolveSeq = 0;

    /** 自动寻源状态：同片名跨站点、跨线路换源。 */
    private static final int MAX_AUTO_HOPS = 10;
    private boolean autoRunning = false;
    private int autoSeq = 0;
    private int autoHops = 0;
    private long resumePos = 0;
    private final Set<String> badKeys = new HashSet<>();
    private final Set<String> triedSources = new HashSet<>();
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
    private boolean playbackReady = false;
    private int attemptMode = 0;
    private String playingRaw = "";
    private int currentEngine = PlayerEngine.EXO;
    private String engineKey = "";
    private final Set<Integer> triedEngines = new HashSet<>();

    private final Runnable skipOutroCheck = new Runnable() {
        @Override
        public void run() {
            if (player != null && playbackReady && !outroHandled && skipOutroMs > 0
                    && player.isPlaying()) {
                long duration = player.getDuration();
                long position = player.getCurrentPosition();
                long remaining = duration - position;
                if (duration > 1000 && skipOutroMs < duration - 1000
                        && remaining >= 0 && remaining <= skipOutroMs) {
                    outroHandled = true;
                    VodDetail.VodSource src = detail.source(sourceIndex);
                    if (src != null && episodeIndex + 1 < src.episodes.size()) {
                        step(1);
                    } else {
                        player.seekTo(duration);
                    }
                }
            }
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hud = new Hud(this);

        if (VodSession.detail == null) VodSession.restore(this);
        detail = VodSession.detail;
        sourceIndex = VodSession.sourceIndex;
        episodeIndex = VodSession.episodeIndex;
        if (detail == null || detail.sources.isEmpty()) {
            Util.toast(this, "播放信息已失效");
            finish();
            return;
        }
        if (sourceIndex < 0 || sourceIndex >= detail.sources.size()) sourceIndex = 0;

        playerContainer = findViewById(R.id.playerContainer);
        progress = findViewById(R.id.progress);
        errorBox = findViewById(R.id.errorBox);
        errorText = findViewById(R.id.errorText);
        tvTitle = findViewById(R.id.tvTitle);
        tvEpisode = findViewById(R.id.tvEpisode);
        rvEpisodes = findViewById(R.id.rvEpisodes);
        topBar = findViewById(R.id.topBar);
        bottomBar = findViewById(R.id.bottomBar);
        tvFastSpeed = findViewById(R.id.tvFastSpeed);
        seekBox = findViewById(R.id.seekBox);
        tvSeekTarget = findViewById(R.id.tvSeekTarget);
        seekBar = findViewById(R.id.seekBar);
        btnSpeed = findViewById(R.id.btnSpeed);
        playSpeed = Prefs.speed(this);
        updateSpeedButton();
        btnSpeed.setOnClickListener(v -> showSpeedPicker());

        adapter = new EpisodeAdapter();
        rvEpisodes.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        rvEpisodes.setAdapter(adapter);
        refreshEpisodes();

        findViewById(R.id.btnBackTop).setOnClickListener(v -> finish());
        findViewById(R.id.btnSkipConfig).setOnClickListener(v -> showSkipSettings());
        findViewById(R.id.btnPrev).setOnClickListener(v -> step(-1));
        findViewById(R.id.btnNext).setOnClickListener(v -> step(1));
        findViewById(R.id.btnRewind).setOnClickListener(v -> seekBy(-10000));
        findViewById(R.id.btnForward).setOnClickListener(v -> seekBy(10000));
        findViewById(R.id.btnPlayPause).setOnClickListener(v -> togglePlay());
        findViewById(R.id.btnRetry).setOnClickListener(v -> playCurrent());
        playerContainer.setOnClickListener(v -> {
            if (bottomBar.getVisibility() != View.VISIBLE) {
                showControls();
            } else {
                togglePlay();
            }
        });
        bindFastPlay(playerContainer);
        bindFastPlay(findViewById(R.id.btnForward));

        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src == null || src.episodes.isEmpty()) {
            Util.toast(this, "没有可播放的剧集");
            finish();
            return;
        }
        if (episodeIndex < 0 || episodeIndex >= src.episodes.size()) episodeIndex = 0;
        playCurrent();
        ui.post(skipOutroCheck);
        // 从历史记录进入时恢复上次播放进度；否则主动到历史里找本剧当前集的进度
        resumePos = getIntent().getLongExtra("position", 0);
        if (resumePos <= 0) resumePos = historyPosition();
        findViewById(R.id.btnPlayPause).requestFocus();
        showControls();
    }

    /** 优先使用历史记录中本剧当前集的播放进度；没有记录或不足 10 秒则从头播。 */
    private long historyPosition() {
        try {
            VodSite s = detail.site != null ? detail.site : VodSession.site;
            String title = detail.name == null ? "" : detail.name.trim();
            if (title.isEmpty() && VodSession.item != null && VodSession.item.name != null) {
                title = VodSession.item.name.trim();
            }
            if (title.isEmpty()) return 0;
            String key = (s == null ? "" : s.key) + "|" + title;
            for (VodHistory.Entry e : VodHistory.all(this)) {
                if (e == null || !key.equals(e.key)) continue;
                // 历史只记到别的集，不续播
                if (e.episodeIndex != episodeIndex) return 0;
                return e.position > 10000 ? e.position : 0;
            }
        } catch (Exception ignored) {
        }
        return 0;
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
        int kc = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_UP && holdingSpeed && !seeking) {
            stopFastPlay();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP && seeking
                && (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            commitSeek();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (kc == KeyEvent.KEYCODE_MEDIA_REWIND) {
                stepSeek(-1);
                return true;
            }
            if (kc == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                stepSeek(1);
                return true;
            }
            if (seeking) {
                if (kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER
                        || kc == KeyEvent.KEYCODE_NUMPAD_ENTER
                        || kc == KeyEvent.KEYCODE_SPACE) {
                    commitSeek();
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_BACK) {
                    cancelSeek();
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    stepSeek(kc == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                    return true;
                }
            }
            boolean hidden = bottomBar == null || bottomBar.getVisibility() != View.VISIBLE;
            if (hidden && (kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                stepSeek(kc == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                return true;
            }
            // 下键直接把焦点放到“下一集”，上键放到“片头片尾”，确认键再执行
            if (kc == KeyEvent.KEYCODE_DPAD_DOWN) {
                showControls();
                findViewById(R.id.btnNext).requestFocus();
                return true;
            }
            if (kc == KeyEvent.KEYCODE_DPAD_UP) {
                showControls();
                findViewById(R.id.btnSkipConfig).requestFocus();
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

    /**
     * 时移定位：左右键沿时间轴移动，连续按会加速（10s → 30s → 60s → 5min），
     * 松开或按 OK 从当前位置播放，按返回取消。
     */
    private void stepSeek(int dir) {
        if (player == null) {
            Util.toast(this, "播放器未就绪");
            return;
        }
        if (!seeking) {
            if (holdingSpeed) stopFastPlay();
            seeking = true;
            seekStepCount = 0;
            seekTargetMs = player.getCurrentPosition();
            seekStartedPlaying = player.isPlaying();
            if (seekStartedPlaying) player.pause();
            seekBox.setVisibility(View.VISIBLE);
        }
        seekStepCount++;
        long step = 10000L;
        if (seekStepCount > 30) step = 300000L;
        else if (seekStepCount > 15) step = 60000L;
        else if (seekStepCount > 5) step = 30000L;
        seekTargetMs += dir * step;
        long dur = player.getDuration();
        if (seekTargetMs < 0) seekTargetMs = 0;
        if (dur > 1000 && seekTargetMs > dur - 1000) seekTargetMs = dur - 1000;
        updateSeekBox(dur);
        ui.removeCallbacks(autoCommitSeek);
        ui.postDelayed(autoCommitSeek, 1200);
    }

    private void updateSeekBox(long duration) {
        String total = duration > 0 ? " / " + clock(duration) : "";
        tvSeekTarget.setText("定位 " + clock(seekTargetMs) + total);
        seekBar.setProgress(duration > 0
                ? (int) Math.min(1000, Math.max(0, seekTargetMs * 1000 / duration)) : 0);
    }

    private void commitSeek() {
        ui.removeCallbacks(autoCommitSeek);
        if (!seeking) return;
        seeking = false;
        seekStepCount = 0;
        seekBox.setVisibility(View.GONE);
        if (player == null) return;
        try {
            player.seekTo(seekTargetMs);
            if (seekStartedPlaying) player.play();
            Util.toast(this, "已定位到 " + clock(seekTargetMs));
        } catch (Exception ignored) {
        }
    }

    private void cancelSeek() {
        ui.removeCallbacks(autoCommitSeek);
        if (!seeking) return;
        seeking = false;
        seekStepCount = 0;
        seekBox.setVisibility(View.GONE);
        if (player != null && seekStartedPlaying) player.play();
        Util.toast(this, "已取消定位");
    }

    /** 倍速选择：弹窗直接选，避免反复点击循环错过目标倍速。 */
    private void showSpeedPicker() {
        final String[] labels = new String[SPEED_STEPS.length];
        int checked = 0;
        for (int i = 0; i < SPEED_STEPS.length; i++) {
            labels[i] = formatSpeed(SPEED_STEPS[i]);
            if (Math.abs(SPEED_STEPS[i] - playSpeed) < 0.01f) checked = i;
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("选择播放倍速")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    applySpeed(SPEED_STEPS[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applySpeed(float speed) {
        playSpeed = speed;
        Prefs.setSpeed(this, playSpeed);
        updateSpeedButton();
        if (player != null && !holdingSpeed) {
            try {
                player.setPlaybackSpeed(playSpeed);
            } catch (Exception ignored) {
            }
        }
        Util.toast(this, "倍速 " + formatSpeed(playSpeed));
    }

    private void updateSpeedButton() {
        if (btnSpeed != null) btnSpeed.setText(formatSpeed(playSpeed));
    }

    private String formatSpeed(float speed) {
        if (Math.abs(speed - Math.round(speed)) < 0.01f) {
            return Math.round(speed) + "x";
        }
        String s = String.format(java.util.Locale.US, "%.2f", speed);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s + "x";
    }

    private void seekBy(long deltaMs) {        if (player == null) {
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

    private String skipKey() {
        VodSite site = detail.site != null ? detail.site : VodSession.site;
        String id = detail.id == null ? "" : detail.id.trim();
        if (id.isEmpty() && detail.name != null) id = detail.name.trim();
        if (id.isEmpty() && VodSession.item != null && VodSession.item.name != null) {
            id = VodSession.item.name.trim();
        }
        return (site == null ? "" : site.key) + "|" + id;
    }

    private void loadSkipSettings() {
        String key = skipKey();
        skipIntroMs = Prefs.skipIntro(this, key) * 1000L;
        skipOutroMs = Prefs.skipOutro(this, key) * 1000L;
    }

    /** 片头必须明显早于片尾，否则跳过片头会直接落到结尾，导致看起来“卡死不能播”。 */
    private boolean introBeforeOutro(long duration) {
        if (duration <= 0) return true;
        return skipIntroMs < duration - Math.max(1000L, skipOutroMs) - 1000;
    }

    private void showSkipSettings() {
        loadSkipSettings();
        final boolean[] showing = {true};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Util.dp(this, 20);
        box.setPadding(pad, Util.dp(this, 6), pad, 0);

        final TextView now = new TextView(this);
        now.setTextSize(13);
        now.setTextColor(0xFF2BE0C8);
        now.setText("当前播放进度：--");
        box.addView(now);

        final EditText intro = skipInput("片头秒数（0 不跳过）", skipIntroMs / 1000);
        final EditText outro = skipInput("片尾秒数（最后多少秒算片尾，0 不跳过）",
                skipOutroMs / 1000);

        box.addView(skipLabel("片头：播到片头结束的位置，点下面按钮自动填入"));
        box.addView(intro);
        box.addView(skipAction("用当前播放进度设为片头", v -> {
            if (player == null) {
                Util.toast(this, "播放器未就绪");
                return;
            }
            int sec = (int) Math.min(3600, Math.max(0, player.getCurrentPosition() / 1000));
            intro.setText(String.valueOf(sec));
            Util.toast(this, "片头 = " + clock(sec * 1000L));
        }));

        box.addView(skipLabel("片尾：播到片尾开始的位置，点下面按钮按剩余时长自动填入"));
        box.addView(outro);
        box.addView(skipAction("用当前播放进度设为片尾", v -> {
            if (player == null || player.getDuration() <= 0) {
                Util.toast(this, "当前时长未知，无法自动计算，请手动填写");
                return;
            }
            long remain = Math.max(0, player.getDuration() - player.getCurrentPosition());
            int sec = (int) Math.min(3600, remain / 1000);
            outro.setText(String.valueOf(sec));
            Util.toast(this, "片尾 = 最后 " + clock(sec * 1000L));
        }));
        box.addView(skipAction("清除片头片尾", v -> {
            intro.setText("0");
            outro.setText("0");
            Util.toast(this, "已清为 0，点保存生效");
        }));

        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!showing[0]) return;
                if (player != null) {
                    long pos = player.getCurrentPosition();
                    long dur = player.getDuration();
                    now.setText("当前进度 " + clock(pos)
                            + (dur > 0 ? " / " + clock(dur) + " · 距结尾 " + clock(dur - pos) : ""));
                }
                ui.postDelayed(this, 500);
            }
        };

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        androidx.appcompat.app.AlertDialog dlg = new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("片头片尾 · 按当前进度定位")
                .setView(sv)
                .setPositiveButton("保存", (d, w) -> {
                    int in = parseSeconds(intro);
                    int out = parseSeconds(outro);
                    if (in < 0 || out < 0) {
                        Util.toast(this, "请输入 0 到 3600 之间的秒数");
                        return;
                    }
                    Prefs.setSkipTimes(this, skipKey(), in, out);
                    loadSkipSettings();
                    outroHandled = false;
                    if (player != null && skipIntroMs > 0
                            && player.getCurrentPosition() < skipIntroMs) {
                        long duration = player.getDuration();
                        if (introBeforeOutro(duration)) {
                            player.seekTo(skipIntroMs);
                        }
                    }
                    Util.toast(this, "已保存：片头 " + in + " 秒，片尾 " + out + " 秒");
                })
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnDismissListener(d -> showing[0] = false);
        dlg.show();
        ui.post(tick);
    }

    private TextView skipLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(0xFF9AA9B8);
        tv.setPadding(0, Util.dp(this, 10), 0, 0);
        return tv;
    }

    private Button skipAction(String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        return button;
    }

    private EditText skipInput(String hint, long value) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setText(String.valueOf(value));
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        return input;
    }

    private int parseSeconds(EditText input) {
        try {
            int value = Integer.parseInt(input.getText().toString().trim());
            return value >= 0 && value <= 3600 ? value : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private void bindFastPlay(View view) {
        view.setOnLongClickListener(v -> {
            startFastPlay();
            return true;
        });
        view.setOnTouchListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_UP
                    || event.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                stopFastPlay();
            }
            return false;
        });
    }

    private void startFastPlay() {
        if (player == null || holdingSpeed) return;
        player.setPlaybackSpeed(3f);
        player.play();
        holdingSpeed = true;
        tvFastSpeed.setVisibility(View.VISIBLE);
    }

    private void stopFastPlay() {
        if (!holdingSpeed) return;
        holdingSpeed = false;
        if (player != null) {
            try {
                player.setPlaybackSpeed(playSpeed > 0 ? playSpeed : 1f);
            } catch (Exception ignored) {
            }
        }
        if (tvFastSpeed != null) tvFastSpeed.setVisibility(View.GONE);
    }

    private void playCurrent() {
        playCurrent(false);
    }

    private void playCurrent(boolean auto) {
        if (!auto) cancelAuto();
        outroHandled = false;
        // 换集/换源解析期间旧播放器可能还在播：先停掉跳过片尾检测，
        // 否则旧进度会反复触发自动下一集，一路跳到没有剧集可播。
        playbackReady = false;
        loadSkipSettings();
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
        VodSession.save(this);
        VodSite srcSite = detail.site != null ? detail.site : VodSession.site;
        if (srcSite != null) Prefs.setLastVodSource(this, srcSite.key, src.name);
        showControls();

        final VodSite site = detail.site != null ? detail.site : VodSession.site;
        if (site != null && site.isSpider()) {
            final int seq = ++resolveSeq;
            progress.setVisibility(View.VISIBLE);
            errorBox.setVisibility(View.GONE);
            resolver.execute(() -> {
                try {
                    String resolved = SpiderHub.play(site, src.name, raw);
                    runOnUiThread(() -> {
                        if (seq != resolveSeq) return;
                        startWith(resolved, auto);
                    });
                } catch (Throwable e) {
                    String message = e.getMessage();
                    final String error = message == null || message.trim().isEmpty()
                            ? e.getClass().getSimpleName() : message;
                    runOnUiThread(() -> {
                        if (seq != resolveSeq) return;
                        showError("播放地址解析失败：" + error);
                    });
                }
            });
        } else {
            startWith(raw, auto);
        }
    }

    private void startWith(String raw, boolean auto) {
        playingRaw = raw;
        String key = sourceIndex + "|" + episodeIndex + "|" + raw;
        if (!key.equals(engineKey)) {
            engineKey = key;
            triedEngines.clear();
            currentEngine = Players.initialEngine(this, Players.parse(raw).url);
        }
        Players.ParsedUrl p = Players.parse(raw);
        String[] modes = Players.modes(p.url);
        attemptMode = 0;
        startPlayer(p, modes[0]);
    }

    private void cancelAuto() {
        autoSeq++;
        autoRunning = false;
        autoHops = 0;
        resumePos = 0;
        badKeys.clear();
        triedSources.clear();
    }

    private void startPlayer(Players.ParsedUrl p, String mime) {
        releasePlayer();
        final int token = ++playToken;
        playbackReady = false;
        startSeekApplied = false;
        progress.setVisibility(View.VISIBLE);
        errorBox.setVisibility(View.GONE);

        try {
            player = new PlayerEngine(this, playerContainer, currentEngine, new PlayerEngine.Listener() {
                @Override
                public void onReady() {
                    if (token != playToken) return;
                    playbackReady = true;
                    progress.setVisibility(View.GONE);
                    errorBox.setVisibility(View.GONE);
                    // 只在本次加载的第一个 READY 里定位一次；后续缓冲/跳转引起的 READY
                    // 不能再重复 seek 片头，否则会一直在片头来回跳，看起来像卡死。
                    if (!startSeekApplied) {
                        startSeekApplied = true;
                        long duration = player.getDuration();
                        long startAt = resumePos;
                        // 续播点如果落在片尾里，重新从片头/开头播，避免一进播放器就被“跳过片尾”打断
                        if (startAt > 0 && skipOutroMs > 0 && duration > 1000
                                && duration - startAt <= skipOutroMs) {
                            startAt = 0;
                        }
                        if (startAt <= 0 && skipIntroMs > 0 && introBeforeOutro(duration)) {
                            startAt = skipIntroMs;
                        }
                        if (startAt > 0 && player.getCurrentPosition() < startAt - 1000) {
                            player.seekTo(startAt);
                        }
                    }
                    resumePos = 0;
                    if (autoRunning) {
                        autoRunning = false;
                        autoHops = 0;
                        badKeys.clear();
                        triedSources.clear();
                    }
                }

                @Override
                public void onEnded() {
                    if (token != playToken) return;
                    if (outroHandled) return;
                    VodDetail.VodSource src = detail.source(sourceIndex);
                    if (src != null && episodeIndex + 1 < src.episodes.size()) step(1);
                }

                @Override
                public void onError(String reason) {
                    if (token != playToken) return;
                    tvTitle.post(() -> handlePlaybackError(token, reason));
                }
            });
            player.setPlaybackSpeed(playSpeed);
            player.start(p, mime, false);
            ui.postDelayed(() -> {
                if (token == playToken && !playbackReady) handlePlaybackError(token, "连接超时");
            }, 20000);
        } catch (Exception e) {
            handlePlaybackError(token, e.getMessage() == null ? "播放器启动失败" : e.getMessage());
        }
    }

    private void handlePlaybackError(int token, String reason) {
        if (token != playToken) return;
        Players.ParsedUrl parsed = Players.parse(playingRaw);
        String[] modes = Players.modes(parsed.url);
        if (attemptMode + 1 < modes.length) {
            attemptMode++;
            startPlayer(parsed, modes[attemptMode]);
            return;
        }
        if (tryOtherEngine()) return;
        if (tryNextSourceInDetail()) return;
        if (autoHops < MAX_AUTO_HOPS) {
            startAutoSource(reason);
            return;
        }
        autoRunning = false;
        showError("播放失败：" + reason);
    }

    /** 自动模式下，同一路由先用尽格式探测，再切换另一播放内核。 */
    private boolean tryOtherEngine() {
        if (!Prefs.PLAYER_AUTO.equals(Prefs.playerEngine(this))) return false;
        triedEngines.add(currentEngine);
        int next = currentEngine == PlayerEngine.EXO ? PlayerEngine.SYSTEM : PlayerEngine.EXO;
        if (!triedEngines.add(next)) return false;
        try {
            if (player != null && player.getCurrentPosition() > 5000) {
                resumePos = player.getCurrentPosition();
            }
        } catch (Exception ignored) {
        }
        currentEngine = next;
        attemptMode = 0;
        Players.ParsedUrl parsed = Players.parse(playingRaw);
        // 自动切换内核不打扰观看，只记录日志
        Log.i(TAG, "engine failed, switch to "
                + (next == PlayerEngine.EXO ? "EXO" : "SYSTEM"));
        startPlayer(parsed, Players.modes(parsed.url)[0]);
        return true;
    }

    private void showError(String msg) {
        progress.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        errorText.setText(msg + "\n可切换线路、换一个站点，或按重试");
    }

    /** 同一影片详情里的多个清晰度/线路依次尝试，避免整站重搜。 */
    private boolean tryNextSourceInDetail() {
        if (detail == null || detail.sources.size() < 2) return false;
        try {
            if (player != null) {
                long pos = player.getCurrentPosition();
                if (pos > 5000) resumePos = pos;
            }
        } catch (Exception ignored) {
        }
        String key = detail.site != null ? detail.site.key : "?";
        triedSources.add(key + "#" + sourceIndex);
        for (int k = 1; k <= detail.sources.size(); k++) {
            int i = (sourceIndex + k) % detail.sources.size();
            VodDetail.VodSource s = detail.sources.get(i);
            if (s.episodes.isEmpty()) continue;
            String mark = key + "#" + i;
            if (triedSources.contains(mark)) continue;
            sourceIndex = i;
            if (episodeIndex >= s.episodes.size()) episodeIndex = s.episodes.size() - 1;
            if (episodeIndex < 0) episodeIndex = 0;
            Log.i(TAG, "线路不可用，自动切换 " + i);
            playCurrent(true);
            return true;
        }
        return false;
    }

    /** 同片名在本线路找其它站点，再跨线路找源。 */
    private void startAutoSource(String reason) {
        final VodSite cur = detail.site != null ? detail.site : VodSession.site;
        if (cur != null) {
            badKeys.add(cur.key);
            Prefs.markBadSite(this, cur.key);
        }
        autoHops++;
        autoRunning = true;
        final int seq = ++autoSeq;

        long pos = 0;
        try {
            if (player != null) pos = player.getCurrentPosition();
        } catch (Exception ignored) {
        }
        if (pos > 5000) resumePos = pos;

        final VodDetail.VodSource src = detail.source(sourceIndex);
        final String epName = src != null && episodeIndex >= 0 && episodeIndex < src.episodes.size()
                ? src.episodes.get(episodeIndex).name : "";
        final int epCount = src == null ? 0 : src.episodes.size();
        final int epIndex = episodeIndex;
        final String title = detail.name == null || detail.name.trim().isEmpty()
                ? (VodSession.item != null ? VodSession.item.name : "") : detail.name;

        progress.setVisibility(View.VISIBLE);
        errorBox.setVisibility(View.VISIBLE);
        errorText.setText("播放失败，正在自动换源…");

        autoExecutor.execute(() -> AutoSource.search(this, title, epName, epIndex, epCount, cur,
                new HashSet<>(badKeys), new AutoSource.Callback() {
                    @Override
                    public boolean isCancelled() {
                        return seq != autoSeq;
                    }

                    @Override
                    public void onProgress(String message) {
                        runOnUiThread(() -> {
                            if (seq != autoSeq) return;
                            errorText.setText("播放失败，正在自动换源…\n" + message);
                        });
                    }

                    @Override
                    public void onFound(VodSite site, VodItem item, VodDetail found,
                                        int sourceIdx, int episodeIdx) {
                        runOnUiThread(() -> {
                            if (seq != autoSeq) return;
                            applyAutoFound(site, item, found, sourceIdx, episodeIdx);
                        });
                    }

                    @Override
                    public void onExhausted() {
                        runOnUiThread(() -> {
                            if (seq != autoSeq) return;
                            autoRunning = false;
                            showError("播放失败：" + reason
                                    + "\n已尝试自动换源，但没有找到可用源");
                        });
                    }
                }));
    }

    private void applyAutoFound(VodSite site, VodItem item, VodDetail found,
                                int sourceIdx, int episodeIdx) {
        if (!autoRunning) return;
        detail = found;
        if (detail.site == null) detail.site = site;
        sourceIndex = sourceIdx;
        episodeIndex = episodeIdx;
        VodSession.detail = detail;
        VodSession.site = site;
        VodSession.item = item;
        VodSession.sourceIndex = sourceIndex;
        VodSession.episodeIndex = episodeIndex;
        VodSession.save(this);
        VodDetail.VodSource autoSrc = detail.source(sourceIndex);
        if (autoSrc != null) {
            Prefs.setLastVodSource(this, site == null ? "" : site.key, autoSrc.name);
        }

        refreshEpisodes();
        if (detail.name != null && !detail.name.trim().isEmpty()) {
            tvTitle.setText(detail.name);
        } else if (item != null && item.name != null) {
            tvTitle.setText(item.name);
        }
        VodDetail.VodSource src = detail.source(sourceIndex);
        if (src != null && episodeIndex < src.episodes.size()) {
            tvEpisode.setText(src.name + " · " + src.episodes.get(episodeIndex).name);
        }
        Log.i(TAG, "自动换源成功：" + (site == null ? "" : site.name));
        playCurrent(true);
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

    private void releasePlayer() {
        stopFastPlay();
        ui.removeCallbacks(autoCommitSeek);
        seeking = false;
        seekStepCount = 0;
        if (seekBox != null) seekBox.setVisibility(View.GONE);
        playToken++;
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopFastPlay();
        ui.removeCallbacks(autoCommitSeek);
        seeking = false;
        seekStepCount = 0;
        if (seekBox != null) seekBox.setVisibility(View.GONE);
        saveHistory();
        if (player != null && player.isPlaying()) {
            wasPlaying = true;
            player.pause();
        }
    }

    /** 记录/更新播放历史（含当前进度）。 */
    private void saveHistory() {
        if (detail == null) return;
        long pos = 0;
        try {
            if (player != null) pos = player.getCurrentPosition();
        } catch (Exception ignored) {
        }
        VodHistory.save(this, detail, VodSession.site, sourceIndex, episodeIndex, pos);
        VodSession.save(this);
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
    protected void onStart() {
        super.onStart();
        if (hud != null) hud.start();
        ui.removeCallbacks(hudTick);
        ui.post(hudTick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        ui.removeCallbacks(hudTick);
        if (hud != null) hud.stop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacks(hudTick);
        if (hud != null) hud.stop();
        resolveSeq++;
        autoSeq++;
        resolver.shutdownNow();
        autoExecutor.shutdownNow();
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
