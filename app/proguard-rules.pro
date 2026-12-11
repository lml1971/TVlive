-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-keep class com.bumptech.glide.** { *; }
# catvod 兼容层由第三方 jar 反射/继承使用，不能被裁剪或改名
-keep class com.github.catvod.** { *; }
