package com.tvlive;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;

/**
 * 操作规则（与电视遥控器一致）：
 *   上 / 下  = 换台（上一个 / 下一个频道）
 *   左 / 右  = 换源（同一频道的上一条 / 下一条线路）
 *   卡顿、不通 = 先自动换源，该频道所有源都不通才换台
 *   关机再开 = 记忆并续播上次节目
 * 触屏：点按呼出列表；左右滑换源；上下滑换台。
 */
public class MainActivity extends AppCompatActivity {

    private static final String PREF = "tvlive";
    private static final String K_GROUP = "group";
    private static final String K_CHANNEL = "channel";
    private static final String K_SOURCE = "source";

    /** 播放后多久算“稳了”，期间出错才判定为线路不通 */
    private static final long STABLE_MS = 3500;
    /** 卡顿多久判定为不通 */
    private static final long STALL_MS = 6000;
    /** 换源失败重试同一源的次数 */
    private static final int RETRY_PER_SOURCE = 1;

    private ExoPlayer player;
    private PlayerView playerView;
    private RecyclerView listView;
    private ViewGroup listPanel;
    private TextView tvGroup, tvTitle, tvTip;
    private ProgressBar loading;
    private ChannelAdapter adapter;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences pref;

    private final ArrayList<Channel> channels = new ArrayList<>();
    private int groupIdx = 0;
    private int channelIdx = 0;
    private int sourceIdx = 0;

    private boolean listShown = false;
    private boolean playing = false;   // 本频道是否已成功起播（用于判定卡顿/不通）
    private long playSince = 0;        // 本次播放开始时间
    private int retryLeft = RETRY_PER_SOURCE;
    private boolean notifiedNoSource = false;

