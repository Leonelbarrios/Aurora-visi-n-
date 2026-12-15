# Aurora Media — R8 Optimization & Keep Rules
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Media3 relies on AAR consumer ProGuard rules for extractors, session, and UI components
-dontwarn androidx.media3.**

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# Coroutines
-dontwarn kotlinx.coroutines.debug.**
