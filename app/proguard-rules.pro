# Desket Pocket R8 / ProGuard rules
# Most AndroidX libraries (Compose, WorkManager, Lifecycle, JavaScriptEngine)
# bundle their own consumer ProGuard rules automatically.

# Keep readable stack traces for local diagnostics / feedback reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep WorkManager worker classes explicitly as a safeguard for dynamic instantiation.
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep ZXing classes used by the embedded scanner view.
-keep class com.journeyapps.barcodescanner.** { *; }
-dontwarn com.google.zxing.**
