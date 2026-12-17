# Keep data model classes and coroutines stack traces readable if minification is enabled later
-keepattributes *Annotation*
-keep class com.plexo.android.data.model.** { *; }
