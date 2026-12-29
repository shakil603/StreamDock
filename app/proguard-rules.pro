# Android entry points are instantiated by the framework. Keep their names and
# no-argument constructors while allowing the rest of the app to be optimized.
-keep public class * extends android.app.Activity { public <init>(); }
-keep public class * extends android.app.Application { public <init>(); }
-keep public class * extends android.app.Service { public <init>(); }
-keep public class * extends android.content.BroadcastReceiver { public <init>(); }
-keep public class * extends android.content.ContentProvider { public <init>(); }

# Native entry points must retain their JNI names and signatures.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Respect explicit keep annotations used by AndroidX/media3 and third-party SDKs.
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# NewPipe is initialized directly (not through reflection). Its ServiceList and
# extractor graph are therefore reachable from the app and can be shrunk normally.
# youtubedl-android likewise uses direct Java calls; its native runtime is packaged
# separately and is not affected by R8.
