# JNI callbacks from the QuickJS bridge
-keep class io.github.theelevatedone.boorugrabber.js.QuickJs { *; }
-keep interface io.github.theelevatedone.boorugrabber.js.QuickJs$Host { *; }
-keepclasseswithmembernames class * { native <methods>; }
-dontwarn org.jspecify.annotations.**
-dontwarn com.google.re2j.**

# WorkManager creates its Room database by reflection
-keep class * extends androidx.room.RoomDatabase { <init>(); }
