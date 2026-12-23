package com.janeasystems.rn_nodejs_mobile;

import java.io.File;

/** Node 运行时的 JNI 入口；包名与原生桥导出符号保持一致。 */
public final class RNNodeJsMobileModule {

    private static boolean loaded;

    public RNNodeJsMobileModule() {
    }

    /** 原生库由首次使用直播源时下载，不能随 APK 打包，故这里按绝对路径加载。 */
    public static synchronized void load(File runtimeDir) {
        if (loaded) return;
        // readelf 依赖顺序：libnode 与桥都依赖 libc++，桥还依赖 libnode。
        System.load(new File(runtimeDir, "libc++_shared.so").getAbsolutePath());
        System.load(new File(runtimeDir, "libnode.so").getAbsolutePath());
        System.load(new File(runtimeDir, "libnodejs-bridge.so").getAbsolutePath());
        loaded = true;
    }

    /** 原生桥保留的回调入口，本应用不使用 Node 消息通道。 */
    public static void sendMessageToApplication(String channel, String message) {
    }

    public native int startNodeWithArguments(String[] arguments, String modulesPath,
                                             boolean redirectOutputToLogcat);

    public native void registerNodeDataDirPath(String dataDir);
}
