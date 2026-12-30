# Mystify core R8 rules.
#
# Shizuku: provider and binder API are reached by name.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# Shizuku UserService is instantiated by reflection in the service process.
-keep class com.mystify.core.MemUserService { public <init>(); }
-keep class com.mystify.core.IMemService { *; }
-keep class com.mystify.core.IMemService$Stub { *; }
