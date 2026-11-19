# ProGuard / R8 rules for locl

# Jump3r (pure-JVM LAME MP3 encoder): keep core encoder classes and ignore
# optional desktop javax.sound.sampled references not present on Android.
-keep class de.sciss.jump3r.mp3.** { *; }
-keep class de.sciss.jump3r.mpg.** { *; }
-dontwarn javax.sound.sampled.**
-dontwarn de.sciss.jump3r.lowlevel.LameEncoder
-dontwarn de.sciss.jump3r.Main

# Keep basic stack trace attributes for diagnostics without leaking paths
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
