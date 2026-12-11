package com.github.catvod.net;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** TVBox Download 兼容实现：后台下载到指定文件。 */
public class Download {

    private static final String TAG = "catvod.Download";
    private static final OkHttpClient CLIENT = new OkHttpClient();

    private final String url;
    private final File file;
    private volatile boolean cancelled;
    private volatile boolean paused;
    private Thread thread;

    private Download(String url, File file) {
        this.url = url;
        this.file = file;
    }

    public static Download create(String url, File file) {
        return new Download(url, file);
    }

    public void start(Callback callback) {
        thread = new Thread(() -> {
            try (Response resp = CLIENT.newCall(new Request.Builder().url(url).build()).execute();
                 InputStream in = resp.body() == null ? null : resp.body().byteStream()) {
                if (in == null) return;
                File parent = file.getParentFile();
                if (parent != null) parent.mkdirs();
                try (OutputStream out = new FileOutputStream(file)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while (!cancelled && (n = in.read(buf)) != -1) {
                        while (paused && !cancelled) Thread.sleep(200);
                        out.write(buf, 0, n);
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "download failed: " + e.getMessage());
            }
        }, "catvod-download");
        thread.setDaemon(true);
        thread.start();
    }

    public Download pause() {
        paused = true;
        return this;
    }

    public Download cancel() {
        cancelled = true;
        if (thread != null) thread.interrupt();
        return this;
    }

    /** 不定义抽象方法，避免与 jar 内回调实现不匹配。 */
    public interface Callback {
    }
}
