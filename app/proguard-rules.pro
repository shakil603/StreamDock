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

# Rhino's optional Java-to-JSON bean converter references desktop JavaBeans
# classes which are not present on Android. NewPipe uses Rhino's Context API,
# not that converter or the javax.script adapter.
-dontwarn java.beans.**

# protobuf-javalite uses reflection for generated message fields. Preserve the
# generated messages and their members so YouTube xtags/playlist parsing keeps
# working after R8 obfuscation.
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# NewPipe is initialized directly (not through reflection). Its ServiceList and
# extractor graph are therefore reachable from the app and can be shrunk normally.
# youtubedl-android likewise uses direct Java calls; its native runtime is packaged
# separately and is not affected by R8.
