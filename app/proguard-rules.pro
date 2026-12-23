-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-keep class com.bumptech.glide.** { *; }
# catvod 兼容层由第三方 jar 反射/继承使用，不能被裁剪或改名
-keep class com.github.catvod.** { *; }

# 聚合接口里的 JAR 爬虫会直接引用 okhttp3 / okio，
# 一旦被 R8 改名，运行时就会 NoClassDefFoundError（取不到分类、不能播放）
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn com.whl.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**

# 应用自身、Python 宿主与反射入口整体保留，避免 R8 改名后运行时找不到
-keep class com.maoge.tv.** { *; }
-keep class com.chaquo.python.** { *; }
# 本机 Node 服务的 JNI 类名和方法名由原生桥固定引用
-keep class com.janeasystems.rn_nodejs_mobile.** { *; }
-keepclasseswithmembernames class com.janeasystems.rn_nodejs_mobile.** { native <methods>; }
-keep class com.google.gson.** { *; }
-keep class com.tencent.smtt.** { *; }
-dontwarn com.tencent.smtt.**
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# 第三方库的可选依赖，缺失不影响使用
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
