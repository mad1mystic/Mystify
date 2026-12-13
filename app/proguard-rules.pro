# Mystify release (R8) keep rules. Be conservative: this app leans on
# reflection-heavy frameworks (Room, Glance, Shizuku, charts, markdown).

-keep class androidx.glance.** { *; }
-keep class androidx.datastore.** { *; }
-keep class kotlin.coroutines.** { *; }
-keep class kotlinx.coroutines.** { *; }

# Room: entities, DAOs and the generated database implementation
-keep class com.gree1d.reappzuku.db.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }

# Shizuku: provider and binder API are reached by name
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# Shizuku UserService is instantiated reflectively by name in the separate
# :shell_service process. R8 renaming this class broke the release build
# (InstantiationException: Class<sl0> cannot be instantiated) and with it every
# shell-backed feature, including the app list.
-keep class com.gree1d.reappzuku.core.shell.ShizukuUserServiceImpl { *; }
-keep class com.gree1d.reappzuku.core.shell.IShellService { *; }
-keep class com.gree1d.reappzuku.core.shell.IShellService$* { *; }
-keepclassmembers class com.gree1d.reappzuku.core.shell.ShizukuUserServiceImpl {
    public <init>();
}
-keep class com.gree1d.reappzuku.core.shell.ShellExecResult { *; }

# Charts and markdown rendering
-keep class com.github.mikephil.charting.** { *; }
-keep class io.noties.markwon.** { *; }

# Platform boilerplate
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}
-keepclasseswithmembernames class * {
    native <methods>;
}

# Kotlin metadata / enum-heavy code paths
-keep class kotlin.Metadata { *; }
-dontwarn kotlin.**
-dontwarn org.jetbrains_annotations.**
