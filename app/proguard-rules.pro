# Keep kotlinx.serialization generated serializers.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

# Keep Trusted Web Activity delegation service and browser helper entry points.
-keep class com.google.androidbrowserhelper.trusted.** { *; }
-keep class androidx.browser.trusted.** { *; }
