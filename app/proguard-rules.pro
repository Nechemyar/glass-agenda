# Glance creates action callbacks and receivers by class name.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
-keep class com.nechemya.glassagenda.widget.** { *; }
# WorkManager creates workers by class name.
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
