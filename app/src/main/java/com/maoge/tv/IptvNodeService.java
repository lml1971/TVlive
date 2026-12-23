package com.maoge.tv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

import com.janeasystems.rn_nodejs_mobile.RNNodeJsMobileModule;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** 独立进程承载本机 Node 服务，原生运行时异常不会带崩主播放界面。 */
public class IptvNodeService extends Service {

    private static final String TAG = "IptvNodeService";
    private static boolean nodeStarted;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground();
        if (nodeStarted) return START_NOT_STICKY;
        new File(getFilesDir(), "iptv-node-error.txt").delete();
        nodeStarted = true;
        new Thread(() -> {
            try {
                File runtime = IptvServer.runtimeDir(this);
                File code = IptvServer.codeDir(this);
                File data = IptvServer.dataDir(this);
                if (!data.exists() && !data.mkdirs()) throw new IllegalStateException("无法创建数据目录");
                // 仅允许本机播放访问，不把管理后台暴露到局域网。
                android.system.Os.setenv("mhost", "127.0.0.1", true);
                android.system.Os.setenv("mport", "1905", true);
                RNNodeJsMobileModule.load(runtime);
                RNNodeJsMobileModule node = new RNNodeJsMobileModule();
                node.registerNodeDataDirPath(data.getAbsolutePath());
                String[] args = {"node", "--jitless", "--max-old-space-size=384",
                        new File(code, "bootstrap.mjs").getAbsolutePath(),
                        "--data-dir", data.getAbsolutePath()};
                int rc = node.startNodeWithArguments(args,
                        new File(code, "node_modules").getAbsolutePath(), true);
                writeError("Node 已退出，代码 " + rc);
            } catch (Throwable t) {
                Log.e(TAG, "Node start failed", t);
                writeError(String.valueOf(t));
            } finally {
                nodeStarted = false;
            }
        }, "iptv-node").start();
        return START_NOT_STICKY;
    }

    private void startForeground() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 26 && nm != null) {
                nm.createNotificationChannel(new NotificationChannel(
                        "iptv_server", "聚合直播源服务", NotificationManager.IMPORTANCE_LOW));
            }
            Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, "iptv_server") : new Notification.Builder(this);
            Notification notification = b.setContentTitle("聚合直播源服务运行中")
                    .setContentText("本机服务仅供当前设备使用")
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setOngoing(true).build();
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                startForeground(1905, notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(1905, notification);
            }
        } catch (Throwable t) {
            Log.w(TAG, "foreground unavailable: " + t);
        }
    }

    private void writeError(String message) {
        try (FileOutputStream out = new FileOutputStream(
                new File(getFilesDir(), "iptv-node-error.txt"))) {
            out.write(message.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }
}