    private final Runnable stallChecker = new Runnable() {
        @Override
        public void run() {
            if (player == null) return;
            boolean stalled = player.getPlayWhenReady()
                    && player.getPlaybackState() == Player.STATE_BUFFERING
                    && playing;
            if (stalled && System.currentTimeMillis() - playSince > STALL_MS) {
                toast("线路卡顿，自动换源");
                switchSource(1);
                return;
            }
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pref = getSharedPreferences(PREF, MODE_PRIVATE);
        setContentView(R.layout.activity_main);

        playerView = findViewById(R.id.player_view);
        listPanel = findViewById(R.id.list_panel);
        listView = findViewById(R.id.list_view);
        tvGroup = findViewById(R.id.tv_group);
        tvTitle = findViewById(R.id.tv_title);
        tvTip = findViewById(R.id.tv_tip);
        loading = findViewById(R.id.loading);

        adapter = new ChannelAdapter(group -> {
            int g = indexOfGroup(group);
            if (g >= 0) groupIdx = g;
            channelIdx = 0;
            sourceIdx = 0;
            saveState();
            playCurrent();
            hideList();
        });
        listView.setLayoutManager(new LinearLayoutManager(this));
        listView.setAdapter(adapter);
        listView.setFocusable(false);
        listView.setFocusableInTouchMode(false);

        player = new ExoPlayer.Builder(this).build();
        playerView.setPlayer(player);
        player.setPlayWhenReady(true);
        player.addListener(playerListener);

        load();
        handler.post(stallChecker);
    }

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY) {
                loading.setVisibility(View.GONE);
                if (!playing) playing = true;
                playSince = System.currentTimeMillis();
                // 稳播一段时间后重置重试计数
                handler.postDelayed(() -> {
                    if (player != null && player.getPlaybackState() == Player.STATE_READY) {
                        retryLeft = RETRY_PER_SOURCE;
                        notifiedNoSource = false;
                        saveState();
                    }
                }, STABLE_MS);
            } else if (state == Player.STATE_BUFFERING && playing) {
                loading.setVisibility(View.VISIBLE);
            }
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            loading.setVisibility(View.GONE);
            if (!playing) {           // 首条线路都没起来，直接换源而非换台
                toast("线路不通，自动换源");
                switchSource(1);
                return;
            }
            if (retryLeft > 0) {
                retryLeft--;
                toast("线路不通，重试中");
                playCurrent();
            } else {
                toast("线路不通，自动换源");
                switchSource(1);
            }
        }
    };

    /** 拉取内置直播源（远程 m3u / txt 自动识别），失败自动换镜像 */
    private void load() {
        tvTip.setVisibility(View.GONE);
        loading.setVisibility(View.VISIBLE);
        tvTitle.setText("正在加载直播源…");
        new SourceRepository().load(channels, new SourceRepository.Callback() {
            @Override
            public void onResult(ArrayList<Channel> list, String from) {
                channels.clear();
                channels.addAll(list);
                loading.setVisibility(View.GONE);
                if (channels.isEmpty()) {
                    tvTitle.setText("直播源加载失败");
                    tvTip.setVisibility(View.VISIBLE);
                    tvTip.setText("返回键重试 · 菜单键切换源地址");
                    return;
                }
                restoreState();
                applyGroup(groupIdx);
                playCurrent();
            }
        });
    }

    // ---------------- 播放 ----------------

    private void playCurrent() {
        Channel c = current();
        if (c == null || player == null) return;
        String url = c.currentUrl();
        loading.setVisibility(View.VISIBLE);
        tvTitle.setText(c.name);
        player.stop();
        player.setMediaItem(MediaItem.fromUri(url));
        player.prepare();
        player.setPlayWhenReady(true);
        playing = true;
        playSince = System.currentTimeMillis();
        adapter.setSelected(channelIdx);
        saveState();
    }

    /** 换源：同一频道内切换线路；该频道源用尽才换台 */
    private void switchSource(int dir) {
        Channel c = current();
        if (c == null) return;
        int n = c.urls.size();
        if (n <= 1) {
            switchChannel(dir, true);
            return;
        }
        sourceIdx = (sourceIdx + dir % n + n) % n;
        c.setSourceIndex(sourceIdx);
        retryLeft = RETRY_PER_SOURCE;
        playCurrent();
    }

    /** 换台：dir=1 下一个，-1 上一个；sourceExhausted 表示因无源而换台 */
    private void switchChannel(int dir, boolean sourceExhausted) {
        if (channels.isEmpty()) return;
        ArrayList<Channel> inGroup = currentGroup();
        if (inGroup.isEmpty()) return;
        channelIdx = (channelIdx + dir + inGroup.size()) % inGroup.size();
        sourceIdx = 0;
        retryLeft = RETRY_PER_SOURCE;
        if (sourceExhausted && !notifiedNoSource) {
            notifiedNoSource = true;
            toast("该频道线路均不可用，换台");
        }
        playCurrent();
    }

    /** 换分组 */
    private void switchGroup(int dir) {
        if (channels.isEmpty()) return;
        groupIdx = (groupIdx + dir + Channel.groups(channels).size()) % Channel.groups(channels).size();
        channelIdx = 0;
        sourceIdx = 0;
        applyGroup(groupIdx);
        playCurrent();
    }

    private void applyGroup(int g) {
        groupIdx = g;
        ArrayList<Channel> list = currentGroup();
        adapter.submit(list);
        int sel = 0;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == current()) { sel = i; break; }
        }
        channelIdx = sel;
        adapter.setSelected(channelIdx);
        String name = Channel.groups(channels).isEmpty() ? "" : Channel.groups(channels).get(groupIdx);
        tvGroup.setText(name + "  " + (list.isEmpty() ? "" : (channelIdx + 1) + "/" + list.size()));
    }

    private ArrayList<Channel> currentGroup() {
        ArrayList<String> gs = Channel.groups(channels);
        if (gs.isEmpty()) return channels;
        String g = gs.get(Math.min(groupIdx, gs.size() - 1));
        ArrayList<Channel> out = new ArrayList<>();
        for (Channel c : channels) if (g.equals(c.group)) out.add(c);
        return out;
    }

    private Channel current() {
        ArrayList<Channel> g = currentGroup();
        if (g.isEmpty()) return null;
        Channel c = g.get(Math.min(channelIdx, g.size() - 1));
        c.setSourceIndex(sourceIdx);
        return c;
    }

    private int indexOfGroup(String g) {
        ArrayList<String> gs = Channel.groups(channels);
        for (int i = 0; i < gs.size(); i++) if (gs.get(i).equals(g)) return i;
        return -1;
    }

    // ---------------- 记忆 ----------------

    private void saveState() {
        if (channels.isEmpty()) return;
        pref.edit().putInt(K_GROUP, groupIdx)
                .putInt(K_CHANNEL, channelIdx)
                .putInt(K_SOURCE, sourceIdx)
                .apply();
    }

    private void restoreState() {
        groupIdx = pref.getInt(K_GROUP, 0);
        channelIdx = pref.getInt(K_CHANNEL, 0);
        sourceIdx = pref.getInt(K_SOURCE, 0);
        ArrayList<String> gs = Channel.groups(channels);
        if (groupIdx >= gs.size()) groupIdx = 0;
        ArrayList<Channel> g = currentGroup();
        if (channelIdx >= g.size()) channelIdx = 0;
        if (sourceIdx >= (current() == null ? 0 : current().urls.size())) sourceIdx = 0;
    }

    // ---------------- 列表 ----------------

    private void toggleList() {
        if (listShown) hideList(); else showList();
    }

    private void showList() {
        if (channels.isEmpty()) return;
        listPanel.setVisibility(View.VISIBLE);
        adapter.submit(currentGroup());
        adapter.setSelected(channelIdx);
        listView.scrollToPosition(channelIdx);
        listPanel.requestFocus();
        listShown = true;
    }

    private void hideList() {
        listPanel.setVisibility(View.GONE);
        playerView.requestFocus();
        listShown = false;
    }

    // ---------------- 按键 ----------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
                if (listShown) { moveListSelection(-1); } else { switchChannel(-1, false); }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (listShown) { moveListSelection(1); } else { switchChannel(1, false); }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_PREV:
                switchSource(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_NEXT:
                switchSource(1);
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_MEDIA_REFRESH:
                load();
                return true;
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_GUIDE:
                toggleList();
                return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (!listShown) { showList(); return true; }
                break;
            case KeyEvent.KEYCODE_BACK:
                if (listShown) { hideList(); return true; }
                break;
            default:
                break;
        }
        // 数字键直接跳台
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            int n = keyCode - KeyEvent.KEYCODE_0;
            ArrayList<Channel> g = currentGroup();
            if (!g.isEmpty()) {
                channelIdx = Math.min(n, g.size() - 1);
                if (n == 0) channelIdx = 0;
                sourceIdx = 0;
                playCurrent();
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void moveListSelection(int dir) {
        ArrayList<Channel> g = currentGroup();
        if (g.isEmpty()) return;
        channelIdx = (channelIdx + dir + g.size()) % g.size();
        adapter.setSelected(channelIdx);
        listView.scrollToPosition(channelIdx);
    }

    // ---------------- 触屏 ----------------

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (gesture.onTouchEvent(ev)) return true;
        return super.dispatchTouchEvent(ev);
    }

    private final GestureDetector gesture = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
        @Override
        public boolean onDown(MotionEvent e) { return true; }

        @Override
        public boolean onSingleTapConfirmed(MotionEvent e) { toggleList(); return true; }

        @Override
        public void onLongPress(MotionEvent e) { toggleList(); }

        @Override
        public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
            if (e1 == null) return false;
            float dx = e2.getX() - e1.getX();
            float dy = e2.getY() - e1.getY();
            if (Math.abs(dx) < 60 && Math.abs(dy) < 60) return false;
            if (Math.abs(dx) > Math.abs(dy)) {
                switchSource(dx < 0 ? 1 : -1);   // 左右滑 = 换源
            } else {
                switchChannel(dy < 0 ? 1 : -1, false); // 上下滑 = 换台
            }
            return true;
        }
    });

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveState();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(stallChecker);
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
