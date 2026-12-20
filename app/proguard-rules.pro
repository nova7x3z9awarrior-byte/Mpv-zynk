-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class is.xyz.mpv.** { *; }
-keep class androidx.biometric.** { *; }
-keep class com.nexaplay.video.VideoItem { *; }
-keep class com.nexaplay.video.FolderItem { *; }
-keep class com.nexaplay.video.BookmarkItem { *; }
-keep class com.nexaplay.video.CustomFolderEntry { *; }
-keep class com.nexaplay.video.data.ZynkDatabase_Impl { *; }
-keep class * extends androidx.room.RoomDatabase
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <init>();
}
-keepclasseswithmembernames class * { native <methods>; }
-dontwarn is.xyz.mpv.**
