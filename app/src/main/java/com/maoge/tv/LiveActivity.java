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
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class LiveActivity extends BaseActivity {

    private static final String TAG = "LiveActivity";

    private FrameLayout playerContainer;
    private PlayerEngine player;
    /** 网页直播：统一使用 X5 优先、系统 WebView 回退的播放组件。 */
    private WebPlayerView webView;
    private boolean webMode = false;
    private View root;
    private View loadingBox;
    private TextView loadingText;
    private ProgressBar loadingProgress;
    private View webCover;
    private TextView webCoverText;
    /** 网页直播起播超时时间：超过仍未出画面就换下一条线路。 */
    private static final long WEB_START_TIMEOUT_MS = 6000L;
    private long webSince = 0;
    private boolean webPlayed = false;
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
    private TextView tvProgramTitle;
    private RecyclerView rvSources;
    private RecyclerView rvGroups;
    private RecyclerView rvChannels;
    private RecyclerView rvPrograms;

    private final List<LiveGroup> groups = new ArrayList<>();
    private final List<LiveRepository.SourceRef> overlaySources = new ArrayList<>();
    private final List<Epg.Program> overlayPrograms = new ArrayList<>();
    private int groupIndex = 0;
    private int channelIndex = 0;
    private int sourceIndex = 0;
    private int overlaySourceIndex = 0;
    private int overlayGroupIndex = 0;
    private int overlayChannelIndex = 0;
    private int overlayProgramIndex = 0;
    private long overlayProgramMinute = -1;
    private String overlayProgramChannel = "";
    private boolean overlayProgramWeb = false;
    private Channel current;

    private final Set<String> failedChannels = new HashSet<>();
    private final Set<String> failedUrls = new HashSet<>();
    private long lastFailTime = 0;
    private long lastSwitchTime = 0;
    private int playToken = 0;
    private int loadSeq = 0;
    private String playingRaw = "";
    private int attemptMode = 0;
    private int currentEngine = PlayerEngine.EXO;
    private String engineKey = "";
    private final Set<Integer> triedEngines = new HashSet<>();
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
    /** 已自动改用系统内核试过的频道，同一频道只试一次，避免反复切换。 */
    private final Set<String> audioFallbackChannels = new HashSet<>();
    /** 已安排过音轨探测的播放 token，同一次播放只探测一轮。 */
    private int audioProbeToken = -1;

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
    private int overlayPane = 0; // 0：直播源，1：分组，2：频道，3：节目单
    private boolean osdNavigation = false;
    private int osdButtonIndex = 0;
    private View[] osdButtons;
    private boolean loaded = false;
    private int resizeMode = 0;
    private String currentMode = Prefs.LIVE_MODE_BUILTIN;
    private int currentSourceIndex = 0;

    private SourceAdapter sourceAdapter;
    private GroupAdapter groupAdapter;
    private ChannelAdapter channelAdapter;
    private ProgramAdapter programAdapter;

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
            long minute = System.currentTimeMillis() / 60_000L;
            if (overlayVisible && minute != overlayProgramMinute) {
                overlayProgramMinute = minute;
                if (programAdapter != null) programAdapter.notifyDataSetChanged();
            }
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
        playerContainer = findViewById(R.id.playerContainer);
        loadingBox = findViewById(R.id.loadingBox);
        loadingText = findViewById(R.id.loadingText);
        loadingProgress = findViewById(R.id.loadingProgress);
        webCover = findViewById(R.id.webCover);
        webCoverText = findViewById(R.id.webCoverText);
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
        tvProgramTitle = findViewById(R.id.tvProgramTitle);
        rvSources = findViewById(R.id.rvSources);
        rvGroups = findViewById(R.id.rvGroups);
        rvChannels = findViewById(R.id.rvChannels);
        rvPrograms = findViewById(R.id.rvPrograms);

        rvSources.setLayoutManager(new LinearLayoutManager(this));
        rvGroups.setLayoutManager(new LinearLayoutManager(this));
        rvChannels.setLayoutManager(new LinearLayoutManager(this));
        rvPrograms.setLayoutManager(new LinearLayoutManager(this));
        sourceAdapter = new SourceAdapter();
        groupAdapter = new GroupAdapter();
        channelAdapter = new ChannelAdapter();
        programAdapter = new ProgramAdapter();
        rvSources.setAdapter(sourceAdapter);
        rvGroups.setAdapter(groupAdapter);
        rvChannels.setAdapter(channelAdapter);
        rvPrograms.setAdapter(programAdapter);
        rvSources.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        rvGroups.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        rvChannels.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        rvPrograms.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        ((ViewGroup) overlay).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        overlay.setFocusable(false);

        playerContainer.setFocusable(false);
        playerContainer.setClickable(true);

        findViewById(R.id.btnRetry).setOnClickListener(v -> retryAll());
        findViewById(R.id.btnMode).setOnClickListener(v -> showOverlay());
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
        playerContainer.setOnTouchListener((v, event) -> {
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

    /** 每次进入直播沿用设置里选定的接口；没设置时用上次用过的接口。 */
    private void restoreInitialSource() {
        String url = Prefs.defaultLiveSource(this);
        if (!url.isEmpty()) {
            String mode = Prefs.defaultLiveMode(this);
            List<String> list = Prefs.LIVE_MODE_SCRIPT.equals(mode)
                    ? Prefs.liveScripts(this) : Prefs.liveUrls(this);
            int i = list.indexOf(url);
            if (i >= 0) {
                currentMode = mode;
                currentSourceIndex = i;
                return;
            }
        }
        int lastIndex = Prefs.lastLiveInterfaceIndex(this);
        if (lastIndex >= 0) {
            currentMode = Prefs.lastLiveInterfaceMode(this);
            currentSourceIndex = LiveRepository.clampSourceIndex(this, currentMode, lastIndex);
            return;
        }
        currentMode = Prefs.LIVE_MODE_BUILTIN;
        currentSourceIndex = LiveRepository.clampSourceIndex(this, currentMode,
                LiveRepository.defaultLiveIndex(this));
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
        final int seq = ++loadSeq;
        loadingProgress.setVisibility(View.GONE);
        if (!keep) {
            loadingBox.setVisibility(View.VISIBLE);
            loadingText.setText("正在加载" + LiveRepository.sourceLabel(this,mode, source) + "…");
        }
        errorBox.setVisibility(View.GONE);
        LiveRepository.Callback callback = new LiveRepository.Callback() {
            @Override
            public void onResult(List<LiveGroup> result, String error) {
                runOnUiThread(() -> {
            if (seq != loadSeq) return;
            loadingProgress.setVisibility(View.GONE);
            if (result == null || result.isEmpty()) {
                triedModes.add(mode + ":" + source);
                if (loadNextSource(keep)) return;
                loadingBox.setVisibility(View.GONE);
                showError("直播源加载失败\n" + (error == null ? "" : error));
                return;
            }
            loadingBox.setVisibility(View.GONE);
            groups.clear();
            groups.addAll(result);
            Prefs.setLastLiveInterface(LiveActivity.this, mode, source);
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
                    Util.toast(LiveActivity.this, "已切换到"
                            + LiveRepository.sourceLabel(LiveActivity.this, currentMode, currentSourceIndex)
                            + "同名节目：" + name);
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
                });
            }

            /** 点播接口内置的直播频道稍后到达，追加为“点播配置源”分组。 */
            @Override
            public void onExtra(List<LiveGroup> extra) {
                runOnUiThread(() -> {
                    if (seq != loadSeq || extra == null || extra.isEmpty()) return;
                    for (LiveGroup g : extra) {
                        boolean exists = false;
                        for (LiveGroup have : groups) {
                            if (have.name.equals(g.name)) {
                                exists = true;
                                break;
                            }
                        }
                        if (!exists) groups.add(g);
                    }
                    groupAdapter.notifyDataSetChanged();
                    if (overlayVisible) channelAdapter.notifyDataSetChanged();
                    updateGroupTitle();
                });
            }
        };
        if (IptvServer.MODE.equals(mode)) {
            loadIptv(seq, callback);
        } else {
            LiveRepository.load(this, mode, source, callback);
        }
    }

    private void loadIptv(int seq, LiveRepository.Callback callback) {
        new Thread(() -> {
            List<LiveGroup> result = new ArrayList<>();
            String error = null;
            try {
                result.addAll(IptvServer.loadGroups(getApplicationContext(),
                        new IptvServer.ProgressListener() {
                            @Override
                            public void onProgress(String stage, long current, long total) {
                                runOnUiThread(() -> showIptvProgress(seq, stage, current, total));
                            }

                            @Override
                            public void onDone() {
                                runOnUiThread(() -> {
                                    if (seq != loadSeq || isFinishing() || isDestroyed()) return;
                                    loadingProgress.setVisibility(View.GONE);
                                    if (loadingBox.getVisibility() == View.VISIBLE) {
                                        loadingText.setText("正在运行服务端…");
                                    }
                                });
                            }
                        }));
            } catch (Exception e) {
                Throwable cause = e;
                while (cause.getCause() != null) cause = cause.getCause();
                error = cause.getMessage() == null
                        ? cause.getClass().getSimpleName() : cause.getMessage();
            }
            if (result.isEmpty()) {
                callback.onResult(result, error == null ? "直播源为空" : error);
            } else {
                callback.onResult(result, null);
            }
        }, "live-loader-iptv").start();
    }

    private void showIptvProgress(int seq, String stage, long current, long total) {
        if (seq != loadSeq || isFinishing() || isDestroyed()) return;
        loadingBox.setVisibility(View.VISIBLE);
        loadingProgress.setVisibility(View.VISIBLE);
        loadingProgress.setIndeterminate(total <= 0);
        if (total > 0) {
            int percent = (int) Math.min(100, Math.max(0, current * 100 / total));
            loadingProgress.setProgress(percent);
            loadingText.setText(stage + " " + percent + "%");
        } else {
            loadingText.setText(stage + (current > 0 ? " · " + formatBytes(current) : "…"));
        }
    }

    private String formatBytes(long bytes) {
        if (bytes >= 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        if (bytes >= 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return bytes + " B";
    }

    /** 加载失败时按显示顺序尝试其它接口；配置源不参与自动切换。 */
    private boolean loadNextSource(boolean keep) {
        List<LiveRepository.SourceRef> refs = LiveRepository.orderedSources(this);
        int current = -1;
        for (int i = 0; i < refs.size(); i++) {
            LiveRepository.SourceRef r = refs.get(i);
            if (r.mode.equals(currentMode) && r.index == currentSourceIndex) {
                current = i;
                break;
            }
        }
        int size = refs.size();
        for (int k = 1; k <= size; k++) {
            LiveRepository.SourceRef r = refs.get((current + k + size) % size);
            if (IptvServer.MODE.equals(r.mode)) continue;
            String key = r.mode + ":" + r.index;
            if (triedModes.contains(key)) continue;
            triedModes.add(key);
            Log.i(TAG, "接口不可用，尝试" + LiveRepository.sourceLabel(this, r.mode, r.index));
            loadSource(keep, r.mode, r.index);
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
        // 线路不自动猜测：优先用户成功记录，其次避开网页线路（网页直播在这台电视上会黑屏卡死）。
        int base = si;
        int remembered = Prefs.channelSource(this, current.group, current.name);
        if (remembered >= 0 && remembered < current.urls.size()) base = remembered;
        si = preferDirectLine(current, base);
        sourceIndex = si;
        errorBox.setVisibility(View.GONE);
        playCurrent();
        saveLast();
        updateOsd();
        updateEpgBar();
        showOsd();
        // 选台后立即收起频道墙，避免黑屏结束后又看到列表。
        if (overlayVisible) hideOverlay();
    }

    /**
     * 电视端只要当前是网页线路，就直接改走该频道最后一条线路，不再先试网页；
     * 手机端只在频道有明确直链时才改线，仍保留选择。
     */
    private int preferDirectLine(Channel c, int fallback) {
        if (c == null || c.urls.size() < 2) return fallback;
        if (fallback < 0 || fallback >= c.urls.size()) return 0;
        if (!isWebLine(c.urls.get(fallback))) return fallback;
        boolean tv = Util.isTv(this)
                || (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_TYPE_MASK)
                == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
        if (tv) return c.urls.size() - 1;
        for (int i = 0; i < c.urls.size(); i++) {
            if (i != fallback && isDirectMediaUrl(c.urls.get(i))) return i;
        }
        return fallback;
    }

    /** 电视上不能指望网页直播：除明确媒体直链外，都按网页线路处理。 */
    private boolean isWebLine(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(Locale.US);
        if (!u.startsWith("http")) return true;
        return !isDirectMediaUrl(u);
    }

    private boolean isDirectMediaUrl(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (NanoHost.isNanoUrl(u)) return true;
        String s = u.toLowerCase(Locale.US);
        return s.contains(".m3u8") || s.contains(".flv") || s.contains(".mp4")
                || s.contains(".ts") || s.contains(".mpd");
    }

    private void playCurrent() {
        if (current == null || current.urls.isEmpty()) {
            onChannelFailed("没有可用线路");
            return;
        }
        if (sourceIndex < 0 || sourceIndex >= current.urls.size()) sourceIndex = 0;
        playingRaw = current.urls.get(sourceIndex);
        prepareEngineSelection();
        // 混合频道按当前线路选择内核：网页交给 WebView，直链仍走原生双内核。
        if (current.web && !WebPage.isMediaUrl(playingRaw)) {
            playWeb(playingRaw);
            return;
        }
        releaseWeb();
        // 央视：交给官方网页播放器处理动态鉴权和内容保护。
        if (CctvLive.isApiUrl(playingRaw)) {
            playCctv();
            return;
        }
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

    /** 同一线路重连保留已尝试内核；换台或换线路才恢复用户首选。 */
    private void prepareEngineSelection() {
        String key = current.key() + "|" + sourceIndex + "|" + playingRaw;
        if (key.equals(engineKey)) return;
        engineKey = key;
        triedEngines.clear();
        currentEngine = Players.initialEngine(this, Players.parse(playingRaw).url);
    }

    /** 央视新版网页负责动态鉴权和内容保护，直接复用可正常播放的官方播放器。 */
    private void playCctv() {
        String id = CctvLive.channelId(playingRaw);
        if (id.isEmpty()) {
            onChannelFailed("央视频道地址无效");
            return;
        }
        // 电视上网页播放器起不来：有聚合服务时优先用同名直链播放。
        if (Util.isTv(this) && IptvServer.isInstalled(this) && playCctvFromIptv(id)) return;
        playWeb(CctvLive.pageUrl(id));
    }

    /** 从聚合直播源里找同名频道直链；找不到就回退网页播放。 */
    private boolean playCctvFromIptv(String cctvId) {
        final String name = current == null ? "" : current.name;
        final int token = playToken;
        loadingBox.setVisibility(View.VISIBLE);
        loadingProgress.setVisibility(View.GONE);
        loadingText.setText("正在匹配聚合源…");
        new Thread(() -> {
            String url = null;
            try {
                for (LiveGroup g : IptvServer.loadGroups(getApplicationContext(), null)) {
                    url = findCctvUrl(g, cctvId);
                    if (url != null) break;
                }
            } catch (Exception ignored) {
            }
            final String found = url;
            runOnUiThread(() -> {
                if (token != playToken || isFinishing() || isDestroyed()) return;
                if (found == null) {
                    playWeb(CctvLive.pageUrl(cctvId));
                    return;
                }
                playDirectUrl(found);
            });
        }, "iptv-cctv").start();
        return true;
    }

    private String findCctvUrl(LiveGroup g, String cctvId) {
        String want = cctvId.toLowerCase(Locale.US);
        if ("cctvjilu".equals(want)) want = "cctv9";
        if (g == null) return null;
        for (Channel ch : g.channels) {
            String n = normalizeName(ch.name);
            if (!n.startsWith(want)) continue;
            // 避免 CCTV-1 误匹配 CCTV-10 / CCTV-11
            if (n.length() > want.length()
                    && Character.isDigit(want.charAt(want.length() - 1))
                    && Character.isDigit(n.charAt(want.length()))) continue;
            for (String u : ch.urls) {
                if (isDirectMediaUrl(u)) return u;
            }
        }
        return null;
    }

    private static String normalizeName(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if (Character.isLetterOrDigit(c)) b.append(c);
        }
        return b.toString();
    }

    /** 直接用直链地址起播，不切换当前频道信息。 */
    private void playDirectUrl(String url) {
        releaseWeb();
        playingRaw = url;
        Players.ParsedUrl p = Players.parse(url);
        if (p.url.isEmpty()) {
            onSourceFailed("地址为空");
            return;
        }
        prepareEngineSelection();
        attemptMode = 0;
        startPlayer(p, Players.modes(p.url)[0]);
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
        // 双内核或请求头变化时都不能复用旧 DataSource，统一重建以保证新配置生效。
        releasePlayerOnly();
        final int token = ++playToken;
        loadingBox.setVisibility(View.VISIBLE);
        loadingText.setText("正在播放 " + (current == null ? "" : current.name));
        bufferSince = 0;
        lastPosition = -1;
        stallTicks = 0;
        readySince = 0;

        try {
            player = new PlayerEngine(this, playerContainer, currentEngine, new PlayerEngine.Listener() {
                @Override
                public void onReady() {
                    if (token != playToken) return;
                    loadingBox.setVisibility(View.GONE);
                    errorBox.setVisibility(View.GONE);
                    enterImmersive();
                    bufferSince = 0;
                    if (readySince == 0) {
                        readySince = System.currentTimeMillis();
                        rememberSource();
                        scheduleScriptRefresh();
                        maybeReloadAdSource(token);
                        probeSilentAudio(token);
                    }
                }

                @Override
                public void onEnded() {
                    if (token != playToken) return;
                    handler.post(() -> {
                        if (token != playToken) return;
                        // 直播正常不会结束，先按广告片源或断流进行同源自愈。
                        if (!trySelfHeal("片源结束")) onSourceFailed("播放结束");
                    });
                }

                @Override
                public void onError(String reason) {
                    if (token != playToken) return;
                    Log.w(TAG, "player error: " + reason);
                    handler.post(() -> handlePlayerError(token, reason));
                }
            });
            player.setResizeMode(resizeMode == 1 ? AspectRatioFrameLayout.RESIZE_MODE_FILL
                    : resizeMode == 2 ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    : AspectRatioFrameLayout.RESIZE_MODE_FIT);
            player.start(p, mime, true);
        } catch (Exception e) {
            handlePlayerError(token, e.getMessage() == null ? "播放器启动失败" : e.getMessage());
        }
    }

    private void handlePlayerError(int token, String reason) {
        if (token != playToken) return;
        // 首次连接失败先同源自愈一次，再继续格式探测、双内核和换源。
        if (readySince == 0 && trySelfHeal("连接异常")) return;
        onSourceFailed(reason);
    }

    /**
     * 有画面无声音：画面已经出来，但设备既解析不到音轨、也没有一条能播的音轨时，
     * 自动改用系统内核试一次。只在自动内核模式下进行，用户手动指定的内核优先。
     */
    private void probeSilentAudio(final int token) {
        if (!Prefs.PLAYER_AUTO.equals(Prefs.playerEngine(this))) return;
        if (audioProbeToken == token) return;
        audioProbeToken = token;
        probeSilentAudioRound(token, 0);
    }

    /** Exo 的轨道信息晚于首帧到达，没解析出音轨时再等两轮，避免误判成无声音。 */
    private void probeSilentAudioRound(final int token, final int round) {
        handler.postDelayed(() -> {
            if (token != playToken || player == null || current == null) return;
            if (currentEngine != PlayerEngine.EXO) return;
            ExoPlayer exo = player.exoPlayer();
            if (exo == null) return;
            int audioGroups = 0;
            Tracks tracks = exo.getCurrentTracks();
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
                audioGroups++;
                for (int i = 0; i < g.length; i++) {
                    if (g.isTrackSupported(i)) return; // 有设备能播的音轨，不打扰播放
                }
            }
            if (audioGroups == 0 && round < 2) {
                probeSilentAudioRound(token, round + 1);
                return;
            }
            if (!audioFallbackChannels.add(current.key())) return;
            Log.i(TAG, "no usable audio track, try system engine once: " + current.name);
            switchToSystemForAudio();
        }, 1500);
    }

    /** 系统内核 8 秒还出不了画面就原路退回 EXO，避免频道卡在黑屏上。 */
    private void switchToSystemForAudio() {
        final long switchAt = System.currentTimeMillis();
        currentEngine = PlayerEngine.SYSTEM;
        attemptMode = 0;
        readySince = 0;
        Players.ParsedUrl p = Players.parse(playingRaw);
        if (hijackRetries > 0) applyAntiHijackHeaders(p);
        startPlayer(p, Players.modes(p.url)[0]);
        final int switchToken = playToken;
        handler.postDelayed(() -> {
            if (switchToken != playToken || currentEngine != PlayerEngine.SYSTEM) return;
            if (readySince > switchAt) return; // 已出画面，保持系统内核
            Log.i(TAG, "system engine got no picture, back to EXO");
            currentEngine = PlayerEngine.EXO;
            attemptMode = 0;
            readySince = 0;
            Players.ParsedUrl back = Players.parse(playingRaw);
            if (hijackRetries > 0) applyAntiHijackHeaders(back);
            startPlayer(back, Players.modes(back.url)[0]);
        }, 8000);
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

    /** 自动模式下，同一路由切换另一播放内核一次，仍失败才换线路。 */
    private boolean tryOtherEngine() {
        if (!Prefs.PLAYER_AUTO.equals(Prefs.playerEngine(this))) return false;
        triedEngines.add(currentEngine);
        int next = currentEngine == PlayerEngine.EXO ? PlayerEngine.SYSTEM : PlayerEngine.EXO;
        if (!triedEngines.add(next)) return false;
        currentEngine = next;
        attemptMode = 0;
        readySince = 0;
        Players.ParsedUrl p = Players.parse(playingRaw);
        if (hijackRetries > 0) applyAntiHijackHeaders(p);
        // 自动切换内核不打扰观看，只记录日志
        Log.i(TAG, "engine failed, switch to "
                + (next == PlayerEngine.EXO ? "EXO" : "SYSTEM"));
        startPlayer(p, Players.modes(p.url)[0]);
        return true;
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
            Log.i(TAG, "直播中断，重连 " + attempt + "/" + sameSourceRetryLimit());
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
                Log.i(TAG, "直播源中断，重新寻源");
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
        if (tryOtherEngine()) return;

        // 脚本直播的播放地址通常带时效（约 5-7 分钟），过期后重连同一地址必然失败。
        // 先在后台重新执行脚本换新地址；失败则继续找同节目源。
        if (Prefs.LIVE_MODE_SCRIPT.equals(currentMode) && scriptRefreshes < 3
                && now - lastScriptRefreshAt > 15000) {
            scriptRefreshes++;
            Log.i(TAG, "直播地址失效，后台刷新源");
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
        Log.i(TAG, "无可用线路，切换：" + groups.get(next[0]).channels.get(next[1]).name);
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
                Log.i(TAG, "同节目换源：" + c.name + " · " + g.name);
                playAt(gi, ci, si, false);
                return true;
            }
        }
        return false;
    }

    /** 当前接口不可用时，按显示顺序逐个尝试其他接口并继续找同名节目；自动换源不碰配置源。 */
    private boolean tryModeFallback() {
        if (current == null) return false;
        long now = System.currentTimeMillis();
        if (now - lastModeFallbackAt < 120_000) return false;
        for (LiveRepository.SourceRef r : LiveRepository.orderedSources(this)) {
            if (IptvServer.MODE.equals(r.mode)) continue;
            if (r.mode.equals(currentMode) && r.index == currentSourceIndex) continue;
            String key = r.mode + ":" + r.index;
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
            Log.i(TAG, "当前源无同节目，自动切换"
                    + LiveRepository.sourceLabel(this, r.mode, r.index));
            loadSource(false, r.mode, r.index);
            return true;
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
            if (overlayVisible) refreshOverlayPrograms();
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
    }

    private void switchSource(int delta) {
        if (current == null) return;
        if (current.urls.size() <= 1) return;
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
    }

    private void checkStall() {
        if (webMode) {
            checkWebStall();
            return;
        }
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
                if (stuck > (readySince == 0 ? 8000 : 20000)) {
                    bufferSince = 0;
                    // 已出过画面才做同源重连；首次就一直缓冲说明这条线路本身有问题，直接换线路。
                    if (readySince > 0 && trySelfHeal("缓冲超时")) return;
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

    /** 网页直播迟迟不出画面时自动换下一条线路，避免一直黑屏卡死。 */
    private void checkWebStall() {
        if (webSince == 0 || webPlayed) return;
        if (System.currentTimeMillis() - webSince < WEB_START_TIMEOUT_MS) return;
        webSince = 0;
        Log.i(TAG, "网页直播起播超时，自动换下一条线路");
        onSourceFailed("网页起播超时");
    }

    private void retryAll() {
        failedChannels.clear();
        failedUrls.clear();
        triedEngines.clear();
        engineKey = "";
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
        final List<LiveRepository.SourceRef> refs = LiveRepository.orderedSources(this);
        final List<String> labels = new ArrayList<>();
        int checked = 0;
        for (int i = 0; i < refs.size(); i++) {
            LiveRepository.SourceRef r = refs.get(i);
            if (r.mode.equals(currentMode) && r.index == currentSourceIndex) checked = i;
            labels.add(LiveRepository.sourceLabel(this, r.mode, r.index));
        }
        new AlertDialog.Builder(this)
                .setTitle("选择直播源")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    d.dismiss();
                    LiveRepository.SourceRef r = refs.get(which);
                    if (r.mode.equals(currentMode) && r.index == currentSourceIndex) return;
                    failedChannels.clear();
                    failedUrls.clear();
                    triedModes.clear();
                    loadSource(false, r.mode, r.index);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showError(String msg) {
        osdNavigation = false;
        hideOverlay();
        releasePlayerOnly();
        loadingBox.setVisibility(View.GONE);
        hideWebCover();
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
    }

    private void releasePlayer() {
        releasePlayerOnly();
        loadingBox.setVisibility(View.GONE);
    }

    // ---------------- 网页直播 ----------------

    /** 打开网页直播：统一组件负责站点适配、自动播放、全屏与内核回退。 */
    private void playWeb(String url) {
        if (url == null || url.trim().isEmpty()) {
            onChannelFailed("网页地址为空");
            return;
        }
        releasePlayerOnly();
        closeNanoSession();
        errorBox.setVisibility(View.GONE);
        loadingBox.setVisibility(View.GONE);
        showWebCover("正在进入 " + (current == null ? "网页直播" : current.name) + "…");
        try {
            ensureWebView();
            webMode = true;
            webPlayed = false;
            webSince = System.currentTimeMillis();
            webView.setVisibility(View.VISIBLE);
            webView.resumeTimers();
            webView.loadUrl(url.trim());
        } catch (Throwable e) {
            webMode = false;
            hideWebCover();
            showError(e.getMessage() == null ? "网页播放内核不可用，请联网后重试" : e.getMessage());
            return;
        }
        enterImmersive();
    }

    /** 出画之前盖住网页，避免露出导航、广告等网页痕迹。 */
    private void showWebCover(String text) {
        if (webCover == null) return;
        if (webCoverText != null) webCoverText.setText(text);
        webCover.setVisibility(View.VISIBLE);
    }

    private void hideWebCover() {
        if (webCover != null) webCover.setVisibility(View.GONE);
    }

    private void ensureWebView() {
        if (webView != null) return;
        webView = new WebPlayerView(this);
        webView.setListener(new WebPlayerView.Listener() {
            @Override
            public void onPageFinished(String url) {
                if (!webMode) return;
                loadingBox.setVisibility(View.GONE);
                enterImmersive();
            }

            @Override
            public void onVideoPlaying() {
                if (!webMode) return;
                webPlayed = true;
                rememberSource();
                hideWebCover();
                loadingBox.setVisibility(View.GONE);
                errorBox.setVisibility(View.GONE);
            }

            @Override
            public void onError(String message) {
                if (!webMode) return;
                hideWebCover();
                loadingBox.setVisibility(View.GONE);
                Util.toast(LiveActivity.this, "网页打开失败：" + message);
            }

            @Override
            public void onFullscreenChanged(boolean fullscreen) {
                if (!webMode) return;
                if (fullscreen) {
                    hideOsd();
                    hideOverlay();
                }
                enterImmersive();
            }
        });
        // 单击呼出/隐藏控制条；不拦截事件，网页里的按钮仍可正常点击。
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
        webView.setContentTouchListener((v, event) -> {
            webTap.onTouchEvent(event);
            return false;
        });
        ((ViewGroup) root).addView(webView, 1, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    /** 离开网页直播：停止加载并隐藏，保留实例以便返回时复用。 */
    private void releaseWeb() {
        if (!webMode && webView == null) return;
        webMode = false;
        webSince = 0;
        hideWebCover();
        if (webView != null) {
            try {
                webView.reset();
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
        int total = 0;
        for (LiveGroup x : groups) total += x.channels.size();
        if (tvWallTotal != null) tvWallTotal.setText(groups.size() + " 分组 · " + total + " 频道");
        if (groups.isEmpty() || overlayGroupIndex < 0 || overlayGroupIndex >= groups.size()) {
            tvGroupTitle.setText(groups.isEmpty() ? "分组加载中" : "暂无分组");
            return;
        }
        LiveGroup g = groups.get(overlayGroupIndex);
        tvGroupTitle.setText(g.name + "   " + g.channels.size() + " 个频道");
    }

    private void saveLast() {
        if (current == null) return;
        Prefs.setLastLive(this, current.group, current.name, sourceIndex);
    }

    /** 出画后记住这个频道的可用线路。 */
    private void rememberSource() {
        if (current == null) return;
        if (Prefs.channelSource(this, current.group, current.name) == sourceIndex) return;
        Prefs.setChannelSource(this, current.group, current.name, sourceIndex);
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
        if (player != null) player.setResizeMode(mode);
        Util.toast(this, "画面：" + label);
    }

    /** 有图像无声音时手动选音轨：部分设备解不了 AC3/EAC3，切到 AAC 音轨即可出声。 */
    private void showAudioDialog() {
        if (player == null) {
            Util.toast(this, "播放器还没准备好");
            return;
        }
        ExoPlayer exo = player.exoPlayer();
        if (exo == null) {
            new AlertDialog.Builder(this)
                    .setMessage("系统内核由电视自动选择音轨，无法手动切换。\n"
                            + "没声音时可改用 EXO 内核试播。")
                    .setPositiveButton("改用 EXO 试播", (d, w) -> {
                        currentEngine = PlayerEngine.EXO;
                        attemptMode = 0;
                        readySince = 0;
                        Players.ParsedUrl p = Players.parse(playingRaw);
                        if (hijackRetries > 0) applyAntiHijackHeaders(p);
                        startPlayer(p, Players.modes(p.url)[0]);
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        Tracks tracks = exo.getCurrentTracks();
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
            if (current != null) {
                new AlertDialog.Builder(this)
                        .setMessage("当前节目没有可选音轨，可能是电视解不了这个音频格式。")
                        .setPositiveButton("系统内核试播", (d, w) -> {
                            currentEngine = PlayerEngine.SYSTEM;
                            attemptMode = 0;
                            readySince = 0;
                            Players.ParsedUrl p = Players.parse(playingRaw);
                            if (hijackRetries > 0) applyAntiHijackHeaders(p);
                            startPlayer(p, Players.modes(p.url)[0]);
                        })
                        .setNegativeButton("取消", null)
                        .show();
                return;
            }
            Util.toast(this, "当前节目没有可选音轨");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择音轨")
                .setSingleChoiceItems(names.toArray(new String[0]), select, (d, which) -> {
                    try {
                        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters()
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
        overlayVisible = true;
        overlayPane = 0;
        osdNavigation = false;
        overlay.setVisibility(View.VISIBLE);
        topOsd.setVisibility(View.GONE);
        bottomOsd.setVisibility(View.GONE);
        scrollOverlayToCurrent();
        focusOverlaySource();
    }

    private void hideOverlay() {
        overlayVisible = false;
        overlay.setVisibility(View.GONE);
        root.requestFocus();
        showOsd();
    }

    private void refreshOverlaySources() {
        overlaySources.clear();
        overlaySources.addAll(LiveRepository.orderedSources(this));
        int currentPos = -1;
        for (int i = 0; i < overlaySources.size(); i++) {
            LiveRepository.SourceRef r = overlaySources.get(i);
            if (r.mode.equals(currentMode) && r.index == currentSourceIndex) {
                currentPos = i;
                break;
            }
        }
        if (currentPos >= 0) overlaySourceIndex = currentPos;
        if (!overlaySources.isEmpty()) {
            overlaySourceIndex = Math.max(0, Math.min(overlaySourceIndex, overlaySources.size() - 1));
        } else {
            overlaySourceIndex = 0;
        }
        sourceAdapter.notifyDataSetChanged();
    }

    private void scrollOverlayToCurrent() {
        if (!groups.isEmpty()) {
            overlayGroupIndex = Math.max(0, Math.min(groupIndex, groups.size() - 1));
            int count = groups.get(overlayGroupIndex).channels.size();
            overlayChannelIndex = count == 0 ? 0 : Math.max(0, Math.min(channelIndex, count - 1));
        } else {
            overlayGroupIndex = 0;
            overlayChannelIndex = 0;
        }
        refreshOverlaySources();
        groupAdapter.notifyDataSetChanged();
        channelAdapter.notifyDataSetChanged();
        updateGroupTitle();
        refreshOverlayPrograms();
        if (!groups.isEmpty()) rvGroups.post(() -> rvGroups.scrollToPosition(overlayGroupIndex));
        if (channelAdapter.getItemCount() > 0) {
            rvChannels.post(() -> rvChannels.scrollToPosition(overlayChannelIndex));
        }
    }

    private void focusOverlaySource() {
        if (!overlayVisible) return;
        overlayPane = 0;
        if (overlaySources.isEmpty()) {
            rvSources.requestFocus();
            return;
        }
        overlaySourceIndex = Math.max(0, Math.min(overlaySourceIndex, overlaySources.size() - 1));
        final int pos = overlaySourceIndex;
        rvSources.scrollToPosition(pos);
        rvSources.post(() -> {
            if (!overlayVisible || overlayPane != 0) return;
            RecyclerView.ViewHolder holder = rvSources.findViewHolderForAdapterPosition(pos);
            if (holder != null) holder.itemView.requestFocus();
            else rvSources.requestFocus();
        });
    }

    private void focusOverlayGroup() {
        if (!overlayVisible) return;
        overlayPane = 1;
        if (groups.isEmpty()) {
            rvGroups.requestFocus();
            return;
        }
        overlayGroupIndex = Math.max(0, Math.min(overlayGroupIndex, groups.size() - 1));
        final int pos = overlayGroupIndex;
        rvGroups.scrollToPosition(pos);
        rvGroups.post(() -> {
            if (!overlayVisible || overlayPane != 1) return;
            RecyclerView.ViewHolder holder = rvGroups.findViewHolderForAdapterPosition(pos);
            if (holder != null) holder.itemView.requestFocus();
            else rvGroups.requestFocus();
        });
    }

    private void focusOverlayChannel() {
        if (!overlayVisible) return;
        overlayPane = 2;
        if (overlayGroupIndex < 0 || overlayGroupIndex >= groups.size()) {
            rvChannels.requestFocus();
            return;
        }
        int count = groups.get(overlayGroupIndex).channels.size();
        if (count == 0) {
            rvChannels.requestFocus();
            return;
        }
        overlayChannelIndex = Math.max(0, Math.min(overlayChannelIndex, count - 1));
        final int pos = overlayChannelIndex;
        rvChannels.scrollToPosition(pos);
        rvChannels.post(() -> {
            if (!overlayVisible || overlayPane != 2) return;
            RecyclerView.ViewHolder holder = rvChannels.findViewHolderForAdapterPosition(pos);
            if (holder != null) holder.itemView.requestFocus();
            else rvChannels.requestFocus();
        });
    }

    private void focusOverlayProgram() {
        if (!overlayVisible) return;
        overlayPane = 3;
        int count = programAdapter.getItemCount();
        overlayProgramIndex = Math.max(0, Math.min(overlayProgramIndex, count - 1));
        final int pos = overlayProgramIndex;
        rvPrograms.scrollToPosition(pos);
        rvPrograms.post(() -> {
            if (!overlayVisible || overlayPane != 3) return;
            RecyclerView.ViewHolder holder = rvPrograms.findViewHolderForAdapterPosition(pos);
            if (holder != null) holder.itemView.requestFocus();
            else rvPrograms.requestFocus();
        });
    }

    private void moveOverlaySource(int delta) {
        if (overlaySources.isEmpty()) return;
        int old = overlaySourceIndex;
        overlaySourceIndex = Math.max(0, Math.min(old + delta, overlaySources.size() - 1));
        if (old != overlaySourceIndex) sourceAdapter.notifyItemChanged(overlaySourceIndex);
        focusOverlaySource();
    }

    private void moveOverlayGroup(int delta) {
        if (groups.isEmpty()) return;
        int old = overlayGroupIndex;
        overlayGroupIndex = (overlayGroupIndex + delta) % groups.size();
        if (overlayGroupIndex < 0) overlayGroupIndex += groups.size();
        overlayChannelIndex = 0;
        groupAdapter.notifyItemChanged(old);
        groupAdapter.notifyItemChanged(overlayGroupIndex);
        channelAdapter.notifyDataSetChanged();
        updateGroupTitle();
        refreshOverlayPrograms();
        focusOverlayGroup();
    }

    private void moveOverlayChannel(int delta) {
        if (overlayGroupIndex < 0 || overlayGroupIndex >= groups.size()) return;
        int count = groups.get(overlayGroupIndex).channels.size();
        if (count == 0) return;
        int old = Math.max(0, Math.min(overlayChannelIndex, count - 1));
        overlayChannelIndex = Math.max(0, Math.min(old + delta, count - 1));
        if (old != overlayChannelIndex) {
            channelAdapter.notifyItemChanged(old);
            channelAdapter.notifyItemChanged(overlayChannelIndex);
            refreshOverlayPrograms();
        }
        focusOverlayChannel();
    }

    private void moveOverlayProgram(int delta) {
        int count = programAdapter.getItemCount();
        int old = Math.max(0, Math.min(overlayProgramIndex, count - 1));
        overlayProgramIndex = Math.max(0, Math.min(old + delta, count - 1));
        focusOverlayProgram();
    }

    private void selectOverlaySource(int pos) {
        if (pos < 0 || pos >= overlaySources.size()) return;
        overlaySourceIndex = pos;
        LiveRepository.SourceRef r = overlaySources.get(pos);
        if (r.mode.equals(currentMode) && r.index == currentSourceIndex) {
            focusOverlayGroup();
            return;
        }
        failedChannels.clear();
        failedUrls.clear();
        triedModes.clear();
        loadSource(false, r.mode, r.index);
        refreshOverlaySources();
        focusOverlaySource();
    }

    private void refreshOverlayPrograms() {
        overlayPrograms.clear();
        overlayProgramChannel = "";
        overlayProgramWeb = false;
        if (overlayGroupIndex >= 0 && overlayGroupIndex < groups.size()) {
            LiveGroup group = groups.get(overlayGroupIndex);
            if (overlayChannelIndex >= 0 && overlayChannelIndex < group.channels.size()) {
                Channel channel = group.channels.get(overlayChannelIndex);
                overlayProgramChannel = channel.name;
                overlayProgramWeb = channel.web;
                overlayPrograms.addAll(Epg.day(overlayProgramChannel));
            }
        }
        tvProgramTitle.setText(overlayProgramChannel.isEmpty()
                ? "当天节目单" : overlayProgramChannel + " · 当天节目单");
        overlayProgramIndex = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < overlayPrograms.size(); i++) {
            Epg.Program p = overlayPrograms.get(i);
            if (p.start <= now && now < p.stop) {
                overlayProgramIndex = i;
                break;
            }
        }
        programAdapter.notifyDataSetChanged();
        rvPrograms.scrollToPosition(overlayProgramIndex);
    }

    private void playOverlayChannel() {
        if (overlayGroupIndex < 0 || overlayGroupIndex >= groups.size()) return;
        LiveGroup group = groups.get(overlayGroupIndex);
        if (overlayChannelIndex < 0 || overlayChannelIndex >= group.channels.size()) return;
        int gi = overlayGroupIndex;
        int ci = overlayChannelIndex;
        Channel target = group.channels.get(ci);
        // 换到别的频道时从第一线路开始，避免沿用上一个频道的线路序号
        int si = current != null && target.key().equals(current.key()) ? sourceIndex : 0;
        hideOverlay();
        playAt(gi, ci, si, true);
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
                if (overlayPane == 0) moveOverlaySource(-1);
                else if (overlayPane == 1) moveOverlayGroup(-1);
                else if (overlayPane == 2) moveOverlayChannel(-1);
                else moveOverlayProgram(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                if (overlayPane == 0) moveOverlaySource(1);
                else if (overlayPane == 1) moveOverlayGroup(1);
                else if (overlayPane == 2) moveOverlayChannel(1);
                else moveOverlayProgram(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (overlayPane == 1) focusOverlaySource();
                else if (overlayPane == 2) focusOverlayGroup();
                else if (overlayPane == 3) focusOverlayChannel();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (overlayPane == 0) focusOverlayGroup();
                else if (overlayPane == 1) focusOverlayChannel();
                else if (overlayPane == 2) focusOverlayProgram();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE:
                if (event.getRepeatCount() > 0) return true;
                if (overlayPane == 0) selectOverlaySource(overlaySourceIndex);
                else if (overlayPane == 1) focusOverlayChannel();
                else if (overlayPane == 2) playOverlayChannel();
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
        if (webMode && webView != null && webView.isFullscreen()) {
            webView.exitFullscreen();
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

    private class SourceAdapter extends RecyclerView.Adapter<SourceAdapter.VH> {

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
            v.setOnClickListener(view -> selectOverlaySource(rvSources.getChildAdapterPosition(view)));
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            LiveRepository.SourceRef r = overlaySources.get(position);
            holder.text.setText(LiveRepository.sourceLabel(LiveActivity.this, r.mode, r.index));
            boolean currentSource = r.mode.equals(currentMode) && r.index == currentSourceIndex;
            holder.itemView.setSelected(currentSource);
            holder.count.setText(currentSource ? "当前" : "");
            holder.count.setVisibility(currentSource ? View.VISIBLE : View.GONE);
            holder.text.setTextColor(ContextCompat.getColorStateList(LiveActivity.this, R.color.text_item));
        }

        @Override
        public int getItemCount() {
            return overlaySources.size();
        }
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
                if (pos < 0 || pos >= groups.size()) return;
                if (pos != overlayGroupIndex) {
                    int old = overlayGroupIndex;
                    overlayGroupIndex = pos;
                    overlayChannelIndex = 0;
                    if (old >= 0 && old < groups.size()) groupAdapter.notifyItemChanged(old);
                    groupAdapter.notifyItemChanged(overlayGroupIndex);
                    channelAdapter.notifyDataSetChanged();
                    updateGroupTitle();
                    refreshOverlayPrograms();
                }
                focusOverlayChannel();
            });
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            LiveGroup g = groups.get(position);
            holder.text.setText(g.name);
            holder.count.setText(String.valueOf(g.channels.size()));
            boolean selected = position == overlayGroupIndex;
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
                overlayChannelIndex = pos;
                playOverlayChannel();
            });
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            if (overlayGroupIndex < 0 || overlayGroupIndex >= groups.size()) return;
            Channel c = groups.get(overlayGroupIndex).channels.get(position);
            holder.name.setText(c.name);
            boolean selected = position == overlayChannelIndex;
            boolean playing = current != null && c.key().equals(current.key());
            holder.itemView.setSelected(selected);
            holder.name.setTextColor(ContextCompat.getColorStateList(LiveActivity.this, R.color.text_item));
            int n = c.urls.size();
            if (n > 1) {
                holder.count.setText(n + " 源");
                holder.count.setVisibility(View.VISIBLE);
            } else {
                holder.count.setVisibility(View.GONE);
            }
            holder.sub.setText(playing ? "正在播放" : c.group);
            holder.dot.setVisibility(playing ? View.VISIBLE : View.GONE);
            TvLogo.load(holder.logo, c.name, c.logo);
        }

        @Override
        public int getItemCount() {
            if (overlayGroupIndex < 0 || overlayGroupIndex >= groups.size()) return 0;
            return groups.get(overlayGroupIndex).channels.size();
        }
    }

    private class ProgramAdapter extends RecyclerView.Adapter<ProgramAdapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            final TextView time;
            final TextView name;

            VH(View itemView) {
                super(itemView);
                time = itemView.findViewById(R.id.tvProgramTime);
                name = itemView.findViewById(R.id.tvProgramName);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_program, parent, false);
            v.setFocusable(true);
            v.setClickable(true);
            v.setOnClickListener(view -> {
                int pos = rvPrograms.getChildAdapterPosition(view);
                if (pos < 0 || overlayPrograms.isEmpty()) return;
                overlayProgramIndex = pos;
                focusOverlayProgram();
            });
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            if (overlayPrograms.isEmpty()) {
                holder.time.setText("");
                holder.name.setText(!overlayProgramWeb && !overlayProgramChannel.isEmpty()
                        && !Epg.ready() && !Epg.attempted() ? "节目单加载中…" : "暂无节目单");
                holder.itemView.setSelected(false);
                holder.name.setTextColor(ContextCompat.getColor(LiveActivity.this, R.color.text_dim));
                return;
            }
            Epg.Program p = overlayPrograms.get(position);
            long now = System.currentTimeMillis();
            boolean live = p.start <= now && now < p.stop;
            holder.time.setText(Epg.hm(p.start) + "-" + Epg.hm(p.stop));
            holder.name.setText((live ? "▶ " : "") + p.title);
            holder.itemView.setSelected(live);
            holder.name.setTextColor(ContextCompat.getColorStateList(LiveActivity.this, R.color.text_item));
        }

        @Override
        public int getItemCount() {
            return overlayPrograms.isEmpty() ? 1 : overlayPrograms.size();
        }
    }
}
