# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Keep pinyin4j classes and resource helpers (loads pinyindb/*.txt via Class.getResourceAsStream)
-keep class net.sourceforge.pinyin4j.** { *; }
-keep class com.hp.hpl.sparta.** { *; }
-dontwarn com.hp.hpl.sparta.**
-dontwarn net.sourceforge.pinyin4j.**

# R8 Full Mode: preserve no-arg constructors for Firebase/ML Kit ComponentRegistrars & AndroidX Initializers
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    *;
}
-keep class * implements androidx.startup.Initializer {
    public <init>();
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Preserve ML Kit Digital Ink classes, JNI callbacks (libdigitalink.so), and Gson manifest models
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations
-keep class com.google.mlkit.** { *; }
-keep class com.google.gson.** { *; }
-dontwarn com.google.mlkit.**