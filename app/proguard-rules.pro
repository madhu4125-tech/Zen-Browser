# ProGuard / R8 rules for Zen Browser

# Keep Room entities, DAOs, and generated database classes only (not repositories/DataStore)
-keep @androidx.room.Entity class app.zenbrowser.android.data.** { *; }
-keep @androidx.room.Dao interface app.zenbrowser.android.data.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }

# Keep Autofill entry points & biometric gate Activity
-keep class app.zenbrowser.android.passwords.BrowserAutofillService { *; }
-keep class app.zenbrowser.android.passwords.AutofillAuthActivity { *; }

# Keep generic signatures and runtime annotations needed by Room, Coroutines, and ML Kit
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# ML Kit keep rules are bundled via consumer proguard files; suppress optional compile-time refs
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn javax.annotation.**

# OkHttp / Okio optional runtime dependencies
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Preserve source line numbers for readable crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# yt-dlp wrapper (youtubedl-android): keeps its JSON models and process helpers intact under R8
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
-keep class org.apache.commons.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.apache.commons.io.**
