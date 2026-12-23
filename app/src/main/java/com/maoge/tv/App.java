package com.maoge.tv;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import com.tencent.smtt.export.external.TbsCoreSettings;
import com.tencent.smtt.sdk.QbSdk;

import java.util.HashMap;
import java.util.Map;

public class App extends Application {

    private static final String TAG = "App";
    private static Context appContext;
    /** 电视首次联网时内核常下载失败，未就绪就自动重试，最多 3 次。 */
    private static final int X5_MAX_RETRY = 3;
    private final Handler x5Handler = new Handler(Looper.getMainLooper());
    private int x5Retries = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        appContext = this;
        // 本机 Node 服务进程不再重复初始化 X5/Python，降低电视上的内存占用。
        if (isIptvProcess()) return;
        startX5();
        startPython();
        // 远程内置接口配置：不阻塞启动，拉到后覆盖内置源，失败沿用本地缓存
        BuiltinConfig.load(this);
        if (isMainProcess()) IptvServer.checkForUpdatesOnStartup(this);
    }

    private boolean isIptvProcess() {
        return processName().endsWith(":iptv");
    }

    private boolean isMainProcess() {
        return getPackageName().equals(processName());
    }

    private String processName() {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream("/proc/self/cmdline");
            byte[] buf = new byte[96];
            int n = in.read(buf);
            in.close();
            if (n > 0) return new String(buf, 0, n).trim();
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** Chaquopy 运行时需要手动启动；失败时不影响直播/CMS 等其它功能。 */
    private void startPython() {
        try {
            if (!Python.isStarted()) {
                Python.start(new AndroidPlatform(this));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Python runtime unavailable: " + t);
        }
    }

    /** 提前异步准备 X5；下载失败或未安装系统 WebView 时由播放组件显式回退。 */
    private void startX5() {
        try {
            Map<String, Object> settings = new HashMap<>();
            settings.put(TbsCoreSettings.TBS_SETTINGS_USE_SPEEDY_CLASSLOADER, true);
            settings.put(TbsCoreSettings.TBS_SETTINGS_USE_DEXLOADER_SERVICE, true);
            QbSdk.initTbsSettings(settings);
            QbSdk.setDownloadWithoutWifi(true);
            QbSdk.initX5Environment(this, new QbSdk.PreInitCallback() {
                @Override
                public void onCoreInitFinished() {
                    Log.i(TAG, "X5 core init finished");
                }

                @Override
                public void onViewInitFinished(boolean isX5) {
                    Log.i(TAG, "X5 view init finished, isX5=" + isX5);
                    if (!isX5) retryX5();
                }
            });
        } catch (Throwable t) {
            // 网页组件创建时会再次尝试 X5，并回退系统 WebView。
            Log.w(TAG, "X5 environment unavailable: " + t);
            retryX5();
        }
    }

    /** 内核未就绪时自动再装，间隔逐次拉长，避免电视端一次失败就永远用软解。 */
    private void retryX5() {
        if (x5Retries >= X5_MAX_RETRY) return;
        x5Retries++;
        x5Handler.postDelayed(() -> {
            try {
                if (QbSdk.canLoadX5(this)) return;
                QbSdk.setDownloadWithoutWifi(true);
                QbSdk.initX5Environment(this, new QbSdk.PreInitCallback() {
                    @Override
                    public void onCoreInitFinished() {
                    }

                    @Override
                    public void onViewInitFinished(boolean isX5) {
                        Log.i(TAG, "X5 retry " + x5Retries + " finished, isX5=" + isX5);
                        if (!isX5) retryX5();
                    }
                });
            } catch (Throwable t) {
                Log.w(TAG, "X5 retry failed: " + t);
            }
        }, 30_000L * x5Retries);
    }

    public static Context ctx() {
        return appContext;
    }
}
