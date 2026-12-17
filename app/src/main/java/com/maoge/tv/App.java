package com.maoge.tv;

import android.app.Application;
import android.content.Context;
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

    @Override
    public void onCreate() {
        super.onCreate();
        appContext = this;
        startX5();
        startPython();
        // 远程内置接口配置：不阻塞启动，拉到后覆盖内置源，失败沿用本地缓存
        BuiltinConfig.load(this);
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
                }
            });
        } catch (Throwable t) {
            // 网页组件创建时会再次尝试 X5，并回退系统 WebView。
            Log.w(TAG, "X5 environment unavailable: " + t);
        }
    }

    public static Context ctx() {
        return appContext;
    }
}
