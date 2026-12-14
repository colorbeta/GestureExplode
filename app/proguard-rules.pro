# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Keep pinyin4j classes and resource helpers (loads pinyindb/*.txt via Class.getResourceAsStream)
-keep class net.sourceforge.pinyin4j.** { *; }
-keep class com.hp.hpl.sparta.** { *; }
-dontwarn com.hp.hpl.sparta.**
-dontwarn net.sourceforge.pinyin4j.**

# Preserve generic signatures, inner classes, and runtime-visible annotations for Compose / Kotlin
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations

# Keep assistant service classes referenced by component name string in voice_interaction_service.xml
-keep class com.gesture.explode.service.** { *; }

# --- R8 Full Mode rules for Google ML Kit Digital Ink Recognition & transitive dependencies ---

# 1. Room & WorkManager (WorkManagerInitializer instantiates WorkDatabase_Impl via Class.forName().newInstance() at cold start)
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
    void <init>();
    *;
}
-keep class androidx.room.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
    *;
}
-keep class * extends androidx.work.InputMerger {
    public <init>();
    *;
}
-keep class androidx.work.** { *; }

# 2. AndroidX Startup Initializers
-keep class * implements androidx.startup.Initializer {
    public <init>();
    void <init>();
    *;
}
-keep class * extends androidx.startup.Initializer {
    public <init>();
    void <init>();
    *;
}

# 3. Firebase ComponentDiscovery & Encoders
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    void <init>();
    *;
}
-keep class com.google.firebase.** { *; }

# 4. DataTransport (CctBackendFactory instantiated via reflection from manifest metadata)
-keep class * implements com.google.android.datatransport.runtime.backends.BackendFactory {
    public <init>();
    void <init>();
    *;
}
-keep class com.google.android.datatransport.** { *; }

# 5. ML Kit Digital Ink, GMS internal protobuf/shaded-Gson, and libdigitalink.so JNI bindings
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_digital_ink.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_digital_ink_common.** { *; }
-keep class com.google.android.gms.common.** { *; }
-keep class com.google.android.gms.dynamite.** { *; }
-keep class com.google.android.gms.tasks.** { *; }
-keep class com.google.gson.** { *; }

-keep class com.google.android.apps.common.proguard.** { *; }
-keep @com.google.android.apps.common.proguard.UsedBy* class * {
    <init>(...);
    *;
}
-keepclasseswithmembers class * {
    @com.google.android.apps.common.proguard.UsedBy* *;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

-dontwarn com.google.mlkit.**
-dontwarn com.google.firebase.**
-dontwarn com.google.android.datatransport.**
-dontwarn com.google.android.gms.**
-dontwarn com.google.gson.**
