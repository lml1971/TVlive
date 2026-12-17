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
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class LiveActivity extends BaseActivity {

    private static final String TAG = "LiveActivity";

    private PlayerView playerView;
    private ExoPlayer player;
    /** 网页直播：接口地址本身是网页时，用铺满屏幕的 WebView 打开。 */
    private WebView webView;
    private boolean webMode = false;
    private View webFullscreenBox;
    private WebChromeClient.CustomViewCallback webFullscreenCallback;
    /** 网页自动播放 / 自动全屏：轮询任务与状态。 */
    private Runnable webAutoTask;
    private int webAutoTry;
    private boolean webVideoFound;
    /** 已把网页播放器容器铺满屏幕（网页全屏 API 不可用时的兜底），返回键先还原。 */
    private boolean webCssFullscreen;
    /** 当前播放器创建时使用的请求头：ExoPlayer 的数据源工厂在 build 时固定，换台换头必须重建。 */
    private Map<String, String> playerHeaders;
    private Player.Listener playerListener;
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
    private ImageView ivOsdLogo;
    private TextView tvInput;
    private View inputOsd;
    private Hud hud;
    private View overlay;
    private TextView tvGroupTitle;
    private TextView tvWallTotal;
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
    private long bufferSince = 0;
    private long lastPosition = -1;
    private int stallTicks = 0;
    /** 同一线路原地重连次数，避免一次网络抖动就直接换台。 */
    private int sameSourceRetries = 0;
    /**
     * 直播源被劫持/跳到广告页时，自动重连同一直播源的次数。
     * 效果等价于手动“换台再换回来”，并逐次更换请求 UA/Referer 绕过劫持。
     */
    private int hijackRetries = 0;
    /** 脚本直播地址带时效，重连无效时重新执行脚本换新地址。 */
    private int scriptRefreshes = 0;
    private long readySince = 0;

    /** 置顶节目单。 */
    private View epgBar;
    private TextView tvEpgNow;
    private TextView tvEpgNext;
    private String epgNowText = "";
    private String epgNextText = "";
    private String lastEpgChannel = "";

    /** 跨直播源回退：换到其它模式后要回到同名节目。 */
    private String pendingChannelName;
    private String pendingChannelGroup;
    private final Set<String> triedModes = new HashSet<>();
    private long lastModeFallbackAt = 0;
    /** 脚本直播地址有时效，出图后在后台提前刷新，避免 5-7 分钟后断源。 */
    private boolean scriptRefreshing = false;
    private boolean refreshRestart = false;
    private long lastScriptRefreshAt = 0;
    /** 刷新请求的序号：刷新超时被判定卡死后会重发，旧请求回来时不能覆盖新结果。 */
    private int scriptRefreshSeq = 0;
    /** 一次脚本刷新的起点，用来发现“刷新请求卡住后又断流”的死等状态。 */
    private long scriptRefreshStartedAt = 0;
    private static final long SCRIPT_REFRESH_MS = 150_000L;
    /** 刷新超时：脚本执行有 30s 上限，超过这个时间还没回调就允许重新发起。 */
    private static final long SCRIPT_REFRESH_STUCK_MS = 25_000L;

    private boolean overlayVisible = false;
    private int overlayPane = 0; // 0：分组，1：频道
    private boolean osdNavigation = false;
    private int osdButtonIndex = 0;
    private View[] osdButtons;
    private boolean loaded = false;
    private int resizeMode = 0;
    private String currentMode = Prefs.LIVE_MODE_BUILTIN;
    private int currentSourceIndex = 0;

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
            updateEpgBar();
            if (hud != null) hud.tick();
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
        ivOsdLogo = findViewById(R.id.ivOsdLogo);
        tvInput = findViewById(R.id.tvInput);
        inputOsd = findViewById(R.id.inputOsd);
        epgBar = findViewById(R.id.epgBar);
        tvEpgNow = findViewById(R.id.tvEpgNow);
        tvEpgNext = findViewById(R.id.tvEpgNext);
        hud = new Hud(this);
        // 手机竖屏时只显示“正在播出”，避免和右上角日期时间重叠
        float density = getResources().getDisplayMetrics().density;
        int widthDp = Math.round(getResources().getDisplayMetrics().widthPixels / density);
        if (widthDp < 720) {
            tvEpgNext.setVisibility(View.GONE);
            tvEpgNow.setMaxWidth(Math.round(widthDp * 0.55f * density));
        }
        overlay = findViewById(R.id.overlay);
        tvGroupTitle = findViewById(R.id.tvGroupTitle);
        tvWallTotal = findViewById(R.id.tvWallTotal);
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
        playerView.setKeepContentOnPlayerReset(true);

        findViewById(R.id.btnRetry).setOnClickListener(v -> retryAll());
        findViewById(R.id.btnMode).setOnClickListener(v -> showModeDialog());
        findViewById(R.id.btnList).setOnClickListener(v -> showOverlay());
        findViewById(R.id.btnEpg).setOnClickListener(v -> showEpgDialog());
        findViewById(R.id.btnSource).setOnClickListener(v -> switchSource(1));
        findViewById(R.id.btnScreen).setOnClickListener(v -> toggleResize());
        findViewById(R.id.btnAudio).setOnClickListener(v -> showAudioDialog());
        osdButtons = new View[]{findViewById(R.id.btnMode), findViewById(R.id.btnList),
                findViewById(R.id.btnEpg), findViewById(R.id.btnSource),
                findViewById(R.id.btnScreen), findViewById(R.id.btnAudio)};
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
        // 用“几乎透明但可见”的容器：部分 WebView 会把不可见视图当后台，
        // 暂停 JS 定时器/请求，表现为脚本直播播一会儿就断流。
        nanoContainer.setAlpha(0.01f);
        nanoContainer.setVisibility(View.VISIBLE);
        ((ViewGroup) root).addView(nanoContainer, 2, 2);
        NanoHost.get(this).attachTo(nanoContainer);
        root.requestFocus();
        restoreInitialSource();

        // 不缓存直播频道列表/播放地址，每次启动都重新执行脚本或读取源，
        // 避免拿过期地址起播导致解析失败、卡顿。
        LiveCache.clearLegacy(this);
        loadSource(false);
        handler.post(tick);
    }

    /** 本次进程内用户手动选择过的直播源；进程重启后清空，回到内置源。 */
    private static String sessionMode = null;
    private static int sessionIndex = -1;

    /** 软件重启后固定加载内置源；脚本源、配置源只保留本次运行内手动选择的结果。 */
    private void restoreInitialSource() {
        if (sessionMode != null) {
            currentMode = sessionMode;
            currentSourceIndex = LiveRepository.clampSourceIndex(this, sessionMode, sessionIndex);
            return;
        }
        currentMode = Prefs.LIVE_MODE_BUILTIN;
        currentSourceIndex = LiveRepository.clampSourceIndex(this, currentMode,
                Prefs.liveSourceIndex(this, currentMode));
        sessionMode = currentMode;
        sessionIndex = currentSourceIndex;
    }

    private void loadSource(boolean keep) {
        loadSource(keep, currentMode, currentSourceIndex);
    }

    private void loadSource(boolean keep, String mode, int index) {
        final int source = LiveRepository.clampSourceIndex(this, mode, index);
        if (!mode.equals(currentMode) || source != currentSourceIndex) {
            refreshRestart = false;
        }
        currentMode = mode;
        currentSourceIndex = source;
        sessionMode = mode;
        sessionIndex = source;
        Prefs.setLiveMode(this, mode);
        Prefs.setLiveSourceIndex(this, mode, source);
        final int seq = ++loadSeq;
        if (!keep) {
            loadingBox.setVisibility(View.VISIBLE);
            loadingText.setText("正在加载" + LiveRepository.sourceLabel(this,mode, source) + "…");
        }
        errorBox.setVisibility(View.GONE);
        LiveRepository.load(this, mode, source, (result, error) -> runOnUiThread(() -> {
            if (seq != loadSeq) return;
            if (result == null || result.isEmpty()) {
                triedModes.add(mode + ":" + source);
                if (loadNextSource(keep)) return;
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
            startEpg();
            if (overlayVisible) {
                channelAdapter.notifyDataSetChanged();
                scrollOverlayToCurrent();
            }
            // 失败后自动切换了直播源模式：优先回到切换前的同名节目
            if (pendingChannelName != null) {
                int[] want = findChannel(pendingChannelGroup, pendingChannelName);
                if (want == null) want = findChannelByProgram(pendingChannelName);
                String name = pendingChannelName;
                pendingChannelName = null;
                pendingChannelGroup = null;
                if (want != null) {
                    failedChannels.clear();
                    failedUrls.clear();
                    Channel ch = groups.get(want[0]).channels.get(want[1]);
                    int si = Math.min(Math.max(0, sourceIndex),
                            Math.max(0, ch.urls.size() - 1));
                    playAt(want[0], want[1], si, false);
                    Util.toast(this, "已切换到" + LiveRepository.sourceLabel(this,currentMode, currentSourceIndex) + "同名节目：" + name);
                    return;
                }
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
            if (groups.isEmpty()) {
                showError("直播源为空");
                return;
            }
            if (gi >= groups.size()) gi = 0;
            if (groups.get(gi).channels.isEmpty()) {
                gi = firstNonEmptyGroup();
                ci = 0;
            }
            if (groups.get(gi).channels.isEmpty()) {
                showError("直播源没有可用频道");
                return;
            }
            int si = Math.min(Math.max(0, Prefs.lastLiveSource(LiveActivity.this)),
                    Math.max(0, groups.get(gi).channels.get(ci).urls.size() - 1));
            failedChannels.clear();
            failedUrls.clear();
            playAt(gi, ci, si, true);
        }));
    }

    /** 加载失败时顺序尝试下一个未失败接口；配置源（大街源）质量不稳，不参与自动切换。 */
    private boolean loadNextSource(boolean keep) {
        final String[] order = {
                Prefs.LIVE_MODE_SCRIPT, Prefs.LIVE_MODE_BUILTIN};
        final List<String> modes = new ArrayList<>();
        final List<Integer> indices = new ArrayList<>();
        int current = -1;
        for (String mode : order) {
            int count = LiveRepository.sourceCount(this, mode);
            for (int i = 0; i < count; i++) {
                if (mode.equals(currentMode) && i == currentSourceIndex) {
                    current = modes.size();
                }
                modes.add(mode);
                indices.add(i);
            }
        }
        int size = modes.size();
        for (int k = 1; k <= size; k++) {
            int next = (current + k + size) % size;
            String mode = modes.get(next);
            int index = indices.get(next);
            String key = mode + ":" + index;
            if (triedModes.contains(key)) continue;
            triedModes.add(key);
            Util.toast(this, "当前接口不可用，尝试"
                    + LiveRepository.sourceLabel(this,mode, index) + "…");
            loadSource(keep, mode, index);
            return true;
        }
        return false;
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
        handler.removeCallbacks(scriptRefreshRunnable);
        boolean channelChanged = g.channels.get(ci) != current;
        if (manual || channelChanged) nanoReopenCount = 0;
        groupIndex = gi;
        channelIndex = ci;
        current = g.channels.get(ci);
        sameSourceRetries = 0;
        hijackRetries = 0;
        readySince = 0;
        if (manual) {
            failedChannels.clear();
            failedUrls.clear();
            triedModes.clear();
            lastModeFallbackAt = 0;
            scriptRefreshes = 0;
            lastScriptRefreshAt = 0;
        }
        if (si < 0 || si >= current.urls.size()) si = 0;
        sourceIndex = si;
        errorBox.setVisibility(View.GONE);
        playCurrent();
        saveLast();
        updateOsd();
        updateEpgBar();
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
        // 网页直播：接口地址直接就是网页，用全屏 WebView 打开，不交给 ExoPlayer
        if (current.web) {
            playWeb(playingRaw);
            return;
        }
        releaseWeb();
        if (NanoHost.isNanoUrl(playingRaw)) {
            playNano();
            return;
        }
        Players.ParsedUrl p = Players.parse(playingRaw);
        if (p.url.isEmpty()) {
            onSourceFailed("地址为空");
            return;
        }
        if (hijackRetries > 0) applyAntiHijackHeaders(p);
        String[] modes = Players.modes(p.url);
        attemptMode = 0;
        startPlayer(p, modes[0]);
    }

    private void playNano() {
        final String channelId = NanoHost.channelIdOf(playingRaw);
        final String name = current == null ? "" : current.name;
        // 解析期间保留旧播放器和最后一帧，新地址就绪后直接替换媒体，避免重连黑屏。
        final int token = ++playToken;
        loadingBox.setVisibility(View.VISIBLE);
        errorBox.setVisibility(View.GONE);
        loadingText.setText("正在解析 " + name);
        new Thread(() -> {
            try {
                NanoHost.Resolved r = NanoHost.resolve(getApplicationContext(), channelId);
                runOnUiThread(() -> {
                    if (isFinishing() || token != playToken) {
                        NanoHost.mediaActivity(LiveActivity.this, r.sessionId, "closed");
                        return;
                    }
                    String previous = nanoSessionId;
                    nanoSessionId = r.sessionId;
                    // 重新解析后旧会话不再使用，必须显式关闭，否则每次刷新都留下一个
                    // 一直让插件后台刷新的会话，越播越慢。
                    if (previous != null && !previous.equals(r.sessionId)) {
                        NanoHost.mediaActivity(LiveActivity.this, previous, "closed");
                    }
                    loadingText.setText("正在播放 " + name);
                    Players.ParsedUrl p = new Players.ParsedUrl();
                    p.url = r.url;
                    startPlayer(p, MimeTypes.APPLICATION_M3U8);
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    if (token != playToken) return;
                    showError("解析失败 " + name + "\n" + msg);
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
        // 复用播放器时请求头不会生效（DataSource 工厂在 build 时已固定 UA/Referer），
        // 换台后若请求头不同必须重建播放器，否则新频道会被上游按旧头拒绝，重连几次后黑屏。
        if (player != null && !comparableHeaders(p.headers).equals(playerHeaders)) {
            releasePlayerOnly();
        }
        final int token = ++playToken;
        loadingBox.setVisibility(View.VISIBLE);
        loadingText.setText("正在播放 " + (current == null ? "" : current.name));
        bufferSince = 0;
        lastPosition = -1;
        stallTicks = 0;
        readySince = 0;

        try {
            if (player == null) {
                player = Players.buildLive(this, p.headers);
                playerHeaders = comparableHeaders(p.headers);
            }
        } catch (Exception e) {
            showError("播放器启动失败：" + e.getMessage());
            return;
        }
        playerView.setPlayer(player);
        if (playerListener != null) player.removeListener(playerListener);
        playerListener = new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (token != playToken) return;
                if (state == Player.STATE_READY) {
                    loadingBox.setVisibility(View.GONE);
                    errorBox.setVisibility(View.GONE);
                    bufferSince = 0;
                    if (readySince == 0) {
                        readySince = System.currentTimeMillis();
                        scheduleScriptRefresh();
                        maybeReloadAdSource(token);
                    }
                } else if (state == Player.STATE_ENDED) {
                    handler.post(() -> {
                        if (token != playToken) return;
                        // 直播频道正常不会“播放结束”，多半是被换成了广告/点播片源；
                        // 自动重连一次同一直播源，等同于手动换台再换回来。
                        if (!trySelfHeal("片源结束")) onSourceFailed("播放结束");
                    });
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (token != playToken) return;
                Log.w(TAG, "player error: " + error.getErrorCodeName());
                handler.post(() -> {
                    if (token != playToken) return;
                    // 首次连接就失败，常见于源被劫持跳到广告页/返回错误内容；
                    // 先同源自动重连（并更换 UA/Referer），再判定为源失效。
                    if (readySince == 0 && trySelfHeal("连接异常")) return;
                    onSourceFailed(error.getErrorCodeName());
                });
            }
        };
        player.addListener(playerListener);
        try {
            player.setMediaItem(Players.item(p, mime));
            player.setPlayWhenReady(true);
            player.prepare();
        } catch (Exception e) {
            showError("播放失败：" + e.getMessage());
        }
    }

    /** 比较请求头时忽略 Connection（劫持自愈会临时加，没必要为它重建播放器）。 */
    private static Map<String, String> comparableHeaders(Map<String, String> headers) {
        Map<String, String> out = new LinkedHashMap<>();
        if (headers == null) return out;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) continue;
            if ("Connection".equalsIgnoreCase(e.getKey())) continue;
            out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    private int sameSourceRetryLimit() {
        return Prefs.LIVE_MODE_SCRIPT.equals(currentMode) ? 2 : 1;
    }

    private int sameSourceRetryCount() {
        return sameSourceRetries + hijackRetries;
    }

    private boolean canRetrySameSource() {
        return sameSourceRetryCount() < sameSourceRetryLimit();
    }

    private void onSourceFailed(String reason) {
        long now = System.currentTimeMillis();
        if (now - lastFailTime < 700) return;
        lastFailTime = now;
        if (current == null) return;

        Log.w(TAG, "source failed: " + reason + " " + playingRaw);

        // 同一地址的重连次数只由“换源/重新起播”重置，避免每次恢复十几秒后
        // 又清零计数，导致反复重连同一失效地址、永远不换源。

        // 只有成功出图后的中断才原地重连；首次连接就失败的地址直接换下一条，
        // 避免缓存刷新后反复重试失效线路，长时间停在“正在重连”。
        if (readySince > 0 && !NanoHost.isNanoUrl(playingRaw) && canRetrySameSource()) {
            sameSourceRetries++;
            int attempt = sameSourceRetryCount();
            Util.toast(this, "直播中断，正在重连（" + attempt + "/" + sameSourceRetryLimit() + "）…");
            final String key = current.key();
            final int retrySource = sourceIndex;
            final int retryToken = playToken;
            handler.postDelayed(() -> {
                // 后台刷新可能已经替换了 Channel 对象，按分组+名称判断是否是同一节目
                if (playToken != retryToken) return;
                if (current == null || !current.key().equals(key)) return;
                if (sourceIndex != retrySource) return;
                playCurrent();
            }, Prefs.LIVE_MODE_SCRIPT.equals(currentMode) ? 500 : 1000);
            return;
        }

        if (NanoHost.isNanoUrl(playingRaw)) {
            String sid = nanoSessionId;
            if (nanoReopenCount < sameSourceRetryLimit()) {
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

        // 脚本直播的播放地址通常带时效（约 5-7 分钟），过期后重连同一地址必然失败。
        // 先在后台重新执行脚本换新地址；失败则继续找同节目源。
        if (Prefs.LIVE_MODE_SCRIPT.equals(currentMode) && scriptRefreshes < 3
                && now - lastScriptRefreshAt > 15000) {
            scriptRefreshes++;
            Util.toast(this, "直播地址失效，正在后台刷新源…");
            refreshCurrentChannel(true);
            return;
        }

        failedUrls.add(playingRaw);
        int next = nextSource();
        if (next >= 0) {
            sourceIndex = next;
            sameSourceRetries = 0;
            hijackRetries = 0;
            nanoReopenCount = 0;
            readySince = 0;
            updateOsd();
            playCurrent();
            return;
        }
        onChannelFailed(reason);
    }

    /**
     * 直播源被劫持/返回广告页时，自动重连同一直播源（等价于手动换台再换回来）。
     * 每次重连换一组 UA/Referer，提高第二次请求拿到正片的概率。
     */
    private boolean trySelfHeal(String reason) {
        if (current == null) return false;
        if (NanoHost.isNanoUrl(playingRaw)) return false;
        if (!canRetrySameSource()) return false;
        hijackRetries++;
        int attempt = sameSourceRetryCount();
        int limit = sameSourceRetryLimit();
        final String key = current.key();
        final int retrySource = sourceIndex;
        final int retrySeq = loadSeq;
        final int retryToken = playToken;
        Log.w(TAG, "self-heal " + attempt + "/" + limit + ": " + reason);
        Util.toast(this, "直播源异常（" + reason + "），正在自动重连（"
                + attempt + "/" + limit + "）…");
        long delay = Prefs.LIVE_MODE_SCRIPT.equals(currentMode)
                ? 250L + attempt * 250L : 1000L;
        handler.postDelayed(() -> {
            if (loadSeq != retrySeq || playToken != retryToken) return;
            if (current == null || !current.key().equals(key)) return;
            if (sourceIndex != retrySource) return;
            bufferSince = 0;
            readySince = 0;
            playCurrent();
        }, delay);
        return true;
    }

    /**
     * 直播频道却拿到“非直播”的短点播片源（典型是被塞了前置广告/跳转广告），
     * 自动重新拉取一次；多数情况下第二次请求即为正片。
     */
    private void maybeReloadAdSource(int token) {
        if (player == null || current == null) return;
        if (!canRetrySameSource()) return;
        boolean live;
        long duration;
        try {
            live = player.isCurrentMediaItemLive();
            duration = player.getDuration();
        } catch (Exception e) {
            return;
        }
        if (live || duration <= 0 || duration > 120_000) return;
        final String key = current.key();
        handler.postDelayed(() -> {
            if (token != playToken) return;
            if (current == null || !current.key().equals(key)) return;
            trySelfHeal("疑似广告片源");
        }, 1200);
    }

    /** 重连时更换请求标识，绕过按 UA/来源页投放广告的劫持。 */
    private void applyAntiHijackHeaders(Players.ParsedUrl p) {
        if (p == null) return;
        p.headers.put("User-Agent", hijackRetries == 1
                ? "VLC/3.0.20 LibVLC/3.0.20" : "okhttp/4.12.0");
        String referer = p.headers.get("Referer");
        if (referer == null || referer.isEmpty()) {
            try {
                java.net.URI u = new java.net.URI(p.url);
                if (u.getScheme() != null && u.getHost() != null) {
                    p.headers.put("Referer", u.getScheme() + "://" + u.getHost() + "/");
                }
            } catch (Exception ignored) {
            }
        }
        p.headers.put("Connection", "close");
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

    private int firstUntriedUrl(Channel c) {
        for (int i = 0; i < c.urls.size(); i++) {
            if (!failedUrls.contains(c.urls.get(i))) return i;
        }
        return -1;
    }

    private void onChannelFailed(String reason) {
        if (current != null) failedChannels.add(current.key());

        // 1) 优先在其他分组里找同名节目，保持“看同一个台”而不是乱跳台
        if (trySameProgram()) return;
        // 2) 当前直播源整体失效时，切到另一种直播源继续找同名节目
        if (tryModeFallback()) return;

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

    /** 在其他分组里找同名节目（CCTV 编号归一），实现自动换源不换台。 */
    private boolean trySameProgram() {
        if (current == null) return false;
        String want = Epg.canon(current.name);
        if (want.isEmpty()) return false;
        for (int gi = 0; gi < groups.size(); gi++) {
            LiveGroup g = groups.get(gi);
            for (int ci = 0; ci < g.channels.size(); ci++) {
                Channel c = g.channels.get(ci);
                if (c == current || failedChannels.contains(c.key())) continue;
                if (!want.equals(Epg.canon(c.name))) continue;
                int si = firstUntriedUrl(c);
                if (si < 0) continue;
                Util.toast(this, "同节目换源：" + c.name + " · " + g.name);
                playAt(gi, ci, si, false);
                return true;
            }
        }
        return false;
    }

    /** 当前接口不可用时，逐个尝试其他独立接口并继续找同名节目；自动换源不碰配置源。 */
    private boolean tryModeFallback() {
        if (current == null) return false;
        long now = System.currentTimeMillis();
        if (now - lastModeFallbackAt < 120_000) return false;
        String[] order = {Prefs.LIVE_MODE_BUILTIN, Prefs.LIVE_MODE_SCRIPT};
        for (String mode : order) {
            int count = LiveRepository.sourceCount(this, mode);
            for (int i = 0; i < count; i++) {
                if (mode.equals(currentMode) && i == currentSourceIndex) continue;
                String key = mode + ":" + i;
                if (triedModes.contains(key)) continue;
                triedModes.add(key);
                lastModeFallbackAt = now;
                pendingChannelName = current.name;
                pendingChannelGroup = current.group;
                failedChannels.clear();
                failedUrls.clear();
                sameSourceRetries = 0;
                scriptRefreshes = 0;
                handler.removeCallbacks(scriptRefreshRunnable);
                Util.toast(this, "当前源无同节目，自动切换"
                        + LiveRepository.sourceLabel(this,mode, i) + "…");
                loadSource(false, mode, i);
                return true;
            }
        }
        return false;
    }

    /**
     * 脚本/配置直播的播放地址常带时效（几分钟后过期）。后台刷新拿到新地址后，
     * 若与当前正在播放的地址不同，则无缝重载到新地址，避免播到过期地址后卡顿卡死。
     * 地址未变化时不打断播放。
     */
    private void reloadCurrentIfUrlChanged() {
        if (current == null || player == null) return;
        if (sourceIndex < 0 || sourceIndex >= current.urls.size()) return;
        String fresh = current.urls.get(sourceIndex);
        if (fresh == null || fresh.isEmpty()) return;
        if (fresh.equals(playingRaw)) return;
        // 正在缓冲时不要在这里重载：卡顿看门狗会用新地址整体重起播，
        // 两边同时动会让画面反复中断。
        if (player.getPlaybackState() == Player.STATE_BUFFERING) return;
        readySince = 0;
        sameSourceRetries = 0;
        hijackRetries = 0;
        playCurrent();
    }

    /** 后台刷新当前直播源列表；restart=true 时用新地址重新起播当前节目。 */
    private void refreshCurrentChannel(final boolean restart) {
        if (current == null) return;
        if (scriptRefreshing) {
            // 上一次刷新还在跑：短暂等待即可；若久无回调（脚本卡死）就放弃旧请求重发，
            // 否则断流后会一直停在“正在重连”的黑屏上。
            if (System.currentTimeMillis() - scriptRefreshStartedAt < SCRIPT_REFRESH_STUCK_MS) {
                if (restart) refreshRestart = true;
                return;
            }
            scriptRefreshing = false;
        }
        scriptRefreshing = true;
        scriptRefreshStartedAt = System.currentTimeMillis();
        refreshRestart = restart;
        lastScriptRefreshAt = System.currentTimeMillis();
        final int refreshSeq = ++scriptRefreshSeq;
        final String key = current.key();
        final int wantSource = sourceIndex;
        final String requestMode = currentMode;
        final int requestSourceIndex = currentSourceIndex;
        final int requestLoadSeq = loadSeq;
        LiveRepository.load(this, requestMode, requestSourceIndex, (result, error) -> runOnUiThread(() -> {
            // 判定卡死后重发过更新的一次刷新，旧结果直接丢弃，避免两个刷新互相打断播放
            if (refreshSeq != scriptRefreshSeq) return;
            scriptRefreshing = false;
            // 切换接口或重新加载后，旧刷新结果不能再覆盖当前列表或写入当前缓存。
            if (requestLoadSeq != loadSeq || !requestMode.equals(currentMode)
                    || requestSourceIndex != currentSourceIndex) return;
            boolean doRestart = restart || refreshRestart;
            refreshRestart = false;
            if (result == null || result.isEmpty() || current == null
                    || !key.equals(current.key())) {
                failoverAfterRefresh();
                return;
            }
            int[] found = findChannelByKey(result, key);
            if (found == null) {
                failoverAfterRefresh();
                return;
            }
            applyRefreshedGroups(result, found, wantSource);
            if (doRestart) {
                failedUrls.clear();
                sameSourceRetries = 0;
                hijackRetries = 0;
                nanoReopenCount = 0;
                scriptRefreshes = 0;
                readySince = 0;
                playCurrent();
            } else {
                // 静默刷新：拿到新地址就无缝重载，没变化则继续播，避免卡顿
                reloadCurrentIfUrlChanged();
                scheduleScriptRefresh();
            }
        }));
    }

    private void applyRefreshedGroups(List<LiveGroup> result, int[] found, int wantSource) {
        groups.clear();
        groups.addAll(result);
        groupIndex = found[0];
        channelIndex = found[1];
        current = groups.get(groupIndex).channels.get(channelIndex);
        sourceIndex = Math.min(Math.max(0, wantSource),
                Math.max(0, current.urls.size() - 1));
        updateOsd();
        updateEpgBar();
        saveLast();
        if (overlayVisible) {
            channelAdapter.notifyDataSetChanged();
            scrollOverlayToCurrent();
        }
    }

    private void failoverAfterRefresh() {
        if (current == null) return;
        if (trySameProgram()) return;
        if (tryModeFallback()) return;
        onChannelFailed("刷新直播源失败");
    }

    private void scheduleScriptRefresh() {
        handler.removeCallbacks(scriptRefreshRunnable);
        if (!Prefs.LIVE_MODE_SCRIPT.equals(currentMode)) return;
        if (player == null) return;
        handler.postDelayed(scriptRefreshRunnable, SCRIPT_REFRESH_MS);
    }

    /** 脚本直播地址通常几分钟过期，出图约 2.5 分钟后静默换一批新地址，地址变化时无缝重载。 */
    private final Runnable scriptRefreshRunnable = () -> {
        if (current == null || player == null) return;
        if (!Prefs.LIVE_MODE_SCRIPT.equals(currentMode)) return;
        // 先排下一次再判断条件：以前播放器恰好处于缓冲（isPlaying()==false）时直接 return，
        // 刷新链就此永久中断，地址过期后只剩卡顿黑屏。
        scheduleScriptRefresh();
        if (System.currentTimeMillis() - lastScriptRefreshAt < 60_000) return;
        refreshCurrentChannel(false);
    };

    private int[] findChannelByKey(List<LiveGroup> list, String key) {
        if (key == null) return null;
        for (int gi = 0; gi < list.size(); gi++) {
            LiveGroup g = list.get(gi);
            for (int ci = 0; ci < g.channels.size(); ci++) {
                if (g.channels.get(ci).key().equals(key)) return new int[]{gi, ci};
            }
        }
        return null;
    }

    private int[] findChannelByProgram(String name) {
        String want = Epg.canon(name);
        if (want.isEmpty()) return null;
        for (int gi = 0; gi < groups.size(); gi++) {
            LiveGroup g = groups.get(gi);
            for (int ci = 0; ci < g.channels.size(); ci++) {
                if (want.equals(Epg.canon(g.channels.get(ci).name))) return new int[]{gi, ci};
            }
        }
        return null;
    }

    // ---- 节目单 ----

    private void startEpg() {
        if (groups.isEmpty()) return;
        List<String> names = new ArrayList<>();
        for (LiveGroup g : groups) {
            for (Channel c : g.channels) {
                if (!c.web) names.add(c.name);
            }
        }
        if (names.isEmpty()) return;
        Epg.preload(this, names, () -> runOnUiThread(() -> {
            lastEpgChannel = "";
            updateEpgBar();
        }));
    }

    private void updateEpgBar() {
        // 节目单不常驻：只在控制条（遥控按键/手机触屏）出现时一起显示
        boolean osdShown = topOsd != null && topOsd.getVisibility() == View.VISIBLE;
        if (epgBar == null || tvEpgNow == null || current == null || current.web
                || groups.isEmpty() || !osdShown) {
            if (epgBar != null) epgBar.setVisibility(View.GONE);
            return;
        }
        if (errorBox != null && errorBox.getVisibility() == View.VISIBLE) {
            epgBar.setVisibility(View.GONE);
            return;
        }
        String name = current.name;
        if (!name.equals(lastEpgChannel)) {
            lastEpgChannel = name;
            epgNowText = "";
            epgNextText = "";
        }
        Epg.Program now = Epg.now(name);
        Epg.Program next = Epg.next(name);
        String n = now == null ? "" : "正在播出  " + now.title + "  "
                + Epg.hm(now.start) + "-" + Epg.hm(now.stop);
        String x = next == null ? "" : "接下来  " + Epg.hm(next.start) + "  " + next.title;
        if (n.isEmpty() && !Epg.ready() && !Epg.attempted()) n = "节目单加载中…";
        if (!n.equals(epgNowText)) {
            epgNowText = n;
            tvEpgNow.setText(n);
        }
        if (!x.equals(epgNextText)) {
            epgNextText = x;
            tvEpgNext.setText(x);
        }
        epgBar.setVisibility(n.isEmpty() && x.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showEpgDialog() {
        if (current == null) return;
        if (current.web) {
            Util.toast(this, "网页直播暂无节目单");
            return;
        }
        List<Epg.Program> list = Epg.day(current.name);
        if (list.isEmpty()) {
            Util.toast(this, "暂无节目单，正在后台更新…");
            startEpg();
            return;
        }
        long now = System.currentTimeMillis();
        String[] items = new String[list.size()];
        int currentPos = -1;
        for (int i = 0; i < list.size(); i++) {
            Epg.Program p = list.get(i);
            boolean live = p.start <= now && now < p.stop;
            items[i] = (live ? "▶ " : "   ") + Epg.hm(p.start) + "-" + Epg.hm(p.stop)
                    + "  " + p.title;
            if (live) currentPos = i;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(current.name + " · 节目单")
                .setItems(items, null)
                .setNegativeButton("关闭", null)
                .create();
        dialog.show();
        if (currentPos >= 0 && dialog.getListView() != null) {
            try {
                dialog.getListView().setSelection(currentPos);
            } catch (Exception ignored) {
            }
        }
    }

    private void switchChannel(int delta) {
        if (groups.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - lastSwitchTime < 220) return;
        lastSwitchTime = now;
        LiveGroup g = groups.get(groupIndex);
        if (g.channels.isEmpty()) return;
        // 网页直播只有一个频道，换台不重新加载网页
        if (g.channels.size() == 1 && g.channels.get(0).web) {
            showOsd();
            return;
        }
        int ci = (channelIndex + delta) % g.channels.size();
        if (ci < 0) ci += g.channels.size();
        scriptRefreshes = 0;
        playAt(groupIndex, ci, 0, true);
        Util.toast(this, g.channels.get(ci).name);    }

    private void switchSource(int delta) {
        if (current == null) return;
        if (current.urls.size() <= 1) {
            Util.toast(this, "当前频道只有一个源");
            return;
        }
        failedUrls.clear();
        sameSourceRetries = 0;
        hijackRetries = 0;
        nanoReopenCount = 0;
        scriptRefreshes = 0;
        readySince = 0;
        triedModes.clear();
        lastModeFallbackAt = 0;
        handler.removeCallbacks(scriptRefreshRunnable);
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
            if (bufferSince == 0) {
                bufferSince = now;
            } else {
                long stuck = now - bufferSince;
                // 脚本直播地址快过期时通常先表现为长时间缓冲；提前刷新地址并重载，
                // 不必等满 20 秒超时再走失败恢复，可明显缩短卡顿时长。
                if (Prefs.LIVE_MODE_SCRIPT.equals(currentMode)
                        && stuck > 8000 && !scriptRefreshing) {
                    bufferSince = 0;
                    refreshCurrentChannel(true);
                    return;
                }
                if (stuck > 20000) {
                    bufferSince = 0;
                    // 首次连接就长时间缓冲，可能是被劫持到了无效页面；先同源重连一次
                    if (readySince == 0 && trySelfHeal("缓冲超时")) return;
                    onSourceFailed("缓冲超时");
                }
            }
        } else {
            bufferSince = 0;
            if (state == Player.STATE_READY && player.isPlaying()) {
                long pos = player.getCurrentPosition();
                if (pos == lastPosition) {
                    stallTicks++;
                    if (stallTicks >= 20) {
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

    private void retryAll() {
        failedChannels.clear();
        failedUrls.clear();
        sameSourceRetries = 0;
        hijackRetries = 0;
        scriptRefreshes = 0;
        readySince = 0;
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
        final String[] order = {
                Prefs.LIVE_MODE_SCRIPT, Prefs.LIVE_MODE_BUILTIN, Prefs.LIVE_MODE_CONFIG};
        final List<String> modes = new ArrayList<>();
        final List<Integer> indices = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        int checked = 0;
        for (String mode : order) {
            int count = LiveRepository.sourceCount(this, mode);
            for (int i = 0; i < count; i++) {
                if (mode.equals(currentMode) && i == currentSourceIndex) {
                    checked = labels.size();
                }
                modes.add(mode);
                indices.add(i);
                labels.add(LiveRepository.sourceLabel(this,mode, i));
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("选择直播源")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    d.dismiss();
                    String mode = modes.get(which);
                    int index = indices.get(which);
                    if (mode.equals(currentMode) && index == currentSourceIndex) return;
                    failedChannels.clear();
                    failedUrls.clear();
                    triedModes.clear();
                    loadSource(false, mode, index);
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
            if (playerListener != null) player.removeListener(playerListener);
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        playerListener = null;
        playerHeaders = null;
        playerView.setPlayer(null);
    }

    private void releasePlayer() {
        releasePlayerOnly();
        loadingBox.setVisibility(View.GONE);
    }

    // ---------------- 网页直播 ----------------

    /** 打开网页直播：铺满屏幕、自动隐藏系统栏，页面内的全屏播放同样支持。 */
    private void playWeb(String url) {
        if (url == null || url.trim().isEmpty()) {
            onChannelFailed("网页地址为空");
            return;
        }
        releasePlayerOnly();
        closeNanoSession();
        errorBox.setVisibility(View.GONE);
        loadingBox.setVisibility(View.VISIBLE);
        loadingText.setText("正在打开 " + (current == null ? "网页" : current.name) + "…");
        try {
            ensureWebView();
            webMode = true;
            webView.setVisibility(View.VISIBLE);
            webView.resumeTimers();
            webView.loadUrl(url.trim());
        } catch (Exception e) {
            webMode = false;
            showError("当前设备不支持网页播放\n" + e.getMessage());
            return;
        }
        enterImmersive();
        // 页面加载回调可能因脚本错误不触发，避免一直停在“正在打开”
        handler.postDelayed(() -> {
            if (webMode) loadingBox.setVisibility(View.GONE);
        }, 15000);
    }

    private void ensureWebView() {
        if (webView != null) return;
        webView = new WebView(this);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // 允许网页自动播放，进入接口后不需要再点一次播放
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        webView.setBackgroundColor(android.graphics.Color.BLACK);
        webView.setKeepScreenOn(true);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                loadingBox.setVisibility(View.GONE);
                if (!webMode) return;
                enterImmersive();
                startWebAuto(view);
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                loadingBox.setVisibility(View.GONE);
                Util.toast(LiveActivity.this, "网页打开失败：" + description);
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                // 网页播放器请求全屏：铺满整个屏幕，按返回键退出
                if (webFullscreenBox != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                FrameLayout box = new FrameLayout(LiveActivity.this);
                box.setBackgroundColor(android.graphics.Color.BLACK);
                box.addView(view, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
                ((ViewGroup) root).addView(box, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
                webFullscreenBox = box;
                webFullscreenCallback = callback;
                hideOsd();
                hideOverlay();
                enterImmersive();
            }

            @Override
            public void onHideCustomView() {
                hideWebFullscreen();
            }
        });
        // 单击呼出/隐藏控制条；不拦截事件，网页里的按钮仍可正常点击
        GestureDetector webTap = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                        if (overlayVisible) hideOverlay();
                        else if (topOsd.getVisibility() == View.VISIBLE) hideOsd();
                        else showOsd();
                        return true;
                    }

                    @Override
                    public void onLongPress(@NonNull MotionEvent e) {
                        showOverlay();
                    }
                });
        webView.setOnTouchListener((v, event) -> {
            webTap.onTouchEvent(event);
            return false;
        });
        ((ViewGroup) root).addView(webView, 1, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    /**
     * 页面加载完成后开始轮询：找到 video 就自动播放并全屏。
     * CCTV 这类页面的播放器由脚本异步创建，单次注入常常扑空，因此持续重试到出现为止。
     */
    private void startWebAuto(WebView view) {
        stopWebAuto();
        webAutoTry = 0;
        webVideoFound = false;
        webCssFullscreen = false;
        webAutoTask = new Runnable() {
            @Override
            public void run() {
                if (!webMode || webView != view) return;
                webAutoTry++;
                autoplayWebVideo(view);
                if (!webVideoFound && webAutoTry < 20) handler.postDelayed(this, 1000);
            }
        };
        handler.postDelayed(webAutoTask, 500);
    }

    private void stopWebAuto() {
        if (webAutoTask != null) handler.removeCallbacks(webAutoTask);
        webAutoTask = null;
    }

    /** 让网页里的 video 自动开始播放（含 CCTV 这类页面内嵌播放器）。 */
    private void autoplayWebVideo(WebView view) {
        try {
            view.evaluateJavascript(
                    "(function(){try{var vs=document.getElementsByTagName('video');"
                            + "if(!vs||!vs.length)return '0';"
                            + "for(var i=0;i<vs.length;i++){var v=vs[i];"
                            + "v.setAttribute('playsinline','');v.setAttribute('webkit-playsinline','');"
                            + "v.muted=false;var p=v.play();if(p&&p.catch)p.catch(function(){});}"
                            + "return '1';"
                            + "}catch(e){return '0';}})();",
                    r -> {
                        if (!webMode || webView != view) return;
                        if (!"\"1\"".equals(r)) return;
                        webVideoFound = true;
                        stopWebAuto();
                        fitWebFullscreen(view);
                    });
        } catch (Exception ignored) {
        }
    }

    /** 起播后自动全屏：先试网页自己的全屏 API，不可用就把播放器容器铺满屏幕。 */
    private void fitWebFullscreen(WebView view) {
        try {
            view.evaluateJavascript(
                    "(function(){try{var v=document.getElementsByTagName('video')[0];"
                            + "if(!v)return '0';"
                            + "try{var f=v.requestFullscreen||v.webkitRequestFullscreen;"
                            + "if(f){var p=f.call(v);if(p&&p.catch)p.catch(function(){});}}catch(e){}"
                            + "setTimeout(function(){try{"
                            + "if(document.fullscreenElement||document.webkitFullscreenElement)return;"
                            + "var b=v;while(b&&b!==document.body){"
                            + "var r=b.getBoundingClientRect();"
                            + "if(r.width>=window.innerWidth*0.9&&r.height>20)break;"
                            + "b=b.parentNode;}"
                            + "if(!b||b===document.body)return;"
                            + "window.__mgWebBox=b;window.__mgWebStyle=b.getAttribute('style');"
                            + "window.__mgVidStyle=v.getAttribute('style');"
                            + "window.__mgBodyOverflow=document.body.style.overflow;"
                            + "b.style.position='fixed';b.style.left='0';b.style.top='0';"
                            + "b.style.width='100%';b.style.height='100%';"
                            + "b.style.zIndex='2147483000';b.style.background='#000';"
                            + "v.style.width='100%';v.style.height='100%';v.style.objectFit='contain';"
                            + "document.body.style.overflow='hidden';"
                            + "}catch(e){}},900);"
                            + "return '1';}catch(e){return '0';}})();",
                    r -> {
                        if (!webMode || webView != view) return;
                        if (!"\"1\"".equals(r)) return;
                        webCssFullscreen = true;
                        hideOsd();
                        hideOverlay();
                    });
        } catch (Exception ignored) {
        }
    }

    /** 还原被铺满的播放器容器：返回键先退出网页内的「自动全屏」。 */
    private void restoreWebLayout(WebView view) {
        try {
            view.evaluateJavascript(
                    "(function(){try{var b=window.__mgWebBox;"
                            + "if(b){b.setAttribute('style',window.__mgWebStyle||'');}"
                            + "var v=document.getElementsByTagName('video')[0];"
                            + "if(v)v.setAttribute('style',window.__mgVidStyle||'');"
                            + "try{document.body.style.overflow=window.__mgBodyOverflow||'';}catch(e){}"
                            + "window.__mgWebBox=null;return '1';}catch(e){return '0';}})();", null);
        } catch (Exception ignored) {
        }
    }

    private void hideWebFullscreen() {
        if (webFullscreenBox == null) return;
        ((ViewGroup) root).removeView(webFullscreenBox);
        webFullscreenBox = null;
        if (webFullscreenCallback != null) {
            WebChromeClient.CustomViewCallback cb = webFullscreenCallback;
            webFullscreenCallback = null;
            cb.onCustomViewHidden();
        }
        if (webMode) enterImmersive();
    }

    /** 离开网页直播：停止加载并隐藏，保留实例以便返回时复用。 */
    private void releaseWeb() {
        if (!webMode && webView == null) return;
        webMode = false;
        webCssFullscreen = false;
        stopWebAuto();
        hideWebFullscreen();
        if (webView != null) {
            try {
                webView.stopLoading();
                webView.loadUrl("about:blank");
                webView.setVisibility(View.GONE);
            } catch (Exception ignored) {
            }
        }
        exitImmersive();
    }

    private void destroyWeb() {
        releaseWeb();
        if (webView != null) {
            try {
                ((ViewGroup) root).removeView(webView);
                webView.destroy();
            } catch (Exception ignored) {
            }
            webView = null;
        }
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

    private void exitImmersive() {
        try {
            root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        } catch (Exception ignored) {
        }
    }

    private void updateOsd() {
        if (current == null) return;
        tvChannel.setText(current.name);
        String extra = current.urls.size() > 1
                ? " · 线路 " + (sourceIndex + 1) + "/" + current.urls.size()
                : "";
        tvMeta.setText(current.group + extra + " · " + LiveRepository.sourceLabel(this,currentMode, currentSourceIndex));
        tvClock.setText(Util.time());
        if (ivOsdLogo != null) {
            TvLogo.load(ivOsdLogo, current.name, current.logo);
        }
        if (overlayVisible) updateGroupTitle();
    }

    private void updateGroupTitle() {
        if (groups.isEmpty() || groupIndex < 0 || groupIndex >= groups.size()) {
            tvGroupTitle.setText("");
            if (tvWallTotal != null) tvWallTotal.setText("0 分组 · 0 频道");
            return;
        }
        LiveGroup g = groups.get(groupIndex);
        tvGroupTitle.setText(g.name + "   " + g.channels.size() + " 个频道");
        if (tvWallTotal != null) {
            int total = 0;
            for (LiveGroup x : groups) total += x.channels.size();
            tvWallTotal.setText(groups.size() + " 分组 · " + total + " 频道");
        }
    }

    private void saveLast() {
        if (current == null) return;
        Prefs.setLastLive(this, current.group, current.name, sourceIndex);
    }

    private void showOsd() {
        topOsd.setVisibility(View.VISIBLE);
        bottomOsd.setVisibility(View.VISIBLE);
        updateEpgBar();
        handler.removeCallbacks(hideOsd);
        handler.postDelayed(hideOsd, 6000);
    }

    private final Runnable hideOsd = () -> {
        if (!overlayVisible && !osdNavigation) {
            topOsd.setVisibility(View.GONE);
            bottomOsd.setVisibility(View.GONE);
            if (epgBar != null) epgBar.setVisibility(View.GONE);
        }
    };

    private void hideOsd() {
        if (!overlayVisible && !osdNavigation) {
            topOsd.setVisibility(View.GONE);
            bottomOsd.setVisibility(View.GONE);
            if (epgBar != null) epgBar.setVisibility(View.GONE);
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

    /** 有图像无声音时手动选音轨：部分设备解不了 AC3/EAC3，切到 AAC 音轨即可出声。 */
    private void showAudioDialog() {
        if (player == null) {
            Util.toast(this, "播放器还没准备好");
            return;
        }
        Tracks tracks = player.getCurrentTracks();
        final List<TrackGroup> groups = new ArrayList<>();
        final List<Integer> indexes = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        int select = 0;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < g.length; i++) {
                Format f = g.getTrackFormat(i);
                String label = audioLabel(f, names.size());
                if (g.isTrackSelected(i)) {
                    label = "● " + label;
                    select = names.size();
                } else {
                    label = "　 " + label;
                }
                if (!g.isTrackSupported(i)) label += "（设备可能不支持）";
                names.add(label);
                groups.add(g.getMediaTrackGroup());
                indexes.add(i);
            }
        }
        if (names.isEmpty()) {
            Util.toast(this, "当前节目没有可选音轨");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择音轨")
                .setSingleChoiceItems(names.toArray(new String[0]), select, (d, which) -> {
                    try {
                        player.setTrackSelectionParameters(player.getTrackSelectionParameters()
                                .buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                .setOverrideForType(new TrackSelectionOverride(
                                        groups.get(which), indexes.get(which)))
                                .build());
                        Util.toast(this, "已切换音轨：" + names.get(which)
                                .replace("●", "").replace("　", "").trim());
                    } catch (Exception e) {
                        Util.toast(this, "切换音轨失败：" + e.getMessage());
                    }
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String audioLabel(Format f, int seq) {
        String label = f.label == null ? "" : f.label.trim();
        String lang = f.language == null ? "" : f.language.trim();
        String langName = languageName(lang);
        if (label.isEmpty()) {
            label = langName;
        } else if (!langName.isEmpty() && !label.contains(langName)) {
            label += " · " + langName;
        }
        if (label.isEmpty()) label = "音轨 " + (seq + 1);
        if (f.channelCount > 0) label += " · " + f.channelCount + "声道";
        if (f.sampleMimeType != null && f.sampleMimeType.contains("ac3")) label += " AC3";
        return label;
    }

    private String languageName(String lang) {
        if (lang == null) return "";
        String l = lang.toLowerCase(Locale.US);
        if (l.startsWith("zh") || l.equals("chi") || l.equals("zho")) return "中文";
        if (l.startsWith("en") || l.equals("eng")) return "英语";
        if (l.startsWith("ja") || l.equals("jpn")) return "日语";
        if (l.startsWith("ko") || l.equals("kor")) return "韩语";
        if (l.startsWith("yue") || l.equals("cant")) return "粤语";
        return lang;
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
                Util.toast(this, "重新加载" + LiveRepository.sourceLabel(this,currentMode, currentSourceIndex));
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
        // 遥控器任何操作都重新呼出控制条与节目单，平时不常驻
        showOsd();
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
        if (webFullscreenBox != null) {
            hideWebFullscreen();
        } else if (webMode && webCssFullscreen) {
            webCssFullscreen = false;
            if (webView != null) restoreWebLayout(webView);
        } else if (overlayVisible) {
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
        if (webMode && webView != null) {
            webView.onResume();
        } else if (current != null && player == null && loaded) {
            readySince = 0;
            playCurrent();
        }
        if (hud != null) {
            hud.start();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (hud != null) hud.stop();
        if (webMode && webView != null) webView.onPause();
        releasePlayerOnly();
        closeNanoSession();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (hud != null) hud.stop();
        handler.removeCallbacksAndMessages(null);
        releasePlayerOnly();
        closeNanoSession();
        destroyWeb();
        NanoHost.get(this).detach();
        if (isFinishing()) NanoHost.stop(this);
    }

    private class GroupAdapter extends RecyclerView.Adapter<GroupAdapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            final TextView text;
            final TextView count;

            VH(View itemView) {
                super(itemView);
                text = itemView.findViewById(R.id.tvGroup);
                count = itemView.findViewById(R.id.tvGroupCount);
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
            holder.text.setText(g.name);
            holder.count.setText(String.valueOf(g.channels.size()));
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
            final TextView sub;
            final ImageView logo;
            final View dot;

            VH(View itemView) {
                super(itemView);
                name = itemView.findViewById(R.id.tvName);
                count = itemView.findViewById(R.id.tvCount);
                sub = itemView.findViewById(R.id.tvSub);
                logo = itemView.findViewById(R.id.ivLogo);
                dot = itemView.findViewById(R.id.dotPlaying);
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
            boolean isCur = position == channelIndex;
            holder.itemView.setSelected(isCur);
            holder.name.setTextColor(ContextCompat.getColorStateList(LiveActivity.this, R.color.text_item));
            int n = c.urls.size();
            if (n > 1) {
                holder.count.setText(n + " 源");
                holder.count.setVisibility(View.VISIBLE);
            } else {
                holder.count.setVisibility(View.GONE);
            }
            holder.sub.setText(isCur ? "正在播放" : c.group);
            holder.dot.setVisibility(isCur ? View.VISIBLE : View.GONE);
            TvLogo.load(holder.logo, c.name, c.logo);
        }

        @Override
        public int getItemCount() {
            if (groupIndex < 0 || groupIndex >= groups.size()) return 0;
            return groups.get(groupIndex).channels.size();
        }
    }
}
