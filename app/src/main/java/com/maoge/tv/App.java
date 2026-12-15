package com.maoge.tv;

import android.app.Application;
import android.content.Context;
import android.util.Log;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

public class App extends Application {

    private static final String TAG = "App";
    private static Context appContext;

    @Override
    public void onCreate() {
        super.onCreate();
        appContext = this;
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

    public static Context ctx() {
        return appContext;
    }
}
