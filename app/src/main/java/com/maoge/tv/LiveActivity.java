package com.maoge.tv;

import androidx.appcompat.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.text.Layout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class LiveActivity extends AppCompatActivity {

    private static final String TAG = "LiveActivity";

    private PlayerView playerView;
    private ExoPlayer player;
    private View root;
    private View loadingBox;
    private TextView loadingText;
    private View errorBox;
    private TextView errorText;
    private View topOsd;
    private View bottomOsd;
    private TextView tvChannel;
    private TextView tvMeta;
    private TextView tvClock;
    private TextView tvInput;
    private View inputOsd;
    private View overlay;
    private TextView tvGroupTitle;
    private RecyclerView rvGroups;
    private RecyclerView rvChannels;

    private final List<LiveGroup> groups = new ArrayList<>();
    private int groupIndex = 0;
    private int channelIndex = 0;
    private int sourceIndex = 0;
    private Channel current;

    private final Set<String> failedChannels = new HashSet<>();
    private final Set<String> failedUrls = new HashSet<>();
    private long lastFailTime = 0;
    private long lastSwitchTime = 0;
    private int playToken = 0;
    private int loadSeq = 0;
    private String playingRaw = "";
    private int attemptMode = 0;
    private String nanoSessionId;
    private int nanoReopenCount = 0;
    // nanoTV 全链路诊断：JS→Java→本地代理→播放器的日志累积显示在播放页
    private final StringBuilder nanoDiag = new StringBuilder();
    private String nanoPrefix = "";
    private String nanoVer = "";
    private boolean nanoDiagActive = false;
    private long bufferSince = 0;
    private long lastPosition = -1;
    private int stallTicks = 0;
    // nano 播放看门狗：startPlayer 后 N 秒仍未 READY（卡在 IDLE / 取不到本地代理清单）时上报并触发失败
    private long nanoPlayerStartAt = 0;
    private boolean nanoNoSignalFired = false;

    private boolean overlayVisible = false;
    private int overlayPane = 0; // 0：分组，1：频道
    private boolean osdNavigation = false;
    private int osdButtonIndex = 0;
    private View[] osdButtons;
    private boolean loaded = false;
    private int resizeMode = 0;
    private String currentMode = Prefs.LIVE_MODE_BUILTIN;

    private GroupAdapter groupAdapter;
    private ChannelAdapter channelAdapter;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String numberInput = "";
    private final Runnable numberClear = () -> {
        numberInput = "";
        if (inputOsd != null) inputOsd.setVisibility(View.GONE);
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            tvClock.setText(Util.time());
            checkStall();
            checkNanoNoSignal();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_live);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = findViewById(R.id.root);
        playerView = findViewById(R.id.playerView);
        loadingBox = findViewById(R.id.loadingBox);
        loadingText = findViewById(R.id.loadingText);
        errorBox = findViewById(R.id.errorBox);
        errorText = findViewById(R.id.errorText);
        topOsd = findViewById(R.id.topOsd);
        bottomOsd = findViewById(R.id.bottomOsd);
        tvChannel = findViewById(R.id.tvChannel);
        tvMeta = findViewById(R.id.tvMeta);
        tvClock = findViewById(R.id.tvClock);
        tvInput = findViewById(R.id.tvInput);
        inputOsd = findViewById(R.id.inputOsd);
        overlay = findViewById(R.id.overlay);
        tvGroupTitle = findViewById(R.id.tvGroupTitle);
        rvGroups = findViewById(R.id.rvGroups);
        rvChannels = findViewById(R.id.rvChannels);

        LinearLayoutManager glm = new LinearLayoutManager(this);
        rvGroups.setLayoutManager(glm);
        GridLayoutManager clm = new GridLayoutManager(this, 3);
        rvChannels.setLayoutManager(clm);
        groupAdapter = new GroupAdapter();
        channelAdapter = new ChannelAdapter();
        rvGroups.setAdapter(groupAdapter);
        rvChannels.setAdapter(channelAdapter);
        rvGroups.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        rvChannels.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        ((ViewGroup) overlay).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        overlay.setFocusable(false);

        playerView.setFocusable(false);
        playerView.setClickable(true);

        findViewById(R.id.btnRetry).setOnClickListener(v -> retryAll());
        findViewById(R.id.btnMode).setOnClickListener(v -> showModeDialog());
        findViewById(R.id.btnList).setOnClickListener(v -> showOverlay());
        findViewById(R.id.btnSource).setOnClickListener(v -> switchSource(1));
        findViewById(R.id.btnScreen).setOnClickListener(v -> toggleResize());
        osdButtons = new View[]{findViewById(R.id.btnMode), findViewById(R.id.btnList),
                findViewById(R.id.btnSource), findViewById(R.id.btnScreen)};
        for (View button : osdButtons) button.setFocusable(true);

        GestureDetector detector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                if (overlayVisible) hideOverlay();
                else {
                    if (topOsd.getVisibility() == View.VISIBLE) hideOsd();
                    else showOsd();
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                toggleResize();
                return true;
            }

            @Override
            public void onLongPress(@NonNull MotionEvent e) {
                showOverlay();
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                int threshold = Util.dp(LiveActivity.this, 90);
                if (Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > threshold) {
                    switchChannel(dy < 0 ? 1 : -1);
                } else if (Math.abs(dx) > threshold) {
                    switchSource(dx < 0 ? 1 : -1);
                }
                return true;
            }
        });
        playerView.setOnTouchListener((v, event) -> {
            if (overlayVisible) return false;
            return detector.onTouchEvent(event);
        });
        overlay.setOnClickListener(v -> hideOverlay());

        // 把 nanoTV 隐藏 WebView 挂到 1px 容器，避免未 attach 导致 JS 事件循环/桥不推进。
        FrameLayout nanoContainer = new FrameLayout(this);
        nanoContainer.setVisibility(View.INVISIBLE);
        ((ViewGroup) root).addView(nanoContainer, 1, 1);
        NanoHost.get(this).attachTo(nanoContainer);
        root.requestFocus();
        currentMode = Prefs.liveMode(this);
        loadSource(false);
        handler.post(tick);
    }

    private void loadSource(boolean keep) {
        loadSource(keep, currentMode, false);
    }

    private void loadSource(boolean keep, String mode, boolean fallback) {
        final int seq = ++loadSeq;
        if (!keep) {
            loadingBox.setVisibility(View.VISIBLE);
            loadingText.setText("正在加载" + Prefs.liveModeLabel(mode) + "源…");
        }
        errorBox.setVisibility(View.GONE);
        LiveRepository.load(this, mode, (result, error) -> runOnUiThread(() -> {
            if (seq != loadSeq) return;
            if ((result == null || result.isEmpty())
                    && Prefs.LIVE_MODE_CONFIG.equals(mode) && !fallback) {
                Util.toast(this, "配置直播源不可用，已切回内置直播源");
                loadSource(keep, Prefs.LIVE_MODE_BUILTIN, true);
                return;
            }
            loadingBox.setVisibility(View.GONE);
            if (result == null || result.isEmpty()) {
                showError("直播源加载失败\n" + (error == null ? "" : error));
                return;
            }
            groups.clear();
            groups.addAll(result);
            loaded = true;
            groupAdapter.notifyDataSetChanged();
            updateGroupTitle();
            if (overlayVisible) {
                channelAdapter.notifyDataSetChanged();
                scrollOverlayToCurrent();
            }
            int gi = 0, ci = 0;
            String wantGroup = current != null ? current.group : Prefs.lastLiveGroup(LiveActivity.this);
            String wantChannel = current != null ? current.name : Prefs.lastLiveChannel(LiveActivity.this);
            int[] found = findChannel(wantGroup, wantChannel);
            if (found != null) {
                gi = found[0];
                ci = found[1];
            } else {
                gi = firstNonEmptyGroup();
                for (int i = 0; i < groups.size(); i++) {
                    String n = groups.get(i).name;
                    if (n.contains("央视") && !groups.get(i).channels.isEmpty()) {
                        gi = i;
                        break;
                    }
                }
            }
            int si = Math.min(Math.max(0, Prefs.lastLiveSource(LiveActivity.this)),
                    Math.max(0, groups.get(gi).channels.get(ci).urls.size() - 1));
            failedChannels.clear();
            failedUrls.clear();
            playAt(gi, ci, si, true);
        }));
    }

    private int firstNonEmptyGroup() {
        for (int i = 0; i < groups.size(); i++) {
            if (!groups.get(i).channels.isEmpty()) return i;
        }
        return 0;
    }

    private int[] findChannel(String group, String name) {
        if (name == null || name.isEmpty()) return null;
        for (int gi = 0; gi < groups.size(); gi++) {
            LiveGroup g = groups.get(gi);
            if (group != null && !group.isEmpty() && !g.name.equals(group)) continue;
            for (int ci = 0; ci < g.channels.size(); ci++) {
                if (g.channels.get(ci).name.equals(name)) return new int[]{gi, ci};
            }
        }
        return null;
    }

    private void playAt(int gi, int ci, int si, boolean manual) {
        if (groups.isEmpty()) return;
        if (gi < 0 || gi >= groups.size()) gi = 0;
        LiveGroup g = groups.get(gi);
        if (g.channels.isEmpty()) return;
        if (ci < 0 || ci >= g.channels.size()) ci = 0;
        closeNanoSession();
        boolean channelChanged = g.channels.get(ci) != current;
        if (manual || channelChanged) nanoReopenCount = 0;
        groupIndex = gi;
        channelIndex = ci;
        current = g.channels.get(ci);
        if (manual) {
            failedChannels.clear();
            failedUrls.clear();
        } else {
            failedUrls.clear();
        }
        if (si < 0 || si >= current.urls.size()) si = 0;
        sourceIndex = si;
        errorBox.setVisibility(View.GONE);
        playCurrent();
        saveLast();
        updateOsd();
        showOsd();
        if (overlayVisible) {
            channelAdapter.notifyDataSetChanged();
            scrollOverlayToCurrent();
        }
    }

    private void playCurrent() {
        if (current == null || current.urls.isEmpty()) {
            onChannelFailed("没有可用线路");
            return;
        }
        if (sourceIndex < 0 || sourceIndex >= current.urls.size()) sourceIndex = 0;
        playingRaw = current.urls.get(sourceIndex);
        if (NanoHost.isNanoUrl(playingRaw)) {
            playNano();
            return;
        }
        Players.ParsedUrl p = Players.parse(playingRaw);
        if (p.url.isEmpty()) {
            onSourceFailed("地址为空");
            return;
        }
        String[] modes = Players.modes(p.url);
        attemptMode = 0;
        startPlayer(p, modes[0]);
    }

    private void refreshDiag() {
        runOnUiThread(() -> {
            if (!nanoDiagActive) return;
            loadingText.setText(nanoPrefix + "\n" + nanoDiag);
            scrollLogToBottom();
        });
    }

    private void diagLog(String line) {
        if (!nanoDiagActive) return;
        runOnUiThread(() -> {
            if (!nanoDiagActive) return;
            nanoDiag.append(line).append('\n');
            if (nanoDiag.length() > 6000) nanoDiag.delete(0, nanoDiag.length() - 6000);
            loadingText.setText(nanoPrefix + "\n" + nanoDiag);
            scrollLogToBottom();
        });
    }

    /** 让诊断 TextView 始终滚到最新一行，避免长日志底部（hls/player 关键行）被裁掉。 */
    private void scrollLogToBottom() {
        loadingText.post(() -> {
            Layout l = loadingText.getLayout();
            if (l == null) return;
            int want = l.getHeight() - loadingText.getHeight()
                    + loadingText.getCompoundPaddingTop() + loadingText.getCompoundPaddingBottom();
            loadingText.scrollTo(0, Math.max(0, want));
        });
    }

    private void playNano() {
        final String channelId = NanoHost.channelIdOf(playingRaw);
        final String name = current == null ? "" : current.name;
        String v = "";
        try {
            v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        nanoVer = "  v" + v;
        nanoPrefix = "正在解析 " + name + nanoVer;
        nanoDiag.setLength(0);
        nanoDiagActive = true;
        nanoPlayerStartAt = 0;
        nanoNoSignalFired = false;
        // 必须先 releasePlayerOnly（其内部 playToken++ 会作废旧播放器回调），再捕获 token；
        // 否则 resolve 回调时 token != playToken 恒成立，命中守卫跳过 startPlayer，永远不出画面。
        releasePlayerOnly();
        final int token = ++playToken;
        loadingBox.setVisibility(View.VISIBLE);
        errorBox.setVisibility(View.GONE);
        refreshDiag();
        // 诊断：JS / Java / 本地代理 / 播放器全链路日志累积显示，一次截图定位卡点。
        NanoHost.setPluginLogger(this::diagLog);
        NanoHls.setLogger(this::diagLog);
        new Thread(() -> {
            try {
                NanoHost.Resolved r = NanoHost.resolve(getApplicationContext(), channelId);
                runOnUiThread(() -> {
                    if (isFinishing() || token != playToken) {
                        NanoHost.mediaActivity(LiveActivity.this, r.sessionId, "closed");
                        return;
                    }
                    nanoSessionId = r.sessionId;
                    nanoPrefix = "正在播放 " + name + nanoVer;
                    diagLog("java:startPlayer url=" + r.url);
                    Players.ParsedUrl p = new Players.ParsedUrl();
                    p.url = r.url;
                    startPlayer(p, MimeTypes.APPLICATION_M3U8);
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    if (token != playToken) return;
                    // 解析失败：停住显示完整日志与错误，便于截图（不自动重试）。
                    nanoDiagActive = false;
                    loadingText.setText("解析失败 " + name + nanoVer + "\n" + nanoDiag + "错误: " + msg);
                    scrollLogToBottom();
                    NanoHost.setPluginLogger(null);
                    NanoHls.setLogger(null);
                });
            }
        }, "nano-play").start();
    }

    private void closeNanoSession() {
        String sid = nanoSessionId;
        nanoSessionId = null;
        if (sid != null) NanoHost.mediaActivity(this, sid, "closed");
    }

    private void startPlayer(Players.ParsedUrl p, String mime) {
        releasePlayerOnly();
        final int token = ++playToken;
        loadingBox.setVisibility(View.VISIBLE);
        if (nanoDiagActive) {
            nanoPrefix = "正在播放 " + (current == null ? "" : current.name) + nanoVer;
            diagLog("java:startPlayer prepare");
            nanoPlayerStartAt = System.currentTimeMillis();
            nanoNoSignalFired = false;
        } else {
            nanoPlayerStartAt = 0;
            loadingText.setText("正在播放 " + (current == null ? "" : current.name));
        }
        bufferSince = 0;
        lastPosition = -1;
        stallTicks = 0;

        try {
            player = Players.build(this, p.headers);
        } catch (Exception e) {
            showError("播放器启动失败：" + e.getMessage());
            return;
        }
        playerView.setPlayer(player);
        final boolean[] bufferingLogged = {false};
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (token != playToken) return;
                if (state == Player.STATE_READY) {
                    diagLog("player:READY 画面已出");
                    loadingBox.setVisibility(View.GONE);
                    errorBox.setVisibility(View.GONE);
                    bufferSince = 0;
                    nanoDiagActive = false;
                    NanoHost.setPluginLogger(null);
                    NanoHls.setLogger(null);
                } else if (state == Player.STATE_BUFFERING) {
                    if (!bufferingLogged[0]) {
                        bufferingLogged[0] = true;
                        diagLog("player:BUFFERING");
                    }
                } else if (state == Player.STATE_ENDED) {
                    diagLog("player:ENDED");
                    handler.post(() -> {
                        if (token == playToken) onSourceFailed("播放结束");
                    });
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (token != playToken) return;
                Log.w(TAG, "player error: " + error.getErrorCodeName());
                diagLog("player:ERROR " + error.getErrorCodeName()
                        + (error.getMessage() == null ? "" : ": " + error.getMessage()));
                handler.post(() -> {
                    if (token == playToken) onSourceFailed(error.getErrorCodeName());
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

    private void onSourceFailed(String reason) {
        long now = System.currentTimeMillis();
        if (now - lastFailTime < 450) return;
        lastFailTime = now;
        if (current == null) return;

        Log.w(TAG, "source failed: " + reason + " " + playingRaw);

        if (NanoHost.isNanoUrl(playingRaw)) {
            String sid = nanoSessionId;
            if (nanoReopenCount < 2) {
                nanoReopenCount++;
                nanoSessionId = null;
                if (sid != null) {
                    NanoHost.mediaActivity(this, sid, "reopenRequired");
                    NanoHost.invalidate(this, sid);
                }
                Util.toast(this, "直播源中断，正在重新寻源…");
                playNano();
                return;
            }
            nanoSessionId = null;
            if (sid != null) NanoHost.mediaActivity(this, sid, "closed");
        }

        String[] modes = Players.modes(Players.parse(playingRaw).url);
        if (attemptMode + 1 < modes.length) {
            attemptMode++;
            Players.ParsedUrl p = Players.parse(playingRaw);
            startPlayer(p, modes[attemptMode]);
            return;
        }

        failedUrls.add(playingRaw);
        int next = nextSource();
        if (next >= 0) {
            sourceIndex = next;
            updateOsd();
            playCurrent();
            return;
        }
        onChannelFailed(reason);
    }

    private int nextSource() {
        if (current == null) return -1;
        for (int i = 0; i < current.urls.size(); i++) {
            if (!failedUrls.contains(current.urls.get(i))) {
                if (i != sourceIndex) return i;
            }
        }
        return -1;
    }

    private void onChannelFailed(String reason) {
        if (current != null) failedChannels.add(current.key());
        int total = totalChannels();
        if (total == 0) {
            showError("没有可用频道");
            return;
        }
        if (failedChannels.size() >= total) {
            showError("所有频道都暂时无法播放\n按 OK 重新尝试");
            return;
        }
        int[] next = nextAvailableChannel();
        if (next == null) {
            showError("没有可用频道");
            return;
        }
        Util.toast(this, "无可用线路，切换：" + groups.get(next[0]).channels.get(next[1]).name);
        playAt(next[0], next[1], 0, false);
    }

    private int totalChannels() {
        int n = 0;
        for (LiveGroup g : groups) n += g.channels.size();
        return n;
    }

    private int[] nextAvailableChannel() {
        List<int[]> flat = new ArrayList<>();
        int cur = -1;
        for (int gi = 0; gi < groups.size(); gi++) {
            LiveGroup g = groups.get(gi);
            for (int ci = 0; ci < g.channels.size(); ci++) {
                Channel c = g.channels.get(ci);
                if (current == c) cur = flat.size();
                flat.add(new int[]{gi, ci});
            }
        }
        if (flat.isEmpty()) return null;
        int start = cur < 0 ? 0 : cur;
        for (int k = 1; k <= flat.size(); k++) {
            int[] pos = flat.get((start + k) % flat.size());
            Channel c = groups.get(pos[0]).channels.get(pos[1]);
            if (!failedChannels.contains(c.key())) return pos;
        }
        return null;
    }

    private void switchChannel(int delta) {
        if (groups.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - lastSwitchTime < 220) return;
        lastSwitchTime = now;
        LiveGroup g = groups.get(groupIndex);
        if (g.channels.isEmpty()) return;
        int ci = (channelIndex + delta) % g.channels.size();
        if (ci < 0) ci += g.channels.size();
        playAt(groupIndex, ci, 0, true);
        Util.toast(this, g.channels.get(ci).name);
    }

    private void switchSource(int delta) {
        if (current == null) return;
        if (current.urls.size() <= 1) {
            Util.toast(this, "当前频道只有一个源");
            return;
        }
        failedUrls.clear();
        sourceIndex = (sourceIndex + delta) % current.urls.size();
        if (sourceIndex < 0) sourceIndex += current.urls.size();
        updateOsd();
        playCurrent();
        showOsd();
        Util.toast(this, "线路 " + (sourceIndex + 1) + "/" + current.urls.size());
    }

    private void jumpToNumber(int number) {
        if (groups.isEmpty()) return;
        List<int[]> flat = new ArrayList<>();
        for (int gi = 0; gi < groups.size(); gi++) {
            for (int ci = 0; ci < groups.get(gi).channels.size(); ci++) flat.add(new int[]{gi, ci});
        }
        if (number < 1 || number > flat.size()) {
            Util.toast(this, "没有第 " + number + " 台");
            return;
        }
        int[] pos = flat.get(number - 1);
        playAt(pos[0], pos[1], 0, true);
        Util.toast(this, groups.get(pos[0]).channels.get(pos[1]).name);
    }

    private void checkStall() {
        if (player == null || !loaded) return;
        int state = player.getPlaybackState();
        long now = System.currentTimeMillis();
        if (state == Player.STATE_BUFFERING) {
            if (bufferSince == 0) bufferSince = now;
            else if (now - bufferSince > 12000) {
                bufferSince = 0;
                onSourceFailed("缓冲超时");
            }
        } else {
            bufferSince = 0;
            if (state == Player.STATE_READY && player.isPlaying()) {
                long pos = player.getCurrentPosition();
                if (pos == lastPosition) {
                    stallTicks++;
                    if (stallTicks >= 15) {
                        stallTicks = 0;
                        onSourceFailed("播放卡住");
                    }
                } else {
                    lastPosition = pos;
                    stallTicks = 0;
                }
            }
        }
    }

    /** nano 播放看门狗：startPlayer 后 25s 仍未 READY（多为卡在 IDLE，本地代理清单没拉到），
     *  打印一行可见日志并触发失败流程，避免一直停在「正在解析」。 */
    private void checkNanoNoSignal() {
        if (!nanoDiagActive || nanoNoSignalFired) return;
        if (player == null || nanoPlayerStartAt == 0) return;
        int state = player.getPlaybackState();
        if (state == Player.STATE_READY) return;
        if (System.currentTimeMillis() - nanoPlayerStartAt < 25000) return;
        nanoNoSignalFired = true;
        String stateName;
        switch (state) {
            case Player.STATE_IDLE: stateName = "IDLE"; break;
            case Player.STATE_BUFFERING: stateName = "BUFFERING"; break;
            case Player.STATE_ENDED: stateName = "ENDED"; break;
            default: stateName = String.valueOf(state); break;
        }
        diagLog("player:NOSIGNAL 25s未出画面 状态=" + stateName
                + "（若上方无 hls:manifest 行，说明播放器没向本地代理请求清单）");
        onSourceFailed("播放无信号");
    }

    private void retryAll() {
        failedChannels.clear();
        failedUrls.clear();
        errorBox.setVisibility(View.GONE);
        closeNanoSession();
        nanoReopenCount = 0;
        if (current != null && !groups.isEmpty()) {
            playCurrent();
        } else {
            loadSource(false);
        }
    }

    private void showModeDialog() {
        if (overlayVisible) hideOverlay();
        final String[] modes = {
                Prefs.LIVE_MODE_BUILTIN, Prefs.LIVE_MODE_CONFIG, Prefs.LIVE_MODE_SCRIPT};
        final String[] labels = {"内置直播源", "配置直播源", "脚本直播源（JS/PY）"};
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(currentMode)) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择直播源")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    String mode = modes[which];
                    if (mode.equals(currentMode)) return;
                    if (Prefs.LIVE_MODE_SCRIPT.equals(mode) && Prefs.liveScript(this).isEmpty()) {
                        Util.toast(this, "未配置直播脚本，请先到设置里填写");
                        return;
                    }
                    currentMode = mode;
                    Prefs.setLiveMode(this, mode);
                    failedChannels.clear();
                    failedUrls.clear();
                    loadSource(false);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showError(String msg) {
        osdNavigation = false;
        hideOverlay();
        releasePlayerOnly();
        loadingBox.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        errorText.setText(msg);
        showOsd();
    }

    private void releasePlayerOnly() {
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

    private void releasePlayer() {
        releasePlayerOnly();
        loadingBox.setVisibility(View.GONE);
    }

    private void updateOsd() {
        if (current == null) return;
        tvChannel.setText(current.name);
        String extra = current.urls.size() > 1
                ? " · 线路 " + (sourceIndex + 1) + "/" + current.urls.size()
                : "";
        tvMeta.setText(current.group + extra + " · " + Prefs.liveModeLabel(currentMode));
        tvClock.setText(Util.time());
        if (overlayVisible) updateGroupTitle();
    }

    private void updateGroupTitle() {
        if (groups.isEmpty() || groupIndex < 0 || groupIndex >= groups.size()) {
            tvGroupTitle.setText("");
            return;
        }
        LiveGroup g = groups.get(groupIndex);
        tvGroupTitle.setText(g.name + "   " + g.channels.size() + " 个频道");
    }

    private void saveLast() {
        if (current == null) return;
        Prefs.setLastLive(this, current.group, current.name, sourceIndex);
    }

    private void showOsd() {
        topOsd.setVisibility(View.VISIBLE);
        bottomOsd.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideOsd);
        handler.postDelayed(hideOsd, 6000);
    }

    private final Runnable hideOsd = () -> {
        if (!overlayVisible && !osdNavigation) {
            topOsd.setVisibility(View.GONE);
            bottomOsd.setVisibility(View.GONE);
        }
    };

    private void hideOsd() {
        if (!overlayVisible && !osdNavigation) {
            topOsd.setVisibility(View.GONE);
            bottomOsd.setVisibility(View.GONE);
        }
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

    private void toggleOverlay() {
        if (overlayVisible) hideOverlay();
        else showOverlay();
    }

    private void showOverlay() {
        if (groups.isEmpty()) return;
        overlayVisible = true;
        overlayPane = 0;
        osdNavigation = false;
        overlay.setVisibility(View.VISIBLE);
        topOsd.setVisibility(View.GONE);
        bottomOsd.setVisibility(View.GONE);
        groupAdapter.notifyDataSetChanged();
        channelAdapter.notifyDataSetChanged();
        updateGroupTitle();
        focusOverlayGroup();
    }

    private void hideOverlay() {
        overlayVisible = false;
        overlay.setVisibility(View.GONE);
        root.requestFocus();
        showOsd();
    }

    private void scrollOverlayToCurrent() {
        groupAdapter.notifyDataSetChanged();
        channelAdapter.notifyDataSetChanged();
        rvChannels.post(() -> rvChannels.scrollToPosition(Math.max(0, channelIndex)));
    }

    private void focusOverlayGroup() {
        if (!overlayVisible || groups.isEmpty()) return;
        overlayPane = 0;
        final int pos = Math.max(0, Math.min(groupIndex, groups.size() - 1));
        rvGroups.scrollToPosition(pos);
        rvGroups.post(() -> {
            if (!overlayVisible || overlayPane != 0) return;
            RecyclerView.ViewHolder holder = rvGroups.findViewHolderForAdapterPosition(pos);
            if (holder != null) holder.itemView.requestFocus();
            else rvGroups.requestFocus();
        });
    }

    private void focusOverlayChannel() {
        if (!overlayVisible || groupIndex < 0 || groupIndex >= groups.size()) return;
        int count = groups.get(groupIndex).channels.size();
        if (count == 0) {
            Util.toast(this, "该分组暂无频道");
            focusOverlayGroup();
            return;
        }
        overlayPane = 1;
        channelIndex = Math.max(0, Math.min(channelIndex, count - 1));
        final int pos = channelIndex;
        rvChannels.scrollToPosition(pos);
        rvChannels.post(() -> {
            if (!overlayVisible || overlayPane != 1) return;
            RecyclerView.ViewHolder holder = rvChannels.findViewHolderForAdapterPosition(pos);
            if (holder != null) holder.itemView.requestFocus();
            else rvChannels.requestFocus();
        });
    }

    private void moveOverlayGroup(int delta) {
        if (groups.isEmpty()) return;
        int old = groupIndex;
        groupIndex = (groupIndex + delta) % groups.size();
        if (groupIndex < 0) groupIndex += groups.size();
        channelIndex = 0;
        groupAdapter.notifyItemChanged(old);
        groupAdapter.notifyItemChanged(groupIndex);
        channelAdapter.notifyDataSetChanged();
        updateGroupTitle();
        focusOverlayGroup();
    }

    private void moveOverlayChannel(int delta) {
        if (groupIndex < 0 || groupIndex >= groups.size()) return;
        int count = groups.get(groupIndex).channels.size();
        if (count == 0) return;
        int old = Math.max(0, Math.min(channelIndex, count - 1));
        channelIndex = Math.max(0, Math.min(old + delta, count - 1));
        if (old != channelIndex) {
            channelAdapter.notifyItemChanged(old);
            channelAdapter.notifyItemChanged(channelIndex);
        }
        focusOverlayChannel();
    }

    private void playOverlayChannel() {
        if (groupIndex < 0 || groupIndex >= groups.size()) return;
        LiveGroup group = groups.get(groupIndex);
        if (channelIndex < 0 || channelIndex >= group.channels.size()) return;
        int gi = groupIndex;
        int ci = channelIndex;
        hideOverlay();
        playAt(gi, ci, sourceIndex, true);
    }

    private void enterOsdNavigation() {
        if (osdButtons == null || osdButtons.length == 0) return;
        osdNavigation = true;
        osdButtonIndex = 0;
        showOsd();
        osdButtons[osdButtonIndex].requestFocus();
    }

    private void exitOsdNavigation() {
        osdNavigation = false;
        root.requestFocus();
        showOsd();
    }

    private boolean dispatchOsdKey(KeyEvent event) {
        int keyCode = event.getKeyCode();
        boolean handled = keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_CHANNEL_UP
                || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_SPACE
                || keyCode == KeyEvent.KEYCODE_MENU
                || keyCode == KeyEvent.KEYCODE_BACK;
        if (!handled) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                switchChannel(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                switchChannel(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                int delta = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                osdButtonIndex = (osdButtonIndex + delta + osdButtons.length) % osdButtons.length;
                osdButtons[osdButtonIndex].requestFocus();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE:
                if (event.getRepeatCount() == 0) osdButtons[osdButtonIndex].performClick();
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_BACK:
                exitOsdNavigation();
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!overlayVisible && osdNavigation && dispatchOsdKey(event)) return true;
        if (!overlayVisible) return super.dispatchKeyEvent(event);

        int keyCode = event.getKeyCode();
        boolean handled = keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_CHANNEL_UP
                || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_SPACE
                || keyCode == KeyEvent.KEYCODE_MENU
                || keyCode == KeyEvent.KEYCODE_INFO
                || keyCode == KeyEvent.KEYCODE_GUIDE
                || keyCode == KeyEvent.KEYCODE_BACK;
        if (!handled) return super.dispatchKeyEvent(event);
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;

        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                if (overlayPane == 0) moveOverlayGroup(-1);
                else moveOverlayChannel(-3);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                if (overlayPane == 0) moveOverlayGroup(1);
                else moveOverlayChannel(3);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (overlayPane == 1 && channelIndex % 3 == 0) focusOverlayGroup();
                else if (overlayPane == 1) moveOverlayChannel(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (overlayPane == 0) focusOverlayChannel();
                else moveOverlayChannel(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE:
                if (event.getRepeatCount() > 0) return true;
                if (overlayPane == 0) focusOverlayChannel();
                else playOverlayChannel();
                return true;
            case KeyEvent.KEYCODE_MENU:
                hideOverlay();
                Util.toast(this, "重新加载" + Prefs.liveModeLabel(currentMode));
                loadSource(true);
                return true;
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_GUIDE:
            case KeyEvent.KEYCODE_BACK:
                hideOverlay();
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (overlayVisible) {
            return super.onKeyDown(keyCode, event);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                switchChannel(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                switchChannel(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                switchSource(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                switchSource(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE:
                if (errorBox.getVisibility() == View.VISIBLE) retryAll();
                else showOverlay();
                return true;
            case KeyEvent.KEYCODE_MENU:
                enterOsdNavigation();
                return true;
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_GUIDE:
                toggleOverlay();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (player != null) {
                    if (player.isPlaying()) player.pause();
                    else player.play();
                }
                return true;
            default:
                if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
                    numberInput += (char) ('0' + (keyCode - KeyEvent.KEYCODE_0));
                    tvInput.setText(numberInput);
                    inputOsd.setVisibility(View.VISIBLE);
                    handler.removeCallbacks(numberClear);
                    handler.postDelayed(() -> {
                        int n = 0;
                        try {
                            n = Integer.parseInt(numberInput);
                        } catch (Exception ignored) {
                        }
                        numberClear.run();
                        if (n > 0) jumpToNumber(n);
                    }, 1600);
                    return true;
                }
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (overlayVisible) {
            hideOverlay();
        } else if (osdNavigation) {
            exitOsdNavigation();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (current != null && player == null && loaded) {
            playCurrent();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        releasePlayerOnly();
        closeNanoSession();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        releasePlayerOnly();
        closeNanoSession();
        nanoDiagActive = false;
        NanoHost.setPluginLogger(null);
        NanoHls.setLogger(null);
        NanoHost.get(this).detach();
        if (isFinishing()) NanoHost.stop(this);
    }

    private class GroupAdapter extends RecyclerView.Adapter<GroupAdapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            final TextView text;

            VH(View itemView) {
                super(itemView);
                text = itemView.findViewById(R.id.tvGroup);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_group, parent, false);
            v.setFocusable(true);
            v.setClickable(true);
            v.setOnClickListener(view -> {
                int pos = rvGroups.getChildAdapterPosition(view);
                if (pos < 0 || pos == groupIndex) {
                    focusOverlayChannel();
                    return;
                }
                int old = groupIndex;
                groupIndex = pos;
                channelIndex = 0;
                groupAdapter.notifyItemChanged(old);
                groupAdapter.notifyItemChanged(groupIndex);
                channelAdapter.notifyDataSetChanged();
                updateGroupTitle();
                focusOverlayChannel();
            });
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            LiveGroup g = groups.get(position);
            holder.text.setText(g.name + "  (" + g.channels.size() + ")");
            boolean selected = position == groupIndex;
            holder.itemView.setSelected(selected);
            // 用 ColorStateList：选中态 accent2 高亮、焦点态深色（避免亮青底上白/青字看不见），
            // 不要用 setTextColor(int) 覆盖，否则选择器状态失效。
            holder.text.setTextColor(ContextCompat.getColorStateList(LiveActivity.this, R.color.text_item));
        }

        @Override
        public int getItemCount() {
            return groups.size();
        }
    }

    private class ChannelAdapter extends RecyclerView.Adapter<ChannelAdapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            final TextView name;
            final TextView count;

            VH(View itemView) {
                super(itemView);
                name = itemView.findViewById(R.id.tvName);
                count = itemView.findViewById(R.id.tvCount);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_channel, parent, false);
            v.setFocusable(true);
            v.setClickable(true);
            v.setOnClickListener(view -> {
                int pos = rvChannels.getChildAdapterPosition(view);
                if (pos < 0) return;
                channelIndex = pos;
                hideOverlay();
                playAt(groupIndex, pos, sourceIndex, true);
            });
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            if (groupIndex < 0 || groupIndex >= groups.size()) return;
            Channel c = groups.get(groupIndex).channels.get(position);
            holder.name.setText(c.name);
            holder.count.setText(c.urls.size() > 1 ? c.urls.size() + "源" : "");
            boolean isCur = position == channelIndex;
            holder.itemView.setSelected(isCur);
            holder.name.setTextColor(ContextCompat.getColorStateList(LiveActivity.this, R.color.text_item));
        }

        @Override
        public int getItemCount() {
            if (groupIndex < 0 || groupIndex >= groups.size()) return 0;
            return groups.get(groupIndex).channels.size();
        }
    }
}
