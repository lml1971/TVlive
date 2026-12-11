package com.github.catvod.utils;

import android.util.Log;

/** TVBox Js 兼容占位：fm.jar 的 js 引擎依赖 QuickJS（com.fongmi.quickjs），本应用未内置。 */
public class Js {

    private static final String TAG = "catvod.Js";

    /** 返回空串而不是抛异常，避免仅调用一次就中断整个爬虫流程。 */
    public String eval(String code, String input) {
        Log.w(TAG, "Js.eval 需要 QuickJS 运行时，当前版本不支持");
        return "";
    }
}
