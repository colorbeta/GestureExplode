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

# Preserve generic signatures, inner classes, and runtime-visible annotations for Compose / Kotlin
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations

# Keep assistant service classes referenced by component name string in voice_interaction_service.xml
-keep class com.gesture.explode.service.** { *; }