# ProGuard / R8 rules for Zen Browser (V1.2.0)

# Keep only the restricted translation JS bridge methods
-keepclassmembers class com.example.translation.TranslationBridge {
    @android.webkit.JavascriptInterface public *;
}

# Keep Room entities, DAOs, and generated database classes
-keep class com.example.data.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }

# Keep Autofill entry points & biometric gate Activity
-keep class com.example.passwords.BrowserAutofillService { *; }
-keep class com.example.passwords.AutofillAuthActivity { *; }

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
