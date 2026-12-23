# ProGuard / R8 rules for the privacy-first Android browser

# Keep only the restricted translation JS bridge methods
-keepclassmembers class com.example.translation.TranslationBridge {
    @android.webkit.JavascriptInterface public *;
}

# Keep Room entities and DAOs
-keep class com.example.data.** { *; }

# Keep AutofillService entry point
-keep class com.example.passwords.BrowserAutofillService { *; }

# ML Kit keep rules are bundled via consumer proguard files, keep annotations safe
-dontwarn com.google.mlkit.**
-dontwarn javax.annotation.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
