# BiTV release 混淆与资源压缩规则

-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# Release 构建移除 AppLog 的 debug/info/warn 调用，只保留 error。
-assumenosideeffects class com.dsfish.bilitv.AppLog {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# 布局 XML 中的自定义 View 通过类名反射实例化，保留类与构造函数。
-keep class com.dsfish.bilitv.ui.RatioFrame { *; }
-keep class com.dsfish.bilitv.player.DanmakuView { *; }
-keep class com.dsfish.bilitv.player.LoadingCircle { *; }
-keep class com.dsfish.bilitv.player.PauseWatermark { *; }
-keep class com.dsfish.bilitv.player.ThinProgressBar { *; }

# PlayerActivity 通过反射读取 ExoPlayer PlayerView.contentFrame。
-keep class com.google.android.exoplayer2.ui.PlayerView { *; }

# Glide 模块发现与资源解析相关保留规则。
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule {
    public <init>(...);
}
-keep public enum com.bumptech.glide.load.resource.bitmap.ImageHeaderParser$** {
    **[] $VALUES;
    public *;
}

-dontwarn javax.annotation.**
-dontwarn org.jetbrains.annotations.**