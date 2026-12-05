package com.tvlive;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    /** 直播源，按顺序尝试，前面失败自动换下一个。 */
    private static final String[] SOURCES = {
            "https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt",
            "https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt",
            "https://ghproxy.net/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt"
    };
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36";

    private ExoPlayer player;
    private PlayerView playerView;
    private TextView title;
    private View panel;
    private ListView groupList, channelList;
    private final List<Group> groups = new ArrayList<>();
    private final List<String> channelNames = new ArrayList<>();
    private ArrayAdapter<String> groupAdapter, channelAdapter;
    private Group currentGroup;
    private int groupIndex = 0, channelIndex = 0;
    private boolean resumeOnStart = false;

    /** 触摸手势相关 */
    private int touchSlop;
    private float touchDownX, touchDownY;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideTitleRunnable = () -> title.setVisibility(View.GONE);

    static class Channel {
        final String name;
        final List<String> urls = new ArrayList<>();
        int urlIndex = 0;

        Channel(String n) { name = n; }

        Channel(String n, String url) {
            name = n;
            if (url != null) urls.add(url);
        }
    }

    static class Group {
        final String name;
        final List<Channel> channels = new ArrayList<>();

        Group(String n) { name = n; }

        /** 同名频道合并线路，避免列表里出现一长串同名条目。 */
        void add(Channel channel) {
            for (Channel c : channels) {
                if (c.name.equals(channel.name)) {
                    for (String u : channel.urls) {
                        if (!c.urls.contains(u)) c.urls.add(u);
                    }
                    return;
                }
            }
            channels.add(channel);
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        playerView = findViewById(R.id.player);
        title = findViewById(R.id.title);
        panel = findViewById(R.id.panel);
        groupList = findViewById(R.id.group_list);
        channelList = findViewById(R.id.channel_list);

        DefaultHttpDataSource.Factory factory = new DefaultHttpDataSource.Factory()
                .setUserAgent(UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10000)
                .setReadTimeoutMs(15000);

        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(factory))
                .build();
        playerView.setPlayer(player);
        player.setPlayWhenReady(true);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException e) {
                onPlayError();
            }
        });

        groupAdapter = new ArrayAdapter<>(this, R.layout.item, new ArrayList<String>());
        channelAdapter = new ArrayAdapter<>(this, R.layout.item, channelNames);
        groupList.setAdapter(groupAdapter);
        channelList.setAdapter(channelAdapter);

        groupList.setOnItemClickListener((a, v, p, id) -> selectGroup(p));
        channelList.setOnItemClickListener((a, v, p, id) -> {
            channelIndex = p;
            playCurrent();
            hidePanel();
        });

        // 手机触屏：点击视频区域开关面板，上下滑动换台，左右滑动换源
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        playerView.setOnTouchListener((v, ev) -> handleTouch(ev));

        setTitleText("正在加载直播源…", false);
        loadSource();
    }

    private void selectGroup(int p) {
        if (p < 0 || p >= groups.size()) return;
        groupIndex = p;
        currentGroup = groups.get(p);
        channelIndex = 0;
        refreshChannelNames();
        channelList.setSelection(0);
        channelList.requestFocus();
    }

    private void refreshChannelNames() {
        channelNames.clear();
        if (currentGroup != null) {
            for (Channel c : currentGroup.channels) channelNames.add(c.name);
        }
        channelAdapter.notifyDataSetChanged();
    }

    private void loadSource() {
        new Thread(() -> {
            String text = null;
            for (String source : SOURCES) {
                text = fetch(source);
                if (text != null && !text.trim().isEmpty()) break;
            }
            if (text == null || text.trim().isEmpty()) {
                runOnUiThread(() -> setTitleText("直播源拉取失败，请检查网络", false));
                toast("直播源拉取失败，检查网络");
                return;
            }
            parse(text);
            runOnUiThread(() -> {
                updateGroupList();
                if (groups.isEmpty()) {
                    setTitleText("未解析到频道", false);
                    toast("未解析到频道");
                } else {
                    selectGroup(0);
                    playCurrent();
                    if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
                        toast("点击屏幕选台，上下滑动换台，左右滑动换源");
                    }
                }
            });
        }).start();
    }

    private void updateGroupList() {
        List<String> names = new ArrayList<>();
        for (Group g : groups) names.add(g.name);
        groupAdapter.clear();
        groupAdapter.addAll(names);
        groupAdapter.notifyDataSetChanged();
    }

    private String fetch(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setInstanceFollowRedirects(true);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            InputStream in = c.getInputStream();
            if (in == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void parse(String text) {
        groups.clear();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        boolean isM3u = text.contains("#EXTM3U");
        Group cur = null;
        Channel pending = null;

        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;

            if (isM3u) {
                if (line.startsWith("#EXTGRP:")) {
                    String g = line.substring("#EXTGRP:".length()).trim();
                    if (!g.isEmpty()) cur = findOrCreate(g);
                } else if (line.startsWith("#EXTINF")) {
                    String name = "频道";
                    int comma = line.indexOf(',');
                    if (comma >= 0 && comma + 1 < line.length()) {
                        String n = line.substring(comma + 1).trim();
                        if (!n.isEmpty()) name = n;
                    }
                    String gname = "其他";
                    int gi = line.indexOf("group-title=\"");
                    if (gi >= 0) {
                        int start = gi + "group-title=\"".length();
                        int end = line.indexOf('"', start);
                        if (end > start) {
                            String g = line.substring(start, end).trim();
                            if (!g.isEmpty()) gname = g;
                        }
                    }
                    cur = findOrCreate(gname);
                    pending = new Channel(name);
                } else if (!line.startsWith("#") && isHttp(line)) {
                    if (pending != null) {
                        pending.urls.add(line);
                        if (cur == null) cur = findOrCreate("默认");
                        cur.add(pending);
                        pending = null;
                    }
                }
                continue;
            }

            // 常见 txt 源格式：
            // 分组名,#genre#
            // 频道名,http://...
            if (line.startsWith("#")) continue;
            int comma = line.indexOf(',');
            if (comma <= 0) continue;
            String left = line.substring(0, comma).trim();
            String right = line.substring(comma + 1).trim();

            if (right.toLowerCase(Locale.US).startsWith("#genre")) {
                if (!left.isEmpty()) cur = findOrCreate(left);
                continue;
            }
            if (isHttp(right)) {
                if (cur == null) cur = findOrCreate("默认");
                cur.add(new Channel(left.isEmpty() ? right : left, right));
                continue;
            }
            // 兼容“分组,频道,地址”三列格式
            int hi = line.indexOf("http");
            if (hi > comma) {
                String namePart = line.substring(0, hi).trim();
                while (namePart.endsWith(",")) {
                    namePart = namePart.substring(0, namePart.length() - 1).trim();
                }
                int lc = namePart.lastIndexOf(',');
                if (lc > 0) {
                    String g = namePart.substring(0, lc).trim();
                    String n = namePart.substring(lc + 1).trim();
                    String url = line.substring(hi).trim();
                    if (!g.isEmpty() && !n.isEmpty() && isHttp(url)) {
                        cur = findOrCreate(g);
                        cur.add(new Channel(n, url));
                    }
                }
            }
        }

        for (Iterator<Group> it = groups.iterator(); it.hasNext(); ) {
            if (it.next().channels.isEmpty()) it.remove();
        }
    }

    private boolean isHttp(String s) {
        if (s == null) return false;
        String v = s.toLowerCase(Locale.US);
        return v.startsWith("http://") || v.startsWith("https://");
    }

    private Group findOrCreate(String name) {
        for (Group g : groups) if (g.name.equals(name)) return g;
        Group g = new Group(name);
        groups.add(g);
        return g;
    }

    private Channel currentChannel() {
        if (currentGroup == null) return null;
        if (channelIndex < 0 || channelIndex >= currentGroup.channels.size()) return null;
        return currentGroup.channels.get(channelIndex);
    }

    private void playCurrent() {
        Channel c = currentChannel();
        if (c == null) return;
        playChannel(c);
    }

    private void playChannel(Channel c) {
        if (c.urls.isEmpty()) return;
        if (c.urlIndex < 0 || c.urlIndex >= c.urls.size()) c.urlIndex = 0;
        String url = c.urls.get(c.urlIndex);
        String label = c.urls.size() > 1
                ? c.name + "  (" + (c.urlIndex + 1) + "/" + c.urls.size() + ")"
                : c.name;
        setTitleText(label, true);
        try {
            player.setMediaItem(MediaItem.fromUri(url));
            player.prepare();
            player.setPlayWhenReady(true);
        } catch (Exception e) {
            toast("播放器异常");
        }
    }

    /** 当前线路失败时自动切到同一频道的下一条线路。 */
    private void onPlayError() {
        Channel c = currentChannel();
        if (c != null && c.urlIndex + 1 < c.urls.size()) {
            c.urlIndex++;
            toast("线路不可用，自动切换");
            playChannel(c);
        } else {
            toast("播放失败，换台重试");
        }
    }

    private void setTitleText(String text, boolean autoHide) {
        title.setText(text);
        title.setVisibility(View.VISIBLE);
        uiHandler.removeCallbacks(hideTitleRunnable);
        if (autoHide) uiHandler.postDelayed(hideTitleRunnable, 4000);
    }

    private void showPanel() {
        panel.setVisibility(View.VISIBLE);
        panel.bringToFront();
        groupList.setSelection(groupIndex);
        if (currentGroup != null) {
            channelList.setSelection(channelIndex);
            channelList.requestFocus();
        } else {
            groupList.requestFocus();
        }
    }

    private void hidePanel() {
        panel.setVisibility(View.GONE);
        if (playerView != null) playerView.requestFocus();
    }

    private void togglePanel() {
        if (panelShown()) hidePanel(); else showPanel();
    }

    private boolean panelShown() {
        return panel.getVisibility() == View.VISIBLE;
    }

    private void togglePlayPause() {
        if (player.isPlaying()) player.pause(); else player.play();
    }

    private void toast(String s) {
        runOnUiThread(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            boolean repeat = event.getRepeatCount() > 0;

            if (code == KeyEvent.KEYCODE_MENU) {
                togglePanel();
                return true;
            }
            if (code == KeyEvent.KEYCODE_BACK && panelShown()) {
                hidePanel();
                return true;
            }
            if (code == KeyEvent.KEYCODE_CHANNEL_UP) {
                if (!repeat) stepChannel(1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_CHANNEL_DOWN) {
                if (!repeat) stepChannel(-1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                togglePlayPause();
                return true;
            }
            if (!panelShown()) {
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    showPanel();
                    return true;
                }
                // 面板未打开时，上下键直接换台
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    if (!repeat) stepChannel(1);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (!repeat) stepChannel(-1);
                    return true;
                }
                // 面板未打开时，左右键切换当前频道的播放源
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (!repeat) stepSource(-1);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (!repeat) stepSource(1);
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void stepChannel(int delta) {
        if (groups.isEmpty()) return;
        if (currentGroup == null) {
            groupIndex = 0;
            currentGroup = groups.get(0);
            channelIndex = 0;
        }
        if (currentGroup.channels.isEmpty()) return;

        int next = channelIndex + delta;
        if (next >= 0 && next < currentGroup.channels.size()) {
            channelIndex = next;
        } else {
            groupIndex = (groupIndex + (delta > 0 ? 1 : -1) + groups.size()) % groups.size();
            currentGroup = groups.get(groupIndex);
            channelIndex = delta > 0 ? 0 : currentGroup.channels.size() - 1;
            refreshChannelNames();
        }
        if (panelShown()) {
            groupList.setSelection(groupIndex);
            channelList.setSelection(channelIndex);
        }
        playCurrent();
    }

    /** 左右切换当前频道的播放源（线路）。 */
    private void stepSource(int delta) {
        Channel c = currentChannel();
        if (c == null) return;
        if (c.urls.size() <= 1) {
            toast("当前频道只有一个播放源");
            return;
        }
        c.urlIndex = (c.urlIndex + delta + c.urls.size()) % c.urls.size();
        toast("切换播放源 " + (c.urlIndex + 1) + "/" + c.urls.size());
        playChannel(c);
    }

    /**
     * 手机触摸手势：
     * 点击 -> 显示/隐藏节目面板
     * 上滑/下滑 -> 上/下一个频道
     * 左滑/右滑 -> 上/下一个播放源
     */
    private boolean handleTouch(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDownX = ev.getX();
                touchDownY = ev.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                return true;
            case MotionEvent.ACTION_UP:
                float dx = ev.getX() - touchDownX;
                float dy = ev.getY() - touchDownY;
                if (Math.abs(dx) < touchSlop && Math.abs(dy) < touchSlop) {
                    togglePanel();
                } else if (Math.abs(dx) > Math.abs(dy)) {
                    stepSource(dx > 0 ? 1 : -1);
                } else {
                    stepChannel(dy < 0 ? 1 : -1);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return true;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (player != null && resumeOnStart) {
            player.play();
            resumeOnStart = false;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (player != null) {
            resumeOnStart = player.isPlaying();
            player.pause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        uiHandler.removeCallbacksAndMessages(null);
        if (player != null) player.release();
    }
}
