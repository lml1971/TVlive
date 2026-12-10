# Rhino 脚本通过反射访问宿主对象方法，不能被重命名
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-keep class com.bumptech.glide.** { *; }

# 直播 JS 的 __net 宿主对象由 Rhino 反射调用
-keep class com.maoge.tv.LiveScript$Net { public *; }

# WebView 注入对象
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Chaquopy Python 运行时（含 proxy / 反射调用）
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# 外部 spider jar 按类名加载 com.github.catvod.*，类名与接口签名必须保留
-keep class com.github.catvod.** { *; }
-dontwarn com.github.catvod.**
