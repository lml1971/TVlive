package com.tvlive;

import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

public class MainActivity extends AppCompatActivity {

    /** 直播源地址（M3U/txt），启动自动联网拉取，不使用离线内置。 */
    private static final String SOURCE_URL =
            "https://gh-proxy.com/https://raw.githubusercontent.com/lml1971/tv/refs/heads/main/tv.txt";

    private PlayerView playerView;
    private ExoPlayer player;
    private ListView listView;
    private ChannelAdapter adapter;
    private final List<Channel> channels = new ArrayList<>();

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        playerView = findViewById(R.id.player_view);
        listView = findViewById(R.id.channel_list);
        adapter = new ChannelAdapter(this, channels);
        listView.setAdapter(adapter);

        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                playChannel(channels.get(position));
            }
        });

        initPlayer();
        loadSource();
    }

    private void initPlayer() {
        player = new ExoPlayer.Builder(this).build();
        playerView.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException error) {
                Toast.makeText(MainActivity.this,
                        "播放失败：" + error.getErrorCodeName(), Toast.LENGTH_LONG).show();
            }
        });
    }

    /** 联网拉取 SOURCE_URL，解析成频道列表。 */
    private void loadSource() {
        Executors.newSingleThreadExecutor().execute(new Runnable() {
            @Override
            public void run() {
                final String result = fetchFromUrl(SOURCE_URL);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (result == null || result.trim().isEmpty()) {
                            Toast.makeText(MainActivity.this, "直播源加载失败，请检查网络", Toast.LENGTH_LONG).show();
                            return;
                        }
                        List<Channel> parsed = M3UParser.parse(result);
                        channels.clear();
                        channels.addAll(parsed);
                        adapter.notifyDataSetChanged();
                        if (!channels.isEmpty()) {
                            playChannel(channels.get(0));
                        }
                    }
                });
            }
        });
    }

    private String fetchFromUrl(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                br.close();
                return sb.toString();
            }
        } catch (Exception e) {
            // ignore, return null
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private void playChannel(Channel c) {
        if (player == null || c == null || c.url == null) return;
        player.setMediaItem(MediaItem.fromUri(c.url));
        player.setRepeatMode(Player.REPEAT_MODE_ALL);
        player.prepare();
        player.setPlayWhenReady(true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (player != null) player.play();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (player != null) player.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (playerView != null) playerView.setPlayer(null);
        if (player != null) {
            player.release();
            player = null;
        }
    }
}
