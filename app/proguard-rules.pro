# ProGuard / R8 rules for Sahil Offline Messenger
-keepattributes *Annotation*
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <init>(...);
}
-keep class com.sahil.offlinemessenger.data.local.** { *; }
